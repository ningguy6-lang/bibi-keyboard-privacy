package com.brycewg.asrkb.store

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.asr.AsrVendor
import java.security.KeyStoreException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CredentialStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val storage get() = context.getSharedPreferences("asr_prefs", Context.MODE_PRIVATE)

    @Before fun clear() { storage.edit().clear().commit() }

    @Test fun existingKeysAndProviderProfilesMigrateWithoutChangingTheirValues() {
        storage.edit()
            .putString(KEY_SF_API_KEY, "legacy-fixture")
            .putString(KEY_LLM_PROVIDERS, """[{"id":"test","name":"local","endpoint":"https://example.test","apiKey":"profile-fixture","model":"test","temperature":0.3}]""")
            .commit()
        val prefs = credentialTestPrefs(context)
        prefs.migrateCredentials()
        assertEquals("legacy-fixture", prefs.sfApiKey)
        assertEquals("profile-fixture", prefs.getActiveLlmProvider()?.apiKey)
        assertFalse(storage.contains(KEY_SF_API_KEY))
        assertFalse(storage.contains(KEY_LLM_PROVIDERS))
        assertFalse(storage.all.values.any { it.toString().contains("fixture") })
        val reopened = credentialTestPrefs(context)
        assertTrue(reopened.hasVendorKeys(AsrVendor.SiliconFlow))
        assertEquals("profile-fixture", reopened.getActiveLlmProvider()?.apiKey)
    }

    @Test fun settingsUseFreshNoncesAndCiphertextCannotMoveBetweenPreferences() {
        val prefs = credentialTestPrefs(context)
        prefs.sfApiKey = "secret-fixture"
        val first = storage.getString("sealed.v1.$KEY_SF_API_KEY", null)
        prefs.sfApiKey = "secret-fixture"
        val second = storage.getString("sealed.v1.$KEY_SF_API_KEY", null)
        assertNotNull(first)
        assertNotEquals(first, second)
        storage.edit().putString("sealed.v1.$KEY_LLM_API_KEY", second).commit()
        assertEquals("", prefs.llmApiKey)
        assertEquals("secret-fixture", prefs.sfApiKey)
    }

    @Test fun failedMigrationKeepsLegacyForRecoveryAndNeverWritesNewPlaintext() {
        storage.edit().putString(KEY_SF_API_KEY, "old-fixture").commit()
        var failures = 0
        val sealed = CredentialStore(storage, { throw KeyStoreException() }) { failures++ }
        sealed.migrateLegacy()
        assertEquals("", sealed.read(KEY_SF_API_KEY))
        assertFalse(sealed.write(KEY_SF_API_KEY, "new-fixture"))
        assertTrue(failures > 0)
        assertEquals("old-fixture", storage.getString(KEY_SF_API_KEY, null))
        assertFalse(storage.all.values.contains("new-fixture"))
        val restored = credentialTestPrefs(context)
        restored.migrateCredentials()
        assertEquals("old-fixture", restored.sfApiKey)
        assertFalse(storage.contains(KEY_SF_API_KEY))
    }

    @Test fun unreadableProviderCannotBorrowALegacyEndpointOrKey() {
        val prefs = credentialTestPrefs(context)
        prefs.oaAsrApiKey = "authorised-fixture"
        storage.edit().putString("sealed.v1.$KEY_OA_ASR_PROVIDERS", "invalid").commit()
        assertFalse(prefs.hasVendorKeys(AsrVendor.OpenAI))
        assertEquals("", prefs.oaAsrEndpoint)
        assertEquals("", prefs.oaAsrApiKey)
    }

    @Test fun disablingStatisticsClearsAndBlocksAllWritesIncludingLateCallbacks() {
        val keys = setOf(KEY_FIRST_USE_DATE, KEY_TOTAL_ASR_CHARS, KEY_USAGE_STATS_JSON, KEY_ASR_RUNTIME_STATS_JSON)
        storage.edit().putString(KEY_ASR_RUNTIME_STATS_JSON, "legacy").putString(KEY_FIRST_USE_DATE, "20240101").commit()
        val prefs = credentialTestPrefs(context)
        fun finishRecognition() {
            prefs.addAsrChars(9)
            prefs.recordUsageCommit("ime", AsrVendor.OpenAI, 200, 9)
            prefs.recordAsrRuntimeRequest(AsrVendor.OpenAI, 200, 250)
            prefs.recordAsrRuntimeLoad(AsrVendor.SenseVoice, 10)
        }
        assertTrue(prefs.disableUsageStats)
        finishRecognition()
        assertEquals(0L, prefs.getDaysSinceFirstUse())
        assertEquals(0L, prefs.getUsageStats().totalSessions)
        assertTrue(keys.none(storage::contains))
        prefs.disableUsageStats = false
        finishRecognition()
        assertEquals(1, prefs.getAsrRuntimeStatsSnapshot(AsrVendor.OpenAI, 200).requestSampleCount)
        assertTrue(storage.contains(KEY_USAGE_STATS_JSON))
        prefs.disableUsageStats = true
        finishRecognition()
        assertTrue(keys.none(storage::contains))
    }
}
