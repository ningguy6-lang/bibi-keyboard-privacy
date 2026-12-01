package com.brycewg.asrkb.store

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object AndroidCredentialKey {
    private const val ALIAS = "asrkb.credentials.v1"
    private var handle: SecretKey? = null

    @Synchronized
    fun get(create: Boolean): SecretKey {
        handle?.let { return it }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(ALIAS, null) as? SecretKey
        val key = existing ?: if (create) {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(
                        ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
                generateKey()
            }
        } else {
            throw GeneralSecurityException("Credential key unavailable")
        }
        handle = key
        return key
    }
}

internal class CredentialStore(
    private val prefs: SharedPreferences,
    private val key: (create: Boolean) -> SecretKey,
    private val onFailure: () -> Unit
) {
    fun read(name: String, default: String = ""): String = synchronized(prefs) {
        val storageKey = storageKey(name)
        try {
            val stored = prefs.getString(storageKey, null)
            if (stored != null) {
                return decrypt(storageKey, stored)
            }
            val legacy = prefs.getString(name, null) ?: return default
            // Old values become usable only after the encrypted replacement is staged atomically.
            if (write(name, legacy)) legacy else unavailable(name, default)
        } catch (_: Exception) {
            onFailure()
            unavailable(name, default)
        }
    }

    /** A backup must fail if an existing device-bound key cannot be opened. */
    fun portableValue(name: String): String? = synchronized(prefs) {
        val slot = storageKey(name)
        prefs.getString(slot, null)?.let { decrypt(slot, it) } ?: prefs.getString(name, null)
    }

    fun sealForRestore(name: String, value: String): String = encrypt(storageKey(name), value)

    private fun decrypt(slot: String, stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        require(bytes.size >= IV_BYTES + TAG_BITS / 8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        cipher.updateAAD(slot.toByteArray(Charsets.UTF_8))
        val plain = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
        return try { String(plain, Charsets.UTF_8) } finally { plain.fill(0) }
    }

    // A failed profile must never select a legacy pairing of an endpoint and a key.
    private fun unavailable(name: String, default: String): String =
        if (name == KEY_OA_ASR_PROVIDERS || name == KEY_LLM_PROVIDERS) "[]" else default

    fun write(name: String, value: String): Boolean = synchronized(prefs) {
        val storageKey = storageKey(name)
        try {
            val edit = prefs.edit().remove(name)
            if (value.isEmpty()) edit.remove(storageKey) else edit.putString(storageKey, encrypt(storageKey, value))
            edit.apply()
            true
        } catch (_: Exception) {
            onFailure()
            false
        }
    }

    /** A single preference transaction preserves the old credentials if any encryption fails. */
    fun migrateLegacy() = synchronized(prefs) {
        if (prefs.getBoolean(MIGRATED, false)) return@synchronized
        val edit = prefs.edit()
        try {
            for ((name, value) in prefs.all) {
                if (!isCredential(name) || value !is String) continue
                val storageKey = storageKey(name)
                if (value.isNotEmpty() && !prefs.contains(storageKey)) {
                    edit.putString(storageKey, encrypt(storageKey, value))
                }
                edit.remove(name)
            }
            edit.putBoolean(MIGRATED, true).apply()
        } catch (_: Exception) {
            onFailure()
        }
    }

    private fun encrypt(storageKey: String, value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        val iv = cipher.iv
        require(iv.size == IV_BYTES)
        cipher.updateAAD(storageKey.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val PREFIX = "sealed.v1."
        internal fun storageKey(name: String): String = PREFIX + name
        private const val MIGRATED = "credential_storage_v1_migrated"

        fun isCredential(name: String): Boolean = !name.startsWith(PREFIX) && (
            name.endsWith("_api_key") || name.endsWith("_api_keys_json") ||
                name == KEY_APP_KEY || name == KEY_ACCESS_KEY ||
                name == "appearance_webdav_url" || name == "appearance_webdav_username" ||
                name == KEY_TENCENT_APP_ID || name == KEY_TENCENT_SECRET_ID || name == KEY_TENCENT_SECRET_KEY ||
                name == KEY_JEV_CLOUDFLARE_ACCOUNT_ID || name == KEY_LLM_PROVIDERS || name == KEY_OA_ASR_PROVIDERS
            )
    }
}
