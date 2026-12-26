package com.jarvis.assistant.live

import android.util.Base64
import com.jarvis.assistant.data.GeminiVoice
import com.jarvis.assistant.tools.JarvisToolRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

sealed interface GeminiLiveEvent {
    data object SetupComplete : GeminiLiveEvent
    data class AudioChunk(val pcmBytes: ByteArray) : GeminiLiveEvent
    data class InputTranscript(val text: String) : GeminiLiveEvent
    data class OutputTranscript(val text: String) : GeminiLiveEvent
    data class ToolCallRequest(val calls: List<GeminiToolCall>) : GeminiLiveEvent
    data object Interrupted : GeminiLiveEvent
    data object TurnComplete : GeminiLiveEvent
    data class Error(val message: String, val isRecoverable: Boolean) : GeminiLiveEvent
    data class Closed(val reason: String, val unexpected: Boolean) : GeminiLiveEvent
}

data class GeminiToolCall(
    val id: String,
    val name: String,
    val args: JSONObject
)

class GeminiLiveClient(
    private val httpClient: OkHttpClient
) {
    private var webSocket: WebSocket? = null

    @Volatile
    private var setupSignal: CompletableDeferred<Result<Unit>>? = null

    @Volatile
    private var closingIntentionally = false

    fun connect(
        apiKey: String,
        model: String,
        voice: GeminiVoice,
        systemInstruction: String,
        onEvent: (GeminiLiveEvent) -> Unit
    ): CompletableDeferred<Result<Unit>> {
        disconnect()
        closingIntentionally = false
        val signal = CompletableDeferred<Result<Unit>>()
        setupSignal = signal

        val wsUrl =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=${apiKey.trim()}"
        val request = Request.Builder().url(wsUrl).build()

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val setupPayload = buildSetupPayload(model, voice, systemInstruction)
                webSocket.send(setupPayload.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleServerJson(text, onEvent, signal)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleServerJson(bytes.utf8(), onEvent, signal)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!signal.isCompleted) {
                    val err = classifyCloseError(code, reason)
                    signal.complete(Result.failure(IllegalStateException(err)))
                }
                val unexpected = !closingIntentionally && code != 1000
                onEvent(GeminiLiveEvent.Closed(reason.ifBlank { "Closed ($code)" }, unexpected))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val code = response?.code
                val msg = when {
                    code == 401 || code == 403 -> "Gemini API key is invalid or unauthorized."
                    code == 404 -> "Selected Gemini Live model was not found."
                    code == 429 -> "Gemini API rate limit exceeded. Please retry shortly."
                    else -> "Gemini Live connection failed: ${t.message ?: "Network error"}"
                }
                val recoverable = code !in listOf(401, 403, 404) && !closingIntentionally
                if (!signal.isCompleted) {
                    signal.complete(Result.failure(IllegalStateException(msg)))
                }
                onEvent(GeminiLiveEvent.Error(msg, isRecoverable = recoverable))
            }
        })

        return signal
    }

    suspend fun awaitSetup(signal: CompletableDeferred<Result<Unit>>, timeoutMs: Long = 10_000L): Result<Unit> {
        val result = withTimeoutOrNull(timeoutMs) { signal.await() }
        return result ?: Result.failure(
            IllegalStateException("Gemini Live setup timed out after ${timeoutMs / 1000}s.")
        )
    }

    fun sendPcmAudioChunk(pcmBytes: ByteArray) {
        val ws = webSocket ?: return
        val b64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put(
                "realtimeInput",
                JSONObject().put(
                    "mediaChunks",
                    JSONArray().put(
                        JSONObject().apply {
                            put("mimeType", "audio/pcm;rate=16000")
                            put("data", b64)
                        }
                    )
                )
            )
        }
        ws.send(payload.toString())
    }

    fun sendTextTurn(text: String) {
        val ws = webSocket ?: return
        val payload = JSONObject().apply {
            put(
                "clientContent",
                JSONObject().apply {
                    put(
                        "turns",
                        JSONArray().put(
                            JSONObject().apply {
                                put("role", "user")
                                put("parts", JSONArray().put(JSONObject().put("text", text)))
                            }
                        )
                    )
                    put("turnComplete", true)
                }
            )
        }
        ws.send(payload.toString())
    }

    fun sendToolResponses(responses: List<Triple<String, String, JSONObject>>) {
        val ws = webSocket ?: return
        val arr = JSONArray()
        responses.forEach { (id, name, responseObj) ->
            arr.put(
                JSONObject().apply {
                    put("id", id)
                    put("name", name)
                    put("response", responseObj)
                }
            )
        }
        val payload = JSONObject().apply {
            put("toolResponse", JSONObject().put("functionResponses", arr))
        }
        ws.send(payload.toString())
    }

    fun disconnect() {
        closingIntentionally = true
        runCatching { webSocket?.close(1000, "Session ended") }
        webSocket = null
        setupSignal = null
    }

    private fun handleServerJson(
        raw: String,
        onEvent: (GeminiLiveEvent) -> Unit,
        signal: CompletableDeferred<Result<Unit>>
    ) {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return

        if (json.has("error")) {
            val errObj = json.optJSONObject("error")
            val msg = errObj?.optString("message", "Gemini Live API error") ?: "Gemini Live API error"
            if (!signal.isCompleted) {
                signal.complete(Result.failure(IllegalStateException(msg)))
            }
            onEvent(GeminiLiveEvent.Error(msg, isRecoverable = false))
            return
        }

        if (json.has("setupComplete")) {
            if (!signal.isCompleted) {
                signal.complete(Result.success(Unit))
            }
            onEvent(GeminiLiveEvent.SetupComplete)
        }

        val serverContent = json.optJSONObject("serverContent")
        if (serverContent != null) {
            if (serverContent.optBoolean("interrupted", false)) {
                onEvent(GeminiLiveEvent.Interrupted)
            }

            serverContent.optJSONObject("inputTranscription")?.optString("text", "")
                ?.takeIf { it.isNotBlank() }
                ?.let { onEvent(GeminiLiveEvent.InputTranscript(it)) }

            serverContent.optJSONObject("outputTranscription")?.optString("text", "")
                ?.takeIf { it.isNotBlank() }
                ?.let { onEvent(GeminiLiveEvent.OutputTranscript(it)) }

            val modelTurn = serverContent.optJSONObject("modelTurn")
            val parts = modelTurn?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inlineData = part.optJSONObject("inlineData")
                    if (inlineData != null) {
                        val mime = inlineData.optString("mimeType", "")
                        val dataB64 = inlineData.optString("data", "")
                        if (mime.startsWith("audio/pcm") && dataB64.isNotEmpty()) {
                            val pcm = Base64.decode(dataB64, Base64.DEFAULT)
                            onEvent(GeminiLiveEvent.AudioChunk(pcm))
                        }
                    }
                    part.optString("text", "").takeIf { it.isNotBlank() }?.let { txt ->
                        onEvent(GeminiLiveEvent.OutputTranscript(txt))
                    }
                }
            }

            if (serverContent.optBoolean("turnComplete", false)) {
                onEvent(GeminiLiveEvent.TurnComplete)
            }
        }

        val toolCall = json.optJSONObject("toolCall")
        val fnCalls = toolCall?.optJSONArray("functionCalls")
        if (fnCalls != null && fnCalls.length() > 0) {
            val parsed = mutableListOf<GeminiToolCall>()
            for (i in 0 until fnCalls.length()) {
                val fc = fnCalls.optJSONObject(i) ?: continue
                val id = fc.optString("id", "call_$i")
                val name = fc.optString("name", "")
                val args = fc.optJSONObject("args") ?: JSONObject()
                if (name.isNotEmpty()) {
                    parsed.add(GeminiToolCall(id = id, name = name, args = args))
                }
            }
            if (parsed.isNotEmpty()) {
                onEvent(GeminiLiveEvent.ToolCallRequest(parsed))
            }
        }
    }

    private fun buildSetupPayload(
        model: String,
        voice: GeminiVoice,
        systemInstruction: String
    ): JSONObject {
        val normalizedModel = if (model.startsWith("models/")) model else "models/$model"
        return JSONObject().apply {
            put(
                "setup",
                JSONObject().apply {
                    put("model", normalizedModel)
                    put(
                        "generationConfig",
                        JSONObject().apply {
                            put("responseModalities", JSONArray().put("AUDIO"))
                            put(
                                "speechConfig",
                                JSONObject().put(
                                    "voiceConfig",
                                    JSONObject().put(
                                        "prebuiltVoiceConfig",
                                        JSONObject().put("voiceName", voice.voiceName)
                                    )
                                )
                            )
                        }
                    )
                    put(
                        "systemInstruction",
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", systemInstruction))
                        )
                    )
                    put("tools", JarvisToolRegistry.toGeminiToolsArray())
                    put("inputAudioTranscription", JSONObject())
                    put("outputAudioTranscription", JSONObject())
                }
            )
        }
    }

    private fun classifyCloseError(code: Int, reason: String): String {
        return when {
            reason.contains("API key", ignoreCase = true) || code == 1008 ->
                "Gemini Live rejected connection: ${reason.ifBlank { "Invalid API key or unsupported model." }}"
            reason.isNotBlank() -> "Gemini Live closed ($code): $reason"
            else -> "Gemini Live closed with code $code."
        }
    }
}
