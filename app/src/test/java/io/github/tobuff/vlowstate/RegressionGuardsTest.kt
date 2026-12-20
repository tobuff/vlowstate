// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regressionswächter für Neue Etappe H: Die Live-MQTT-Erweiterung darf
 * weder ein periodisches REST-Polling einführen noch den getrennten
 * 15-Minuten-Statistikpfad der künftigen Widgets von MQTT abhängig machen.
 */
class RegressionGuardsTest {
    private fun projectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("vlowstate-app/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Datei nicht gefunden: $relativePath (cwd=${File("").absolutePath})")
    }

    @Test
    fun dashboardAndRepositoryContainNoPeriodicRestPolling() {
        val paths = listOf(
            "src/main/java/io/github/tobuff/vlowstate/ui/dashboard/DashboardScreen.kt",
            "src/main/java/io/github/tobuff/vlowstate/ui/dashboard/DashboardController.kt",
            "src/main/java/io/github/tobuff/vlowstate/data/measurements/MeasurementRepository.kt",
        )
        val threeSecondInterval = Regex("""\b3_?000(?:L)?\b""")
        for (path in paths) {
            val source = projectFile(path).readText()
            assertFalse("$path: AUTO_REFRESH", source.contains("AUTO_REFRESH"))
            assertFalse("$path: delay(", source.contains("delay("))
            assertFalse("$path: while (", source.contains("while ("))
            assertFalse(
                "$path: 3-Sekunden-Intervall",
                threeSecondInterval.containsMatchIn(source),
            )
        }
    }

    @Test
    fun energyTextBlockRefreshIsLimitedToOneMinuteAndNotThreeSeconds() {
        val source = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/ui/dashboard/EnergySummaryRefresh.kt",
        ).readText()
        assertTrue(source.contains("60_000L"))
        assertFalse(source.contains("3_000"))
        assertFalse(source.contains("AUTO_REFRESH"))
        assertFalse("Kein 3-Sekunden-Intervall", Regex("""\b3_?000(?:L)?\b""").containsMatchIn(source))
    }

    @Test
    fun dashboardShowsConnectingWhenNoCurrentValueAndUsesLowFrequencyAnimation() {
        val screen = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/ui/dashboard/DashboardScreen.kt",
        ).readText()
        assertTrue(screen.contains("hasCurrentMeasurements(measurements)"))
        assertTrue(screen.contains("shouldShowConnecting("))
        assertTrue(screen.contains("CONNECTING_AFTER_DATA_AGE_MILLIS"))
        assertTrue(screen.contains("DashboardConnectionStatus.RECONNECTING"))
        assertTrue(screen.contains("ConnectingIndicator"))

        val visuals = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/ui/dashboard/DashboardVisuals.kt",
        ).readText()
        assertTrue(visuals.contains("DASHBOARD_PULSE_FRAME_DELAY_MS = 100L"))
        assertTrue(visuals.contains("delay(DASHBOARD_PULSE_FRAME_DELAY_MS)"))
        assertTrue(visuals.contains("LocalLifecycleOwner"))
        assertTrue(visuals.contains("Lifecycle.Event.ON_PAUSE"))
        assertTrue(visuals.contains("graphicsLayer"))
        assertFalse(visuals.contains("rememberInfiniteTransition"))
        assertFalse(visuals.contains("infiniteRepeatable"))
        assertFalse(visuals.contains("animateFloat"))
        assertFalse(visuals.contains("withFrameNanos"))
    }

    @Test
    fun statsPathForWidgetsRemainsSeparateFromLiveMqtt() {
        val apiClient = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/data/vrm/VrmApiClient.kt",
        ).readText()
        assertTrue(apiClient.contains("installations/\$idSite/stats"))
        assertTrue(apiClient.contains("interval=15mins"))
        assertFalse(apiClient.contains("io.github.tobuff.vlowstate.data.live"))

        val statsTranslator = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/data/vrm/VrmStatsTranslator.kt",
        ).readText()
        assertTrue(statsTranslator.contains("MeasurementKind.AVERAGE_15_MIN"))
        assertTrue(statsTranslator.contains("MeasurementSource.VRM_STATS"))
        assertFalse(statsTranslator.contains("io.github.tobuff.vlowstate.data.live"))
        assertFalse(statsTranslator.lowercase().contains("mqtt"))
    }
}
