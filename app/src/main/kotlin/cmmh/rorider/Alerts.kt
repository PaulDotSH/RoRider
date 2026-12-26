// SPDX-License-Identifier: GPL-3.0-or-later
package cmmh.rorider

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import cmmh.rorider.engine.Offer
import cmmh.rorider.engine.Rating

/** Speech uses the voice already on the phone. */
class Alerts(private val context: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var waiting: String? = null
    private var retry = false
    private var tones: ToneGenerator? = null

    private val audio = context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
    @Volatile private var spoken = 0
    /** The last sentence is over; an earlier one ending changes nothing. */
    private fun quiet(id: String?) { if (id == "offer$spoken") audio.abandonAudioFocusRequest(focus) }

    /** [wait]: the other app's offer is up too, so let its sentence finish. */
    fun announce(o: Offer, v: Verdict, wait: Boolean = false) {
        val m = v.metrics
        val a = App.settings.now.alerts
        if (a.onlyWorthwhile && m.rating != Rating.GOOD && m.passes != true) return
        if (a.vibrate) vibrate(m.rating)
        if (a.tone) tone(m.rating)
        if (a.speak) say(Format.speech(context, a.speakFields, o, v), a.speechRate, wait)
    }

    fun say(text: String, rate: Float, wait: Boolean = false, again: Boolean = false) {
        val t = tts
        if (t == null) {
            waiting = text
            var failed = false
            val made = TextToSpeech(context) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    tts?.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) = Unit
                        override fun onDone(id: String?) = quiet(id)
                        override fun onStop(id: String?, interrupted: Boolean) = quiet(id)
                        @Deprecated("Deprecated in Java") override fun onError(id: String?) = quiet(id)
                        override fun onError(id: String?, code: Int) = quiet(id)
                    })
                    waiting?.let { say(it, rate, again = retry) }; retry = false
                } else {
                    // Forget the failed engine, so the next offer tries again: a voice may be installed by then.
                    noVoice.value = true; failed = true; tts?.shutdown(); tts = null
                }
                waiting = null
            }
            // Without any engine the answer comes before the constructor is done.
            if (failed) made.shutdown() else tts = made
        } else if (ready) {
            // An updated speech app leaves the old connection dead: no voices at all. A new connection fixes that.
            if (!again && runCatching { t.voices }.getOrNull().isNullOrEmpty()) { t.shutdown(); tts = null; ready = false; retry = true; return say(text, rate, wait) }
            val voice = offlineVoice(t)
            noVoice.value = voice == null
            if (voice == null) return
            t.voice = voice
            t.setSpeechRate(rate)
            // Music and navigation get quieter while it speaks.
            audio.requestAudioFocus(focus)
            val id = "offer${++spoken}"
            if (t.speak(text, if (wait) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) quiet(id)
        } else waiting = text
    }

    /**
     * An engine's default voice may send the text to its servers, so only voices that are installed and need no network
     * are used. No such voice means silence and a note in the settings, never an online one.
     */
    private fun offlineVoice(t: TextToSpeech): Voice? {
        val l = context.resources.configuration.locales[0]
        // Some engines throw here instead of returning nothing.
        val all = runCatching { t.voices }.getOrNull().orEmpty().filterNotNull()
        return all.filter { v ->
            !v.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features.orEmpty() &&
                runCatching { v.locale.isO3Language == l.isO3Language }.getOrDefault(false)
        }.maxByOrNull { it.quality }.also { if (BuildConfig.DEBUG) android.util.Log.d("RoRiderVoice", "chose $it of ${all.count { v -> v.locale.language == l.language }}: ${all.filter { v -> v.locale.language == l.language }}") }
    }

    private fun tone(r: Rating) {
        // ToneGenerator throws when the system is out of audio tracks; a missing beep is no reason to lose the card.
        val g = tones ?: runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull()?.also { tones = it } ?: return
        g.startTone(when (r) { Rating.GOOD -> ToneGenerator.TONE_PROP_ACK; Rating.BAD -> ToneGenerator.TONE_PROP_NACK; else -> ToneGenerator.TONE_PROP_BEEP }, 250)
    }

    private fun vibrate(r: Rating) {
        val v = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else context.getSystemService(Vibrator::class.java)
        v.vibrate(VibrationEffect.createWaveform(if (r == Rating.GOOD) longArrayOf(0, 90, 80, 90) else longArrayOf(0, 60), -1),
            // Without a purpose Android takes it for touch feedback, which many people have switched off.
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).build())
    }

    fun close() { audio.abandonAudioFocusRequest(focus); tts?.shutdown(); tts = null; ready = false; tones?.release(); tones = null }

    companion object { /** Set when the phone has no voice for the app's language. */ val noVoice = MutableStateFlow(false) }
}
