// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.vrm

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.Measurement
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementPoint
import io.github.tobuff.vlowstate.domain.model.MeasurementSeries
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

enum class TranslationError {
    INVALID_JSON,
    API_ERROR,
    INVALID_RESPONSE,
}

sealed interface StatsTranslationResult {
    data class Success(val snapshot: MeasurementSnapshot) : StatsTranslationResult
    data class Failure(val error: TranslationError) : StatsTranslationResult
}

/**
 * Übersetzt ausschließlich lesend eine rohe `GET /installations/{idSite}/stats`-
 * Antwort in das interne Datenmodell.
 *
 * Bestätigte Semantik aus `docs/api-spezifikation.md`:
 * - Stats-Zeitstempel sind UNIX-Millisekunden und markieren den Beginn des
 *   15-Minuten-Buckets.
 * - `false`, `null`, fehlende Schlüssel und leere Reihen bedeuten „nicht
 *   verfügbar“ und werden niemals zu `0`.
 * - Unbekannte Codes werden ignoriert/als unbekannt erfasst und führen zu keinem
 *   Absturz.
 */
object VrmStatsTranslator {
    private val json = Json { ignoreUnknownKeys = true }
    private const val FIFTEEN_MINUTES_SECONDS = 900L
    private val knownCodes = DataPoint.entries.flatMap { it.apiCodes }.toSet()

    fun translate(
        rawJson: String,
        kind: MeasurementKind = MeasurementKind.AVERAGE_15_MIN,
        windowSeconds: Long? = FIFTEEN_MINUTES_SECONDS,
    ): StatsTranslationResult {
        val root = try {
            json.parseToJsonElement(rawJson)
        } catch (e: SerializationException) {
            return StatsTranslationResult.Failure(TranslationError.INVALID_JSON)
        } catch (e: IllegalArgumentException) {
            return StatsTranslationResult.Failure(TranslationError.INVALID_JSON)
        }
        if (root !is JsonObject) {
            return StatsTranslationResult.Failure(TranslationError.INVALID_RESPONSE)
        }

        val successElement = root["success"]
        if (successElement !is JsonPrimitive || successElement.isString) {
            return StatsTranslationResult.Failure(TranslationError.INVALID_RESPONSE)
        }
        val success = successElement.booleanOrNull
            ?: return StatsTranslationResult.Failure(TranslationError.INVALID_RESPONSE)
        if (!success) {
            return StatsTranslationResult.Failure(TranslationError.API_ERROR)
        }

        val grouped = when (val records = root["records"]) {
            null, is JsonNull -> emptyMap()
            is JsonObject -> records.mapValues { (_, value) -> listOf(value) }
            is JsonArray -> groupInstances(records)
                ?: return StatsTranslationResult.Failure(TranslationError.INVALID_RESPONSE)
            else -> return StatsTranslationResult.Failure(TranslationError.INVALID_RESPONSE)
        }

        val series = DataPoint.entries.associateWith { point ->
            resolveSeries(point, grouped, kind, windowSeconds)
        }
        val unknownCodes = grouped.keys.filterTo(mutableSetOf()) { it !in knownCodes }
        return StatsTranslationResult.Success(
            MeasurementSnapshot(series = series, unknownCodes = unknownCodes),
        )
    }

    private fun groupInstances(records: JsonArray): Map<String, List<JsonElement>>? {
        val grouped = mutableMapOf<String, MutableList<JsonElement>>()
        for (item in records) {
            val itemObject = item as? JsonObject ?: return null
            val stats = itemObject["stats"] as? JsonObject ?: return null
            for ((code, value) in stats) {
                grouped.getOrPut(code) { mutableListOf() }.add(value)
            }
        }
        return grouped
    }

    private fun resolveSeries(
        point: DataPoint,
        grouped: Map<String, List<JsonElement>>,
        kind: MeasurementKind,
        windowSeconds: Long?,
    ): MeasurementSeries {
        var firstPresentCode: String? = null
        for (code in point.apiCodes) {
            val values = grouped[code] ?: continue
            if (firstPresentCode == null) firstPresentCode = code
            if (values.size > 1) {
                // Derselbe Code in mehreren Instanzgruppen ist ohne weitere
                // Semantik nicht eindeutig auswertbar.
                return invalidSeries(point, code, kind, windowSeconds)
            }
            val element = values.first()
            if (element.isUnavailableValue() || (element is JsonArray && element.isEmpty())) {
                continue
            }
            return parseSeries(point, code, element, kind, windowSeconds)
        }
        return unavailableSeries(point, firstPresentCode, kind, windowSeconds)
    }

    private fun parseSeries(
        point: DataPoint,
        code: String,
        element: JsonElement,
        kind: MeasurementKind,
        windowSeconds: Long?,
    ): MeasurementSeries {
        if (element !is JsonArray) {
            return invalidSeries(point, code, kind, windowSeconds)
        }
        if (element.isEmpty()) {
            return unavailableSeries(point, code, kind, windowSeconds)
        }
        val points = mutableListOf<MeasurementPoint>()
        for (rawPoint in element) {
            val parsed = parsePoint(rawPoint)
                ?: return invalidSeries(point, code, kind, windowSeconds)
            points.add(parsed)
        }
        return series(
            point = point,
            sourceCode = code,
            kind = kind,
            windowSeconds = windowSeconds,
            status = DataStatus.CURRENT,
            points = points.sortedBy { it.timestamp.epochMillis },
        )
    }

    private fun series(
        point: DataPoint,
        sourceCode: String?,
        kind: MeasurementKind,
        windowSeconds: Long?,
        status: DataStatus,
        points: List<MeasurementPoint> = emptyList(),
    ): MeasurementSeries = MeasurementSeries(
        dataPoint = point,
        sourceCode = sourceCode,
        unit = point.unit,
        kind = kind,
        status = status,
        points = points,
        windowSeconds = windowSeconds,
        source = MeasurementSource.VRM_STATS,
    )

    private fun parsePoint(element: JsonElement): MeasurementPoint? {
        if (element !is JsonArray) return null
        if (element.size !in 2..4) return null
        val timestampMillis = element[0].asEpochMillis() ?: return null
        val mean = element[1].asFiniteDouble() ?: return null
        // Fehlende oder nicht-numerische Min-/Max-Angaben (z. B. null) werden
        // als nicht vorhanden behandelt und verwerfen nicht die ganze Reihe.
        val min = element.getOrNull(2)?.asFiniteDouble()
        val max = element.getOrNull(3)?.asFiniteDouble()
        return MeasurementPoint(
            timestamp = Timestamp.fromMillis(timestampMillis),
            mean = mean,
            min = min,
            max = max,
        )
    }

    private fun unavailableSeries(
        point: DataPoint,
        sourceCode: String?,
        kind: MeasurementKind,
        windowSeconds: Long?,
    ): MeasurementSeries = series(
        point = point,
        sourceCode = sourceCode,
        kind = kind,
        windowSeconds = windowSeconds,
        status = DataStatus.UNAVAILABLE,
    )

    private fun invalidSeries(
        point: DataPoint,
        sourceCode: String?,
        kind: MeasurementKind,
        windowSeconds: Long?,
    ): MeasurementSeries = series(
        point = point,
        sourceCode = sourceCode,
        kind = kind,
        windowSeconds = windowSeconds,
        status = DataStatus.INVALID,
    )

    private fun JsonElement.isUnavailableValue(): Boolean {
        if (this is JsonNull) return true
        if (this !is JsonPrimitive) return false
        if (isString) return false
        return booleanOrNull == false
    }

    private fun JsonElement.asEpochMillis(): Long? {
        if (this !is JsonPrimitive || this is JsonNull || isString) return null
        return longOrNull?.takeIf { it > 0L }
    }

    private fun JsonElement.asFiniteDouble(): Double? {
        if (this !is JsonPrimitive || this is JsonNull || isString) return null
        return doubleOrNull?.takeIf { it.isFinite() }
    }
}
