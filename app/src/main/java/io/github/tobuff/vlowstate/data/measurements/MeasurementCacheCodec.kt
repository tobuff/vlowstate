// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.measurements

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementPoint
import io.github.tobuff.vlowstate.domain.model.MeasurementSeries
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.SiteMeasurements
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class CachedMeasurements(
    val version: Int = 0,
    val siteId: Long = 0L,
    val fetchedAtEpochMillis: Long = 0L,
    val freshnessMaxAgeMillis: Long = -1L,
    val series: List<CachedSeries> = emptyList(),
    val unknownCodes: List<String> = emptyList(),
)

@Serializable
private data class CachedSeries(
    val dataPoint: String = "",
    val sourceCode: String? = null,
    val kind: String = "",
    val status: String = "",
    val windowSeconds: Long? = null,
    val points: List<CachedPoint> = emptyList(),
)

@Serializable
private data class CachedPoint(
    val timestampMillis: Long = 0L,
    val mean: Double = Double.NaN,
    val min: Double? = null,
    val max: Double? = null,
)

/**
 * Serialisiert den Messwert-Cache als JSON. Es werden ausschließlich
 * Messwerte, Einheiten-/Datenpunktzuordnung und Zeitbezüge gespeichert –
 * insbesondere keine Tokens, Header oder Zugangsdaten.
 *
 * Beim Lesen werden beschädigte oder unvollständige Daten nicht als gültige
 * Live-Werte interpretiert: nicht lesbare oder inkonsistente Inhalte ergeben
 * `null`; fehlende Reihen bleiben „nicht verfügbar“ und werden niemals `0`.
 */
object MeasurementCacheCodec {
    // Version 2: Live-Messwerte (Momentanwerte); ältere Durchschnitts-Caches
    // aus Version 1 werden bewusst verworfen und nicht als Live-Werte gezeigt.
    private const val CACHE_VERSION = 2

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(data: SiteMeasurements): String {
        val cached = CachedMeasurements(
            version = CACHE_VERSION,
            siteId = data.siteId,
            fetchedAtEpochMillis = data.fetchedAt.epochMillis,
            freshnessMaxAgeMillis = data.freshnessMaxAgeMillis,
            series = DataPoint.entries.mapNotNull { point ->
                data.snapshot.series[point]?.let { series ->
                    CachedSeries(
                        dataPoint = point.name,
                        sourceCode = series.sourceCode,
                        kind = series.kind.name,
                        status = series.status.name,
                        windowSeconds = series.windowSeconds,
                        points = series.points.map { p ->
                            CachedPoint(
                                timestampMillis = p.timestamp.epochMillis,
                                mean = p.mean,
                                min = p.min,
                                max = p.max,
                            )
                        },
                    )
                }
            },
            unknownCodes = data.snapshot.unknownCodes.toList(),
        )
        return json.encodeToString(CachedMeasurements.serializer(), cached)
    }

    fun decode(expectedSiteId: Long, raw: String): SiteMeasurements? {
        val cached = try {
            json.decodeFromString(CachedMeasurements.serializer(), raw)
        } catch (e: Exception) {
            return null
        }
        if (cached.version != CACHE_VERSION) return null
        if (cached.siteId != expectedSiteId) return null
        if (cached.fetchedAtEpochMillis <= 0L) return null
        if (cached.freshnessMaxAgeMillis < 0L) return null

        val seen = mutableSetOf<DataPoint>()
        val seriesMap = linkedMapOf<DataPoint, MeasurementSeries>()
        for (cachedSeries in cached.series) {
            val dataPoint = DataPoint.entries.firstOrNull { it.name == cachedSeries.dataPoint }
                ?: continue
            if (!seen.add(dataPoint)) return null
            val kind = MeasurementKind.entries.firstOrNull { it.name == cachedSeries.kind }
                ?: return null
            val status = DataStatus.entries.firstOrNull { it.name == cachedSeries.status }
                ?: return null
            val windowSeconds = cachedSeries.windowSeconds
            if (windowSeconds != null && windowSeconds <= 0L) return null

            val points = mutableListOf<MeasurementPoint>()
            for (cachedPoint in cachedSeries.points) {
                if (cachedPoint.timestampMillis <= 0L) return null
                if (!cachedPoint.mean.isFinite()) return null
                if (cachedPoint.min != null && !cachedPoint.min.isFinite()) return null
                if (cachedPoint.max != null && !cachedPoint.max.isFinite()) return null
                points.add(
                    MeasurementPoint(
                        timestamp = Timestamp.fromMillis(cachedPoint.timestampMillis),
                        mean = cachedPoint.mean,
                        min = cachedPoint.min,
                        max = cachedPoint.max,
                    ),
                )
            }

            val valid = status == DataStatus.CURRENT || status == DataStatus.STALE
            val normalizedStatus: DataStatus
            val normalizedPoints: List<MeasurementPoint>
            if (valid && points.isNotEmpty()) {
                normalizedStatus = status
                normalizedPoints = points.sortedBy { it.timestamp.epochMillis }
            } else {
                normalizedStatus = if (valid) DataStatus.UNAVAILABLE else status
                normalizedPoints = emptyList()
            }
            seriesMap[dataPoint] = MeasurementSeries(
                dataPoint = dataPoint,
                sourceCode = cachedSeries.sourceCode,
                unit = dataPoint.unit,
                kind = kind,
                status = normalizedStatus,
                points = normalizedPoints,
                windowSeconds = windowSeconds,
            )
        }

        val hasUsableValue = seriesMap.values.any { series ->
            (series.status == DataStatus.CURRENT || series.status == DataStatus.STALE) &&
                series.points.isNotEmpty()
        }
        if (!hasUsableValue) return null

        return SiteMeasurements(
            siteId = cached.siteId,
            snapshot = MeasurementSnapshot(
                series = seriesMap,
                unknownCodes = cached.unknownCodes.toSet(),
            ),
            fetchedAt = Timestamp.fromMillis(cached.fetchedAtEpochMillis),
            freshnessMaxAgeMillis = cached.freshnessMaxAgeMillis,
        )
    }
}
