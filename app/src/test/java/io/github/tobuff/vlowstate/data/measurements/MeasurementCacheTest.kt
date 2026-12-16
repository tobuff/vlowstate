// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.measurements

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementPoint
import io.github.tobuff.vlowstate.domain.model.MeasurementSeries
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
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

        val wrongVersion = encoded.replace("\"version\":1", "\"version\":99")
        assertNull(MeasurementCacheCodec.decode(101L, wrongVersion))
    }

    @Test
    fun decode_incompleteEnvelope_returnsNull() {
        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                """{"version":1,"siteId":101,"freshnessMaxAgeMillis":2700000,"series":[]}""",
            ),
        )
        assertNull(
            MeasurementCacheCodec.decode(
                101L,
                """{"version":1,"siteId":101,"fetchedAtEpochMillis":1700001900000,"freshnessMaxAgeMillis":2700000}""",
            ),
        )
    }

    @Test
    fun decode_missingSeriesKeepsAvailableValuesAndOthersUnavailable() {
        val raw = """
            {
              "version": 1,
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
              "version": 1,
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
}
