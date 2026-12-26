// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.engine

enum class Platform(val label: String, val packageName: String?) {
    BOLT("Bolt", "ee.mtakso.driver"),
    UBER("Uber", "com.ubercab.driver"),
    /** Test mode and imported screenshots: rules of both platforms apply. */
    OTHER("Test", null);

    companion object {
        fun of(packageName: CharSequence?): Platform? =
            entries.firstOrNull { it.packageName != null && it.packageName.contentEquals(packageName) }
    }
}

enum class Source { TREE, OCR }

data class Leg(val min: Int, val km: Double)

enum class Issue {
    /** The pickup or the trip leg is not on screen, so rates cannot be known. */
    PARTIAL,
    /** Implausible speed or fare: probably a misread digit. */
    SUSPECT,
    /** An OCR character was repaired (O -> 0, l -> 1). */
    CORRECTED,
}

data class Offer(
    val platform: Platform,
    val fare: Double,
    val currency: String,
    val pickup: Leg?,
    val trip: Leg?,
    val pickupAddress: String? = null,
    val destAddress: String? = null,
    val product: String? = null,
    val multiplier: Double? = null,
    val toll: Double = 0.0,
    val stops: Int = 0,
    val cash: Boolean = false,
    /** The offer itself says it is for after the current ride. */
    val next: Boolean = false,
    /** The offer says that refusing it leaves the acceptance rate alone. */
    val freeToRefuse: Boolean = false,
    val source: Source = Source.TREE,
    val issues: Set<Issue> = emptySet(),
) {
    val totalKm: Double? get() = if (pickup != null && trip != null) pickup.km + trip.km else null
    val totalMin: Int? get() = if (pickup != null && trip != null) pickup.min + trip.min else null

    /** Same offer on screen? A missing leg matches anything, so a better read counts as an update. */
    fun sameAs(o: Offer): Boolean =
        platform == o.platform && currency == o.currency && cents(fare) == cents(o.fare) &&
            (pickup == null || o.pickup == null || pickup == o.pickup) &&
            (trip == null || o.trip == null || trip == o.trip)

    private fun cents(v: Double) = Math.round(v * 100)
}

sealed interface Reading {
    data class Found(val offer: Offer) : Reading
    /** The driver is matched to a ride or driving it. */
    data object OnTrip : Reading
    data class Nothing(val why: Why) : Reading
}

enum class Why { EMPTY, NOT_AN_OFFER, NO_PRICE, NO_LEGS }
