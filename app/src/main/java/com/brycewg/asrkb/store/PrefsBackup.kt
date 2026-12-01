// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.store

import android.content.SharedPreferences
import com.brycewg.asrkb.ui.icon.AppIconColor
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONObject

/** Only the listed appearance fields are included in a standalone encrypted appearance file. */
internal object PrefsBackup {
    const val MAX_BYTES = 256 * 1024

    private val appearanceValues = mapOf(
        KEY_SETTINGS_UI_MODE to setOf(Prefs.SETTINGS_UI_MODE_MATERIAL, Prefs.DEFAULT_SETTINGS_UI_MODE),
        KEY_SETTINGS_THEME_MODE to setOf(
            Prefs.SETTINGS_THEME_MODE_SYSTEM,
            Prefs.SETTINGS_THEME_MODE_LIGHT,
            Prefs.SETTINGS_THEME_MODE_DARK
        ),
        KEY_APP_ICON_COLOR to AppIconColor.entries.map { it.id }.toSet()
    )

    fun exportJsonString(prefs: Prefs): String = JSONObject()
        .put(KEY_SETTINGS_UI_MODE, prefs.settingsUiMode)
        .put(KEY_SETTINGS_THEME_MODE, prefs.settingsThemeMode)
        .put(KEY_APP_ICON_COLOR, AppIconColor.fromId(prefs.appIconColor).id)
        .toString(2)

    fun importJsonString(sp: SharedPreferences, json: String): Boolean {
        if (json.length > MAX_BYTES) return false
        val backup = try {
            Json.parseToJsonElement(json) as? JsonObject ?: return false
        } catch (_: SerializationException) {
            return false
        }

        val changes = mutableMapOf<String, String>()
        for ((key, allowed) in appearanceValues) {
            val entry = backup[key] ?: continue
            val value = (entry as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return false
            if (value !in allowed) return false
            changes[key] = value
        }
        if (changes.isEmpty()) return false
        val editor = sp.edit()
        changes.forEach { (key, value) -> editor.putString(key, value) }
        editor.apply()
        return true
    }
}
