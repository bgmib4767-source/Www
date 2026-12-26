package com.jarvis.assistant.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.jarvis.assistant.data.AssistantLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

class JarvisTtsEngine(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private var tts: TextToSpeech? = null
    private var pulseJob: Job? = null
    private var pendingRate: Float = 1.0f
    private var pendingPitch: Float = 1.05f
    private var onAllUtterancesFinished: (() -> Unit)? = null

    init {
        initialize()
    }

    private fun initialize() {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                _isReady.value = true
                _statusMessage.value = null
                tts?.setSpeechRate(pendingRate)
                tts?.setPitch(pendingPitch)
                configurePreferredFemaleVoice(AssistantLanguage.ENGLISH)
                attachListener()
            } else {
                _isReady.value = false
                _statusMessage.value = "Android TTS engine unavailable on this device."
            }
        }
    }

    private fun attachListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _isSpeaking.value = true
                startLevelPulse()
            }

            override fun onDone(utteranceId: String?) {
                val stillBusy = tts?.isSpeaking == true
                if (!stillBusy) {
                    _isSpeaking.value = false
                    stopLevelPulse()
                    onAllUtterancesFinished?.invoke()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _isSpeaking.value = false
                stopLevelPulse()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                _isSpeaking.value = false
                stopLevelPulse()
            }
        })
    }

    fun updateVoiceParams(rate: Float, pitch: Float) {
        pendingRate = rate.coerceIn(0.6f, 1.8f)
        pendingPitch = pitch.coerceIn(0.7f, 1.4f)
        tts?.setSpeechRate(pendingRate)
        tts?.setPitch(pendingPitch)
    }

    fun setCompletionCallback(callback: (() -> Unit)?) {
        onAllUtterancesFinished = callback
    }

    fun speakImmediately(text: String, language: AssistantLanguage) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (!_isReady.value) {
            _statusMessage.value = "Android TTS is still initializing."
            return
        }
        val detected = if (language == AssistantLanguage.AUTO) detectLanguage(clean) else language
        configurePreferredFemaleVoice(detected)
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        _isSpeaking.value = true
        startLevelPulse()
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, params, "jarvis_${UUID.randomUUID()}")
    }

    fun enqueueChunk(text: String, language: AssistantLanguage) {
        val clean = text.trim()
        if (clean.isEmpty() || !_isReady.value) return
        val detected = if (language == AssistantLanguage.AUTO) detectLanguage(clean) else language
        configurePreferredFemaleVoice(detected)
        val queueMode = if (_isSpeaking.value) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
        _isSpeaking.value = true
        startLevelPulse()
        tts?.speak(clean, queueMode, null, "jarvis_${UUID.randomUUID()}")
    }

    fun previewFemaleVoice(language: AssistantLanguage) {
        val sample = when (language) {
            AssistantLanguage.TELUGU -> "నమస్కారం, నేను జార్విస్. మీకు ఎలా సహాయం చేయగలను?"
            AssistantLanguage.HINDI -> "नमस्ते, मैं जार्विस हूँ। बताइए, मैं आपकी क्या मदद कर सकती हूँ?"
            else -> "Hello, I am JARVIS. Systems are online and ready to assist you."
        }
        speakImmediately(sample, language)
    }

    fun stop() {
        runCatching { tts?.stop() }
        _isSpeaking.value = false
        stopLevelPulse()
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        _isReady.value = false
    }

    private fun configurePreferredFemaleVoice(language: AssistantLanguage) {
        val engine = tts ?: return
        val locale = when (language) {
            AssistantLanguage.TELUGU -> Locale("te", "IN")
            AssistantLanguage.HINDI -> Locale("hi", "IN")
            else -> Locale.US
        }
        runCatching {
            val voices = engine.voices?.toList().orEmpty()
            val bestFemale = selectBestFemaleVoice(voices, locale)
            if (bestFemale != null) {
                engine.voice = bestFemale
            } else {
                engine.language = locale
            }
        }.onFailure {
            runCatching { engine.language = locale }
        }
    }

    private fun selectBestFemaleVoice(voices: List<Voice>, targetLocale: Locale): Voice? {
        val langMatches = voices.filter {
            it.locale.language.equals(targetLocale.language, ignoreCase = true) &&
                !it.isNetworkConnectionRequired
        }.ifEmpty {
            voices.filter { it.locale.language.equals(targetLocale.language, ignoreCase = true) }
        }
        if (langMatches.isEmpty()) return null

        val femaleHints = listOf("female", "sfg", "tpf", "sfb", "iob", "iol", "tpc", "tef", "hif", "ena")
        return langMatches.sortedByDescending { voice ->
            var score = voice.quality
            val nameLower = voice.name.lowercase(Locale.ROOT)
            if (femaleHints.any { nameLower.contains(it) }) score += 1000
            if (voice.locale.country.equals(targetLocale.country, ignoreCase = true)) score += 200
            if (!voice.isNetworkConnectionRequired) score += 100
            score
        }.firstOrNull()
    }

    private fun startLevelPulse() {
        if (pulseJob?.isActive == true) return
        pulseJob = scope.launch(Dispatchers.Default) {
            var phase = 0f
            while (isActive && _isSpeaking.value) {
                phase += 0.35f
                val envelope = (0.38f + 0.35f * kotlin.math.sin(phase) + 0.15f * kotlin.math.cos(phase * 2.3f))
                    .coerceIn(0.15f, 0.92f)
                _audioLevel.value = envelope
                delay(45L)
            }
            _audioLevel.value = 0f
        }
    }

    private fun stopLevelPulse() {
        pulseJob?.cancel()
        pulseJob = null
        _audioLevel.value = 0f
    }

    companion object {
        fun detectLanguage(text: String): AssistantLanguage {
            var teluguCount = 0
            var devanagariCount = 0
            for (ch in text) {
                when (ch.code) {
                    in 0x0C00..0x0C7F -> teluguCount++
                    in 0x0900..0x097F -> devanagariCount++
                }
            }
            return when {
                teluguCount >= 2 -> AssistantLanguage.TELUGU
                devanagariCount >= 2 -> AssistantLanguage.HINDI
                else -> AssistantLanguage.ENGLISH
            }
        }
    }
}
