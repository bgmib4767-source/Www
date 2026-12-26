package com.jarvis.assistant.ai

import com.jarvis.assistant.data.AiProvider
import com.jarvis.assistant.data.ConnectionStatus
import com.jarvis.assistant.data.JarvisSettings
import com.jarvis.assistant.data.OrbState
import kotlinx.coroutines.flow.StateFlow

interface AiAssistantProvider {
    val providerType: AiProvider
    val orbState: StateFlow<OrbState>
    val connectionStatus: StateFlow<ConnectionStatus>
    val audioLevel: StateFlow<Float>
    val statusText: StateFlow<String>
    val liveTranscript: StateFlow<String>
    val errorMessage: StateFlow<String?>

    suspend fun startSession(settings: JarvisSettings, initialGreeting: String? = null)
    suspend fun sendTextCommand(text: String, settings: JarvisSettings)
    suspend fun interruptOutput()
    suspend fun stopSession()
    suspend fun testConnection(apiKey: String, model: String): Result<String>
}
