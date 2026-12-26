package cmmh.rorider.engine

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.*

class StatsTest {
    private val zone = ZoneId.of("Europe/Bucharest")
    /** A Tuesday. */
    private fun at(h: Int, m: Int = 0, day: Int = 1) = LocalDateTime.of(2026, 12, day, 0, 0).atZone(zone).toInstant().toEpochMilli() + (h * 60 + m) * 60_000L
    private fun past(ts: Long, perKm: Double, min: Int = 20, accepted: Boolean = false, earned: Double = perKm * 10) =
        Past(ts, Platform.BOLT, perKm, perKm * 10 * 60 / min, 10.0, min, accepted, earned)
    private fun stats(o: List<Past>, w: List<Work> = emptyList(), now: Long = at(23, 0, 28)) = Stats(o, w, zone, now)

    @Test fun `says nothing before there is enough data`() {
        val s = stats((1..19).map { past(at(8, it * 3), 1.0 + it / 10.0) })
        assertNull(s.rank(2.0)); assertNull(s.limits(25, RateBy.WORST).goodPerKm); assertNull(s.betterSoon(1.0))
        assertNull(s.extraPerRide.value); assertNull(s.realTime(Platform.BOLT).value); assertTrue(s.hours.isEmpty()); assertNull(s.balance(emptyList(), CostProfile()))
        assertEquals(Rating.UNKNOWN, MetricsEngine.rate(9.0, 900.0, s.limits(25, RateBy.WORST)))
    }

    @Test fun `limits are values that were really offered`() {
        val s = stats((1..40).map { past(at(8, it * 3), it / 10.0) })
        val t = s.limits(25, RateBy.KM)
        assertEquals(3.1, t.goodPerKm!!, 1e-9); assertEquals(2.1, t.okPerKm!!, 1e-9)
        assertEquals(Count(10, 40), s.rated(t, Rating.GOOD)); assertEquals(Count(29, 40), s.rank(3.0))
    }

    @Test fun `misread offers and repeats never count`() {
        val good = (1..20).map { past(at(8, it * 3), it / 10.0) }
        val s = stats(good + past(at(10), 99.0).copy(clean = false) + good.last().let { it.copy(ts = it.ts + 30_000) })
        assertEquals(20, s.offersKnown); assertEquals(Count(20, 20), s.rank(50.0))
    }

    @Test fun `better soon counts only waits watched to the end`() {
        val shift = Work(at(8), at(12))
        // Every 20 minutes a poor offer, and after 11 of them a better one 5 minutes later... spread over days.
        val days = (1..6).flatMap { d -> listOf(0, 20, 40).flatMap { m -> listOf(past(at(9, m, d), 1.0), past(at(9, m + 5, d), if (m == 0) 3.0 else 1.1)) } }
        val shifts = (1..6).map { d -> Work(at(8, 0, d), at(12, 0, d)) }
        val c = stats(days, shifts).betterSoon(2.0, at(9, 0, 10))!!
        assertEquals(6, c.count); assertEquals(36, c.of)
        assertNull(stats(days, shifts).betterSoon(2.0, at(20, 0, 10)), "another part of the day")
        assertNull(stats(days, emptyList()).betterSoon(2.0, at(9, 0, 10)), "nobody was watching")
        val broken = shifts.map { it.copy(breaks = listOf(Break(it.start + 60 * 60_000, it.start + 200 * 60_000))) }
        assertNull(stats(days, broken).betterSoon(2.0, at(9, 0, 10)), "on a break")
        assertEquals(1, shift.spans.size)
    }

    @Test fun `extra time skips breaks and unseen rides`() {
        // A 20 min ride every 30 min: 10 extra minutes each.
        val r = (0..10).map { past(at(8 + it / 2, it % 2 * 30), 2.0, 20, true) }
        val w = Work(at(7), at(16))
        val t = stats(r, listOf(w)).extraPerRide
        assertEquals(10.0, t.value!!, 1e-9); assertEquals(10, t.cases)
        assertEquals(9, stats(r, listOf(w.copy(breaks = listOf(Break(at(9, 5), at(9, 10)))))).extraPerRide.cases)
        assertEquals(9, stats(r + past(at(9, 5), 1.7).copy(onTrip = true, unsure = true), listOf(w)).extraPerRide.cases)
        assertEquals(10, stats(r + past(at(9, 5), 1.7).copy(onTrip = true), listOf(w)).extraPerRide.cases, "known to be refused")
        assertEquals(0, stats(r).extraPerRide.cases)
    }

    @Test fun `a second ride shares the time of the first`() {
        // Two 20 min rides back to back, then 10 idle minutes: 5 extra minutes per ride.
        val r = (0..10).flatMap { listOf(past(at(8) + it * 50 * 60_000L, 2.0, 20, true), past(at(8) + (it * 50 + 12) * 60_000L, 2.0, 20, true).copy(onTrip = true)) }
        val t = stats(r, listOf(Work(at(7), at(22)))).extraPerRide
        assertEquals(5.0, t.value!!, 1e-9); assertEquals(10, t.cases)
    }

    @Test fun `real time per app`() {
        val r = (1..10).map { past(at(8, 0, it), 2.0, 20, true).copy(rideMin = 25) }
        assertEquals(1.25, stats(r).realTime(Platform.BOLT).value!!, 1e-9); assertNull(stats(r).realTime(Platform.UBER).value)
    }

    @Test fun `hours divide by time worked, without breaks`() {
        val w = listOf(Work(at(8), at(10, 30), listOf(Break(at(9, 0), at(9, 30)))), Work(at(9, 0, 8), at(10, 0, 8)))
        val s = stats(listOf(past(at(8, 10), 3.0, accepted = true), past(at(9, 40), 6.0, accepted = true)), w)
        assertEquals(listOf(9 to 40.0, 8 to 30.0), s.hours.map { it.hour to it.perHour }); assertEquals(2, s.hours[0].day)
        assertEquals(90 * 60_000L, s.hours[0].workedMs)
    }

    @Test fun `balance and break even`() {
        val start = at(0); val now = start + 14 * 86_400_000L
        val rides = (0 until 10).map { past(start + it * 86_400_000L + 1, 3.0, accepted = true) }
        val s = stats(rides, emptyList(), now)
        val b = s.balance(listOf(Expense("chirie", 70.0, Per.WEEK), Expense("taxă", 10.0, Per.PERCENT), Expense("spălat", 1.0, Per.DAY), Expense("gol")), CostProfile(Engine.MANUAL, manualPerKm = 0.5))!!
        assertEquals(300.0, b.earned, 1e-9); assertEquals(50.0, b.car!!, 1e-9)
        assertEquals(140 * (now - rides[0].ts) / (14 * 86_400_000.0) + 10 + 30, b.expenses, 1e-6)
        assertEquals((b.expenses - 30 + 50) / 0.9 / 100, b.breakEven!!, 1e-9)
        assertNull(stats(rides, emptyList(), start + 5 * 86_400_000L).balance(emptyList(), CostProfile()))
        assertNull(s.balance(emptyList(), CostProfile())!!.breakEven, "no costs entered")
        val d = stats(rides.dropLast(1) + rides.last().copy(clean = false, earned = 999.0), emptyList(), now).balance(listOf(Expense("", 5.0, Per.DAY)), CostProfile())!!
        assertEquals(1, d.doubtful); assertEquals(270.0, d.earned, 1e-9); assertNull(d.breakEven)
    }

    @Test fun `time limits, also past midnight`() {
        val night = TimeLimits(setOf(5), 22, 5, Thresholds(2.0))
        assertTrue(night.covers(at(23, 0, 4), zone)); assertTrue(night.covers(at(4, 0, 5), zone))
        assertFalse(night.covers(at(4, 0, 4), zone)); assertFalse(night.covers(at(5, 0, 5), zone)); assertFalse(night.covers(at(23, 0, 5), zone))
        assertTrue(TimeLimits(setOf(7), 22, 5, Thresholds(2.0)).covers(at(1, 0, 7), zone), "Sunday night runs into Monday")
        assertTrue(TimeLimits(setOf(2), 0, 24, Thresholds(2.0)).covers(at(23, 59), zone))
        assertFalse(TimeLimits().covers(at(12), zone), "nothing filled in yet")
    }

    @Test fun `home and away`() {
        val home = listOf("timisoara")
        assertEquals(true, Places.isHome("Calea Lipovei, Timișoara 300123, România", home)); assertEquals(false, Places.isHome("Strada Mare, Giroc", home))
        assertNull(Places.isHome("Calea Lipovei", home)); assertNull(Places.isHome("Strada Mare, Giroc", emptyList()))
        assertEquals(true, Places.isHome("Strada X, Sector 3", listOf("București"))); assertEquals("Măgurele", Places.town("Strada Y 48, Măgurele"))
    }

    @Test fun `way back only from home to elsewhere`() {
        val o = Offer(Platform.BOLT, 80.0, "RON", Leg(5, 2.0), Leg(30, 38.0), "Strada A, Timișoara", "Strada B, Lugoj")
        fun back(o: Offer) = wayBack(o, MetricsEngine.compute(o, CostProfile(), Thresholds()), listOf("Timișoara"))
        assertEquals(80 / 78.0, back(o)!!.perKm, 1e-9); assertEquals(80 * 60 / 65.0, back(o)!!.perHour, 1e-9)
        assertNull(back(o.copy(destAddress = "Strada B, Timișoara"))); assertNull(back(o.copy(destAddress = "Strada B"))); assertNull(back(o.copy(pickupAddress = "Strada A, Arad")))
    }

    @Test fun `house numbers go in every form`() {
        for ((from, to) in listOf(
            "Strada Exemplu 12A, Timișoara" to "Strada Exemplu, Timișoara", "Strada X 12-14, Timișoara" to "Strada X, Timișoara", "Strada Lungă 12/A, Cluj" to "Strada Lungă, Cluj",
            "Strada Lungă 12 bis, Cluj" to "Strada Lungă, Cluj", "Strada Lungă nr. 5, bl. 5, sc. A, ap. 17, Cluj" to "Strada Lungă, Cluj", "Strada Lungă nr 5 bl A2 ap 3, Cluj" to "Strada Lungă, Cluj",
            "15 Sample Road, London" to "Sample Road, London", "DJ412A 900, Popești" to "DJ412A, Popești", "Strada Lungă 5, Sector 3, București" to "Strada Lungă, Sector 3, București",
            "Calea Lipovei, Timișoara" to "Calea Lipovei, Timișoara", "Strada 1 Decembrie, Arad" to "Strada 1 Decembrie, Arad", "Strada Lungă 7 - 9, Cluj" to "Strada Lungă, Cluj",
        )) assertEquals(to, Places.withoutNumbers(from))
    }

    @Test fun `a house number whose ones were read as letters goes too`() {
        for ((from, to) in listOf("Bulevardul Probei l18, București" to "Bulevardul Probei, București", "Strada Lungă ll8" to "Strada Lungă", "Strada Lungă I2A, Lugoj" to "Strada Lungă, Lugoj",
            "Strada Lungă |5" to "Strada Lungă", "l2 Strada Lungă" to "Strada Lungă", "Bulevardul Regele Carol I, București" to "Bulevardul Regele Carol I, București", "Autostrada A1" to "Autostrada A1"))
            assertEquals(to, Places.withoutNumbers(from))
    }

    @Test fun `a street or a block is not a town`() {
        val home = listOf("Timișoara")
        assertNull(Places.isHome("Iulius Mall, Strada Demetriade 1", home)); assertNull(Places.isHome("Strada B 3, bl. A5", home)); assertNull(Places.town("Gara, B-dul Republicii 2"))
        assertEquals(true, Places.isHome("Iulius Mall, Strada Demetriade 1, Timișoara", home)); assertEquals(false, Places.isHome("Strada B 3, Lugoj", home))
    }

    @Test fun `a running shift does not make the odometer useless`() {
        val done = Work(at(8), at(12), odoKm = 100); val rides = listOf(past(at(9), 2.0, 20, true), past(at(14), 2.0, 20, true))
        val km = rides[1].km!!
        val b = Stats(rides + past(at(9) - 8 * 86_400_000L, 1.0), listOf(done, Work(at(13), at(15), open = true)), zone, at(15)).balance(emptyList(), CostProfile(engine = Engine.MANUAL, manualPerKm = 1.0))!!
        assertEquals(100 + km, b.km, 1e-9)
    }

    private fun one(ts: Long, taken: Boolean = false, p: Platform = Platform.BOLT, unsure: Boolean = false, lost: Boolean = false, km: Double? = 5.0) =
        Past(ts, p, 2.0 + ts % 97 / 100.0, 50.0, 10.0, 20, taken, 20.0, unsure = unsure, tripKm = km, lost = lost)

    @Test fun `acceptance counts the last hundred answered offers of one app`() {
        val m = 180_000L; val from = at(8) - 200 * m
        assertNull(stats(List(19) { one(from + it * m, true) }).acceptance(Platform.BOLT))
        // Forty taken long ago fall out of the window: only the last hundred count.
        val l = List(40) { one(from + it * m, true) } + List(100) { one(from + (40 + it) * m, it < 71) }
        val a = stats(l + one(at(9), true, Platform.UBER) + one(at(9), unsure = true) + one(at(10), lost = true) + one(at(11)).copy(freeToRefuse = true)).acceptance(Platform.BOLT)!!
        assertEquals(Count(71, 100), a.now); assertEquals(Count(70, 100), a.refused)
        val few = stats(List(20) { one(from + it * m, it < 10) }).acceptance(Platform.BOLT)!!
        assertEquals(Count(10, 20), few.now); assertEquals(Count(10, 21), few.refused)
    }

    @Test fun `hours worked today start at midnight and leave out breaks`() {
        val night = Work(at(0) - 2 * 3_600_000, at(1)); val day = Work(at(8), at(10), listOf(Break(at(9), at(9) + 1_800_000)), open = true, running = true)
        assertEquals(3_600_000L + 3 * 3_600_000 - 1_800_000, stats(emptyList(), listOf(night, day)).workedToday(at(11)))
        assertEquals(2 * 3_600_000L, stats(emptyList(), listOf(Work(at(8), at(10), open = true))).workedToday(at(12)), "on a break since ten")
    }

    @Test fun `kilometres with a client need the odometer and every ride known`() {
        val w = Work(at(8), at(12), odoKm = 100)
        assertEquals(10.0, stats(listOf(one(at(9), true), one(at(10), true), one(at(11))), listOf(w)).clientKm(w)!!, 1e-9)
        assertEquals(ClientKm(100, 10.0, 1), stats(listOf(one(at(9), true), one(at(10), true)), listOf(w, Work(at(13), at(14)))).clientKm)
        assertNull(stats(listOf(one(at(9), true), one(at(10), unsure = true)), listOf(w)).clientKm(w))
        assertNull(stats(listOf(one(at(9), true, km = null)), listOf(w)).clientKm(w))
        assertNull(stats(listOf(one(at(9), true, km = 120.0)), listOf(w)).clientKm(w), "more than was driven")
        assertNull(stats(listOf(one(at(9), true)), listOf(w.copy(odoKm = null))).clientKm)
    }

    @Test fun `each app has its own middle values`() {
        val s = stats(List(20) { one(at(1) + it * 180_000L) } + List(5) { one(at(5) + it * 180_000L, p = Platform.UBER) })
        assertEquals(20, s.app(Platform.BOLT).offers); assertEquals(50.0, s.app(Platform.BOLT).perHour.value); assertNull(s.app(Platform.UBER).perKm.value)
    }

    @Test fun `Ilfov is one area with Bucharest`() {
        for (a in listOf("Strada X, Voluntari", "Strada X, Sector 3", "Bulevardul Y, București", "Strada Z, 1 Decembrie, Ilfov", "Strada Z, Popești Leordeni")) assertEquals(true, Places.isHome(a, Places.BUCHAREST_ILFOV), a)
        assertEquals(false, Places.isHome("Strada X, Ploiești", Places.BUCHAREST_ILFOV))
    }
}
