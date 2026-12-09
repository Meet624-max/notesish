package dev.notes.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.notes.ai.ApiKeyStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API keys are encrypted with a non-exportable AES-256-GCM key held in the Android Keystore.
 * SharedPreferences only ever contains ciphertext. Nothing is bundled in the APK, and the app
 * does not back itself up (allowBackup=false), so keys do not leave the device.
 */
class SecureKeyStore(context: Context) : ApiKeyStore {
    private val sp = context.getSharedPreferences("secure_keys", Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun get(providerId: String): String? {
        val stored = sp.getString("key.$providerId", null) ?: return null
        return try {
            val (ivB64, ctB64) = stored.split(':', limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            // Keystore keys can be invalidated (e.g. after a restore); forget the unreadable value.
            sp.edit().remove("key.$providerId").apply()
            null
        }
    }

    override fun set(providerId: String, key: String?) {
        if (key.isNullOrBlank()) {
            sp.edit().remove("key.$providerId").apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = cipher.doFinal(key.trim().toByteArray(Charsets.UTF_8))
        val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
        sp.edit().putString("key.$providerId", packed).apply()
    }

    fun hasKey(providerId: String) = sp.contains("key.$providerId")

    private companion object { const val ALIAS = "notes_developer_api_keys" }
}
