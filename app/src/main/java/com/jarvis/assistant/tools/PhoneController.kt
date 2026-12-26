package com.jarvis.assistant.tools

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

enum class AudioStreamType(val androidStream: Int, val label: String) {
    MEDIA(AudioManager.STREAM_MUSIC, "media"),
    ALARM(AudioManager.STREAM_ALARM, "alarm"),
    NOTIFICATION(AudioManager.STREAM_NOTIFICATION, "notification"),
    RINGTONE(AudioManager.STREAM_RING, "ringtone")
}

data class VolumeReading(
    val stream: AudioStreamType,
    val currentLevel: Int,
    val maxLevel: Int,
    val percentage: Int,
    val isMuted: Boolean
)

data class ContactCandidate(
    val name: String,
    val phoneNumber: String
)

class PhoneController(private val context: Context) {

    private val audioManager: AudioManager
        get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun getVolume(streamType: AudioStreamType): VolumeReading {
        val am = audioManager
        val current = am.getStreamVolume(streamType.androidStream)
        val max = am.getStreamMaxVolume(streamType.androidStream).coerceAtLeast(1)
        val pct = ((current.toFloat() / max.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        val muted = current == 0 || am.isStreamMute(streamType.androidStream)
        return VolumeReading(
            stream = streamType,
            currentLevel = current,
            maxLevel = max,
            percentage = pct,
            isMuted = muted
        )
    }

    fun getAllVolumes(): List<VolumeReading> {
        return AudioStreamType.entries.map { getVolume(it) }
    }

    fun setVolume(
        streamType: AudioStreamType,
        action: String,
        percentage: Int? = null
    ): Result<VolumeReading> {
        val am = audioManager

        if (am.isVolumeFixed) {
            return Result.failure(IllegalStateException("Device has a fixed audio volume and does not allow software volume changes."))
        }

        val nm = context.getSystemService(NotificationManager::class.java)
        val dndActive = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        if (dndActive && (streamType == AudioStreamType.RINGTONE || streamType == AudioStreamType.NOTIFICATION)) {
            val before = getVolume(streamType)
            return Result.failure(
                IllegalStateException(
                    "Do Not Disturb is active on this device, restricting ${streamType.label} volume changes (currently ${before.percentage}%)."
                )
            )
        }

        val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            am.getStreamMinVolume(streamType.androidStream)
        } else {
            0
        }
        val max = am.getStreamMaxVolume(streamType.androidStream).coerceAtLeast(1)
        val before = am.getStreamVolume(streamType.androidStream)

        val targetIndex = when (action.lowercase(Locale.ROOT)) {
            "increase", "up", "louder" -> (before + maxOf(1, (max * 0.15f).roundToInt())).coerceAtMost(max)
            "decrease", "down", "quieter" -> (before - maxOf(1, (max * 0.15f).roundToInt())).coerceAtLeast(min)
            "mute" -> min
            "unmute" -> if (before == 0) maxOf(1, (max * 0.4f).roundToInt()) else before
            "max", "maximum" -> max
            "set" -> {
                val pct = (percentage ?: return Result.failure(
                    IllegalArgumentException("Percentage is required for set action.")
                )).coerceIn(0, 100)
                if (pct == 0) min else ((pct / 100f) * max).roundToInt().coerceIn(min, max)
            }
            else -> return Result.failure(IllegalArgumentException("Unsupported volume action: $action"))
        }

        try {
            am.setStreamVolume(streamType.androidStream, targetIndex, AudioManager.FLAG_SHOW_UI)
        } catch (se: SecurityException) {
            return Result.failure(
                IllegalStateException("Device policy or Do Not Disturb blocked ${streamType.label} volume change.")
            )
        }

        // Always read back actual device volume after changing!
        val actual = getVolume(streamType)
        if (action.equals("increase", true) && before < max && actual.currentLevel <= before) {
            return Result.failure(
                IllegalStateException("${streamType.label} volume remained at ${actual.percentage}% due to system volume restriction.")
            )
        }
        if (action.equals("decrease", true) && before > min && actual.currentLevel >= before) {
            return Result.failure(
                IllegalStateException("${streamType.label} volume remained at ${actual.percentage}% due to system volume restriction.")
            )
        }
        return Result.success(actual)
    }

    fun setFlashlight(enabled: Boolean): Result<String> {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = runCatching {
            cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull() ?: return Result.failure(IllegalStateException("No camera flashlight hardware found on this device."))

        return runCatching {
            cm.setTorchMode(cameraId, enabled)
            if (enabled) "Flashlight turned ON." else "Flashlight turned OFF."
        }
    }

    fun openApp(appQuery: String): Result<String> {
        val query = appQuery.trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) return Result.failure(IllegalArgumentException("App name cannot be empty."))

        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)

        val matched = resolveInfos.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase(Locale.ROOT)
            label == query
        } ?: resolveInfos.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase(Locale.ROOT)
            val pkg = info.activityInfo.packageName.lowercase(Locale.ROOT)
            label.contains(query) || pkg.contains(query)
        } ?: return Result.failure(IllegalStateException("Could not find installed app matching \"$appQuery\"."))

        val launchIntent = pm.getLaunchIntentForPackage(matched.activityInfo.packageName)
            ?: return Result.failure(IllegalStateException("App \"${matched.loadLabel(pm)}\" cannot be launched."))

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            "Opened ${matched.loadLabel(pm)}."
        }
    }

    fun openSystemSettings(section: String? = null): Result<String> {
        val action = when (section?.lowercase(Locale.ROOT)) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" -> Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return runCatching {
            val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(intent)
            "Opened Android ${section ?: "system"} settings."
        }
    }

    fun setScreenBrightness(percent: Int): Result<String> {
        if (!Settings.System.canWrite(context)) {
            return Result.failure(
                SecurityException("Modify system settings permission is required to adjust screen brightness. Open Settings > Phone Control to allow it.")
            )
        }
        val clamped = percent.coerceIn(5, 100)
        val value = ((clamped / 100f) * 255f).roundToInt().coerceIn(10, 255)
        return runCatching {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            val actual = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            val actualPct = ((actual / 255f) * 100f).roundToInt()
            "Screen brightness set to $actualPct%."
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String?): Result<String> {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, h)
            putExtra(AlarmClock.EXTRA_MINUTES, m)
            putExtra(AlarmClock.EXTRA_MESSAGE, label ?: "JARVIS Alarm")
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            val formatted = String.format(Locale.US, "%02d:%02d", h, m)
            "Alarm requested for $formatted (${label ?: "JARVIS Alarm"})."
        }
    }

    fun setTimer(seconds: Int, label: String?): Result<String> {
        val clamped = seconds.coerceAtLeast(1)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, clamped)
            putExtra(AlarmClock.EXTRA_MESSAGE, label ?: "JARVIS Timer")
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            "Timer set for $clamped seconds."
        }
    }

    fun controlMedia(command: String): Result<String> {
        val keyCode = when (command.lowercase(Locale.ROOT)) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle", "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return Result.failure(IllegalArgumentException("Unknown media command: $command"))
        }
        val am = audioManager
        val eventTime = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0))
        return Result.success("Dispatched media $command command.")
    }

    fun getBatteryStatus(): String {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return if (pct >= 0) {
            "Battery is at $pct% (${if (charging) "charging" else "on battery"})."
        } else {
            "Battery status unavailable."
        }
    }

    fun getCurrentDateTime(): String {
        val now = LocalDateTime.now()
        val fmt = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy 'at' h:mm a", Locale.US)
        return now.format(fmt)
    }

    fun getDeviceInfo(): String {
        return "Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})."
    }

    fun findContacts(query: String): Result<List<ContactCandidate>> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return Result.failure(SecurityException("Contacts permission is not granted."))
        }
        val results = mutableListOf<ContactCandidate>()
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("%${query.trim()}%")
        context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && results.size < 5) {
                val name = cursor.getString(nameIdx).orEmpty().trim()
                val num = cursor.getString(numIdx).orEmpty().trim()
                if (name.isNotEmpty() && num.isNotEmpty()) {
                    results.add(ContactCandidate(name, num))
                }
            }
        }
        return Result.success(results)
    }

    fun placeConfirmedCall(phoneNumber: String): Result<String> {
        val clean = phoneNumber.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Phone number is empty."))
        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val action = if (hasCallPermission) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:${Uri.encode(clean)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            if (hasCallPermission) "Calling $clean." else "Opened phone dialer for $clean."
        }
    }
}
