// Modified for the independent BiBi Keyboard Privacy edition.
/**
 * 本地和 WebDAV 加密备份。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.brycewg.asrkb.R
import com.brycewg.asrkb.clipboard.copySensitiveText
import com.brycewg.asrkb.clipboard.readClipboardText
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.icon.applyAppIconColor
import com.brycewg.asrkb.ui.settings.backup.InvalidEncryptedFile
import com.brycewg.asrkb.ui.settings.backup.WebDavBackupHelper
import com.brycewg.asrkb.ui.settings.compose.components.SettingsLazyColumn
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsPreference
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialogState
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.core.SettingsLayoutMetrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun BackupSettingsScreen(
    uiMode: BibiUiMode,
    onBack: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(context) { Prefs(context) }
    val scope = rememberCoroutineScope()

    var webDavUrl by remember(context) { mutableStateOf(prefs.appearanceWebDavUrl) }
    var webDavUsername by remember(context) { mutableStateOf(prefs.appearanceWebDavUsername) }
    var webDavPassword by remember(context) { mutableStateOf("") }
    var encryptionPassword by remember(webDavUrl, webDavUsername) { mutableStateOf("") }
    var repeatPassword by remember(webDavUrl, webDavUsername) { mutableStateOf("") }
    var includeApiKeys by remember(webDavUrl, webDavUsername) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var transferLabel by remember { mutableStateOf<Int?>(null) }
    var transferJob by remember { mutableStateOf<Job?>(null) }
    var messageDialog by remember { mutableStateOf<SettingsMessageDialogState?>(null) }

    fun showBackupMessage(message: String) {
        messageDialog = SettingsMessageDialogState(
            title = context.getString(R.string.title_backup_settings),
            message = message,
            confirmText = context.getString(android.R.string.ok)
        )
    }

    fun webDavTarget(): WebDavBackupHelper? {
        val webDav = WebDavBackupHelper.fromInput(webDavUrl, webDavUsername, webDavPassword)
        if (webDav == null) showBackupMessage(context.getString(R.string.webdav_invalid_https_url))
        return webDav
    }

    fun runWebDav(target: WebDavBackupHelper, progressLabel: Int? = null, operation: suspend (WebDavBackupHelper) -> Unit) {
        if (busy) return
        prefs.appearanceWebDavUrl = webDavUrl.trim()
        prefs.appearanceWebDavUsername = webDavUsername.trim()
        busy = true
        transferLabel = progressLabel
        transferJob = scope.launch {
            try {
                operation(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: InvalidEncryptedFile) {
                showBackupMessage(context.getString(R.string.webdav_unreadable_file))
            } catch (_: Exception) {
                showBackupMessage(context.getString(R.string.webdav_operation_failed))
            } finally {
                busy = false
                transferLabel = null
                transferJob = null
            }
        }
    }

    fun uploadPassword(): String? {
        val error = when {
            encryptionPassword.isBlank() -> R.string.webdav_password_required
            encryptionPassword != repeatPassword -> R.string.webdav_password_mismatch
            else -> return encryptionPassword
        }
        showBackupMessage(context.getString(error))
        return null
    }

    fun uploadDevice() {
        val target = webDavTarget() ?: return
        val password = uploadPassword() ?: return
        val keys = includeApiKeys
        messageDialog = SettingsMessageDialogState(
            title = context.getString(R.string.webdav_device_upload),
            message = context.getString(R.string.webdav_upload_confirmation, target.deviceDestination,
                context.getString(if (keys) R.string.webdav_keys_included else R.string.webdav_keys_omitted)),
            confirmText = context.getString(R.string.btn_webdav_upload),
            dismissText = context.getString(android.R.string.cancel),
            onConfirm = { runWebDav(target, R.string.webdav_creating_device_backup) { dav ->
                dav.uploadDevice(prefs, password, keys)
                showBackupMessage(context.getString(R.string.toast_webdav_upload_success))
            } }
        )
    }

    fun confirmClipboardUpload() {
        val target = webDavTarget() ?: return
        val password = uploadPassword() ?: return
        messageDialog = SettingsMessageDialogState(
            title = context.getString(R.string.webdav_clipboard_upload),
            message = context.getString(R.string.webdav_clipboard_destination, target.clipboardDestination),
            confirmText = context.getString(R.string.btn_webdav_upload),
            dismissText = context.getString(android.R.string.cancel),
            onConfirm = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                val text = try {
                    clipboard?.primaryClip?.let(::readClipboardText)
                } catch (_: RuntimeException) {
                    null
                }
                if (text == null) {
                    showBackupMessage(context.getString(R.string.webdav_clipboard_no_text))
                } else {
                    runWebDav(target) { webDav ->
                        val result = if (webDav.uploadClipboard(text, password)) {
                            R.string.webdav_clipboard_uploaded
                        } else {
                            R.string.webdav_operation_failed
                        }
                        showBackupMessage(context.getString(result))
                    }
                }
            }
        )
    }

    fun restorePassword(): String? {
        if (encryptionPassword.isNotBlank()) return encryptionPassword
        showBackupMessage(context.getString(R.string.webdav_restore_password))
        return null
    }

    fun downloadClipboard() {
        val target = webDavTarget() ?: return
        val password = restorePassword() ?: return
        runWebDav(target) { dav ->
            val text = dav.downloadClipboard(password)
            if (text == null) {
                showBackupMessage(context.getString(R.string.webdav_clipboard_empty_remote))
                return@runWebDav
            }
            messageDialog = SettingsMessageDialogState(
                title = context.getString(R.string.webdav_clipboard_download),
                message = text.take(400),
                confirmText = context.getString(R.string.webdav_clipboard_copy),
                dismissText = context.getString(android.R.string.cancel),
                onConfirm = {
                    if (!copySensitiveText(context, "WebDAV", text)) {
                        showBackupMessage(context.getString(R.string.webdav_operation_failed))
                    }
                }
            )
        }
    }

    fun restoreDevice() {
        val target = webDavTarget() ?: return
        val password = restorePassword() ?: return
        messageDialog = SettingsMessageDialogState(
            title = context.getString(R.string.webdav_device_restore),
            message = context.getString(R.string.webdav_restore_confirmation),
            confirmText = context.getString(R.string.btn_webdav_download),
            dismissText = context.getString(android.R.string.cancel),
            onConfirm = { runWebDav(target, R.string.webdav_restoring_device_backup) { dav ->
                if (dav.restoreDevice(prefs, password)) {
                    applyAppIconColor(context, prefs.appIconColor)
                    androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
                        androidx.core.os.LocaleListCompat.forLanguageTags(prefs.appLanguageTag)
                    )
                    showBackupMessage(context.getString(R.string.webdav_device_restored))
                } else {
                    showBackupMessage(context.getString(R.string.webdav_device_missing))
                }
            } }
        )
    }

    val fileAction = rememberEncryptedFileActions(uiMode)

    BackupScaffold(uiMode = uiMode, onBack = onBack) { innerPadding, scrollModifier ->
        val dialog = messageDialog
        SettingsMessageDialog(
            state = dialog,
            uiMode = uiMode,
            onDismiss = { if (messageDialog === dialog) messageDialog = null }
        )
        SettingsProgressDialog(
            state = transferLabel?.let { label ->
                SettingsProgressDialogState(
                    message = stringResource(label),
                    cancelText = stringResource(android.R.string.cancel),
                    onCancel = { transferJob?.cancel() }
                )
            },
            uiMode = uiMode,
            onDismiss = {}
        )
        SettingsLazyColumn(
            uiMode = uiMode,
            modifier = Modifier.fillMaxSize(),
            miuixScrollModifier = scrollModifier,
            contentPadding = SettingsLayoutMetrics.pageContentPadding(innerPadding),
            verticalArrangement = Arrangement.spacedBy(SettingsLayoutMetrics.SectionSpacing)
        ) {
            item("file") {
                BackupSection(uiMode = uiMode, titleRes = R.string.section_file_backup) {
                    BackupBodyText(stringResource(R.string.file_backup_description), uiMode)
                    val localActions = listOf(
                        EncryptedFileAction.SaveDevice, EncryptedFileAction.RestoreDevice,
                        EncryptedFileAction.SaveAppearance, EncryptedFileAction.RestoreAppearance,
                        EncryptedFileAction.ViewDiagnostics
                    )
                    localActions.forEachIndexed { index, action ->
                        BackupActionPreference(
                            id = "local_${action.name}",
                            titleRes = action.title,
                            icon = if (action.isImport) Icons.Rounded.Download else Icons.Rounded.Upload,
                            enabled = !busy, index = index, count = localActions.size,
                            onClick = { fileAction(action) }
                        )
                    }
                }
            }

            item("webdav") {
                BackupSection(uiMode = uiMode, titleRes = R.string.section_webdav_sync) {
                    BackupBodyText(stringResource(R.string.webdav_manual_backup_description), uiMode)
                    BackupTextField(
                        value = webDavUrl,
                        onValueChange = { next ->
                            if (next != webDavUrl) {
                                webDavUrl = next
                                webDavUsername = ""
                                webDavPassword = ""
                            }
                        },
                        label = stringResource(R.string.hint_webdav_url),
                        uiMode = uiMode,
                        keyboardType = KeyboardType.Uri,
                        enabled = !busy,
                        index = 0,
                        count = 8
                    )
                    BackupTextField(
                        value = webDavUsername,
                        onValueChange = { next ->
                            webDavUsername = next
                            webDavPassword = ""
                        },
                        label = stringResource(R.string.hint_webdav_username),
                        uiMode = uiMode,
                        keyboardType = KeyboardType.Text,
                        enabled = !busy,
                        index = 1,
                        count = 8
                    )
                    BackupTextField(
                        value = webDavPassword,
                        onValueChange = { webDavPassword = it },
                        label = stringResource(R.string.hint_webdav_password),
                        uiMode = uiMode,
                        keyboardType = KeyboardType.Password,
                        password = true,
                        enabled = !busy,
                        index = 2,
                        count = 8
                    )
                    BackupTextField(
                        value = encryptionPassword,
                        onValueChange = { encryptionPassword = it },
                        label = stringResource(R.string.webdav_encryption_password),
                        uiMode = uiMode,
                        keyboardType = KeyboardType.Password,
                        password = true,
                        enabled = !busy,
                        index = 3,
                        count = 8
                    )
                    BackupTextField(
                        value = repeatPassword,
                        onValueChange = { repeatPassword = it },
                        label = stringResource(R.string.webdav_repeat_password),
                        uiMode = uiMode,
                        keyboardType = KeyboardType.Password,
                        password = true,
                        enabled = !busy,
                        index = 4,
                        count = 8
                    )
                    SettingsPreference(
                        entry = SettingsEntry.Switch(
                            id = "webdav_include_api_keys",
                            titleRes = R.string.webdav_include_api_keys,
                            enabled = !busy,
                            checked = includeApiKeys,
                            onCheckedChange = { includeApiKeys = it }
                        ),
                        index = 5, count = 8
                    )
                    BackupActionPreference(
                        id = "webdav_device_upload",
                        titleRes = R.string.webdav_device_upload,
                        icon = Icons.Rounded.Upload,
                        enabled = !busy,
                        index = 6,
                        count = 8,
                        onClick = ::uploadDevice
                    )
                    BackupActionPreference(
                        id = "webdav_device_restore",
                        titleRes = R.string.webdav_device_restore,
                        icon = Icons.Rounded.Download,
                        enabled = !busy,
                        index = 7,
                        count = 8,
                        onClick = ::restoreDevice
                    )
                }
            }

            item("webdav_clipboard") {
                BackupSection(uiMode = uiMode, titleRes = R.string.webdav_clipboard_title) {
                    BackupBodyText(stringResource(R.string.webdav_clipboard_description), uiMode)
                    BackupActionPreference(
                        id = "webdav_clipboard_upload",
                        titleRes = R.string.webdav_clipboard_upload,
                        icon = Icons.Rounded.Upload,
                        enabled = !busy,
                        index = 0,
                        count = 2,
                        onClick = ::confirmClipboardUpload
                    )
                    BackupActionPreference(
                        id = "webdav_clipboard_download",
                        titleRes = R.string.webdav_clipboard_download,
                        icon = Icons.Rounded.Download,
                        enabled = !busy,
                        index = 1,
                        count = 2,
                        onClick = ::downloadClipboard
                    )
                }
            }
        }
    }
}
