// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import cmmh.rorider.*
import cmmh.rorider.R
import java.util.Calendar

enum class Screen(val label: Int = 0, val icon: Int = 0) {
    HOME(R.string.tab_home, R.drawable.ic_home), HISTORY(R.string.tab_history, R.drawable.ic_history),
    SHIFTS(R.string.tab_shifts, R.drawable.ic_shift), STATS(R.string.tab_stats, R.drawable.ic_stats), SETTINGS(R.string.tab_settings, R.drawable.ic_settings),
    TRY, INSPECTOR, COSTS, CARD, LIMITS, ALERTS, DATA, ABOUT, EXPENSES, HOURS, CONSENT, OPTIONS, TRIPLOG;

    val parent: Screen? get() = when (this) { HOME -> null; HISTORY, SHIFTS, STATS, SETTINGS, TRY, CONSENT -> HOME; EXPENSES -> STATS; HOURS -> LIMITS; TRIPLOG -> DATA; else -> SETTINGS }
}

@Composable
fun AppUi() = Theme {
    val s = settings()
    if (!s.onboarded) { Onboarding(); return@Theme }
    // By name: what an older version saved must still be readable after an update.
    var screen by rememberSaveable(stateSaver = Saver({ it.name }, { n -> Screen.entries.firstOrNull { it.name == n } ?: Screen.HOME })) { mutableStateOf(Screen.HOME) }
    BackHandler(screen.parent != null) { screen = screen.parent!! }
    val go = { to: Screen -> screen = to }
    val back = { screen = screen.parent ?: Screen.HOME }
    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Screen.entries.filter { it.label != 0 }.forEach { t ->
                    val here = generateSequence(screen) { it.parent }.first { it.label != 0 } == t
                    NavigationBarItem(here, { screen = t }, { Icon(painterResource(t.icon), null) }, label = { Text(stringResource(t.label), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad)) {
            when (screen) {
                Screen.HOME -> Home(go)
                Screen.HISTORY -> History()
                Screen.SHIFTS -> Shifts()
                Screen.STATS -> Statistics(go)
                Screen.EXPENSES -> Expenses(back)
                Screen.HOURS -> HourLimits(back)
                Screen.SETTINGS -> SettingsHome(go)
                Screen.TRY -> TryOut(back)
                Screen.INSPECTOR -> InspectorScreen(back)
                Screen.COSTS -> Costs(back)
                Screen.CARD -> CardSettings(back)
                Screen.LIMITS -> Limits(go, back)
                Screen.ALERTS -> AlertsScreen(back)
                Screen.DATA -> DataScreen(go, back)
                Screen.OPTIONS -> Options(back)
                Screen.TRIPLOG -> TripLogScreen(back)
                Screen.ABOUT -> About(back)
                Screen.CONSENT -> if (s.agreed) LaunchedEffect(Unit) { screen = Screen.HOME } else Page(stringResource(R.string.ask_title), back) { Disclosure(back) }
            }
        }
    }
}

enum class Health { OFF, STUCK, ON }

@Composable
fun health(): Health {
    val c = LocalContext.current
    val running by HudService.running.collectAsState()
    var enabled by remember { mutableStateOf(isEnabled(c)) }
    LifecycleResumeEffect(running) { enabled = isEnabled(c); onPauseOrDispose { } }
    return when { running -> Health.ON; enabled -> Health.STUCK; else -> Health.OFF }
}

private fun isEnabled(c: Context) = SystemSettings.Secure.getString(c.contentResolver, SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
    .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == ComponentName(c, HudService::class.java) }

/** From Android 17 on, Advanced Protection keeps Accessibility for assistive tools only. */
private fun isBlocked(c: Context) = Build.VERSION.SDK_INT >= 37 &&
    runCatching { c.getSystemService(android.security.advancedprotection.AdvancedProtectionManager::class.java).isAdvancedProtectionEnabled }.getOrDefault(false)

fun openAccessibility(c: Context) = c.startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
fun openAppInfo(c: Context) = c.startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

@Composable
fun Onboarding() {
    val c = LocalContext.current
    val h = health()
    Column(Modifier.safeDrawingPadding()) {
        Page(stringResource(R.string.welcome)) {
            Text(stringResource(R.string.welcome_what), style = MaterialTheme.typography.bodyLarge)
            HudPreview(HudService.DEMO, settings(), Modifier.padding(vertical = 8.dp), green = true)
            if (settings().consent != true) { Text(stringResource(R.string.ask_title), style = MaterialTheme.typography.titleLarge); Disclosure(::done); return@Page }
            Section(stringResource(R.string.enable_title), stringResource(R.string.enable_how)) {
                if (h == Health.ON) Text(stringResource(R.string.status_on), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                else Button({ openAccessibility(c) }) { Text(stringResource(R.string.open_accessibility)) }
                if (Build.VERSION.SDK_INT >= 33 && h == Health.OFF) RestrictedHelp()
            }
            if (h == Health.ON) Button({ done() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.start)) }
            else TextButton({ done() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.disagree)) }
        }
    }
}

private fun done() = App.settings.update { it.copy(onboarded = true) }

/** What is read and why, in full, before anything is read. Only the button means yes; leaving means no. */
@Composable
fun ColumnScope.Disclosure(declined: () -> Unit) {
    val c = LocalContext.current
    Section {
        for (t in listOf(R.string.ask_reads, R.string.ask_picture, R.string.ask_use, R.string.privacy_never)) Text(stringResource(t))
    }
    Button({ App.settings.update { it.copy(consent = true) }; if (!HudService.running.value) openAccessibility(c) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.agree)) }
    TextButton({ App.settings.update { it.copy(consent = false) }; declined() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.disagree)) }
}

/** Android 13+ greys the service out for apps installed from outside a store. */
@Composable
fun RestrictedHelp() {
    val c = LocalContext.current
    Note(stringResource(R.string.restricted_help))
    OutlinedButton({ openAppInfo(c) }) { Text(stringResource(R.string.open_app_info)) }
}

fun startOfDay(daysAgo: Int = 0): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_YEAR, -daysAgo)
}.timeInMillis

/** The start of today, brought up to date whenever the app comes to the front. */
@Composable
fun today(): Long {
    var day by remember { mutableLongStateOf(startOfDay()) }
    LifecycleResumeEffect(Unit) { day = startOfDay(); onPauseOrDispose { } }
    return day
}

/** Reloads on every database change. */
@Composable
fun <T> query(vararg keys: Any?, initial: T, read: (Db) -> T): T {
    val version by App.db.version.collectAsState()
    return produceState(initial, version, *keys) { value = withContext(Dispatchers.IO) { read(App.db) } }.value
}

@Composable
fun Home(go: (Screen) -> Unit) {
    val c = LocalContext.current
    val s = settings()
    val h = health()
    val protected by HudService.protectedScreen.collectAsState()
    val testing by HudService.testMode.collectAsState()
    Page(stringResource(R.string.app_name)) {
        if (!s.agreed) Section {
            Text(stringResource(R.string.status_off), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Note(stringResource(R.string.ask_needed))
            Button({ go(Screen.CONSENT) }) { Text(stringResource(R.string.enable_title)) }
        } else Section {
            Text(stringResource(when (h) { Health.ON -> R.string.status_on; Health.STUCK -> R.string.status_stuck; Health.OFF -> R.string.status_off }),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Note(stringResource(when (h) { Health.ON -> R.string.status_on_note; Health.STUCK -> R.string.status_stuck_note; Health.OFF -> R.string.status_off_note }))
            if (h != Health.ON) Button({ openAccessibility(c) }) { Text(stringResource(R.string.open_accessibility)) }
            if (h != Health.ON && isBlocked(c)) Note(stringResource(R.string.protection))
            else if (h == Health.OFF && Build.VERSION.SDK_INT >= 33) RestrictedHelp()
            if (Build.VERSION.SDK_INT < 30 && s.uber) Note(stringResource(R.string.old_android))
            if (protected) Note(stringResource(R.string.protected_screen))
            if (testing) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.test_mode_on), Modifier.weight(1f)); TextButton({ HudService.testMode.value = false }) { Text(stringResource(R.string.turn_off)) }
            }
        }
        AskUnsure()
        val day = today()
        val rows = query(day, initial = emptyList<OfferRow>()) { it.offers(day) }
        val shift = query(initial = null as Shift?) { it.openShift() }
        if (shift != null) Section(stringResource(if (shift.pausedAt == null) R.string.on_shift else R.string.on_break)) { ShiftNow(shift, s) }
        Section(stringResource(R.string.today)) { Summary(rows, s) }
        Section(stringResource(R.string.try_title), stringResource(R.string.try_note)) {
            HudPreview(HudService.DEMO, s)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ HudService.instance?.showDemo() }, enabled = h == Health.ON) { Text(stringResource(R.string.demo)) }
                OutlinedButton({ go(Screen.TRY) }) { Text(stringResource(R.string.try_own)) }
            }
        }
    }
}
