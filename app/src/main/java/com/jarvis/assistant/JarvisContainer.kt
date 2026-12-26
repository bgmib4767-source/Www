package com.jarvis.assistant

import android.content.Context
import com.jarvis.assistant.audio.JarvisTtsEngine
import com.jarvis.assistant.audio.SpeechRecognizerManager
import com.jarvis.assistant.data.SettingsRepository
import com.jarvis.assistant.search.SearchRouter
import com.jarvis.assistant.security.SecureVault
import com.jarvis.assistant.tools.PhoneController
import com.jarvis.assistant.wake.VoskModelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class JarvisContainer private constructor(appContext: Context) {

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Reusable singleton HTTP client across Gemini Live, OpenRouter, Search, and Vosk downloader
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    val secureVault = SecureVault(appContext)
    val settingsRepository = SettingsRepository(appContext, secureVault)
    val phoneController = PhoneController(appContext)
    val searchRouter = SearchRouter(appContext, httpClient)
    val voskModelManager = VoskModelManager(appContext, httpClient)
    val speechRecognizerManager = SpeechRecognizerManager(appContext)
    val ttsEngine = JarvisTtsEngine(appContext, appScope)

    companion object {
        @Volatile
        private var INSTANCE: JarvisContainer? = null

        fun get(context: Context): JarvisContainer {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: JarvisContainer(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
