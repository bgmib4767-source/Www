package com.jarvis.assistant.wake

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

class WakeWordEngine(
    private val modelDir: File
) {
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var audioRecord: AudioRecord? = null
    private var listenJob: Job? = null

    @Volatile
    private var lastTriggerAtMs: Long = 0L

    @Volatile
    private var isRunning: Boolean = false

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        onWakePhraseDetected: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        stop()

        listenJob = scope.launch(Dispatchers.IO) {
            try {
                if (!modelDir.exists()) {
                    onError("Vosk model not downloaded yet.")
                    return@launch
                }

                val loadedModel = Model(modelDir.absolutePath)
                model = loadedModel

                // Constrained grammar keeps accuracy high and CPU usage low;
                // only finalized recognizer results trigger wake actions (no partial-result triggers).
                val grammar = """["hey jarvis", "ok jarvis", "jarvis", "[unk]"]"""
                val rec = Recognizer(loadedModel, SAMPLE_RATE.toFloat(), grammar)
                recognizer = rec

                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(3200)

                val record = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    record.release()
                    onError("Microphone unavailable for wake-word detection.")
                    return@launch
                }

                audioRecord = record
                record.startRecording()
                isRunning = true

                val buffer = ShortArray(2048)
                while (isActive && isRunning) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        val isFinalBoundary = rec.acceptWaveForm(buffer, read)
                        // Strictly ignore partialResult; only finalized utterance triggers wake word
                        if (isFinalBoundary) {
                            val resultJson = rec.result
                            val text = extractRecognizedText(resultJson)
                            val matched = matchWakePhrase(text)
                            if (matched != null) {
                                val now = System.currentTimeMillis()
                                if (now - lastTriggerAtMs > COOLDOWN_MS) {
                                    lastTriggerAtMs = now
                                    onWakePhraseDetected(matched)
                                }
                            }
                        }
                    } else if (read < 0) {
                        onError("Wake-word microphone read error ($read).")
                        break
                    }
                }
            } catch (e: Throwable) {
                onError("Wake-word engine failed: ${e.message ?: "Unknown error"}")
            } finally {
                releaseNativeResources()
            }
        }
    }

    fun stop() {
        isRunning = false
        listenJob?.cancel()
        listenJob = null
        releaseNativeResources()
    }

    private fun releaseNativeResources() {
        runCatching {
            audioRecord?.let { rec ->
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
                rec.release()
            }
        }
        audioRecord = null
        runCatching { recognizer?.close() }
        recognizer = null
        runCatching { model?.close() }
        model = null
    }

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val COOLDOWN_MS = 2500L

        fun extractRecognizedText(json: String): String {
            return runCatching {
                JSONObject(json).optString("text", "").trim().lowercase()
            }.getOrDefault("")
        }

        fun matchWakePhrase(finalText: String): String? {
            if (finalText.isBlank()) return null
            val tokens = finalText.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (tokens.isEmpty()) return null
            val joined = tokens.joinToString(" ")
            return when {
                joined == "hey jarvis" || joined.endsWith("hey jarvis") -> "Hey Jarvis"
                joined == "ok jarvis" || joined == "okay jarvis" || joined.endsWith("ok jarvis") -> "OK Jarvis"
                joined == "jarvis" -> "Jarvis"
                else -> null
            }
        }
    }
}
