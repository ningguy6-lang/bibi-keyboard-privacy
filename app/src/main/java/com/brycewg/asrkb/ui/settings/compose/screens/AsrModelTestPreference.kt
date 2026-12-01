package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrModelTestResult
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.isLocalAsrVendor
import com.brycewg.asrkb.asr.testAsrModel
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.AsrVendorUi
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsMessageDialogState
import com.brycewg.asrkb.ui.settings.compose.components.SettingsPreference
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialog
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialogState
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode
import com.brycewg.asrkb.ui.settings.compose.model.SettingsEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun AsrModelTestPreference(uiMode: BibiUiMode, prefs: Prefs, vendor: AsrVendor) = key(vendor) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<AsrModelTestResult?>(null) }
    val name = AsrVendorUi.name(context, vendor)
    SettingsPreference(
        entry = SettingsEntry.Action(
            id = "model_test_title",
            titleRes = R.string.model_test_title,
            summaryRes = if (isLocalAsrVendor(vendor)) R.string.model_test_local_hint else R.string.model_test_cloud_hint,
            enabled = job == null,
            onClick = {
                if (job == null) job = scope.launch {
                    try {
                        result = testAsrModel(context, prefs, vendor)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        result = AsrModelTestResult(failure = context.getString(R.string.model_test_config))
                    } finally {
                        job = null
                    }
                }
            }
        ),
        index = 0,
        count = 1
    )
    job?.let { active ->
        SettingsProgressDialog(
            state = SettingsProgressDialogState(
                message = context.getString(R.string.model_test_running, name),
                cancelText = context.getString(R.string.btn_cancel),
                onCancel = { active.cancel() }
            ),
            uiMode = uiMode,
            onDismiss = { active.cancel() }
        )
    }
    result?.let { value ->
        val message = buildList {
            add(name)
            value.failure?.let { add(it) }
            value.totalMs?.let { add(context.getString(R.string.llm_test_timing_total, it)) }
            value.readyMs?.let { add(context.getString(R.string.model_test_ready, it)) }
            value.responseHeadersMs?.let { add(context.getString(R.string.model_test_headers, it)) }
            value.firstPartialMs?.let { add(context.getString(R.string.model_test_first_text, it)) }
            value.afterAudioMs?.let { add(context.getString(R.string.model_test_after_audio, it)) }
            value.requestMs?.let { add(context.getString(R.string.model_test_inference, it)) }
            value.preview?.let { add(context.getString(R.string.model_test_transcript, it)) }
        }.joinToString("\n")
        SettingsMessageDialog(
            state = SettingsMessageDialogState(
                title = context.getString(if (value.failure == null) R.string.llm_test_success_title else R.string.llm_test_failed_title),
                message = message,
                confirmText = context.getString(R.string.btn_confirm)
            ),
            uiMode = uiMode,
            onDismiss = { result = null }
        )
    }
}
