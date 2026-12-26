package com.jarvis.assistant.ai.gemini

import android.content.Context
import com.jarvis.assistant.ai.AiAssistantProvider
import com.jarvis.assistant.ai.SystemPromptBuilder
import com.jarvis.assistant.audio.AudioRecorderStreamer
import com.jarvis.assistant.audio.PcmAudioPlayer
import com.jarvis.assistant.data.AiProvider
import com.jarvis.assistant.data.ConnectionStatus
import com.jarvis.assistant.data.GeminiVoice
import com.jarvis.assistant.data.JarvisSettings
import com.jarvis.assistant.data.OrbState
import com.jarvis.assistant.data.SettingsRepository
import com.jarvis.assistant.live.GeminiLiveClient
import com.jarvis.assistant.live.GeminiLiveEvent
import com.jarvis.assistant.live.GeminiToolCall
import com.jarvis.assistant.search.SearchRouter
import com.jarvis.assistant.tools.PhoneController
import com.jarvis.assistant.tools.ToolDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.json.JSONObject

class GeminiLiveProvider(
    private val context: Context,
    private val scope: CoroutineScope,
    httpClient: OkHttpClient,
    private val settingsRepository: SettingsRepository,
    private val phoneController: PhoneController,
    private val searchRouter: SearchRouter,
    private val toolDispatcher: ToolDispatcher
) : AiAssistantProvider {

    override val providerType: AiProvider = AiProvider.GEMINI

    private val client = GeminiLiveClient(httpClient)
    private val recorder = AudioRecorderStreamer()
    private val player = PcmAudioPlayer(context)

    private val _orbState = MutableStateFlow(OrbState.STANDBY)
    override val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    override val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _statusText = MutableStateFlow("Tap orb or say \"Hey Jarvis\"")
    override val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _liveTranscript = MutableStateFlow("")
    override val liveTranscript: StateFlow<String> = _liveTranscript.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    override val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private var activeSettings: JarvisSettings? = null
    private var sessionActive = false
    private var reconnectAttempts = 0
    private var levelJob: Job? = null
    private var transcriptBuffer = StringBuilder()

    init {
        levelJob = scope.launch {
            combine(
                recorder.audioLevel,
                player.playbackLevel,
                player.isPlaying
            ) { mic, spk, playing ->
                if (playing) spk else mic
            }.collect { lvl ->
                _audioLevel.value = lvl
            }
        }
    }

    override suspend fun startSession(settings: JarvisSettings, initialGreeting: String?) {
        if (!searchRouter.isInternetAvailable()) {
            reportError("No internet connection. Connect to Wi-Fi or mobile data.")
            return
        }
        val apiKey = settingsRepository.secureVault.getGeminiApiKey()
        if (apiKey.isBlank()) {
            reportError("Gemini API key missing. Add it in Settings > API Key.")
            return
        }

        activeSettings = settings
        sessionActive = true
        reconnectAttempts = 0
        toolDispatcher.resetCancellation()
        connectInternal(apiKey, settings, initialGreeting)
    }

    private suspend fun connectInternal(
        apiKey: String,
        settings: JarvisSettings,
        initialGreeting: String?
    ) {
        _connectionStatus.value = ConnectionStatus.CONNECTING
        _orbState.value = OrbState.THINKING
        _statusText.value = "Connecting to Gemini Live..."
        _errorMessage.value = null

        val systemInstruction = SystemPromptBuilder.build(settings, phoneController)
        val signal = client.connect(
            apiKey = apiKey,
            model = settings.geminiModel,
            voice = settings.geminiVoice,
            systemInstruction = systemInstruction,
            onEvent = { ev -> handleLiveEvent(ev) }
        )

        val setupResult = client.awaitSetup(signal, timeoutMs = 10_000L)
        setupResult.fold(
            onSuccess = {
                _connectionStatus.value = ConnectionStatus.CONNECTED
                player.start(scope)
                startMicStreaming()
                _orbState.value = OrbState.LISTENING
                _statusText.value = if (initialGreeting != null) {
                    "Listening..."
                } else {
                    "Live • Listening"
                }
                if (!initialGreeting.isNullOrBlank()) {
                    client.sendTextTurn(initialGreeting)
                }
            },
            onFailure = { err ->
                sessionActive = false
                client.disconnect()
                reportError(err.message ?: "Gemini Live setup failed.")
            }
        )
    }

    private fun startMicStreaming() {
        recorder.start(
            scope = scope,
            sampleRate = 16000,
            onPcmChunk = { chunk ->
                if (sessionActive) {
                    client.sendPcmAudioChunk(chunk)
                }
            },
            onError = { msg ->
                scope.launch {
                    reportError(msg)
                    stopSession()
                }
            }
        )
    }

    private fun handleLiveEvent(event: GeminiLiveEvent) {
        when (event) {
            GeminiLiveEvent.SetupComplete -> Unit

            is GeminiLiveEvent.AudioChunk -> {
                if (_orbState.value != OrbState.SPEAKING) {
                    _orbState.value = OrbState.SPEAKING
                    _statusText.value = "Speaking..."
                    transcriptBuffer.clear()
                }
                player.enqueuePcm(event.pcmBytes)
            }

            is GeminiLiveEvent.InputTranscript -> {
                _liveTranscript.value = "You: ${event.text}"
            }

            is GeminiLiveEvent.OutputTranscript -> {
                transcriptBuffer.append(event.text)
                _liveTranscript.value = transcriptBuffer.toString().trim()
            }

            is GeminiLiveEvent.Interrupted -> {
                player.flushAndInterrupt()
                if (sessionActive) {
                    _orbState.value = OrbState.LISTENING
                    _statusText.value = "Listening..."
                }
            }

            is GeminiLiveEvent.TurnComplete -> {
                if (sessionActive) {
                    scope.launch {
                        // Allow trailing audio buffer to settle cleanly before switching orb state
                        delay(200L)
                        if (sessionActive && !player.isPlaying.value) {
                            _orbState.value = OrbState.LISTENING
                            _statusText.value = "Live • Listening"
                        }
                    }
                }
            }

            is GeminiLiveEvent.ToolCallRequest -> {
                scope.launch(Dispatchers.IO) {
                    handleToolCalls(event.calls)
                }
            }

            is GeminiLiveEvent.Error -> {
                if (event.isRecoverable && sessionActive && reconnectAttempts < 2) {
                    attemptRecovery(event.message)
                } else {
                    sessionActive = false
                    reportError(event.message)
                    cleanupAudio()
                }
            }

            is GeminiLiveEvent.Closed -> {
                if (event.unexpected && sessionActive && reconnectAttempts < 2) {
                    attemptRecovery("WebSocket disconnected (${event.reason}). Reconnecting...")
                } else if (!sessionActive) {
                    _connectionStatus.value = ConnectionStatus.DISCONNECTED
                }
            }
        }
    }

    private suspend fun handleToolCalls(calls: List<GeminiToolCall>) {
        _orbState.value = OrbState.THINKING
        _statusText.value = "Executing ${calls.firstOrNull()?.name ?: "tool"}..."
        val responses = mutableListOf<Triple<String, String, JSONObject>>()
        for (call in calls) {
            val resultJson = toolDispatcher.dispatch(call.name, call.args)
            responses.add(Triple(call.id, call.name, resultJson))
        }
        client.sendToolResponses(responses)
        if (sessionActive && !player.isPlaying.value) {
            _orbState.value = OrbState.LISTENING
            _statusText.value = "Live • Listening"
        }
    }

    private fun attemptRecovery(reason: String) {
        reconnectAttempts++
        scope.launch {
            _connectionStatus.value = ConnectionStatus.CONNECTING
            _orbState.value = OrbState.THINKING
            _statusText.value = "Reconnecting ($reconnectAttempts/2)..."
            cleanupAudio()
            client.disconnect()
            delay(900L * reconnectAttempts)
            val settings = activeSettings ?: return@launch
            val apiKey = settingsRepository.secureVault.getGeminiApiKey()
            if (sessionActive && apiKey.isNotBlank()) {
                connectInternal(apiKey, settings, null)
            } else {
                reportError(reason)
            }
        }
    }

    override suspend fun sendTextCommand(text: String, settings: JarvisSettings) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (!sessionActive || _connectionStatus.value != ConnectionStatus.CONNECTED) {
            startSession(settings, initialGreeting = clean)
        } else {
            _liveTranscript.value = "You: $clean"
            _orbState.value = OrbState.THINKING
            _statusText.value = "Processing..."
            client.sendTextTurn(clean)
        }
    }

    override suspend fun interruptOutput() {
        toolDispatcher.cancelOngoing()
        player.flushAndInterrupt()
        if (sessionActive) {
            _orbState.value = OrbState.LISTENING
            _statusText.value = "Interrupted • Listening"
        }
    }

    override suspend fun stopSession() {
        sessionActive = false
        toolDispatcher.cancelOngoing()
        client.disconnect()
        cleanupAudio()
        _connectionStatus.value = ConnectionStatus.DISCONNECTED
        _orbState.value = OrbState.STANDBY
        _statusText.value = "Tap orb or say \"Hey Jarvis\""
    }

    override suspend fun testConnection(apiKey: String, model: String): Result<String> {
        if (!searchRouter.isInternetAvailable()) {
            return Result.failure(IllegalStateException("No internet connection."))
        }
        if (apiKey.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter a Gemini API key first."))
        }
        val probeClient = GeminiLiveClient(OkHttpClient())
        val sig = probeClient.connect(
            apiKey = apiKey.trim(),
            model = model,
            voice = GeminiVoice.KORE,
            systemInstruction = "Respond briefly.",
            onEvent = { }
        )
        val res = probeClient.awaitSetup(sig, timeoutMs = 8_000L)
        probeClient.disconnect()
        return res.map { "Gemini Live connected ($model)." }
    }

    private fun cleanupAudio() {
        recorder.stop()
        player.stop()
    }

    private fun reportError(msg: String) {
        _errorMessage.value = msg
        _connectionStatus.value = ConnectionStatus.ERROR
        _orbState.value = OrbState.ERROR
        _statusText.value = msg
    }
}
