package com.jarvis.assistant.data

enum class AiProvider(val displayName: String, val subtitle: String) {
    GEMINI("Google Gemini Live", "Real-time bidirectional WebSocket audio"),
    OPENROUTER("OpenRouter", "Streaming SSE chat with SpeechRecognizer + TTS")
}

enum class GeminiVoice(
    val voiceName: String,
    val displayName: String,
    val characterNote: String
) {
    KORE("Kore", "Kore (Default)", "Clear, confident female voice"),
    AOEDE("Aoede", "Aoede", "Warm, expressive female voice"),
    LEDA("Leda", "Leda", "Calm, composed female voice"),
    ZEPHYR("Zephyr", "Zephyr", "Bright, energetic female voice"),
    CHARON("Charon", "Charon", "Grounded, informative voice"),
    FENRIR("Fenrir", "Fenrir", "Crisp, direct voice"),
    PUCK("Puck", "Puck", "Upbeat, conversational voice"),
    ORUS("Orus", "Orus", "Firm, steady voice")
}

enum class AssistantLanguage(
    val code: String,
    val displayName: String,
    val bcp47: String
) {
    AUTO("auto", "Auto-Detect (EN / TE / HI)", "en-US"),
    ENGLISH("en", "English", "en-US"),
    TELUGU("te", "తెలుగు (Telugu)", "te-IN"),
    HINDI("hi", "हिन्दी (Hindi)", "hi-IN")
}

enum class SearchApiProvider(val displayName: String) {
    NONE_FALLBACK("Google Search Fallback (No API Key)"),
    TAVILY("Tavily AI Search API"),
    BRAVE("Brave Web Search API")
}

enum class JarvisThemeMode(val displayName: String) {
    PURE_OBSIDIAN("Pure Black Monochrome"),
    TITANIUM_SLATE("Titanium Dark Gray"),
    HIGH_CONTRAST_MONO("High-Contrast White")
}

enum class OrbState(val label: String) {
    STANDBY("STANDBY"),
    LISTENING("LISTENING"),
    THINKING("THINKING"),
    SPEAKING("SPEAKING"),
    ERROR("ERROR")
}

enum class ConnectionStatus(val label: String) {
    DISCONNECTED("Disconnected"),
    CONNECTING("Connecting..."),
    CONNECTED("Connected"),
    ERROR("Connection Error")
}

data class PendingConfirmation(
    val id: String,
    val title: String,
    val message: String,
    val actionLabel: String,
    val onConfirm: suspend () -> String,
    val onDeny: suspend () -> String
)

data class JarvisSettings(
    val aiProvider: AiProvider = AiProvider.GEMINI,
    val geminiModel: String = DEFAULT_GEMINI_LIVE_MODEL,
    val openRouterModel: String = DEFAULT_OPENROUTER_MODEL,
    val geminiVoice: GeminiVoice = GeminiVoice.KORE,
    val speechRate: Float = 1.0f,
    val speechPitch: Float = 1.05f,
    val language: AssistantLanguage = AssistantLanguage.AUTO,
    val wakeWordEnabled: Boolean = false,
    val wakePhrase: String = "Hey Jarvis",
    val screenOffWakeWordEnabled: Boolean = true,
    val searchProvider: SearchApiProvider = SearchApiProvider.NONE_FALLBACK,
    val themeMode: JarvisThemeMode = JarvisThemeMode.PURE_OBSIDIAN,
    val confirmBeforeCall: Boolean = true,
    val allowAccessibilityControl: Boolean = false,
    val hasGeminiKey: Boolean = false,
    val hasOpenRouterKey: Boolean = false,
    val hasSearchKey: Boolean = false,
    val geminiKeyPreview: String = "",
    val openRouterKeyPreview: String = "",
    val searchKeyPreview: String = ""
) {
    companion object {
        const val DEFAULT_GEMINI_LIVE_MODEL = "models/gemini-2.5-flash-native-audio-preview-12-2025"
        const val DEFAULT_OPENROUTER_MODEL = "openai/gpt-4o-mini"

        val GEMINI_LIVE_MODEL_PRESETS = listOf(
            "models/gemini-2.5-flash-native-audio-preview-12-2025",
            "models/gemini-live-2.5-flash-preview",
            "models/gemini-2.0-flash-live-001",
            "models/gemini-live-1"
        )

        val OPENROUTER_MODEL_PRESETS = listOf(
            "openai/gpt-4o-mini",
            "google/gemini-2.5-flash",
            "anthropic/claude-3.5-sonnet",
            "meta-llama/llama-3.3-70b-instruct",
            "deepseek/deepseek-chat"
        )

        val WAKE_PHRASE_OPTIONS = listOf(
            "Hey Jarvis",
            "OK Jarvis",
            "Jarvis"
        )
    }
}

data class SearchResultItem(
    val title: String,
    val url: String,
    val snippet: String
)

data class SearchResponse(
    val query: String,
    val providerName: String,
    val answerSummary: String?,
    val results: List<SearchResultItem>,
    val openedInBrowser: Boolean = false
)
