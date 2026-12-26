package com.jarvis.assistant.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.jarvis.assistant.security.SecureVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "jarvis_preferences"
)

class SettingsRepository(
    private val context: Context,
    val secureVault: SecureVault
) {
    private object Keys {
        val AI_PROVIDER = stringPreferencesKey("ai_provider")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val OPENROUTER_MODEL = stringPreferencesKey("openrouter_model")
        val GEMINI_VOICE = stringPreferencesKey("gemini_voice")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val SPEECH_PITCH = floatPreferencesKey("speech_pitch")
        val LANGUAGE = stringPreferencesKey("language")
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val WAKE_PHRASE = stringPreferencesKey("wake_phrase")
        val SCREEN_OFF_WAKE = booleanPreferencesKey("screen_off_wake")
        val SEARCH_PROVIDER = stringPreferencesKey("search_provider")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val CONFIRM_BEFORE_CALL = booleanPreferencesKey("confirm_before_call")
        val ALLOW_ACCESSIBILITY = booleanPreferencesKey("allow_accessibility")
    }

    val settingsFlow: Flow<JarvisSettings> = combine(
        context.settingsDataStore.data,
        secureVault.observeKeyStatus()
    ) { prefs, vaultStatus ->
        JarvisSettings(
            aiProvider = prefs[Keys.AI_PROVIDER]
                ?.let { runCatching { AiProvider.valueOf(it) }.getOrNull() }
                ?: AiProvider.GEMINI,
            geminiModel = prefs[Keys.GEMINI_MODEL]?.takeIf { it.isNotBlank() }
                ?: JarvisSettings.DEFAULT_GEMINI_LIVE_MODEL,
            openRouterModel = prefs[Keys.OPENROUTER_MODEL]?.takeIf { it.isNotBlank() }
                ?: JarvisSettings.DEFAULT_OPENROUTER_MODEL,
            geminiVoice = prefs[Keys.GEMINI_VOICE]
                ?.let { runCatching { GeminiVoice.valueOf(it) }.getOrNull() }
                ?: GeminiVoice.KORE,
            speechRate = (prefs[Keys.SPEECH_RATE] ?: 1.0f).coerceIn(0.6f, 1.8f),
            speechPitch = (prefs[Keys.SPEECH_PITCH] ?: 1.05f).coerceIn(0.7f, 1.4f),
            language = prefs[Keys.LANGUAGE]
                ?.let { runCatching { AssistantLanguage.valueOf(it) }.getOrNull() }
                ?: AssistantLanguage.AUTO,
            wakeWordEnabled = prefs[Keys.WAKE_WORD_ENABLED] ?: false,
            wakePhrase = prefs[Keys.WAKE_PHRASE]?.takeIf { it.isNotBlank() } ?: "Hey Jarvis",
            screenOffWakeWordEnabled = prefs[Keys.SCREEN_OFF_WAKE] ?: true,
            searchProvider = prefs[Keys.SEARCH_PROVIDER]
                ?.let { runCatching { SearchApiProvider.valueOf(it) }.getOrNull() }
                ?: SearchApiProvider.NONE_FALLBACK,
            themeMode = prefs[Keys.THEME_MODE]
                ?.let { runCatching { JarvisThemeMode.valueOf(it) }.getOrNull() }
                ?: JarvisThemeMode.PURE_OBSIDIAN,
            confirmBeforeCall = prefs[Keys.CONFIRM_BEFORE_CALL] ?: true,
            allowAccessibilityControl = prefs[Keys.ALLOW_ACCESSIBILITY] ?: false,
            hasGeminiKey = vaultStatus.hasGeminiKey,
            hasOpenRouterKey = vaultStatus.hasOpenRouterKey,
            hasSearchKey = vaultStatus.hasSearchKey,
            geminiKeyPreview = vaultStatus.geminiPreview,
            openRouterKeyPreview = vaultStatus.openRouterPreview,
            searchKeyPreview = vaultStatus.searchPreview
        )
    }

    suspend fun currentSettings(): JarvisSettings = settingsFlow.first()

    suspend fun setAiProvider(provider: AiProvider) {
        context.settingsDataStore.edit { it[Keys.AI_PROVIDER] = provider.name }
    }

    suspend fun setGeminiModel(model: String) {
        val cleaned = model.trim().ifBlank { JarvisSettings.DEFAULT_GEMINI_LIVE_MODEL }
        val normalized = if (cleaned.startsWith("models/")) cleaned else "models/$cleaned"
        context.settingsDataStore.edit { it[Keys.GEMINI_MODEL] = normalized }
    }

    suspend fun setOpenRouterModel(model: String) {
        val cleaned = model.trim().ifBlank { JarvisSettings.DEFAULT_OPENROUTER_MODEL }
        context.settingsDataStore.edit { it[Keys.OPENROUTER_MODEL] = cleaned }
    }

    suspend fun setGeminiVoice(voice: GeminiVoice) {
        context.settingsDataStore.edit { it[Keys.GEMINI_VOICE] = voice.name }
    }

    suspend fun setSpeechRate(rate: Float) {
        context.settingsDataStore.edit { it[Keys.SPEECH_RATE] = rate.coerceIn(0.6f, 1.8f) }
    }

    suspend fun setSpeechPitch(pitch: Float) {
        context.settingsDataStore.edit { it[Keys.SPEECH_PITCH] = pitch.coerceIn(0.7f, 1.4f) }
    }

    suspend fun setLanguage(language: AssistantLanguage) {
        context.settingsDataStore.edit { it[Keys.LANGUAGE] = language.name }
    }

    suspend fun setWakeWordEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.WAKE_WORD_ENABLED] = enabled }
    }

    suspend fun setWakePhrase(phrase: String) {
        context.settingsDataStore.edit { it[Keys.WAKE_PHRASE] = phrase }
    }

    suspend fun setScreenOffWakeWordEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SCREEN_OFF_WAKE] = enabled }
    }

    suspend fun setSearchProvider(provider: SearchApiProvider) {
        context.settingsDataStore.edit { it[Keys.SEARCH_PROVIDER] = provider.name }
    }

    suspend fun setThemeMode(mode: JarvisThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setConfirmBeforeCall(confirm: Boolean) {
        context.settingsDataStore.edit { it[Keys.CONFIRM_BEFORE_CALL] = confirm }
    }

    suspend fun setAllowAccessibilityControl(allow: Boolean) {
        context.settingsDataStore.edit { it[Keys.ALLOW_ACCESSIBILITY] = allow }
    }
}
