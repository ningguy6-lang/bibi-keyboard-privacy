// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.store

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AsrHistoryAudioStoreTest {
    private lateinit var context: Context
    private lateinit var store: AsrHistoryAudioStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        store = AsrHistoryAudioStore(context)
        store.clearAll()
    }

    @After
    fun tearDown() {
        store.clearAll()
        Prefs(context).apply {
            disableAsrHistory = false
            audioHistoryRetentionCount = 10
        }
    }

    @Test
    fun saveReadAndDeleteRoundTrip() {
        val pcm = byteArrayOf(1, 2, 3, 4)
        assertTrue(store.save("one", pcm))
        assertArrayEquals(pcm, store.readAudio("one"))
        store.delete("one")
        assertFalse(store.hasAudio("one"))
    }

    @Test
    fun pruneKeepsNewestAvailableRecords() {
        store.save("old", byteArrayOf(1, 2))
        store.save("new", byteArrayOf(3, 4))
        store.prune(listOf("new", "old"), 1)

        assertTrue(store.hasAudio("new"))
        assertFalse(store.hasAudio("old"))
    }

    @Test
    fun zeroRetentionClearsAllAudio() {
        store.save("one", byteArrayOf(1, 2))
        store.prune(listOf("one"), 0)
        assertFalse(store.hasAudio("one"))
    }

    @Test
    fun captureNormalizesSupportedExternalPcmTo16kMono() {
        val prefs = Prefs(context).apply {
            disableAsrHistory = false
            audioHistoryRetentionCount = 10
        }
        val capture = requireNotNull(AsrHistoryAudioCapture.create(context, prefs, "normalized"))
        capture.onAudioFrame(ByteArray(1_600), sampleRate = 8_000, channels = 1)

        assertTrue(capture.complete())
        repeat(40) {
            if (store.hasAudio("normalized")) return@repeat
            Thread.sleep(25)
        }
        assertTrue((store.readAudio("normalized")?.size ?: 0) >= 3_000)
    }

    @Test
    fun explicitSinkDoesNotWriteAnotherSession() {
        val prefs = Prefs(context).apply {
            disableAsrHistory = false
            audioHistoryRetentionCount = 10
        }
        val first = requireNotNull(AsrHistoryAudioCapture.create(context, prefs, "first"))
        val second = requireNotNull(AsrHistoryAudioCapture.create(context, prefs, "second"))
        first.onAudioFrame(ByteArray(640), sampleRate = 16_000, channels = 1)

        assertTrue(first.complete())
        assertFalse(second.complete())
        waitForAudio("first")
        assertTrue(store.hasAudio("first"))
        assertFalse(store.hasAudio("second"))
    }

    @Test
    fun recordingMayOnlyBeArchivedWithUninterruptedConsent() {
        val prefs = Prefs(context).apply {
            audioHistoryRetentionCount = 5
            disableAsrHistory = true
        }
        assertTrue(AsrHistoryAudioCapture.create(context, prefs, "off") == null)
        prefs.disableAsrHistory = false
        val capture = requireNotNull(AsrHistoryAudioCapture.create(context, prefs, "changed"))
        capture.onAudioFrame(ByteArray(640), 16_000, 1)
        prefs.audioHistoryRetentionCount = 0
        prefs.audioHistoryRetentionCount = 5
        assertFalse(capture.complete())
        assertFalse(store.hasAudio("changed"))
    }

    @Test
    fun clearInvalidatesQueuedAsyncSave() {
        val prefs = Prefs(context).apply {
            disableAsrHistory = false
            audioHistoryRetentionCount = 10
        }
        AsrHistoryAudioStore.saveAsync(context, "pending", ByteArray(8 * 1024 * 1024))

        store.clearAll()
        Thread.sleep(500)

        assertFalse(store.hasAudio("pending"))
        assertTrue(prefs.audioHistoryRetentionCount > 0)
    }

    private fun waitForAudio(id: String) {
        repeat(40) {
            if (store.hasAudio(id)) return
            Thread.sleep(25)
        }
    }
}
