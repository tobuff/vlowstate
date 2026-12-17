// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VrmNotificationTopicParserTest {
    private val parser = VrmNotificationTopicParser()
    private val portalId = "portal-abc"

    @Test
    fun parsesObservedTopicsOfActivePortal() {
        val soc = parser.parse("N/$portalId/system/0/Dc/Battery/Soc", portalId)
        assertEquals(
            VrmNotificationTopic.BatterySoc(
                portalId,
                "N/$portalId/system/0/Dc/Battery/Soc",
            ),
            soc,
        )

        val batteryPower = parser.parse("N/$portalId/system/0/Dc/Battery/Power", portalId)
        assertEquals(
            VrmNotificationTopic.BatteryPower(
                portalId,
                "N/$portalId/system/0/Dc/Battery/Power",
            ),
            batteryPower,
        )

        val batteryTemperature = parser.parse(
            "N/$portalId/system/0/Dc/Battery/Temperature",
            portalId,
        )
        assertEquals(
            VrmNotificationTopic.BatteryTemperature(
                portalId,
                "N/$portalId/system/0/Dc/Battery/Temperature",
            ),
            batteryTemperature,
        )

        val pvAc = parser.parse("N/$portalId/pvinverter/20/Ac/Power", portalId)
        assertEquals(
            VrmNotificationTopic.PvAcPower(
                portalId,
                "N/$portalId/pvinverter/20/Ac/Power",
                "20",
            ),
            pvAc,
        )

        val pvAcOtherInstance = parser.parse("N/$portalId/pvinverter/7/Ac/Power", portalId)
        assertEquals(
            "7",
            (pvAcOtherInstance as VrmNotificationTopic.PvAcPower).deviceInstance,
        )

        val pvDc = parser.parse("N/$portalId/system/0/Dc/Pv/Power", portalId)
        assertEquals(
            VrmNotificationTopic.PvDcPower(
                portalId,
                "N/$portalId/system/0/Dc/Pv/Power",
            ),
            pvDc,
        )

        val consumption = parser.parse("N/$portalId/system/0/Ac/Consumption/L1/Power", portalId)
        assertEquals(
            VrmNotificationTopic.ConsumptionPhasePower(
                portalId,
                "N/$portalId/system/0/Ac/Consumption/L1/Power",
                "L1",
            ),
            consumption,
        )

        val grid = parser.parse("N/$portalId/grid/40/Ac/Power", portalId)
        assertEquals(
            VrmNotificationTopic.GridAcPower(
                portalId,
                "N/$portalId/grid/40/Ac/Power",
                "40",
            ),
            grid,
        )

        val gridPhase = parser.parse("N/$portalId/system/0/Ac/Grid/L3/Power", portalId)
        assertEquals(
            VrmNotificationTopic.GridPhasePower(
                portalId,
                "N/$portalId/system/0/Ac/Grid/L3/Power",
                "L3",
            ),
            gridPhase,
        )
    }

    @Test
    fun rejectsForeignPortalWriteReadAndBroadTopics() {
        assertNull(parser.parse("N/other/system/0/Dc/Battery/Soc", portalId))
        assertNull(parser.parse("W/$portalId/system/0/Dc/Battery/Soc", portalId))
        assertNull(parser.parse("R/$portalId/keepalive", portalId))
        assertNull(parser.parse("N/$portalId/#", portalId))
        assertNull(parser.parse("N/$portalId/+/0/Dc/Battery/Soc", portalId))
        assertNull(parser.parse("N/$portalId/system/0/Dc/Battery/Soc/+", portalId))
    }

    @Test
    fun rejectsUnknownAndMalformedTopics() {
        val invalid = listOf(
            "",
            "N/$portalId",
            "N//system/0/Dc/Battery/Soc",
            "N/$portalId/system/0/Dc/Battery/Soc/",
            "N/$portalId/system/0/Dc/Battery/Voltage",
            "N/$portalId/system/0/Ac/Consumption/L4/Power",
            "N/$portalId/system/0/Ac/Consumption/L1/Voltage",
            "N/$portalId/grid/abc/Ac/Power",
            "N/$portalId/grid/40/Ac/Voltage",
            "N/$portalId/pvinverter/20/Ac/Voltage",
            "N/$portalId/system/0/Dc/Pv/Voltage",
            "N/$portalId/system/0/Dc/Battery/Soc extra",
            "N/$portalId/system/0/Dc/Battery/Soc\n",
        )
        for (topic in invalid) {
            assertNull("Topic muss abgelehnt werden: $topic", parser.parse(topic, portalId))
        }
        assertNull(parser.parse("N/$portalId/system/0/Dc/Battery/Soc", "portal/#"))
    }

    @Test
    fun filterValidation_onlyAllowsInstallationBoundNotificationFilters() {
        for (filter in VrmMqttConfig.topicFiltersForPortal(portalId)) {
            assertTrue(parser.isAllowedFilter(filter, portalId))
        }
        assertFalse(parser.isAllowedFilter("N/$portalId/#", portalId))
        assertFalse(parser.isAllowedFilter("N/other/system/0/Dc/Battery/Soc", portalId))
        assertFalse(parser.isAllowedFilter("W/$portalId/system/0/Dc/Battery/Soc", portalId))
        assertFalse(parser.isAllowedFilter("R/$portalId/keepalive", portalId))
        assertFalse(parser.isAllowedFilter("N/$portalId/pvinverter/20/Ac/Power", portalId))
    }
}
