package com.nhavo.govia.android.nav

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Voice guidance output: Android TextToSpeech (iOS: AVSpeechSynthesizer). What to say comes from `VoicePlanner`. */
class Speaker(context: Context) {
    private var ready = false
    private var tts: TextToSpeech? = null
    var muted = false

    init {
        tts = TextToSpeech(context.applicationContext) { status -> ready = status == TextToSpeech.SUCCESS }
    }

    fun speak(text: String, vietnamese: Boolean) {
        val engine = tts
        if (!ready || muted || engine == null) return
        engine.setLanguage(Locale.forLanguageTag(if (vietnamese) "vi-VN" else "en-US"))
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "govia")
    }

    fun stop() { tts?.stop() }
}
