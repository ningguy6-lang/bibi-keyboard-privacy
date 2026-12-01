// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.ime

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardStateDiagnosticNameTest {
    @Test
    fun diagnosticNamesAreStableAcrossStateInstances() {
        val states = listOf(
            KeyboardState.Idle to "Idle",
            KeyboardState.Listening() to "Listening",
            KeyboardState.Processing to "Processing",
            KeyboardState.AiProcessing("raw") to "AiProcessing"
        )

        states.forEach { (state, expected) -> assertEquals(expected, state.diagnosticName) }
    }
}
