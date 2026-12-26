// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.engine

/** Masks names and addresses in a screen dump, keeping the words and numbers the parser works with. */
object Redact {
    private val KEEP = Regex(
        """\b(lei|leu|ron|eur|net|min|mins|minute|ore|ora|hr|km|mi|away|trip|total|distanta|cursa|cursei|accepta|accept|refuza|decline|potrivire|match|exclusiva|numerar|cash|castig|comisionul|taxe|taxa|drum|toll|incluse|tax|included|destinatie|curenta|current|dropoff|oprire|opriri|stop|stops|uberx|uber|bolt|comfort|economy|premium|green|pet|xl|la|de|cu|durata|online|navigarea|incepe|asociat|ajuns)\b"""
    )
    private val WORD = Regex("""[\p{L}\p{M}]+|\d+""")
    private val HAS_VALUE = Regex("""\d\s*(lei|leu|ron|km|mi\b|min|m\b|h\b|x\b)|[€$£]\s*\d|(ron|lei)\s*\d""")

    fun line(s: String): String {
        val values = HAS_VALUE.containsMatchIn(OfferParser.normalize(s))
        return WORD.replace(s) { m ->
            val w = m.value
            when {
                w[0].isDigit() -> if (values) w else "0".repeat(w.length)
                KEEP.matches(OfferParser.normalize(w)) || w.length == 1 -> w
                else -> "x".repeat(w.length)
            }
        }
    }
}
