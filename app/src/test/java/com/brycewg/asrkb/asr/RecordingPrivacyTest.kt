package com.brycewg.asrkb.asr

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.store.Prefs
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RecordingPrivacyTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun exactSilenceCanBeDiscardedWithoutLoadingANativeModel() {
        val prefs = Prefs(context).apply { autoCancelEmptyAudioInputEnabled = true }
        val result = RecordedAudioVoiceFilter.processIfEnabled(context, prefs, ByteArray(3_200), 16_000, 32)
        assertTrue(result.droppedAsEmptyAudio)
        assertFalse(result.hasSpeech)
        assertEquals(100L, result.originalDurationMs)
    }

    @Test fun coldStartCleanupDropsAbandonedPcmButPreservesCurrentSession() {
        val directory = File(context.cacheDir, "asr_session_audio").apply { mkdirs() }
        val abandoned = File(directory, "abandoned.pcm").apply { writeBytes(byteArrayOf(1, 2)) }
        val store = SessionAudioSegmentStore(context)
        try {
            assertEquals(0, store.appendSegment(byteArrayOf(3, 4)))
            SessionAudioSegmentStore.cleanAbandonedAudio(context)
            assertFalse(abandoned.exists())
            assertArrayEquals(byteArrayOf(3, 4), store.readAll())
        } finally {
            store.closeAndDelete()
        }
    }
}
