package com.jarvis.assistant.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.jarvis.assistant.JarvisContainer
import com.jarvis.assistant.wake.WakeWordEngine
import com.jarvis.assistant.wake.WakeWordEventBus
import com.jarvis.assistant.wake.WakeWordStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class JarvisForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeEngine: WakeWordEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                stopWakeEngine()
                releaseWakeLock()
                serviceScope.launch {
                    JarvisContainer.get(applicationContext).settingsRepository.setWakeWordEnabled(false)
                }
                WakeWordEventBus.setServiceRunning(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_PAUSE_MIC -> {
                stopWakeEngine()
                WakeWordEventBus.updateStatus(
                    WakeWordStatus.PAUSED_FOR_CONVERSATION,
                    "Microphone handed over to active conversation"
                )
                updateNotification("JARVIS Active", "Voice conversation in progress")
                return START_STICKY
            }

            ACTION_RESUME_WAKE,
            ACTION_START_WAKE,
            null -> {
                if (!hasMicPermission()) {
                    WakeWordEventBus.updateStatus(
                        WakeWordStatus.ERROR,
                        "Microphone permission required for wake word"
                    )
                    WakeWordEventBus.setServiceRunning(false)
                    stopSelf()
                    return START_NOT_STICKY
                }

                startForegroundCompat(
                    buildNotification(
                        getString(R.string.notification_wake_title),
                        getString(R.string.notification_wake_text)
                    )
                )
                WakeWordEventBus.setServiceRunning(true)
                startWakeEngine()
                return START_STICKY
            }
        }
        return START_STICKY
    }

    private fun startWakeEngine() {
        val container = JarvisContainer.get(applicationContext)
        serviceScope.launch {
            val settings = container.settingsRepository.currentSettings()
            if (settings.screenOffWakeWordEnabled) {
                acquireWakeLock()
            } else {
                releaseWakeLock()
            }

            if (!container.voskModelManager.isModelReady()) {
                WakeWordEventBus.updateStatus(
                    WakeWordStatus.NEEDS_VOSK_MODEL,
                    "Download the offline Vosk model in Settings > Wake Word to enable hands-free wake phrase."
                )
                updateNotification(
                    "JARVIS Wake Standby",
                    "Download Vosk model in Settings > Wake Word"
                )
                return@launch
            }

            WakeWordEventBus.updateStatus(WakeWordStatus.STARTING)
            stopWakeEngine()
            val engine = WakeWordEngine(container.voskModelManager.modelDir)
            wakeEngine = engine
            engine.start(
                scope = serviceScope,
                onWakePhraseDetected = { matchedPhrase ->
                    WakeWordEventBus.emitTrigger(matchedPhrase)
                    bringAssistantToFront(matchedPhrase)
                },
                onError = { message ->
                    WakeWordEventBus.updateStatus(WakeWordStatus.ERROR, message)
                }
            )
            WakeWordEventBus.updateStatus(
                WakeWordStatus.LISTENING_VOSK,
                "Listening for \"Hey Jarvis\", \"OK Jarvis\", or \"Jarvis\""
            )
            updateNotification(
                getString(R.string.notification_wake_title),
                getString(R.string.notification_wake_text)
            )
        }
    }

    private fun stopWakeEngine() {
        wakeEngine?.stop()
        wakeEngine = null
    }

    private fun bringAssistantToFront(phrase: String) {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_WAKE_PHRASE, phrase)
        }
        runCatching { startActivity(launchIntent) }
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (se: SecurityException) {
            WakeWordEventBus.updateStatus(
                WakeWordStatus.ERROR,
                "Android 14+ requires foreground microphone service started from an active screen."
            )
            stopSelf()
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_wake_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_wake_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(title: String, text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(title, text))
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, JarvisForegroundService::class.java).apply {
                action = ACTION_STOP_SERVICE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notification_action_stop), stopIntent)
            .build()
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JARVIS::WakeWordLock").apply {
            setReferenceCounted(false)
            acquire(60 * 60 * 1000L) // 1 hour renewable safety cap
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        stopWakeEngine()
        releaseWakeLock()
        WakeWordEventBus.setServiceRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "jarvis_wake_channel"
        const val NOTIFICATION_ID = 7001
        const val ACTION_START_WAKE = "com.jarvis.assistant.action.START_WAKE"
        const val ACTION_PAUSE_MIC = "com.jarvis.assistant.action.PAUSE_MIC"
        const val ACTION_RESUME_WAKE = "com.jarvis.assistant.action.RESUME_WAKE"
        const val ACTION_STOP_SERVICE = "com.jarvis.assistant.action.STOP_SERVICE"
        const val EXTRA_WAKE_PHRASE = "extra_wake_phrase"

        fun start(context: Context) {
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_START_WAKE
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pauseMic(context: Context) {
            if (!WakeWordEventBus.serviceRunning.value) return
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_PAUSE_MIC
            }
            context.startService(intent)
        }

        fun resumeMic(context: Context) {
            if (!WakeWordEventBus.serviceRunning.value) return
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_RESUME_WAKE
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            context.startService(intent)
        }
    }
}
