// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cmmh.rorider.*
import cmmh.rorider.R
import cmmh.rorider.engine.*
import java.time.DayOfWeek
import java.time.format.TextStyle as DayStyle

@Composable fun stats(): Stats = Insights.stats.collectAsState().value

@Composable
fun Statistics(go: (Screen) -> Unit) {
    val s = settings(); val st = stats()
    Page(stringResource(R.string.tab_stats)) {
        Note(stringResource(R.string.stats_rule))
        Section(stringResource(R.string.month_title)) { Month(st.balance(s.expenses, s.costs), s, go) }
        Section(stringResource(R.string.hours_title), stringResource(R.string.hours_note)) {
            if (st.hours.isEmpty()) Note(stringResource(R.string.hours_none)) else Hours(st.hours)
        }
        val apps = listOf(Platform.BOLT, Platform.UBER)
        if (s.acceptance) Section(stringResource(R.string.acceptance), stringResource(R.string.acceptance_what)) {
            for (p in apps) {
                Text(p.label, style = MaterialTheme.typography.titleSmall)
                val a = st.acceptance(p)
                if (a == null) Note(stringResource(R.string.offers_so_far, st.answered(p), Stats.MIN_OFFERS))
                else Stat("${a.now.count * 100 / a.now.of}%", stringResource(R.string.acceptance_of, a.now.count, a.now.of))
            }
        }
        Section(stringResource(R.string.versus_title), stringResource(R.string.versus_note)) { Versus(apps.map { it to st.app(it) }) }
        Section(stringResource(R.string.client_title), stringResource(R.string.client_note)) {
            val k = st.clientKm
            if (k == null) Note(stringResource(R.string.client_none))
            else Stat("${Math.round(k.client * 100 / k.driven)}%", pluralStringResource(R.plurals.client_of, k.shifts, Format.number(k.client, 0), k.driven, k.shifts))
        }
        Section(stringResource(R.string.extra_title), stringResource(R.string.extra_note)) {
            val v = st.extraPerRide
            if (v.value == null) Missing(v) else Stat(stringResource(R.string.minutes_n, Math.round(v.value!!)), pluralStringResource(R.plurals.from_rides, v.cases, v.cases))
        }
        Section(stringResource(R.string.real_title), stringResource(R.string.real_note)) {
            for (p in listOf(Platform.BOLT, Platform.UBER)) {
                val v = st.realTime(p)
                Text(p.label, style = MaterialTheme.typography.titleSmall)
                if (v.value == null) Missing(v)
                else Stat(stringResource(R.string.real_of_20, Math.round(v.value!! * 20)), pluralStringResource(R.plurals.from_rides, v.cases, v.cases))
            }
        }
    }
}

/** The two apps side by side. */
@Composable
private fun Versus(apps: List<Pair<Platform, AppFigures>>) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    for ((p, a) in apps) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(p.label, style = MaterialTheme.typography.titleSmall)
        if (a.perKm.value == null) Note(stringResource(R.string.offers_so_far, a.offers, Stats.MIN_OFFERS))
        else {
            Stat(Format.number(a.perKm.value, 2), "lei/km"); Stat(Format.number(a.perHour.value, 0), "lei/h")
            Note(pluralStringResource(R.plurals.from_offers, a.offers, a.offers))
        }
    }
}

@Composable private fun Missing(t: Typical) = Note(stringResource(R.string.need_more, t.cases, t.needed))

@Composable
private fun Month(b: Balance?, s: Settings, go: (Screen) -> Unit) {
    if (b == null) Note(stringResource(R.string.month_none))
    else {
        val any = s.expenses.any { it.amount != null } || b.car != null
        if (any) Stat(Format.money(b.left) + " lei", stringResource(R.string.month_left, b.days))
        Line(stringResource(R.string.month_earned), "${Format.money(b.earned)} lei")
        b.car?.let { Line(stringResource(R.string.month_car, Format.number(b.km, 0)), "−${Format.money(it)} lei") } ?: Note(stringResource(R.string.month_no_car))
        if (b.expenses > 0) Line(stringResource(R.string.month_expenses), "−${Format.money(b.expenses)} lei")
        if (b.doubtful > 0) Note(pluralStringResource(R.plurals.doubtful, b.doubtful, b.doubtful))
        if (b.unsure > 0) Note(pluralStringResource(R.plurals.unsure_month, b.unsure, b.unsure))
        b.breakEven?.let { Line(stringResource(R.string.month_even), Format.number(it, 2) + " lei/km") }
        Note(stringResource(R.string.month_note))
    }
    OutlinedButton({ go(Screen.EXPENSES) }) { Text(stringResource(R.string.expenses)) }
}

@Composable
private fun Line(label: String, value: String) = Row(verticalAlignment = Alignment.CenterVertically) { Note(label, Modifier.weight(1f).padding(end = 8.dp)); Text(value) }

fun dayName(d: Int): String = DayOfWeek.of(d).getDisplayName(DayStyle.SHORT, Format.locale).trimEnd('.').replaceFirstChar(Char::uppercase)

/** Days across, hours down; only hours that were worked. */
@Composable
private fun Hours(cells: List<HourCell>) {
    val by = cells.associateBy { it.day to it.hour }
    val low = cells.minOf { it.perHour }; val high = cells.maxOf { it.perHour }
    val dim = MaterialTheme.colorScheme.surfaceContainerHighest; val strong = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Spacer(Modifier.width(30.dp))
            for (d in 1..7) Text(dayName(d), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
        for (h in cells.map { it.hour }.distinct().sorted()) Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$h", Modifier.width(30.dp), style = MaterialTheme.typography.labelMedium)
            for (d in 1..7) {
                val x = by[d to h]
                val f = if (x == null) 0f else if (high > low) ((x.perHour - low) / (high - low)).toFloat() else 1f
                val ground = if (x == null) Color.Transparent else lerp(dim, strong, f)
                val spoken = x?.let { "${dayName(d)} $h: ${Format.number(it.perHour, 0)} lei/h" }
                Box(Modifier.weight(1f).height(30.dp).clip(RoundedCornerShape(5.dp)).background(ground).clearAndSetSemantics { spoken?.let { contentDescription = it } }, contentAlignment = Alignment.Center) {
                    if (x != null) Text(Format.number(x.perHour, 0), style = MaterialTheme.typography.labelLarge, color = if (ground.luminance() > 0.18f) Color(0xFF0C1115) else Color.White, maxLines = 1)
                }
            }
        }
    }
    val best = cells.first()
    Note(stringResource(R.string.hours_best, dayName(best.day), best.hour, best.hour + 1, Format.number(best.perHour, 0), Format.duration(best.workedMs)))
}

@Composable
fun Expenses(back: () -> Unit) {
    val s = settings()
    fun edit(f: (List<Expense>) -> List<Expense>) = App.settings.update { it.copy(expenses = f(it.expenses)) }
    Page(stringResource(R.string.expenses), back) {
        Note(stringResource(R.string.expenses_note))
        s.expenses.forEachIndexed { i, e ->
            // The size is part of the key, so fields do not keep a deleted neighbour's text.
            key(i, s.expenses.size) {
                fun put(x: Expense) = edit { l -> l.mapIndexed { j, o -> if (j == i) x else o } }
                Section {
                    var name by remember { mutableStateOf(e.name) }
                    OutlinedTextField(name, { name = it; put(App.settings.now.expenses[i].copy(name = it)) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.expense_name)) }, singleLine = true)
                    OptionalNumberField(stringResource(R.string.expense_amount), e.amount, if (e.per == Per.PERCENT) "%" else "lei") { put(App.settings.now.expenses[i].copy(amount = it)) }
                    Choice(listOf(Per.MONTH to stringResource(R.string.per_month), Per.WEEK to stringResource(R.string.per_week), Per.DAY to stringResource(R.string.per_day), Per.RIDE to stringResource(R.string.per_ride), Per.PERCENT to stringResource(R.string.per_percent)), e.per) { put(App.settings.now.expenses[i].copy(per = it)) }
                    TextButton({ edit { l -> l.filterIndexed { j, _ -> j != i } } }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        Button({ edit { it + Expense() } }) { Text(stringResource(R.string.expense_add)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HourLimits(back: () -> Unit) {
    val s = settings(); val st = stats()
    fun edit(f: (List<TimeLimits>) -> List<TimeLimits>) = App.settings.update { it.copy(timeLimits = f(it.timeLimits)) }
    Page(stringResource(R.string.hour_limits), back) {
        Note(stringResource(R.string.hour_limits_note))
        s.timeLimits.forEachIndexed { i, r ->
            key(i, s.timeLimits.size) {
                fun put(f: (TimeLimits) -> TimeLimits) = edit { l -> l.mapIndexed { j, o -> if (j == i) f(o) else o } }
                Section {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (d in 1..7) FilterChip(d in r.days, { put { it.copy(days = if (d in it.days) it.days - d else it.days + d) } }, { Text(dayName(d)) })
                    }
                    if (r.days.isEmpty()) Text(stringResource(R.string.pick_day), color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField(stringResource(R.string.from_hour), r.from.toDouble(), "h", Modifier.weight(1f)) { v -> put { it.copy(from = v.toInt().coerceIn(0, 23)) } }
                        NumberField(stringResource(R.string.to_hour), r.to.toDouble(), "h", Modifier.weight(1f)) { v -> put { it.copy(to = v.toInt().coerceIn(0, 24)) } }
                    }
                    if (r.from >= r.to) Note(stringResource(R.string.next_day))
                    LimitFields(r.limits, st) { t -> put { it.copy(limits = t(it.limits)) } }
                    TextButton({ edit { l -> l.filterIndexed { j, _ -> j != i } } }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        Button({ edit { it + TimeLimits() } }) { Text(stringResource(R.string.add_hours)) }
    }
}

@Composable
fun LimitFields(t: Thresholds, st: Stats, change: ((Thresholds) -> Thresholds) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OptionalNumberField(stringResource(R.string.good_from), t.goodPerKm, "lei/km", Modifier.weight(1f)) { v -> change { it.copy(goodPerKm = v) } }
        OptionalNumberField(stringResource(R.string.ok_from), t.okPerKm, "lei/km", Modifier.weight(1f)) { v -> change { it.copy(okPerKm = v) } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OptionalNumberField(stringResource(R.string.good_from), t.goodPerHour, "lei/h", Modifier.weight(1f)) { v -> change { it.copy(goodPerHour = v) } }
        OptionalNumberField(stringResource(R.string.ok_from), t.okPerHour, "lei/h", Modifier.weight(1f)) { v -> change { it.copy(okPerHour = v) } }
    }
    fun over(ok: Double?, good: Double?) = ok != null && good != null && ok > good
    if (over(t.okPerKm, t.goodPerKm) || over(t.okPerHour, t.goodPerHour)) Text(stringResource(R.string.limits_swapped), color = MaterialTheme.colorScheme.error)
    if (t != Thresholds(rateBy = t.rateBy)) Share(st, t)
}

/** What these limits would have done to offers really seen. */
@Composable
fun Share(st: Stats, t: Thresholds) {
    val by = settings().rateBy
    if (st.offersKnown > 0) { val c = st.rated(t.copy(rateBy = by), Rating.GOOD); Note(stringResource(R.string.green_share, c.count, c.of)) }
}
