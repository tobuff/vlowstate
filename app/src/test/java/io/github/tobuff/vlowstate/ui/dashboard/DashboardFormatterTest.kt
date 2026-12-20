// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.Measurement
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementSeries
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.MeasurementUnit
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
import io.github.tobuff.vlowstate.domain.model.SiteMeasurements
import io.github.tobuff.vlowstate.domain.model.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun formatValue_batteryPowerUsesWattsWithSign() {
        assertEquals(
            "450 W",
            DashboardFormatter.formatValue(measurement(DataPoint.BATTERY_POWER, 450.0), locale),
        )
        assertEquals(
            "-325 W",
            DashboardFormatter.formatValue(measurement(DataPoint.BATTERY_POWER, -325.4), locale),
        )
    }

    @Test
    fun formatBatteryTemperature_usesCelsiusAndHidesUnavailable() {
        assertEquals(
            "24,3 °C",
            DashboardFormatter.formatBatteryTemperature(
                measurement(DataPoint.BATTERY_TEMPERATURE, 24.3),
                locale,
            ),
        )
        assertNull(DashboardFormatter.formatBatteryTemperature(null, locale))
        assertNull(
            DashboardFormatter.formatBatteryTemperature(
                Measurement.unavailable(DataPoint.BATTERY_TEMPERATURE, MeasurementKind.CURRENT),
                locale,
            ),
        )
        assertEquals(
            DashboardFlowDirection.NONE,
            DashboardFormatter.flowDirection(
                DataPoint.BATTERY_TEMPERATURE,
                measurement(DataPoint.BATTERY_TEMPERATURE, 24.3),
            ),
        )
    }

    @Test
    fun batteryBars_onlyCountFullyChargedSixths() {
        assertEquals(0, DashboardFormatter.batteryBars(null))
        assertEquals(0, DashboardFormatter.batteryBars(0.0))
        assertEquals(0, DashboardFormatter.batteryBars(16.6))
        assertEquals(1, DashboardFormatter.batteryBars(16.7))
        assertEquals(1, DashboardFormatter.batteryBars(33.2))
        assertEquals(2, DashboardFormatter.batteryBars(33.4))
        assertEquals(4, DashboardFormatter.batteryBars(71.0))
        assertEquals(5, DashboardFormatter.batteryBars(99.9))
        assertEquals(6, DashboardFormatter.batteryBars(100.0))
        assertEquals(0, DashboardFormatter.batteryBars(-5.0))
    }

    @Test
    fun flowDirection_usesSignAndShowsArrowsOnlyAbove100Watts() {
        assertEquals(
            DashboardFlowDirection.NONE,
            DashboardFormatter.flowDirection(
                DataPoint.PV_POWER,
                measurement(DataPoint.PV_POWER, 100.0),
            ),
        )
        assertEquals(
            DashboardFlowDirection.TOWARD_CENTER,
            DashboardFormatter.flowDirection(
                DataPoint.PV_POWER,
                measurement(DataPoint.PV_POWER, 100.5),
            ),
        )
        assertEquals(
            DashboardFlowDirection.TOWARD_CENTER,
            DashboardFormatter.flowDirection(
                DataPoint.GRID_NET_POWER,
                measurement(DataPoint.GRID_NET_POWER, 120.0),
            ),
        )
        assertEquals(
            DashboardFlowDirection.AWAY_FROM_CENTER,
            DashboardFormatter.flowDirection(
                DataPoint.GRID_NET_POWER,
                measurement(DataPoint.GRID_NET_POWER, -120.0),
            ),
        )
        assertEquals(
            DashboardFlowDirection.AWAY_FROM_CENTER,
            DashboardFormatter.flowDirection(
                DataPoint.CONSUMPTION,
                measurement(DataPoint.CONSUMPTION, 250.0),
            ),
        )
        assertEquals(
            DashboardFlowDirection.AWAY_FROM_CENTER,
            DashboardFormatter.flowDirection(
                DataPoint.BATTERY_POWER,
                measurement(DataPoint.BATTERY_POWER, 450.0),
            ),
        )
        assertEquals(
            DashboardFlowDirection.TOWARD_CENTER,
            DashboardFormatter.flowDirection(
                DataPoint.BATTERY_POWER,
                measurement(DataPoint.BATTERY_POWER, -450.0),
            ),
        )
        assertEquals(
            DashboardFlowDirection.NONE,
            DashboardFormatter.flowDirection(
                DataPoint.BATTERY_POWER,
                measurement(DataPoint.BATTERY_POWER, -100.0),
            ),
        )
    }

    @Test
    fun flowDirection_unavailableValueShowsNoArrow() {
        val unavailable = Measurement.unavailable(
            DataPoint.BATTERY_POWER,
            MeasurementKind.CURRENT,
        )
        assertEquals(
            DashboardFlowDirection.NONE,
            DashboardFormatter.flowDirection(DataPoint.BATTERY_POWER, unavailable),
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
    fun formatValue_gridImportUsesKilowattHoursWithOneDecimal() {
        assertEquals(
            "0,0 kWh",
            DashboardFormatter.formatValue(measurement(DataPoint.GRID_IMPORT_ENERGY, 0.0), locale),
        )
        assertEquals(
            "1,2 kWh",
            DashboardFormatter.formatValue(measurement(DataPoint.GRID_IMPORT_ENERGY, 1.239), locale),
        )
    }

    @Test
    fun formatEnergyKwh_usesOneDecimalAndReturnsNullForMissing() {
        assertEquals("0,0 kWh", DashboardFormatter.formatEnergyKwh(0.0, locale))
        assertEquals("12,4 kWh", DashboardFormatter.formatEnergyKwh(12.36, locale))
        assertNull(DashboardFormatter.formatEnergyKwh(null, locale))
        assertNull(DashboardFormatter.formatEnergyKwh(Double.NaN, locale))
    }

    @Test
    fun formatEnergyKwhParts_splitsAtDecimalSeparatorForColumnAlignment() {
        val parts = requireNotNull(DashboardFormatter.formatEnergyKwhParts(1234.5, locale))
        assertEquals("1.234", parts.whole)
        assertEquals(",5 kWh", parts.fraction)
        val zero = requireNotNull(DashboardFormatter.formatEnergyKwhParts(0.0, locale))
        assertEquals("0", zero.whole)
        assertEquals(",0 kWh", zero.fraction)
        assertNull(DashboardFormatter.formatEnergyKwhParts(null, locale))
        assertNull(DashboardFormatter.formatEnergyKwhParts(Double.NaN, locale))
    }

    @Test
    fun batteryPowerSign_usesPlusAndMinusInsteadOfWords() {
        assertEquals("+", DashboardFormatter.batteryPowerSign(450.0))
        assertEquals("-", DashboardFormatter.batteryPowerSign(-325.4))
        assertEquals("", DashboardFormatter.batteryPowerSign(0.0))
        assertEquals("", DashboardFormatter.batteryPowerSign(0.5))
        assertEquals("", DashboardFormatter.batteryPowerSign(-0.5))
        assertNull(DashboardFormatter.batteryPowerSign(null))
        assertNull(DashboardFormatter.batteryPowerSign(Double.NaN))
    }

    @Test
    fun energyBarFraction_scalesAgainstLargestValueAndClamps() {
        assertEquals(1f, DashboardFormatter.energyBarFraction(2.0, 2.0), 0.0001f)
        assertEquals(0.5f, DashboardFormatter.energyBarFraction(1.0, 2.0), 0.0001f)
        assertEquals(0f, DashboardFormatter.energyBarFraction(0.0, 2.0), 0.0001f)
        assertEquals(0f, DashboardFormatter.energyBarFraction(null, 2.0), 0.0001f)
        assertEquals(0f, DashboardFormatter.energyBarFraction(1.0, 0.0), 0.0001f)
        assertEquals(0f, DashboardFormatter.energyBarFraction(1.0, null), 0.0001f)
        assertEquals(0f, DashboardFormatter.energyBarFraction(Double.NaN, 2.0), 0.0001f)
        assertEquals(1f, DashboardFormatter.energyBarFraction(3.0, 2.0), 0.0001f)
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

    @Test
    fun shouldShowConnecting_coversConnectionLossAndMissingCurrentValues() {
        val current = mapOf(
            DataPoint.PV_POWER to measurement(
                DataPoint.PV_POWER,
                1380.0,
                status = DataStatus.CURRENT,
            ),
        )
        val stale = mapOf(
            DataPoint.PV_POWER to measurement(
                DataPoint.PV_POWER,
                1380.0,
                status = DataStatus.STALE,
            ),
        )
        val now = 10_000L
        assertTrue(shouldShowConnecting(DashboardConnectionStatus.CONNECTING, current, now, now))
        assertTrue(shouldShowConnecting(DashboardConnectionStatus.RECONNECTING, current, now, now))
        assertFalse(shouldShowConnecting(DashboardConnectionStatus.LIVE, current, now, now))
        assertTrue(shouldShowConnecting(DashboardConnectionStatus.LIVE, stale, now, now))
        assertFalse(shouldShowConnecting(DashboardConnectionStatus.OFFLINE, current, now, now))
        assertTrue(shouldShowConnecting(DashboardConnectionStatus.OFFLINE, stale, now, now))
        assertTrue(shouldShowConnecting(DashboardConnectionStatus.RECONNECTING, emptyMap(), now, now))
        // Verbindung steht noch, aber die neuesten Informationen sind zu alt.
        assertFalse(
            shouldShowConnecting(
                DashboardConnectionStatus.LIVE,
                current,
                now - CONNECTING_AFTER_DATA_AGE_MILLIS,
                now,
            ),
        )
        assertTrue(
            shouldShowConnecting(
                DashboardConnectionStatus.LIVE,
                current,
                now - CONNECTING_AFTER_DATA_AGE_MILLIS - 1L,
                now,
            ),
        )
    }

    @Test
    fun newestLiveDataMillis_usesFetchedAtAndLatestMqttReceiveTime() {
        val fetchedAt = Timestamp.fromMillis(1_000L)
        val snapshot = MeasurementSnapshot(
            series = mapOf(
                DataPoint.PV_POWER to MeasurementSeries(
                    dataPoint = DataPoint.PV_POWER,
                    sourceCode = "N/123/pvinverter/1/Ac/Power",
                    unit = MeasurementUnit.WATT,
                    kind = MeasurementKind.CURRENT,
                    status = DataStatus.CURRENT,
                    source = MeasurementSource.VRM_MQTT,
                    receivedAt = Timestamp.fromMillis(4_000L),
                    latestValue = 500.0,
                ),
            ),
        )
        val site = SiteMeasurements(
            siteId = 1L,
            snapshot = snapshot,
            fetchedAt = fetchedAt,
            freshnessMaxAgeMillis = 60_000L,
        )
        assertEquals(4_000L, newestLiveDataMillis(site))
        val withoutMqtt = site.copy(snapshot = MeasurementSnapshot(emptyMap()))
        assertEquals(1_000L, newestLiveDataMillis(withoutMqtt))
    }

    @Test
    fun hasCurrentMeasurements_requiresAtLeastOneCurrentValue() {
        assertFalse(hasCurrentMeasurements(emptyMap()))
        assertFalse(
            hasCurrentMeasurements(
                mapOf(
                    DataPoint.PV_POWER to measurement(
                        DataPoint.PV_POWER,
                        1380.0,
                        status = DataStatus.STALE,
                    ),
                    DataPoint.BATTERY_SOC to Measurement.unavailable(
                        DataPoint.BATTERY_SOC,
                        MeasurementKind.CURRENT,
                    ),
                ),
            ),
        )
        assertTrue(
            hasCurrentMeasurements(
                mapOf(
                    DataPoint.PV_POWER to measurement(
                        DataPoint.PV_POWER,
                        1380.0,
                        status = DataStatus.STALE,
                    ),
                    DataPoint.CONSUMPTION to measurement(
                        DataPoint.CONSUMPTION,
                        0.0,
                        status = DataStatus.CURRENT,
                    ),
                ),
            ),
        )
    }
}
