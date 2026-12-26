// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.engine

import java.text.Normalizer

/** Turns the ordered text lines of a driver-app screen into an [Offer]. Pure and stateless. */
object OfferParser {
    private const val NUM = """\d{1,3}(?:[., ]\d{3})+(?:[.,]\d{1,2})?|\d+(?:[.,]\d{1,2})?"""
    private const val CUR = """lei|leu|ron|eur|€|usd|\$|gbp|£|pln|zł|huf|ft|czk|kc|bgn"""
    private val PRICE_AFTER = Regex("""(?<![\d.,])($NUM)\s*($CUR)(?![a-z])""")
    private val PRICE_BEFORE = Regex("""(?<![a-z])($CUR|r)\s*($NUM)(?!\d)""")
    /** A lone "R" is money only with cents: "bl. R12" is a building. */
    private val CENTS = Regex("""[.,]\d{2}$""")
    /** Amounts that are never the fare: balances, extras already included, rates, tolls, tips. */
    private val NOT_FARE = Regex(
        """\b(bonus\w*|sold|balance|wallet|portofel|castiguri\w*|earnings|today|azi|astazi|bacsis\w*|tips?|toll|portagem|promo\w*|reducere|surge|holiday)\b""" +
            """|taxa de drum|(?<!tax )(?<!taxe )inclu(s|ded)|/\s*(km|h|ora|min)\b"""
    )
    private val TOLL = Regex("""taxa de drum|\btoll|portagem""")

    private const val HOURS = """(?:h|hr|hrs|ora|ore|hours?)\b\.?"""
    private const val TIME = """(?:(\d{1,2})\s*$HOURS\s*(?:si\s*)?)?(\d{1,3})\s*m[mn]?[i1l]n[a-z]*\.?"""
    private const val DIST = """(\d{1,4}(?:[.,]\s?\d{1,2})?)\s*(k\s?m|mi|m)\b"""
    /** Separator between time and distance: punctuation, line breaks, or a bullet OCR read as a letter. */
    private const val SEP = """(?:[^a-z0-9]{0,6}|\s[eo]\s)"""
    private val LEG = Regex("""(?<![\d.,:])(?:$TIME|(\d{1,2})\s*$HOURS)$SEP(?<![\d.,])$DIST""")
    private val LEG_REVERSED = Regex("""(?<![\d.,:])$DIST$SEP(?<![\d.,])$TIME""")

    private val PICKUP_AFTER = Regex("""^\W*(away|distanta|de dist)""")
    private val TRIP_AFTER = Regex("""^\W*trip\b""")
    private val TOTAL_AFTER = Regex("""^\W*total\b""")
    private val PICKUP_BEFORE = Regex("""\b(la|preluare|pickup)\W*$""")
    private val TRIP_BEFORE = Regex("""\b(cursa|calatorie|trip|durata de)\W*$""")
    private val TOTAL_BEFORE = Regex("""\btotal\W*$""")

    private val GATE = Regex("""accept|refuz|declin|respinge|potrivire|\bmatch\b|interesat|interested|castig net|net of service fee""")
    private val DEAD = Regex("""no longer available|nu mai (este|e) disponibil|another driver""")
    private val ON_TRIP = Regex(
        """asociat cursei|incepe navigarea|start navigation|\bnavigheaza\b|\bam ajuns\b|ai ajuns la pasager|\barrived\b|incepe cursa|start trip|finalizeaza cursa|end trip|anuleaza cursa|cancel trip"""
    )
    private val MULTIPLIER = Regex("""(?<![\d.,])(\d[.,]\d{1,2})\s*[x×](?![a-z])""")
    private val STOPS = Regex("""\b(\d)\s*(oprir|stops?\b)""")
    private val CASH = Regex("""\b(numerar|cash)\b""")
    private val CURRENT_DROPOFF = Regex("""destinatie curenta|current drop-?off|drop-?off curent""")
    private val NEXT = Regex("""urmatoarea cursa|\bnext (ride|trip)\b""")
    private val FREE = Regex("""\bnu[- ]?(ti|iti|va|vor)\b.{0,20}\bafecta\w*.{0,12}\brata de acceptare|(not|n't|n’t) affect (your )?acceptance rate""")
    private val PRODUCT = Regex(
        """^\W*(uber\s?x( priority| share)?|uber\s?green|uber\s?xl|uber\s?pet|uber\s?black|comfort|black|xl|economy|economic|premium|pet|business|electric|green|priority|lite|exec|van|bolt)\b\W*$""",
    )
    private val NOT_ADDRESS = Regex(
        """accept|refuz|declin|potrivire|\bmatch\b|cursa lunga|long trip|catre destinatia|toward|navigar|^\W*\d*\W*$|^\d{1,2}:\d{2}|★|\d+\s*(oprir|stops?\b)|exclusiv|numerar|\bcash\b|limited to|all caught up"""
    )

    private data class Price(val line: Int, val value: Double, val currency: String, val net: Boolean)
    private enum class Role { PICKUP, TRIP, TOTAL, UNKNOWN }
    private data class FoundLeg(val leg: Leg, val role: Role, val firstLine: Int, val lastLine: Int)

    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase().replace(SPACES, " ").trim()

    private val MARKS = Regex("""\p{Mn}+""")
    private val SPACES = Regex("""[\s\u00a0\u2007\u202f]+""")
    private val OCR_ZERO = Regex("""(?<=\d[.,]?)o(?=[\d.,)]|\s*(k?m|min|mins|lei|ron)\b)""")
    private val OCR_ONE = Regex("""(?<=[\s(]|^)[l|](?=[.,]?\d|\s*(min|h|hr|ora)\b)""")
    /** "11l.8" may be 11.8 or 111.8. */
    private val OCR_STRAY = Regex("""(?<=\d)[l|](?=[.,]\d)""")

    fun parse(platform: Platform, rawLines: List<String>, source: Source = Source.TREE): Reading {
        if (source == Source.OCR && rawLines.any { OCR_STRAY.containsMatchIn(normalize(it)) }) {
            // Take the reading that is physically possible, and still ask the driver to check it.
            val tries = listOf("1", "").map { fix -> parseLines(platform, rawLines.map { OCR_STRAY.replace(it, fix) }, source) }
            val best = tries.firstOrNull { it is Reading.Found && Issue.SUSPECT !in it.offer.issues && Issue.PARTIAL !in it.offer.issues } ?: tries[0]
            return if (best is Reading.Found) Reading.Found(best.offer.copy(issues = best.offer.issues + Issue.SUSPECT + Issue.CORRECTED)) else best
        }
        return parseLines(platform, rawLines, source)
    }

    private fun parseLines(platform: Platform, rawLines: List<String>, source: Source): Reading {
        val raw = rawLines.flatMap { it.split('\n') }.map { it.replace(SPACES, " ").trim() }.filter { it.isNotEmpty() }
        if (raw.isEmpty()) return Reading.Nothing(Why.EMPTY)
        var corrected = false
        val lines = raw.map { r ->
            val n = normalize(r)
            if (source == Source.TREE) n
            else n.replace(OCR_ZERO, "0").replace(OCR_ONE, "1").also { if (it != n) corrected = true }
        }
        val text = lines.joinToString("\n")
        val gate = GATE.containsMatchIn(text)
        if (DEAD.containsMatchIn(text)) return Reading.Nothing(Why.NOT_AN_OFFER)
        val hasButton = Regex("""accept|refuz|declin|potrivire|\bmatch\b""").containsMatchIn(text)
        if (!hasButton && ON_TRIP.containsMatchIn(text)) return Reading.OnTrip

        var legs = findLegs(text, lines)
        // Uber offers can be recognised by their labelled legs even when the button is cropped off.
        val labelled = legs.any { it.role == Role.PICKUP } && legs.any { it.role == Role.TRIP }
        if (!gate && !(labelled && platform != Platform.BOLT)) return Reading.Nothing(Why.NOT_AN_OFFER)

        val prices = findPrices(lines)
        if (prices.isEmpty()) return Reading.Nothing(Why.NO_PRICE)
        if (legs.isEmpty()) return Reading.Nothing(Why.NO_LEGS)

        val firstLeg = legs.first().firstLine
        val above = prices.filter { it.line <= firstLeg }
        // The day's earnings may sit at the top of the screen, so the fare is the closest amount above the legs.
        val price = above.lastOrNull { it.net } ?: above.lastOrNull() ?: prices.first()
        // A further price below the legs starts the next card of a list.
        val nextCard = prices.firstOrNull { it.line > firstLeg && it != price && !lines[it.line].contains("accept") }?.line
        if (nextCard != null) legs = legs.filter { it.lastLine < nextCard }

        val stops = STOPS.find(text)?.groupValues?.get(1)?.toInt() ?: 0
        val (pickup, trip) = assignRoles(legs, stops, CURRENT_DROPOFF.containsMatchIn(text))

        val end = nextCard ?: lines.size
        var pickupAddr = pickup?.let { addresses(raw, lines, it, legs, end).firstOrNull() }
        var destAddr = trip?.let { addresses(raw, lines, it, legs, end).firstOrNull() }
        if (pickup != null && trip == null) {
            destAddr = addresses(raw, lines, pickup, legs, end).getOrNull(1)
        } else if (trip?.role == Role.TOTAL) {
            // Delivery cards: one total, then pickup and drop-off.
            val both = addresses(raw, lines, trip, legs, end)
            pickupAddr = both.getOrNull(0); destAddr = both.getOrNull(1)
        }

        val pickupLeg = if (trip?.role == Role.TOTAL) Leg(0, 0.0) else pickup?.leg
        // Bolt trips with stops list one leg per stop.
        val tripLeg = trip?.leg
        val issues = buildSet {
            if (pickupLeg == null || tripLeg == null) add(Issue.PARTIAL)
            if (corrected) add(Issue.CORRECTED)
            // Several legs that nothing explains: only the first is counted, so the total may be too short.
            if (suspect(price, pickupLeg, tripLeg) || (stops == 0 && legs.size > (if (CURRENT_DROPOFF.containsMatchIn(text)) 3 else 2) && legs.all { it.role == Role.UNKNOWN })) add(Issue.SUSPECT)
        }
        val head = lines.subList(0, minOf(end, firstLeg + 1))
        return Reading.Found(
            Offer(
                platform = platform, fare = price.value, currency = price.currency,
                pickup = pickupLeg, trip = tripLeg,
                pickupAddress = pickupAddr, destAddress = destAddr,
                product = head.indices.firstOrNull { PRODUCT.containsMatchIn(lines[it]) }
                    ?.let { raw[it].trim { c -> !c.isLetterOrDigit() } },
                multiplier = MULTIPLIER.findAll(head.joinToString("\n")).map { it.groupValues[1].replace(',', '.').toDouble() }
                    .firstOrNull { it > 1.0 && it < 6.0 },
                toll = lines.firstOrNull { TOLL.containsMatchIn(it) }?.let { amounts(it).firstOrNull()?.first } ?: 0.0,
                stops = stops, next = NEXT.containsMatchIn(text) || CURRENT_DROPOFF.containsMatchIn(text), freeToRefuse = FREE.containsMatchIn(text), cash = CASH.containsMatchIn(text), source = source, issues = issues,
            )
        )
    }

    private fun findPrices(lines: List<String>): List<Price> = lines.flatMapIndexed { i, line ->
        if (NOT_FARE.containsMatchIn(line)) emptyList()
        else amounts(line).take(1).filter { (v, _) -> v in 1.0..20_000.0 }
            .map { (v, c) -> Price(i, v, c, Regex("""\bnet\b""").containsMatchIn(line)) }
    }

    private fun amounts(line: String): List<Pair<Double, String>> {
        fun ok(start: Int) = line.substring(0, start).trimEnd().lastOrNull() != '+'
        val after = PRICE_AFTER.findAll(line).filter { ok(it.range.first) }.map { money(it.groupValues[1]) to code(it.groupValues[2]) }.toList()
        return after.ifEmpty {
            PRICE_BEFORE.findAll(line).filter { ok(it.range.first) && (it.groupValues[1] != "r" || CENTS.containsMatchIn(it.groupValues[2])) }.map { money(it.groupValues[2]) to code(it.groupValues[1]) }.toList()
        }
    }

    /** "1.017,70", "4,286.36", "1 713,08", "12,21", "45": the last separator is decimal only before 1-2 digits. */
    internal fun money(s: String): Double {
        val cut = s.indexOfLast { it == '.' || it == ',' }
        val decimals = if (cut < 0) 0 else s.length - cut - 1
        return if (decimals in 1..2) (s.substring(0, cut).filter(Char::isDigit) + "." + s.substring(cut + 1)).toDouble()
        else s.filter(Char::isDigit).toDouble()
    }

    private fun code(c: String) = when (c) {
        "lei", "leu", "ron" -> "RON"; "€", "eur" -> "EUR"; "$", "usd" -> "USD"; "£", "gbp" -> "GBP"
        "zł", "pln" -> "PLN"; "ft", "huf" -> "HUF"; "kc", "czk" -> "CZK"; "r" -> "ZAR"; else -> c.uppercase()
    }

    private fun findLegs(text: String, lines: List<String>): List<FoundLeg> {
        val starts = IntArray(lines.size).also { a -> var p = 0; lines.forEachIndexed { i, l -> a[i] = p; p += l.length + 1 } }
        fun lineAt(pos: Int) = starts.indexOfLast { it <= pos }
        fun build(m: MatchResult, h: String, min: String, loneHours: String, d: String, unit: String): FoundLeg? {
            val minutes = loneHours.toIntOrNull()?.times(60) ?: ((h.toIntOrNull() ?: 0) * 60 + (min.toIntOrNull() ?: return null))
            val n = d.replace(" ", "").replace(',', '.').toDouble()
            val km = when (unit) { "mi" -> n * 1.609344; "m" -> n / 1000; else -> n }
            if (minutes > 1500 || km > 2000) return null
            val before = text.substring(maxOf(0, m.range.first - 14), m.range.first)
            val after = text.substring(m.range.last + 1, minOf(text.length, m.range.last + 14))
            val role = when {
                TOTAL_AFTER.containsMatchIn(after) || TOTAL_BEFORE.containsMatchIn(before) -> Role.TOTAL
                PICKUP_AFTER.containsMatchIn(after) -> Role.PICKUP
                TRIP_AFTER.containsMatchIn(after) || TRIP_BEFORE.containsMatchIn(before) -> Role.TRIP
                PICKUP_BEFORE.containsMatchIn(before) -> Role.PICKUP
                else -> Role.UNKNOWN
            }
            return FoundLeg(Leg(minutes, Math.round(km * 1000) / 1000.0), role, lineAt(m.range.first), lineAt(m.range.last))
        }
        val found = LEG.findAll(text).mapNotNull { m -> m.groupValues.let { build(m, it[1], it[2], it[3], it[4], it[5]) } }.toList()
            .ifEmpty { LEG_REVERSED.findAll(text).mapNotNull { m -> m.groupValues.let { build(m, it[3], it[4], "", it[1], it[2]) } }.toList() }
        // Some screens expose the whole card as one description and then again node by node.
        val half = found.size / 2
        return if (found.size % 2 == 0 && half > 0 && found.take(half).map { it.leg } == found.drop(half).map { it.leg } &&
            found.take(half).last().lastLine < found[half].firstLine && half > 1
        ) found.drop(half) else found
    }

    private fun assignRoles(legs: List<FoundLeg>, stops: Int, afterCurrentRide: Boolean): Pair<FoundLeg?, FoundLeg?> {
        legs.firstOrNull { it.role == Role.TOTAL }?.let { return null to it }
        val p = legs.firstOrNull { it.role == Role.PICKUP }
        val t = legs.firstOrNull { it.role == Role.TRIP }
        if (p != null || t != null) return p to t
        // With a ride in progress Bolt may first list what is left of it.
        val own = if (afterCurrentRide && legs.size >= 3 && stops == 0) legs.drop(1) else legs
        val pickup = own.firstOrNull()
        val rest = own.drop(1)
        if (rest.isEmpty()) return pickup to null
        if (stops == 0) return pickup to rest.first()
        val sum = Leg(rest.sumOf { it.leg.min }, rest.sumOf { it.leg.km })
        return pickup to rest.last().copy(leg = sum)
    }

    private fun addresses(raw: List<String>, lines: List<String>, leg: FoundLeg, legs: List<FoundLeg>, end: Int): List<String> {
        val stop = legs.map { it.firstLine }.filter { it > leg.lastLine }.minOrNull() ?: end
        val out = mutableListOf<String>()
        var open = false
        for (i in leg.lastLine + 1 until minOf(stop, end)) {
            if (NOT_ADDRESS.containsMatchIn(lines[i]) || amounts(lines[i]).isNotEmpty()) {
                if (out.isEmpty() && !Regex("accept|refuz|declin").containsMatchIn(lines[i])) continue else break
            }
            if (PICKUP_AFTER.containsMatchIn(lines[i]) || TRIP_AFTER.containsMatchIn(lines[i])) continue
            if (lines[i].count(Char::isLetter) < 2) continue
            if (open) out[out.lastIndex] = out.last() + " " + raw[i] else out += raw[i]
            open = raw[i].endsWith(",")
        }
        return out.map { it.trim().trimEnd(',') }
    }

    private fun suspect(p: Price, vararg legs: Leg?): Boolean {
        val known = legs.filterNotNull()
        // Rounded minutes make very short legs look fast, hence the slack.
        if (known.any { it.km > 160.0 / 60 * (it.min + 1) }) return true
        if (known.any { it.min >= 20 && it.km < it.min / 60.0 * 3 }) return true
        val km = known.sumOf { it.km }
        return p.currency == "RON" && known.size == 2 && km > 0.5 && (p.value / km > 40 || p.value / km < 0.3)
    }
}
