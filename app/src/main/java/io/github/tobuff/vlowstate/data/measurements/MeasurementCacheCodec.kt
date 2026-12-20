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
    val consumptionPhases: List<CachedPhase> = emptyList(),
)

@Serializable
private data class CachedPhase(
    val phase: String = "",
    val sourceCode: String? = null,
    val status: String = "",
    val receivedAtMillis: Long = 0L,
    val latestValue: Double = Double.NaN,
)

@Serializable
private data class CachedSeries(
    val dataPoint: String = "",
    val sourceCode: String? = null,
    val kind: String = "",
    val status: String = "",
    val windowSeconds: Long? = null,
    val points: List<CachedPoint> = emptyList(),
    val source: String = "",
    val receivedAtMillis: Long? = null,
    val latestValue: Double? = null,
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
 * Messwerte, Einheiten-/Datenpunktzuordnung, Herkunft und Zeitbezüge
 * gespeichert – insbesondere keine Tokens, Header oder Zugangsdaten.
 *
 * Beim Lesen werden beschädigte oder unvollständige Daten nicht als gültige
 * Live-Werte interpretiert: nicht lesbare oder inkonsistente Inhalte ergeben
 * `null`; fehlende Reihen bleiben „nicht verfügbar“ und werden niemals `0`.
 *
 * Version 2 enthielt ausschließlich REST-Live-Werte. Solche Caches werden
 * bewusst als `VRM_REST_LIVE` migriert und niemals als MQTT-Werte ausgegeben.
 * Version 3 speichert zusätzlich `source`, `receivedAt` und für MQTT den
 * zeitstempellosen Momentanwert `latestValue` ohne `points`.
 */
object MeasurementCacheCodec {
    // Version 3: Herkunft und Empfangszeit; MQTT-Werte ohne Messzeitpunkt.
    // Version 2 (nur REST) wird beim Lesen sicher migriert; ältere Versionen
    // werden bewusst verworfen und nicht als Live-Werte gezeigt.
    private const val CACHE_VERSION = 3
    private const val LEGACY_VERSION_V2 = 2
    private val CONSUMPTION_PHASES = setOf("L1", "L2", "L3")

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
                        source = series.source.name,
                        receivedAtMillis = series.receivedAt?.epochMillis,
                        latestValue = series.latestValue,
                    )
                }
            },
            unknownCodes = data.snapshot.unknownCodes.toList(),
            consumptionPhases = data.snapshot.consumptionPhaseSeries.entries
                .sortedBy { it.key }
                .mapNotNull { (phase, series) ->
                    if (phase !in CONSUMPTION_PHASES) return@mapNotNull null
                    if (series.source != MeasurementSource.VRM_MQTT) return@mapNotNull null
                    if (series.kind != MeasurementKind.CURRENT) return@mapNotNull null
                    val valid = series.status == DataStatus.CURRENT ||
                        series.status == DataStatus.STALE
                    if (!valid) return@mapNotNull null
                    val received = series.receivedAt?.epochMillis ?: return@mapNotNull null
                    val value = series.latestValue ?: return@mapNotNull null
                    CachedPhase(
                        phase = phase,
                        sourceCode = series.sourceCode,
                        status = series.status.name,
                        receivedAtMillis = received,
                        latestValue = value,
                    )
                },
        )
        return json.encodeToString(CachedMeasurements.serializer(), cached)
    }

    fun decode(expectedSiteId: Long, raw: String): SiteMeasurements? {
        val cached = try {
            json.decodeFromString(CachedMeasurements.serializer(), raw)
        } catch (e: Exception) {
            return null
        }
        val isLegacyV2 = when (cached.version) {
            CACHE_VERSION -> false
            LEGACY_VERSION_V2 -> true
            else -> return null
        }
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

            if (isLegacyV2) {
                // Ein v2-Cache darf keine MQTT-Felder enthalten. Sollte ein
                // manipulierter v2-Cache solche Felder tragen, wird er als
                // inkonsistent verworfen statt als MQTT interpretiert.
                if (cachedSeries.source.isNotEmpty()) return null
                if (cachedSeries.receivedAtMillis != null) return null
                if (cachedSeries.latestValue != null) return null
            }

            val source = if (isLegacyV2) {
                MeasurementSource.VRM_REST_LIVE
            } else {
                MeasurementSource.entries.firstOrNull { it.name == cachedSeries.source }
                    ?: return null
            }
            val receivedAt = cachedSeries.receivedAtMillis?.let { millis ->
                if (millis <= 0L) return null
                Timestamp.fromMillis(millis)
            }
            val latestValue = cachedSeries.latestValue
            if (latestValue != null && !latestValue.isFinite()) return null

            if (source == MeasurementSource.VRM_MQTT) {
                if (kind != MeasurementKind.CURRENT) return null
                if (windowSeconds != null) return null
                if (receivedAt == null) return null
                if (cachedSeries.points.isNotEmpty()) return null
                val valid = status == DataStatus.CURRENT || status == DataStatus.STALE
                val normalizedStatus: DataStatus
                val normalizedLatest: Double?
                if (valid && latestValue != null) {
                    normalizedStatus = status
                    normalizedLatest = latestValue
                } else {
                    normalizedStatus = if (valid) DataStatus.UNAVAILABLE else status
                    normalizedLatest = null
                }
                seriesMap[dataPoint] = MeasurementSeries(
                    dataPoint = dataPoint,
                    sourceCode = cachedSeries.sourceCode,
                    unit = dataPoint.unit,
                    kind = kind,
                    status = normalizedStatus,
                    points = emptyList(),
                    windowSeconds = null,
                    source = source,
                    receivedAt = receivedAt,
                    latestValue = normalizedLatest,
                )
                continue
            }

            // REST/Stats-Caches verwenden ausschließlich Zeitreihenpunkte.
            if (latestValue != null) return null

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
                source = source,
                receivedAt = receivedAt,
                latestValue = null,
            )
        }

        val phaseSeriesMap = linkedMapOf<String, MeasurementSeries>()
        for (cachedPhase in cached.consumptionPhases) {
            if (isLegacyV2) return null
            if (cachedPhase.phase !in CONSUMPTION_PHASES) return null
            if (phaseSeriesMap.containsKey(cachedPhase.phase)) return null
            val status = DataStatus.entries.firstOrNull { it.name == cachedPhase.status }
                ?: return null
            if (status != DataStatus.CURRENT && status != DataStatus.STALE) return null
            if (cachedPhase.receivedAtMillis <= 0L) return null
            if (!cachedPhase.latestValue.isFinite()) return null
            phaseSeriesMap[cachedPhase.phase] = MeasurementSeries(
                dataPoint = DataPoint.CONSUMPTION,
                sourceCode = cachedPhase.sourceCode,
                unit = DataPoint.CONSUMPTION.unit,
                kind = MeasurementKind.CURRENT,
                status = status,
                points = emptyList(),
                windowSeconds = null,
                source = MeasurementSource.VRM_MQTT,
                receivedAt = Timestamp.fromMillis(cachedPhase.receivedAtMillis),
                latestValue = cachedPhase.latestValue,
            )
        }

        val hasUsableValue = seriesMap.values.any { series ->
            val valid = series.status == DataStatus.CURRENT || series.status == DataStatus.STALE
            valid && (series.latestValue != null || series.points.isNotEmpty())
        } || phaseSeriesMap.values.any { series ->
            val valid = series.status == DataStatus.CURRENT || series.status == DataStatus.STALE
            valid && series.latestValue != null
        }
        if (!hasUsableValue) return null

        return SiteMeasurements(
            siteId = cached.siteId,
            snapshot = MeasurementSnapshot(
                series = seriesMap,
                unknownCodes = cached.unknownCodes.toSet(),
                consumptionPhaseSeries = phaseSeriesMap,
            ),
            fetchedAt = Timestamp.fromMillis(cached.fetchedAtEpochMillis),
            freshnessMaxAgeMillis = cached.freshnessMaxAgeMillis,
        )
    }
}
