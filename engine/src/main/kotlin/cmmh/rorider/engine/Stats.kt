// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.engine

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/** An offer from the history, already priced. */
data class Past(
    val ts: Long,
    val platform: Platform,
    val perKm: Double?,
    val perHour: Double?,
    val km: Double?,
    /** Minutes promised by the offer, drive to the client included. */
    val min: Int?,
    val accepted: Boolean = false,
    /** What it left the driver, tip included: after commission and tolls. */
    val earned: Double = 0.0,
    /** Shown during another ride. */
    val onTrip: Boolean = false,
    /** Nobody knows yet whether it was accepted: neither the screen nor the driver has told. */
    val unsure: Boolean = false,
    /** Measured minutes from acceptance to the end. */
    val rideMin: Int? = null,
    val pickup: String? = null,
    val dest: String? = null,
    /** False when digits looked misread or a leg was missing. Such offers never enter a statistic. */
    val clean: Boolean = true,
    /** Kilometres promised with the client on board. */
    val tripKm: Double? = null,
    /** The driver took it, but the ride fell through. */
    val lost: Boolean = false,
    /** Its text said that a refusal would not count. */
    val freeToRefuse: Boolean = false,
)

@Serializable data class Break(val from: Long, val to: Long)

/** A shift. [breaks] is null when it had breaks whose times were not recorded. */
data class Work(val start: Long, val end: Long, val breaks: List<Break>? = emptyList(), val odoKm: Int? = null, val open: Boolean = false,
    /** Open and not on a break. */
    val running: Boolean = false) {
    /** Stretches without a break; none if it is not known when the breaks were. */
    val spans: List<LongRange> get() {
        if (breaks == null) return emptyList()
        var from = start
        return buildList {
            for (b in breaks.sortedBy { it.from }) { if (b.from > from) add(from until b.from); from = maxOf(from, b.to) }
            if (end > from) add(from until end)
        }
    }
    val ms get() = spans.sumOf { it.last - it.first + 1 }
}

/** "[count] times out of [of]". */
data class Count(val count: Int, val of: Int)
/** A middle value and how many cases it comes from. [value] is null until there are enough. */
data class Typical(val value: Double?, val cases: Int, val needed: Int)

/** Offers taken out of the last ones read, now and if the next one is refused. */
data class Acceptance(val now: Count, val refused: Count)
/** Kilometres driven in shifts whose odometer was noted, and how many of them had a client on board. */
data class ClientKm(val driven: Int, val client: Double, val shifts: Int)
data class AppFigures(val offers: Int, val perKm: Typical, val perHour: Typical)

/** Limits the driver set for part of the week. Hours run from [from] up to [to]; past midnight they belong to the day they began. */
@Serializable
data class TimeLimits(val days: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7), val from: Int = 0, val to: Int = 24, val limits: Thresholds = Thresholds()) {
    /** An interval without a single limit changes nothing. */
    val empty get() = limits.run { goodPerKm == null && okPerKm == null && goodPerHour == null && okPerHour == null }
    fun covers(ts: Long, zone: ZoneId): Boolean {
        val t = Instant.ofEpochMilli(ts).atZone(zone); val day = t.dayOfWeek.value
        return !empty && if (from < to) day in days && t.hour in from until to
        else (day in days && t.hour >= from) || ((day + 5) % 7 + 1 in days && t.hour < to)
    }
}

enum class Per { MONTH, WEEK, DAY, RIDE, PERCENT }
@Serializable data class Expense(val name: String = "", val amount: Double? = null, val per: Per = Per.MONTH)

data class Balance(
    val days: Int, val earned: Double, val rides: Int, val km: Double, val expenses: Double, val car: Double?,
    /** Net lei per offered km at which nothing is left and nothing is lost. */
    val breakEven: Double?,
    /** Accepted rides left out because their figures looked misread. While there are any, the break-even is not known. */
    val doubtful: Int = 0,
    /** Offers shown during a ride that may have been accepted. These too keep the break-even unknown. */
    val unsure: Int = 0,
) { val left get() = earned - expenses - (car ?: 0.0) }

/** What one weekday-hour paid, tips included, over the time really worked in it. */
data class HourCell(val day: Int, val hour: Int, val perHour: Double, val workedMs: Long)

/**
 * Everything learned from the history. Each number is a count or a middle value of things that were read or measured,
 * and is withheld until enough of them exist.
 */
class Stats(offers: List<Past>, private val works: List<Work>, private val zone: ZoneId, private val now: Long) {
    private val all = offers.sortedBy { it.ts }.let { l ->
        // An offer that left the screen and came back is logged twice; it was still one offer.
        l.filterIndexed { i, o ->
            var j = i - 1; var copy = false
            while (j >= 0 && o.ts - l[j].ts < 120_000) { val p = l[j--]; if (p.platform == o.platform && p.perKm == o.perKm && p.km == o.km && p.min == o.min) copy = true }
            !copy || o.accepted
        }
    }
    private val clean = all.filter { it.clean && it.perKm != null && it.perHour != null }
    private val recent = clean.takeLast(RECENT)
    private val rides = all.filter { it.accepted }
    private val spans = works.flatMap { it.spans }

    val offersKnown get() = recent.size
    val enoughOffers get() = recent.size >= MIN_OFFERS

    /** Limits that make the best [topPct] of recent offers good and the better half acceptable, or none yet. */
    fun limits(topPct: Int, by: RateBy): Thresholds {
        if (!enoughOffers) return Thresholds(rateBy = by)
        fun at(values: List<Double>, pct: Int) = values.sortedDescending()[(values.size * pct / 100 - 1).coerceAtLeast(0)]
        val km = recent.map { it.perKm!! }; val h = recent.map { it.perHour!! }
        return Thresholds(at(km, topPct), at(km, 50), at(h, topPct), at(h, 50), by)
    }

    /** How many recent offers these limits would have rated so. */
    fun rated(t: Thresholds, r: Rating) = Count(recent.count { MetricsEngine.rate(it.perKm, it.perHour, t) == r }, recent.size)

    /** Recent offers that paid less per km. */
    fun rank(perKm: Double): Count? = if (enoughOffers) Count(recent.count { it.perKm!! < perKm }, recent.size) else null

    /**
     * Of the times the driver was waiting around this hour, how often an offer paying more per km came within ten minutes.
     * Only waits that were watched to the end count: inside a shift, no break, no worse ride taken meanwhile.
     */
    fun betterSoon(perKm: Double, at: Long = now): Count? {
        val hour = hourOf(at)
        var hits = 0; var cases = 0
        for ((i, o) in all.withIndex()) {
            if (o.accepted || o.onTrip) continue
            val apart = Math.floorMod(hourOf(o.ts) - hour, 24)
            if (apart != 0 && apart != 1 && apart != 23) continue
            val until = o.ts + SOON_MS
            if (until > now || spans.none { o.ts in it && until in it }) continue
            var outcome: Boolean? = false
            var j = i + 1
            while (j < all.size && all[j].ts <= until) {
                val n = all[j++]
                if (n.clean && !n.onTrip && n.perKm != null && n.perKm > perKm) { outcome = true; break }
                if (n.accepted || n.onTrip || !n.clean) { outcome = null; break }
            }
            if (outcome == null) continue
            cases++; if (outcome) hits++
        }
        return if (cases >= MIN_CASES) Count(hits, cases) else null
    }

    /** Minutes per ride beyond what the offer promised: waiting for the next one, plus any delay. */
    val extraPerRide: Typical = run {
        // Second rides belong to the ride they came during: together they fill one stretch of time.
        val blocks = rides.fold(mutableListOf<MutableList<Past>>()) { l, r -> if (r.onTrip && l.isNotEmpty()) l.last() += r else l += mutableListOf(r); l }
        typical(blocks.zipWithNext().mapNotNull { (x, y) ->
            val from = x.first().ts; val to = y.first().ts
            when {
                x.any { !it.clean || it.min == null } || x.first().onTrip || spans.none { from in it && to in it } -> null
                all.any { it.unsure && it.ts in from..to } -> null
                else -> ((to - from) / 60_000.0 - x.sumOf { it.min!! }) / x.size
            }
        })
    }

    private val slower = Platform.entries.associateWith { p ->
        typical(rides.filter { it.platform == p && it.clean && it.rideMin != null && (it.min ?: 0) > 0 }.map { it.rideMin!!.toDouble() / it.min!! })
    }
    /** Measured time divided by promised time. */
    fun realTime(p: Platform): Typical = slower.getValue(p)

    /** Best paid first. Only hours with at least an hour of work in total. */
    val hours: List<HourCell> = run {
        val worked = HashMap<Pair<Int, Int>, Long>(); val paid = HashMap<Pair<Int, Int>, Double>()
        for (s in spans) {
            var t = s.first
            while (t <= s.last) {
                val z = Instant.ofEpochMilli(t).atZone(zone)
                val next = minOf(z.withMinute(0).withSecond(0).withNano(0).plusHours(1).toInstant().toEpochMilli(), s.last + 1)
                worked.merge(z.dayOfWeek.value to z.hour, next - t, Long::plus)
                t = next
            }
        }
        for (r in rides) if (spans.any { r.ts in it }) { val z = Instant.ofEpochMilli(r.ts).atZone(zone); paid.merge(z.dayOfWeek.value to z.hour, r.earned, Double::plus) }
        worked.filter { it.value >= 3_600_000 }.map { (k, ms) -> HourCell(k.first, k.second, (paid[k] ?: 0.0) / (ms / 3_600_000.0), ms) }.sortedByDescending { it.perHour }
    }

    /** The last 30 days, or as many as there are. Null before a full week of data. */
    fun balance(expenses: List<Expense>, costs: CostProfile): Balance? {
        val first = minOf(all.firstOrNull()?.ts ?: now, works.minOfOrNull { it.start } ?: now)
        val from = maxOf(first, now - 30 * DAY_MS)
        val days = ((now - from) / DAY_MS.toDouble())
        val taken = rides.filter { it.ts >= from }
        val r = taken.filter { it.clean && it.km != null }
        if (days < 7 || r.isEmpty()) return null
        val w = works.filter { it.start >= from }
        val earned = r.sumOf { it.earned }
        fun day(ts: Long) = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        val workDays = (taken.map { day(it.ts) } + w.map { day(it.start) }).distinct().size
        var fixed = 0.0; var pct = 0.0
        for (e in expenses) { val a = e.amount ?: continue
            when (e.per) {
                Per.MONTH -> fixed += a * days / (365.25 / 12); Per.WEEK -> fixed += a * days / 7
                Per.DAY -> fixed += a * workDays; Per.RIDE -> fixed += a * taken.size; Per.PERCENT -> pct += a / 100
            }
        }
        val paidKm = r.sumOf { it.km!! }
        // The odometer also counts the empty driving, but only if every shift has it.
        // The shift still running has no reading yet, so it adds the kilometres of its rides.
        val done = w.filter { !it.open }
        val driven = if (done.isNotEmpty() && done.all { it.odoKm != null } && taken.all { x -> w.any { x.ts in it.start..it.end } })
            done.sumOf { it.odoKm!! } + r.filter { x -> done.none { x.ts in it.start..it.end } }.sumOf { it.km!! } else paidKm
        val car = costs.perKm?.let { it * driven }
        val share = 1 - pct
        val unsure = all.count { it.unsure && it.ts >= from }
        val breakEven = if (paidKm > 0 && share > 0 && (fixed > 0 || car != null) && r.size == taken.size && unsure == 0) (fixed + (car ?: 0.0)) / share / paidKm else null
        return Balance(days.toInt(), earned, r.size, driven, fixed + earned * pct, car, breakEven, taken.size - r.size, unsure)
    }

    /** Offers that were certainly answered or left. One that fell through, or whose answer nobody knows, says nothing. */
    fun answered(p: Platform): Int = answers(p).size
    fun acceptance(p: Platform): Acceptance? {
        val l = answers(p)
        if (l.size < MIN_OFFERS) return null
        val next = l.takeLast(WINDOW - 1)
        return Acceptance(Count(l.count { it.accepted }, l.size), Count(next.count { it.accepted }, next.size + 1))
    }
    private fun answers(p: Platform) = all.filter { it.platform == p && !it.unsure && !it.lost && (it.accepted || !it.freeToRefuse) }.takeLast(WINDOW)

    /** Time worked since midnight, breaks left out. A running shift counts up to [at]. */
    fun workedToday(at: Long): Long {
        val midnight = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        return works.map { if (it.running) it.copy(end = maxOf(at, it.end)) else it }.flatMap { it.spans }
            .sumOf { (minOf(it.last + 1, at) - maxOf(it.first, midnight)).coerceAtLeast(0) }
    }
    val working get() = works.any { it.running }

    /** Null when the odometer was not noted, or when a ride of this shift is not fully known. */
    fun clientKm(w: Work): Double? {
        val driven = w.odoKm ?: return null
        val inside = all.filter { it.ts in w.start..w.end }
        if (inside.any { it.unsure } || inside.any { it.accepted && (!it.clean || it.tripKm == null) }) return null
        // More with a client than in total: one of the readings was mistyped.
        return inside.filter { it.accepted }.sumOf { it.tripKm!! }.takeIf { it <= driven }
    }
    /** Over the last 30 days. */
    val clientKm: ClientKm? = works.filter { !it.open && it.start >= now - 30 * DAY_MS }.mapNotNull { w -> clientKm(w)?.let { w.odoKm!! to it } }
        .takeIf { it.isNotEmpty() }?.let { l -> ClientKm(l.sumOf { it.first }, l.sumOf { it.second }, l.size) }

    fun app(p: Platform): AppFigures = clean.filter { it.platform == p }.let { l -> AppFigures(l.size, typical(l.map { it.perKm!! }, MIN_OFFERS), typical(l.map { it.perHour!! }, MIN_OFFERS)) }

    /** Towns seen in addresses, most frequent first. */
    val towns: List<String> = all.filter { it.clean }.flatMap { listOfNotNull(it.pickup, it.dest) }.mapNotNull(Places::town)
        .groupBy(Places::key).values.sortedByDescending { it.size }.map { g -> g.groupingBy { it }.eachCount().maxBy { it.value }.key }

    private fun hourOf(ts: Long) = Instant.ofEpochMilli(ts).atZone(zone).hour

    private fun typical(v: List<Double>, needed: Int = MIN_CASES): Typical {
        val s = v.sorted()
        return Typical(if (s.size < needed) null else if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2, s.size, needed)
    }

    companion object {
        const val MIN_OFFERS = 20
        const val MIN_CASES = 10
        const val RECENT = 200
        /** Offers the acceptance rate looks back on. */
        const val WINDOW = 100
        const val SOON_MINUTES = 10
        private const val SOON_MS = SOON_MINUTES * 60_000L
        private const val DAY_MS = 86_400_000L
    }
}

object Places {
    /** Words that open a street or a building, never a town. */
    private val NOT_TOWN = setOf("strada", "str", "calea", "cal", "bulevardul", "bulevard", "bdul", "bd", "b", "aleea", "al", "intrarea", "intrare", "piata", "splaiul", "splai",
        "soseaua", "sos", "drumul", "drum", "autostrada", "nr", "bl", "bloc", "blocul", "sc", "scara", "ap", "apartament", "et", "etaj", "cartier", "cartierul", "complex", "complexul", "mall", "zona", "parcare", "parcarea")
    private val BUILDING = Regex("""^(nr|numarul|bl|bloc|blocul|sc|scara|ap|apt|apartament|et|etaj|interfon)\b.*""")
    private val BUILDING_INSIDE = Regex("""\s+(nr|bloc|bl|scara|sc|apt|ap|etaj|et)\b\.?\s*(\d\S*|\p{L}\d*)(?=\s|$).*$""", RegexOption.IGNORE_CASE)
    /** Picture reading turns a one into a letter: "l18" is 118. */
    private val NUMBER_AFTER = Regex("""\s+[li|]{0,2}\d+[\p{L}\d/\-]*(\s*[-/]\s*\d+\p{L}?)?(\s+(bis|\p{L}))?$""", RegexOption.IGNORE_CASE)
    private val NUMBER_BEFORE = Regex("""^[lI|]{0,2}\d+\p{L}?\s+(?=\p{L}{2})""")

    /** The address without house, block or flat. When in doubt, a number goes. */
    fun withoutNumbers(address: String): String = address.split(',').map(String::trim).filter { it.isNotEmpty() && !BUILDING.matches(key(it)) }.map { p ->
        if (key(p).startsWith("sector")) p
        else p.replace(BUILDING_INSIDE, "").replace(NUMBER_AFTER, "").replace(NUMBER_BEFORE, "").trim()
    }.filter { p -> p.any(Char::isLetter) }.joinToString(", ")

    /** The towns and communes of Ilfov. One licence covers all of them together with Bucharest. */
    val BUCHAREST_ILFOV = listOf("București", "Ilfov", "Bragadiru", "Buftea", "Chitila", "Măgurele", "Otopeni", "Pantelimon", "Popești-Leordeni", "Voluntari", "1 Decembrie", "Afumați",
        "Balotești", "Berceni", "Brănești", "Cernica", "Chiajna", "Ciolpani", "Ciorogârla", "Clinceni", "Copăceni", "Corbeanca", "Cornetu", "Dascălu", "Dărăști-Ilfov", "Dobroești", "Domnești",
        "Dragomirești-Vale", "Găneasa", "Glina", "Grădiștea", "Gruiu", "Jilava", "Moara Vlăsiei", "Mogoșoaia", "Nuci", "Periș", "Petrăchioaia", "Snagov", "Ștefăneștii de Jos", "Tunari", "Vidra")

    fun key(s: String) = MetricsEngine.words(s)
    private fun parts(address: String) = address.split(',').drop(1).map { it.replace(Regex("\\d+"), " ").replace(Regex("\\s+"), " ").trim() }
        .filter { p -> p.any(Char::isLetter) && key(p) !in setOf("romania", "ro") && key(p).substringBefore(' ') !in NOT_TOWN }
        // Only Bucharest has numbered sectors.
        .map { if (key(it) in setOf("sector", "sectorul")) "București" else it }

    /** The town written after the street, or null when the address has none. */
    fun town(address: String): String? = parts(address).firstOrNull()

    /** Null when the address does not name a town. */
    fun isHome(address: String?, home: List<String>): Boolean? {
        val p = address?.let(::parts).orEmpty().map(::key)
        val h = home.map { key(it.replace(Regex("\\d+"), " ")) }.filter { it.isNotEmpty() }
        return if (p.isEmpty() || h.isEmpty()) null else p.any { it in h }
    }
}

/** The way home, for a ride that starts at home and ends elsewhere: the same road back, without a client. */
data class WayBack(val perKm: Double, val perHour: Double)
fun wayBack(o: Offer, m: Metrics, home: List<String>): WayBack? {
    val trip = o.trip ?: return null
    if (Places.isHome(o.pickupAddress, home) != true || Places.isHome(o.destAddress, home) != false) return null
    val km = (m.totalKm ?: return null) + trip.km; val min = (m.totalMin ?: return null) + trip.min
    return WayBack(m.net / km, m.net * 60 / min)
}
