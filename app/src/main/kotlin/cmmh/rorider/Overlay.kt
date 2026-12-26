// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Owns the floating window of one driver app. Main thread only.
 * [other] is where the other app's card is, if it is up; this one then goes under or over it.
 */
class Overlay(private val service: AccessibilityService, words: Context, private val other: () -> Rect?, private val onDismiss: () -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val view = HudView(words)
    private var attached = false
    private var dragging = false
    /** Came up while the other card was there. Its place is temporary and never saved. */
    private var second = false
    private var moved = false
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START; title = "RoRider" }

    init { drag() }

    /** Screen area of the card, for keeping it out of whole-screen shots. */
    val bounds: Rect? get() = if (attached) Rect(params.x, params.y, params.x + view.measuredWidth, params.y + view.measuredHeight) else null

    fun show(state: HudState) {
        if (attached && (dragging || state == view.state)) return
        view.state = state
        if (!attached) { second = other() != null; moved = false }
        place()
        if (attached) wm.updateViewLayout(view, params)
        // Android can refuse the window while the service is being switched off.
        else attached = runCatching { wm.addView(view, params) }.isSuccess
    }

    fun hide() {
        // A finger may still be on the card; it will not report being lifted.
        dragging = false
        if (attached) { attached = false; wm.removeView(view) }
    }

    private val landscape get() = service.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** Free space left around the card: x, y and the top inset. */
    private fun room(): Triple<Int, Int, Int> {
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val m = service.resources.displayMetrics
        val top = (24 * m.density).roundToInt()
        val size = if (android.os.Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds else Rect(0, 0, m.widthPixels, m.heightPixels)
        return Triple((size.width() - view.measuredWidth).coerceAtLeast(1), (size.height() - top * 2 - view.measuredHeight).coerceAtLeast(1), top)
    }

    private fun place() {
        val (w, h, top) = room()
        if (second) {
            val o = other()
            if (moved || o == null) return
            val gap = (8 * service.resources.displayMetrics.density).roundToInt()
            params.x = o.left.coerceIn(0, w)
            params.y = if (o.bottom + gap <= top + h) o.bottom + gap else (o.top - gap - view.measuredHeight).coerceAtLeast(top)
            return
        }
        val look = App.settings.now.hud
        val p = if (landscape) look.landscape else look.portrait
        params.x = (p.x.coerceIn(0f, 1f) * w).roundToInt()
        params.y = top + (p.y.coerceIn(0f, 1f) * h).roundToInt()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun drag() {
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragged = false
        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; dragged = false; dragging = true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragged && (abs(dx) > slop || abs(dy) > slop)) { dragged = true; moved = true }
                    if (dragged && attached) {
                        val (w, h, top) = room()
                        params.x = (startX + dx.roundToInt()).coerceIn(0, w)
                        params.y = (startY + dy.roundToInt()).coerceIn(top, top + h)
                        wm.updateViewLayout(view, params)
                    }
                }
                MotionEvent.ACTION_CANCEL -> dragging = false
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    if (dragged && !second) {
                        val (w, h, top) = room()
                        val p = Pos(params.x / w.toFloat(), (params.y - top) / h.toFloat())
                        App.settings.update { s -> s.copy(hud = if (landscape) s.hud.copy(landscape = p) else s.hud.copy(portrait = p)) }
                    } else if (!dragged && e.eventTime - e.downTime < 500) { hide(); onDismiss() }
                }
            }
            true
        }
    }
}
