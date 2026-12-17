// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.energy

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import java.time.Instant
import java.time.ZoneId

enum class EnergySummaryRange {
    SINCE_MIDNIGHT,
    LAST_24_HOURS;

    fun toggled(): EnergySummaryRange = when (this) {
        SINCE_MIDNIGHT -> LAST_24_HOURS
        LAST_24_HOURS -> SINCE_MIDNIGHT
    }
}

data class EnergyTotals(
    val solarYieldKwh: Double? = null,
    val gridImportKwh: Double? = null,
    val consumptionKwh: Double? = null,
) {
    companion object {
        val EMPTY = EnergyTotals()
    }
}

data class EnergySummary(
    val sinceMidnight: EnergyTotals = EnergyTotals.EMPTY,
    val last24Hours: EnergyTotals = EnergyTotals.EMPTY,
) {
    fun totalsFor(range: EnergySummaryRange): EnergyTotals = when (range) {
        EnergySummaryRange.SINCE_MIDNIGHT -> sinceMidnight
        EnergySummaryRange.LAST_24_HOURS -> last24Hours
    }

    companion object {
        val EMPTY = EnergySummary()
    }
}

data class EnergyStatsWindow(
    val startMillis: Long,
    val endMillis: Long,
) {
    val startSeconds: Long get() = startMillis / 1000L
    val endSeconds: Long get() = endMillis / 1000L
}

/**
 * Reine Auswertung der 15-Minuten-Energiereihen aus `type=live_feed`.
 *
 * - Zeitstempel sind UNIX-Millisekunden und markieren den Beginn eines
 *   15-Minuten-Buckets (UTC-ausgerichtet).
 * - "Seit 0:00 Uhr" beginnt an der lokalen Mitternacht der Anlagenzeitzone.
 * - "In den letzten 24h" umfasst 96 vollständige Buckets vor der letzten
 *   abgeschlossenen Viertelstunde.
 * - Nur vollständige Buckets (`bucketEnd <= Fensterende`) werden summiert; ein
 *   noch laufender Bucket am rechten Rand bleibt unberücksichtigt.
 * - Fehlende Buckets werden niemals als `0` aufgefüllt. Eine Reihe ohne
 *   gültigen Punkt im Fenster ergibt `null`; ein echter `0.0`-Wert bleibt `0.0`.
 */
object EnergySummaryCalculator {
    const val BUCKET_MILLIS: Long = 15L * 60L * 1000L
    private const val BUCKETS_PER_DAY = 96
    private const val ONE_DAY_MILLIS: Long = BUCKETS_PER_DAY * BUCKET_MILLIS

    fun windowFor(nowMillis: Long, zoneId: ZoneId): EnergyStatsWindow {
        val alignedEnd = floorBucket(nowMillis)
        val last24Start = alignedEnd - ONE_DAY_MILLIS
        val dayStart = startOfDay(nowMillis, zoneId)
        val queryStart = floorBucket(minOf(dayStart, last24Start))
        return EnergyStatsWindow(startMillis = queryStart, endMillis = alignedEnd)
    }

    fun summarise(
        snapshot: MeasurementSnapshot,
        nowMillis: Long,
        zoneId: ZoneId,
    ): EnergySummary {
        val alignedEnd = floorBucket(nowMillis)
        val last24Start = alignedEnd - ONE_DAY_MILLIS
        val dayStart = startOfDay(nowMillis, zoneId)
        return EnergySummary(
            sinceMidnight = totalsBetween(snapshot, dayStart, alignedEnd),
            last24Hours = totalsBetween(snapshot, last24Start, alignedEnd),
        )
    }

    private fun totalsBetween(
        snapshot: MeasurementSnapshot,
        startMillis: Long,
        endMillis: Long,
    ): EnergyTotals = EnergyTotals(
        solarYieldKwh = sumCompleteBuckets(
            snapshot,
            DataPoint.SOLAR_YIELD_ENERGY,
            startMillis,
            endMillis,
        ),
        gridImportKwh = sumCompleteBuckets(
            snapshot,
            DataPoint.GRID_IMPORT_ENERGY,
            startMillis,
            endMillis,
        ),
        consumptionKwh = sumCompleteBuckets(
            snapshot,
            DataPoint.CONSUMPTION_ENERGY,
            startMillis,
            endMillis,
        ),
    )

    private fun sumCompleteBuckets(
        snapshot: MeasurementSnapshot,
        dataPoint: DataPoint,
        startMillis: Long,
        endMillis: Long,
    ): Double? {
        val series = snapshot.series[dataPoint] ?: return null
        if (series.status != DataStatus.CURRENT && series.status != DataStatus.STALE) {
            return null
        }
        var total = 0.0
        var count = 0
        for (point in series.points) {
            val timestamp = point.timestamp.epochMillis
            if (timestamp >= startMillis &&
                timestamp + BUCKET_MILLIS <= endMillis &&
                point.mean.isFinite()
            ) {
                total += point.mean
                count++
            }
        }
        return if (count == 0) null else total
    }

    private fun floorBucket(millis: Long): Long =
        millis - Math.floorMod(millis, BUCKET_MILLIS)

    private fun startOfDay(nowMillis: Long, zoneId: ZoneId): Long =
        Instant.ofEpochMilli(nowMillis)
            .atZone(zoneId)
            .toLocalDate()
            .atStartOfDay(zoneId)
            .toInstant()
            .toEpochMilli()
}
