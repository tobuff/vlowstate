// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.vrm

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementPoint
import io.github.tobuff.vlowstate.domain.model.MeasurementSeries
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Übersetzt die aktuellen Anlagenwerte aus `GET /users/{idUser}/installations?extended=1`
 * (`extended[]`) in Momentanwerte (Live-Daten) für die App.
 *
 * Bestätigte Semantik aus `docs/api-spezifikation.md`:
 * - `extended[]` liefert aktuelle Werte mit Zeitstempeln in **Sekunden**.
 * - `rawValue` kann je nach Eintrag eine Zahl oder ein numerischer String sein.
 * - `false`, `null`, leere Strings und fehlende Einträge bedeuten „nicht
 *   verfügbar“ und werden niemals zu `0`; `0` bleibt ein gültiger Messwert.
 * - 15-Minuten-Mittelwerte aus `/stats` werden hier nicht verarbeitet; sie
 *   bleiben den Widgets vorbehalten.
 */
object VrmLiveMeasurementsTranslator {
    private val liveDataPoints = listOf(
        DataPoint.BATTERY_SOC,
        DataPoint.PV_POWER,
        DataPoint.CONSUMPTION,
        DataPoint.GRID_NET_POWER,
    )
    private val knownCodes = DataPoint.entries.flatMap { it.apiCodes }.toSet()

    fun translate(installation: VrmInstallation): MeasurementSnapshot {
        val grouped = mutableMapOf<String, MutableList<VrmExtendedAttribute>>()
        for (entry in installation.extended.orEmpty()) {
            if (entry.code.isNotBlank()) {
                grouped.getOrPut(entry.code) { mutableListOf() }.add(entry)
            }
        }
        val series = liveDataPoints.associateWith { point ->
            resolveSeries(point, grouped, installation)
        }
        val unknownCodes = grouped.keys.filterTo(mutableSetOf()) { it !in knownCodes }
        return MeasurementSnapshot(series = series, unknownCodes = unknownCodes)
    }

    private fun resolveSeries(
        point: DataPoint,
        grouped: Map<String, List<VrmExtendedAttribute>>,
        installation: VrmInstallation,
    ): MeasurementSeries {
        var firstPresentCode: String? = null
        for (code in point.apiCodes) {
            val entries = grouped[code] ?: continue
            if (firstPresentCode == null) firstPresentCode = code
            if (entries.size > 1) {
                // Derselbe Code in mehreren Einträgen ist ohne weitere
                // Semantik nicht eindeutig auswertbar.
                return invalidSeries(point, code)
            }
            val entry = entries.first()
            if (entry.rawValue.isUnavailable()) continue
            val value = entry.rawValue.parseFiniteDouble()
                ?: return invalidSeries(point, code)
            val timestampSeconds = entry.parseTimestampSeconds()
                ?: installation.lastTimestamp?.takeIf { it > 0L }
                ?: return invalidSeries(point, code)
            return MeasurementSeries(
                dataPoint = point,
                sourceCode = code,
                unit = point.unit,
                kind = MeasurementKind.CURRENT,
                status = DataStatus.CURRENT,
                points = listOf(
                    MeasurementPoint(
                        timestamp = Timestamp.fromSeconds(timestampSeconds),
                        mean = value,
                    ),
                ),
                windowSeconds = null,
            )
        }
        return MeasurementSeries(
            dataPoint = point,
            sourceCode = firstPresentCode,
            unit = point.unit,
            kind = MeasurementKind.CURRENT,
            status = DataStatus.UNAVAILABLE,
            points = emptyList(),
            windowSeconds = null,
        )
    }

    private fun invalidSeries(point: DataPoint, sourceCode: String): MeasurementSeries =
        MeasurementSeries(
            dataPoint = point,
            sourceCode = sourceCode,
            unit = point.unit,
            kind = MeasurementKind.CURRENT,
            status = DataStatus.INVALID,
            points = emptyList(),
            windowSeconds = null,
        )

    private fun JsonElement?.isUnavailable(): Boolean {
        if (this == null || this is JsonNull) return true
        if (this !is JsonPrimitive) return false
        if (isString) return content.isBlank()
        return booleanOrNull == false
    }

    private fun JsonElement?.parseFiniteDouble(): Double? {
        if (this !is JsonPrimitive || this is JsonNull) return null
        if (isString) {
            return content.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
        }
        return doubleOrNull?.takeIf { it.isFinite() }
    }

    private fun VrmExtendedAttribute.parseTimestampSeconds(): Long? {
        val element = timestamp ?: return null
        if (element !is JsonPrimitive || element is JsonNull) return null
        val seconds = if (element.isString) {
            element.content.trim().toLongOrNull()
        } else {
            element.longOrNull
        }
        return seconds?.takeIf { it > 0L }
    }
}
