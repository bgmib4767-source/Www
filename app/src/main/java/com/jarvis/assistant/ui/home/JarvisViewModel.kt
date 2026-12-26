package com.jarvis.assistant.ui.home

import android.app.Application
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jarvis.assistant.JarvisContainer
import com.jarvis.assistant.ai.AiAssistantProvider
import com.jarvis.assistant.ai.gemini.GeminiLiveProvider
import com.jarvis.assistant.ai.openrouter.OpenRouterProvider
import com.jarvis.assistant.data.AiProvider
import com.jarvis.assistant.data.AssistantLanguage
import com.jarvis.assistant.data.ConnectionStatus
import com.jarvis.assistant.data.GeminiVoice
import com.jarvis.assistant.data.JarvisSettings
import com.jarvis.assistant.data.JarvisThemeMode
import com.jarvis.assistant.data.OrbState
import com.jarvis.assistant.data.PendingConfirmation
import com.jarvis.assistant.data.SearchApiProvider
import com.jarvis.assistant.service.JarvisAccessibilityService
import com.jarvis.assistant.service.JarvisForegroundService
import com.jarvis.assistant.tools.AudioStreamType
import com.jarvis.assistant.tools.ToolDispatcher
import com.jarvis.assistant.tools.VolumeReading
import com.jarvis.assistant.wake.WakeWordEventBus
import com.jarvis.assistant.wake.WakeWordStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class JarvisViewModel(application: Application) : AndroidViewModel(application) {

    private val container = JarvisContainer.get(application)
    val settingsRepository = container.settingsRepository
    val phoneController = container.phoneController
    val searchRouter = container.searchRouter

    val settings: StateFlow<JarvisSettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, JarvisSettings())

    private val _volumes = MutableStateFlow(phoneController.getAllVolumes())
    val volumes: StateFlow<List<VolumeReading>> = _volumes.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<PendingConfirmation?>(null)
    val pendingConfirmation: StateFlow<PendingConfirmation?> = _pendingConfirmation.asStateFlow()

    private val _confirmationResultNotice = MutableStateFlow<String?>(null)
    val confirmationResultNotice: StateFlow<String?> = _confirmationResultNotice.asStateFlow()

    private val _voskModelReady = MutableStateFlow(container.voskModelManager.isModelReady())
    val voskModelReady: StateFlow<Boolean> = _voskModelReady.asStateFlow()

    private val _voskDownloadProgress = MutableStateFlow<Float?>(null)
    val voskDownloadProgress: StateFlow<Float?> = _voskDownloadProgress.asStateFlow()

    private val _voskDownloadMessage = MutableStateFlow<String?>(null)
    val voskDownloadMessage: StateFlow<String?> = _voskDownloadMessage.asStateFlow()

    private val _connectionTestMessage = MutableStateFlow<String?>(null)
    val connectionTestMessage: StateFlow<String?> = _connectionTestMessage.asStateFlow()

    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()

    private val _searchTestMessage = MutableStateFlow<String?>(null)
    val searchTestMessage: StateFlow<String?> = _searchTestMessage.asStateFlow()

    private val _flashlightTestOn = MutableStateFlow(false)
    val flashlightTestOn: StateFlow<Boolean> = _flashlightTestOn.asStateFlow()

    val wakeWordStatus: StateFlow<WakeWordStatus> = WakeWordEventBus.status
    val wakeWordNote: StateFlow<String?> = WakeWordEventBus.statusNote
    val wakeWordServiceRunning: StateFlow<Boolean> = WakeWordEventBus.serviceRunning

    private val toolDispatcher = ToolDispatcher(
        phoneController = phoneController,
        searchRouter = searchRouter,
        settingsRepository = settingsRepository,
        onRequestConfirmation = { req -> _pendingConfirmation.value = req },
        onVolumeUpdated = { updated -> _volumes.value = updated }
    )

    private val geminiProvider = GeminiLiveProvider(
        context = application,
        scope = viewModelScope,
        httpClient = container.httpClient,
        settingsRepository = settingsRepository,
        phoneController = phoneController,
        searchRouter = searchRouter,
        toolDispatcher = toolDispatcher
    )

    private val openRouterProvider = OpenRouterProvider(
        scope = viewModelScope,
        httpClient = container.httpClient,
        settingsRepository = settingsRepository,
        phoneController = phoneController,
        searchRouter = searchRouter,
        toolDispatcher = toolDispatcher,
        speechRecognizer = container.speechRecognizerManager,
        ttsEngine = container.ttsEngine
    )

    private val activeProviderFlow: StateFlow<AiAssistantProvider> = settings
        .let { flow ->
            val out = MutableStateFlow<AiAssistantProvider>(geminiProvider)
            viewModelScope.launch {
                flow.collect { s ->
                    val next: AiAssistantProvider = when (s.aiProvider) {
                        AiProvider.GEMINI -> geminiProvider
                        AiProvider.OPENROUTER -> openRouterProvider
                    }
                    if (out.value !== next) {
                        out.value.stopSession()
                        out.value = next
                    }
                }
            }
            out
        }

    val orbState: StateFlow<OrbState> = activeProviderFlow
        .flatMapLatest { it.orbState }
        .stateIn(viewModelScope, SharingStarted.Eagerly, OrbState.STANDBY)

    val connectionStatus: StateFlow<ConnectionStatus> = activeProviderFlow
        .flatMapLatest { it.connectionStatus }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ConnectionStatus.DISCONNECTED)

    val audioLevel: StateFlow<Float> = activeProviderFlow
        .flatMapLatest { it.audioLevel }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0f)

    val statusText: StateFlow<String> = activeProviderFlow
        .flatMapLatest { it.statusText }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "Tap orb or say \"Hey Jarvis\"")

    val liveTranscript: StateFlow<String> = activeProviderFlow
        .flatMapLatest { it.liveTranscript }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val errorMessage: StateFlow<String?> = activeProviderFlow
        .flatMapLatest { it.errorMessage }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            WakeWordEventBus.triggers.collect { trigger ->
                handleWakeWordDetected(trigger.phrase)
            }
        }
    }

    fun onOrbOrMicTapped() {
        viewModelScope.launch {
            val state = orbState.value
            val provider = activeProviderFlow.value
            when (state) {
                OrbState.STANDBY, OrbState.ERROR -> {
                    startVoiceSession(initialGreeting = null)
                }
                OrbState.SPEAKING -> {
                    provider.interruptOutput()
                }
                OrbState.LISTENING, OrbState.THINKING -> {
                    stopVoiceSession()
                }
            }
        }
    }

    fun startVoiceSession(initialGreeting: String? = null) {
        viewModelScope.launch {
            val s = settings.value
            // Yield foreground wake-word microphone cleanly before opening active conversation mic
            if (wakeWordServiceRunning.value) {
                JarvisForegroundService.pauseMic(getApplication())
                delay(180L)
            }
            activeProviderFlow.value.startSession(s, initialGreeting)
        }
    }

    fun stopVoiceSession() {
        viewModelScope.launch {
            activeProviderFlow.value.stopSession()
            val s = settings.value
            if (s.wakeWordEnabled && wakeWordServiceRunning.value) {
                delay(150L)
                JarvisForegroundService.resumeMic(getApplication())
            }
        }
    }

    fun interruptSpeaking() {
        viewModelScope.launch {
            activeProviderFlow.value.interruptOutput()
        }
    }

    fun sendTextCommand(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val s = settings.value
            if (wakeWordServiceRunning.value) {
                JarvisForegroundService.pauseMic(getApplication())
            }
            activeProviderFlow.value.sendTextCommand(clean, s)
        }
    }

    fun handleWakeWordDetected(phrase: String) {
        if (orbState.value == OrbState.LISTENING || orbState.value == OrbState.SPEAKING) {
            return
        }
        startVoiceSession(
            initialGreeting = "The user woke you with \"$phrase\". Greet concisely with \"Yes, I'm listening.\" and wait for their question."
        )
    }

    fun resolveConfirmation(confirmed: Boolean) {
        val req = _pendingConfirmation.value ?: return
        _pendingConfirmation.value = null
        viewModelScope.launch {
            val msg = if (confirmed) req.onConfirm() else req.onDeny()
            _confirmationResultNotice.value = msg
        }
    }

    fun dismissConfirmationNotice() {
        _confirmationResultNotice.value = null
    }

    fun refreshDeviceTelemetry() {
        _volumes.value = phoneController.getAllVolumes()
        _voskModelReady.value = container.voskModelManager.isModelReady()
    }

    // --- Settings Actions ---

    fun setAiProvider(provider: AiProvider) {
        viewModelScope.launch {
            _connectionTestMessage.value = null
            settingsRepository.setAiProvider(provider)
        }
    }

    fun setGeminiModel(model: String) {
        viewModelScope.launch { settingsRepository.setGeminiModel(model) }
    }

    fun setOpenRouterModel(model: String) {
        viewModelScope.launch { settingsRepository.setOpenRouterModel(model) }
    }

    fun saveApiKey(provider: AiProvider, key: String) {
        viewModelScope.launch {
            when (provider) {
                AiProvider.GEMINI -> settingsRepository.secureVault.saveGeminiApiKey(key)
                AiProvider.OPENROUTER -> settingsRepository.secureVault.saveOpenRouterApiKey(key)
            }
            _connectionTestMessage.value = "${provider.displayName} API key saved securely in Keystore vault."
        }
    }

    fun clearApiKey(provider: AiProvider) {
        viewModelScope.launch {
            when (provider) {
                AiProvider.GEMINI -> settingsRepository.secureVault.clearGeminiApiKey()
                AiProvider.OPENROUTER -> settingsRepository.secureVault.clearOpenRouterApiKey()
            }
            _connectionTestMessage.value = "${provider.displayName} API key cleared."
        }
    }

    fun testProviderConnection(provider: AiProvider, candidateKey: String, model: String) {
        viewModelScope.launch {
            _isTestingConnection.value = true
            _connectionTestMessage.value = "Testing ${provider.displayName}..."
            val keyToUse = candidateKey.trim().ifBlank {
                when (provider) {
                    AiProvider.GEMINI -> settingsRepository.secureVault.getGeminiApiKey()
                    AiProvider.OPENROUTER -> settingsRepository.secureVault.getOpenRouterApiKey()
                }
            }
            val result = when (provider) {
                AiProvider.GEMINI -> geminiProvider.testConnection(keyToUse, model)
                AiProvider.OPENROUTER -> openRouterProvider.testConnection(keyToUse, model)
            }
            _connectionTestMessage.value = result.fold(
                onSuccess = { it },
                onFailure = { "Error: ${it.message ?: "Connection failed"}" }
            )
            _isTestingConnection.value = false
        }
    }

    fun setGeminiVoice(voice: GeminiVoice) {
        viewModelScope.launch { settingsRepository.setGeminiVoice(voice) }
    }

    fun previewVoice() {
        val s = settings.value
        container.ttsEngine.updateVoiceParams(s.speechRate, s.speechPitch)
        container.ttsEngine.previewFemaleVoice(s.language)
    }

    fun setSpeechRate(rate: Float) {
        viewModelScope.launch {
            settingsRepository.setSpeechRate(rate)
            container.ttsEngine.updateVoiceParams(rate, settings.value.speechPitch)
        }
    }

    fun setSpeechPitch(pitch: Float) {
        viewModelScope.launch {
            settingsRepository.setSpeechPitch(pitch)
            container.ttsEngine.updateVoiceParams(settings.value.speechRate, pitch)
        }
    }

    fun setLanguage(language: AssistantLanguage) {
        viewModelScope.launch { settingsRepository.setLanguage(language) }
    }

    fun setThemeMode(mode: JarvisThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setWakeWordEnabled(enabled)
            if (enabled) {
                JarvisForegroundService.start(getApplication())
            } else {
                JarvisForegroundService.stop(getApplication())
            }
        }
    }

    fun setWakePhrase(phrase: String) {
        viewModelScope.launch { settingsRepository.setWakePhrase(phrase) }
    }

    fun setScreenOffWakeWord(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setScreenOffWakeWordEnabled(enabled)
            if (wakeWordServiceRunning.value) {
                JarvisForegroundService.start(getApplication())
            }
        }
    }

    fun downloadVoskModel() {
        if (_voskDownloadProgress.value != null) return
        viewModelScope.launch {
            _voskDownloadProgress.value = 0f
            _voskDownloadMessage.value = "Starting download..."
            val res = container.voskModelManager.downloadAndInstallModel { pct, status ->
                _voskDownloadProgress.value = pct
                _voskDownloadMessage.value = status
            }
            _voskDownloadProgress.value = null
            res.fold(
                onSuccess = {
                    _voskModelReady.value = true
                    _voskDownloadMessage.value = "Vosk offline model installed."
                    if (settings.value.wakeWordEnabled) {
                        JarvisForegroundService.start(getApplication())
                    }
                },
                onFailure = { err ->
                    _voskDownloadMessage.value = "Download failed: ${err.message}"
                }
            )
        }
    }

    fun deleteVoskModel() {
        container.voskModelManager.deleteModel()
        _voskModelReady.value = false
        _voskDownloadMessage.value = "Vosk offline model removed."
    }

    fun setSearchProvider(provider: SearchApiProvider) {
        viewModelScope.launch {
            _searchTestMessage.value = null
            settingsRepository.setSearchProvider(provider)
        }
    }

    fun saveSearchApiKey(key: String) {
        viewModelScope.launch {
            settingsRepository.secureVault.saveSearchApiKey(key)
            _searchTestMessage.value = "Search API key encrypted and saved."
        }
    }

    fun clearSearchApiKey() {
        viewModelScope.launch {
            settingsRepository.secureVault.clearSearchApiKey()
            _searchTestMessage.value = "Search API key cleared."
        }
    }

    fun testSearchConnection(provider: SearchApiProvider, candidateKey: String) {
        viewModelScope.launch {
            _searchTestMessage.value = "Testing search..."
            val keyToUse = candidateKey.trim().ifBlank {
                settingsRepository.secureVault.getSearchApiKey()
            }
            val res = searchRouter.testSearchConnection(provider, keyToUse)
            _searchTestMessage.value = res.fold(
                onSuccess = { it },
                onFailure = { "Error: ${it.message ?: "Search test failed"}" }
            )
        }
    }

    fun setConfirmBeforeCall(confirm: Boolean) {
        viewModelScope.launch { settingsRepository.setConfirmBeforeCall(confirm) }
    }

    fun adjustStreamVolume(stream: AudioStreamType, action: String, percentage: Int? = null) {
        phoneController.setVolume(stream, action, percentage)
        _volumes.value = phoneController.getAllVolumes()
    }

    fun toggleFlashlightTest() {
        val next = !_flashlightTestOn.value
        val res = phoneController.setFlashlight(next)
        if (res.isSuccess) {
            _flashlightTestOn.value = next
        } else {
            _confirmationResultNotice.value = res.exceptionOrNull()?.message
        }
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java)
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isWriteSettingsGranted(context: Context): Boolean = Settings.System.canWrite(context)

    fun isAccessibilityEnabled(): Boolean = JarvisAccessibilityService.isEnabled()

    override fun onCleared() {
        super.onCleared()
        viewModelScope.launch {
            activeProviderFlow.value.stopSession()
        }
        container.ttsEngine.release()
    }
}
