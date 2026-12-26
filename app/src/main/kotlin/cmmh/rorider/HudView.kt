// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import cmmh.rorider.engine.Metrics
import cmmh.rorider.engine.Offer
import cmmh.rorider.engine.Rating
import cmmh.rorider.engine.Warning
import kotlin.math.ceil

data class HudState(val offer: Offer, val verdict: Verdict, val look: HudSettings, val example: Boolean = false) { val metrics: Metrics get() = verdict.metrics }

/**
 * The offer card. The rating colours the whole headline band, so it reads from the corner of the eye;
 * the word next to it says the same without colour.
 */
class HudView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private var s = 1f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); fontFeatureSettings = "tnum" }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    private val clip = Path()
    private var cells: List<Cell> = emptyList()
    private var ratingWord = ""
    private var platform = ""
    private var notes: List<String> = emptyList()

    var state: HudState? = null
        set(v) {
            if (v == field) return
            field = v ?: return
            s = v.look.scale * dp
            cells = Format.cells(context, v.look.fields, v.offer, v.verdict)
            ratingWord = if (v.metrics.rating == Rating.UNKNOWN) "" else context.getString(v.metrics.rating.label)
            platform = listOfNotNull(if (v.example) context.getString(R.string.example) else v.offer.platform.label, v.offer.multiplier?.let { Format.number(it, 1) + "×" }).joinToString(" ")
            notes = wrap(if (v.example) emptyList() else Format.notes(context, v.verdict))
            contentDescription = (listOf(platform, ratingWord) + cells.map { "${it.label} ${it.value} ${it.unit}" } + notes).joinToString(", ")
            requestLayout(); invalidate()
        }

    private fun wrap(parts: List<String>): List<String> {
        small.textSize = NOTE * s
        val max = (WIDTH - 2 * PAD) * s
        return parts.fold(mutableListOf<String>()) { out, p ->
            val joined = out.lastOrNull()?.let { "$it · $p" }
            if (joined != null && small.measureText(joined) <= max) out[out.lastIndex] = joined
            else {
                // Too long for one line: break between words.
                var line = ""
                for (w in p.split(' ')) { val next = if (line.isEmpty()) w else "$line $w"; if (small.measureText(next) <= max || line.isEmpty()) line = next else { out += line; line = w } }
                out += line
            }
            out
        }
    }

    private val rowsOfCells get() = ceil((cells.size - 1).coerceAtLeast(0) / 2f).toInt()

    private fun stripCells() = cells.drop(1).take(3).map { "${it.value} ${it.unit}".trim() } +
        // The strip has no room for notes, but doubtful figures must never look certain.
        (if (state?.metrics?.warnings.orEmpty().any { it == Warning.PARTIAL || it == Warning.VERIFY }) listOf("⚠") else emptyList())

    override fun onMeasure(w: Int, h: Int) {
        val look = state?.look ?: return setMeasuredDimension(0, 0)
        s = look.scale * dp
        size(look)
        // Never wider than the screen: what sticks out could not even be dragged into view.
        val max = if (MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED) resources.displayMetrics.widthPixels else MeasureSpec.getSize(w)
        if (measuredWidth > max) {
            s *= max / measuredWidth.toFloat(); size(look)
            // Android first offers a floating window 320 dp, and more only if the view says that is too little.
            setMeasuredDimension(measuredWidth or MEASURED_STATE_TOO_SMALL, measuredHeight)
        }
    }

    private fun size(look: HudSettings) {
        if (look.strip) {
            number.textSize = 24 * s
            val head = number.measureText(cells.first().value)
            small.textSize = 13 * s
            val unit = small.measureText(cells.first().unit)
            number.textSize = 17 * s
            val rest = stripCells().sumOf { (number.measureText(it) + 14 * s).toDouble() }.toFloat()
            setMeasuredDimension((head + unit + rest + 38 * s).toInt(), (44 * s).toInt())
        } else {
            val notesH = if (notes.isEmpty()) 0f else 6f + notes.size * NOTE * 1.4f
            setMeasuredDimension((WIDTH * s).toInt(), ((BAND + 8 + rowsOfCells * ROW + notesH + 6) * s).toInt())
        }
    }

    override fun onDraw(c: Canvas) {
        val st = state ?: return
        val look = st.look
        val alpha = (look.opacity.coerceIn(0.4f, 1f) * 255).toInt()
        val rating = RatingColors.of(st.metrics.rating, look.colorBlind)
        val ground = if (look.light) 0xFFF6F8FA.toInt() else 0xFF12171D.toInt()
        val ink = if (look.light) 0xFF12171D.toInt() else 0xFFF1F4F7.toInt()
        val quiet = if (look.light) 0xFF56616E.toInt() else 0xFFA3AFBC.toInt()
        val onRating = 0xFF0C1115.toInt()
        val w = width.toFloat(); val h = height.toFloat(); val r = 12 * s

        clip.reset(); clip.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
        c.save(); c.clipPath(clip)
        fill.color = ground; fill.alpha = alpha; c.drawRect(0f, 0f, w, h, fill)
        fill.color = rating
        val head = cells.first()
        if (look.strip) {
            number.textSize = 24 * s; small.textSize = 13 * s
            val valueW = number.measureText(head.value)
            val bandW = valueW + small.measureText(head.unit) + 24 * s
            c.drawRect(0f, 0f, bandW, h, fill)
            val y = h / 2 + 8.5f * s
            text(c, head.value, 10 * s, y, number, onRating)
            text(c, head.unit, 14 * s + valueW, y, small, onRating)
            var x = bandW + 12 * s
            number.textSize = 17 * s
            for (t in stripCells()) { text(c, t, x, h / 2 + 6 * s, number, ink); x += number.measureText(t) + 14 * s }
        } else {
            c.drawRect(0f, 0f, w, BAND * s, fill)
            small.textSize = 12 * s
            val platformX = w - PAD * s - small.measureText(platform)
            text(c, platform, platformX, 18 * s, small, onRating)
            number.textSize = 17 * s
            val wordX = w - PAD * s - number.measureText(ratingWord)
            text(c, ratingWord, wordX, 40 * s, number, onRating)
            small.textSize = 14 * s
            val unitW = if (head.unit.isEmpty()) 0f else small.measureText(head.unit) + 5 * s
            number.textSize = 36 * s
            // A distance with its minutes is too long for this size.
            val room = minOf(platformX, wordX - unitW) - (PAD + 6) * s
            val wanted = number.measureText(head.value)
            if (wanted > room) number.textSize *= room / wanted
            text(c, head.value, PAD * s, 40 * s, number, onRating)
            text(c, head.unit, PAD * s + number.measureText(head.value) + 5 * s, 40 * s, small, onRating)

            cells.drop(1).forEachIndexed { i, cell ->
                val cx = if (i % 2 == 0) PAD * s else w / 2 + 4 * s
                val top = (BAND + 8 + (i / 2) * ROW) * s
                small.textSize = 11 * s
                text(c, cell.label, cx, top + 11 * s, small, quiet)
                number.textSize = 20 * s
                val room = w / 2 - (PAD + 4) * s
                small.textSize = 12 * s
                val unitW = if (cell.unit.isEmpty()) 0f else small.measureText(cell.unit) + 4 * s
                val wanted = number.measureText(cell.value)
                if (wanted + unitW > room) number.textSize *= (room - unitW) / wanted
                text(c, cell.value, cx, top + 31 * s, number, ink)
                text(c, cell.unit, cx + number.measureText(cell.value) + 4 * s, top + 31 * s, small, quiet)
            }
            small.textSize = NOTE * s
            var y = (BAND + 8 + rowsOfCells * ROW + 4 + NOTE) * s
            for (n in notes) { text(c, n, PAD * s, y, small, ink); y += NOTE * 1.4f * s }
        }
        c.restore()
        if (st.metrics.passes == true) {
            stroke.color = RatingColors.of(Rating.GOOD, look.colorBlind); stroke.strokeWidth = 3 * s
            c.drawRoundRect(1.5f * s, 1.5f * s, w - 1.5f * s, h - 1.5f * s, r, r, stroke)
        }
    }

    private fun text(c: Canvas, t: String, x: Float, y: Float, p: Paint, color: Int) { p.color = color; c.drawText(t, x, y, p) }

    private companion object {
        const val WIDTH = 224f; const val BAND = 52f; const val ROW = 38f; const val PAD = 12f; const val NOTE = 12.5f
    }
}
