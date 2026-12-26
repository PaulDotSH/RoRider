package cmmh.rorider.engine

import cmmh.rorider.engine.RideWatch.Event
import kotlin.test.*

class RideWatchTest {
    private val a = Offer(Platform.BOLT, 20.0, "RON", Leg(3, 1.0), Leg(10, 5.0), "Strada Unu 1, Timișoara", "Strada Doi 2, Timișoara")
    private val b = Offer(Platform.BOLT, 30.0, "RON", Leg(4, 2.0), Leg(12, 6.0), "Strada Trei 3, Timișoara", "Strada Patru 4, Timișoara")
    private val c = b.copy(fare = 33.0, pickupAddress = "Strada Cinci 5, Timișoara", destAddress = "Strada Șase 6, Timișoara")
    private val w = RideWatch()
    private var now = 0L
    private val seen = mutableListOf<Event>()

    private val toClient = listOf("Navighează", "Am ajuns"); private val waiting = listOf("Începe cursa"); private val driving = listOf("Finalizează cursa")
    /** Reads the same screen every 15 seconds. */
    private fun screen(sec: Int, lines: List<String>?) = repeat(sec / 15) {
        now += 15_000; seen += w.read(now, if (lines == null) Reading.Nothing(Why.NOT_AN_OFFER) else Reading.OnTrip, lines.orEmpty())
    }
    private fun offer(o: Offer, id: Long) { now += 1000; seen += w.read(now, Reading.Found(o), emptyList()); w.offered(now, id, o); now += 5000; w.read(now, Reading.Found(o), emptyList()) }
    private fun start() { w.accepted(0, 1, a); screen(120, toClient); screen(60, waiting) }

    @Test fun `times a ride seen to its end`() {
        start(); screen(600, driving); screen(90, null)
        assertEquals(listOf<Event>(Event.Ended(1, 13)), seen); assertFalse(w.riding)
    }

    @Test fun `a second pickup means the offer was accepted`() {
        start(); screen(300, driving); offer(b, 2); screen(120, driving); screen(60, toClient); screen(30, waiting); screen(300, driving); screen(90, null)
        assertEquals(listOf<Event>(Event.Accepted(2)), seen)
    }

    @Test fun `the new address means it was accepted`() {
        start(); screen(60, driving); offer(b, 2); screen(30, driving + "Urmează: Strada Trei 3")
        assertEquals(listOf<Event>(Event.Accepted(2)), seen)
    }

    @Test fun `a street without its number proves nothing`() {
        start(); screen(60, driving); offer(b, 2); screen(30, driving + "Strada Trei" + "Strada Trei 31"); assertTrue(seen.isEmpty())
    }

    @Test fun `an address shared with the first ride proves nothing`() {
        start(); offer(b.copy(pickupAddress = a.destAddress), 2); screen(60, driving + "Strada Doi 2"); assertTrue(seen.isEmpty())
    }

    @Test fun `the matched notice right after the offer means accepted`() {
        start(); screen(60, driving); offer(b, 2); now += 2000; seen += w.read(now, Reading.OnTrip, listOf("Asociat cursei")); assertEquals(listOf<Event>(Event.Accepted(2)), seen)
    }

    @Test fun `no second pickup until the end means refused, and the ride is still timed`() {
        start(); screen(300, driving); offer(b, 2); offer(c, 3); screen(300, driving); screen(90, null)
        assertEquals(listOf(Event.Refused(2), Event.Refused(3), Event.Ended(1, 13)), seen)
    }

    @Test fun `out of sight, it stays unknown`() {
        start(); screen(60, driving); offer(b, 2); now += 300_000; screen(60, driving); screen(90, null); assertTrue(seen.isEmpty()); assertFalse(w.riding)
    }

    @Test fun `two offers and one more ride stay unknown without an address`() {
        start(); screen(60, driving); offer(b, 2); offer(c, 3); screen(60, driving); screen(30, waiting); screen(60, driving); screen(90, null); assertTrue(seen.isEmpty())
    }

    @Test fun `never refused when the app's pickup screen was not recognised`() {
        w.accepted(0, 1, a); screen(120, driving); offer(b, 2); screen(120, driving); screen(90, null); assertTrue(seen.isEmpty())
    }

    @Test fun `a stop on the way is not taken for a refusal or a ride`() {
        start(); screen(60, driving); offer(b, 2); screen(30, toClient); screen(60, driving); screen(90, null); assertTrue(seen.isEmpty())
    }

    @Test fun `a menu during the ride does not end it`() {
        start(); screen(60, driving); screen(30, null); assertTrue(w.riding); offer(b, 2); screen(60, driving); screen(90, null)
        assertEquals(listOf(Event.Refused(2), Event.Ended(1, 6)), seen)
    }

    @Test fun `an offer right after the ride is a ride of its own`() {
        start(); screen(60, driving); screen(15, null); offer(b, 2); screen(60, toClient); screen(30, waiting); screen(300, driving); screen(90, null)
        assertEquals(listOf(Event.Accepted(2, next = true), Event.Ended(2, 7)), seen)
    }

    @Test fun `an offer right after the ride, then nothing, was refused`() {
        start(); screen(60, driving); screen(15, null); offer(b, 2); screen(90, null); assertEquals(listOf(Event.Refused(2), Event.Ended(1, 4)), seen)
    }

    @Test fun `a ride in the other app at the same time makes the time useless`() { start(); w.overlapped(); screen(60, driving); screen(90, null); assertTrue(seen.isEmpty()); assertFalse(w.riding) }

    @Test fun `forgets a ride out of sight for an hour`() { start(); w.expire(now + 1_800_000); assertTrue(w.riding); w.expire(now + 3_700_000); assertFalse(w.riding) }

    @Test fun `gives up on the time when the end was out of sight`() { start(); now += 600_000; screen(90, null); assertTrue(seen.isEmpty()); assertFalse(w.riding) }

    @Test fun `a second ride nobody saw offered spoils the time of the first`() { start(); screen(300, driving); screen(60, waiting); screen(300, driving); screen(90, null); assertTrue(seen.isEmpty()) }

    @Test fun `shown again means it was not accepted the first time`() { start(); screen(30, driving); offer(b, 2); screen(30, driving); assertEquals(listOf<Event>(Event.Refused(2)), w.offered(now, 3, b)) }

    @Test fun `an offer for the next ride tells that a ride is on`() {
        w.offered(0, 2, b); assertTrue(w.riding); screen(30, driving); screen(30, waiting); assertEquals(listOf<Event>(Event.Accepted(2)), seen)
    }
}
