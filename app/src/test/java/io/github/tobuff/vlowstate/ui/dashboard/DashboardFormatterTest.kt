// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.Measurement
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementUnit
import io.github.tobuff.vlowstate.domain.model.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

class DashboardFormatterTest {
    private val locale = Locale.GERMANY
    private val utc = ZoneOffset.UTC

    private fun measurement(
        dataPoint: DataPoint,
        value: Double?,
        status: DataStatus = DataStatus.CURRENT,
        unit: MeasurementUnit = dataPoint.unit,
    ): Measurement = Measurement(
        dataPoint = dataPoint,
        value = value,
        unit = unit,
        timestamp = if (value != null) Timestamp.fromMillis(1_700_001_900_000L) else null,
        kind = MeasurementKind.AVERAGE_15_MIN,
        status = status,
    )

    @Test
    fun formatValue_socUsesPercentWithoutDecimals() {
        val text = DashboardFormatter.formatValue(
            measurement(DataPoint.BATTERY_SOC, 55.4),
            locale,
        )
        assertEquals("55 %", text)
    }

    @Test
    fun formatValue_powerUsesWattsWithGrouping() {
        assertEquals(
            "1.380 W",
            DashboardFormatter.formatValue(measurement(DataPoint.PV_POWER, 1380.0), locale),
        )
        assertEquals(
            "810 W",
            DashboardFormatter.formatValue(measurement(DataPoint.CONSUMPTION, 810.0), locale),
        )
    }

    @Test
    fun formatValue_netPowerKeepsNegativeSign() {
        assertEquals(
            "-83 W",
            DashboardFormatter.formatValue(measurement(DataPoint.GRID_NET_POWER, -82.95), locale),
        )
        assertEquals(
            "23 W",
            DashboardFormatter.formatValue(measurement(DataPoint.GRID_NET_POWER, 22.59), locale),
        )
    }

    @Test
    fun formatValue_gridImportUsesKilowattHoursWithTwoDecimals() {
        assertEquals(
            "0,00 kWh",
            DashboardFormatter.formatValue(measurement(DataPoint.GRID_IMPORT_ENERGY, 0.0), locale),
        )
        assertEquals(
            "1,24 kWh",
            DashboardFormatter.formatValue(measurement(DataPoint.GRID_IMPORT_ENERGY, 1.239), locale),
        )
    }

    @Test
    fun formatValue_realZeroIsValidValueNotUnavailable() {
        assertEquals(
            "0 W",
            DashboardFormatter.formatValue(measurement(DataPoint.PV_POWER, 0.0), locale),
        )
        assertEquals(
            "0 W",
            DashboardFormatter.formatValue(measurement(DataPoint.CONSUMPTION, 0.0), locale),
        )
    }

    @Test
    fun formatValue_staleValidValueIsShown() {
        assertEquals(
            "55 %",
            DashboardFormatter.formatValue(
                measurement(DataPoint.BATTERY_SOC, 55.4, status = DataStatus.STALE),
                locale,
            ),
        )
    }

    @Test
    fun formatValue_unavailableUnknownInvalidReturnNull() {
        val unavailable = Measurement.unavailable(DataPoint.BATTERY_SOC, MeasurementKind.AVERAGE_15_MIN)
        assertNull(DashboardFormatter.formatValue(unavailable, locale))

        assertNull(
            DashboardFormatter.formatValue(
                measurement(DataPoint.PV_POWER, null, status = DataStatus.UNKNOWN),
                locale,
            ),
        )
        assertNull(
            DashboardFormatter.formatValue(
                measurement(DataPoint.CONSUMPTION, null, status = DataStatus.INVALID),
                locale,
            ),
        )
    }

    @Test
    fun displayStatus_mapsAllStatusesToThreeUniformStates() {
        assertEquals(DashboardDisplayStatus.CURRENT, DashboardFormatter.displayStatus(DataStatus.CURRENT))
        assertEquals(DashboardDisplayStatus.STALE, DashboardFormatter.displayStatus(DataStatus.STALE))
        assertEquals(DashboardDisplayStatus.UNAVAILABLE, DashboardFormatter.displayStatus(DataStatus.UNAVAILABLE))
        assertEquals(DashboardDisplayStatus.UNAVAILABLE, DashboardFormatter.displayStatus(DataStatus.UNKNOWN))
        assertEquals(DashboardDisplayStatus.UNAVAILABLE, DashboardFormatter.displayStatus(DataStatus.INVALID))
    }

    @Test
    fun formatTimestamp_usesLocalDateAndTimeIncludingSeconds() {
        assertEquals(
            "14.11.2023, 22:45:00",
            DashboardFormatter.formatTimestamp(1_700_001_900_000L, utc, locale),
        )
    }

    @Test
    fun formatValueTime_usesShortDateAndTimeIncludingSeconds() {
        assertEquals(
            "14.11., 22:45:00",
            DashboardFormatter.formatValueTime(1_700_001_900_000L, utc, locale),
        )
        assertEquals(
            "14.11., 22:45:23",
            DashboardFormatter.formatValueTime(1_700_001_923_000L, utc, locale),
        )
    }

    @Test
    fun formatTimestamp_respectsTimeZone() {
        assertEquals(
            "14.11.2023, 23:45:00",
            DashboardFormatter.formatTimestamp(1_700_001_900_000L, ZoneOffset.ofHours(1), locale),
        )
    }
}
