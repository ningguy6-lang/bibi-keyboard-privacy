package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.annotation.StringRes
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ime.layout.KeyboardLayoutBundle
import com.brycewg.asrkb.ime.layout.KeyboardLayoutStore
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.ui.settings.backup.BackupEncryption
import com.brycewg.asrkb.ui.settings.backup.DeviceBackup
import com.brycewg.asrkb.ui.settings.backup.EncryptedExport
import com.brycewg.asrkb.ui.settings.backup.InvalidEncryptedFile
import java.io.File
import java.nio.charset.CharacterCodingException

internal enum class EncryptedFileAction(@StringRes val title: Int, val filePrefix: String? = null, val readLimit: Long = 0) {
    SaveDevice(R.string.file_save_device, "bibi-device"),
    RestoreDevice(R.string.file_restore_device, readLimit = BackupEncryption.MAX_ARCHIVE_BYTES),
    SaveAppearance(R.string.btn_export_to_file, "bibi-appearance"),
    RestoreAppearance(R.string.btn_import_from_file, readLimit = EncryptedExport.Appearance.maxFileBytes),
    SaveLayout(R.string.file_save_layout, "bibi-layout"),
    RestoreLayout(R.string.file_restore_layout, readLimit = EncryptedExport.KeyboardLayout.maxFileBytes),
    SaveDiagnostics(R.string.file_save_diagnostics, "bibi-diagnostics"),
    ShareDiagnostics(R.string.file_share_diagnostics),
    ViewDiagnostics(R.string.file_view_diagnostics, readLimit = EncryptedExport.Diagnostics.maxFileBytes);

    val isImport get() = readLimit > 0
}

internal fun EncryptedFileAction.writeFile(
    prefs: Prefs, file: File, password: String, keys: Boolean,
    layout: KeyboardLayoutBundle?, checkActive: () -> Unit
) {
    val context = prefs.appContext
    checkActive()
    when (this) {
        EncryptedFileAction.SaveDevice -> DeviceBackup(context, prefs).write(file, password, keys, checkActive)
        EncryptedFileAction.SaveAppearance -> file.outputStream().use { output ->
            EncryptedExport.Appearance.write(output, password) { it.write(prefs.exportJsonString().encodeToByteArray()) }
        }
        EncryptedFileAction.SaveLayout -> file.outputStream().use { output ->
            EncryptedExport.KeyboardLayout.write(output, password) {
                it.write(KeyboardLayoutStore.encodeBundle(requireNotNull(layout)).encodeToByteArray())
            }
        }
        EncryptedFileAction.SaveDiagnostics -> DebugLogManager.writeEncryptedSnapshot(context, file, password)
        else -> error("Expected a file export")
    }
    checkActive()
}

internal sealed interface OpenedFile {
    data object Device : OpenedFile
    data object Appearance : OpenedFile
    data class Layout(val bundle: KeyboardLayoutBundle) : OpenedFile
    data class Diagnostics(val textBlocks: List<String>) : OpenedFile
}

internal fun EncryptedFileAction.openFile(
    prefs: Prefs, file: File, password: String, checkActive: () -> Unit
): OpenedFile {
    val context = prefs.appContext
    return when (this) {
        EncryptedFileAction.RestoreDevice -> {
            DeviceBackup(context, prefs).restore(file, password, checkActive)
            OpenedFile.Device
        }
        EncryptedFileAction.RestoreAppearance -> {
            val text = decodeText(EncryptedExport.Appearance.read(file, password, checkActive))
            checkActive()
            if (!prefs.importJsonString(text)) throw InvalidEncryptedFile()
            OpenedFile.Appearance
        }
        EncryptedFileAction.RestoreLayout -> {
            val text = decodeText(EncryptedExport.KeyboardLayout.read(file, password, checkActive))
            val layout = KeyboardLayoutStore.parseBundle(text) ?: throw InvalidEncryptedFile()
            OpenedFile.Layout(KeyboardLayoutStore.normalizeBundle(prefs, layout))
        }
        EncryptedFileAction.ViewDiagnostics -> {
            val text = decodeText(EncryptedExport.Diagnostics.read(file, password, checkActive))
            OpenedFile.Diagnostics(logTextBlocks(text))
        }
        else -> error("Expected a file import")
    }
}

private fun decodeText(bytes: ByteArray): String = try {
    bytes.decodeToString(throwOnInvalidSequence = true)
} catch (_: CharacterCodingException) {
    throw InvalidEncryptedFile()
} finally {
    bytes.fill(0)
}

// Group whole lines into bounded text layouts, including unusually long lines.
private fun logTextBlocks(text: String): List<String> = buildList {
    var start = 0
    while (start < text.length) {
        val limit = minOf(start + 4096, text.length)
        var end = limit
        if (end < text.length) {
            var newline = limit - 1
            while (newline >= start && text[newline] != '\n') newline--
            if (newline >= start) end = newline + 1
        }
        add(text.substring(start, end).removeSuffix("\n"))
        start = end
    }
}
