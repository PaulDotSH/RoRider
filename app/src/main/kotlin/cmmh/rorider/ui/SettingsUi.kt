// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import cmmh.rorider.*
import cmmh.rorider.R
import cmmh.rorider.engine.*

private fun set(f: (Settings) -> Settings) = App.settings.update(f)

@Composable
fun SettingsHome(go: (Screen) -> Unit) {
    val s = settings()
    Page(stringResource(R.string.tab_settings)) {
        Section(stringResource(R.string.apps_read)) {
            Toggle("Bolt", s.bolt) { v -> set { it.copy(bolt = v) } }
            Toggle("Uber", s.uber) { v -> set { it.copy(uber = v) } }
            Toggle(stringResource(R.string.ocr), s.ocr, stringResource(if (Build.VERSION.SDK_INT >= 30) R.string.ocr_note else R.string.old_android)) { v -> set { it.copy(ocr = v) } }
        }
        Section {
            LinkRow(stringResource(R.string.costs), s.costs.perKm?.let { stringResource(R.string.costs_now, Format.number(it, 2)) } ?: stringResource(R.string.costs_missing)) { go(Screen.COSTS) }
            LinkRow(stringResource(R.string.limits), stringResource(if (s.autoLimits) R.string.limits_auto else R.string.limits_manual)) { go(Screen.LIMITS) }
            LinkRow(stringResource(R.string.card), stringResource(R.string.card_note)) { go(Screen.CARD) }
            LinkRow(stringResource(R.string.alerts), stringResource(R.string.alerts_note)) { go(Screen.ALERTS) }
            LinkRow(stringResource(R.string.options), stringResource(R.string.options_note)) { go(Screen.OPTIONS) }
        }
        Section(stringResource(R.string.app_look)) {
            Choice(listOf(Look.DARK to stringResource(R.string.dark), Look.LIGHT to stringResource(R.string.light), Look.SYSTEM to stringResource(R.string.like_phone)), s.look) { v -> set { it.copy(look = v) } }
        }
        Section {
            LinkRow(stringResource(R.string.data), stringResource(R.string.data_note)) { go(Screen.DATA) }
            LinkRow(stringResource(R.string.inspector), stringResource(R.string.inspector_note)) { go(Screen.INSPECTOR) }
            LinkRow(stringResource(R.string.about)) { go(Screen.ABOUT) }
        }
    }
}

@Composable
fun Costs(back: () -> Unit) {
    val s = settings(); val c = s.costs
    fun cost(f: (CostProfile) -> CostProfile) = set { it.copy(costs = f(it.costs)) }
    Page(stringResource(R.string.costs), back) {
        Section {
            Choice(listOf(Engine.FUEL to stringResource(R.string.fuel), Engine.ELECTRIC to stringResource(R.string.electric), Engine.HYBRID to stringResource(R.string.hybrid), Engine.MANUAL to stringResource(R.string.manual)), c.engine) { v -> cost { it.copy(engine = v) } }
            if (c.engine == Engine.FUEL || c.engine == Engine.HYBRID) {
                OptionalNumberField(stringResource(R.string.consumption), c.litresPer100, "L/100 km") { v -> cost { it.copy(litresPer100 = v) } }
                OptionalNumberField(stringResource(R.string.fuel_price), c.pricePerLitre, "lei/L") { v -> cost { it.copy(pricePerLitre = v) } }
            }
            if (c.engine == Engine.ELECTRIC || c.engine == Engine.HYBRID) {
                OptionalNumberField(stringResource(R.string.consumption_ev), c.kwhPer100, "kWh/100 km") { v -> cost { it.copy(kwhPer100 = v) } }
                OptionalNumberField(stringResource(R.string.kwh_price), c.pricePerKwh, "lei/kWh") { v -> cost { it.copy(pricePerKwh = v) } }
                OptionalNumberField(stringResource(R.string.charging_loss), c.chargingLossPct, "%") { v -> cost { it.copy(chargingLossPct = v) } }
            }
            if (c.engine == Engine.HYBRID) OptionalNumberField(stringResource(R.string.electric_share), c.electricSharePct, "%") { v -> cost { it.copy(electricSharePct = v) } }
            if (c.engine == Engine.MANUAL) OptionalNumberField(stringResource(R.string.cost_per_km), c.manualPerKm, "lei/km") { v -> cost { it.copy(manualPerKm = v) } }
            OptionalNumberField(stringResource(R.string.wear), c.wearPerKm, "lei/km") { v -> cost { it.copy(wearPerKm = v) } }
        }
        Section(stringResource(R.string.commission), stringResource(R.string.commission_note)) {
            NumberField(stringResource(R.string.commission), c.commissionPct, "%") { v -> cost { it.copy(commissionPct = v) } }
        }
        Section(c.perKm?.let { stringResource(R.string.costs_now, Format.number(it, 2)) } ?: stringResource(R.string.costs_missing)) { HudPreview(HudService.DEMO, s) }
    }
}

private fun round(v: Double?) = v?.let { Math.round(it * 100) / 100.0 }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Limits(go: (Screen) -> Unit, back: () -> Unit) {
    val st = stats()
    val s = settings(); val t = s.thresholds; val f = s.filters; val w = s.warnings
    fun limits(g: (Thresholds) -> Thresholds) = set { it.copy(thresholds = g(it.thresholds)) }
    fun filter(g: (Filters) -> Filters) = set { it.copy(filters = g(it.filters)) }
    fun warn(g: (WarningRules) -> WarningRules) = set { it.copy(warnings = g(it.warnings)) }
    Page(stringResource(R.string.limits), back) {
        HudPreview(HudService.DEMO, s)
        Section(stringResource(R.string.colours), stringResource(R.string.colours_note)) {
            Choice(listOf(true to stringResource(R.string.from_offers), false to stringResource(R.string.by_me)), s.autoLimits) { v ->
                set { x ->
                    // Going manual starts from the numbers in use, if there are any.
                    val now = st.limits(x.topPct, x.rateBy)
                    x.copy(autoLimits = v, thresholds = if (!v && x.thresholds == Thresholds()) now.copy(goodPerKm = round(now.goodPerKm), okPerKm = round(now.okPerKm), goodPerHour = round(now.goodPerHour), okPerHour = round(now.okPerHour), rateBy = RateBy.WORST) else x.thresholds)
                }
            }
            if (s.autoLimits) {
                Text(stringResource(R.string.top_share))
                Choice(listOf(10, 25, 33, 50).map { it to "$it%" }, s.topPct) { v -> set { it.copy(topPct = v) } }
                val t = st.limits(s.topPct, s.rateBy)
                if (t.goodPerKm == null) Note(stringResource(R.string.offers_needed, st.offersKnown, Stats.MIN_OFFERS))
                else {
                    Text(stringResource(R.string.auto_good, Format.number(t.goodPerKm, 2), Format.number(t.goodPerHour, 0)))
                    Text(stringResource(R.string.auto_ok, Format.number(t.okPerKm, 2), Format.number(t.okPerHour, 0)))
                    Share(st, t)
                }
            } else LimitFields(t, st, ::limits)
            Text(stringResource(R.string.rate_by))
            Choice(listOf(RateBy.WORST to stringResource(R.string.rate_worst), RateBy.KM to "lei/km", RateBy.HOUR to "lei/h"), s.rateBy) { v -> set { it.copy(rateBy = v) } }
            LinkRow(stringResource(R.string.hour_limits), if (s.timeLimits.isEmpty()) stringResource(R.string.hour_limits_none) else pluralStringResource(R.plurals.intervals, s.timeLimits.size, s.timeLimits.size)) { go(Screen.HOURS) }
        }
        Section(stringResource(R.string.home_title), stringResource(R.string.home_note)) {
            var home by remember { mutableStateOf(s.home.joinToString(", ")) }
            fun save(v: String) { home = v; set { it.copy(home = v.split(',', '\n').map(String::trim).filter(String::isNotEmpty)) } }
            OutlinedTextField(home, ::save, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.home_towns)) }, supportingText = { Text(stringResource(R.string.home_example)) })
            val more = st.towns.filter { t -> s.home.none { Places.key(it) == Places.key(t) } }.take(8)
            if (more.isNotEmpty()) {
                Note(stringResource(R.string.home_seen))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { more.forEach { t -> AssistChip({ save((s.home + t).joinToString(", ")) }, { Text("+ $t") }) } }
            }
        }
        Section(stringResource(R.string.filters), stringResource(R.string.filters_note)) {
            OptionalNumberField(stringResource(R.string.max_min), f.maxMin, "min") { v -> filter { it.copy(maxMin = v) } }
            OptionalNumberField(stringResource(R.string.max_km), f.maxKm, "km") { v -> filter { it.copy(maxKm = v) } }
            OptionalNumberField(stringResource(R.string.min_per_km), f.minPerKm, "lei/km") { v -> filter { it.copy(minPerKm = v) } }
            OptionalNumberField(stringResource(R.string.min_per_hour), f.minPerHour, "lei/h") { v -> filter { it.copy(minPerHour = v) } }
            OptionalNumberField(stringResource(R.string.min_profit), f.minProfit, "lei") { v -> filter { it.copy(minProfit = v) } }
        }
        Section(stringResource(R.string.warnings), stringResource(R.string.warnings_note)) {
            OptionalNumberField(stringResource(R.string.max_pickup), w.maxPickupKm, "km") { v -> warn { it.copy(maxPickupKm = v) } }
            OptionalNumberField(stringResource(R.string.min_fare), w.minFare, "lei") { v -> warn { it.copy(minFare = v) } }
            var areas by remember { mutableStateOf(w.avoid.joinToString(", ")) }
            OutlinedTextField(areas, { v -> areas = v; warn { it.copy(avoid = v.split(',', '\n').map(String::trim).filter(String::isNotEmpty)) } },
                Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.avoid)) }, supportingText = { Text(stringResource(R.string.avoid_note)) })
        }
    }
}

@Composable
fun CardSettings(back: () -> Unit) {
    val s = settings(); val h = s.hud
    fun hud(f: (HudSettings) -> HudSettings) = set { it.copy(hud = f(it.hud)) }
    Page(stringResource(R.string.card), back) {
        HudPreview(HudService.DEMO, s)
        Section(stringResource(R.string.look)) {
            Choice(listOf(false to stringResource(R.string.format_card), true to stringResource(R.string.format_strip)), h.strip) { v -> hud { it.copy(strip = v) } }
            Text(stringResource(R.string.size, (h.scale * 100).toInt()))
            Slider(h.scale, { v -> hud { it.copy(scale = Math.round(v * 20) / 20f) } }, valueRange = 0.75f..1.5f)
            Text(stringResource(R.string.opacity, (h.opacity * 100).toInt()))
            Slider(h.opacity, { v -> hud { it.copy(opacity = Math.round(v * 20) / 20f) } }, valueRange = 0.5f..1f)
            Toggle(stringResource(R.string.light_card), h.light) { v -> hud { it.copy(light = v) } }
            Toggle(stringResource(R.string.color_blind), h.colorBlind, stringResource(R.string.color_blind_note)) { v -> hud { it.copy(colorBlind = v) } }
        }
        Section(stringResource(R.string.fields), stringResource(R.string.fields_note)) { FieldPicker(h.fields) { v -> hud { it.copy(fields = v) } } }
        Section(stringResource(R.string.compare), stringResource(R.string.compare_note)) {
            Toggle(stringResource(R.string.c_rank), h.rank) { v -> hud { it.copy(rank = v) } }
            Toggle(stringResource(R.string.c_soon, Stats.SOON_MINUTES), h.betterSoon) { v -> hud { it.copy(betterSoon = v) } }
            Toggle(stringResource(R.string.c_even), h.breakEven) { v -> hud { it.copy(breakEven = v) } }
            Toggle(stringResource(R.string.c_why), h.whyNot, stringResource(R.string.c_why_note)) { v -> hud { it.copy(whyNot = v) } }
        }
        Section(stringResource(R.string.position), stringResource(R.string.position_note)) {
            OutlinedButton({ hud { it.copy(portrait = HudSettings().portrait, landscape = HudSettings().landscape) } }) { Text(stringResource(R.string.reset_position)) }
        }
        Section { NumberField(stringResource(R.string.max_seconds), h.maxSeconds.toDouble(), "s") { v -> hud { it.copy(maxSeconds = v.toInt().coerceIn(1, 300)) } } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FieldPicker(fields: List<HudField>, onChange: (List<HudField>) -> Unit) {
    fields.forEachIndexed { i, f ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}. " + stringResource(f.label), Modifier.weight(1f))
            IconButton({ onChange(fields.toMutableList().apply { add(i - 1, removeAt(i)) }) }, enabled = i > 0) { Icon(painterResource(R.drawable.ic_up), stringResource(R.string.move_up, stringResource(f.label))) }
            IconButton({ onChange(fields - f) }, enabled = fields.size > 1) { Icon(painterResource(R.drawable.ic_remove), stringResource(R.string.remove, stringResource(f.label))) }
        }
    }
    val rest = HudField.entries - fields.toSet()
    if (rest.isNotEmpty()) {
        Note(stringResource(R.string.add_field))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { rest.forEach { f -> AssistChip({ onChange(fields + f) }, { Text(stringResource(f.label)) }) } }
    }
}

@Composable
fun AlertsScreen(back: () -> Unit) {
    val s = settings(); val a = s.alerts
    fun alert(f: (AlertSettings) -> AlertSettings) = set { it.copy(alerts = f(it.alerts)) }
    val running by HudService.running.collectAsState()
    val c = LocalContext.current
    val noVoice by Alerts.noVoice.collectAsState()
    Page(stringResource(R.string.alerts), back) {
        Section {
            Toggle(stringResource(R.string.tone), a.tone, stringResource(R.string.tone_note)) { v -> alert { it.copy(tone = v) } }
            Toggle(stringResource(R.string.vibrate), a.vibrate) { v -> alert { it.copy(vibrate = v) } }
            Toggle(stringResource(R.string.speak), a.speak, stringResource(R.string.speak_note)) { v -> alert { it.copy(speak = v) } }
            Toggle(stringResource(R.string.only_good), a.onlyWorthwhile, stringResource(R.string.only_good_note)) { v -> alert { it.copy(onlyWorthwhile = v) } }
        }
        if (a.speak) Section(stringResource(R.string.speak_fields)) {
            FieldPicker(a.speakFields) { v -> alert { it.copy(speakFields = v) } }
            Text(stringResource(R.string.speech_rate, Format.number(a.speechRate.toDouble(), 1)))
            Slider(a.speechRate, { v -> alert { it.copy(speechRate = Math.round(v * 10) / 10f) } }, valueRange = 0.6f..2f)
            Button({ HudService.instance?.sayDemo() }, enabled = running) { Text(stringResource(R.string.listen)) }
            if (noVoice) {
                Text(stringResource(R.string.no_voice), color = MaterialTheme.colorScheme.error)
                // Not a public action: phones without that screen get the settings home instead.
                OutlinedButton({
                    runCatching { c.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                        .onFailure { c.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
                }) { Text(stringResource(R.string.open_voices)) }
            }
        }
    }
}

@Composable
fun DataScreen(go: (Screen) -> Unit, back: () -> Unit) {
    val c = LocalContext.current; val words = LocalResources.current; val s = settings(); val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    // Outlives the password if Android recreates this screen behind the file picker.
    var locked by rememberSaveable { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun save(uri: Uri?, make: () -> ByteArray) { if (uri != null) scope.launch {
        message = runCatching { withContext(Dispatchers.IO) { val bytes = make(); c.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) } } }
            .fold({ words.getString(R.string.saved) }, { words.getString(R.string.save_failed) })
    } }
    fun restore(bytes: ByteArray, pass: String) { if (!busy) scope.launch {
        busy = true
        message = try {
            val n = withContext(Dispatchers.IO) {
                val b = BackupFile.read(bytes, pass)
                // Consent is given on this phone, never brought along by a file.
                App.db.merge(b.offers, b.shifts).also { App.settings.update { now -> b.settings.copy(onboarded = true, consent = now.agreed) } }
            }
            asking = null
            words.getString(R.string.restored, n)
        } catch (e: CancellationException) { throw e
        } catch (_: BackupFile.NeedsPassword) { asking = bytes; null
        } catch (_: BackupFile.WrongPassword) { asking = bytes; words.getString(R.string.wrong_password)
        } catch (_: Exception) { asking = null; words.getString(R.string.not_backup) } finally { busy = false }
    } }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u -> save(u) { BackupFile.csv(App.db.offers(), s).toByteArray() } }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u ->
        val p = password; password = ""
        save(u) { check(!locked || p.isNotEmpty()) { "password lost" }; BackupFile.write(Backup(1, App.settings.now, App.db.offers(), App.db.shifts()), p) }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { c.contentResolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull() }
            if (bytes == null) message = words.getString(R.string.not_backup) else restore(bytes, "")
        }
    }
    Page(stringResource(R.string.data), back) {
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        Section {
            Toggle(stringResource(R.string.keep_history), s.history) { v -> set { it.copy(history = v) } }
            Toggle(stringResource(R.string.house_numbers), s.houseNumbers, stringResource(R.string.house_numbers_note)) { v -> set { it.copy(houseNumbers = v) } }
        }
        Section(stringResource(R.string.backup), stringResource(R.string.backup_note)) {
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.password)) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ locked = password.isNotEmpty(); saveBackup.launch("rorider-backup.json") }) { Text(stringResource(R.string.save_backup)) }
                OutlinedButton({ openBackup.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.restore)) }
            }
        }
        Section(stringResource(R.string.csv), stringResource(R.string.csv_note)) { OutlinedButton({ saveCsv.launch("rorider.csv") }) { Text(stringResource(R.string.save_csv)) } }
        Section { LinkRow(stringResource(R.string.trip_log), stringResource(R.string.trip_log_note)) { go(Screen.TRIPLOG) } }
        Section { TextButton({ confirm = true }) { Text(stringResource(R.string.delete_all), color = MaterialTheme.colorScheme.error) } }
    }
    if (confirm) Confirm(stringResource(R.string.delete_all), stringResource(R.string.delete_all_note), stringResource(R.string.delete), { confirm = false }) { write { it.deleteAll() }; Inspector.clear() }
    asking?.let { bytes ->
        var p by remember { mutableStateOf("") }
        AlertDialog({ asking = null }, title = { Text(stringResource(R.string.password_needed)) }, text = {
            Column { message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedTextField(p, { p = it }, label = { Text(stringResource(R.string.password_plain)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)) }
        }, confirmButton = { TextButton({ restore(bytes, p) }, enabled = p.isNotEmpty() && !busy) { Text(stringResource(R.string.restore)) } }, dismissButton = { TextButton({ asking = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

/** Extras that stay off until the driver wants them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Options(back: () -> Unit) {
    val s = settings(); val st = stats(); val w = s.warnings
    fun warn(g: (WarningRules) -> WarningRules) = set { it.copy(warnings = g(it.warnings)) }
    Page(stringResource(R.string.options), back) {
        Section {
            Toggle(stringResource(R.string.acceptance), s.acceptance, stringResource(R.string.acceptance_note)) { v -> set { it.copy(acceptance = v) } }
        }
        Section {
            Toggle(stringResource(R.string.licence_town), w.licenceOn, stringResource(R.string.licence_town_note)) { v -> warn { it.copy(licenceOn = v) } }
            if (w.licenceOn) {
                var towns by remember { mutableStateOf(w.licence.joinToString(", ")) }
                fun save(v: String) { towns = v; warn { it.copy(licence = v.split(',', '\n').map(String::trim).filter(String::isNotEmpty)) } }
                OutlinedTextField(towns, ::save, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.licence_towns)) }, supportingText = { Text(stringResource(R.string.licence_example)) })
                fun has(t: String) = w.licence.any { Places.key(it) == Places.key(t) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!Places.BUCHAREST_ILFOV.all(::has)) AssistChip({ save((w.licence + Places.BUCHAREST_ILFOV.filterNot(::has)).joinToString(", ")) }, { Text("+ " + stringResource(R.string.ilfov)) })
                    st.towns.filterNot(::has).take(8).forEach { t -> AssistChip({ save((w.licence + t).joinToString(", ")) }, { Text("+ $t") }) }
                }
                if (w.licence.isEmpty()) Text(stringResource(R.string.licence_empty), color = MaterialTheme.colorScheme.error)
            }
        }
        Section {
            Toggle(stringResource(R.string.day_limit), s.dayLimitOn, stringResource(R.string.day_limit_note)) { v -> set { it.copy(dayLimitOn = v) } }
            if (s.dayLimitOn) OptionalNumberField(stringResource(R.string.day_limit_hours), s.dayLimit, "h") { v -> set { it.copy(dayLimit = v) } }
        }
    }
}

/** A file for the accountant. Every field is optional: what is missing stays empty in the file. */
@Composable
fun TripLogScreen(back: () -> Unit) {
    val c = LocalContext.current; val words = LocalResources.current; val s = settings(); val scope = rememberCoroutineScope(); val log = s.tripLog
    fun edit(f: (TripLog) -> TripLog) = set { it.copy(tripLog = f(it.tripLog)) }
    today()
    var month by rememberSaveable { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    val from = if (month == 2) 0L else startOfMonth(month); val to = if (month == 1) startOfMonth(0) else Long.MAX_VALUE
    val shifts = query(from, to, initial = emptyList<Shift>()) { db -> db.shifts().filter { it.end != null && it.start in from until to } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u -> if (u != null) scope.launch {
        message = runCatching { withContext(Dispatchers.IO) { val bytes = BackupFile.tripLog(c, shifts, App.db.offers(from), s).toByteArray(); c.contentResolver.openOutputStream(u, "wt")!!.use { it.write(bytes) } } }
            .fold({ words.getString(R.string.saved) }, { words.getString(R.string.save_failed) })
    } }
    Page(stringResource(R.string.trip_log), back) {
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        Note(stringResource(R.string.trip_log_what))
        Section(stringResource(R.string.trip_log_fields), stringResource(R.string.trip_log_fields_note)) {
            LogField(stringResource(R.string.log_car), log.car) { v -> edit { it.copy(car = v) } }
            LogField(stringResource(R.string.log_driver), log.driver) { v -> edit { it.copy(driver = v) } }
            LogField(stringResource(R.string.log_purpose), log.purpose, stringResource(R.string.log_purpose_example)) { v -> edit { it.copy(purpose = v) } }
        }
        Section {
            Choice(listOf(0 to stringResource(R.string.this_month), 1 to stringResource(R.string.last_month), 2 to stringResource(R.string.all)), month) { month = it }
            Text(pluralStringResource(R.plurals.log_shifts, shifts.size, shifts.size))
            val bare = shifts.count { it.odoStart == null || it.odoEnd == null }
            if (bare > 0) Note(pluralStringResource(R.plurals.log_bare, bare, bare))
            Button({ save.launch("rorider-foaie-parcurs.csv") }, enabled = shifts.isNotEmpty()) { Text(stringResource(R.string.save_csv)) }
        }
        Note(stringResource(R.string.trip_log_check))
    }
}

@Composable
private fun LogField(label: String, value: String, example: String? = null, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    OutlinedTextField(text, { text = it; onChange(it.trim()) }, Modifier.fillMaxWidth(), label = { Text(label) }, supportingText = example?.let { { Text(it) } }, singleLine = true)
}

private fun startOfMonth(back: Int): Long = java.time.LocalDate.now().withDayOfMonth(1).minusMonths(back.toLong()).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

/** Type an offer in, or let the app read a screenshot from the gallery. */
@Composable
fun TryOut(back: () -> Unit) {
    val c = LocalContext.current; val s = settings(); val scope = rememberCoroutineScope()
    var o by remember { mutableStateOf(HudService.DEMO) }
    // Only what was typed: the example's app, multiplier and addresses are not part of it.
    fun type(x: Offer) { o = x.copy(platform = Platform.OTHER, multiplier = null, pickupAddress = null, destAddress = null) }
    var result by remember { mutableStateOf<Pair<Reading, List<String>>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) scope.launch {
            busy = true; failed = false
            try {
                val lines = withContext(Dispatchers.Default) { val b = load(c, u); try { Ocr.lines(b) } finally { b.recycle() } }
                val r = OfferParser.parse(Platform.OTHER, lines, Source.OCR)
                Inspector.add(ScreenRead(System.currentTimeMillis(), Platform.OTHER, Source.OCR, lines, r))
                result = r to lines
            } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true } finally { busy = false }
        }
    }
    Page(stringResource(R.string.try_own), back) {
        Section(stringResource(R.string.from_screenshot), stringResource(R.string.from_screenshot_note)) {
            Button({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !busy) { Text(stringResource(if (busy) R.string.reading else R.string.pick_screenshot)) }
            if (failed) Text(stringResource(R.string.picture_failed), color = MaterialTheme.colorScheme.error)
            result?.let { (r, lines) ->
                if (r is Reading.Found) HudPreview(r.offer, s) else Text(verdict(r))
                Note(lines.joinToString("\n"))
            }
        }
        Section(stringResource(R.string.by_hand)) {
            HudPreview(o, s)
            NumberField(stringResource(R.string.f_fare), o.fare, "lei") { type(o.copy(fare = it)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(stringResource(R.string.f_pickup), o.pickup!!.km, "km", Modifier.weight(1f)) { type(o.copy(pickup = o.pickup!!.copy(km = it))) }
                NumberField(stringResource(R.string.f_pickup), o.pickup!!.min.toDouble(), "min", Modifier.weight(1f)) { type(o.copy(pickup = o.pickup!!.copy(min = it.toInt()))) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(stringResource(R.string.f_trip), o.trip!!.km, "km", Modifier.weight(1f)) { type(o.copy(trip = o.trip!!.copy(km = it))) }
                NumberField(stringResource(R.string.f_trip), o.trip!!.min.toDouble(), "min", Modifier.weight(1f)) { type(o.copy(trip = o.trip!!.copy(min = it.toInt()))) }
            }
        }
    }
}

private fun load(c: Context, u: Uri): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) return ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val big = maxOf(info.size.width, info.size.height)
        if (big > 3200) d.setTargetSize(info.size.width * 3200 / big, info.size.height * 3200 / big)
    }
    return c.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it)!! }
}

@Composable
fun verdict(r: Reading): String = when (r) {
    is Reading.Found -> stringResource(R.string.v_found, Format.money(r.offer.fare), Format.currency(r.offer.currency))
    Reading.OnTrip -> stringResource(R.string.v_on_trip)
    is Reading.Nothing -> stringResource(when (r.why) { Why.EMPTY -> R.string.v_empty; Why.NOT_AN_OFFER -> R.string.v_not_offer; Why.NO_PRICE -> R.string.v_no_price; Why.NO_LEGS -> R.string.v_no_legs })
}

@Composable
fun InspectorScreen(back: () -> Unit) {
    val c = LocalContext.current
    val reads by Inspector.reads.collectAsState()
    val testing by HudService.testMode.collectAsState()
    var hide by remember { mutableStateOf(true) }
    Page(stringResource(R.string.inspector), back) {
        Section { Toggle(stringResource(R.string.test_mode), testing, stringResource(R.string.test_mode_note)) { HudService.testMode.value = it } }
        Section(stringResource(R.string.last_reads), stringResource(R.string.last_reads_note)) {
            Toggle(stringResource(R.string.redact), hide, stringResource(R.string.redact_note)) { hide = it }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({
                    val head = "RoRider ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}"
                    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Inspector.report(hide, head)), null))
                }, enabled = reads.isNotEmpty()) { Text(stringResource(R.string.share)) }
                OutlinedButton({ Inspector.clear() }, enabled = reads.isNotEmpty()) { Text(stringResource(R.string.clear)) }
            }
            if (reads.isEmpty()) Note(stringResource(R.string.no_reads))
        }
        reads.forEach { r ->
            Section("${time(r.ts)} · ${r.platform.label} · ${stringResource(if (r.source == Source.TREE) R.string.src_text else R.string.src_picture)}", verdict(r.verdict)) {
                Text(r.lines.joinToString("\n") { l -> if (hide) l.lines().joinToString("\n", transform = Redact::line) else l }.ifEmpty { "—" }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun About(back: () -> Unit) = Page(stringResource(R.string.about), back) {
    Section("RoRider ${BuildConfig.VERSION_NAME}") {
        Text(stringResource(R.string.about_text)); Text(stringResource(R.string.about_not_affiliated))
    }
    Section(stringResource(R.string.policy)) {
        for (t in listOf(R.string.ask_reads, R.string.ask_picture, R.string.ask_use, R.string.policy_stored, R.string.policy_voice, R.string.privacy_never, R.string.policy_stop, R.string.policy_contact)) Text(stringResource(t))
    }
    Section(stringResource(R.string.licences)) {
        Text(stringResource(R.string.licence_own))
        Note("Kotlin, kotlinx.coroutines, kotlinx.serialization, AndroidX, Jetpack Compose — Apache License 2.0")
        Note("Google ML Kit Text Recognition — " + stringResource(R.string.licence_mlkit))
    }
}
