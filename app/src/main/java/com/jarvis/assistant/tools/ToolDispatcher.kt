package com.jarvis.assistant.tools

import com.jarvis.assistant.data.GeminiVoice
import com.jarvis.assistant.data.PendingConfirmation
import com.jarvis.assistant.data.SettingsRepository
import com.jarvis.assistant.search.SearchRouter
import com.jarvis.assistant.service.JarvisAccessibilityService
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class ToolDispatcher(
    private val phoneController: PhoneController,
    private val searchRouter: SearchRouter,
    private val settingsRepository: SettingsRepository,
    private val onRequestConfirmation: (PendingConfirmation) -> Unit,
    private val onVolumeUpdated: (List<VolumeReading>) -> Unit
) {

    @Volatile
    private var cancelled: Boolean = false

    fun resetCancellation() {
        cancelled = false
    }

    fun cancelOngoing() {
        cancelled = true
    }

    suspend fun dispatch(name: String, args: JSONObject): JSONObject {
        if (cancelled) {
            return errorJson("Action cancelled by user.")
        }

        return when (name) {
            "open_app" -> {
                val appName = args.optString("app_name", "").trim()
                if (appName.isEmpty()) return errorJson("Missing required argument: app_name.")
                if (appName.equals("settings", true)) {
                    toResultJson(phoneController.openSystemSettings())
                } else {
                    toResultJson(phoneController.openApp(appName))
                }
            }

            "open_url" -> {
                val url = args.optString("url", "").trim()
                if (url.isEmpty()) return errorJson("Missing required argument: url.")
                toResultJson(searchRouter.openUrlInBrowser(url))
            }

            "google_search" -> {
                val query = args.optString("query", "").trim()
                if (query.isEmpty()) return errorJson("Missing required argument: query.")
                toResultJson(searchRouter.openGoogleSearch(query))
            }

            "youtube_search" -> {
                val query = args.optString("query", "").trim()
                if (query.isEmpty()) return errorJson("Missing required argument: query.")
                toResultJson(searchRouter.openYouTubeSearch(query))
            }

            "web_search" -> {
                val query = args.optString("query", "").trim()
                if (query.isEmpty()) return errorJson("Missing required argument: query.")
                val settings = settingsRepository.currentSettings()
                val key = settingsRepository.secureVault.getSearchApiKey()
                val res = searchRouter.performWebSearch(query, settings.searchProvider, key)
                res.fold(
                    onSuccess = { sr ->
                        JSONObject().apply {
                            put("ok", true)
                            put("provider", sr.providerName)
                            put("opened_in_browser", sr.openedInBrowser)
                            if (sr.answerSummary != null) put("answer", sr.answerSummary)
                            val arr = JSONArray()
                            sr.results.forEach { item ->
                                arr.put(
                                    JSONObject().apply {
                                        put("title", item.title)
                                        put("url", item.url)
                                        put("snippet", item.snippet)
                                    }
                                )
                            }
                            put("results", arr)
                        }
                    },
                    onFailure = { errorJson(it.message ?: "Web search failed.") }
                )
            }

            "set_volume" -> {
                val action = args.optString("action", "").trim()
                if (action.isEmpty()) return errorJson("Missing required argument: action.")
                val streamStr = args.optString("stream", "media").trim()
                val stream = parseStream(streamStr)
                val pct = if (args.has("percentage")) args.optInt("percentage", -1) else null
                val res = phoneController.setVolume(stream, action, pct)
                onVolumeUpdated(phoneController.getAllVolumes())
                res.fold(
                    onSuccess = { reading ->
                        JSONObject().apply {
                            put("ok", true)
                            put("stream", reading.stream.label)
                            put("actual_percentage", reading.percentage)
                            put("actual_level", reading.currentLevel)
                            put("max_level", reading.maxLevel)
                            put("is_muted", reading.isMuted)
                            put("message", "${reading.stream.label} volume is now ${reading.percentage}% (${reading.currentLevel}/${reading.maxLevel}).")
                        }
                    },
                    onFailure = { errorJson(it.message ?: "Could not adjust volume.") }
                )
            }

            "get_volume" -> {
                val streamArg = args.optString("stream", "all").trim()
                val readings = if (streamArg.equals("all", true) || streamArg.isEmpty()) {
                    phoneController.getAllVolumes()
                } else {
                    listOf(phoneController.getVolume(parseStream(streamArg)))
                }
                onVolumeUpdated(phoneController.getAllVolumes())
                JSONObject().apply {
                    put("ok", true)
                    val arr = JSONArray()
                    readings.forEach { r ->
                        arr.put(
                            JSONObject().apply {
                                put("stream", r.stream.label)
                                put("percentage", r.percentage)
                                put("level", r.currentLevel)
                                put("max_level", r.maxLevel)
                                put("is_muted", r.isMuted)
                            }
                        )
                    }
                    put("volumes", arr)
                }
            }

            "set_flashlight" -> {
                if (!args.has("enabled")) return errorJson("Missing required argument: enabled.")
                val enabled = args.optBoolean("enabled", false)
                toResultJson(phoneController.setFlashlight(enabled))
            }

            "set_alarm" -> {
                if (!args.has("hour") || !args.has("minute")) {
                    return errorJson("Missing required arguments: hour and minute.")
                }
                val hour = args.optInt("hour", -1)
                val minute = args.optInt("minute", -1)
                if (hour !in 0..23 || minute !in 0..59) {
                    return errorJson("Invalid alarm time $hour:$minute.")
                }
                val label = args.optString("label", "JARVIS Alarm").takeIf { it.isNotBlank() }
                toResultJson(phoneController.setAlarm(hour, minute, label))
            }

            "set_timer" -> {
                val seconds = args.optInt("seconds", -1)
                if (seconds <= 0) return errorJson("Timer seconds must be greater than zero.")
                val label = args.optString("label", "JARVIS Timer").takeIf { it.isNotBlank() }
                toResultJson(phoneController.setTimer(seconds, label))
            }

            "media_control" -> {
                val command = args.optString("command", "").trim()
                if (command.isEmpty()) return errorJson("Missing required argument: command.")
                toResultJson(phoneController.controlMedia(command))
            }

            "call_contact" -> {
                val contactName = args.optString("contact_name", "").trim()
                if (contactName.isEmpty()) return errorJson("Missing required argument: contact_name.")
                val contactsRes = phoneController.findContacts(contactName)
                contactsRes.fold(
                    onSuccess = { list ->
                        val match = list.firstOrNull()
                            ?: return errorJson("No saved contact found matching \"$contactName\". I will not call unknown numbers automatically.")
                        onRequestConfirmation(
                            PendingConfirmation(
                                id = UUID.randomUUID().toString(),
                                title = "Confirm Phone Call",
                                message = "Call ${match.name} (${match.phoneNumber})?",
                                actionLabel = "Call Now",
                                onConfirm = {
                                    phoneController.placeConfirmedCall(match.phoneNumber)
                                        .getOrElse { it.message ?: "Call failed." }
                                },
                                onDeny = { "Call to ${match.name} cancelled." }
                            )
                        )
                        JSONObject().apply {
                            put("ok", true)
                            put("awaiting_user_confirmation", true)
                            put("contact_name", match.name)
                            put("phone_number", match.phoneNumber)
                            put("message", "Found ${match.name}. Prompted the user for confirmation before calling.")
                        }
                    },
                    onFailure = { errorJson(it.message ?: "Contact lookup failed.") }
                )
            }

            "inspect_screen" -> {
                val acc = JarvisAccessibilityService.instance
                    ?: return errorJson("Accessibility Service is not enabled. Enable JARVIS Accessibility in Settings > Phone Control to inspect the screen.")
                acc.inspectVisibleElements().fold(
                    onSuccess = { (pkg, elements) ->
                        JSONObject().apply {
                            put("ok", true)
                            put("package", pkg)
                            val arr = JSONArray()
                            elements.forEach { el ->
                                arr.put(
                                    JSONObject().apply {
                                        put("index", el.index)
                                        put("text", el.text)
                                        put("desc", el.contentDesc)
                                        put("class", el.className)
                                        put("clickable", el.clickable)
                                        put("editable", el.editable)
                                        put("cx", el.bounds.centerX())
                                        put("cy", el.bounds.centerY())
                                    }
                                )
                            }
                            put("elements", arr)
                        }
                    },
                    onFailure = { errorJson(it.message ?: "Screen inspection blocked or unavailable.") }
                )
            }

            "tap" -> {
                val acc = JarvisAccessibilityService.instance
                    ?: return errorJson("Accessibility Service is not enabled.")
                val target = args.optString("target", "").takeIf { it.isNotBlank() }
                val x = if (args.has("x")) args.optDouble("x").toFloat() else null
                val y = if (args.has("y")) args.optDouble("y").toFloat() else null
                toResultJson(acc.tapByTarget(target, x, y))
            }

            "type_text" -> {
                val acc = JarvisAccessibilityService.instance
                    ?: return errorJson("Accessibility Service is not enabled.")
                val text = args.optString("text", "")
                if (text.isEmpty()) return errorJson("Missing required argument: text.")
                val hint = args.optString("field_hint", "").takeIf { it.isNotBlank() }
                toResultJson(acc.typeTextIntoFocusedOrTarget(text, hint))
            }

            "scroll" -> {
                val acc = JarvisAccessibilityService.instance
                    ?: return errorJson("Accessibility Service is not enabled.")
                val direction = args.optString("direction", "down")
                toResultJson(acc.scrollDirection(direction))
            }

            "press_key" -> {
                val acc = JarvisAccessibilityService.instance
                    ?: return errorJson("Accessibility Service is not enabled.")
                val key = args.optString("key", "")
                if (key.isEmpty()) return errorJson("Missing required argument: key.")
                toResultJson(acc.pressSystemKey(key))
            }

            "wait" -> {
                val ms = args.optLong("milliseconds", 500L).coerceIn(200L, 3000L)
                delay(ms)
                JSONObject().apply {
                    put("ok", true)
                    put("waited_ms", ms)
                }
            }

            "set_voice" -> {
                var changed = mutableListOf<String>()
                val voiceName = args.optString("voice_name", "").trim()
                if (voiceName.isNotEmpty()) {
                    val voice = GeminiVoice.entries.firstOrNull {
                        it.voiceName.equals(voiceName, ignoreCase = true)
                    } ?: return errorJson("Unknown voice: $voiceName.")
                    settingsRepository.setGeminiVoice(voice)
                    changed.add("voice=${voice.voiceName}")
                }
                if (args.has("speech_rate")) {
                    val rate = args.optDouble("speech_rate", 1.0).toFloat().coerceIn(0.6f, 1.8f)
                    settingsRepository.setSpeechRate(rate)
                    changed.add("speech_rate=$rate")
                }
                if (changed.isEmpty()) {
                    return errorJson("Provide voice_name or speech_rate.")
                }
                JSONObject().apply {
                    put("ok", true)
                    put("message", "Updated ${changed.joinToString(", ")}.")
                }
            }

            "task_done" -> {
                val summary = args.optString("summary", "Done.")
                JSONObject().apply {
                    put("ok", true)
                    put("summary", summary)
                }
            }

            else -> errorJson("Unknown tool: $name")
        }
    }

    private fun parseStream(stream: String): AudioStreamType {
        return when (stream.lowercase()) {
            "alarm" -> AudioStreamType.ALARM
            "notification", "notifications" -> AudioStreamType.NOTIFICATION
            "ring", "ringtone" -> AudioStreamType.RINGTONE
            else -> AudioStreamType.MEDIA
        }
    }

    private fun toResultJson(result: Result<String>): JSONObject {
        return result.fold(
            onSuccess = { msg ->
                JSONObject().apply {
                    put("ok", true)
                    put("message", msg)
                }
            },
            onFailure = { err ->
                errorJson(err.message ?: "Tool execution failed.")
            }
        )
    }

    private fun errorJson(message: String): JSONObject {
        return JSONObject().apply {
            put("ok", false)
            put("error", message)
        }
    }
}
