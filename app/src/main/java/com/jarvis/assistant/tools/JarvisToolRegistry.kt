package com.jarvis.assistant.tools

import org.json.JSONArray
import org.json.JSONObject

object JarvisToolRegistry {

    data class ToolSpec(
        val name: String,
        val description: String,
        val parametersSchema: JSONObject
    )

    val tools: List<ToolSpec> = listOf(
        spec(
            name = "open_app",
            description = "Open an installed Android application by its display name or package name.",
            props = mapOf("app_name" to prop("string", "Name of the app to open, e.g. YouTube, Settings, WhatsApp")),
            required = listOf("app_name")
        ),
        spec(
            name = "open_url",
            description = "Open a safe web URL in the Android browser.",
            props = mapOf("url" to prop("string", "Full https URL or domain to open")),
            required = listOf("url")
        ),
        spec(
            name = "google_search",
            description = "Open Google Search in the browser for a query.",
            props = mapOf("query" to prop("string", "Search query")),
            required = listOf("query")
        ),
        spec(
            name = "youtube_search",
            description = "Open YouTube search results for a query.",
            props = mapOf("query" to prop("string", "Video or topic to search on YouTube")),
            required = listOf("query")
        ),
        spec(
            name = "web_search",
            description = "Run a live web search using configured Search API (Tavily or Brave) or fall back to Google Search.",
            props = mapOf("query" to prop("string", "Web search query")),
            required = listOf("query")
        ),
        spec(
            name = "set_volume",
            description = "Control Android device volume. Supports media, alarm, notification, and ringtone streams, and returns the verified actual device volume.",
            props = mapOf(
                "action" to enumProp("Volume action to perform", listOf("increase", "decrease", "set", "mute", "unmute", "max")),
                "stream" to enumProp("Target audio stream", listOf("media", "alarm", "notification", "ringtone")),
                "percentage" to prop("integer", "Target percentage 0..100 when action is 'set'")
            ),
            required = listOf("action")
        ),
        spec(
            name = "get_volume",
            description = "Read the actual current Android device volume for media, alarm, notification, and ringtone streams.",
            props = mapOf(
                "stream" to enumProp("Optional audio stream to inspect", listOf("media", "alarm", "notification", "ringtone", "all"))
            ),
            required = emptyList()
        ),
        spec(
            name = "set_flashlight",
            description = "Turn the device camera flashlight ON or OFF.",
            props = mapOf("enabled" to prop("boolean", "true to turn flashlight on, false to turn off")),
            required = listOf("enabled")
        ),
        spec(
            name = "set_alarm",
            description = "Create an Android alarm at a specific 24-hour time.",
            props = mapOf(
                "hour" to prop("integer", "Hour 0-23"),
                "minute" to prop("integer", "Minute 0-59"),
                "label" to prop("string", "Optional alarm label")
            ),
            required = listOf("hour", "minute")
        ),
        spec(
            name = "set_timer",
            description = "Start a countdown timer in seconds.",
            props = mapOf(
                "seconds" to prop("integer", "Duration in seconds"),
                "label" to prop("string", "Optional timer label")
            ),
            required = listOf("seconds")
        ),
        spec(
            name = "media_control",
            description = "Control currently playing media playback.",
            props = mapOf(
                "command" to enumProp("Media transport action", listOf("play", "pause", "toggle", "next", "previous", "stop"))
            ),
            required = listOf("command")
        ),
        spec(
            name = "call_contact",
            description = "Look up a contact by name or dial a known contact after explicit user confirmation.",
            props = mapOf(
                "contact_name" to prop("string", "Name of the saved contact to look up and call")
            ),
            required = listOf("contact_name")
        ),
        spec(
            name = "inspect_screen",
            description = "Inspect visible non-sensitive UI elements on the current screen (requires Accessibility permission; never works on banking/payment/password apps).",
            props = emptyMap(),
            required = emptyList()
        ),
        spec(
            name = "tap",
            description = "Tap a verified UI element by label or screen coordinates.",
            props = mapOf(
                "target" to prop("string", "Visible text or content description of element to tap"),
                "x" to prop("number", "Optional X coordinate"),
                "y" to prop("number", "Optional Y coordinate")
            ),
            required = emptyList()
        ),
        spec(
            name = "type_text",
            description = "Type text into a permitted non-password input field.",
            props = mapOf(
                "text" to prop("string", "Text to type"),
                "field_hint" to prop("string", "Optional field hint or label")
            ),
            required = listOf("text")
        ),
        spec(
            name = "scroll",
            description = "Scroll the active screen up or down.",
            props = mapOf(
                "direction" to enumProp("Scroll direction", listOf("down", "up"))
            ),
            required = listOf("direction")
        ),
        spec(
            name = "press_key",
            description = "Press a system navigation key such as back, home, or recents.",
            props = mapOf(
                "key" to enumProp("System key", listOf("back", "home", "recents", "notifications"))
            ),
            required = listOf("key")
        ),
        spec(
            name = "wait",
            description = "Wait briefly for UI changes to settle (between 200 and 3000 ms).",
            props = mapOf("milliseconds" to prop("integer", "Wait duration in milliseconds")),
            required = listOf("milliseconds")
        ),
        spec(
            name = "set_voice",
            description = "Change JARVIS voice persona or speech rate.",
            props = mapOf(
                "voice_name" to enumProp("Gemini voice name", listOf("Kore", "Aoede", "Charon", "Fenrir", "Puck", "Leda", "Orus", "Zephyr")),
                "speech_rate" to prop("number", "Speech rate from 0.6 to 1.8")
            ),
            required = emptyList()
        ),
        spec(
            name = "task_done",
            description = "Report completion of a multi-step device or search task with a concise verified summary.",
            props = mapOf("summary" to prop("string", "Concise factual summary of verified results")),
            required = listOf("summary")
        )
    )

    fun toGeminiToolsArray(): JSONArray {
        val declarations = JSONArray()
        tools.forEach { spec ->
            declarations.put(
                JSONObject().apply {
                    put("name", spec.name)
                    put("description", spec.description)
                    put("parameters", spec.parametersSchema)
                }
            )
        }
        return JSONArray().put(
            JSONObject().put("functionDeclarations", declarations)
        )
    }

    fun toOpenRouterToolsArray(): JSONArray {
        val arr = JSONArray()
        tools.forEach { spec ->
            arr.put(
                JSONObject().apply {
                    put("type", "function")
                    put(
                        "function",
                        JSONObject().apply {
                            put("name", spec.name)
                            put("description", spec.description)
                            put("parameters", spec.parametersSchema)
                        }
                    )
                }
            )
        }
        return arr
    }

    private fun spec(
        name: String,
        description: String,
        props: Map<String, JSONObject>,
        required: List<String>
    ): ToolSpec {
        val propsObj = JSONObject()
        props.forEach { (k, v) -> propsObj.put(k, v) }
        val schema = JSONObject().apply {
            put("type", "object")
            put("properties", propsObj)
            if (required.isNotEmpty()) {
                put("required", JSONArray(required))
            }
        }
        return ToolSpec(name = name, description = description, parametersSchema = schema)
    }

    private fun prop(type: String, description: String): JSONObject =
        JSONObject().apply {
            put("type", type)
            put("description", description)
        }

    private fun enumProp(description: String, values: List<String>): JSONObject =
        JSONObject().apply {
            put("type", "string")
            put("description", description)
            put("enum", JSONArray(values))
        }
}
