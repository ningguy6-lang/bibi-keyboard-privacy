package com.brycewg.asrkb.store

import android.content.SharedPreferences
import com.brycewg.asrkb.asr.AsrVendor

/** Freeze the selected service and credential pairing for the duration of a manual sample run. */
internal class AsrModelTestPreferences(vendor: AsrVendor, source: Map<String, *>) : SharedPreferences {
    private val values = buildMap<String, Any> {
        fun include(name: String) {
            val key = if (CredentialStore.isCredential(name)) {
                check(name !in source) { "Credential migration incomplete" }
                CredentialStore.storageKey(name)
            } else name
            source[key]?.let { put(key, it) }
        }
        PrefsAsrVendorFields.fieldsFor(vendor)
            .filter { it.role != VendorFieldRole.Prompt }
            .forEach { include(it.key) }
        if (vendor == AsrVendor.OpenAI) {
            include(KEY_OA_ASR_PROVIDERS)
            include(KEY_OA_ASR_ACTIVE_ID)
            include(KEY_OA_ASR_USE_COMPLETIONS)
            include(KEY_OA_ASR_STREAMING_ENABLED)
        }
        if (vendor == AsrVendor.Zhipu) include(KEY_ZHIPU_TEMPERATURE)
        include(KEY_UPLOAD_AUDIO_COMPRESSION_ENABLED)
        include(KEY_APP_LANGUAGE_TAG)
        put(KEY_ASR_VENDOR, vendor.id)
    }

    override fun getString(key: String, defValue: String?) = values[key] as? String ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = values[key] as? Boolean ?: defValue
    override fun getInt(key: String, defValue: Int) = values[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long) = values[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float) = values[key] as? Float ?: defValue
    override fun contains(key: String) = values.containsKey(key)
    override fun getAll(): Map<String, *> = values
    override fun getStringSet(key: String, defValues: Set<String>?) = defValues
    override fun edit(): SharedPreferences.Editor = error("Read-only model test settings")
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
}
