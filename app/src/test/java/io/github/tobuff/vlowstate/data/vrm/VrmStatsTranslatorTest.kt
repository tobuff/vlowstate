// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.vrm

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.MeasurementUnit
import io.github.tobuff.vlowstate.domain.model.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VrmStatsTranslatorTest {
    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/fixtures/$name")) {
            "Fixture fehlt: $name"
        }.readText()

    private fun success(raw: String): MeasurementSnapshot {
        val result = VrmStatsTranslator.translate(raw)
        assertTrue("Übersetzung fehlgeschlagen: $result", result is StatsTranslationResult.Success)
        return (result as StatsTranslationResult.Success).snapshot
    }

    @Test
    fun venusFixture_detectsRequiredPointsWithConfirmedUnitsAndLatestValues() {
        val snapshot = success(fixture("stats_venus_15min.json"))

        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(55.4, soc.value!!, 0.0001)
        assertEquals(MeasurementUnit.PERCENT, soc.unit)
        assertEquals(Timestamp.fromMillis(1700001000000), soc.timestamp)
        assertEquals(MeasurementKind.AVERAGE_15_MIN, soc.kind)
        assertEquals(DataStatus.CURRENT, soc.status)
        assertEquals(54.0, soc.min!!, 0.0001)
        assertEquals(56.0, soc.max!!, 0.0001)
        assertEquals("bs", soc.sourceCode)
        assertEquals(900L, soc.windowSeconds)

        val pv = snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(1380.0, pv.value!!, 0.0001)
        assertEquals(MeasurementUnit.WATT, pv.unit)
        assertEquals("solar_yield", pv.sourceCode)
        assertNull(pv.min)
        assertNull(pv.max)

        val consumption = snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(810.0, consumption.value!!, 0.0001)
        assertEquals(MeasurementUnit.WATT, consumption.unit)
        assertEquals("consumption", consumption.sourceCode)
        assertEquals(700.0, consumption.min!!, 0.0001)
        assertEquals(950.0, consumption.max!!, 0.0001)

        val netPower = snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals(-20.1, netPower.value!!, 0.0001)
        assertEquals(MeasurementUnit.WATT, netPower.unit)
        assertEquals("from_to_grid", netPower.sourceCode)

        val importEnergy = snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, importEnergy.status)
        assertNull(importEnergy.value)
        assertEquals(MeasurementUnit.KILOWATT_HOUR, importEnergy.unit)
        val exportEnergy = snapshot.measurement(DataPoint.GRID_EXPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, exportEnergy.status)
        assertNull(exportEnergy.value)

        assertTrue("custom_mystery" in snapshot.unknownCodes)
        assertEquals(DataStatus.UNKNOWN, snapshot.statusForCode("custom_mystery"))
        assertEquals(DataStatus.UNAVAILABLE, snapshot.statusForCode("does_not_exist"))
        assertEquals(DataStatus.CURRENT, snapshot.statusForCode("bs"))
    }

    @Test
    fun liveFeedFixture_separatesGridImportFromNetFlowAndKeepsMissingValuesNull() {
        val snapshot = success(fixture("stats_live_feed_15min.json"))

        assertEquals(55.2, snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)

        val gridImport = snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals("grid_history_from", gridImport.sourceCode)
        assertEquals(MeasurementUnit.KILOWATT_HOUR, gridImport.unit)
        assertEquals(DataStatus.CURRENT, gridImport.status)
        assertEquals(0.0, gridImport.value!!, 0.0001)

        val gridExport = snapshot.measurement(DataPoint.GRID_EXPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, gridExport.status)
        assertNull(gridExport.value)

        val gridNet = snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals(DataStatus.UNAVAILABLE, gridNet.status)
        assertNull(gridNet.value)

        val consumption = snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(DataStatus.UNAVAILABLE, consumption.status)
        assertNull(consumption.value)
        val pv = snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(DataStatus.UNAVAILABLE, pv.status)
        assertNull(pv.value)

        val totalConsumption = snapshot.measurement(DataPoint.CONSUMPTION_ENERGY)
        assertEquals("total_consumption", totalConsumption.sourceCode)
        assertEquals(MeasurementUnit.KILOWATT_HOUR, totalConsumption.unit)
        assertEquals(DataStatus.CURRENT, totalConsumption.status)
        assertEquals(0.195, totalConsumption.value!!, 0.0001)

        val totalSolar = snapshot.measurement(DataPoint.SOLAR_YIELD_ENERGY)
        assertEquals("total_solar_yield", totalSolar.sourceCode)
        assertEquals(MeasurementUnit.KILOWATT_HOUR, totalSolar.unit)
        assertEquals(DataStatus.CURRENT, totalSolar.status)
        assertEquals(0.362, totalSolar.value!!, 0.0001)

        assertEquals(DataStatus.CURRENT, snapshot.statusForCode("total_consumption"))
        assertEquals(DataStatus.CURRENT, snapshot.statusForCode("total_solar_yield"))
        assertTrue("total_consumption" !in snapshot.unknownCodes)
        assertTrue("total_solar_yield" !in snapshot.unknownCodes)
    }

    @Test
    fun netPowerOnly_doesNotPopulateGridImportOrExport() {
        val snapshot = success(
            """{"success":true,"records":{"from_to_grid":[[1700000100000,500.0],[1700001000000,-300.0]]}}""",
        )

        val net = snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals(-300.0, net.value!!, 0.0001)
        assertEquals(MeasurementUnit.WATT, net.unit)
        assertEquals("from_to_grid", net.sourceCode)

        val importEnergy = snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, importEnergy.status)
        assertNull(importEnergy.value)
        val exportEnergy = snapshot.measurement(DataPoint.GRID_EXPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, exportEnergy.status)
        assertNull(exportEnergy.value)
    }

    @Test
    fun gridMeterIsUsedOnlyWhenFromToGridIsUnavailable() {
        val snapshot = success(
            """{"success":true,"records":{"from_to_grid":false,"grid_meter":[[1700000100000,35.2]]}}""",
        )

        val net = snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals(35.2, net.value!!, 0.0001)
        assertEquals("grid_meter", net.sourceCode)
        assertEquals(DataStatus.UNAVAILABLE, snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY).status)
    }

    @Test
    fun falseNullMissingAndEmptyValuesRemainUnavailableAndNeverZero() {
        val snapshot = success(
            """
            {"success":true,"records":{
              "bs":false,
              "solar_yield":null,
              "consumption":[],
              "Pdc":false,
              "grid_history_from":false,
              "grid_history_to":null
            }}
            """.trimIndent(),
        )

        DataPoint.entries.forEach { point ->
            val measurement = snapshot.measurement(point)
            assertEquals("Status für $point", DataStatus.UNAVAILABLE, measurement.status)
            assertNull("Wert für $point", measurement.value)
        }
    }

    @Test
    fun zeroIsAValidMeasurement() {
        val snapshot = success(
            """
            {"success":true,"records":{
              "bs":[[1700000100000,0.0]],
              "consumption":[[1700000100000,0.0]],
              "grid_history_from":[[1700000100000,0.0]]
            }}
            """.trimIndent(),
        )

        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.CURRENT, soc.status)
        assertEquals(0.0, soc.value!!, 0.0)

        val consumption = snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(DataStatus.CURRENT, consumption.status)
        assertEquals(0.0, consumption.value!!, 0.0)

        val gridImport = snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals(DataStatus.CURRENT, gridImport.status)
        assertEquals(0.0, gridImport.value!!, 0.0)
    }

    @Test
    fun unknownCodesAreReportedAsUnknownWithoutCrashing() {
        val snapshot = success(
            """
            {"success":true,"records":{
              "mystery_code":[[1700000100000,42.0]],
              "another_unknown":false
            }}
            """.trimIndent(),
        )

        assertTrue(snapshot.unknownCodes.containsAll(listOf("mystery_code", "another_unknown")))
        assertEquals(DataStatus.UNKNOWN, snapshot.statusForCode("mystery_code"))
        assertEquals(DataStatus.UNKNOWN, snapshot.statusForCode("another_unknown"))
        assertEquals(DataStatus.UNAVAILABLE, snapshot.statusForCode("bs"))
        DataPoint.entries.forEach { point ->
            assertEquals(DataStatus.UNAVAILABLE, snapshot.measurement(point).status)
            assertNull(snapshot.measurement(point).value)
        }
    }

    @Test
    fun malformedValuesAreMarkedInvalid() {
        val snapshot = success(
            """
            {"success":true,"records":{
              "bs":[[1700000100000,"kein-wert"]],
              "consumption":[[1700000100000]],
              "grid_history_from":"kaputt",
              "solar_yield":[[1700000100000,100.0]]
            }}
            """.trimIndent(),
        )

        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.INVALID, soc.status)
        assertNull(soc.value)
        val consumption = snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(DataStatus.INVALID, consumption.status)
        assertNull(consumption.value)
        val gridImport = snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals(DataStatus.INVALID, gridImport.status)
        assertNull(gridImport.value)

        val pv = snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(DataStatus.CURRENT, pv.status)
        assertEquals(100.0, pv.value!!, 0.0)
    }

    @Test
    fun nullOrNonNumericMinMaxKeepTheSeriesValid() {
        val snapshot = success(
            """
            {"success":true,"records":{
              "bs":[[1700000100000,55.2,null,null]],
              "consumption":[[1700000100000,810.0,false,"kaputt"]],
              "solar_yield":[[1700000100000,1380.0]]
            }}
            """.trimIndent(),
        )

        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.CURRENT, soc.status)
        assertEquals(55.2, soc.value!!, 0.0001)
        assertNull(soc.min)
        assertNull(soc.max)

        val consumption = snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(DataStatus.CURRENT, consumption.status)
        assertEquals(810.0, consumption.value!!, 0.0001)
        assertNull(consumption.min)
        assertNull(consumption.max)
    }

    @Test
    fun invalidJsonAndApiErrorsReturnFailureInsteadOfCrashing() {
        assertEquals(
            StatsTranslationResult.Failure(TranslationError.INVALID_JSON),
            VrmStatsTranslator.translate("kein json"),
        )
        assertEquals(
            StatsTranslationResult.Failure(TranslationError.API_ERROR),
            VrmStatsTranslator.translate("""{"success":false,"errors":"boom"}"""),
        )
        assertEquals(
            StatsTranslationResult.Failure(TranslationError.INVALID_RESPONSE),
            VrmStatsTranslator.translate("""{"success":true,"records":"falsch"}"""),
        )
        assertEquals(
            StatsTranslationResult.Failure(TranslationError.INVALID_RESPONSE),
            VrmStatsTranslator.translate("""{"success":true,"records":[{"instance":0}]}"""),
        )
    }

    @Test
    fun missingRecordsAndEmptyResponseYieldUnavailableValuesWithoutCrashing() {
        val snapshot = success("""{"success":true}""")
        DataPoint.entries.forEach { point ->
            assertEquals(DataStatus.UNAVAILABLE, snapshot.measurement(point).status)
            assertNull(snapshot.measurement(point).value)
        }

        val empty = success("""{"success":true,"records":{}}""")
        DataPoint.entries.forEach { point ->
            assertEquals(DataStatus.UNAVAILABLE, empty.measurement(point).status)
        }
    }

    @Test
    fun instanceGroupedFixtureIsSupportedAndDuplicateCodesAreInvalid() {
        val snapshot = success(fixture("stats_instances.json"))

        assertEquals(55.2, snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        val net = snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals("from_to_grid", net.sourceCode)
        assertEquals(34.8, net.value!!, 0.0001)
        assertTrue("unknown_instance_code" in snapshot.unknownCodes)

        val duplicate = success(
            """
            {"success":true,"records":[
              {"instance":0,"stats":{"bs":[[1700000100000,55.2]]}},
              {"instance":1,"stats":{"bs":[[1700000100000,60.0]]}}
            ]}
            """.trimIndent(),
        )
        val soc = duplicate.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.INVALID, soc.status)
        assertNull(soc.value)
    }

    @Test
    fun differentInstallationConfigurationOnlyDeliversAvailableDataPoints() {
        val snapshot = success(
            """
            {"success":true,"records":{
              "consumption":[[1700000100000,0.0]],
              "Pdc":[[1700000100000,250.0]]
            }}
            """.trimIndent(),
        )

        assertEquals(DataStatus.UNAVAILABLE, snapshot.measurement(DataPoint.BATTERY_SOC).status)
        assertEquals(DataStatus.UNAVAILABLE, snapshot.measurement(DataPoint.GRID_NET_POWER).status)
        assertEquals(DataStatus.UNAVAILABLE, snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY).status)

        val consumption = snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(DataStatus.CURRENT, consumption.status)
        assertEquals(0.0, consumption.value!!, 0.0)

        val pv = snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(DataStatus.CURRENT, pv.status)
        assertEquals(250.0, pv.value!!, 0.0)
        assertEquals("Pdc", pv.sourceCode)
    }

    @Test
    fun freshnessMarksOnlyOldValidValuesAsStale() {
        val snapshot = success(
            """
            {"success":true,"records":{
              "bs":[[1700000100000,55.0]],
              "solar_yield":[[1700010000000,100.0]]
            }}
            """.trimIndent(),
        )
        val now = 1700010000000L
        val maxAgeMillis = 30 * 60 * 1000L

        val evaluated = snapshot.withFreshness(now, maxAgeMillis)

        val soc = evaluated.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.STALE, soc.status)
        assertEquals(55.0, soc.value!!, 0.0)
        assertEquals(Timestamp.fromMillis(1700000100000), soc.timestamp)
        assertEquals(DataStatus.STALE, evaluated.statusForCode("bs"))

        val pv = evaluated.measurement(DataPoint.PV_POWER)
        assertEquals(DataStatus.CURRENT, pv.status)
        assertEquals(DataStatus.CURRENT, evaluated.statusForCode("solar_yield"))

        val consumption = evaluated.measurement(DataPoint.CONSUMPTION)
        assertEquals(DataStatus.UNAVAILABLE, consumption.status)
        assertNull(consumption.value)
    }
}
