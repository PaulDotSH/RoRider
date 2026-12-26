// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import cmmh.rorider.engine.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.ZoneId

/** What the driver's own history says about one offer. Null means: not enough data, or not set up. */
data class Extras(
    val rank: Count? = null,
    val betterSoon: Count? = null,
    /** Net per hour once the usual time between rides is added. */
    val waitPerHour: Double? = null,
    val realMin: Int? = null,
    val back: WayBack? = null,
    val breakEven: Double? = null,
    /** Offers still to be read before automatic colours start. */
    val offersMissing: Int? = null,
    /** Offers taken in this app out of the last ones read. */
    val acceptance: Acceptance? = null,
    val freeToRefuse: Boolean = false,
    /** Worked today, once the driver's own limit is an hour away or less. */
    val workedToday: Long? = null,
    val dayLimit: Long = 0,
    /** The driver's filters, when the card should say which one an offer fails. */
    val filters: Filters? = null,
)

data class Verdict(val metrics: Metrics, val extras: Extras)

/** Keeps [Stats] in step with the database. */
object Insights {
    private const val KEEP_DAYS = 90
    private val state = MutableStateFlow(Stats(emptyList(), emptyList(), ZoneId.systemDefault(), 0))
    val stats: StateFlow<Stats> = state

    private val ticks = MutableStateFlow(0)
    /** Counts anew what depends on the date. */
    fun refresh() = ticks.update { it + 1 }

    fun start() {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            combine(App.db.version, ticks, App.settings.flow.map { it.costs }.distinctUntilChanged()) { _, _, c -> c }.conflate().collect { state.value = load(it) }
        }
    }

    private fun load(costs: CostProfile): Stats {
        val now = System.currentTimeMillis(); val from = now - KEEP_DAYS * 86_400_000L
        // Limits in lei say nothing about other currencies, and test pictures are not offers.
        val offers = App.db.offers(from).filter { it.currency == "RON" && it.platform != Platform.OTHER }.map { it.past(costs) }
        return Stats(offers, App.db.shifts().filter { it.start >= from }.map { it.work(now) }, ZoneId.systemDefault(), now)
    }

    /** The driver's hours come first, then either their own limits or those from their offers. */
    fun limits(s: Settings, st: Stats, ts: Long): Thresholds = (s.timeLimits.firstOrNull { it.covers(ts, ZoneId.systemDefault()) }?.limits
        ?: if (s.autoLimits) st.limits(s.topPct, s.rateBy) else s.thresholds).copy(rateBy = s.rateBy)

    /** Figures and colour only, for lists. */
    fun price(o: Offer, s: Settings, st: Stats, ts: Long) = MetricsEngine.compute(o, s.costs, limits(s, st, ts), s.filters, s.warnings)

    fun judge(o: Offer, s: Settings, st: Stats, ts: Long = System.currentTimeMillis()): Verdict {
        val m = price(o, s, st, ts)
        val lei = o.currency == "RON"
        val sure = lei && o.issues.none { it != Issue.CORRECTED }
        val perKm = m.perKm.takeIf { sure }
        val extra = st.extraPerRide.value?.coerceAtLeast(0.0)
        return Verdict(m, Extras(
            rank = perKm?.let(st::rank).takeIf { s.hud.rank },
            betterSoon = perKm?.takeIf { s.hud.betterSoon }?.let { st.betterSoon(it, ts) },
            waitPerHour = if (sure && extra != null && m.totalMin != null) m.net * 60 / (m.totalMin!! + extra) else null,
            realMin = st.realTime(o.platform).value?.let { f -> m.totalMin?.let { Math.round(it * f).toInt() } },
            back = wayBack(o, m, s.home),
            breakEven = if (perKm != null && s.hud.breakEven) st.balance(s.expenses, s.costs)?.breakEven?.takeIf { perKm < it } else null,
            offersMissing = if (lei && s.autoLimits && !st.enoughOffers && m.rating == Rating.UNKNOWN) Stats.MIN_OFFERS - st.offersKnown else null,
            acceptance = if (s.acceptance) st.acceptance(o.platform) else null,
            freeToRefuse = s.acceptance && o.freeToRefuse,
            workedToday = s.dayLimit?.takeIf { s.dayLimitOn && it > 0 && st.working }?.let { h -> st.workedToday(ts).takeIf { it >= (h - 1) * 3_600_000 } },
            dayLimit = ((s.dayLimit ?: 0.0) * 3_600_000).toLong(),
            filters = s.filters.takeIf { s.hud.whyNot },
        ))
    }
}
