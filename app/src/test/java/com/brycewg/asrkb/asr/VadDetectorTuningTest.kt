// Modified for the independent BiBi Keyboard Privacy edition.
// VAD 判停灵敏度调参与设置入口的 JVM 回归测试。
package com.brycewg.asrkb.asr

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VadDetectorTuningTest {
    @Test
    fun defaultTuningUsesConfiguredSensitivityLevel() {
        val tuning = VadTuning.Default

        assertEquals(VadTuning.tuningForLevel(2), tuning)
        assertEquals(0.50f, tuning.threshold, 0.0001f)
        assertEquals(250, tuning.minSpeechMs)
        assertEquals(64, tuning.maxSpeechGapMs)
    }

    @Test
    fun eachSensitivityHasItsOwnThresholdAndUsesHysteresis() {
        val levels = (1..VadTuning.LEVELS).map { VadTuning.tuningForLevel(it) }
        assertEquals(listOf(0.60f, 0.50f, 0.40f), levels.map { it.threshold })
        levels.forEach { assertEquals(it.threshold - 0.15f, it.endThreshold, 0.0001f) }
    }

    @Test
    fun offlineFilteringRemainsIndependentOfRecordingSensitivity() {
        assertEquals(0.40f, VadTuning.SilenceFilter.threshold, 0.0001f)
        assertEquals(0.40f, VadTuning.SpeechBounds.threshold, 0.0001f)
        assertEquals(0.40f, VadTuning.SentenceBoundary.threshold, 0.0001f)
        assertEquals(250, VadTuning.SilenceFilter.minSpeechMs)
    }

    @Test
    fun sustainedSpeechResetsTheSilenceCountdown() {
        val endpoint = VadEndpoint(VadTuning.Default, 512)
        repeat(10) { endpoint.accept(1f, true) }
        repeat(8) { endpoint.accept(0f, true) }
        repeat(8) { endpoint.accept(1f, true) }
        repeat(10) { endpoint.accept(0f, true) }
        assertFalse(endpoint.ended)
        repeat(6) { endpoint.accept(0f, true) }
        assertTrue(endpoint.ended)
    }

    @Test
    fun silenceSettingsKeepWindowAndStopSensitivity() {
        val section = mainSource("ui/settings/compose/screens/AsrSilenceSection.kt")
        val route = mainSource("ui/settings/compose/screens/AsrSettingsRouteContent.kt")
        val input = mainSource("ui/settings/compose/screens/InputSettingsRouteContent.kt")
        val search = mainSource("ui/settings/search/SettingsSearchIndex.kt")

        assertTrue(section.contains("R.string.label_silence_window_ms"))
        assertTrue(section.contains("R.string.label_silence_sensitivity"))
        assertTrue(section.contains("onSensitivityChange"))
        assertTrue(route.contains("updateSilenceSensitivity"))
        assertTrue(search.contains("label_silence_sensitivity"))
        assertFalse(input.contains("R.string.label_waveform_sensitivity"))
        assertFalse(search.contains("label_waveform_sensitivity"))
    }

    @Test
    fun sensitivityPreferenceStaysOutsideAppearanceBackup() {
        val prefs = mainSource("store/Prefs.kt")
        val backup = mainSource("store/PrefsBackup.kt")

        assertTrue(prefs.contains("var autoStopSilenceSensitivity: Int"))
        assertFalse(backup.contains("KEY_AUTO_STOP_SILENCE_SENSITIVITY"))
    }

    private fun mainSource(relativePath: String): String {
        val root = File(System.getProperty("user.dir") ?: error("user.dir is unavailable"))
        return File(root, "src/main/java/com/brycewg/asrkb/$relativePath").readText()
    }
}
