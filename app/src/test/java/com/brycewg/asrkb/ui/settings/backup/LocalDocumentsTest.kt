package com.brycewg.asrkb.ui.settings.backup

import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.brycewg.asrkb.ime.layout.KeyboardLayoutStore
import com.brycewg.asrkb.store.credentialTestPrefs
import com.brycewg.asrkb.ui.settings.compose.screens.EncryptedFileAction
import com.brycewg.asrkb.ui.settings.compose.screens.OpenedFile
import com.brycewg.asrkb.ui.settings.compose.screens.openFile
import com.brycewg.asrkb.ui.settings.compose.screens.writeFile
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalDocumentsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = credentialTestPrefs(ctx)
    private val password = "file 密码 🔑"

    @Test fun appearanceRoundTripsThroughADocumentProviderAndFailedImportsLeaveSettingsIntact() {
        val providerDirectory = File(ctx.cacheDir, "diagnostic-exports").apply { mkdirs() }
        val destination = File.createTempFile("document-test-", ".enc", providerDirectory)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", destination)
        val file = LocalDocuments.newFile(ctx)
        prefs.settingsThemeMode = "dark"
        EncryptedFileAction.SaveAppearance.writeFile(prefs, file, password, false, null) {}
        LocalDocuments.publish(ctx, file, uri) {}
        val ciphertext = destination.readBytes()
        assertArrayEquals(file.readBytes(), ciphertext)
        assertFalse(ciphertext.decodeToString().contains("dark"))
        file.delete()

        fun restore(pass: String) = LocalDocuments.open(ctx, uri, EncryptedExport.Appearance.maxFileBytes, {}) {
            EncryptedFileAction.RestoreAppearance.openFile(prefs, it, pass) {}
        }
        prefs.settingsThemeMode = "light"
        assertThrows(InvalidEncryptedFile::class.java) { restore("wrong") }
        assertEquals("light", prefs.settingsThemeMode)
        assertEquals(OpenedFile.Appearance, restore(password))
        assertEquals("dark", prefs.settingsThemeMode)
        assertThrows(InvalidEncryptedFile::class.java) {
            LocalDocuments.open(ctx, uri, 8, {}) { fail("Oversized document was opened") }
        }
        assertTrue(file.parentFile!!.listFiles().orEmpty().isEmpty())
        destination.delete()
    }

    @Test fun diagnosticPreviewOpensLogTextAndRejectsAKeyboardLayout() {
        val file = LocalDocuments.newFile(ctx)
        try {
            val line = """{"event":"test"}"""
            file.outputStream().use { output ->
                EncryptedExport.Diagnostics.write(output, password) { it.write(line.encodeToByteArray()) }
            }
            val viewer = EncryptedFileAction.ViewDiagnostics
            assertEquals(OpenedFile.Diagnostics(listOf(line)), viewer.openFile(prefs, file, password) {})
            val layout = KeyboardLayoutStore.load(prefs)
            EncryptedFileAction.SaveLayout.writeFile(prefs, file, password, false, layout) {}
            assertThrows(InvalidEncryptedFile::class.java) { viewer.openFile(prefs, file, password) {} }
        } finally {
            file.delete()
        }
    }

    @Test fun layoutExportIncludesTheUnsavedEditorDraftAndOpeningItDoesNotChangeSavedLayout() {
        val file = LocalDocuments.newFile(ctx)
        try {
            val saved = KeyboardLayoutStore.load(prefs)
            val draft = saved.copy(main = saved.main.copy(name = "unsaved layout"))
            EncryptedFileAction.SaveLayout.writeFile(prefs, file, password, false, draft) {}
            val opened = EncryptedFileAction.RestoreLayout.openFile(prefs, file, password) {} as OpenedFile.Layout
            assertEquals("unsaved layout", opened.bundle.main.name)
            assertEquals(saved.main.name, KeyboardLayoutStore.load(prefs).main.name)
            assertThrows(InvalidEncryptedFile::class.java) { EncryptedFileAction.RestoreAppearance.openFile(prefs, file, password) {} }
        } finally {
            file.delete()
        }
    }
}
