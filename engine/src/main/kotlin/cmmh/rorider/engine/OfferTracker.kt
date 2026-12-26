// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.engine

/**
 * One per driver app. Decides when the card appears, changes and goes away. Time is passed in, so every rule is testable.
 */
class OfferTracker(private val graceMs: Long = 1500, private val confirmMs: Long = 300) {
    sealed interface Action {
        data object None : Action
        /** [repeat]: it flickered away for a moment, so do not log or announce it again. */
        data class Show(val offer: Offer, val repeat: Boolean = false) : Action
        /** The same offer, read more completely. [completed]: only now are its figures known. */
        data class Update(val offer: Offer, val completed: Boolean = false) : Action
        /** [accepted] is null when the screen does not tell. */
        /** [late]: a ride began some time after the offer went, so only the driver can tell. */
        data class Gone(val offer: Offer, val accepted: Boolean?, val late: Boolean = false) : Action
        /** Read again after this delay: the reading needs confirming. */
        data class Recheck(val delayMs: Long) : Action
    }

    var current: Offer? = null; private set
    var visible = false; private set
    private var lastSeen = 0L
    private var shownAt = 0L
    private var pending: Offer? = null
    private var pendingSince = 0L
    /** Last offer that ended, so its last frames do not bring it back. */
    private var ended: Offer? = null
    private var endedAt = 0L
    private var endedDismissed = false
    /** It went away without a word. The ride screen can still tell: the app may need a moment to open it. */
    private var endedOpen = false
    /** The current offer came during a ride, so the ride screen says nothing about it. [RideWatch] finds out. */
    var offeredOnTrip = false; private set

    fun read(now: Long, reading: Reading, maxVisibleMs: Long, riding: Boolean = false): Action {
        val offer = (reading as? Reading.Found)?.offer
        if (offer == null) {
            pending = null
            val cur = current
            if (reading is Reading.OnTrip) {
                if (cur != null) return finish(now, if (offeredOnTrip) null else true)
                if (endedOpen && now - endedAt < ASK_MS) {
                    endedOpen = false
                    return if (now - endedAt < LATE_MS) Action.Gone(ended!!, true) else Action.Gone(ended!!, null, late = true)
                }
                return Action.None
            }
            if (cur == null) return Action.None
            return if (now - lastSeen >= graceMs) finish(now, null) else Action.Recheck(graceMs - (now - lastSeen))
        }

        val cur = current
        if (cur != null && cur.sameAs(offer)) {
            lastSeen = now
            if (visible && now - shownAt >= maxVisibleMs) visible = false
            val better = merge(cur, offer)
            if (better == cur) return Action.None
            current = better
            return Action.Update(better, Issue.PARTIAL in cur.issues && Issue.PARTIAL !in better.issues)
        }
        // A half-read offer is usually a screen still being drawn.
        if (Issue.PARTIAL in offer.issues) {
            val p = pending
            if (p == null || !p.sameAs(offer)) { pending = offer; pendingSince = now; return Action.Recheck(confirmMs) }
            if (now - pendingSince < confirmMs) return Action.Recheck(confirmMs - (now - pendingSince))
        }
        pending = null
        val repeat = ended?.sameAs(offer) == true && now - endedAt < 8_000
        current = offer
        lastSeen = now
        shownAt = now
        visible = !(repeat && endedDismissed)
        // Once another offer was up, the old one is no flicker: what follows would be written on the wrong offer.
        if (!repeat) ended = null
        offeredOnTrip = riding || offer.next
        return Action.Show(offer, repeat)
    }

    /** The driver tapped the card; it stays away until a different offer appears. */
    fun dismiss() { visible = false }

    /** The driver app is no longer on screen. */
    fun left(now: Long): Action {
        pending = null
        return if (current != null) finish(now, null) else Action.None
    }

    private fun finish(now: Long, accepted: Boolean?): Action {
        val o = current!!
        endedDismissed = !visible
        current = null; visible = false; ended = o; endedAt = now; endedOpen = accepted == null && !offeredOnTrip
        return Action.Gone(o, accepted)
    }

    private fun merge(a: Offer, b: Offer): Offer {
        val m = a.copy(
            pickup = a.pickup ?: b.pickup, trip = a.trip ?: b.trip,
            pickupAddress = longer(a.pickupAddress, b.pickupAddress), destAddress = longer(a.destAddress, b.destAddress),
            product = a.product ?: b.product, multiplier = a.multiplier ?: b.multiplier, freeToRefuse = a.freeToRefuse || b.freeToRefuse,
        )
        return if (m.pickup != null && m.trip != null && Issue.PARTIAL in m.issues) m.copy(issues = b.issues - Issue.PARTIAL) else m
    }

    private companion object {
        /** Until then the ride can only be the one just offered. */
        const val LATE_MS = 15_000L
        /** Until then it probably is, which is not enough to record it: the driver is asked. */
        const val ASK_MS = 60_000L
    }

    private fun longer(a: String?, b: String?) = if ((b?.length ?: 0) > (a?.length ?: 0)) b else a
}
