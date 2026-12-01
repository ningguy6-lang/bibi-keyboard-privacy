// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.ui.settings.compose.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderSectionsTest {
    @Test
    fun advancedParamsVisibilityDependsOnAvailableControls() {
        assertFalse(llmAdvancedParamsVisible(hasTemperature = false, hasReasoning = false))
        assertTrue(llmAdvancedParamsVisible(hasTemperature = true, hasReasoning = false))
        assertTrue(llmAdvancedParamsVisible(hasTemperature = false, hasReasoning = true))
        assertTrue(llmAdvancedParamsVisible(hasTemperature = true, hasReasoning = true))
    }

    @Test
    fun primaryItemCountsReplaceAdvancedControlsWithOneEntry() {
        assertEquals(
            3,
            sfFreeLlmPrimaryItemCount(
                presetModels = emptyList(),
                staticModels = emptyList(),
                sfModel = "",
                customModelInputVisible = false
            )
        )
        assertEquals(6, customLlmPrimaryItemCount(customModelInputVisible = false))
        assertEquals(7, customLlmPrimaryItemCount(customModelInputVisible = true))
    }
}
