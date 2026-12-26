package com.jarvis.assistant.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

class AudioRecorderStreamer {
    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var captureJob: Job? = null

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        sampleRate: Int = 16000,
        onPcmChunk: (ByteArray) -> Unit,
        onError: (String) -> Unit
    ) {
        stop()

        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf == AudioRecord.ERROR || minBuf == AudioRecord.ERROR_BAD_VALUE) {
            onError("Microphone buffer configuration unsupported on this device.")
            return
        }

        val bufferSize = maxOf(minBuf * 2, sampleRate / 10 * 2)
        val record = createAudioRecord(sampleRate, bufferSize)
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            record?.release()
            onError("Microphone unavailable or in use by another app.")
            return
        }

        audioRecord = record
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
        }

        try {
            record.startRecording()
        } catch (e: Exception) {
            stop()
            onError("Unable to start microphone: ${e.message ?: "Hardware busy"}")
            return
        }

        _isRecording.value = true
        val chunkBytes = ByteArray(1280) // 40ms @ 16kHz 16-bit mono

        captureJob = scope.launch(Dispatchers.IO) {
            try {
                while (isActive && _isRecording.value) {
                    val read = record.read(chunkBytes, 0, chunkBytes.size)
                    if (read > 0) {
                        val copy = chunkBytes.copyOf(read)
                        _audioLevel.value = computeNormalizedRms(copy, read)
                        onPcmChunk(copy)
                    } else if (read < 0) {
                        onError("Microphone stream interrupted (code $read).")
                        break
                    }
                }
            } catch (e: Exception) {
                onError("Microphone capture error: ${e.message ?: "Unknown"}")
            } finally {
                _audioLevel.value = 0f
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(sampleRate: Int, bufferSize: Int): AudioRecord? {
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val candidate = runCatching {
                AudioRecord(
                    source,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                return candidate
            }
            candidate?.release()
        }
        return null
    }

    fun stop() {
        _isRecording.value = false
        captureJob?.cancel()
        captureJob = null
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching {
            audioRecord?.let { rec ->
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
                rec.release()
            }
        }
        audioRecord = null
        _audioLevel.value = 0f
    }

    companion object {
        fun computeNormalizedRms(pcm16Le: ByteArray, length: Int): Float {
            if (length < 2) return 0f
            var sumSq = 0.0
            val samples = length / 2
            var i = 0
            while (i + 1 < length) {
                val lo = pcm16Le[i].toInt() and 0xFF
                val hi = pcm16Le[i + 1].toInt()
                val sample = ((hi shl 8) or lo).toShort().toDouble()
                sumSq += sample * sample
                i += 2
            }
            val rms = sqrt(sumSq / samples.coerceAtLeast(1))
            return (rms / 6500.0).toFloat().coerceIn(0f, 1f)
        }
    }
}
