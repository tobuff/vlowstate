// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.widget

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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class WidgetMetricsCalculatorTest {
    private val nowMillis = Instant.parse("2026-12-17T10:07:00Z").toEpochMilli()

    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun series(
        point: DataPoint,
        vararg points: Pair<String, Double>,
        status: DataStatus = DataStatus.CURRENT,
        kind: MeasurementKind = MeasurementKind.AVERAGE_15_MIN,
        source: MeasurementSource = MeasurementSource.VRM_STATS,
    ): MeasurementSeries = MeasurementSeries(
        dataPoint = point,
        sourceCode = point.apiCodes.firstOrNull(),
        unit = point.unit,
        kind = kind,
        status = status,
        points = points.map { (timestamp, value) ->
            MeasurementPoint(
                timestamp = Timestamp.fromMillis(ms(timestamp)),
                mean = value,
            )
        },
        windowSeconds = if (kind == MeasurementKind.AVERAGE_15_MIN) 900L else null,
        source = source,
    )

    @Test
    fun windowFor_alignsToUtcQuarterHoursAcrossDstAndCovers24Hours() {
        val beforeBoundary = Instant.parse("2026-12-17T10:14:59Z").toEpochMilli()
        val atBoundary = Instant.parse("2026-12-17T10:15:00Z").toEpochMilli()

        assertEquals(ms("2026-12-17T10:00:00Z"), WidgetWindow.windowFor(beforeBoundary).endMillis)
        assertEquals(ms("2026-12-17T10:15:00Z"), WidgetWindow.windowFor(atBoundary).endMillis)
        assertEquals(ms("2026-12-16T10:00:00Z"), WidgetWindow.windowFor(beforeBoundary).startMillis)
        assertEquals(ms("2026-12-17T09:45:00Z"), WidgetWindow.expectedBucketStart(beforeBoundary))
        assertEquals(ms("2026-12-17T10:00:00Z"), WidgetWindow.expectedBucketStart(atBoundary))

        val window = WidgetWindow.windowFor(nowMillis)
        assertEquals(window.startMillis / 1000L, window.startSeconds)
        assertEquals(window.endMillis / 1000L, window.endSeconds)

        // DST-Beginn in Europa am 29.03.2026: Fenster bleiben UTC-ausgerichtet.
        val dstNow = Instant.parse("2026-03-29T01:07:00Z").toEpochMilli()
        assertEquals(ms("2026-03-29T01:00:00Z"), WidgetWindow.windowFor(dstNow).endMillis)
        assertEquals(ms("2026-03-29T00:45:00Z"), WidgetWindow.expectedBucketStart(dstNow))
    }

    @Test
    fun compute_usesLatestCompleteBucketAs15MinuteAverageAndIgnoresRunningBucket() {
        val snapshot = MeasurementSnapshot(
            series = mapOf(
                DataPoint.BATTERY_SOC to series(
                    DataPoint.BATTERY_SOC,
                    "2026-12-17T09:30:00Z" to 48.0,
                    "2026-12-17T09:45:00Z" to 55.2,
                    "2026-12-17T10:00:00Z" to 99.0,
                ),
                DataPoint.PV_POWER to series(
                    DataPoint.PV_POWER,
                    "2026-12-17T09:45:00Z" to 1380.0,
                    "2026-12-17T10:00:00Z" to 2000.0,
                ),
                DataPoint.CONSUMPTION to series(
                    DataPoint.CONSUMPTION,
                    "2026-12-17T09:45:00Z" to 810.0,
                ),
                DataPoint.GRID_IMPORT_ENERGY to series(
                    DataPoint.GRID_IMPORT_ENERGY,
                    "2026-12-17T09:45:00Z" to 0.05,
                    "2026-12-17T10:00:00Z" to 0.50,
                ),
            ),
        )

        val values = WidgetMetricsCalculator.compute(snapshot, nowMillis)

        assertEquals(55.2, values.batterySoc.value!!, 0.0001)
        assertEquals(1380.0, values.solarPower.value!!, 0.0001)
        assertEquals(810.0, values.consumption.value!!, 0.0001)
        // 0,05 kWh je 15 Minuten entsprechen unabhängig gerechnet 0,05 / 0,25 h * 1000 = 200 W.
        assertEquals(200.0, values.gridImport.value!!, 0.0001)
        for (metric in listOf(values.batterySoc, values.solarPower, values.consumption, values.gridImport)) {
            assertEquals(WidgetValueKind.AVERAGE_15_MIN, metric.kind)
            assertEquals(WidgetValueStatus.CURRENT, metric.status)
            assertEquals(ms("2026-12-17T09:45:00Z"), metric.windowStartMillis)
            assertEquals(ms("2026-12-17T10:00:00Z"), metric.windowEndMillis)
        }
    }

    @Test
    fun gridImportAverage_matchesIndependentEnergyPerQuarterHourCalculation() {
        fun gridPower(kwh: Double): Double? {
            val snapshot = MeasurementSnapshot(
                series = mapOf(
                    DataPoint.GRID_IMPORT_ENERGY to series(
                        DataPoint.GRID_IMPORT_ENERGY,
                        "2026-12-17T09:45:00Z" to kwh,
                    ),
                ),
            )
            return WidgetMetricsCalculator.compute(snapshot, nowMillis).gridImport.value
        }

        // Quantisierung 0,01 kWh entspricht 40 W über 15 Minuten.
        assertEquals(40.0, gridPower(0.01)!!, 0.0001)
        assertEquals(1000.0, gridPower(0.25)!!, 0.0001)
        assertEquals(0.0, gridPower(0.0)!!, 0.0)
    }

    @Test
    fun compute_marksMissingLatestBucketAsLastValueAndStaleWhenTooOld() {
        val lastValueSnapshot = MeasurementSnapshot(
            series = mapOf(
                DataPoint.BATTERY_SOC to series(
                    DataPoint.BATTERY_SOC,
                    "2026-12-17T09:15:00Z" to 50.0,
                    "2026-12-17T09:30:00Z" to 54.0,
                ),
            ),
        )
        val lastValue = WidgetMetricsCalculator.compute(lastValueSnapshot, nowMillis).batterySoc
        assertEquals(WidgetValueKind.LAST_VALUE, lastValue.kind)
        assertEquals(WidgetValueStatus.CURRENT, lastValue.status)
        assertEquals(54.0, lastValue.value!!, 0.0001)
        assertEquals(ms("2026-12-17T09:30:00Z"), lastValue.windowStartMillis)
        assertEquals(ms("2026-12-17T09:45:00Z"), lastValue.windowEndMillis)

        val staleSnapshot = MeasurementSnapshot(
            series = mapOf(
                DataPoint.BATTERY_SOC to series(
                    DataPoint.BATTERY_SOC,
                    "2026-12-17T07:00:00Z" to 44.0,
                ),
            ),
        )
        val stale = WidgetMetricsCalculator.compute(staleSnapshot, nowMillis).batterySoc
        assertEquals(WidgetValueKind.LAST_VALUE, stale.kind)
        assertEquals(WidgetValueStatus.STALE, stale.status)
        assertEquals(44.0, stale.value!!, 0.0001)

        // Genau 45 Minuten nach Bucket-Ende ist ein Letzter Wert noch aktuell.
        val boundaryNow = ms("2026-12-17T10:45:00Z")
        val boundarySnapshot = MeasurementSnapshot(
            series = mapOf(
                DataPoint.PV_POWER to series(
                    DataPoint.PV_POWER,
                    "2026-12-17T09:45:00Z" to 100.0,
                ),
            ),
        )
        val currentAtBoundary = WidgetMetricsCalculator.compute(boundarySnapshot, boundaryNow)
        assertEquals(WidgetValueKind.LAST_VALUE, currentAtBoundary.solarPower.kind)
        assertEquals(WidgetValueStatus.CURRENT, currentAtBoundary.solarPower.status)
        val staleAfterBoundary = WidgetMetricsCalculator.compute(boundarySnapshot, boundaryNow + 1L)
        assertEquals(WidgetValueStatus.STALE, staleAfterBoundary.solarPower.status)
    }

    @Test
    fun compute_keepsTrueZeroAndNeverInventsZeroForMissingValues() {
        val snapshot = MeasurementSnapshot(
            series = mapOf(
                DataPoint.PV_POWER to series(
                    DataPoint.PV_POWER,
                    "2026-12-17T09:45:00Z" to 0.0,
                ),
                DataPoint.GRID_IMPORT_ENERGY to series(
                    DataPoint.GRID_IMPORT_ENERGY,
                    "2026-12-17T09:45:00Z" to 0.0,
                ),
            ),
        )
        val values = WidgetMetricsCalculator.compute(snapshot, nowMillis)
        assertEquals(0.0, values.solarPower.value!!, 0.0)
        assertEquals(WidgetValueKind.AVERAGE_15_MIN, values.solarPower.kind)
        assertEquals(0.0, values.gridImport.value!!, 0.0)
        assertEquals(WidgetValueKind.AVERAGE_15_MIN, values.gridImport.kind)

        assertNull(values.batterySoc.value)
        assertEquals(WidgetValueKind.UNAVAILABLE, values.batterySoc.kind)
        assertEquals(WidgetValueStatus.UNAVAILABLE, values.batterySoc.status)
        assertNull(values.consumption.value)

        val unavailableSeries = MeasurementSnapshot(
            series = mapOf(
                DataPoint.CONSUMPTION to series(
                    DataPoint.CONSUMPTION,
                    status = DataStatus.UNAVAILABLE,
                ),
                DataPoint.GRID_IMPORT_ENERGY to series(
                    DataPoint.GRID_IMPORT_ENERGY,
                    "2026-12-17T09:30:00Z" to 0.1,
                ),
            ),
        )
        val unavailable = WidgetMetricsCalculator.compute(unavailableSeries, nowMillis)
        assertNull(unavailable.consumption.value)
        assertEquals(WidgetValueKind.UNAVAILABLE, unavailable.consumption.kind)
        // Fehlender letzter Bucket wird als Letzter Wert gekennzeichnet, nicht als 0 W.
        assertEquals(WidgetValueKind.LAST_VALUE, unavailable.gridImport.kind)
        assertEquals(400.0, unavailable.gridImport.value!!, 0.0001)
    }

    @Test
    fun compute_ignoresIncompleteBucketsAndNonStatsSources() {
        val incompleteOnly = MeasurementSnapshot(
            series = mapOf(
                DataPoint.PV_POWER to series(
                    DataPoint.PV_POWER,
                    "2026-12-17T10:00:00Z" to 100.0,
                ),
            ),
        )
        assertNull(
            WidgetMetricsCalculator.compute(incompleteOnly, nowMillis).solarPower.value,
        )

        val wrongSource = MeasurementSnapshot(
            series = mapOf(
                DataPoint.PV_POWER to series(
                    DataPoint.PV_POWER,
                    "2026-12-17T09:45:00Z" to 100.0,
                    source = MeasurementSource.VRM_REST_LIVE,
                ),
                DataPoint.BATTERY_SOC to series(
                    DataPoint.BATTERY_SOC,
                    "2026-12-17T09:45:00Z" to 55.0,
                    kind = MeasurementKind.CURRENT,
                ),
            ),
        )
        val values = WidgetMetricsCalculator.compute(wrongSource, nowMillis)
        assertNull(values.solarPower.value)
        assertNull(values.batterySoc.value)
        assertEquals(WidgetValueKind.UNAVAILABLE, values.solarPower.kind)
        assertEquals(WidgetValueKind.UNAVAILABLE, values.batterySoc.kind)

        val invalidSeries = MeasurementSnapshot(
            series = mapOf(
                DataPoint.CONSUMPTION to series(
                    DataPoint.CONSUMPTION,
                    "2026-12-17T09:45:00Z" to 100.0,
                    status = DataStatus.INVALID,
                ),
            ),
        )
        assertNull(WidgetMetricsCalculator.compute(invalidSeries, nowMillis).consumption.value)
    }

    @Test
    fun compute_handlesKnownTimeSeriesAndMissingPointsWithoutFillingGaps() {
        val seriesWithGap = MeasurementSnapshot(
            series = mapOf(
                DataPoint.CONSUMPTION to series(
                    DataPoint.CONSUMPTION,
                    "2026-12-17T09:15:00Z" to 500.0,
                    // 09:30 und 09:45 fehlen: kein Auffüllen mit 0, sondern Letzter Wert.
                    "2026-12-17T09:00:00Z" to 450.0,
                ),
            ),
        )
        val value = WidgetMetricsCalculator.compute(seriesWithGap, nowMillis).consumption
        assertEquals(WidgetValueKind.LAST_VALUE, value.kind)
        assertEquals(500.0, value.value!!, 0.0001)
        assertTrue((value.windowEndMillis ?: 0L) < ms("2026-12-17T09:45:00Z"))
    }
}
