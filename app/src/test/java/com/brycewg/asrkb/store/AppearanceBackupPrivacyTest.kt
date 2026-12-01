package com.brycewg.asrkb.store

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppearanceBackupPrivacyTest {
    private lateinit var prefs: Prefs

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = credentialTestPrefs(context)
    }

    @Test
    fun filesContainOnlyAppearanceAndCannotReplaceExistingEndpoints() {
        prefs.sfApiKey = "test-speech-key"
        prefs.llmEndpoint = "https://model.example.test/v1"
        prefs.llmApiKey = "test-model-key"
        prefs.appearanceWebDavUrl = "https://dav.example.test"
        val exported = JSONObject(prefs.exportJsonString())
        assertEquals(
            setOf(KEY_SETTINGS_UI_MODE, KEY_SETTINGS_THEME_MODE, KEY_APP_ICON_COLOR),
            exported.keys().asSequence().toSet()
        )

        val oldBackup = exported
            .put(KEY_SETTINGS_THEME_MODE, Prefs.SETTINGS_THEME_MODE_DARK)
            .put(KEY_SF_API_KEY, "other-key")
            .put(KEY_LLM_ENDPOINT, "https://other.example.test/v1")
            .put("wd_url", "https://other.example.test")
            .put("appearance_webdav_url", "https://other.example.test")

        assertTrue(prefs.importJsonString(oldBackup.toString()))
        assertEquals(Prefs.SETTINGS_THEME_MODE_DARK, prefs.settingsThemeMode)
        assertEquals("test-speech-key", prefs.sfApiKey)
        assertEquals("https://model.example.test/v1", prefs.llmEndpoint)
        assertEquals("test-model-key", prefs.llmApiKey)
        assertEquals("https://dav.example.test", prefs.appearanceWebDavUrl)
    }

    @Test
    fun invalidAppearanceDoesNotApplyAnyFields() {
        val invalid = JSONObject()
            .put(KEY_SETTINGS_THEME_MODE, Prefs.SETTINGS_THEME_MODE_DARK)
            .put(KEY_SETTINGS_UI_MODE, "invalid")

        assertFalse(prefs.importJsonString(invalid.toString()))
        assertEquals(Prefs.SETTINGS_THEME_MODE_SYSTEM, prefs.settingsThemeMode)
    }
}
