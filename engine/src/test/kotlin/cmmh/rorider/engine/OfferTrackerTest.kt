package cmmh.rorider.engine

import cmmh.rorider.engine.OfferTracker.Action
import kotlin.test.*

class OfferTrackerTest {
    private val a = Offer(Platform.BOLT, 20.0, "RON", Leg(3, 1.0), Leg(10, 5.0))
    private val b = a.copy(fare = 25.0)
    private val none = Reading.Nothing(Why.NOT_AN_OFFER)
    private val t = OfferTracker()
    private fun see(now: Long, o: Offer) = t.read(now, Reading.Found(o), 30_000)
    private fun lose(now: Long, r: Reading = none) = t.read(now, r, 30_000)

    @Test fun `shows once, survives churn, then goes`() {
        assertEquals(Action.Show(a), see(0, a)); assertEquals(Action.None, see(200, a))
        assertEquals(Action.Recheck(1300), lose(400)); assertEquals(Action.None, see(600, a))
        assertIs<Action.Recheck>(lose(1000)); assertEquals(Action.Gone(a, null), lose(2200)); assertFalse(t.visible)
    }

    @Test fun `price change is a new offer`() { see(0, a); assertEquals(Action.Show(b), see(100, b)) }

    @Test fun `dismissed stays away until another offer, even after a flicker`() {
        see(0, a); t.dismiss(); see(500, a); assertFalse(t.visible)
        lose(2100); assertEquals(Action.Show(a, repeat = true), see(3000, a)); assertFalse(t.visible)
        see(3100, b); assertTrue(t.visible)
    }

    @Test fun `flicker is a repeat, a later copy is new`() {
        see(0, a); lose(1600); assertEquals(Action.Show(a, true), see(2000, a)); lose(4000); assertEquals(Action.Show(a, false), see(60_000, a))
    }

    @Test fun `an offer that returns after another one is not that other one`() {
        see(0, a); lose(1600); see(2000, b); assertEquals(Action.Show(a, repeat = false), see(3000, a))
    }

    @Test fun `partial waits for a second look and is completed later`() {
        val p = a.copy(trip = null, issues = setOf(Issue.PARTIAL))
        assertEquals(Action.Recheck(300), see(0, p)); assertEquals(Action.Show(p), see(300, p))
        val full = assertIs<Action.Update>(see(500, a)).offer
        assertEquals(6.0, full.totalKm); assertTrue(full.issues.isEmpty())
    }

    @Test fun `partial then complete shows only the complete one`() {
        see(0, a.copy(trip = null, issues = setOf(Issue.PARTIAL))); assertEquals(Action.Show(a), see(150, a))
    }

    @Test fun `acceptance is known only when no ride was on`() {
        see(0, a); assertEquals(Action.Gone(a, true), lose(500, Reading.OnTrip))
        t.read(60_000, Reading.Found(b), 30_000, riding = true); assertTrue(t.offeredOnTrip); assertEquals(Action.Gone(b, null), lose(60_500, Reading.OnTrip))
    }

    @Test fun `the ride screen may come a moment after the offer is gone`() {
        see(0, a); t.left(1000); assertEquals(Action.Gone(a, true), lose(6000, Reading.OnTrip)); assertEquals(Action.None, lose(7000, Reading.OnTrip))
        see(80_000, b); t.left(81_000); assertEquals(Action.Gone(b, null, late = true), lose(120_000, Reading.OnTrip), "only the driver knows"); assertEquals(Action.None, lose(121_000, Reading.OnTrip))
        see(130_000, b); t.left(131_000); assertEquals(Action.None, lose(195_000, Reading.OnTrip), "too late to tell")
        t.read(200_000, Reading.Found(a), 30_000, riding = true); t.left(201_000); assertEquals(Action.None, lose(202_000, Reading.OnTrip), "a ride was on already")
    }

    @Test fun `an offer for the next ride is never taken for accepted by itself`() {
        see(0, a.copy(next = true)); assertTrue(t.offeredOnTrip); assertEquals(Action.Gone(a.copy(next = true), null), lose(500, Reading.OnTrip))
    }

    @Test fun `tells when the figures become known`() {
        val p = a.copy(trip = null, issues = setOf(Issue.PARTIAL)); see(0, p); see(300, p); assertTrue(assertIs<Action.Update>(see(500, a)).completed)
    }

    @Test fun `hides after the maximum time`() { see(0, a); see(29_000, a); assertTrue(t.visible); see(30_000, a); assertFalse(t.visible) }

    @Test fun `leaving the app hides`() { see(0, a); assertEquals(Action.Gone(a, null), t.left(100)); assertEquals(Action.None, t.left(200)) }
}
