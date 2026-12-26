// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import android.content.Context
import cmmh.rorider.engine.*
import java.util.Locale

/** Value and unit of one HUD field; unknown values read "—". */
data class Cell(val value: String, val unit: String, val label: String)

object Format {
    const val UNKNOWN = "—"
    /** The language on screen. Android changes Locale.getDefault() back by itself, for example when the service starts while the app is open. */
    @Volatile var locale: Locale = Locale.getDefault()

    fun number(v: Double?, decimals: Int, l: Locale = locale): String = v?.let { "%.${decimals}f".format(l, it) } ?: UNKNOWN
    fun money(v: Double?): String = number(v, if (v != null && kotlin.math.abs(v) >= 1000) 0 else 2)
    fun currency(code: String) = when (code) { "RON" -> "lei"; "EUR" -> "€"; "USD" -> "$"; "GBP" -> "£"; else -> code }
    fun minutes(m: Int?): String = when { m == null -> UNKNOWN; m < 60 -> "$m min"; else -> "%dh %02dm".format(m / 60, m % 60) }
    fun duration(ms: Long): String = "%d:%02d".format(ms / 3_600_000, ms / 60_000 % 60)
    private fun leg(l: Leg?) = l?.let { "${number(it.km, 1)} km · ${minutes(it.min)}" } ?: UNKNOWN

    fun cell(c: Context, f: HudField, o: Offer, m: Metrics, x: Extras = Extras()): Cell {
        val cur = currency(o.currency)
        val label = c.getString(f.label)
        return when (f) {
            HudField.PER_KM -> Cell(number(m.perKm, 2), "$cur/km", label)
            HudField.PER_HOUR -> Cell(number(m.perHour, 0), "$cur/h", label)
            HudField.PER_MIN -> Cell(number(m.perMin, 2), "$cur/min", label)
            HudField.PROFIT -> Cell(number(m.profit, if ((m.profit ?: 0.0) >= 100) 0 else 1), cur, label)
            HudField.PROFIT_KM -> Cell(number(m.profitPerKm, 2), "$cur/km", label)
            HudField.PROFIT_HOUR -> Cell(number(m.profitPerHour, 0), "$cur/h", label)
            HudField.FARE -> Cell(money(o.fare), cur, label)
            HudField.TOTAL_KM -> Cell(number(m.totalKm, 1), "km", label)
            HudField.TOTAL_MIN -> Cell(minutes(m.totalMin), "", label)
            HudField.PICKUP -> Cell(leg(o.pickup), "", label)
            HudField.TRIP -> Cell(leg(o.trip), "", label)
            HudField.COST -> Cell(number(m.cost, 1), cur, label)
            HudField.WAIT_HOUR -> Cell(number(x.waitPerHour, 0), "$cur/h", label)
            HudField.REAL_MIN -> Cell(minutes(x.realMin), "", label)
            HudField.BACK_KM -> Cell(number(x.back?.perKm, 2), "$cur/km", label)
            HudField.BACK_HOUR -> Cell(number(x.back?.perHour, 0), "$cur/h", label)
        }
    }

    /** Values that exist only once the driver has set them up or has enough history. Until then they take no room. */
    private val OPTIONAL = setOf(HudField.PROFIT, HudField.PROFIT_KM, HudField.PROFIT_HOUR, HudField.COST, HudField.WAIT_HOUR, HudField.REAL_MIN, HudField.BACK_KM, HudField.BACK_HOUR)

    fun cells(c: Context, fields: List<HudField>, o: Offer, v: Verdict): List<Cell> =
        fields.map { it to cell(c, it, o, v.metrics, v.extras) }.filter { (f, x) -> f !in OPTIONAL || x.value != UNKNOWN }.map { it.second }
            .ifEmpty { listOf(cell(c, HudField.PER_KM, o, v.metrics)) }

    /** The first filter the offer fails: what it has, and what was asked. */
    fun whyNot(c: Context, m: Metrics, f: Filters): String? = m.fails.firstOrNull()?.let { x ->
        fun plain(v: Double?) = number(v, if (v != null && v % 1.0 != 0.0) 2 else 0)
        val (has, limit) = when (x) {
            Filter.MAX_MIN -> minutes(m.totalMin) to "${plain(f.maxMin)} min"
            Filter.MAX_KM -> "${number(m.totalKm, 1)} km" to "${plain(f.maxKm)} km"
            Filter.MIN_PER_KM -> "${number(m.perKm, 2)} lei/km" to "${plain(f.minPerKm)} lei/km"
            Filter.MIN_PER_HOUR -> "${number(m.perHour, 0)} lei/h" to "${plain(f.minPerHour)} lei/h"
            Filter.MIN_PROFIT -> c.getString(R.string.n_profit, number(m.profit, 1)) to "${plain(f.minProfit)} lei"
        }
        c.getString(R.string.n_why_not, has, limit)
    }

    private fun percent(x: Count) = "${x.count * 100 / x.of}%"

    /** Short lines under the figures. */
    fun notes(c: Context, v: Verdict): List<String> = buildList {
        val x = v.extras
        if (v.metrics.passes == true) add("✓ " + c.getString(R.string.filters_pass))
        v.metrics.warnings.forEach { add(c.getString(it.label)) }
        x.filters?.let { whyNot(c, v.metrics, it) }?.let(::add)
        x.breakEven?.let { add(c.getString(R.string.n_break_even, number(it, 2))) }
        x.rank?.let { add(c.getString(R.string.n_rank, it.count * 100 / it.of)) }
        x.betterSoon?.let { add(c.getString(R.string.n_soon, Stats.SOON_MINUTES, it.count, it.of)) }
        if (x.freeToRefuse) add(c.getString(R.string.n_free)) else x.acceptance?.let { add(c.getString(R.string.n_acceptance, percent(it.now), percent(it.refused))) }
        x.workedToday?.let { add(c.getString(R.string.n_worked, duration(it), duration(x.dayLimit))) }
        x.offersMissing?.let { add(c.getString(R.string.n_missing, Stats.MIN_OFFERS, Stats.MIN_OFFERS - it)) }
    }

    /** One spoken sentence. Unknown values are left out rather than read as dashes. */
    fun speech(c: Context, fields: List<HudField>, o: Offer, v: Verdict): String {
        val m = v.metrics; val x = v.extras
        val lei = if (o.currency == "RON") "lei" else o.currency
        val parts = fields.mapNotNull { f ->
            fun say(res: Int, v: Double?, d: Int) = v?.let { c.getString(res, number(it, d), lei) }
            when (f) {
                HudField.FARE -> say(R.string.say_fare, o.fare, if (o.fare % 1.0 == 0.0) 0 else 1)
                HudField.PER_KM -> say(R.string.say_per_km, m.perKm, 1)
                HudField.PER_HOUR -> say(R.string.say_per_hour, m.perHour, 0)
                HudField.PER_MIN -> say(R.string.say_per_min, m.perMin, 1)
                HudField.PROFIT -> say(R.string.say_profit, m.profit, 0)
                HudField.PROFIT_KM -> say(R.string.say_profit_km, m.profitPerKm, 1)
                HudField.PROFIT_HOUR -> say(R.string.say_profit_hour, m.profitPerHour, 0)
                HudField.COST -> say(R.string.say_cost, m.cost, 0)
                HudField.TOTAL_KM -> say(R.string.say_km, m.totalKm, 0)
                HudField.TOTAL_MIN -> say(R.string.say_min, m.totalMin?.toDouble(), 0)
                HudField.PICKUP -> say(R.string.say_pickup, o.pickup?.min?.toDouble(), 0)
                HudField.TRIP -> say(R.string.say_trip, o.trip?.min?.toDouble(), 0)
                HudField.WAIT_HOUR -> say(R.string.say_wait_hour, x.waitPerHour, 0)
                HudField.REAL_MIN -> say(R.string.say_real_min, x.realMin?.toDouble(), 0)
                HudField.BACK_KM -> say(R.string.say_back_km, x.back?.perKm, 1)
                HudField.BACK_HOUR -> say(R.string.say_back_hour, x.back?.perHour, 0)
            }
        }.toMutableList()
        if (Warning.PARTIAL in m.warnings) parts += c.getString(R.string.warn_partial)
        if (Warning.VERIFY in m.warnings) parts += c.getString(R.string.warn_verify)
        if (Warning.AVOID_AREA in m.warnings) parts += c.getString(R.string.warn_avoid)
        if (Warning.OTHER_TOWN in m.warnings) parts += c.getString(R.string.warn_town)
        return parts.joinToString(", ")
    }
}

val HudField.label: Int get() = when (this) {
    HudField.PER_KM -> R.string.f_per_km; HudField.PER_HOUR -> R.string.f_per_hour; HudField.PER_MIN -> R.string.f_per_min
    HudField.PROFIT -> R.string.f_profit; HudField.PROFIT_KM -> R.string.f_profit_km; HudField.PROFIT_HOUR -> R.string.f_profit_hour
    HudField.FARE -> R.string.f_fare; HudField.TOTAL_KM -> R.string.f_km; HudField.TOTAL_MIN -> R.string.f_min
    HudField.PICKUP -> R.string.f_pickup; HudField.TRIP -> R.string.f_trip; HudField.COST -> R.string.f_cost
    HudField.WAIT_HOUR -> R.string.f_wait_hour; HudField.REAL_MIN -> R.string.f_real_min
    HudField.BACK_KM -> R.string.f_back_km; HudField.BACK_HOUR -> R.string.f_back_hour
}

val Rating.label: Int get() = when (this) {
    Rating.GOOD -> R.string.rating_good; Rating.OK -> R.string.rating_ok; Rating.BAD -> R.string.rating_bad; Rating.UNKNOWN -> R.string.rating_unknown
}

val Warning.label: Int get() = when (this) {
    Warning.PARTIAL -> R.string.warn_partial; Warning.VERIFY -> R.string.warn_verify; Warning.FAR_PICKUP -> R.string.warn_far
    Warning.PICKUP_LONGER_THAN_TRIP -> R.string.warn_longer; Warning.LOW_FARE -> R.string.warn_low; Warning.AVOID_AREA -> R.string.warn_avoid
    Warning.STOPS -> R.string.warn_stops; Warning.LOSS -> R.string.warn_loss; Warning.OTHER_TOWN -> R.string.warn_town
}

object RatingColors {
    fun of(r: Rating, colorBlind: Boolean): Int = when (r) {
        Rating.GOOD -> if (colorBlind) 0xFF5BB0FF.toInt() else 0xFF45D483.toInt()
        Rating.OK -> if (colorBlind) 0xFFF2E26B.toInt() else 0xFFFFC44D.toInt()
        Rating.BAD -> if (colorBlind) 0xFFE58A2B.toInt() else 0xFFFF7566.toInt()
        Rating.UNKNOWN -> 0xFFAEBAC8.toInt()
    }
}
