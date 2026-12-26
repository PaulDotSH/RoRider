// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.engine

import kotlinx.serialization.Serializable

@Serializable enum class Engine { FUEL, ELECTRIC, HYBRID, MANUAL }

/** Only what the driver typed in. Nothing is assumed: with a needed value missing, the cost is unknown. */
@Serializable
data class CostProfile(
    val engine: Engine = Engine.FUEL,
    val litresPer100: Double? = null,
    val pricePerLitre: Double? = null,
    val kwhPer100: Double? = null,
    val pricePerKwh: Double? = null,
    val chargingLossPct: Double? = null,
    /** Plug-in hybrid: share of the distance driven on battery. */
    val electricSharePct: Double? = null,
    val manualPerKm: Double? = null,
    val wearPerKm: Double? = null,
    val commissionPct: Double = 0.0,
) {
    val perKm: Double? get() {
        val fuel = if (litresPer100 != null && pricePerLitre != null) litresPer100 / 100 * pricePerLitre else null
        val power = if (kwhPer100 != null && pricePerKwh != null) kwhPer100 / 100 * pricePerKwh / (1 - (chargingLossPct ?: 0.0).coerceIn(0.0, 90.0) / 100) else null
        val share = electricSharePct?.let { it.coerceIn(0.0, 100.0) / 100 }
        val drive = when (engine) {
            Engine.FUEL -> fuel
            Engine.ELECTRIC -> power
            Engine.HYBRID -> if (fuel != null && power != null && share != null) fuel * (1 - share) + power * share else null
            Engine.MANUAL -> manualPerKm
        }
        return drive?.let { it + (wearPerKm ?: 0.0) }
    }
}

@Serializable enum class RateBy { WORST, KM, HOUR }

/** A null limit is not set; an offer is rated only against limits that are. */
@Serializable
data class Thresholds(
    val goodPerKm: Double? = null,
    val okPerKm: Double? = null,
    val goodPerHour: Double? = null,
    val okPerHour: Double? = null,
    val rateBy: RateBy = RateBy.WORST,
)

/** A null limit is switched off. */
@Serializable
data class Filters(
    val maxMin: Double? = null,
    val maxKm: Double? = null,
    val minPerKm: Double? = null,
    val minPerHour: Double? = null,
    val minProfit: Double? = null,
) {
    val any get() = listOf(maxMin, maxKm, minPerKm, minPerHour, minProfit).any { it != null }
}

@Serializable
data class WarningRules(
    val maxPickupKm: Double? = null,
    val minFare: Double? = null,
    /** Areas to avoid, matched against pickup and destination text. */
    val avoid: List<String> = emptyList(),
    /** Warn when the client waits in a town that is not in [licence]. */
    val licenceOn: Boolean = false,
    val licence: List<String> = emptyList(),
)

enum class Rating { BAD, OK, GOOD, UNKNOWN }

enum class Warning { PARTIAL, VERIFY, FAR_PICKUP, PICKUP_LONGER_THAN_TRIP, LOW_FARE, AVOID_AREA, STOPS, LOSS, OTHER_TOWN }

enum class Filter { MAX_MIN, MAX_KM, MIN_PER_KM, MIN_PER_HOUR, MIN_PROFIT }

data class Metrics(
    val net: Double,
    val totalKm: Double?,
    val totalMin: Int?,
    val perKm: Double?,
    val perMin: Double?,
    val perHour: Double?,
    val cost: Double?,
    val profit: Double?,
    val profitPerKm: Double?,
    val profitPerHour: Double?,
    val rating: Rating,
    /** Null when no filter is on, or when a filtered value is unknown. */
    val passes: Boolean?,
    val warnings: List<Warning>,
    /** The filters this offer does not meet, in the order they are set. */
    val fails: List<Filter> = emptyList(),
)

object MetricsEngine {
    fun compute(o: Offer, costs: CostProfile, t: Thresholds, f: Filters = Filters(), w: WarningRules = WarningRules()): Metrics {
        val net = o.fare * (1 - costs.commissionPct.coerceIn(0.0, 100.0) / 100) - o.toll
        val km = o.totalKm?.takeIf { it > 0 }
        val min = o.totalMin?.takeIf { it > 0 }
        // The car costs lei, which cannot be taken from another currency.
        val cost = costs.perKm?.takeIf { o.currency == "RON" }?.let { c -> km?.let { it * c } }
        val profit = cost?.let { net - it }
        val perKm = km?.let { net / it }
        val perHour = min?.let { net * 60 / it }
        // Lei thresholds say nothing about a fare in another currency.
        val rating = if (o.currency != "RON") Rating.UNKNOWN else rate(perKm, perHour, t)

        val checks = listOf(
            f.maxMin?.let { max -> Filter.MAX_MIN to min?.let { it <= max } },
            f.maxKm?.let { max -> Filter.MAX_KM to km?.let { it <= max } },
            f.minPerKm?.let { m -> Filter.MIN_PER_KM to perKm?.let { it >= m } },
            f.minPerHour?.let { m -> Filter.MIN_PER_HOUR to perHour?.let { it >= m } },
            f.minProfit?.let { m -> Filter.MIN_PROFIT to profit?.let { it >= m } },
        ).filterNotNull()
        val passes = when {
            checks.isEmpty() -> null
            checks.any { it.second == false } -> false
            checks.any { it.second == null } -> null
            else -> true
        }
        val warnings = buildList {
            if (Issue.PARTIAL in o.issues) add(Warning.PARTIAL)
            if (Issue.SUSPECT in o.issues) add(Warning.VERIFY)
            if (avoided(o, w.avoid)) add(Warning.AVOID_AREA)
            if (w.licenceOn && Places.isHome(o.pickupAddress, w.licence) == false) add(Warning.OTHER_TOWN)
            if (profit != null && profit <= 0) add(Warning.LOSS)
            if (w.maxPickupKm != null && o.pickup != null && o.pickup.km > w.maxPickupKm) add(Warning.FAR_PICKUP)
            if (o.pickup != null && o.trip != null && o.pickup.km > o.trip.km) add(Warning.PICKUP_LONGER_THAN_TRIP)
            if (w.minFare != null && net < w.minFare) add(Warning.LOW_FARE)
            if (o.stops > 0) add(Warning.STOPS)
        }
        return Metrics(
            net, km, min, perKm, min?.let { net / it }, perHour, cost, profit,
            if (km != null && profit != null) profit / km else null, if (min != null && profit != null) profit * 60 / min else null,
            rating, passes, warnings, checks.filter { it.second == false }.map { it.first },
        )
    }

    fun rate(perKm: Double?, perHour: Double?, t: Thresholds): Rating {
        /** Null when no limit is set on this axis. */
        fun level(v: Double?, good: Double?, ok: Double?): Rating? = when {
            good == null && ok == null -> null
            v == null -> Rating.UNKNOWN
            good != null && v >= good -> Rating.GOOD
            ok != null && v >= ok -> Rating.OK
            else -> Rating.BAD
        }
        val k = level(perKm, t.goodPerKm, t.okPerKm)
        val h = level(perHour, t.goodPerHour, t.okPerHour)
        return when (t.rateBy) {
            RateBy.KM -> k
            RateBy.HOUR -> h
            RateBy.WORST -> if (k == Rating.UNKNOWN || h == Rating.UNKNOWN) Rating.UNKNOWN else listOfNotNull(k, h).minOrNull()
        } ?: Rating.UNKNOWN
    }

    /** Whole-word match without diacritics: "Militari" matches "Militari, Bucuresti" but not "Militarilor". */
    private fun avoided(o: Offer, terms: List<String>): Boolean {
        val where = " " + words(listOfNotNull(o.pickupAddress, o.destAddress).joinToString(" ; ")) + " "
        return terms.map(::words).any { it.isNotEmpty() && where.contains(" $it ") }
    }

    internal fun words(s: String) = OfferParser.normalize(s).replace(Regex("[^a-z0-9]+"), " ").trim()
}
