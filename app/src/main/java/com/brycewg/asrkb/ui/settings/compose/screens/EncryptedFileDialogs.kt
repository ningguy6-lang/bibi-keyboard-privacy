package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.os.LocaleListCompat
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ime.layout.KeyboardLayoutBundle
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.ui.icon.applyAppIconColor
import com.brycewg.asrkb.ui.settings.backup.InvalidEncryptedFile
import com.brycewg.asrkb.ui.settings.backup.LocalDocuments
import com.brycewg.asrkb.ui.settings.compose.components.SettingsPreference
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsTextField
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberEncryptedFileActions(
    uiMode: BibiUiMode, layout: KeyboardLayoutBundle? = null,
    onLayoutOpened: (KeyboardLayoutBundle) -> Unit = {}
): (EncryptedFileAction) -> Unit {
    val context = LocalContext.current
    val prefs = remember(context) { Prefs(context) }
    val scope = rememberCoroutineScope()
    var active by rememberSaveable { mutableStateOf<EncryptedFileAction?>(null) }
    var source by rememberSaveable { mutableStateOf<Uri?>(null) }
    var destination by rememberSaveable { mutableStateOf<Uri?>(null) }
    var staged by rememberSaveable { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var preview by remember { mutableStateOf<OpenedFile.Diagnostics?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }

    fun finish() {
        active = null
        source = null
        destination = null
        staged = null
        error = null
    }
    fun message(id: Int) = Toast.makeText(context, id, Toast.LENGTH_LONG).show()
    val savePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(LocalDocuments.MIME)) { uri ->
        if (uri == null || active == null || staged == null) {
            if (uri != null) message(R.string.toast_export_failed)
            staged?.let { LocalDocuments.stagedFile(context, it).delete() }
            finish()
        } else destination = uri
    }
    val openPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || active?.isImport != true) finish() else source = uri
    }

    // A picker can outlive the activity. Only the ciphertext filename and document URIs are saveable.
    LaunchedEffect(staged, destination) {
        val name = staged ?: return@LaunchedEffect
        val uri = destination ?: return@LaunchedEffect
        val file = LocalDocuments.stagedFile(context, name)
        try {
            withContext(Dispatchers.IO) {
                val transfer = currentCoroutineContext()
                LocalDocuments.publish(context, file, uri) { transfer.ensureActive() }
                if (active == EncryptedFileAction.SaveDiagnostics) DebugLogManager.markExported(context)
            }
            message(R.string.file_saved)
        } catch (cancelled: CancellationException) {
            // The recreated activity resumes the copy from the same ciphertext.
            throw cancelled
        } catch (_: Exception) {
            message(R.string.toast_export_failed)
        }
        file.delete()
        finish()
    }

    fun submit(action: EncryptedFileAction, password: String, includeKeys: Boolean) {
        if (job != null) return
        error = null
        job = scope.launch {
            var temporary: File? = null
            try {
                when {
                    action.isImport -> {
                        val uri = requireNotNull(source)
                        val opened = withContext(Dispatchers.IO) {
                            val transfer = currentCoroutineContext()
                            val checkActive = { transfer.ensureActive() }
                            LocalDocuments.open(context, uri, action.readLimit, checkActive) { file ->
                                action.openFile(prefs, file, password, checkActive)
                            }
                        }
                        finish()
                        when (opened) {
                            OpenedFile.Device, OpenedFile.Appearance -> {
                                applyAppIconColor(context, prefs.appIconColor)
                                if (opened == OpenedFile.Device) AppCompatDelegate.setApplicationLocales(
                                    LocaleListCompat.forLanguageTags(prefs.appLanguageTag)
                                )
                                message(if (opened == OpenedFile.Device) R.string.webdav_device_restored else R.string.toast_import_success)
                            }
                            is OpenedFile.Layout -> {
                                onLayoutOpened(opened.bundle)
                                message(R.string.file_layout_loaded)
                            }
                            is OpenedFile.Diagnostics -> preview = opened
                        }
                    }
                    action == EncryptedFileAction.ShareDiagnostics -> {
                        val result = withContext(Dispatchers.IO) {
                            DebugLogManager.buildShareIntent(context, password).also {
                                if (it is DebugLogManager.ShareIntentResult.Success) temporary = it.file
                            }
                        }
                        when (result) {
                            is DebugLogManager.ShareIntentResult.Success -> {
                                context.startActivity(Intent.createChooser(result.intent, context.getString(action.title)))
                                temporary = null // The chosen app can now open its URI.
                                DebugLogManager.markExported(context)
                            }
                            is DebugLogManager.ShareIntentResult.Error -> {
                                if (result.error == DebugLogManager.ShareError.NoLog) throw DebugLogManager.NoLog()
                                throw IOException()
                            }
                        }
                        finish()
                    }
                    else -> {
                        val file = withContext(Dispatchers.IO) {
                            val transfer = currentCoroutineContext()
                            LocalDocuments.newFile(context).also {
                                temporary = it
                                action.writeFile(prefs, it, password, includeKeys, layout) { transfer.ensureActive() }
                            }
                        }
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
                        staged = file.name
                        savePicker.launch("${action.filePrefix}-$stamp.enc")
                        temporary = null
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: InvalidEncryptedFile) {
                error = R.string.file_unreadable
            } catch (_: DebugLogManager.NoLog) {
                finish()
                message(R.string.toast_debug_no_log)
            } catch (_: Exception) {
                staged = null
                error = if (action.isImport) R.string.toast_import_failed else R.string.toast_export_failed
            } finally {
                temporary?.delete()
                job = null
            }
        }
    }

    val action = active
    if (job != null || destination != null) {
        SettingsProgressDialog(
            state = SettingsProgressDialogState(
                message = stringResource(R.string.file_processing),
                cancelText = if (job != null) stringResource(android.R.string.cancel) else null,
                onCancel = {
                    job?.cancel()
                    finish()
                }
            ),
            uiMode = uiMode, onDismiss = {}
        )
    } else if (action != null && staged == null && (!action.isImport || source != null)) {
        FilePasswordDialog(action, uiMode, error, ::finish) { password, keys -> submit(action, password, keys) }
    }
    preview?.let { DiagnosticLogPreview(it) { preview = null } }

    return { selected ->
        if (active == null) {
            active = selected
            if (selected.isImport) {
                try { openPicker.launch(arrayOf("*/*")) } catch (_: Exception) {
                    finish()
                    message(R.string.toast_import_failed)
                }
            }
        }
    }
}

@Composable
private fun FilePasswordDialog(
    action: EncryptedFileAction, uiMode: BibiUiMode, error: Int?, onDismiss: () -> Unit,
    onConfirm: (String, Boolean) -> Unit
) {
    // A password is scoped to one attempt. Never put it in saved instance state or preferences.
    var password by remember(action) { mutableStateOf("") }
    var repeated by remember(action) { mutableStateOf("") }
    var keys by remember(action) { mutableStateOf(false) }
    val mismatch = !action.isImport && repeated.isNotEmpty() && repeated != password
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(action.title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (action == EncryptedFileAction.RestoreDevice) Text(stringResource(R.string.webdav_restore_confirmation))
                // Keep the text fields' own editing buffers out of Android's saved instance state.
                CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
                    SettingsTextField(
                        uiMode, password, { password = it }, stringResource(R.string.webdav_encryption_password),
                        modifier = Modifier.fillMaxWidth(), password = true, applyEdgePadding = false
                    )
                    if (!action.isImport) {
                        SettingsTextField(
                            uiMode, repeated, { repeated = it }, stringResource(R.string.file_repeat_password),
                            modifier = Modifier.fillMaxWidth(), password = true, applyEdgePadding = false
                        )
                    }
                }
                if (action == EncryptedFileAction.SaveDevice) {
                    SettingsPreference(SettingsEntry.Switch(id = "local_include_api_keys", titleRes = R.string.webdav_include_api_keys,
                        checked = keys, onCheckedChange = { keys = it }))
                }
                val errorText = if (mismatch) R.string.file_password_mismatch else error
                errorText?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(password, keys) },
                enabled = password.isNotBlank() && (action.isImport || password == repeated)) {
                Text(stringResource(if (action == EncryptedFileAction.RestoreDevice) R.string.btn_webdav_download else android.R.string.ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}

@Composable
private fun DiagnosticLogPreview(opened: OpenedFile.Diagnostics, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(stringResource(R.string.about_debug_title)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                items(opened.textBlocks) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } }
    )
}
