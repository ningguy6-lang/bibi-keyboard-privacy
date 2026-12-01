// Modified for the independent BiBi Keyboard Privacy edition.
/**
 * OpenAI ASR 渠道配置列表的序列化与旧字段迁移。
 *
 * 归属模块：store
 */
package com.brycewg.asrkb.store

import android.util.Log
import com.brycewg.asrkb.R
import kotlinx.serialization.json.Json

internal object PrefsOpenAiAsrProviderStore {
    private const val TAG = "Prefs"

    fun getOpenAiAsrProviders(prefs: Prefs, json: Json): List<Prefs.OpenAiAsrProvider> {
        val stored = prefs.openAiAsrProvidersJson
        if (stored.isBlank()) {
            val migrated = prefs.buildLegacyOpenAiAsrProvider(
                name = prefs.getLocalizedString(R.string.openai_profile_default_name, 1)
            )
            return listOf(migrated)
        }
        return try {
            json.decodeFromString<List<Prefs.OpenAiAsrProvider>>(stored)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse OpenAI ASR providers JSON")
            emptyList()
        }
    }

    fun setOpenAiAsrProviders(prefs: Prefs, json: Json, list: List<Prefs.OpenAiAsrProvider>) {
        try {
            if (!prefs.setPrefString(KEY_OA_ASR_PROVIDERS, json.encodeToString(list))) return
            if (list.none { it.id == prefs.activeOpenAiAsrProviderId }) {
                prefs.activeOpenAiAsrProviderId = list.firstOrNull()?.id ?: ""
            }
            prefs.syncLegacyOpenAiAsrFields(list.firstOrNull { it.id == prefs.activeOpenAiAsrProviderId })
        } catch (e: Exception) {
            Log.e(TAG, "Failed to serialize OpenAI ASR providers")
        }
    }

    fun getActiveOpenAiAsrProvider(prefs: Prefs, json: Json): Prefs.OpenAiAsrProvider? {
        val id = prefs.activeOpenAiAsrProviderId
        val list = getOpenAiAsrProviders(prefs, json)
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }
}
