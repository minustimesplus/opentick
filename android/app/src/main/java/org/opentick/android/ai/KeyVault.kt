package org.opentick.android.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the user's Gemini key, encrypted with a key that never leaves the Android
 * Keystore. If the keystore doesn't work, the Gemini key is only kept in memory.
 */
class KeyVault(context: Context) {
    private val sp = context.getSharedPreferences("opentick_keys", Context.MODE_PRIVATE)
    @Volatile private var memory: String? = null

    /** False when the key could not be stored and is gone once the app closes. */
    @Volatile var persistent = true
        private set

    fun read(): String = memory ?: load().also { memory = it }

    fun write(value: String) {
        memory = value
        persistent = runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, secret()) }
            val data = cipher.iv + cipher.doFinal(value.toByteArray())
            sp.edit().putString(ENTRY, Base64.getEncoder().encodeToString(data)).apply()
        }.onFailure { sp.edit().remove(ENTRY).apply() }.isSuccess
    }

    fun clear() {
        memory = ""
        persistent = true
        sp.edit().remove(ENTRY).apply()
        runCatching { store().deleteEntry(ALIAS) }
    }

    // Unreadable means it was saved under a key Android has since dropped: ask for it again.
    private fun load(): String {
        val stored = sp.getString(ENTRY, null) ?: return ""
        return runCatching {
            val data = Base64.getDecoder().decode(stored)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, data, 0, IV_BYTES)) }
            String(cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES))
        }.getOrDefault("")
    }

    private fun store() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun secret(): SecretKey {
        (store().getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "opentick_gemini"
        const val ENTRY = "gemini"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
