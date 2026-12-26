// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.engine

import kotlin.math.roundToInt

/**
 * One per driver app. Follows its ride screens after an offer was accepted. It answers two questions the offer itself cannot:
 * how long the ride really took, and whether an offer shown during it was accepted too.
 * It answers only from what was on screen; when something may have happened out of sight, it stays silent.
 */
class RideWatch(private val maxGapMs: Long = 40_000, private val confirmMs: Long = 60_000, private val forgetMs: Long = 3_600_000) {
    sealed interface Event {
        /** Minutes from acceptance to the end. */
        data class Ended(val id: Long, val min: Int) : Event
        /** [next]: it came after the previous ride was over, so it is a ride of its own and not a second one. */
        data class Accepted(val id: Long, val next: Boolean = false) : Event
        data class Refused(val id: Long) : Event
    }

    private enum class Phase { PICKUP, TRIP }
    private class Ride(val id: Long, val offer: Offer, val start: Long)
    private class Candidate(val id: Long, val offer: Offer, var at: Long, val textBefore: String, var afterEnd: Boolean) {
        /** Something may have been missed since this offer. */
        var gap = false
        /** Seen something that could be a second pickup. */
        var hint = false
        var tripSeen = false
    }

    /** A ride is on, or ended too recently to be sure. */
    var riding = false; private set
    /** Null when the acceptance was not seen, or once a second ride makes its end unclear. */
    private var ride: Ride? = null
    private val open = mutableListOf<Candidate>()
    private var phase: Phase? = null
    private var pickupReadable = false
    private var matched = false
    private var text = ""
    /** Last time the app was on screen. */
    var lastSeen = 0L; private set
    private var lastTrip = 0L
    /** First screen without a ride. Null while the ride is on. */
    private var away: Long? = null
    private var endMissed = false
    private var notTrip: Long? = null

    fun accepted(now: Long, id: Long, o: Offer) {
        val seenNow = if (riding) phase to pickupReadable else null
        reset(now)
        ride = Ride(id, o, now)
        // The very screen that proved the acceptance has already been read.
        seenNow?.let { (p, r) -> if (p == Phase.PICKUP) { phase = p; pickupReadable = r } }
    }

    /** An offer appeared during a ride. */
    fun offered(now: Long, id: Long, o: Offer): List<Event> {
        // The offer can tell of a ride that was never seen, for example after a restart.
        if (!riding) reset(now)
        // Shown again, so it had not been accepted the first time.
        val before = open.filter { it.offer.sameAs(o) }
        open -= before.toSet()
        open += Candidate(id, o, now, text, afterEnd = away != null && phase == Phase.TRIP)
        return before.map { Event.Refused(it.id) }
    }

    /** A ride in the other app ran at the same time, so the time of this one says nothing about its offer. */
    fun overlapped() { ride = null }

    /** The app has been out of sight for so long that the ride is surely another one, or over. */
    fun expire(now: Long) { if (riding && now - lastSeen > forgetMs) { riding = false; ride = null; open.clear() } }

    fun read(now: Long, r: Reading, lines: List<String>): List<Event> {
        val out = mutableListOf<Event>()
        if (r is Reading.Found) {
            open.firstOrNull { it.offer.sameAs(r.offer) }?.at = now
            see(now)
            return out
        }
        if (r is Reading.OnTrip) {
            if (!riding) reset(now)
            see(now)
            onRide(now, " " + MetricsEngine.words(lines.joinToString(" ; ")) + " ", out)
        } else if (riding && (r as Reading.Nothing).why == Why.NOT_AN_OFFER) offRide(now, out)
        return out
    }

    private fun onRide(now: Long, t: String, out: MutableList<Event>) {
        val p = when { START.containsMatchIn(t) == END.containsMatchIn(t) -> null; START.containsMatchIn(t) -> Phase.PICKUP; else -> Phase.TRIP }
        val nowMatched = MATCHED.containsMatchIn(t)
        for (c in open.toList()) {
            if (now - c.at >= 10_000 && addressSeen(c, t)) take(c, out)
            else if (nowMatched && !matched && now - c.at <= 10_000 && c === open.last()) take(c, out)
        }
        // The previous ride was over when this offer came. If its end button is back, it was not over after all.
        open.lastOrNull { it.afterEnd }?.let { c ->
            val since = notTrip
            if (p == Phase.TRIP) { c.afterEnd = false; notTrip = null }
            else if (since == null) notTrip = now
            else if (now - since >= 5_000) {
                open.remove(c); out += Event.Accepted(c.id, next = true)
                val left = open.toList(); accepted(c.at, c.id, c.offer); open += left.onEach { it.gap = true }
                lastSeen = now; lastTrip = now
            }
        }
        // Waiting for a client again after a ride was under way: another ride has begun.
        if (phase == Phase.TRIP && p == Phase.PICKUP && open.none { it.afterEnd }) open.let { l ->
            // A second ride whose offer was never seen: the end will not be that of the first.
            if (l.isEmpty()) ride = null
            else if (l.size == 1 && !l[0].gap) take(l[0], out) else l.forEach { it.hint = true }
        }
        // May be the next pickup or a stop on the way; either way, a refusal can no longer be proven.
        if (phase == Phase.TRIP && ARRIVED.containsMatchIn(t)) open.forEach { it.hint = true }
        if (p != null) phase = p
        if (p == Phase.PICKUP) pickupReadable = true
        if (p == Phase.TRIP) open.forEach { it.tripSeen = true }
        matched = nowMatched; text = t; lastTrip = now; away = null; endMissed = false
    }

    private fun offRide(now: Long, out: MutableList<Event>) {
        val a = away
        if (now - (if (a == null) lastTrip else lastSeen) > maxGapMs) endMissed = true
        see(now); matched = false
        // A message or a menu can cover the ride for a moment, so the end must last.
        if (a == null) { away = now; return }
        if (now - a < confirmMs || open.any { it.afterEnd && now - it.at < confirmMs }) return
        for (c in open.toList()) {
            // No second pickup between this offer and the end, on an app whose pickup screen can be recognised.
            val proven = !c.gap && !c.hint && (c.afterEnd || (c.tripSeen && pickupReadable))
            if (proven) { open.remove(c); out += Event.Refused(c.id) }
        }
        ride?.let { if (!endMissed && open.isEmpty()) out += Event.Ended(it.id, ((a - it.start) / 60_000.0).roundToInt()) }
        riding = false; ride = null; open.clear()
    }

    private fun take(c: Candidate, out: MutableList<Event>) { open.remove(c); ride = null; out += Event.Accepted(c.id) }

    private fun see(now: Long) {
        if (now - lastSeen > maxGapMs) open.forEach { it.gap = true }
        lastSeen = now
    }

    private fun reset(now: Long) {
        riding = true; ride = null; open.clear(); phase = null; pickupReadable = false; matched = false; text = ""
        lastSeen = now; lastTrip = now; away = null; endMissed = false; notTrip = null
    }

    /** Street and number of the offer, new on the ride screen. A street alone also shows up in driving directions. */
    private fun addressSeen(c: Candidate, t: String): Boolean {
        val known = listOfNotNull(ride?.offer?.pickupAddress, ride?.offer?.destAddress).map(::street)
        return listOfNotNull(c.offer.pickupAddress, c.offer.destAddress).map(::street)
            .any { s -> s.any(Char::isDigit) && s.count(Char::isLetter) >= 5 && s !in known && " $s " in t && " $s " !in c.textBefore }
    }
    private fun street(a: String) = MetricsEngine.words(a.substringBefore(','))

    companion object {
        /** True when the text itself tells which part of a ride this is. */
        fun names(lines: List<String>): Boolean = MetricsEngine.words(lines.joinToString(" ; ")).let { START.containsMatchIn(it) || END.containsMatchIn(it) }

        private val START = Regex("""\b(incepe cursa|start trip)\b""")
        private val END = Regex("""\b(finalizeaza cursa|end trip)\b""")
        private val ARRIVED = Regex("""\b(am ajuns|ai ajuns la pasager|arrived)\b""")
        private val MATCHED = Regex("""\basociat cursei\b""")
    }
}
