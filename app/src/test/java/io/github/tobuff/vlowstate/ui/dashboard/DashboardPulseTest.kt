// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardPulseTest {
    @Test
    fun pulseWaveStartsAndEndsAtZeroAndPeaksAtHalfPeriod() {
        assertEquals(0f, pulseWave(0L, 1_400L), 0.0001f)
        assertEquals(1f, pulseWave(700L, 1_400L), 0.0001f)
        assertEquals(0f, pulseWave(1_400L, 1_400L), 0.0001f)
        assertEquals(0f, pulseWave(0L, 0L), 0.0001f)
    }

    @Test
    fun pulseWaveHandlesNegativeAndLongElapsedValues() {
        assertTrue(pulseWave(-100L, 1_400L) in 0f..1f)
        assertTrue(pulseWave(Long.MAX_VALUE, 1_400L) in 0f..1f)
        assertEquals(pulseWave(0L, 1_400L), pulseWave(1_400L * 1_000L, 1_400L), 0.0001f)
    }

    @Test
    fun centerScalePulsesGentlyBetweenConfiguredBounds() {
        val samples = (0L..1_800L step 100L).map { centerPulseScale(it) }
        assertTrue(samples.all { it in 0.94f..1.06f })
        assertEquals(0.94f, centerPulseScale(0L), 0.0001f)
        assertEquals(1.06f, centerPulseScale(900L), 0.0001f)
    }

    @Test
    fun arrowAlphaPulsesBetweenConfiguredBounds() {
        val samples = (0L..1_400L step 100L).map { arrowPulseAlpha(it) }
        assertTrue(samples.all { it in 0.45f..1f })
        assertEquals(0.45f, arrowPulseAlpha(0L), 0.0001f)
        assertEquals(1f, arrowPulseAlpha(700L), 0.0001f)
    }

    @Test
    fun activeTilePulseIsGentlerThanCenterPulse() {
        val samples = (0L..1_600L step 100L).map { activeTilePulseScale(it) }
        assertTrue(samples.all { it in 0.975f..1.025f })
        assertEquals(0.975f, activeTilePulseScale(0L), 0.0001f)
        assertEquals(1.025f, activeTilePulseScale(800L), 0.0001f)
        val centerRange = centerPulseScale(900L) - centerPulseScale(0L)
        val tileRange = activeTilePulseScale(800L) - activeTilePulseScale(0L)
        assertTrue(tileRange < centerRange)
    }

    @Test
    fun animationUpdatesAtTenFramesPerSecond() {
        assertEquals(100L, DASHBOARD_PULSE_FRAME_DELAY_MS)
    }
}
