// Modified for the independent BiBi Keyboard Privacy edition.
/**
 * Compose AI 设置页后处理与 AI 编辑设置区块。
 *
 * 归属模块：ui/settings/compose/screens
 */
@file:Suppress("FunctionName")

package com.brycewg.asrkb.ui.settings.compose.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.brycewg.asrkb.R
import com.brycewg.asrkb.ui.settings.compose.core.BibiUiMode

@Composable
internal fun AiPostProcessSection(
    uiMode: BibiUiMode,
    postProcessEnabled: Boolean,
    typewriterEnabled: Boolean,
    skipUnderChars: Int,
    onPostProcessChange: (Boolean) -> Unit,
    onTypewriterChange: (Boolean) -> Unit,
    onSkipUnderCharsChange: (Int) -> Unit,
    onSkipUnderCharsFinished: () -> Unit
) {
    AiSection(uiMode = uiMode, titleRes = R.string.section_post_process_scope) {
        val itemCount = if (postProcessEnabled) 3 else 1
        AiSwitchPreference(
            id = "post_process_enabled",
            titleRes = R.string.label_ai_post_process_enabled,
            checked = postProcessEnabled,
            index = 0,
            count = itemCount,
            onCheckedChange = onPostProcessChange
        )
        if (postProcessEnabled) {
            AiSwitchPreference(
                id = "postproc_typewriter",
                titleRes = R.string.label_postproc_typewriter_enabled,
                checked = typewriterEnabled,
                index = 1,
                count = itemCount,
                onCheckedChange = onTypewriterChange
            )
            AiSliderPreference(
                titleRes = R.string.title_ai_skip_under,
                valueLabel = { it.toInt().coerceIn(0, 100).toString() },
                value = skipUnderChars.toFloat(),
                valueRange = 0f..100f,
                steps = 19,
                uiMode = uiMode,
                index = 2,
                count = itemCount,
                onValueChange = { value ->
                    onSkipUnderCharsChange(value.toInt().coerceIn(0, 100))
                },
                onValueChangeFinished = { onSkipUnderCharsFinished() }
            )
            AiBodyText(uiMode = uiMode, textRes = R.string.helper_ai_skip_under_chars)
        }
    }
}
