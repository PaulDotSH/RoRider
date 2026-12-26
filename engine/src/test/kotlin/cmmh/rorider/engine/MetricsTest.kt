package cmmh.rorider.engine

import kotlin.test.*

class MetricsTest {
    private val limits = Thresholds(2.0, 1.4, 55.0, 40.0)
    private val offer = Offer(Platform.BOLT, 45.0, "RON", Leg(11, 3.5), Leg(23, 6.2), pickupAddress = "Strada X, Militari, București")
    private val costs = CostProfile(litresPer100 = 7.0, pricePerLitre = 8.0)

    @Test fun rates() {
        val m = MetricsEngine.compute(offer, costs, limits)
        assertEquals(9.7, m.totalKm!!, 1e-9); assertEquals(34, m.totalMin)
        assertEquals(45 / 9.7, m.perKm!!, 1e-9); assertEquals(45 * 60 / 34.0, m.perHour!!, 1e-9)
        assertEquals(9.7 * 0.56, m.cost!!, 1e-9); assertEquals(45 - 9.7 * 0.56, m.profit!!, 1e-9)
        assertEquals(Rating.GOOD, m.rating); assertNull(m.passes)
    }

    @Test fun `unknown stays unknown`() {
        val m = MetricsEngine.compute(offer.copy(trip = null, issues = setOf(Issue.PARTIAL)), costs, Thresholds(), Filters(minPerKm = 1.0))
        assertNull(m.perKm); assertNull(m.profit); assertNull(m.passes); assertEquals(Rating.UNKNOWN, m.rating); assertTrue(Warning.PARTIAL in m.warnings)
    }

    @Test fun `known failure beats unknown`() =
        assertEquals(false, MetricsEngine.compute(offer, costs, Thresholds(), Filters(maxKm = 5.0, minPerKm = 1.0)).passes)

    @Test fun `commission and toll come off the fare`() =
        assertEquals(45 * .75 - 5, MetricsEngine.compute(offer.copy(toll = 5.0), costs.copy(commissionPct = 25.0), Thresholds()).net, 1e-9)

    @Test fun `cost profiles`() {
        val p = CostProfile(litresPer100 = 5.0, pricePerLitre = 8.0, kwhPer100 = 18.0, pricePerKwh = 1.0, chargingLossPct = 10.0, electricSharePct = 25.0, wearPerKm = 0.1)
        assertEquals(0.5, p.perKm!!, 1e-9); assertEquals(0.3, p.copy(engine = Engine.ELECTRIC).perKm!!, 1e-9)
        assertEquals(0.1 + .4 * .75 + .2 * .25, p.copy(engine = Engine.HYBRID).perKm!!, 1e-9)
        assertEquals(0.7, p.copy(engine = Engine.MANUAL, manualPerKm = 0.6).perKm!!, 1e-9)
    }

    @Test fun `worst rating prevails`() {
        val t = Thresholds(2.0, 1.0, 60.0, 40.0)
        assertEquals(Rating.BAD, MetricsEngine.rate(3.0, 30.0, t)); assertEquals(Rating.OK, MetricsEngine.rate(3.0, 45.0, t))
        assertEquals(Rating.GOOD, MetricsEngine.rate(3.0, 30.0, t.copy(rateBy = RateBy.KM)))
    }

    @Test fun `nothing is assumed when nothing was entered`() {
        assertNull(CostProfile().perKm); assertNull(CostProfile(litresPer100 = 7.0).perKm)
        assertNull(CostProfile(Engine.HYBRID, 7.0, 8.0, 17.0, 1.0).perKm)
        val m = MetricsEngine.compute(offer, CostProfile(), Thresholds())
        assertNull(m.cost); assertNull(m.profit); assertNull(m.profitPerKm); assertEquals(Rating.UNKNOWN, m.rating)
        assertFalse(Warning.FAR_PICKUP in m.warnings); assertNotNull(m.perKm)
    }

    @Test fun `one axis is enough for a rating`() {
        assertEquals(Rating.GOOD, MetricsEngine.rate(3.0, 10.0, Thresholds(goodPerKm = 2.0)))
        assertEquals(Rating.BAD, MetricsEngine.rate(1.0, 10.0, Thresholds(goodPerKm = 2.0)))
        assertEquals(Rating.UNKNOWN, MetricsEngine.rate(1.0, 10.0, Thresholds(goodPerKm = 2.0, rateBy = RateBy.HOUR)))
    }

    @Test fun `avoid areas match whole words without diacritics`() {
        fun hit(term: String, o: Offer = offer) = Warning.AVOID_AREA in MetricsEngine.compute(o, costs, Thresholds(), w = WarningRules(avoid = listOf(term))).warnings
        assertTrue(hit("militari")); assertTrue(hit("BUCUREȘTI")); assertFalse(hit("Milita")); assertFalse(hit(" "))
    }

    @Test fun `zero distance gives no infinities`() {
        val m = MetricsEngine.compute(offer.copy(pickup = Leg(0, 0.0), trip = Leg(0, 0.0)), costs, Thresholds())
        assertNull(m.perKm); assertNull(m.perHour)
    }

    @Test fun `tells which filters fail`() {
        val o = Offer(Platform.BOLT, 20.0, "RON", Leg(5, 2.0), Leg(20, 18.0), pickupAddress = "Strada X, Ghiroda")
        assertEquals(listOf(Filter.MAX_KM, Filter.MIN_PER_KM), MetricsEngine.compute(o, CostProfile(), Thresholds(), Filters(maxMin = 60.0, maxKm = 15.0, minPerKm = 2.0, minProfit = 5.0)).fails)
        assertEquals(emptyList(), MetricsEngine.compute(o, CostProfile(), Thresholds()).fails)
    }

    @Test fun `a client in another town is told only when asked for and certain`() {
        fun warned(a: String?, w: WarningRules) = Warning.OTHER_TOWN in MetricsEngine.compute(Offer(Platform.BOLT, 20.0, "RON", Leg(5, 2.0), Leg(20, 8.0), pickupAddress = a), CostProfile(), Thresholds(), w = w).warnings
        val on = WarningRules(licenceOn = true, licence = listOf("Timișoara"))
        assertTrue(warned("Strada X, Ghiroda", on)); assertFalse(warned("Strada X, Timisoara", on)); assertFalse(warned("Strada X", on)); assertFalse(warned(null, on))
        assertFalse(warned("Strada X, Ghiroda", on.copy(licenceOn = false))); assertFalse(warned("Strada X, Ghiroda", on.copy(licence = emptyList())))
    }
}
