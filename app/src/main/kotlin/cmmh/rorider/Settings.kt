// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import cmmh.rorider.engine.*

enum class Look { DARK, LIGHT, SYSTEM }

@Serializable
data class Settings(
    val look: Look = Look.DARK,
    val bolt: Boolean = true,
    val uber: Boolean = true,
    val ocr: Boolean = true,
    val costs: CostProfile = CostProfile(),
    /** Limits taken from the driver's own recent offers, unless set by hand. */
    val autoLimits: Boolean = true,
    val topPct: Int = 25,
    val rateBy: RateBy = RateBy.WORST,
    val thresholds: Thresholds = Thresholds(),
    val timeLimits: List<TimeLimits> = emptyList(),
    val home: List<String> = emptyList(),
    val expenses: List<Expense> = emptyList(),
    val shiftTarget: Double? = null,
    /** Off until the driver asks for it. */
    val acceptance: Boolean = false,
    val dayLimitOn: Boolean = false,
    /** Hours the driver wants to work in a day. */
    val dayLimit: Double? = null,
    val tripLog: TripLog = TripLog(),
    val filters: Filters = Filters(),
    val warnings: WarningRules = WarningRules(),
    val hud: HudSettings = HudSettings(),
    val alerts: AlertSettings = AlertSettings(),
    val history: Boolean = true,
    val houseNumbers: Boolean = false,
    val autoShift: Boolean = false,
    val onboarded: Boolean = false,
    /** The driver's answer to what the app reads. Null in settings from before it was asked. */
    val consent: Boolean? = null,
) {
    /** Nothing is read without it. */
    val agreed get() = consent ?: onboarded
}

/** What the driver wants printed in the trip log. Blank stays blank. */
@Serializable data class TripLog(val car: String = "", val driver: String = "", val purpose: String = "")

enum class HudField { PER_KM, PER_HOUR, PER_MIN, PROFIT, PROFIT_KM, PROFIT_HOUR, FARE, TOTAL_KM, TOTAL_MIN, PICKUP, TRIP, COST, WAIT_HOUR, REAL_MIN, BACK_KM, BACK_HOUR }

@Serializable
data class HudSettings(
    /** The first field is the headline. */
    val fields: List<HudField> = listOf(HudField.PER_KM, HudField.PER_HOUR, HudField.PROFIT, HudField.TOTAL_KM, HudField.TOTAL_MIN, HudField.WAIT_HOUR, HudField.BACK_KM),
    /** Lines comparing the offer with the driver's own history. */
    val rank: Boolean = true,
    val betterSoon: Boolean = true,
    val breakEven: Boolean = true,
    /** Says which filter an offer fails. */
    val whyNot: Boolean = true,
    val strip: Boolean = false,
    val light: Boolean = false,
    val colorBlind: Boolean = false,
    val scale: Float = 1f,
    val opacity: Float = 1f,
    val maxSeconds: Int = 45,
    /** Position as a fraction of the free space, per orientation. */
    val portrait: Pos = Pos(0.5f, 0.06f),
    val landscape: Pos = Pos(0.02f, 0.08f),
)

@Serializable data class Pos(val x: Float, val y: Float)

@Serializable
data class AlertSettings(
    val speak: Boolean = false,
    val speakFields: List<HudField> = listOf(HudField.FARE, HudField.PER_KM, HudField.TOTAL_MIN),
    val speechRate: Float = 1.1f,
    val tone: Boolean = false,
    val vibrate: Boolean = false,
    val onlyWorthwhile: Boolean = false,
)

val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        prefs.getString("json", null)?.let { runCatching { json.decodeFromString<Settings>(it) }.getOrNull() } ?: Settings()
    )
    val flow: StateFlow<Settings> = state
    val now: Settings get() = state.value

    @Synchronized fun update(change: (Settings) -> Settings) {
        state.value = change(state.value)
        prefs.edit { putString("json", json.encodeToString(Settings.serializer(), state.value)) }
    }
}
