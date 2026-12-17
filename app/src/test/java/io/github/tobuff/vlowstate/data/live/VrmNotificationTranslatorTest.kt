// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementUnit
import io.github.tobuff.vlowstate.domain.model.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VrmNotificationTranslatorTest {
    private val translator = VrmNotificationTranslator()
    private val portalId = "portal-abc"
    private val receivedAt = Timestamp.fromMillis(1_700_001_900_000L)

    private fun translate(topic: String, payload: String): VrmNotificationTranslation =
        translator.translate(portalId, topic, payload, receivedAt)

    private fun update(topic: String, payload: String): LiveMeasurementUpdate {
        val result = translate(topic, payload)
        assertTrue("Erwartet Update, war $result", result is VrmNotificationTranslation.Update)
        return (result as VrmNotificationTranslation.Update).update
    }

    @Test
    fun numericValueAndZeroAreValidCurrentValues() {
        val socTopic = "N/$portalId/system/0/Dc/Battery/Soc"
        val soc = update(socTopic, """{"value":71.0}""")
        assertEquals(DataPoint.BATTERY_SOC, soc.dataPoint)
        assertEquals(71.0, soc.value!!, 0.0)
        assertEquals(MeasurementUnit.PERCENT, soc.unit)
        assertEquals(DataStatus.CURRENT, soc.status)
        assertEquals(socTopic, soc.topic)
        assertEquals(receivedAt, soc.receivedAt)

        val zero = update(socTopic, """{"value":0.0}""")
        assertEquals(0.0, zero.value!!, 0.0)
        assertEquals(DataStatus.CURRENT, zero.status)

        val integerZero = update(socTopic, """{"value":0}""")
        assertEquals(0.0, integerZero.value!!, 0.0)
        assertEquals(DataStatus.CURRENT, integerZero.status)
    }

    @Test
    fun nullAndEmptyPayloadMeanUnavailableNeverZero() {
        val topic = "N/$portalId/system/0/Dc/Battery/Soc"
        for (payload in listOf("""{"value":null}""", "null", "", "   ")) {
            val result = update(topic, payload)
            assertEquals("Payload: $payload", DataStatus.UNAVAILABLE, result.status)
            assertNull("Payload: $payload", result.value)
            assertEquals(DataPoint.BATTERY_SOC, result.dataPoint)
            assertEquals(MeasurementUnit.PERCENT, result.unit)
            assertEquals(receivedAt, result.receivedAt)
        }
    }

    @Test
    fun missingValueBrokenJsonAndNonNumericValuesAreIgnored() {
        val topic = "N/$portalId/system/0/Dc/Battery/Soc"
        assertEquals(
            VrmNotificationTranslation.Ignored(VrmNotificationIgnoreReason.MISSING_VALUE),
            translate(topic, """{"foo":1}"""),
        )
        assertEquals(
            VrmNotificationTranslation.Ignored(VrmNotificationIgnoreReason.INVALID_JSON),
            translate(topic, "{kaputt"),
        )
        assertEquals(
            VrmNotificationTranslation.Ignored(VrmNotificationIgnoreReason.INVALID_JSON),
            translate(topic, "[1,2,3]"),
        )
        for (payload in listOf(
            """{"value":"71"}""",
            """{"value":false}""",
            """{"value":true}""",
            """{"value":[]}""",
            """{"value":{}}""",
            """{"value":"abc"}""",
        )) {
            assertEquals(
                "Payload: $payload",
                VrmNotificationTranslation.Ignored(VrmNotificationIgnoreReason.NON_NUMERIC_VALUE),
                translate(topic, payload),
            )
        }
    }

    @Test
    fun unknownForeignWriteAndReadTopicsAreIgnored() {
        val ignored = VrmNotificationTranslation.Ignored(
            VrmNotificationIgnoreReason.UNSUPPORTED_OR_FOREIGN_TOPIC,
        )
        assertEquals(ignored, translate("N/other/system/0/Dc/Battery/Soc", """{"value":1}"""))
        assertEquals(ignored, translate("W/$portalId/system/0/Dc/Battery/Soc", """{"value":1}"""))
        assertEquals(ignored, translate("R/$portalId/keepalive", """{"value":1}"""))
        assertEquals(ignored, translate("N/$portalId/system/0/Dc/Battery/Voltage", """{"value":1}"""))
    }

    @Test
    fun batteryPowerPreservesChargeAndDischargeSign() {
        val topic = "N/$portalId/system/0/Dc/Battery/Power"
        val charging = update(topic, """{"value":450.5}""")
        assertEquals(DataPoint.BATTERY_POWER, charging.dataPoint)
        assertEquals(MeasurementUnit.WATT, charging.unit)
        assertEquals(450.5, charging.value!!, 0.0)
        assertEquals(DataStatus.CURRENT, charging.status)
        assertNull(charging.consumptionPhase)

        val discharging = update(topic, """{"value":-325.0}""")
        assertEquals(DataPoint.BATTERY_POWER, discharging.dataPoint)
        assertEquals(-325.0, discharging.value!!, 0.0)
        assertEquals(MeasurementUnit.WATT, discharging.unit)
    }

    @Test
    fun batteryTemperatureMapsToCelsiusAndHidesWhenUnavailable() {
        val topic = "N/$portalId/system/0/Dc/Battery/Temperature"
        val value = update(topic, """{"value":24.3}""")
        assertEquals(DataPoint.BATTERY_TEMPERATURE, value.dataPoint)
        assertEquals(MeasurementUnit.CELSIUS, value.unit)
        assertEquals(24.3, value.value!!, 0.0)
        assertEquals(DataStatus.CURRENT, value.status)
        assertNull(value.consumptionPhase)

        val unavailable = update(topic, """{"value":null}""")
        assertEquals(DataPoint.BATTERY_TEMPERATURE, unavailable.dataPoint)
        assertEquals(MeasurementUnit.CELSIUS, unavailable.unit)
        assertEquals(DataStatus.UNAVAILABLE, unavailable.status)
        assertNull(unavailable.value)
    }

    @Test
    fun mapsAllObservedTopicFamiliesToExistingDataPointsAndUnits() {
        val batteryPower = update(
            "N/$portalId/system/0/Dc/Battery/Power",
            """{"value":-120.0}""",
        )
        assertEquals(DataPoint.BATTERY_POWER, batteryPower.dataPoint)
        assertEquals(MeasurementUnit.WATT, batteryPower.unit)
        assertEquals(-120.0, batteryPower.value!!, 0.0)

        val pvAc = update("N/$portalId/pvinverter/20/Ac/Power", """{"value":0.0}""")
        assertEquals(DataPoint.PV_POWER, pvAc.dataPoint)
        assertEquals(MeasurementUnit.WATT, pvAc.unit)
        assertEquals(0.0, pvAc.value!!, 0.0)

        val pvDc = update("N/$portalId/system/0/Dc/Pv/Power", """{"value":123.4}""")
        assertEquals(DataPoint.PV_POWER, pvDc.dataPoint)
        assertEquals(123.4, pvDc.value!!, 0.0)

        val consumption = update(
            "N/$portalId/system/0/Ac/Consumption/L2/Power",
            """{"value":210.19}""",
        )
        assertEquals(DataPoint.CONSUMPTION, consumption.dataPoint)
        assertEquals(MeasurementUnit.WATT, consumption.unit)
        assertEquals(210.19, consumption.value!!, 0.0)
        assertEquals("L2", consumption.consumptionPhase)

        val grid = update("N/$portalId/grid/40/Ac/Power", """{"value":-18.52}""")
        assertEquals(DataPoint.GRID_NET_POWER, grid.dataPoint)
        assertEquals(MeasurementUnit.WATT, grid.unit)
        assertEquals(-18.52, grid.value!!, 0.0)

        val gridPhase = update(
            "N/$portalId/system/0/Ac/Grid/L1/Power",
            """{"value":18.52}""",
        )
        assertEquals(DataPoint.GRID_NET_POWER, gridPhase.dataPoint)
        assertEquals(18.52, gridPhase.value!!, 0.0)

        assertNull(pvAc.consumptionPhase)
        assertNull(pvDc.consumptionPhase)
        assertNull(grid.consumptionPhase)
        assertNull(gridPhase.consumptionPhase)
    }

    @Test
    fun duplicateMessagesProduceIdenticalUpdatesWithoutState() {
        val topic = "N/$portalId/system/0/Dc/Battery/Soc"
        val first = update(topic, """{"value":71.0}""")
        val second = update(topic, """{"value":71.0}""")
        assertEquals(first, second)

        val later = translator.translate(
            portalId,
            topic,
            """{"value":71.0}""",
            Timestamp.fromMillis(receivedAt.epochMillis + 1000L),
        ) as VrmNotificationTranslation.Update
        assertEquals(first.value, later.update.value)
        assertEquals(first.topic, later.update.topic)
        assertEquals(receivedAt.epochMillis + 1000L, later.update.receivedAt.epochMillis)
    }

    @Test
    fun extraFieldsAreIgnoredAndBytePayloadWorks() {
        val topic = "N/$portalId/system/0/Dc/Battery/Soc"
        val result = translator.translate(
            portalId,
            topic,
            """{"value":55.4,"timestamp":1700001000,"extra":"x"}""".toByteArray(),
            receivedAt,
        )
        assertTrue(result is VrmNotificationTranslation.Update)
        val update = (result as VrmNotificationTranslation.Update).update
        assertEquals(55.4, update.value!!, 0.0)
        assertEquals(DataStatus.CURRENT, update.status)
    }
}
