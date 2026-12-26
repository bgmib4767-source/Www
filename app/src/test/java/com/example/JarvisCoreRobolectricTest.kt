package com.example

import android.content.Context
import android.media.AudioManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.jarvis.assistant.JarvisContainer
import com.jarvis.assistant.audio.JarvisTtsEngine
import com.jarvis.assistant.data.AssistantLanguage
import com.jarvis.assistant.data.SearchApiProvider
import com.jarvis.assistant.search.SearchRouter
import com.jarvis.assistant.security.SecretCipher
import com.jarvis.assistant.security.SecureVault
import com.jarvis.assistant.tools.AudioStreamType
import com.jarvis.assistant.tools.JarvisToolRegistry
import com.jarvis.assistant.tools.PhoneController
import com.jarvis.assistant.tools.ToolDispatcher
import com.jarvis.assistant.wake.WakeWordEngine
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JarvisCoreRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `home screen renders orb and navigates to settings`() {
        composeRule.mainClock.autoAdvance = false
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.onNodeWithTag("jarvis_orb").assertIsDisplayed()
        composeRule.onNodeWithTag("mic_action_button").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_button").performClick()
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.onNodeWithText("AI Provider").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_back_button").performClick()
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.onNodeWithTag("jarvis_orb").assertIsDisplayed()
    }

    @Test
    fun `volume control sets exact percentage and verifies readback`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(10)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (max * 0.2f).toInt(), 0)

        val phoneController = PhoneController(context)
        val container = JarvisContainer.get(context)
        var latestPct = -1
        val dispatcher = ToolDispatcher(
            phoneController = phoneController,
            searchRouter = container.searchRouter,
            settingsRepository = container.settingsRepository,
            onRequestConfirmation = {},
            onVolumeUpdated = { readings ->
                latestPct = readings.first { it.stream == AudioStreamType.MEDIA }.percentage
            }
        )

        val setRes = dispatcher.dispatch(
            "set_volume",
            JSONObject().put("action", "set").put("stream", "media").put("percentage", 50)
        )
        assertTrue(setRes.getBoolean("ok"))
        assertTrue(latestPct in 45..55)

        val incRes = dispatcher.dispatch(
            "set_volume",
            JSONObject().put("action", "increase").put("stream", "media")
        )
        assertTrue(incRes.getBoolean("ok"))
        assertTrue(incRes.getInt("actual_percentage") > latestPct - 1)
    }

    @Test
    fun `wake word matcher ignores unrelated phrases and matches exact wake phrases`() {
        assertEquals("Hey Jarvis", WakeWordEngine.matchWakePhrase("hey jarvis"))
        assertEquals("OK Jarvis", WakeWordEngine.matchWakePhrase("ok jarvis"))
        assertEquals("Jarvis", WakeWordEngine.matchWakePhrase("jarvis"))
        assertNull(WakeWordEngine.matchWakePhrase("hey"))
        assertNull(WakeWordEngine.matchWakePhrase("jarvis something else"))
        assertNull(WakeWordEngine.matchWakePhrase(""))
    }

    @Test
    fun `language detector identifies english telugu and hindi`() {
        assertEquals(AssistantLanguage.TELUGU, JarvisTtsEngine.detectLanguage("నమస్కారం జార్విస్"))
        assertEquals(AssistantLanguage.HINDI, JarvisTtsEngine.detectLanguage("नमस्ते जार्विस"))
        assertEquals(AssistantLanguage.ENGLISH, JarvisTtsEngine.detectLanguage("Hello Jarvis"))
    }

    @Test
    fun `secure vault encrypts and masks api keys`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeCipher = object : SecretCipher {
            override fun encrypt(plainText: String): String = "ENC:$plainText"
            override fun decrypt(cipherTextBase64: String): String =
                cipherTextBase64.removePrefix("ENC:")
        }
        val vault = SecureVault(context, fakeCipher)
        vault.saveOpenRouterApiKey("sk-or-v1-test12345678")
        assertEquals("sk-or-v1-test12345678", vault.getOpenRouterApiKey())
        assertEquals("sk-o••••5678", SecureVault.maskKey("sk-or-v1-test12345678"))
        vault.clearOpenRouterApiKey()
        assertEquals("", vault.getOpenRouterApiKey())
    }

    @Test
    fun `all 20 tools registered and unsafe urls rejected`() {
        assertEquals(20, JarvisToolRegistry.tools.size)
        assertEquals("https://example.com", SearchRouter.normalizeSafeUrl("example.com"))
        val unsafe = runCatching { SearchRouter.normalizeSafeUrl("javascript:alert(1)") }
        assertFalse(unsafe.isSuccess)
        assertEquals(SearchApiProvider.entries.size, 3)
    }
}
