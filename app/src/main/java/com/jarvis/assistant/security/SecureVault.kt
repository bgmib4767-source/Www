package com.jarvis.assistant.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.secureVaultDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "jarvis_secure_vault"
)

interface SecretCipher {
    fun encrypt(plainText: String): String
    fun decrypt(cipherTextBase64: String): String
}

class AndroidKeystoreCipher(
    private val keyAlias: String = "jarvis_vault_master_key_v1"
) : SecretCipher {

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) {
            return existing.secretKey
        }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    override fun decrypt(cipherTextBase64: String): String {
        val combined = Base64.decode(cipherTextBase64, Base64.NO_WRAP)
        if (combined.size < 2) return ""
        val ivLength = combined[0].toInt() and 0xFF
        if (combined.size <= 1 + ivLength) return ""
        val iv = combined.copyOfRange(1, 1 + ivLength)
        val encrypted = combined.copyOfRange(1 + ivLength, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val decrypted = cipher.doFinal(encrypted)
        return String(decrypted, StandardCharsets.UTF_8)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

class SecureVault(
    private val context: Context,
    private val cipher: SecretCipher = AndroidKeystoreCipher()
) {
    private val keyGemini = stringPreferencesKey("enc_gemini_api_key")
    private val keyOpenRouter = stringPreferencesKey("enc_openrouter_api_key")
    private val keySearch = stringPreferencesKey("enc_search_api_key")

    suspend fun saveGeminiApiKey(rawKey: String) {
        saveEncrypted(keyGemini, rawKey.trim())
    }

    suspend fun getGeminiApiKey(): String {
        return readDecrypted(keyGemini)
    }

    suspend fun clearGeminiApiKey() {
        context.secureVaultDataStore.edit { it.remove(keyGemini) }
    }

    suspend fun saveOpenRouterApiKey(rawKey: String) {
        saveEncrypted(keyOpenRouter, rawKey.trim())
    }

    suspend fun getOpenRouterApiKey(): String {
        return readDecrypted(keyOpenRouter)
    }

    suspend fun clearOpenRouterApiKey() {
        context.secureVaultDataStore.edit { it.remove(keyOpenRouter) }
    }

    suspend fun saveSearchApiKey(rawKey: String) {
        saveEncrypted(keySearch, rawKey.trim())
    }

    suspend fun getSearchApiKey(): String {
        return readDecrypted(keySearch)
    }

    suspend fun clearSearchApiKey() {
        context.secureVaultDataStore.edit { it.remove(keySearch) }
    }

    fun observeKeyStatus(): Flow<VaultKeyStatus> {
        return context.secureVaultDataStore.data.map { prefs ->
            val g = decryptSafe(prefs[keyGemini])
            val o = decryptSafe(prefs[keyOpenRouter])
            val s = decryptSafe(prefs[keySearch])
            VaultKeyStatus(
                hasGeminiKey = g.isNotBlank(),
                hasOpenRouterKey = o.isNotBlank(),
                hasSearchKey = s.isNotBlank(),
                geminiPreview = maskKey(g),
                openRouterPreview = maskKey(o),
                searchPreview = maskKey(s)
            )
        }
    }

    private suspend fun saveEncrypted(prefKey: Preferences.Key<String>, plainText: String) {
        if (plainText.isBlank()) {
            context.secureVaultDataStore.edit { it.remove(prefKey) }
            return
        }
        val encrypted = cipher.encrypt(plainText)
        context.secureVaultDataStore.edit { prefs ->
            prefs[prefKey] = encrypted
        }
    }

    private suspend fun readDecrypted(prefKey: Preferences.Key<String>): String {
        val prefs = context.secureVaultDataStore.data.first()
        return decryptSafe(prefs[prefKey])
    }

    private fun decryptSafe(encoded: String?): String {
        if (encoded.isNullOrBlank()) return ""
        return runCatching { cipher.decrypt(encoded) }.getOrDefault("")
    }

    companion object {
        fun maskKey(key: String): String {
            if (key.isBlank()) return ""
            if (key.length <= 8) return "••••"
            return "${key.take(4)}••••${key.takeLast(4)}"
        }
    }
}

data class VaultKeyStatus(
    val hasGeminiKey: Boolean = false,
    val hasOpenRouterKey: Boolean = false,
    val hasSearchKey: Boolean = false,
    val geminiPreview: String = "",
    val openRouterPreview: String = "",
    val searchPreview: String = ""
)
