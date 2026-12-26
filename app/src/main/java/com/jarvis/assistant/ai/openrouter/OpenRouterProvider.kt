package com.jarvis.assistant.ai.openrouter

import com.jarvis.assistant.ai.AiAssistantProvider
import com.jarvis.assistant.ai.SystemPromptBuilder
import com.jarvis.assistant.audio.JarvisTtsEngine
import com.jarvis.assistant.audio.SpeechRecognizerManager
import com.jarvis.assistant.data.AiProvider
import com.jarvis.assistant.data.ConnectionStatus
import com.jarvis.assistant.data.JarvisSettings
import com.jarvis.assistant.data.OrbState
import com.jarvis.assistant.data.SettingsRepository
import com.jarvis.assistant.search.SearchRouter
import com.jarvis.assistant.tools.JarvisToolRegistry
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class OpenRouterProvider(
    private val scope: CoroutineScope,
    private val httpClient: OkHttpClient,
    private val settingsRepository: SettingsRepository,
    private val phoneController: PhoneController,
    private val searchRouter: SearchRouter,
    private val toolDispatcher: ToolDispatcher,
    private val speechRecognizer: SpeechRecognizerManager,
    private val ttsEngine: JarvisTtsEngine
) : AiAssistantProvider {

    override val providerType: AiProvider = AiProvider.OPENROUTER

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

    private val conversationHistory = mutableListOf<JSONObject>()
    private var activeSettings: JarvisSettings? = null
    private var sessionActive = false
    private var currentCall: Call? = null
    private var inferenceJob: Job? = null

    init {
        scope.launch {
            combine(
                speechRecognizer.rmsLevel,
                ttsEngine.audioLevel,
                ttsEngine.isSpeaking
            ) { micRms, ttsLvl, speaking ->
                if (speaking) ttsLvl else micRms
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
        val apiKey = settingsRepository.secureVault.getOpenRouterApiKey()
        if (apiKey.isBlank()) {
            reportError("OpenRouter API key missing. Add it in Settings > API Key.")
            return
        }

        activeSettings = settings
        sessionActive = true
        _errorMessage.value = null
        toolDispatcher.resetCancellation()
        ttsEngine.updateVoiceParams(settings.speechRate, settings.speechPitch)
        _connectionStatus.value = ConnectionStatus.CONNECTED

        if (!initialGreeting.isNullOrBlank()) {
            val ack = "Yes, I'm listening."
            _liveTranscript.value = ack
            _orbState.value = OrbState.SPEAKING
            _statusText.value = "Speaking..."
            ttsEngine.setCompletionCallback {
                if (sessionActive) {
                    scope.launch { beginListeningCycle() }
                }
            }
            ttsEngine.speakImmediately(ack, settings.language)
        } else {
            beginListeningCycle()
        }
    }

    private fun beginListeningCycle() {
        val settings = activeSettings ?: return
        if (!sessionActive) return

        _orbState.value = OrbState.LISTENING
        _statusText.value = "Listening..."

        speechRecognizer.startListening(
            language = settings.language,
            onPartial = { partial ->
                _liveTranscript.value = "You: $partial"
            },
            onFinalResult = { spokenText ->
                if (!sessionActive) return@startListening
                if (isStopCommand(spokenText)) {
                    scope.launch {
                        stopSession()
                    }
                    return@startListening
                }
                _liveTranscript.value = "You: $spokenText"
                launchCompletionTurn(spokenText, settings)
            },
            onNoMatch = {
                if (sessionActive) {
                    scope.launch {
                        delay(250L)
                        if (sessionActive && _orbState.value == OrbState.LISTENING) {
                            beginListeningCycle()
                        }
                    }
                }
            },
            onError = { errMsg ->
                if (sessionActive) {
                    reportError(errMsg)
                    sessionActive = false
                }
            }
        )
    }

    override suspend fun sendTextCommand(text: String, settings: JarvisSettings) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (!searchRouter.isInternetAvailable()) {
            reportError("No internet connection.")
            return
        }
        val apiKey = settingsRepository.secureVault.getOpenRouterApiKey()
        if (apiKey.isBlank()) {
            reportError("OpenRouter API key missing. Add it in Settings > API Key.")
            return
        }

        activeSettings = settings
        sessionActive = true
        toolDispatcher.resetCancellation()
        ttsEngine.updateVoiceParams(settings.speechRate, settings.speechPitch)
        _connectionStatus.value = ConnectionStatus.CONNECTED
        _liveTranscript.value = "You: $clean"
        launchCompletionTurn(clean, settings)
    }

    private fun launchCompletionTurn(userText: String, settings: JarvisSettings) {
        inferenceJob?.cancel()
        currentCall?.cancel()
        ttsEngine.stop()

        inferenceJob = scope.launch {
            val apiKey = settingsRepository.secureVault.getOpenRouterApiKey()
            if (apiKey.isBlank()) {
                reportError("OpenRouter API key missing.")
                return@launch
            }

            _orbState.value = OrbState.THINKING
            _statusText.value = "Thinking (${settings.openRouterModel.substringAfterLast('/')})..."

            conversationHistory.add(
                JSONObject().apply {
                    put("role", "user")
                    put("content", userText)
                }
            )
            trimHistory()

            val detectedLang = if (settings.language == com.jarvis.assistant.data.AssistantLanguage.AUTO) {
                JarvisTtsEngine.detectLanguage(userText)
            } else {
                settings.language
            }

            val success = executeStreamingTurnLoop(
                apiKey = apiKey,
                settings = settings,
                spokenLanguage = detectedLang,
                depth = 0
            )

            if (success && sessionActive) {
                // Wait briefly for TTS completion callback; if nothing was spoken, resume listening immediately
                if (!ttsEngine.isSpeaking.value) {
                    beginListeningCycle()
                }
            }
        }
    }

    private suspend fun executeStreamingTurnLoop(
        apiKey: String,
        settings: JarvisSettings,
        spokenLanguage: com.jarvis.assistant.data.AssistantLanguage,
        depth: Int
    ): Boolean {
        if (depth > 4) {
            reportError("Too many chained tool steps.")
            return false
        }

        val systemMsg = JSONObject().apply {
            put("role", "system")
            put("content", SystemPromptBuilder.build(settings, phoneController))
        }
        val messagesArr = JSONArray().apply {
            put(systemMsg)
            conversationHistory.forEach { put(it) }
        }

        val payload = JSONObject().apply {
            put("model", settings.openRouterModel)
            put("messages", messagesArr)
            put("tools", JarvisToolRegistry.toOpenRouterToolsArray())
            put("stream", true)
        }

        val responseBuffer = StringBuilder()
        val speechChunkBuffer = StringBuilder()
        val toolCallIds = mutableMapOf<Int, String>()
        val toolCallNames = mutableMapOf<Int, String>()
        val toolCallArgs = mutableMapOf<Int, StringBuilder>()
        var streamError: String? = null

        ttsEngine.setCompletionCallback {
            if (sessionActive) {
                scope.launch {
                    if (_orbState.value == OrbState.SPEAKING) {
                        beginListeningCycle()
                    }
                }
            }
        }

        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(OPENROUTER_ENDPOINT)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .addHeader("HTTP-Referer", APP_REFERER)
                .addHeader("X-Title", APP_TITLE)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val call = httpClient.newCall(request)
            currentCall = call

            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        streamError = mapHttpError(response.code, response.body?.string().orEmpty())
                        return@use
                    }

                    val source = response.body?.source() ?: run {
                        streamError = "Empty response from OpenRouter."
                        return@use
                    }

                    while (!source.exhausted() && isActive) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        if (data.isEmpty()) continue

                        val chunk = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        if (chunk.has("error")) {
                            val errMsg = chunk.optJSONObject("error")?.optString("message")
                            streamError = errMsg ?: "OpenRouter streaming error."
                            break
                        }

                        val delta = chunk.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("delta") ?: continue

                        val contentPiece = delta.optString("content", "")
                        if (contentPiece.isNotEmpty() && contentPiece != "null") {
                            responseBuffer.append(contentPiece)
                            speechChunkBuffer.append(contentPiece)
                            _liveTranscript.value = responseBuffer.toString().trim()

                            // Stream TTS immediately at clause/sentence boundary for fast voice response
                            val readyChunk = popSpeakableChunk(speechChunkBuffer)
                            if (readyChunk != null) {
                                _orbState.value = OrbState.SPEAKING
                                _statusText.value = "Speaking..."
                                val lang = if (settings.language == com.jarvis.assistant.data.AssistantLanguage.AUTO) {
                                    JarvisTtsEngine.detectLanguage(readyChunk)
                                } else {
                                    spokenLanguage
                                }
                                ttsEngine.enqueueChunk(readyChunk, lang)
                            }
                        }

                        val tcArray = delta.optJSONArray("tool_calls")
                        if (tcArray != null) {
                            for (i in 0 until tcArray.length()) {
                                val tc = tcArray.optJSONObject(i) ?: continue
                                val idx = tc.optInt("index", i)
                                tc.optString("id", "").takeIf { it.isNotEmpty() }?.let {
                                    toolCallIds[idx] = it
                                }
                                val fn = tc.optJSONObject("function")
                                if (fn != null) {
                                    fn.optString("name", "").takeIf { it.isNotEmpty() }?.let {
                                        toolCallNames[idx] = it
                                    }
                                    fn.optString("arguments", "").takeIf { it.isNotEmpty() }?.let {
                                        toolCallArgs.getOrPut(idx) { StringBuilder() }.append(it)
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (isActive && sessionActive) {
                    streamError = "OpenRouter network failure: ${e.message ?: "Connection lost"}"
                }
            } finally {
                currentCall = null
            }
        }

        if (streamError != null) {
            reportError(streamError!!)
            return false
        }

        val leftover = speechChunkBuffer.toString().trim()
        if (leftover.isNotEmpty()) {
            _orbState.value = OrbState.SPEAKING
            _statusText.value = "Speaking..."
            val lang = if (settings.language == com.jarvis.assistant.data.AssistantLanguage.AUTO) {
                JarvisTtsEngine.detectLanguage(leftover)
            } else {
                spokenLanguage
            }
            ttsEngine.enqueueChunk(leftover, lang)
        }

        val assistantText = responseBuffer.toString().trim()
        if (toolCallNames.isNotEmpty()) {
            val assistantToolCallsJson = JSONArray()
            val orderedIndices = toolCallNames.keys.sorted()
            for (idx in orderedIndices) {
                val id = toolCallIds[idx] ?: "call_$idx"
                val name = toolCallNames[idx] ?: continue
                val argsRaw = toolCallArgs[idx]?.toString().orEmpty().ifBlank { "{}" }
                assistantToolCallsJson.put(
                    JSONObject().apply {
                        put("id", id)
                        put("type", "function")
                        put(
                            "function",
                            JSONObject().apply {
                                put("name", name)
                                put("arguments", argsRaw)
                            }
                        )
                    }
                )
            }

            conversationHistory.add(
                JSONObject().apply {
                    put("role", "assistant")
                    if (assistantText.isNotEmpty()) put("content", assistantText) else put("content", JSONObject.NULL)
                    put("tool_calls", assistantToolCallsJson)
                }
            )

            _orbState.value = OrbState.THINKING
            for (idx in orderedIndices) {
                val id = toolCallIds[idx] ?: "call_$idx"
                val name = toolCallNames[idx] ?: continue
                val argsObj = runCatching {
                    JSONObject(toolCallArgs[idx]?.toString().orEmpty().ifBlank { "{}" })
                }.getOrDefault(JSONObject())

                _statusText.value = "Running $name..."
                val resultJson = toolDispatcher.dispatch(name, argsObj)
                conversationHistory.add(
                    JSONObject().apply {
                        put("role", "tool")
                        put("tool_call_id", id)
                        put("content", resultJson.toString())
                    }
                )
            }
            trimHistory()
            return executeStreamingTurnLoop(apiKey, settings, spokenLanguage, depth + 1)
        }

        if (assistantText.isNotEmpty()) {
            conversationHistory.add(
                JSONObject().apply {
                    put("role", "assistant")
                    put("content", assistantText)
                }
            )
            trimHistory()
        }
        return true
    }

    override suspend fun interruptOutput() {
        toolDispatcher.cancelOngoing()
        currentCall?.cancel()
        inferenceJob?.cancel()
        ttsEngine.stop()
        if (sessionActive) {
            beginListeningCycle()
        }
    }

    override suspend fun stopSession() {
        sessionActive = false
        toolDispatcher.cancelOngoing()
        currentCall?.cancel()
        inferenceJob?.cancel()
        speechRecognizer.cancel()
        ttsEngine.stop()
        _connectionStatus.value = ConnectionStatus.DISCONNECTED
        _orbState.value = OrbState.STANDBY
        _statusText.value = "Tap orb or say \"Hey Jarvis\""
    }

    override suspend fun testConnection(apiKey: String, model: String): Result<String> =
        withContext(Dispatchers.IO) {
            if (!searchRouter.isInternetAvailable()) {
                return@withContext Result.failure(IllegalStateException("No internet connection."))
            }
            if (apiKey.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Enter an OpenRouter API key first."))
            }
            runCatching {
                val payload = JSONObject().apply {
                    put("model", model.ifBlank { JarvisSettings.DEFAULT_OPENROUTER_MODEL })
                    put(
                        "messages",
                        JSONArray().put(
                            JSONObject().put("role", "user").put("content", "Reply with OK.")
                        )
                    )
                    put("max_tokens", 8)
                }
                val req = Request.Builder()
                    .url(OPENROUTER_ENDPOINT)
                    .addHeader("Authorization", "Bearer ${apiKey.trim()}")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("HTTP-Referer", APP_REFERER)
                    .addHeader("X-Title", APP_TITLE)
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { res ->
                    val bodyStr = res.body?.string().orEmpty()
                    if (!res.isSuccessful) {
                        error(mapHttpError(res.code, bodyStr))
                    }
                    "OpenRouter connected (${model})."
                }
            }
        }

    private fun popSpeakableChunk(buffer: StringBuilder): String? {
        val text = buffer.toString()
        val sentenceBreak = text.indexOfAny(charArrayOf('.', '!', '?', '।', '\n'))
        if (sentenceBreak >= 0) {
            val chunk = text.substring(0, sentenceBreak + 1).trim()
            buffer.delete(0, sentenceBreak + 1)
            return chunk.takeIf { it.isNotEmpty() }
        }
        if (text.length >= 65) {
            val commaIdx = text.lastIndexOf(',')
            val splitAt = if (commaIdx > 25) commaIdx + 1 else text.lastIndexOf(' ')
            if (splitAt > 15) {
                val chunk = text.substring(0, splitAt).trim()
                buffer.delete(0, splitAt)
                return chunk.takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    private fun trimHistory() {
        while (conversationHistory.size > 16) {
            conversationHistory.removeAt(0)
        }
    }

    private fun isStopCommand(text: String): Boolean {
        val clean = text.trim().lowercase()
        return clean == "stop" || clean == "stop jarvis" || clean == "cancel" || clean == "goodbye jarvis"
    }

    private fun mapHttpError(code: Int, rawBody: String): String {
        val serverMsg = runCatching {
            JSONObject(rawBody).optJSONObject("error")?.optString("message", "")
        }.getOrNull().orEmpty()
        return when (code) {
            401, 403 -> "OpenRouter authentication failed. Check your API key."
            402 -> "OpenRouter account credits exhausted."
            404 -> "Selected OpenRouter model not found."
            429 -> "OpenRouter rate limit exceeded. Please wait and retry."
            else -> serverMsg.ifBlank { "OpenRouter request failed (HTTP $code)." }
        }
    }

    private fun reportError(msg: String) {
        _errorMessage.value = msg
        _connectionStatus.value = ConnectionStatus.ERROR
        _orbState.value = OrbState.ERROR
        _statusText.value = msg
    }

    companion object {
        const val OPENROUTER_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
        const val APP_REFERER = "https://jarvis.assistant.android"
        const val APP_TITLE = "JARVIS Android Assistant"
    }
}
