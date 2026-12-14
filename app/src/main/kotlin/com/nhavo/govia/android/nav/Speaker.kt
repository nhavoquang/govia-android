package com.nhavo.govia.android.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Voice guidance output: Android TextToSpeech (iOS: AVSpeechSynthesizer). What to say comes from `VoicePlanner`.
 * Music is lowered while a prompt is spoken (audio focus "may duck") and restored afterwards.
 */
class Speaker(context: Context) {
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var ready = false
    private var tts: TextToSpeech? = null
    private var focus: AudioFocusRequest? = null
    var muted = false
    @Volatile private var lastId = ""
    private var counter = 0

    /** True when the phone has no voice data for the language that was asked for (shown in the Watch tab / log by the caller). */
    @Volatile var voiceMissing = false
        private set

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            tts?.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                // A flushed (replaced) prompt also ends: only the newest one gives the audio focus back.
                override fun onDone(utteranceId: String?) { if (utteranceId == lastId) release() }
                override fun onStop(utteranceId: String?, interrupted: Boolean) { if (utteranceId == lastId) release() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { if (utteranceId == lastId) release() }
            })
        }
    }

    fun speak(text: String, vietnamese: Boolean) {
        val engine = tts
        if (!ready || muted || engine == null) return
        val result = engine.setLanguage(Locale.forLanguageTag(if (vietnamese) "vi-VN" else "en-US"))
        voiceMissing = result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED
        duck()
        lastId = "govia-${++counter}"
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, lastId)
    }

    fun stop() {
        tts?.stop()
        release()
    }

    private fun duck() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .build().also { focus = it }
            audio.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audio.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }

    private fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focus?.let { audio.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audio.abandonAudioFocus(null)
        }
    }
}
