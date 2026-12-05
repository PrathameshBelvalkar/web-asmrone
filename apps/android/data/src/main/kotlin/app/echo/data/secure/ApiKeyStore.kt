package app.echo.data.secure

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import app.echo.data.model.AssistantProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The user's Ask Nekohub API keys (S.16–S.18), one per provider. Kept apart from the settings DataStore and
 * encrypted, because they are the user's credentials: never log one or put one in an error message.
 */
interface ApiKeyStore {
    val keys: Flow<Map<AssistantProvider, String>>
    suspend fun set(provider: AssistantProvider, key: String)
    suspend fun remove(provider: AssistantProvider)
    /** S.7 Clear all data. */
    suspend fun clear()
}

/** "gsk_••••••••7f3Q": the first and last four characters, for S.18 and the S.17 field. */
fun maskApiKey(key: String): String =
    if (key.length <= 8) "•".repeat(key.length) else key.take(4) + "•".repeat(8) + key.takeLast(4)

/** Turns a key into stored text and back. [decrypt] returns null for text it can't read (a lost Keystore key). */
interface SecretCipher {
    fun encrypt(plain: String): String
    fun decrypt(stored: String): String?
}

/** AES-256-GCM with a key that never leaves the Android Keystore. Stored as base64(iv ‖ ciphertext). */
class AndroidKeystoreCipher(private val alias: String = "echo.assistant.apiKeys") : SecretCipher {
    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String? = runCatching {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
    }.getOrNull()

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** Keys encrypted by [cipher] in their own DataStore file (`ai_secrets`). */
class DataStoreApiKeyStore(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher,
) : ApiKeyStore {
    private fun keyOf(p: AssistantProvider) = stringPreferencesKey("apiKey.${p.name}")

    override val keys: Flow<Map<AssistantProvider, String>> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { prefs ->
            AssistantProvider.entries.mapNotNull { p -> prefs[keyOf(p)]?.let(cipher::decrypt)?.let { p to it } }.toMap()
        }
        .distinctUntilChanged()

    override suspend fun set(provider: AssistantProvider, key: String) {
        val stored = cipher.encrypt(key.trim())
        store.edit { it[keyOf(provider)] = stored }
    }

    override suspend fun remove(provider: AssistantProvider) {
        store.edit { it.remove(keyOf(provider)) }
    }

    override suspend fun clear() {
        store.edit { it.clear() }
    }
}

/** Keys in memory, for tests and previews. */
class MemoryApiKeyStore(initial: Map<AssistantProvider, String> = emptyMap()) : ApiKeyStore {
    private val state = MutableStateFlow(initial)
    override val keys: Flow<Map<AssistantProvider, String>> = state
    override suspend fun set(provider: AssistantProvider, key: String) { state.value = state.value + (provider to key.trim()) }
    override suspend fun remove(provider: AssistantProvider) { state.value = state.value - provider }
    override suspend fun clear() { state.value = emptyMap() }
}
