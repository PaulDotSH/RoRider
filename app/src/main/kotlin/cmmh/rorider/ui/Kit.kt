// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider.ui

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import cmmh.rorider.*
import cmmh.rorider.R
import cmmh.rorider.engine.*

private val Dark = darkColorScheme(
    primary = Color(0xFF9DC2FF), onPrimary = Color(0xFF08244D), primaryContainer = Color(0xFF26436F), onPrimaryContainer = Color(0xFFDCE8FF), inversePrimary = Color(0xFF1F5CB8),
    secondaryContainer = Color(0xFF29384C), onSecondaryContainer = Color(0xFFDCE6F3),
    background = Color(0xFF101418), onBackground = Color(0xFFE9EEF3), surface = Color(0xFF101418), onSurface = Color(0xFFE9EEF3),
    surfaceContainerLowest = Color(0xFF0C0F13), surfaceContainerLow = Color(0xFF161B21), surfaceContainer = Color(0xFF1A2027), surfaceContainerHigh = Color(0xFF222A33), surfaceContainerHighest = Color(0xFF2B343F),
    surfaceVariant = Color(0xFF2B343F), onSurfaceVariant = Color(0xFFAEBAC8), outline = Color(0xFF66727F), outlineVariant = Color(0xFF303A45),
    error = Color(0xFFFF8F82), onError = Color(0xFF4A0B05),
)
private val Light = lightColorScheme(
    primary = Color(0xFF1F5CB8), onPrimary = Color.White, primaryContainer = Color(0xFFD6E4FF), onPrimaryContainer = Color(0xFF0A2A5C), inversePrimary = Color(0xFF9DC2FF),
    secondaryContainer = Color(0xFFDDE6F1), onSecondaryContainer = Color(0xFF1C2938),
    background = Color(0xFFF2F5F8), onBackground = Color(0xFF141A20), surface = Color(0xFFF2F5F8), onSurface = Color(0xFF141A20),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF8FAFC), surfaceContainer = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFE8EDF2), surfaceContainerHighest = Color(0xFFDFE5EC),
    surfaceVariant = Color(0xFFDFE5EC), onSurfaceVariant = Color(0xFF505C69), outline = Color(0xFF7A8794), outlineVariant = Color(0xFFD0D8E0),
    error = Color(0xFFB3261E),
)

private val Condensed = FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD))
/** Figures use the same condensed bold as the card on the road. */
val Figure = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 32.sp, fontFeatureSettings = "tnum")

@Composable
fun Theme(content: @Composable () -> Unit) {
    val dark = when (settings().look) { Look.DARK -> true; Look.LIGHT -> false; Look.SYSTEM -> isSystemInDarkTheme() }
    val activity = LocalActivity.current as? ComponentActivity
    // The clock and navigation icons must follow the app's look, not the phone's.
    LaunchedEffect(dark, activity) {
        val bars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
        activity?.enableEdgeToEdge(bars, bars)
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light) { Surface(color = MaterialTheme.colorScheme.background, content = content) }
}

/** A page with a title and an optional way back; content scrolls. */
@Composable
fun Page(title: String, back: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        PageTitle(title, back)
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
        )
    }
}

@Composable
fun PageTitle(title: String, back: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().padding(start = if (back == null) 16.dp else 4.dp, top = 12.dp, end = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    if (back != null) IconButton(back) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
}

@Composable
fun Section(title: String? = null, note: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    if (title != null) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        if (note != null) Note(note)
    }
    content()
}

@Composable fun Note(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Toggle(label: String, checked: Boolean, note: String? = null, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(label); if (note != null) Note(note) }
    Switch(checked, null)
}

@Composable
fun LinkRow(label: String, note: String? = null, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(vertical = 6.dp), verticalArrangement = Arrangement.Center,
) { Text(label, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium); if (note != null) Note(note) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) -> FilterChip(v == selected, { onSelect(v) }, { Text(label) }) }
    }

/** "1.250", "1,250" or "1 250", also with cents: "1.250,50". */
private val THOUSANDS = Regex("""[1-9]\d{0,2}([., ])\d{3}(?:\1\d{3})*((?!\1)[.,]\d{1,2})?""")

/** In lei and km nobody writes thousandths, so three digits after the mark mean thousands there. A price per litre may have them. */
fun parseNumber(s: String, unit: String): Double? {
    val t = s.trim()
    val m = THOUSANDS.matchEntire(t)?.takeIf { unit == "lei" || unit == "km" || it.groupValues[1] == " " || it.groupValues[2].isNotEmpty() }
    return (if (m == null) t else t.replace(m.groupValues[1], "")).replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
}

fun plain(v: Double?): String = v?.let { java.math.BigDecimal(it).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', java.text.DecimalFormatSymbols.getInstance(Format.locale).decimalSeparator) }.orEmpty()

/** Saves while typing, but only valid numbers; an invalid one is marked and the old value stays. */
@Composable
fun NumberField(label: String, value: Double, unit: String, modifier: Modifier = Modifier, onChange: (Double) -> Unit) =
    OptionalNumberField(label, value, unit, modifier, optional = false) { onChange(it!!) }

@Composable
fun OptionalNumberField(label: String, value: Double?, unit: String, modifier: Modifier = Modifier, optional: Boolean = true, onChange: (Double?) -> Unit) {
    var text by remember { mutableStateOf(plain(value)) }
    // Outside changes (an imported backup, a reset) replace the text; the user's own typing does not.
    LaunchedEffect(value) { if (parseNumber(text, unit) != value && !(text.isBlank() && value == null)) text = plain(value) }
    val bad = if (text.isBlank()) !optional else parseNumber(text, unit) == null
    OutlinedTextField(
        text, { t -> text = t; if (t.isBlank()) { if (optional) onChange(null) } else parseNumber(t, unit)?.let(onChange) },
        modifier.fillMaxWidth(), label = { Text(if (text.isBlank()) "$label ($unit)" else label) }, suffix = { Text(unit) }, isError = bad, singleLine = true,
        supportingText = if (bad) ({ Text(stringResource(R.string.bad_number)) }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

@Composable
fun Stat(value: String, label: String, modifier: Modifier = Modifier) = Column(modifier) {
    Text(value, style = Figure); Note(label)
}

/** The real card, drawn by the same view that floats over the driver apps. */
@Composable
fun HudPreview(offer: Offer, s: Settings, modifier: Modifier = Modifier, green: Boolean = false) {
    val st = stats()
    val v = remember(offer, s, st) { Insights.judge(offer, s, st).let { if (green) it.copy(metrics = it.metrics.copy(rating = Rating.GOOD)) else it } }
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AndroidView({ HudView(it) }, update = { it.state = HudState(offer, v, s.hud, example = offer === HudService.DEMO) })
    }
}

@Composable
fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismiss, confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(action) } },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } }, title = { Text(title) }, text = { Text(text) },
)

@Composable fun settings(): Settings = App.settings.flow.collectAsState().value
