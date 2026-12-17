// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

class WidgetFormatterTest {
    private val german = Locale.GERMANY
    private val berlin = ZoneId.of("Europe/Berlin")

    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilli()

    @Test
    fun updateInterval_respectsWorkManagerMinimumOfFifteenMinutes() {
        assertTrue(WidgetFormatter.UPDATE_INTERVAL_MINUTES >= 15L)
    }

    @Test
    fun valueFormatting_usesGermanGroupingUnitsAndRejectsNonFiniteValues() {
        assertEquals("55 %", WidgetFormatter.formatBatterySoc(55.2, german))
        assertEquals("1.380 W", WidgetFormatter.formatPowerWatts(1380.0, german))
        assertEquals("0 W", WidgetFormatter.formatPowerWatts(0.0, german))
        assertEquals("-20 W", WidgetFormatter.formatPowerWatts(-20.0, german))
        assertNull(WidgetFormatter.formatBatterySoc(Double.NaN, german))
        assertNull(WidgetFormatter.formatPowerWatts(Double.POSITIVE_INFINITY, german))
    }

    @Test
    fun formatWindow_usesLocalTimeAndAddsDateOnDayChange() {
        assertEquals(
            "12:15–12:30",
            WidgetFormatter.formatWindow(
                ms("2026-12-17T12:15:00Z"),
                ms("2026-12-17T12:30:00Z"),
                ZoneOffset.UTC,
                german,
            ),
        )
        assertEquals(
            "23.12., 23:45–24.12., 00:00",
            WidgetFormatter.formatWindow(
                ms("2026-12-23T23:45:00Z"),
                ms("2026-12-24T00:00:00Z"),
                ZoneOffset.UTC,
                german,
            ),
        )
    }

    @Test
    fun formatWindow_respectsTimezoneAndDstShift() {
        assertEquals(
            "10:45–11:00",
            WidgetFormatter.formatWindow(
                ms("2026-12-17T09:45:00Z"),
                ms("2026-12-17T10:00:00Z"),
                berlin,
                german,
            ),
        )
        // Am 29.03.2026 springt Berlin von 02:00 auf 03:00 lokaler Zeit.
        assertEquals(
            "01:45–03:00",
            WidgetFormatter.formatWindow(
                ms("2026-03-29T00:45:00Z"),
                ms("2026-03-29T01:00:00Z"),
                berlin,
                german,
            ),
        )
    }

    @Test
    fun ageMinutes_roundsDownAndNeverNegative() {
        val now = ms("2026-12-17T10:07:00Z")
        assertEquals(4L, WidgetFormatter.ageMinutes(now, ms("2026-12-17T10:02:30Z")))
        assertEquals(0L, WidgetFormatter.ageMinutes(now, ms("2026-12-17T10:08:00Z")))
        assertEquals(0L, WidgetFormatter.ageMinutes(now, null))
    }
}
