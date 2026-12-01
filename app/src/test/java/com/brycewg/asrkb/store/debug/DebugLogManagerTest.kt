// Modified for the independent BiBi Keyboard Privacy edition.
// JVM regression tests for diagnostics log export and next-session cleanup behavior.
package com.brycewg.asrkb.store.debug

import android.app.Application
import com.brycewg.asrkb.ui.settings.backup.EncryptedExport
import com.brycewg.asrkb.ui.settings.backup.InvalidEncryptedFile
import org.junit.Assert.assertThrows
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DebugLogManagerTest {
    private val password = "log-test-口令"
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DebugLogManager.resetForTest(context)
        DebugLogManager.setShareUriResolverForTest { _, file -> Uri.fromFile(file) }
    }

    @Test
    fun preparingAnEncryptedShareDoesNotDeleteCurrentLog() {
        DebugLogManager.start(context)
        DebugLogManager.logBase(context, "test", "old_log")
        assertTrue(DebugLogManager.flushForTest(context))
        assertTrue(activeLogFile().readText().contains("\"evt\":\"old_log\""))

        val result = DebugLogManager.buildShareIntent(context, password)

        assertTrue("Expected share success, got $result", result is DebugLogManager.ShareIntentResult.Success)
        assertTrue(activeLogFile().exists())
        assertTrue(activeLogFile().readText().contains("\"evt\":\"old_log\""))
    }

    @Test
    fun exportFlushesQueuedLogLinesBeforeCreatingSnapshot() {
        DebugLogManager.start(context)
        DebugLogManager.logWarning(context, "test", "queued_log", IllegalStateException("sensitive detail"))

        val result = DebugLogManager.buildShareIntent(context, password)

        assertTrue("Expected share success, got $result", result is DebugLogManager.ShareIntentResult.Success)
        result as DebugLogManager.ShareIntentResult.Success
        val file = snapshotFile(result)
        assertEquals("application/octet-stream", result.intent.type)
        assertTrue(result.file.name.endsWith(".enc"))
        assertFalse(file.readText().contains("queued_log"))
        assertFalse(result.intent.extras.toString().contains(password))
        assertThrows(InvalidEncryptedFile::class.java) { EncryptedExport.Diagnostics.read(file, "wrong") }
        val snapshot = EncryptedExport.Diagnostics.read(file, password).decodeToString()
        assertTrue(snapshot.contains("\"evt\":\"queued_log\""))
        assertTrue(snapshot.contains("\"errType\":\"IllegalStateException\""))
        assertFalse(snapshot.contains("sensitive detail"))
    }

    @Test
    fun nextVerboseStartAfterExportClearsPreviousLogBeforeWritingNewSession() {
        DebugLogManager.start(context)
        DebugLogManager.logBase(context, "test", "old_log")
        assertTrue(DebugLogManager.flushForTest(context))
        DebugLogManager.stop()
        val exportResult = DebugLogManager.buildShareIntent(context, password)
        assertTrue("Expected share success, got $exportResult", exportResult is DebugLogManager.ShareIntentResult.Success)
        DebugLogManager.markExported(context)

        DebugLogManager.start(context)
        assertTrue(DebugLogManager.flushForTest(context))

        val text = activeLogFile().readText()
        assertFalse(text.contains("\"evt\":\"old_log\""))
        assertTrue(text.contains("\"evt\":\"verbose_enabled\""))
        assertTrue(text.contains("\"evt\":\"verbose_session_started\""))
    }

    @Test
    fun noLogExportDoesNotMarkNextVerboseStartCleanup() {
        val result = DebugLogManager.buildShareIntent(context, password)
        assertTrue(result is DebugLogManager.ShareIntentResult.Error)
        assertEquals(DebugLogManager.ShareError.NoLog, (result as DebugLogManager.ShareIntentResult.Error).error)

        DebugLogManager.start(context)
        DebugLogManager.logBase(context, "test", "old_log")
        assertTrue(DebugLogManager.flushForTest(context))
        DebugLogManager.start(context)
        assertTrue(DebugLogManager.flushForTest(context))

        val text = activeLogFile().readText()
        assertTrue(text.contains("\"evt\":\"old_log\""))
        assertTrue(text.contains("\"evt\":\"verbose_enabled\""))
    }

    @Test
    fun cancelledShareAndUnavailableProviderKeepLogsForTheNextSession() {
        DebugLogManager.start(context)
        DebugLogManager.logBase(context, "test", "keep_log")
        DebugLogManager.stop()
        val cancelled = DebugLogManager.buildShareIntent(context, password) as DebugLogManager.ShareIntentResult.Success
        cancelled.file.delete()
        DebugLogManager.setShareUriResolverForTest { _, _ -> throw IllegalStateException() }
        assertTrue(DebugLogManager.buildShareIntent(context, password) is DebugLogManager.ShareIntentResult.Error)
        assertTrue(cancelled.file.parentFile!!.listFiles().orEmpty().isEmpty())
        DebugLogManager.start(context)
        assertTrue(DebugLogManager.flushForTest(context))
        assertTrue(activeLogFile().readText().contains("keep_log"))
    }

    @Test
    fun defaultAndStoppedSessionsDoNotWriteEvenWhenAnErrorIsReported() {
        DebugLogManager.logWarning(context, "test", "off")
        assertTrue(DebugLogManager.flushForTest(context))
        assertFalse(activeLogFile().exists())
        DebugLogManager.start(context)
        DebugLogManager.stop()
        DebugLogManager.logError(context, "test", "after_stop")
        assertTrue(DebugLogManager.flushForTest(context))
        assertFalse(activeLogFile().readText().contains("after_stop"))
    }

    private fun activeLogFile(): File = File(File(context.noBackupFilesDir, "debug"), "diagnostics.jsonl")

    @Suppress("DEPRECATION")
    private fun snapshotFile(result: DebugLogManager.ShareIntentResult.Success): File {
        val uri = result.intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        return File(requireNotNull(uri).path!!)
    }
}
