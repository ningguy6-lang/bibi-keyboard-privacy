package com.brycewg.asrkb.store

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Portable settings are included only in authenticated full-device backups. */
internal class PortableSettings(
    context: Context,
    private val prefs: SharedPreferences,
    private val credentials: CredentialStore
) {
    private val hints = context.getSharedPreferences("feature_explainer", Context.MODE_PRIVATE)
    private val profiles = setOf(KEY_OA_ASR_PROVIDERS, KEY_LLM_PROVIDERS)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun export(includeKeys: Boolean): JSONObject = synchronized(prefs) {
        val values = JSONObject()
        val local = prefs.all
        for (name in portablePreferenceTypes.keys) {
            val value = when {
                name in profiles -> credentials.portableValue(name)?.let { profiles(name, it, includeKeys) }
                CredentialStore.isCredential(name) -> if (includeKeys) credentials.portableValue(name) else null
                else -> local[name]
            } ?: continue
            values.put(name, if (!includeKeys && value is String) scrubSetting(name, value) else value)
        }
        JSONObject().put("version", 1).put("includesApiKeys", includeKeys).put("preferences", values)
            .put("help", JSONObject(hints.all.filterValues { it is Boolean }))
    }

    /** Prepare all keys under the destination Keystore before changing any live data or writing a journal. */
    fun prepare(raw: String): JSONObject = synchronized(prefs) {
        val root = JSONObject(raw)
        require(root.getInt("version") == 1 && root.get("includesApiKeys") is Boolean)
        val includesKeys = root.getBoolean("includesApiKeys")
        val source = root.getJSONObject("preferences")
        val local = prefs.all
        val prepared = JSONObject()
        for ((name, type) in portablePreferenceTypes) {
            val candidate = source.opt(name)
            if (CredentialStore.isCredential(name)) {
                val value = when {
                    name in profiles && candidate != null ->
                        profiles(name, candidate as String, includesKeys, if (includesKeys) null else credentials.portableValue(name))
                    includesKeys -> candidate?.let { it as String }
                    name !in profiles && sameCredentialDestination(name, source, local) -> credentials.portableValue(name)
                    else -> null
                }
                if (!value.isNullOrEmpty()) prepared.put(name, credentials.sealForRestore(name, value))
            } else if (candidate != null) {
                validateType(type, candidate)
                prepared.put(name, if (!includesKeys && candidate is String) scrubSetting(name, candidate) else candidate)
            }
        }
        val help = root.getJSONObject("help")
        for (key in help.keys()) require(help.get(key) is Boolean)
        JSONObject().put("preferences", prepared).put("help", help)
    }

    fun applyPrepared(prepared: JSONObject) = synchronized(prefs) {
        val values = prepared.getJSONObject("preferences")
        val edit = prefs.edit()
        for ((name, type) in portablePreferenceTypes) {
            val sealed = CredentialStore.isCredential(name)
            val slot = if (sealed) CredentialStore.storageKey(name) else name
            if (sealed) edit.remove(name)
            if (!values.has(name)) { edit.remove(slot); continue }
            when (type) {
                TransferType.String -> edit.putString(slot, values.getString(name))
                TransferType.Boolean -> edit.putBoolean(slot, values.getBoolean(name))
                TransferType.Int -> edit.putInt(slot, values.getInt(name))
                TransferType.Long -> edit.putLong(slot, values.getLong(name))
                TransferType.Float -> edit.putFloat(slot, values.getDouble(name).toFloat())
            }
        }
        check(edit.commit())
        val help = prepared.getJSONObject("help")
        val hintsEdit = hints.edit().clear()
        for (name in help.keys()) hintsEdit.putBoolean(name, help.getBoolean(name))
        check(hintsEdit.commit())
    }

    private fun sameCredentialDestination(name: String, source: JSONObject, local: Map<String, *>): Boolean {
        val binding = when (name) {
            KEY_OA_ASR_API_KEY -> listOf(KEY_OA_ASR_ENDPOINT, KEY_OA_ASR_ACTIVE_ID)
            KEY_LLM_API_KEY -> listOf(KEY_LLM_ENDPOINT, KEY_LLM_ACTIVE_ID)
            KEY_GEM_API_KEY -> listOf(KEY_GEM_ENDPOINT)
            KEY_GEM_TRANSCRIBE_API_KEY -> listOf(KEY_GEM_TRANSCRIBE_ENDPOINT)
            KEY_OPENROUTER_ASR_API_KEY -> listOf(KEY_OPENROUTER_ASR_ENDPOINT)
            KEY_DASH_API_KEY -> listOf(KEY_DASH_REGION, KEY_DASH_CUSTOM_ENDPOINT)
            KEY_STEPAUDIO_API_KEY, KEY_STEPAUDIO_API_KEYS_JSON -> listOf(KEY_STEPAUDIO_ENDPOINT, KEY_STEPAUDIO_ENDPOINT_PRESET)
            KEY_MIMO_ASR_API_KEY, KEY_MIMO_ASR_API_KEYS_JSON -> listOf(KEY_MIMO_ASR_ENDPOINT, KEY_MIMO_ASR_ENDPOINT_PRESET)
            else -> emptyList() // Built-in vendors have fixed destinations.
        }
        return binding.all { key -> local[key] == source.opt(key) }
    }

    private fun profiles(name: String, raw: String, include: Boolean, existing: String? = null): String {
        if (raw.isBlank()) return raw
        return if (name == KEY_LLM_PROVIDERS) {
            val previous = existing?.takeIf(String::isNotBlank)?.let { json.decodeFromString<List<Prefs.LlmProvider>>(it) }.orEmpty()
            val incoming = json.decodeFromString<List<Prefs.LlmProvider>>(raw)
            json.encodeToString(incoming.map { p ->
                if (include) p else p.copy(
                    endpoint = cleanEndpoint(p.endpoint),
                    apiKey = previous.singleOrNull { it.id == p.id && it.endpoint == cleanEndpoint(p.endpoint) }?.apiKey.orEmpty(),
                    reasoningParamsOnJson = cleanParameters(p.reasoningParamsOnJson),
                    reasoningParamsOffJson = cleanParameters(p.reasoningParamsOffJson)
                )
            })
        } else {
            val previous = existing?.takeIf(String::isNotBlank)?.let { json.decodeFromString<List<Prefs.OpenAiAsrProvider>>(it) }.orEmpty()
            val incoming = json.decodeFromString<List<Prefs.OpenAiAsrProvider>>(raw)
            json.encodeToString(incoming.map { p ->
                if (include) p else p.copy(
                    endpoint = cleanEndpoint(p.endpoint),
                    apiKey = previous.singleOrNull { it.id == p.id && it.endpoint == cleanEndpoint(p.endpoint) }?.apiKey.orEmpty()
                )
            })
        }
    }

    private fun validateType(type: TransferType, value: Any) {
        require(when (type) {
            TransferType.String -> value is String
            TransferType.Boolean -> value is Boolean
            TransferType.Int -> value is Int
            TransferType.Long -> value is Int || value is Long
            TransferType.Float -> value is Number && value.toFloat().isFinite()
        })
    }

    private fun scrubSetting(name: String, value: String): String = when {
        name.endsWith("_endpoint") -> cleanEndpoint(value)
        name.endsWith("_reasoning_on_json") || name.endsWith("_reasoning_off_json") -> cleanParameters(value)
        else -> value
    }

    private fun cleanEndpoint(value: String): String {
        if (value.isBlank()) return value
        val url = value.toHttpUrlOrNull() ?: return ""
        val sensitive = url.queryParameterNames.filter(::credentialField)
        if (url.username.isEmpty() && url.password.isEmpty() && url.fragment == null && sensitive.isEmpty()) return value
        val builder = url.newBuilder().username("").password("").fragment(null)
        sensitive.forEach(builder::removeAllQueryParameters)
        return builder.build().toString()
    }

    private fun credentialField(name: String): Boolean {
        val normalized = name.lowercase().filter { it.isLetterOrDigit() }
        return normalized == "key" || normalized.endsWith("apikey") || normalized.endsWith("token") ||
            normalized.endsWith("authorization") || normalized.endsWith("password") || normalized.contains("secret") ||
            normalized == "credential" || normalized == "signature" || normalized == "sig"
    }

    private fun cleanParameters(value: String): String {
        if (value.isBlank()) return value
        val root = try { JSONObject(value) } catch (_: org.json.JSONException) { return "" }
        fun scrub(node: Any?) {
            when (node) {
                is JSONObject -> for (key in node.keys().asSequence().toList()) {
                    if (credentialField(key)) node.remove(key) else scrub(node.opt(key))
                }
                is JSONArray -> for (i in 0 until node.length()) scrub(node.opt(i))
            }
        }
        scrub(root)
        return root.toString()
    }
}
