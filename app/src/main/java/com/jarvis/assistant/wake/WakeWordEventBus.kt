package com.jarvis.assistant.wake

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class WakeWordStatus(val label: String) {
    INACTIVE("Wake word off"),
    STARTING("Starting wake-word listener..."),
    LISTENING_VOSK("Listening for wake phrase (Vosk offline)"),
    NEEDS_VOSK_MODEL("Vosk model not downloaded"),
    PAUSED_FOR_CONVERSATION("Mic yielded to active conversation"),
    ERROR("Wake-word service error")
}

data class WakeWordTrigger(
    val phrase: String,
    val timestampMs: Long = System.currentTimeMillis()
)

object WakeWordEventBus {
    private val _triggers = MutableSharedFlow<WakeWordTrigger>(extraBufferCapacity = 4)
    val triggers: SharedFlow<WakeWordTrigger> = _triggers.asSharedFlow()

    private val _status = MutableStateFlow(WakeWordStatus.INACTIVE)
    val status: StateFlow<WakeWordStatus> = _status.asStateFlow()

    private val _statusNote = MutableStateFlow<String?>(null)
    val statusNote: StateFlow<String?> = _statusNote.asStateFlow()

    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    fun emitTrigger(phrase: String) {
        _triggers.tryEmit(WakeWordTrigger(phrase))
    }

    fun updateStatus(status: WakeWordStatus, note: String? = null) {
        _status.value = status
        _statusNote.value = note
    }

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
        if (!running) {
            _status.value = WakeWordStatus.INACTIVE
            _statusNote.value = null
        }
    }
}
