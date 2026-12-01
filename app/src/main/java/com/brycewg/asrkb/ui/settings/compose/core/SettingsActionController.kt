// Modified for the independent BiBi Keyboard Privacy edition.
/**
 * 设置页系统动作统一入口。
 *
 * 归属模块：ui/settings/compose/core
 */
package com.brycewg.asrkb.ui.settings.compose.core

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.AsrVendor
import com.brycewg.asrkb.asr.LlmVendor
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.ui.SettingsHostActivity
import com.brycewg.asrkb.ui.settings.search.SettingsSearchEntry
import com.brycewg.asrkb.ui.setup.OnboardingGuideActivity

class SettingsActionController(
    private val activity: SettingsHostActivity
) {
    private val prefs = Prefs(activity)

    fun hapticTap() {
        activity.hapticTapFromCompose()
    }

    fun startOneClickSetup() {
        activity.startOneClickSetupFromCompose()
    }

    fun showTestInput() {
        activity.showTestInputFromCompose()
    }

    fun showImePicker() {
        activity.showImePickerFromCompose()
    }

    fun openOnboardingGuide() {
        activity.startActivity(Intent(activity, OnboardingGuideActivity::class.java))
    }

    fun applySearchEntry(entry: SettingsSearchEntry) {
        entry.forceAsrVendorId?.let { prefs.asrVendor = AsrVendor.fromId(it) }
        entry.forceLlmVendorId?.let { prefs.llmVendor = LlmVendor.fromId(it) }
    }

    fun openUrl(url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Log.e(TAG, "Failed to open URL: no browser found", e)
            showSystemMessage(R.string.error_open_browser)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to open URL", e)
            showSystemMessage(R.string.error_open_browser)
        }
    }

    fun setDebugRecording(enabled: Boolean): Boolean {
        try {
            if (enabled) {
                DebugLogManager.start(activity)
                showSystemMessage(R.string.toast_debug_recording_started)
            } else {
                DebugLogManager.stop()
                showSystemMessage(R.string.toast_debug_recording_stopped)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed toggling debug recording", t)
            showSystemMessage(R.string.toast_debug_failed)
        }
        return DebugLogManager.isRecording()
    }

    fun buildLicensesText(): String? = try {
        buildString {
            append(activity.readAssetFile("licenses/project/NOTICE"))
            append("\n\n")
            append(activity.readAssetFile("licenses/project/LICENSE"))
            append("\n\n")
            append(activity.readAssetFile("licenses/sherpa-onnx-LICENSE"))
            append("\n\n")
            append("=".repeat(80))
            append("\n\n")
            append(activity.readAssetFile("licenses/SyncClipboard-LICENSE"))
            append("\n\n")
            append("=".repeat(80))
            append("\n\n")
            append(activity.readAssetFile("licenses/Phosphor-LICENSE"))
            append("\n\n")
            append("=".repeat(80))
            append("\n\n")
            append(activity.readAssetFile("licenses/Miuix-LICENSE"))
            append("\n\n")
            append("=".repeat(80))
            append("\n\n")
            append(activity.readAssetFile("licenses/WaveLineView-LICENSE"))
            append("\n\n")
            append("=".repeat(80))
            append("\n\n")
            append(activity.readAssetFile("licenses/SileroVAD-LICENSE"))
            append("\n\n")
            append(activity.readAssetFile("licenses/Foxlet-LICENSE"))
            append("\n\n")
            append(activity.readAssetFile("licenses/Tink-LICENSE"))
            append("\n\n")
            append(activity.readAssetFile("licenses/GTCRN-LICENSE"))
        }
    } catch (e: Throwable) {
        Log.e(TAG, "Failed to build licenses text", e)
        showSystemMessage(R.string.toast_debug_failed)
        null
    }

    private fun showSystemMessage(@StringRes messageRes: Int) {
        activity.showSystemActionDialogFromCompose(
            titleRes = R.string.settings_title,
            messageRes = messageRes
        )
    }

    private fun SettingsHostActivity.readAssetFile(fileName: String): String = try {
        assets.open(fileName).bufferedReader().use { it.readText() }
    } catch (e: Throwable) {
        Log.e(TAG, "Failed to read asset file: $fileName", e)
        "Error reading file: $fileName"
    }

    private companion object {
        private const val TAG = "SettingsActionController"
    }
}
