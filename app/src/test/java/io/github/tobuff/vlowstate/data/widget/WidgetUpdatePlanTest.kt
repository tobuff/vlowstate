// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetUpdatePlanTest {
    @Test
    fun multipleWidgetsOfSameSiteShareOneFetchAndGridFeedOnlyForEnergyOverview() {
        val assignments = mapOf(
            1 to 101L,
            2 to 101L,
            3 to 101L,
        )
        val plans = WidgetUpdatePlan.build(
            activeWidgets = listOf(
                ActiveWidget(WidgetType.BATTERY, 1),
                ActiveWidget(WidgetType.SOLAR, 2),
                ActiveWidget(WidgetType.ENERGY_OVERVIEW, 3),
            ),
            assignedSiteIdOf = { assignments[it] },
            selectedSiteId = 202L,
        )

        assertEquals(1, plans.size)
        assertEquals(101L, plans.single().siteId)
        assertTrue(plans.single().needsGridImport)
    }

    @Test
    fun batteryAndSolarOnlyDoNotRequestGridImport() {
        val plans = WidgetUpdatePlan.build(
            activeWidgets = listOf(
                ActiveWidget(WidgetType.BATTERY, 1),
                ActiveWidget(WidgetType.SOLAR, 2),
            ),
            assignedSiteIdOf = { null },
            selectedSiteId = 101L,
        )

        assertEquals(1, plans.size)
        assertEquals(101L, plans.single().siteId)
        assertFalse(plans.single().needsGridImport)
    }

    @Test
    fun widgetAssignmentOverridesSelectedSiteAndFallsBackToDefault() {
        val assignments = mapOf(1 to 202L)
        val plans = WidgetUpdatePlan.build(
            activeWidgets = listOf(
                ActiveWidget(WidgetType.BATTERY, 1),
                ActiveWidget(WidgetType.SOLAR, 2),
                ActiveWidget(WidgetType.ENERGY_OVERVIEW, 3),
            ),
            assignedSiteIdOf = { assignments[it] },
            selectedSiteId = 101L,
        )

        assertEquals(2, plans.size)
        assertEquals(202L, plans[0].siteId)
        assertFalse(plans[0].needsGridImport)
        assertEquals(101L, plans[1].siteId)
        assertTrue(plans[1].needsGridImport)
    }

    @Test
    fun widgetsWithoutAssignmentOrSelectedSiteAreSkipped() {
        val plans = WidgetUpdatePlan.build(
            activeWidgets = listOf(
                ActiveWidget(WidgetType.BATTERY, 1),
                ActiveWidget(WidgetType.SOLAR, 2),
                ActiveWidget(WidgetType.BATTERY, 0),
                ActiveWidget(WidgetType.SOLAR, -4),
            ),
            assignedSiteIdOf = { null },
            selectedSiteId = null,
        )

        assertTrue(plans.isEmpty())
    }

    @Test
    fun distinctSitesGetSeparatePlansWithIndependentGridRequirement() {
        val assignments = mapOf(1 to 101L, 2 to 202L, 3 to 202L)
        val plans = WidgetUpdatePlan.build(
            activeWidgets = listOf(
                ActiveWidget(WidgetType.SOLAR, 1),
                ActiveWidget(WidgetType.BATTERY, 2),
                ActiveWidget(WidgetType.ENERGY_OVERVIEW, 3),
            ),
            assignedSiteIdOf = { assignments[it] },
            selectedSiteId = 303L,
        )

        assertEquals(2, plans.size)
        val first = plans.first { it.siteId == 101L }
        val second = plans.first { it.siteId == 202L }
        assertFalse(first.needsGridImport)
        assertTrue(second.needsGridImport)
    }
}
