// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import cmmh.rorider.engine.*

data class ScreenRead(val ts: Long, val platform: Platform, val source: Source, val lines: List<String>, val verdict: Reading, val note: String? = null)

/** The last few screens read, in memory only, so a driver can report a card the app misread. */
object Inspector {
    private val state = MutableStateFlow<List<ScreenRead>>(emptyList())
    val reads: StateFlow<List<ScreenRead>> = state

    fun add(r: ScreenRead) = state.update { old ->
        val same = old.firstOrNull { it.source == r.source && it.platform == r.platform }
        if (same != null && same.lines == r.lines && same.note == r.note) return@update old
        // Offers are what matters in a report, so plain screens never push the last ones out.
        if (BuildConfig.DEBUG) android.util.Log.d("RoRiderRead", "${r.source} ${describe(r.verdict)} <<${r.lines.joinToString(" | ")}>>")
        val all = listOf(r) + old
        val offers = all.filter { it.verdict is Reading.Found }.take(6)
        all.filter { it in offers || it.verdict !is Reading.Found }.let { l -> offers.toSet().let { keep -> var others = 0; l.filter { it in keep || others++ < 8 } } }
    }

    fun clear() { state.value = emptyList() }

    fun report(redact: Boolean, header: String): String = buildString {
        appendLine(header)
        for (r in state.value) {
            appendLine("--- ${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(r.ts))} ${r.platform.label} ${r.source} ${describe(r.verdict)}${r.note?.let { " ($it)" }.orEmpty()}")
            r.lines.forEach { l -> appendLine(l.lines().joinToString("\n") { if (redact) Redact.line(it) else it }) }
        }
    }

    fun describe(v: Reading): String = when (v) {
        is Reading.Found -> v.offer.run { "OFFER $fare $currency pickup=${pickup?.let { "${it.min}min/${it.km}km" }} trip=${trip?.let { "${it.min}min/${it.km}km" }} $issues" }
        Reading.OnTrip -> "ON_TRIP"
        is Reading.Nothing -> v.why.name
    }
}
