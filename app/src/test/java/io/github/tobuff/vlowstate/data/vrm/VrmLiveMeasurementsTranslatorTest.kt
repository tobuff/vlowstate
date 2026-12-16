// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.vrm

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementUnit
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VrmLiveMeasurementsTranslatorTest {
    private fun entry(
        code: String,
        rawValue: Any? = null,
        timestamp: Any? = null,
    ): VrmExtendedAttribute = VrmExtendedAttribute(
        code = code,
        rawValue = when (rawValue) {
            null -> null
            is Boolean -> JsonPrimitive(rawValue)
            is Number -> JsonPrimitive(rawValue)
            else -> JsonPrimitive(rawValue.toString())
        },
        timestamp = when (timestamp) {
            null -> null
            is Number -> JsonPrimitive(timestamp)
            else -> JsonPrimitive(timestamp.toString())
        },
    )

    @Test
    fun translate_mapsLiveValuesFromExtendedWithSecondsTimestamps() {
        val installation = VrmInstallation(
            idSite = 101,
            name = "Beispielanlage",
            lastTimestamp = 1700001000L,
            extended = listOf(
                entry("bs", "55.4", "1700001000"),
                entry("consumption", 810.0, 1700001000),
                entry("solar_yield", 1380.0, 1700001000),
                entry("from_to_grid", -20.1, 1700001000),
                VrmExtendedAttribute(code = "Pdc", rawValue = JsonPrimitive(false)),
                entry("custom_mystery", 42, 1700001000),
            ),
        )

        val snapshot = VrmLiveMeasurementsTranslator.translate(installation)

        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(55.4, soc.value!!, 0.0001)
        assertEquals("bs", soc.sourceCode)
        assertEquals(MeasurementUnit.PERCENT, soc.unit)
        assertEquals(MeasurementKind.CURRENT, soc.kind)
        assertEquals(DataStatus.CURRENT, soc.status)
        assertEquals(Timestamp.fromMillis(1700001000000L), soc.timestamp)
        assertNull(soc.windowSeconds)

        val pv = snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(1380.0, pv.value!!, 0.0001)
        assertEquals("solar_yield", pv.sourceCode)

        val consumption = snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(810.0, consumption.value!!, 0.0001)
        assertEquals("consumption", consumption.sourceCode)

        val net = snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals(-20.1, net.value!!, 0.0001)
        assertEquals("from_to_grid", net.sourceCode)
        assertEquals(MeasurementUnit.WATT, net.unit)

        assertEquals(DataStatus.UNAVAILABLE, snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY).status)
        assertEquals(DataStatus.UNAVAILABLE, snapshot.measurement(DataPoint.GRID_EXPORT_ENERGY).status)
        assertTrue("custom_mystery" in snapshot.unknownCodes)
    }

    @Test
    fun translate_fallbackCodesAndRealZeroAreValidValues() {
        val installation = VrmInstallation(
            idSite = 101,
            extended = listOf(
                entry("bs", 0, 1700001000),
                entry("Pdc", 123.4, 1700001000),
                entry("solar_yield", false, 1700001000),
                entry("ac_loads", "0", 1700001000),
                entry("grid_meter", 5.5, 1700001000),
            ),
        )

        val snapshot = VrmLiveMeasurementsTranslator.translate(installation)

        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(0.0, soc.value!!, 0.0001)
        assertEquals(DataStatus.CURRENT, soc.status)

        val pv = snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(123.4, pv.value!!, 0.0001)
        assertEquals("Pdc", pv.sourceCode)

        val consumption = snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(0.0, consumption.value!!, 0.0001)
        assertEquals("ac_loads", consumption.sourceCode)
        assertEquals(DataStatus.CURRENT, consumption.status)

        val net = snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals(5.5, net.value!!, 0.0001)
        assertEquals("grid_meter", net.sourceCode)
    }

    @Test
    fun translate_missingAndUnavailableValuesStayUnavailable() {
        val installation = VrmInstallation(
            idSite = 101,
            lastTimestamp = 1700001000L,
            extended = listOf(
                entry("bs", false, 1700001000),
                VrmExtendedAttribute(
                    code = "solar_yield",
                    rawValue = JsonNull,
                    timestamp = JsonPrimitive(1700001000),
                ),
                entry("consumption", "   ", 1700001000),
            ),
        )

        val snapshot = VrmLiveMeasurementsTranslator.translate(installation)

        for (point in listOf(
            DataPoint.BATTERY_SOC,
            DataPoint.PV_POWER,
            DataPoint.CONSUMPTION,
            DataPoint.GRID_NET_POWER,
        )) {
            val measurement = snapshot.measurement(point)
            assertEquals("Status für $point", DataStatus.UNAVAILABLE, measurement.status)
            assertNull("Wert für $point", measurement.value)
            assertEquals(MeasurementKind.CURRENT, measurement.kind)
        }
        assertEquals(
            DataStatus.UNAVAILABLE,
            VrmLiveMeasurementsTranslator.translate(VrmInstallation(idSite = 101))
                .measurement(DataPoint.BATTERY_SOC).status,
        )
    }

    @Test
    fun translate_missingTimestampFallsBackToLastTimestamp() {
        val installation = VrmInstallation(
            idSite = 101,
            lastTimestamp = 1700001000L,
            extended = listOf(entry("bs", 55, null)),
        )

        val snapshot = VrmLiveMeasurementsTranslator.translate(installation)

        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(55.0, soc.value!!, 0.0001)
        assertEquals(Timestamp.fromMillis(1700001000000L), soc.timestamp)
        assertEquals(DataStatus.CURRENT, soc.status)

        val withoutAnyTimestamp = VrmInstallation(
            idSite = 101,
            extended = listOf(entry("bs", 55, null)),
        )
        val invalid = VrmLiveMeasurementsTranslator.translate(withoutAnyTimestamp)
            .measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.INVALID, invalid.status)
        assertNull(invalid.value)
    }

    @Test
    fun translate_invalidValueAndDuplicateCodeBecomeInvalidWithoutCrash() {
        val malformed = VrmInstallation(
            idSite = 101,
            extended = listOf(entry("bs", "keine-zahl", 1700001000)),
        )
        val invalidSoc = VrmLiveMeasurementsTranslator.translate(malformed)
            .measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.INVALID, invalidSoc.status)
        assertNull(invalidSoc.value)

        val duplicate = VrmInstallation(
            idSite = 101,
            extended = listOf(
                entry("solar_yield", 1000.0, 1700001000),
                entry("solar_yield", 1100.0, 1700001000),
            ),
        )
        val invalidPv = VrmLiveMeasurementsTranslator.translate(duplicate)
            .measurement(DataPoint.PV_POWER)
        assertEquals(DataStatus.INVALID, invalidPv.status)
        assertNull(invalidPv.value)
    }
}
