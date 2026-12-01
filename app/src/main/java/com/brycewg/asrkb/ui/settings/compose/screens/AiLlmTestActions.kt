// Modified for the independent BiBi Keyboard Privacy edition.
/**
 * Compose AI 设置页 LLM 连通性测试动作。
 *
 * 归属模块：ui/settings/compose/screens
 */
package com.brycewg.asrkb.ui.settings.compose.screens

import android.content.Context
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.LlmPostProcessor
import com.brycewg.asrkb.asr.modelTestFailure
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.ui.settings.compose.components.SettingsProgressDialogState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun launchAiLlmTest(
    context: Context,
    coroutineScope: CoroutineScope,
    prefs: Prefs,
    sessionId: Long,
    flushPendingWrites: () -> Unit,
    onCancel: () -> Unit,
    isActiveSession: (Long) -> Boolean,
    onProcessorChange: (LlmPostProcessor?) -> Unit,
    onProgressChange: (SettingsProgressDialogState?) -> Unit,
    onSuccess: (LlmPostProcessor.LlmTestResult) -> Unit,
    onFailed: (String) -> Unit,
    onClear: (Long, SettingsProgressDialogState) -> Unit
): Job {
    flushPendingWrites()
    val progressState = SettingsProgressDialogState(
        message = context.getString(R.string.llm_test_running),
        cancelText = context.getString(R.string.btn_cancel),
        onCancel = onCancel
    )
    onProgressChange(progressState)

    return coroutineScope.launch {
        try {
            val processor = LlmPostProcessor()
            onProcessorChange(processor)
            val result = withContext(Dispatchers.IO) {
                processor.testConnectivity(prefs)
            }
            if (!isActive || !isActiveSession(sessionId)) return@launch
            if (result.ok) {
                onSuccess(result)
            } else {
                val message = if (result.message == "Model configuration is incomplete") {
                    context.getString(R.string.model_test_config)
                } else {
                    modelTestFailure(context, result.message, result.httpCode) + "\n" +
                        context.getString(R.string.llm_test_timing_total, result.totalMs)
                }
                onFailed(message)
            }
        } catch (_: CancellationException) {
        } catch (e: Exception) {
            if (!isActive || !isActiveSession(sessionId)) return@launch
            onFailed(modelTestFailure(context, e.message))
        } finally {
            onClear(sessionId, progressState)
        }
    }
}
