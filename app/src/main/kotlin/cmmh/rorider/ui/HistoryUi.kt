// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import cmmh.rorider.*
import cmmh.rorider.R
import cmmh.rorider.engine.*
import java.text.DateFormat
import java.util.Date

/** One at a time and in order, so fast typing never leaves an older value behind. */
private val io = CoroutineScope(Dispatchers.IO.limitedParallelism(1))
fun write(block: (Db) -> Unit) { io.launch { block(App.db) } }

fun time(ts: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT, Format.locale).format(Date(ts))
fun date(ts: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM, Format.locale).format(Date(ts))

/** Averages are weighted by distance and time, and count only rides whose numbers are fully known. */
@Composable
fun Summary(rows: List<OfferRow>, s: Settings) {
    val lei = rows.filter { it.currency == "RON" }
    val accepted = lei.filter { it.outcome == Outcome.ACCEPTED }
    val known = lei.map { it.offer() }.filter { it.totalKm != null && Issue.SUSPECT !in it.issues }.map { MetricsEngine.compute(it, s.costs, Thresholds()) }
    val km = known.sumOf { it.totalKm ?: 0.0 }; val min = known.sumOf { it.totalMin ?: 0 }; val fares = known.sumOf { it.net }
    if (rows.isEmpty()) { Note(stringResource(R.string.no_offers)); return }
    Row { Stat("${rows.size}", stringResource(R.string.seen), Modifier.weight(1f)); Stat("${accepted.size}", stringResource(R.string.accepted), Modifier.weight(1f)) }
    Row {
        Stat(Format.number(if (km > 0) fares / km else null, 2), stringResource(R.string.avg_km), Modifier.weight(1f))
        Stat(Format.number(if (min > 0) fares * 60 / min else null, 0), stringResource(R.string.avg_hour), Modifier.weight(1f))
    }
    if (accepted.isNotEmpty()) Stat(Format.money(accepted.sumOf { it.earned(s.costs) }) + " lei", stringResource(R.string.earned))
}

@Composable
fun History() {
    val s = settings()
    var period by rememberSaveable { mutableIntStateOf(0) }
    var onlyAccepted by rememberSaveable { mutableStateOf(false) }
    today()
    val from = when (period) { 0 -> startOfDay(); 1 -> startOfDay(6); 2 -> startOfDay(29); else -> 0L }
    val rows = query(from, initial = emptyList<OfferRow>()) { it.offers(from) }
    var onlyDoubtful by rememberSaveable { mutableStateOf(false) }
    val shown = rows.filter { (!onlyAccepted || it.outcome == Outcome.ACCEPTED) && (!onlyDoubtful || it.suspect || it.unsure) }
    var open by remember { mutableStateOf<OfferRow?>(null) }
    var deleted by remember { mutableStateOf<OfferRow?>(null) }
    LaunchedEffect(deleted) { if (deleted != null) { delay(6000); deleted = null } }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(bottom = 80.dp)) {
            item {
                PageTitle(stringResource(R.string.tab_history))
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Choice(listOf(0 to stringResource(R.string.today), 1 to stringResource(R.string.days7), 2 to stringResource(R.string.days30), 3 to stringResource(R.string.all)), period) { period = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(onlyAccepted, { onlyAccepted = !onlyAccepted }, { Text(stringResource(R.string.only_accepted)) })
                        if (onlyDoubtful || rows.any { it.suspect || it.unsure }) FilterChip(onlyDoubtful, { onlyDoubtful = !onlyDoubtful }, { Text(stringResource(R.string.only_doubtful)) })
                    }
                    Section { Summary(rows, s) }
                    Spacer(Modifier.height(4.dp))
                }
            }
            items(shown, key = { it.id }) { OfferLine(it, s, showDate = period != 0) { open = it } }
        }
        deleted?.let { d ->
            Snackbar(Modifier.align(Alignment.BottomCenter).padding(12.dp), action = { TextButton({ write { it.saveOffer(d) }; deleted = null }) { Text(stringResource(R.string.undo), color = MaterialTheme.colorScheme.inversePrimary) } }) { Text(stringResource(R.string.deleted)) }
        }
    }
    open?.let { o -> OfferSheet(o, s, { open = null }) { now -> deleted = now; write { it.deleteOffer(o.id) }; open = null } }
}

@Composable
private fun OfferLine(r: OfferRow, s: Settings, showDate: Boolean, onClick: () -> Unit) {
    val st = stats()
    val m = remember(r, s, st) { Insights.price(r.offer(), s, st, r.ts) }
    val c = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(68.dp).clip(RoundedCornerShape(8.dp)).background(Color(RatingColors.of(m.rating, s.hud.colorBlind))).padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Format.number(m.perKm, 2), style = Figure.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize), color = Color(0xFF0C1115))
                Text(Format.currency(r.currency) + "/km", style = MaterialTheme.typography.labelSmall, color = Color(0xFF0C1115))
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text("${Format.money(r.finalFare ?: r.fare)} ${Format.currency(r.currency)} · ${Format.cell(c, HudField.TOTAL_KM, r.offer(), m).value} km · ${Format.minutes(m.totalMin)}")
            Note(listOfNotNull(if (showDate) date(r.ts) else null, time(r.ts), r.platform.label, r.dest).joinToString(" · "))
        }
        if (r.unsure) Text(stringResource(R.string.unsure_one), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        else if (r.outcome != Outcome.UNKNOWN) Text(stringResource(r.outcome.label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OfferSheet(r: OfferRow, s: Settings, close: () -> Unit, delete: (OfferRow) -> Unit) {
    val c = LocalContext.current
    var outcome by remember { mutableStateOf(r.outcome) }
    var fare by remember { mutableStateOf<Double?>(r.finalFare) }
    var tip by remember { mutableStateOf<Double?>(r.tip.takeIf { it > 0 }) }
    var suspect by remember { mutableStateOf(r.suspect) }
    val now = r.copy(suspect = suspect, outcome = outcome, finalFare = fare, tip = tip ?: 0.0)
    val m = Insights.price(now.offer(), s, stats(), r.ts)
    val cur = Format.currency(r.currency)
    var saved by remember { mutableStateOf(r) }
    LaunchedEffect(now) { if (now != saved) { val before = saved; saved = now; write { it.edit(before, now) } } }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${r.platform.label}${r.product?.let { " · $it" }.orEmpty()} · ${date(r.ts)} ${time(r.ts)}", style = MaterialTheme.typography.titleMedium)
            for (f in listOf(HudField.FARE, HudField.PICKUP, HudField.TRIP, HudField.PER_KM, HudField.PER_HOUR, HudField.COST, HudField.PROFIT)) {
                val cell = Format.cell(c, f, now.offer(), m)
                if (cell.value != Format.UNKNOWN) Row { Note(cell.label, Modifier.weight(1f)); Text("${cell.value} ${cell.unit}".trim()) }
            }
            r.rideMin?.let { Row { Note(stringResource(R.string.measured), Modifier.weight(1f)); Text(Format.minutes(it)) } }
            r.pickup?.let { Column { Note(stringResource(R.string.from)); Text(it) } }
            r.dest?.let { Column { Note(stringResource(R.string.to)); Text(it) } }
            if (r.source == Source.OCR) Note(stringResource(R.string.read_from_picture))
            if (m.warnings.isNotEmpty()) Note(m.warnings.map { stringResource(it.label) }.joinToString(" · "))
            if (r.suspect) {
                Note(stringResource(if (r.tooShort) R.string.short_note else R.string.doubtful_note))
                FilterChip(!suspect, { suspect = !suspect }, { Text(stringResource(R.string.figures_right)) })
            }
            if (r.unsure) Note(stringResource(R.string.unsure_note))
            Choice(Outcome.entries.map { it to stringResource(it.label) }, outcome) { outcome = it }
            if (outcome == Outcome.ACCEPTED) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OptionalNumberField(stringResource(R.string.final_fare), fare, cur, Modifier.weight(1f)) { fare = it }
                OptionalNumberField(stringResource(R.string.tip), tip, cur, Modifier.weight(1f)) { tip = it }
            }
            TextButton({ delete(now) }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
fun Shifts() {
    val shifts = query(initial = emptyList<Shift>()) { it.shifts() }
    val offers = query(initial = emptyList<OfferRow>()) { it.offers() }
    val s = settings()
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(10_000); value = System.currentTimeMillis() } }
    var ending by remember { mutableStateOf<Shift?>(null) }
    var deleting by remember { mutableStateOf<Shift?>(null) }
    var reading by remember { mutableStateOf<Shift?>(null) }
    val st = stats()
    fun during(x: Shift) = offers.filter { it.ts >= x.start && it.ts < (x.end ?: Long.MAX_VALUE) }

    Page(stringResource(R.string.tab_shifts)) {
        val open = shifts.firstOrNull { it.end == null }
        if (open == null) Section(stringResource(R.string.no_shift), stringResource(R.string.no_shift_note)) {
            var odo by remember { mutableStateOf<Double?>(null) }
            OptionalNumberField(stringResource(R.string.odo_start), odo, "km") { odo = it }
            Button({ write { it.startShift(Shift(start = System.currentTimeMillis(), odoStart = odo?.toInt())) } }) { Text(stringResource(R.string.start_shift)) }
        } else Section(stringResource(if (open.pausedAt == null) R.string.on_shift else R.string.on_break)) {
            ShiftNow(open, s)
            OptionalNumberField(stringResource(R.string.target), s.shiftTarget, "lei") { v -> App.settings.update { it.copy(shiftTarget = v) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({
                    val t = System.currentTimeMillis()
                    write { it.saveShift(if (open.pausedAt == null) open.pause(t) else open.resume(t)) }
                }) { Text(stringResource(if (open.pausedAt == null) R.string.pause else R.string.resume)) }
                Button({ ending = open }) { Text(stringResource(R.string.end_shift)) }
            }
        }
        Section { Toggle(stringResource(R.string.auto_shift), s.autoShift, stringResource(R.string.auto_shift_note)) { v -> App.settings.update { it.copy(autoShift = v) } } }
        shifts.filter { it.end != null }.take(60).forEach { x ->
            Section("${date(x.start)}, ${time(x.start)}–${time(x.end!!)}") {
                Earned(during(x), x, now, s)
                val w = x.work(now)
                val client = remember(st, w) { st.clientKm(w) }
                Note(listOfNotNull(Format.duration(x.workedMs(now)) + " h", w.odoKm?.let { if (client == null) stringResource(R.string.driven, it) else stringResource(R.string.driven_client, it, Format.number(client, 0)) }).joinToString(" · "))
                Row {
                    TextButton({ reading = x }) { Text(stringResource(R.string.odometer)) }
                    TextButton({ deleting = x }) { Text(stringResource(R.string.delete)) }
                }
            }
        }
    }
    ending?.let { x ->
        var odo by remember { mutableStateOf<Double?>(null) }
        val low = x.odoStart != null && odo != null && odo!! <= x.odoStart
        var atLast by remember { mutableStateOf(false) }
        val last = during(x).maxOfOrNull { it.ts }
        AlertDialog({ ending = null }, title = { Text(stringResource(R.string.end_shift)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OptionalNumberField(stringResource(R.string.odo_end), odo, "km") { odo = it }
                if (low) Text(stringResource(R.string.odo_low, x.odoStart!!), color = MaterialTheme.colorScheme.error)
                // A shift left running would spoil every average, so offer the moment it was really over.
                if (last != null && System.currentTimeMillis() - last > 3_600_000) {
                    Note(stringResource(R.string.end_when))
                    Choice(listOf(false to stringResource(R.string.end_now), true to stringResource(R.string.end_at_last, time(last))), atLast) { atLast = it }
                }
            } },
            confirmButton = { TextButton({
                // Just after it, so that the offer still belongs to the shift.
                val t = if (atLast) last!! + 1 else System.currentTimeMillis()
                write { it.saveShift(x.endAt(t).copy(odoEnd = odo?.toInt())) }
                ending = null
            }, enabled = !low) { Text(stringResource(R.string.end_shift)) } }, dismissButton = { TextButton({ ending = null }) { Text(stringResource(R.string.cancel)) } })
    }
    reading?.let { x -> Odometer(x) { reading = null } }
    deleting?.let { x -> Confirm(stringResource(R.string.delete_shift), stringResource(R.string.delete_shift_note), stringResource(R.string.delete), { deleting = null }) { write { it.deleteShift(x.id) } } }
}

/** Readings can be added or corrected later. */
@Composable
private fun Odometer(x: Shift, close: () -> Unit) {
    var from by remember { mutableStateOf(x.odoStart?.toDouble()) }
    var to by remember { mutableStateOf(x.odoEnd?.toDouble()) }
    val low = from != null && to != null && to!! <= from!!
    AlertDialog(close, title = { Text(stringResource(R.string.odometer)) }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OptionalNumberField(stringResource(R.string.odo_start), from, "km") { from = it }
        OptionalNumberField(stringResource(R.string.odo_end), to, "km") { to = it }
        if (low) Text(stringResource(R.string.odo_low, from!!.toInt()), color = MaterialTheme.colorScheme.error)
    } }, confirmButton = { TextButton({ write { it.saveShift(x.copy(odoStart = from?.toInt(), odoEnd = to?.toInt())) }; close() }, enabled = !low) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
}

/** The running shift: time, money, and how far the target is at the pace of this shift. */
@Composable
fun ShiftNow(x: Shift, s: Settings) {
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(10_000); value = System.currentTimeMillis() } }
    val rows = query(x.start, initial = emptyList<OfferRow>()) { it.offers(x.start) }
    Stat(Format.duration(x.workedMs(now)), stringResource(R.string.since, time(x.start)))
    Earned(rows, x, now, s)
    s.dayLimit?.takeIf { s.dayLimitOn && it > 0 }?.let { h ->
        val today = stats().workedToday(now); val limit = (h * 3_600_000).toLong()
        val line = stringResource(if (today >= limit) R.string.day_over else R.string.day_so_far, Format.duration(today), Format.duration(limit))
        if (today >= limit) Text(line, color = MaterialTheme.colorScheme.error) else Text(line)
    }
    val target = s.shiftTarget?.takeIf { it > 0 } ?: return
    val rides = rows.filter { it.outcome == Outcome.ACCEPTED && it.currency == "RON" }
    val sum = rides.sumOf { it.earned(s.costs) }
    LinearProgressIndicator({ (sum / target).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
    Text(stringResource(R.string.target_of, Format.number(sum, 0), Format.number(target, 0)))
    val worked = x.workedMs(now)
    Note(when {
        sum >= target -> stringResource(R.string.target_done)
        rides.size < 2 || sum <= 0 -> stringResource(R.string.target_wait)
        else -> stringResource(R.string.target_left, Format.duration(((target - sum) / sum * worked).toLong()))
    })
}

private val Outcome.label get() = when (this) {
    Outcome.UNKNOWN -> R.string.unknown_one; Outcome.ACCEPTED -> R.string.accepted_one; Outcome.REFUSED -> R.string.refused_one; Outcome.LOST -> R.string.lost_one
}

/** Offers that came during a ride and left no trace of the answer. Asked only between rides. */
@Composable
fun AskUnsure() {
    val ride by HudService.lastRide.collectAsState()
    val now by produceState(android.os.SystemClock.elapsedRealtime()) { while (true) { delay(60_000); value = android.os.SystemClock.elapsedRealtime() } }
    // A ride that ended out of sight must not hold the question back for long.
    val riding = ride?.let { now - it < 20 * 60_000L } == true
    val day = today()
    val rows = query(day, initial = emptyList<OfferRow>()) { it.unsure(day - 86_400_000L) }
    if (riding || rows.isEmpty()) return
    Section(stringResource(R.string.unsure_title), stringResource(R.string.unsure_note)) {
        rows.take(5).forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("${Format.money(r.fare)} ${Format.currency(r.currency)} · ${Format.number(r.offer().totalKm, 1)} km")
                    Note(listOfNotNull(time(r.ts), r.platform.label, r.dest).joinToString(" · "))
                }
                OutlinedButton({ write { it.refuse(listOf(r.id)) } }) { Text(stringResource(R.string.no)) }
                Button({ write { it.settle(r.id, Outcome.ACCEPTED) } }) { Text(stringResource(R.string.yes)) }
            }
        }
        if (rows.size > 1) TextButton({ write { it.refuse(rows.map(OfferRow::id)) } }) { Text(stringResource(R.string.none_accepted)) }
    }
}

@Composable
private fun Earned(rows: List<OfferRow>, x: Shift, now: Long, s: Settings) {
    val rides = rows.filter { it.outcome == Outcome.ACCEPTED && it.currency == "RON" }
    val sum = rides.sumOf { it.earned(s.costs) }
    val hours = x.workedMs(now) / 3_600_000.0
    Row {
        Stat(Format.money(sum) + " lei", stringResource(R.string.earned), Modifier.weight(1f))
        Stat(if (hours >= 0.1) Format.number(sum / hours, 0) else Format.UNKNOWN, stringResource(R.string.earned_hour), Modifier.weight(1f))
    }
    Note(stringResource(R.string.rides_of, rides.size, rows.size))
}
