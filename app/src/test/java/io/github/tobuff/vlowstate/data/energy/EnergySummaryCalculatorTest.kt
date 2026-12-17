// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.energy

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementPoint
import io.github.tobuff.vlowstate.domain.model.MeasurementSeries
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
import io.github.tobuff.vlowstate.domain.model.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class EnergySummaryCalculatorTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val nowMillis = Instant.parse("2026-12-17T10:07:00Z").toEpochMilli()

    private fun millis(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun series(
        point: DataPoint,
        vararg points: Pair<String, Double>,
        status: DataStatus = DataStatus.CURRENT,
    ): MeasurementSeries = MeasurementSeries(
        dataPoint = point,
        sourceCode = point.apiCodes.firstOrNull(),
        unit = point.unit,
        kind = MeasurementKind.AVERAGE_15_MIN,
        status = status,
        points = points.map { (timestamp, value) ->
            MeasurementPoint(
                timestamp = Timestamp.fromMillis(millis(timestamp)),
                mean = value,
            )
        },
        windowSeconds = 900L,
        source = MeasurementSource.VRM_STATS,
    )

    @Test
    fun windowFor_coversLocalDayAndLast24HoursAlignedToQuarterHours() {
        val window = EnergySummaryCalculator.windowFor(nowMillis, berlin)

        assertEquals(millis("2026-12-17T10:00:00Z"), window.endMillis)
        // Letzte 24 h beginnen vor der lokalen Mitternacht (23:00 UTC).
        assertEquals(millis("2026-12-16T10:00:00Z"), window.startMillis)
        assertEquals(window.startMillis / 1000L, window.startSeconds)
        assertEquals(window.endMillis / 1000L, window.endSeconds)
    }

    @Test
    fun summarise_sumsCompleteBucketsAndExcludesRunningBucket() {
        val snapshot = MeasurementSnapshot(
            series = mapOf(
                DataPoint.SOLAR_YIELD_ENERGY to series(
                    DataPoint.SOLAR_YIELD_ENERGY,
                    "2026-12-16T22:45:00Z" to 1.0,
                    "2026-12-16T23:00:00Z" to 2.0,
                    "2026-12-17T09:30:00Z" to 3.0,
                    "2026-12-17T10:00:00Z" to 100.0,
                ),
                DataPoint.GRID_IMPORT_ENERGY to series(
                    DataPoint.GRID_IMPORT_ENERGY,
                    "2026-12-16T22:45:00Z" to 0.25,
                    "2026-12-16T23:00:00Z" to 0.0,
                    "2026-12-17T09:30:00Z" to 0.5,
                ),
            ),
        )

        val summary = EnergySummaryCalculator.summarise(snapshot, nowMillis, berlin)

        assertEquals(5.0, summary.sinceMidnight.solarYieldKwh!!, 0.0001)
        assertEquals(0.5, summary.sinceMidnight.gridImportKwh!!, 0.0001)
        assertNull(summary.sinceMidnight.consumptionKwh)

        assertEquals(6.0, summary.last24Hours.solarYieldKwh!!, 0.0001)
        assertEquals(0.75, summary.last24Hours.gridImportKwh!!, 0.0001)
        assertNull(summary.last24Hours.consumptionKwh)
    }

    @Test
    fun summarise_keepsRealZeroAndDoesNotFillMissingBuckets() {
        val snapshot = MeasurementSnapshot(
            series = mapOf(
                DataPoint.SOLAR_YIELD_ENERGY to series(
                    DataPoint.SOLAR_YIELD_ENERGY,
                    "2026-12-16T23:00:00Z" to 2.0,
                ),
                DataPoint.GRID_IMPORT_ENERGY to series(
                    DataPoint.GRID_IMPORT_ENERGY,
                    "2026-12-16T23:00:00Z" to 0.0,
                ),
            ),
        )

        val summary = EnergySummaryCalculator.summarise(snapshot, nowMillis, berlin)

        assertEquals(2.0, summary.sinceMidnight.solarYieldKwh!!, 0.0001)
        assertEquals(0.0, summary.sinceMidnight.gridImportKwh!!, 0.0)
    }

    @Test
    fun summarise_returnsNullWhenSeriesIsUnavailableOrHasNoCompleteBucket() {
        val snapshot = MeasurementSnapshot(
            series = mapOf(
                DataPoint.SOLAR_YIELD_ENERGY to series(
                    DataPoint.SOLAR_YIELD_ENERGY,
                    "2026-12-18T09:30:00Z" to 3.0,
                ),
                DataPoint.CONSUMPTION_ENERGY to series(
                    DataPoint.CONSUMPTION_ENERGY,
                    "2026-12-16T23:00:00Z" to 1.0,
                    status = DataStatus.UNAVAILABLE,
                ),
            ),
        )

        val summary = EnergySummaryCalculator.summarise(snapshot, nowMillis, berlin)

        assertNull(summary.sinceMidnight.solarYieldKwh)
        assertNull(summary.sinceMidnight.consumptionKwh)
        assertNull(summary.last24Hours.solarYieldKwh)
        assertNull(summary.last24Hours.consumptionKwh)
        assertNull(summary.sinceMidnight.gridImportKwh)
    }
}
