// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import android.accessibilityservice.AccessibilityService
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.LocaleList
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import cmmh.rorider.engine.*
import kotlin.coroutines.resume

/**
 * Reads the driver apps' screens and draws the card over them. Strictly read-only: it never clicks,
 * types or gestures. Everything happens in one loop, so two reads can never overlap.
 */
class HudService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Everything known about one driver app. The two never share state: both can have an offer or a ride at once. */
    private class Lane(val platform: Platform) {
        val tracker = OfferTracker()
        val watch = RideWatch()
        /** History as it was when the offer appeared, so the card does not change under the driver's eyes. */
        var known: Stats? = null
        var recordId = 0L
        var recordTs = 0L
        var shownTs = 0L
        var rideText: List<String> = emptyList()
        var judged: Pair<List<Any>, Verdict>? = null
        lateinit var overlay: Overlay
    }
    private val lanes = Platform.entries.associateWith(::Lane)
    private fun others(l: Lane) = lanes.values.filter { it !== l }

    /** Last picture of a window. */
    private class Shot(val at: Long, val print: Int = 0, val reading: Reading? = null, val lines: List<String> = emptyList())
    private val shots = HashMap<Int, Shot>()

    private lateinit var alerts: Alerts
    private lateinit var words: Context
    private var recheck: Job? = null
    private var recheckDue = 0L
    private var demo: Job? = null
    private var lastShot = 0L

    override fun onServiceConnected() {
        prepare()
        instance = this
        state.value = true
        scope.launch {
            for (x in wake) {
                delay(SETTLE_MS)
                wake.tryReceive()
                try { scan() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    // Windows and nodes vanish mid-read; the next event reads again.
                    android.util.Log.w("RoRider", "scan failed: ${e.javaClass.simpleName}")
                    // A card must not stay up because one read went wrong.
                    if (cardUp) recheckIn(VISIBLE_RECHECK_MS)
                }
            }
        }
        scope.launch { App.settings.flow.drop(1).collect { redraw(); wake.trySend(Unit) } }
        scope.launch { testMode.collect { on ->
            serviceInfo = serviceInfo?.apply { packageNames = if (on) null else Platform.entries.mapNotNull { it.packageName }.toTypedArray() }
            wake.trySend(Unit)
        } }
    }

    /** Services do not follow the per-app language by themselves, so the card and the voice get it explicitly. */
    private fun prepare() {
        if (::alerts.isInitialized) { lanes.values.forEach { it.overlay.hide() }; alerts.close() }
        val chosen = if (Build.VERSION.SDK_INT >= 33) getSystemService(LocaleManager::class.java).applicationLocales else LocaleList.getEmptyLocaleList()
        val words = if (chosen.isEmpty) this else createConfigurationContext(Configuration(resources.configuration).apply { setLocales(chosen) })
        Format.locale = words.resources.configuration.locales[0]
        this.words = words
        for (l in lanes.values) l.overlay = Overlay(this, words, other = { others(l).firstNotNullOfOrNull { it.overlay.bounds } }) {
            if (l.platform == DEMO.platform && demo != null && l.tracker.current == null) { demo?.cancel(); demo = null } else l.tracker.dismiss()
        }
        alerts = Alerts(words)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName != packageName) wake.trySend(Unit)
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); if (::alerts.isInitialized) { prepare(); redraw() } }

    override fun onDestroy() {
        instance = null; state.value = false
        testMode.value = false; protectedScreen.value = false; rideSeen.value = null
        scope.cancel()
        if (::alerts.isInitialized) { lanes.values.forEach { it.overlay.hide() }; alerts.close() }
        super.onDestroy()
    }

    private fun platformOf(pkg: CharSequence?): Platform? {
        val s = App.settings.now
        return when (val p = Platform.of(pkg)) {
            Platform.BOLT -> p.takeIf { s.bolt }
            Platform.UBER -> p.takeIf { s.uber }
            else -> Platform.OTHER.takeIf { testMode.value && pkg != null && !pkg.contentEquals(packageName) && !pkg.startsWith("com.android.systemui") }
        }
    }

    private class Target(val window: AccessibilityWindowInfo?, val root: AccessibilityNodeInfo, val platform: Platform) { val id get() = window?.id ?: -1 }

    private fun noteRide() { rideSeen.value = lanes.values.filter { it.watch.riding }.maxOfOrNull { it.watch.lastSeen } }

    private val cardUp get() = lanes.values.any { it.tracker.current != null }

    private suspend fun scan() {
        if (!App.settings.now.agreed) return
        // Nothing announces the screen coming back on with the offer long gone.
        if (!getSystemService(PowerManager::class.java).isInteractive) { if (cardUp) recheckIn(DARK_RECHECK_MS); return }
        val targets = withContext(Dispatchers.Default) {
            // Uber draws its card over whichever app is in front, so every window counts, not just the active one.
            val all = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION || it.type == AccessibilityWindowInfo.TYPE_SYSTEM }
            all.mapNotNull { w -> w.root?.let { r -> platformOf(r.packageName)?.let { Target(w, r, it) } } }.ifEmpty {
                if (all.isNotEmpty()) emptyList()
                else listOfNotNull(rootInActiveWindow?.let { r -> platformOf(r.packageName)?.let { Target(null, r, it) } })
            }
        }
        val now = SystemClock.elapsedRealtime()
        shots.keys.retainAll(targets.map { it.id }.toSet())
        for (l in lanes.values) {
            l.watch.expire(now)
            if (targets.none { it.platform == l.platform }) apply(l, l.tracker.left(now))
        }
        noteRide()
        if (targets.isEmpty()) return

        // Pictures are rationed, so the window that has waited longest goes first.
        val seen = targets.sortedBy { shots[it.id]?.at ?: 0 }.map { it.platform to readWindow(it) }
        for ((platform, windows) in seen.groupBy({ it.first }, { it.second })) {
            val l = lanes.getValue(platform)
            // One app can have several windows, such as its own screen and an offer floating over it. The offer wins.
            val (r, lines) = windows.firstOrNull { it?.first is Reading.Found } ?: run {
                // An unread window may still hold the offer that is up, so nothing can be said yet.
                if (null in windows && (l.tracker.current != null || windows.all { it == null })) return@run null
                windows.firstOrNull { it?.first is Reading.OnTrip } ?: windows.firstNotNullOf { it }
            } ?: continue
            val t = SystemClock.elapsedRealtime()
            settle(l, l.watch.read(t, r, lines))
            // A changing screen may have been caught halfway.
            if (l.watch.riding && lines != l.rideText) { l.rideText = lines; recheckIn(OCR_GAP_MS + 100) }
            apply(l, l.tracker.read(t, r, App.settings.now.hud.maxSeconds.coerceAtLeast(5) * 1000L, l.watch.riding))
        }
        noteRide()
        // While a card is up nobody promises an event when the offer goes away.
        if (cardUp) recheckIn(VISIBLE_RECHECK_MS)
        else if (rideSeen.value != null) recheckIn(TRIP_RECHECK_MS)
    }

    /** What a window says, with its text. Null when it is too soon for another picture and the last one held an offer. */
    private suspend fun readWindow(t: Target): Pair<Reading, List<String>>? {
        val lines = withContext(Dispatchers.Default) { textOf(t.root) }
        val r = OfferParser.parse(t.platform, lines)
        Inspector.add(ScreenRead(System.currentTimeMillis(), t.platform, Source.TREE, lines, r))
        if (r is Reading.Found || !wantsOcr(t.platform, lines)) return r to lines
        val shot = (if (Build.VERSION.SDK_INT >= 30) readPicture(t) else Shot(0, reading = Reading.Nothing(Why.EMPTY)))
            ?: return if (r is Reading.OnTrip) r to lines else shots[t.id]?.reading?.takeIf { it !is Reading.Found }?.let { it to lines + shots.getValue(t.id).lines }
        val ocr = shot.reading!!
        // The picture may still show the screen before this one, so a ride that its own text describes is read from that text.
        if (r is Reading.OnTrip && ocr !is Reading.Found && RideWatch.names(lines)) return r to lines
        // A picture that shows nothing takes nothing away from the text.
        return (if (ocr !is Reading.Nothing || (r is Reading.Nothing && ocr.why != Why.EMPTY)) ocr else r) to lines + shot.lines
    }

    /** Bolt exposes its text; pictures are for screens that expose next to nothing. */
    private fun wantsOcr(p: Platform, lines: List<String>) = Build.VERSION.SDK_INT >= 30 && App.settings.now.ocr && when (p) {
        Platform.BOLT -> lines.sumOf { it.length } < 40
        else -> true
    }

    private fun textOf(root: AccessibilityNodeInfo): List<String> {
        val out = ArrayList<String>()
        var nodes = 0
        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (++nodes > 1500 || depth > 40 || !n.isVisibleToUser) return
            val text = n.text?.toString()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            if (text.isNotEmpty() && !n.isPassword) out += text.take(400)
            if (desc.isNotEmpty() && desc != text) out += desc.take(400)
            for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
        }
        visit(root, 0)
        return out
    }

    /** Null when it is too soon for another picture. A refused or black one reads as an empty screen, so an old card goes away. */
    @RequiresApi(30)
    private suspend fun readPicture(t: Target): Shot? {
        val wait = lastShot + OCR_GAP_MS - SystemClock.elapsedRealtime()
        if (wait > 0) { recheckIn(wait); return null }
        lastShot = SystemClock.elapsedRealtime()
        val old = shots[t.id]
        val area = Rect().also { t.window?.getBoundsInScreen(it) }
        val covered = Build.VERSION.SDK_INT < 34 && lanes.values.any { l -> l.overlay.bounds?.let { area.isEmpty || Rect.intersects(it, area) } == true }
        val empty = Shot(lastShot, 0, Reading.Nothing(Why.EMPTY))
        val shot = withTimeoutOrNull(PICTURE_TIMEOUT_MS) { screenshot(t.window) } ?: return empty.also { shots[t.id] = it }
        var free = true
        try {
            val print = withContext(Dispatchers.Default) { if (Ocr.isBlack(shot)) 0 else Ocr.fingerprint(shot) }
            protectedScreen.value = print == 0
            if (print == 0) return empty.also { shots[t.id] = it }
            if (old?.reading != null && print == old.print) return Shot(lastShot, print, old.reading, old.lines).also { shots[t.id] = it }
            val lines = withTimeoutOrNull(PICTURE_TIMEOUT_MS) { Ocr.lines(shot) }
            // The recogniser may still be using the picture, so it is left for the garbage collector.
            if (lines == null) { free = false; error("recognition timed out") }
            val r = OfferParser.parse(t.platform, lines, Source.OCR)
            Inspector.add(ScreenRead(System.currentTimeMillis(), t.platform, Source.OCR, lines, r))
            // Below Android 14 the card itself hides part of the picture. A price or a leg missing there may just be covered.
            if (covered && r is Reading.Nothing && (r.why == Why.NO_PRICE || r.why == Why.NO_LEGS)) return null
            return Shot(lastShot, print, r, lines).also { shots[t.id] = it }
        } finally { if (free) shot.recycle() }
    }

    @RequiresApi(30)
    private suspend fun screenshot(window: AccessibilityWindowInfo?): Bitmap? = suspendCancellableCoroutine { cont ->
        val single = Build.VERSION.SDK_INT >= 34 && window != null
        val bounds = Rect().also { window?.getBoundsInScreen(it) }
        val callback = object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val bitmap = result.hardwareBuffer.use { buffer ->
                    val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                    hw?.copy(Bitmap.Config.ARGB_8888, true).also { hw?.recycle() }
                }
                if (bitmap != null && !single) lanes.values.mapNotNull { it.overlay.bounds }.forEach { Canvas(bitmap).drawRect(it, Paint().apply { color = Color.BLACK }) }
                val cropped = if (bitmap == null || single || bounds.isEmpty || !bounds.intersect(0, 0, bitmap.width, bitmap.height)) bitmap
                else Bitmap.createBitmap(bitmap, bounds.left, bounds.top, bounds.width(), bounds.height()).also { if (it !== bitmap) bitmap.recycle() }
                if (cont.isActive) cont.resume(cropped) else cropped?.recycle()
            }
            override fun onFailure(errorCode: Int) {
                if (Build.VERSION.SDK_INT >= 34 && errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) protectedScreen.value = true
                if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) recheckIn(OCR_GAP_MS)
                if (cont.isActive) cont.resume(null)
            }
        }
        if (Build.VERSION.SDK_INT >= 34 && window != null) takeScreenshotOfWindow(window.id, mainExecutor, callback)
        else takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, callback)
    }

    private fun recheckIn(ms: Long) {
        // The clock that delay() follows: it stands still while the phone sleeps.
        val due = SystemClock.uptimeMillis() + ms
        if (recheck?.isActive == true && recheckDue <= due) return
        recheck?.cancel()
        recheckDue = due
        recheck = scope.launch { delay(ms); wake.trySend(Unit) }
    }

    private suspend fun apply(l: Lane, action: OfferTracker.Action) {
        when (action) {
            OfferTracker.Action.None -> Unit
            is OfferTracker.Action.Recheck -> recheckIn(action.delayMs)
            is OfferTracker.Action.Show -> {
                l.known = Insights.stats.value
                l.shownTs = System.currentTimeMillis()
                redraw()
                if (!action.repeat) {
                    if (l.tracker.visible) alerts.announce(action.offer, verdict(l, action.offer), wait = others(l).any { it.tracker.visible })
                    record(l, action.offer, new = true)
                    if (l.tracker.offeredOnTrip && l.recordId != 0L) settle(l, l.watch.offered(SystemClock.elapsedRealtime(), l.recordId, action.offer))
                }
            }
            is OfferTracker.Action.Update -> {
                if (action.completed && l.tracker.visible) alerts.announce(action.offer, verdict(l, action.offer), wait = others(l).any { it.tracker.visible })
                record(l, action.offer, new = false)
            }
            is OfferTracker.Action.Gone -> if (action.accepted == true && l.recordId != 0L) {
                val id = l.recordId
                l.watch.accepted(SystemClock.elapsedRealtime(), id, action.offer)
                val both = overlap(l)
                withContext(Dispatchers.IO) { App.db.setOutcome(id, Outcome.ACCEPTED, duringRide = both) }
            } else if (action.late && l.recordId != 0L) { val id = l.recordId; withContext(Dispatchers.IO) { App.db.ask(id) } }
        }
        redraw()
    }

    /** A ride just began in this app. True when the other app has one too; then neither can be timed. */
    private fun overlap(l: Lane): Boolean {
        val busy = others(l).filter { it.watch.riding }
        if (busy.isNotEmpty()) (busy + l).forEach { it.watch.overlapped() }
        return busy.isNotEmpty()
    }

    private suspend fun settle(l: Lane, events: List<RideWatch.Event>) {
        if (events.isEmpty()) return
        val both = events.any { it is RideWatch.Event.Accepted } && overlap(l)
        withContext(Dispatchers.IO) {
            for (e in events) when (e) {
                is RideWatch.Event.Accepted -> App.db.settle(e.id, Outcome.ACCEPTED, ownRide = e.next && !both)
                is RideWatch.Event.Refused -> App.db.settle(e.id, Outcome.REFUSED)
                is RideWatch.Event.Ended -> App.db.setRideMinutes(e.id, e.min)
            }
        }
    }

    private suspend fun record(l: Lane, o: Offer, new: Boolean) {
        val s = App.settings.now
        if (new) { l.recordId = 0; l.recordTs = System.currentTimeMillis() }
        // Test mode reads gallery pictures; those are not rides.
        if (!s.history || o.platform == Platform.OTHER || (!new && l.recordId == 0L)) return
        val row = o.toRow(l.recordTs, l.recordId, s.houseNumbers, l.tracker.offeredOnTrip)
        withContext(Dispatchers.IO) {
            if (!new) return@withContext App.db.refine(row)
            if (s.autoShift) App.db.startShift(Shift(start = l.recordTs))
            l.recordId = App.db.saveOffer(row)
        }
    }

    private fun verdict(l: Lane, o: Offer): Verdict {
        val s = App.settings.now; val st = if (o === DEMO) Insights.stats.value else l.known ?: Insights.stats.value
        val key = listOf(o, s, st)
        l.judged?.let { if (it.first == key) return it.second }
        return Insights.judge(o, s, st, if (o === DEMO) System.currentTimeMillis() else l.shownTs).also { l.judged = key to it }
    }

    private fun redraw() {
        // Cards leave before others come, so a card never makes room for one that is on its way out.
        val cards = lanes.values.map { l -> l to if (demo != null && l.platform == DEMO.platform && l.tracker.current == null) DEMO else l.tracker.current?.takeIf { l.tracker.visible } }
        cards.forEach { (l, o) -> if (o == null) l.overlay.hide() }
        cards.forEach { (l, o) -> if (o != null) l.overlay.show(HudState(o, verdict(l, o), App.settings.now.hud, example = o === DEMO)) }
    }

    fun showDemo() {
        demo?.cancel()
        demo = scope.launch { delay(12_000); demo = null; redraw() }
        redraw()
        alerts.announce(DEMO, verdict(lanes.getValue(DEMO.platform), DEMO))
    }

    fun sayDemo() = alerts.say(App.settings.now.alerts.let { Format.speech(words, it.speakFields, DEMO, verdict(lanes.getValue(DEMO.platform), DEMO)) }, App.settings.now.alerts.speechRate)

    companion object {
        private const val SETTLE_MS = 120L
        private const val VISIBLE_RECHECK_MS = 1000L
        private const val OCR_GAP_MS = 1000L
        private const val DARK_RECHECK_MS = 5000L
        /** Longer than Android ever needs. Waiting forever would stop all reading. */
        private const val PICTURE_TIMEOUT_MS = 4000L
        private const val TRIP_RECHECK_MS = 15_000L

        var instance: HudService? = null; private set
        private val state = MutableStateFlow(false)
        val running: StateFlow<Boolean> = state
        /** Reads any app on screen. Never saved, so it is off again after a restart. */
        val testMode = MutableStateFlow(false)
        val protectedScreen = MutableStateFlow(false)
        private val rideSeen = MutableStateFlow<Long?>(null)
        /** When a ride that is not known to be over was last on screen, in elapsedRealtime. */
        val lastRide: StateFlow<Long?> = rideSeen

        val DEMO = Offer(
            Platform.BOLT, 24.50, "RON", Leg(4, 1.6), Leg(17, 9.2),
            pickupAddress = "Strada Exemplu, Timișoara", destAddress = "Calea Demonstrației, Timișoara", product = "Comfort", multiplier = 1.2,
        )
    }
}
