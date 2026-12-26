package com.jarvis.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PcmAudioPlayer(
    private val context: Context,
    private val sampleRate: Int = 24000
) {
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _playbackLevel = MutableStateFlow(0f)
    val playbackLevel: StateFlow<Float> = _playbackLevel.asStateFlow()

    private var audioTrack: AudioTrack? = null
    private var playbackJob: Job? = null
    private var chunkChannel = Channel<ByteArray>(capacity = 128)
    private var focusRequest: AudioFocusRequest? = null
    private val audioManager by lazy {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    fun start(scope: CoroutineScope) {
        if (playbackJob?.isActive == true) return
        chunkChannel = Channel(capacity = 128)

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioTrack = track
        requestAudioFocus(attrs)
        track.play()

        playbackJob = scope.launch(Dispatchers.IO) {
            try {
                for (chunk in chunkChannel) {
                    if (!isActive) break
                    if (chunk.isEmpty()) continue
                    _isPlaying.value = true
                    _playbackLevel.value = AudioRecorderStreamer.computeNormalizedRms(chunk, chunk.size)
                    track.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING)
                    if (chunkChannel.isEmpty) {
                        _playbackLevel.value = 0f
                        _isPlaying.value = false
                    }
                }
            } finally {
                _playbackLevel.value = 0f
                _isPlaying.value = false
            }
        }
    }

    fun enqueuePcm(pcmBytes: ByteArray) {
        if (pcmBytes.isEmpty()) return
        chunkChannel.trySend(pcmBytes)
    }

    fun flushAndInterrupt() {
        while (chunkChannel.tryReceive().isSuccess) {
            // Drain pending queued audio immediately on barge-in
        }
        runCatching {
            audioTrack?.let { track ->
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                    track.play()
                }
            }
        }
        _playbackLevel.value = 0f
        _isPlaying.value = false
    }

    fun stop() {
        playbackJob?.cancel()
        playbackJob = null
        chunkChannel.close()
        runCatching {
            audioTrack?.let { track ->
                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    track.pause()
                    track.flush()
                    track.stop()
                }
                track.release()
            }
        }
        audioTrack = null
        abandonAudioFocus()
        _playbackLevel.value = 0f
        _isPlaying.value = false
    }

    private fun requestAudioFocus(attrs: AudioAttributes) {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { }
            .build()
        focusRequest = req
        runCatching { audioManager.requestAudioFocus(req) }
    }

    private fun abandonAudioFocus() {
        focusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
        focusRequest = null
    }
}
