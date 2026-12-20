// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.measurements

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementPoint
import io.github.tobuff.vlowstate.domain.model.MeasurementSeries
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
import io.github.tobuff.vlowstate.domain.model.MeasurementUnit
import io.github.tobuff.vlowstate.domain.model.SiteMeasurements
import io.github.tobuff.vlowstate.domain.model.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InMemoryMeasurementCacheStorage(
    private val values: MutableMap<Long, String> = mutableMapOf(),
    var writeSucceeds: Boolean = true,
) : MeasurementCacheStorage {
    var writeAttempts: Int = 0

    override fun read(siteId: Long): String? = values[siteId]

    override fun write(siteId: Long, payload: String): Boolean {
        writeAttempts++
        if (!writeSucceeds) return false
        values[siteId] = payload
        return true
    }

    override fun clear(siteId: Long): Boolean {
        values.remove(siteId)
        return true
    }

    fun payloadFor(siteId: Long): String? = values[siteId]

    fun put(siteId: Long, payload: String) {
        values[siteId] = payload
    }
}

class MeasurementCacheTest {
    private fun sampleData(): SiteMeasurements {
        val series = mapOf(
            DataPoint.BATTERY_SOC to MeasurementSeries(
                dataPoint = DataPoint.BATTERY_SOC,
                sourceCode = "bs",
                unit = MeasurementUnit.PERCENT,
                kind = MeasurementKind.AVERAGE_15_MIN,
                status = DataStatus.CURRENT,
                points = listOf(
                    MeasurementPoint(
                        timestamp = Timestamp.fromMillis(1_700_001_000_000L),
                        mean = 55.4,
                        min = 54.0,
                        max = 56.0,
                    ),
                ),
                windowSeconds = 900L,
            ),
            DataPoint.PV_POWER to MeasurementSeries(
                dataPoint = DataPoint.PV_POWER,
                sourceCode = "Pdc",
                unit = MeasurementUnit.WATT,
                kind = MeasurementKind.AVERAGE_15_MIN,
                status = DataStatus.UNAVAILABLE,
                points = emptyList(),
                windowSeconds = 900L,
            ),
        )
        return SiteMeasurements(
            siteId = 101L,
            snapshot = MeasurementSnapshot(series = series, unknownCodes = setOf("custom_mystery")),
            fetchedAt = Timestamp.fromMillis(1_700_001_900_000L),
            freshnessMaxAgeMillis = 45L * 60L * 1000L,
        )
    }

    @Test
    fun encodeDecode_roundTripsAllFields() {
        val original = sampleData()
        val encoded = MeasurementCacheCodec.encode(original)

        val decoded = MeasurementCacheCodec.decode(101L, encoded)

        assertEquals(original, decoded)
    }

    @Test
    fun decode_corruptedJson_returnsNull() {
        assertNull(MeasurementCacheCodec.decode(101L, "{kaputte cache-daten"))
        assertNull(MeasurementCacheCodec.decode(101L, "[/]"))
        assertNull(MeasurementCacheCodec.decode(101L, ""))
    }

    @Test
    fun decode_wrongVersionOrSiteId_returnsNull() {
        val encoded = MeasurementCacheCodec.encode(sampleData())
        assertNull(MeasurementCacheCodec.decode(202L, encoded))

        val wrongVersion = encoded.replace("\"version\":3", "\"version\":99")
        assertNull(MeasurementCacheCodec.decode(101L, wrongVersion))
    }

    @Test
    fun decode_incompleteEnvelope_returnsNull() {
        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                """{"version":2,"siteId":101,"freshnessMaxAgeMillis":2700000,"series":[]}""",
            ),
        )
        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                """{"version":2,"siteId":101,"fetchedAtEpochMillis":1700001900000,"freshnessMaxAgeMillis":2700000}""",
            ),
        )
    }

    @Test
    fun decode_missingSeriesKeepsAvailableValuesAndOthersUnavailable() {
        val raw = """
            {
              "version": 2,
              "siteId": 101,
              "fetchedAtEpochMillis": 1700001900000,
              "freshnessMaxAgeMillis": 2700000,
              "series": [
                {
                  "dataPoint": "BATTERY_SOC",
                  "sourceCode": "bs",
                  "kind": "AVERAGE_15_MIN",
                  "status": "CURRENT",
                  "windowSeconds": 900,
                  "points": [{"timestampMillis": 1700001000000, "mean": 55.4}]
                }
              ]
            }
        """.trimIndent()

        val decoded = MeasurementCacheCodec.decode(101L, raw)

        assertEquals(55.4, decoded!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        val migrated = decoded.snapshot.series[DataPoint.BATTERY_SOC]!!
        assertEquals(MeasurementSource.VRM_REST_LIVE, migrated.source)
        assertNull(migrated.receivedAt)
        assertNull(migrated.latestValue)
        val pv = decoded.snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(DataStatus.UNAVAILABLE, pv.status)
        assertNull(pv.value)
        val grid = decoded.snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, grid.status)
        assertNull(grid.value)
    }

    @Test
    fun decode_invalidSeriesEntries_returnsNullInsteadOfInvalidValues() {
        val base = """
            {
              "version": 2,
              "siteId": 101,
              "fetchedAtEpochMillis": 1700001900000,
              "freshnessMaxAgeMillis": 2700000,
              "series": [
                {
                  "dataPoint": "BATTERY_SOC",
                  "sourceCode": "bs",
                  "kind": "AVERAGE_15_MIN",
                  "status": "CURRENT",
                  "windowSeconds": 900,
                  "points": [{"timestampMillis": 1700001000000, "mean": 55.4}]
                }
              ]
            }
        """.trimIndent()

        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                base.replace("\"status\": \"CURRENT\"", "\"status\": \"UNBEKANNT\""),
            ),
        )
        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                base.replace("\"mean\": 55.4", "\"mean\": \"kaputt\""),
            ),
        )
        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                base.replace("\"timestampMillis\": 1700001000000", "\"timestampMillis\": -1"),
            ),
        )
        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                base.replace(
                    "\"points\": [{\"timestampMillis\": 1700001000000, \"mean\": 55.4}]",
                    "\"points\": []",
                ),
            ),
        )
    }

    @Test
    fun encodeDecode_roundTripsMqttValueWithoutTimestamp() {
        val receivedAt = Timestamp.fromMillis(1_700_002_000_000L)
        val original = SiteMeasurements(
            siteId = 101L,
            snapshot = MeasurementSnapshot(
                series = mapOf(
                    DataPoint.BATTERY_SOC to MeasurementSeries(
                        dataPoint = DataPoint.BATTERY_SOC,
                        sourceCode = "N/portal/device/battery/0/Soc",
                        unit = MeasurementUnit.PERCENT,
                        kind = MeasurementKind.CURRENT,
                        status = DataStatus.CURRENT,
                        points = emptyList(),
                        source = MeasurementSource.VRM_MQTT,
                        receivedAt = receivedAt,
                        latestValue = 61.2,
                    ),
                    DataPoint.PV_POWER to MeasurementSeries(
                        dataPoint = DataPoint.PV_POWER,
                        sourceCode = "solar_yield",
                        unit = MeasurementUnit.WATT,
                        kind = MeasurementKind.CURRENT,
                        status = DataStatus.CURRENT,
                        points = listOf(
                            MeasurementPoint(
                                timestamp = Timestamp.fromMillis(1_700_001_000_000L),
                                mean = 1380.0,
                            ),
                        ),
                        source = MeasurementSource.VRM_REST_LIVE,
                        receivedAt = Timestamp.fromMillis(1_700_001_900_000L),
                    ),
                ),
            ),
            fetchedAt = Timestamp.fromMillis(1_700_001_900_000L),
            freshnessMaxAgeMillis = 45L * 60L * 1000L,
        )

        val decoded = MeasurementCacheCodec.decode(101L, MeasurementCacheCodec.encode(original))

        assertEquals(original, decoded)
        val soc = decoded!!.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(61.2, soc.value!!, 0.0001)
        assertNull(soc.timestamp)
        assertEquals(receivedAt, soc.receivedAt)
        assertEquals(MeasurementSource.VRM_MQTT, soc.source)
        val pv = decoded.snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(MeasurementSource.VRM_REST_LIVE, pv.source)
        assertEquals(Timestamp.fromMillis(1_700_001_000_000L), pv.timestamp)
    }

    @Test
    fun decode_legacyV2NeverBecomesMqtt() {
        val raw = """
            {
              "version": 2,
              "siteId": 101,
              "fetchedAtEpochMillis": 1700001900000,
              "freshnessMaxAgeMillis": 2700000,
              "series": [
                {
                  "dataPoint": "BATTERY_SOC",
                  "sourceCode": "bs",
                  "kind": "CURRENT",
                  "status": "CURRENT",
                  "points": [{"timestampMillis": 1700001000000, "mean": 55.4}]
                }
              ]
            }
        """.trimIndent()
        val decoded = MeasurementCacheCodec.decode(101L, raw)!!
        val series = decoded.snapshot.series[DataPoint.BATTERY_SOC]!!
        assertEquals(MeasurementSource.VRM_REST_LIVE, series.source)
        assertNull(series.receivedAt)
        assertNull(series.latestValue)
        assertEquals(55.4, series.latest().value!!, 0.0001)

        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                raw.replace("\"kind\": \"CURRENT\"", "\"kind\": \"CURRENT\", \"source\": \"VRM_MQTT\""),
            ),
        )
        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                raw.replace("\"kind\": \"CURRENT\"", "\"kind\": \"CURRENT\", \"latestValue\": 61.2"),
            ),
        )
    }

    @Test
    fun decode_v3MqttSeriesRequiresConsistentFieldsAndNeverInventsZero() {
        val validRaw = """
            {
              "version": 3,
              "siteId": 101,
              "fetchedAtEpochMillis": 1700001900000,
              "freshnessMaxAgeMillis": 2700000,
              "series": [
                {
                  "dataPoint": "BATTERY_SOC",
                  "sourceCode": "N/portal/device/battery/0/Soc",
                  "kind": "CURRENT",
                  "status": "CURRENT",
                  "source": "VRM_MQTT",
                  "receivedAtMillis": 1700002000000,
                  "latestValue": 61.2
                }
              ]
            }
        """.trimIndent()
        val decoded = MeasurementCacheCodec.decode(101L, validRaw)!!
        val soc = decoded.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(61.2, soc.value!!, 0.0001)
        assertNull(soc.timestamp)

        // MQTT mit Punkten, falscher Quelle, fehlendem latestValue oder
        // fehlendem Empfangszeitpunkt ist inkonsistent.
        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                validRaw.replace(
                    "\"latestValue\": 61.2",
                    "\"latestValue\": 61.2, \"points\": [{\"timestampMillis\": 1700001000000, \"mean\": 1.0}]",
                ),
            ),
        )
        assertNull(MeasurementCacheCodec.decode(101L, validRaw.replace("VRM_MQTT", "UNKNOWN")))
        assertNull(MeasurementCacheCodec.decode(101L, validRaw.replace("\"receivedAtMillis\": 1700002000000,", "")))
        assertNull(MeasurementCacheCodec.decode(101L, validRaw.replace("61.2", "\"kaputt\"")))

        // Status CURRENT ohne Wert wird als nicht verfügbar normalisiert und
        // ergibt ohne weitere nutzbare Reihe keinen Cache.
        val missingValue = validRaw.replace("\"latestValue\": 61.2", "\"latestValue\": null")
        assertNull(MeasurementCacheCodec.decode(101L, missingValue))
    }

    @Test
    fun decode_v3RestSeriesRejectsLatestValue() {
        val raw = """
            {
              "version": 3,
              "siteId": 101,
              "fetchedAtEpochMillis": 1700001900000,
              "freshnessMaxAgeMillis": 2700000,
              "series": [
                {
                  "dataPoint": "BATTERY_SOC",
                  "kind": "CURRENT",
                  "status": "CURRENT",
                  "source": "VRM_REST_LIVE",
                  "latestValue": 55.4,
                  "points": [{"timestampMillis": 1700001000000, "mean": 55.4}]
                }
              ]
            }
        """.trimIndent()
        assertNull(MeasurementCacheCodec.decode(101L, raw))
    }

    @Test
    fun encodeDecode_roundTripsStatsAverage15MinSeries() {
        val statsSeries = mapOf(
            DataPoint.BATTERY_SOC to MeasurementSeries(
                dataPoint = DataPoint.BATTERY_SOC,
                sourceCode = "bs",
                unit = MeasurementUnit.PERCENT,
                kind = MeasurementKind.AVERAGE_15_MIN,
                status = DataStatus.CURRENT,
                points = listOf(
                    MeasurementPoint(
                        timestamp = Timestamp.fromMillis(1_700_001_000_000L),
                        mean = 55.4,
                        min = 54.0,
                        max = 56.0,
                    ),
                ),
                windowSeconds = 900L,
                source = MeasurementSource.VRM_STATS,
            ),
        )
        val original = SiteMeasurements(
            siteId = 101L,
            snapshot = MeasurementSnapshot(series = statsSeries),
            fetchedAt = Timestamp.fromMillis(1_700_001_900_000L),
            freshnessMaxAgeMillis = 45L * 60L * 1000L,
        )

        val encoded = MeasurementCacheCodec.encode(original)
        val decoded = MeasurementCacheCodec.decode(101L, encoded)

        assertEquals(original, decoded)
        val series = decoded!!.snapshot.series[DataPoint.BATTERY_SOC]!!
        assertEquals(MeasurementKind.AVERAGE_15_MIN, series.kind)
        assertEquals(MeasurementSource.VRM_STATS, series.source)
        assertEquals(900L, series.windowSeconds)
        assertNull(series.latestValue)
    }

    @Test
    fun encodeDecode_roundTripsConsumptionPhases() {
        val phases = mapOf(
            "L1" to MeasurementSeries(
                dataPoint = DataPoint.CONSUMPTION,
                sourceCode = "N/portal/system/0/Ac/Consumption/L1/Power",
                unit = MeasurementUnit.WATT,
                kind = MeasurementKind.CURRENT,
                status = DataStatus.CURRENT,
                source = MeasurementSource.VRM_MQTT,
                receivedAt = Timestamp.fromMillis(1_700_001_900_000L),
                latestValue = 200.0,
            ),
            "L2" to MeasurementSeries(
                dataPoint = DataPoint.CONSUMPTION,
                sourceCode = "N/portal/system/0/Ac/Consumption/L2/Power",
                unit = MeasurementUnit.WATT,
                kind = MeasurementKind.CURRENT,
                status = DataStatus.CURRENT,
                source = MeasurementSource.VRM_MQTT,
                receivedAt = Timestamp.fromMillis(1_700_001_900_000L),
                latestValue = 300.0,
            ),
        )
        val original = SiteMeasurements(
            siteId = 101L,
            snapshot = MeasurementSnapshot(
                series = emptyMap(),
                consumptionPhaseSeries = phases,
            ),
            fetchedAt = Timestamp.fromMillis(1_700_001_900_000L),
            freshnessMaxAgeMillis = 45L * 60L * 1000L,
        )

        val encoded = MeasurementCacheCodec.encode(original)
        val decoded = MeasurementCacheCodec.decode(101L, encoded)

        assertEquals(200.0, decoded!!.snapshot.consumptionPhase("L1").value!!, 0.0001)
        assertEquals(300.0, decoded.snapshot.consumptionPhase("L2").value!!, 0.0001)
        assertEquals(DataStatus.UNAVAILABLE, decoded.snapshot.consumptionPhase("L3").status)
        assertNull(decoded.snapshot.consumptionPhase("L3").value)
    }
}
