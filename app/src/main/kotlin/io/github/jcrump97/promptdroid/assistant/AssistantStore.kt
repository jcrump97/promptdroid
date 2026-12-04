package io.github.jcrump97.promptdroid.assistant

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.github.jcrump97.promptdroid.engine.assistant.AssistantSettings
import io.github.jcrump97.promptdroid.engine.assistant.SavedKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The assistant's settings and API key, in their own private preferences file: never in `library.json`,
 * so backups and CSV exports can't carry them (documentation/ASSISTANT.md §6).
 *
 * The key is encrypted with an AES-GCM key that lives in the Android Keystore and never leaves it. A key that can
 * never be decrypted again (the Keystore entry was removed or invalidated) is dropped; a passing Keystore failure
 * only makes this request go without it ([SavedKey.isLost]).
 */
object AssistantStore {
    private const val PREFS = "assistant"
    private const val SETTINGS = "settings"
    private const val KEY_IV = "key.iv"
    private const val KEY_DATA = "key.data"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "promptdroid.assistant.apikey"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var prefs: SharedPreferences

    private val _settings = MutableStateFlow(AssistantSettings())

    /** Off until the user turns it on and agrees; unreadable settings read as off. */
    val settings: StateFlow<AssistantSettings> = _settings.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _settings.value = prefs.getString(SETTINGS, null)
            ?.let { runCatching { json.decodeFromString(AssistantSettings.serializer(), it) }.getOrNull() }
            ?: AssistantSettings()
    }

    @Synchronized
    fun update(change: (AssistantSettings) -> AssistantSettings) {
        val next = change(_settings.value)
        if (next == _settings.value) return
        _settings.value = next
        prefs.edit().putString(SETTINGS, json.encodeToString(AssistantSettings.serializer(), next)).apply()
    }

    /** True when a key is saved. Doesn't decrypt it. */
    fun hasApiKey(): Boolean = prefs.contains(KEY_DATA)

    /**
     * The saved key, or null when none is saved or it was lost for good. Throws an [AssistantException] when it
     * can't be read just now, so the request stops instead of going out without it. Call off the main thread:
     * the Keystore can be slow.
     */
    @Synchronized
    fun apiKey(): String? {
        val iv = prefs.getString(KEY_IV, null) ?: return null
        val data = prefs.getString(KEY_DATA, null) ?: return null
        return try {
            val key = existingKey()
            if (key == null) {
                // The Keystore key is gone, so the saved key can never be read: ask for it again.
                clearApiKey()
                return null
            }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            // Lost for good (invalidated, or the data doesn't decrypt): drop it. Otherwise keep it and stop here.
            val failure = SavedKey.readFailure(e) ?: run {
                clearApiKey()
                return null
            }
            throw failure
        }
    }

    /** Saves [key] encrypted; a blank key removes the saved one. Call off the main thread. */
    @Synchronized
    fun setApiKey(key: String?) {
        val trimmed = key?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            clearApiKey()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: newKey())
        val data = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_DATA, Base64.encodeToString(data, Base64.NO_WRAP))
            .apply()
    }

    @Synchronized
    fun clearApiKey() {
        prefs.edit().remove(KEY_IV).remove(KEY_DATA).apply()
    }

    private fun existingKey(): SecretKey? =
        KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(ALIAS, null) as? SecretKey

    private fun newKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
