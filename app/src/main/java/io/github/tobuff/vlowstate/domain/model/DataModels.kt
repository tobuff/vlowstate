// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.domain.model

/** Absoluter Zeitpunkt, intern einheitlich in Millisekunden seit der UNIX-Epoche. */
data class Timestamp(val epochMillis: Long) {
    companion object {
        fun fromMillis(millis: Long): Timestamp = Timestamp(millis)

        fun fromSeconds(seconds: Long): Timestamp = Timestamp(seconds * 1000L)
    }
}

enum class MeasurementUnit(val symbol: String) {
    PERCENT("%"),
    WATT("W"),
    KILOWATT_HOUR("kWh"),
    CELSIUS("°C"),
}

enum class DataStatus {
    /** Gültiger Wert innerhalb des vorgesehenen Aktualitätsfensters. */
    CURRENT,

    /** Gültiger Wert, aber älter als das erlaubte Aktualitätsfenster. */
    STALE,

    /** Datenpunkt nicht vorhanden (fehlender Schlüssel, `false`, `null`, leere Reihe). */
    UNAVAILABLE,

    /** Datenpunkt oder Antwortfeld ist nicht bekannt/abgebildet. */
    UNKNOWN,

    /** Wert oder Reihe ist vorhanden, aber fehlerhaft/nicht lesbar. */
    INVALID,
}

enum class MeasurementKind {
    /** Momentanwert, z. B. aus Anlagen-/Gerätedaten. */
    CURRENT,

    /** Von VRM gelieferter Mittelwert eines 15-Minuten-Fensters. */
    AVERAGE_15_MIN,

    /** Letzter verfügbarer Wert, wenn kein Mittelwert gebildet werden kann. */
    LAST_VALUE,
}

/** Herkunft eines Messwerts; verhindert die Vermischung unterschiedlicher Datenwege. */
enum class MeasurementSource {
    /** Momentanwert aus VRM REST (`installations?extended=1`). */
    VRM_REST_LIVE,

    /** Ereignisgesteuerter Momentanwert aus Victron Cloud MQTT. */
    VRM_MQTT,

    /** 15-Minuten-Mittelwert aus VRM `/stats` (nur Widgets). */
    VRM_STATS,
}

/**
 * Bekannte, in `docs/api-spezifikation.md` bestätigte Datenpunkte.
 *
 * - [GRID_IMPORT_ENERGY] (`grid_history_from`): vom Netz bezogene Energie je
 *   15-Minuten-Bucket in kWh – reiner Netzbezug.
 * - [GRID_EXPORT_ENERGY] (`grid_history_to`): ins Netz eingespeiste Energie je
 *   15-Minuten-Bucket in kWh.
 * - [SOLAR_YIELD_ENERGY] (`total_solar_yield`) und [CONSUMPTION_ENERGY]
 *   (`total_consumption`): PV-Ertrag bzw. Verbrauch je 15-Minuten-Bucket in
 *   kWh (`type=live_feed`).
 * - [GRID_NET_POWER] (`from_to_grid`, alternativ `grid_meter`): vorzeichen-
 *   behafteter Netto-Netzfluss in W (positiv = Bezug, negativ = Einspeisung).
 *   Dies ist ausdrücklich kein reiner Netzbezug und wird nicht in
 *   [GRID_IMPORT_ENERGY] umgerechnet.
 * - [BATTERY_POWER] (`system/0/Dc/Battery/Power`, MQTT): vorzeichenbehaftete
 *   Batterieleistung in W (positiv = Laden, negativ = Entladen). Für diesen
 *   Punkt ist kein REST-Code live bestätigt; er wird nur aus MQTT-Live
 *   gespeist.
 * - [BATTERY_TEMPERATURE] (`system/0/Dc/Battery/Temperature`, MQTT):
 *   Batterietemperatur in °C; optionaler, ausschließlich lesender
 *   Venus-/dbus-Pfad, der nur angezeigt wird, wenn ein gültiger Wert vorliegt.
 */
enum class DataPoint(
    val unit: MeasurementUnit,
    val apiCodes: List<String>,
) {
    BATTERY_SOC(MeasurementUnit.PERCENT, listOf("bs")),
    BATTERY_POWER(MeasurementUnit.WATT, emptyList()),
    BATTERY_TEMPERATURE(MeasurementUnit.CELSIUS, emptyList()),
    PV_POWER(MeasurementUnit.WATT, listOf("solar_yield", "Pdc")),
    CONSUMPTION(MeasurementUnit.WATT, listOf("consumption", "ac_loads")),
    GRID_IMPORT_ENERGY(MeasurementUnit.KILOWATT_HOUR, listOf("grid_history_from")),
    GRID_EXPORT_ENERGY(MeasurementUnit.KILOWATT_HOUR, listOf("grid_history_to")),
    SOLAR_YIELD_ENERGY(MeasurementUnit.KILOWATT_HOUR, listOf("total_solar_yield")),
    CONSUMPTION_ENERGY(MeasurementUnit.KILOWATT_HOUR, listOf("total_consumption")),
    GRID_NET_POWER(MeasurementUnit.WATT, listOf("from_to_grid", "grid_meter"));

    companion object {
        private val codeIndex: Map<String, DataPoint> = buildMap {
            for (point in DataPoint.entries) {
                for (code in point.apiCodes) {
                    putIfAbsent(code, point)
                }
            }
        }

        fun fromApiCode(code: String): DataPoint? = codeIndex[code]
    }
}

/** Einzelner Zeitreihenpunkt aus den VRM-Statistiken. */
data class MeasurementPoint(
    val timestamp: Timestamp,
    val mean: Double,
    val min: Double? = null,
    val max: Double? = null,
)

/**
 * Einzelner Messwert inklusive Einheit, Zeitbezug, Art und Status.
 * Fehlende oder fehlerhafte Werte haben niemals einen Zahlenwert (insbesondere
 * nicht `0`); `0.0` bleibt ein gültiger Messwert.
 */
data class Measurement(
    val dataPoint: DataPoint,
    val value: Double?,
    val unit: MeasurementUnit,
    val timestamp: Timestamp?,
    val kind: MeasurementKind,
    val status: DataStatus,
    val min: Double? = null,
    val max: Double? = null,
    val sourceCode: String? = null,
    val windowSeconds: Long? = null,
    val source: MeasurementSource = MeasurementSource.VRM_REST_LIVE,
    val receivedAt: Timestamp? = null,
) {
    init {
        val valid = status == DataStatus.CURRENT || status == DataStatus.STALE
        if (valid) {
            require(value != null && value.isFinite()) {
                "Gültige Messwerte müssen einen endlichen Zahlenwert haben"
            }
        } else {
            require(value == null) {
                "Nicht verfügbare, unbekannte oder fehlerhafte Messwerte dürfen keinen Wert haben"
            }
        }
    }

    companion object {
        fun unavailable(
            dataPoint: DataPoint,
            kind: MeasurementKind,
            sourceCode: String? = null,
            windowSeconds: Long? = null,
            source: MeasurementSource = MeasurementSource.VRM_REST_LIVE,
            receivedAt: Timestamp? = null,
        ): Measurement = Measurement(
            dataPoint = dataPoint,
            value = null,
            unit = dataPoint.unit,
            timestamp = null,
            kind = kind,
            status = DataStatus.UNAVAILABLE,
            sourceCode = sourceCode,
            windowSeconds = windowSeconds,
            source = source,
            receivedAt = receivedAt,
        )
    }
}

/**
 * Ausgewertete Zeitreihe eines Datenpunkts mit erkanntem Status.
 *
 * [latestValue] wird für zeitstempellose MQTT-Momentanwerte verwendet;
 * [receivedAt] ist dann der lokale Empfangszeitpunkt und [Measurement.timestamp]
 * bleibt `null`. REST-/Stats-Werte verwenden weiterhin [points] und ihren
 * Messzeitstempel.
 */
data class MeasurementSeries(
    val dataPoint: DataPoint,
    val sourceCode: String?,
    val unit: MeasurementUnit,
    val kind: MeasurementKind,
    val status: DataStatus,
    val points: List<MeasurementPoint> = emptyList(),
    val windowSeconds: Long? = null,
    val source: MeasurementSource = MeasurementSource.VRM_REST_LIVE,
    val receivedAt: Timestamp? = null,
    val latestValue: Double? = null,
) {
    init {
        require(latestValue == null || latestValue.isFinite()) {
            "latestValue muss endlich sein"
        }
    }

    fun latest(): Measurement {
        if (status != DataStatus.CURRENT && status != DataStatus.STALE) {
            return toMeasurement(value = null, timestamp = null)
        }
        if (latestValue != null) {
            return toMeasurement(value = latestValue, timestamp = null)
        }
        val latestPoint = points.maxByOrNull { it.timestamp.epochMillis }
            ?: return Measurement.unavailable(
                dataPoint,
                kind,
                sourceCode,
                windowSeconds,
                source = source,
                receivedAt = receivedAt,
            )
        return toMeasurement(
            value = latestPoint.mean,
            timestamp = latestPoint.timestamp,
            min = latestPoint.min,
            max = latestPoint.max,
        )
    }

    private fun toMeasurement(
        value: Double?,
        timestamp: Timestamp?,
        min: Double? = null,
        max: Double? = null,
    ): Measurement = Measurement(
        dataPoint = dataPoint,
        value = value,
        unit = unit,
        timestamp = timestamp,
        kind = kind,
        status = status,
        min = min,
        max = max,
        sourceCode = sourceCode,
        windowSeconds = windowSeconds,
        source = source,
        receivedAt = receivedAt,
    )

    fun withFreshness(nowEpochMillis: Long, maxAgeMillis: Long): MeasurementSeries {
        require(maxAgeMillis >= 0L)
        if (status != DataStatus.CURRENT) return this
        val referenceMillis = if (latestValue != null) {
            receivedAt?.epochMillis ?: return this
        } else {
            points.maxByOrNull { it.timestamp.epochMillis }?.timestamp?.epochMillis ?: return this
        }
        val ageMillis = nowEpochMillis - referenceMillis
        return if (ageMillis > maxAgeMillis) {
            copy(status = DataStatus.STALE)
        } else {
            this
        }
    }
}

/**
 * Übersetzte Stats-Antwort mit allen bekannten Datenpunkten und den nicht
 * abgebildeten Codes der API-Antwort.
 */
data class MeasurementSnapshot(
    val series: Map<DataPoint, MeasurementSeries>,
    val unknownCodes: Set<String> = emptySet(),
    /** Verbrauchsphasen `L1`–`L3` aus MQTT-Live, sofern vorhanden. */
    val consumptionPhaseSeries: Map<String, MeasurementSeries> = emptyMap(),
) {
    fun measurement(dataPoint: DataPoint): Measurement =
        series[dataPoint]?.latest()
            ?: Measurement.unavailable(dataPoint, MeasurementKind.AVERAGE_15_MIN)

    /** Liefert den aktuellen Verbrauch einer Phase (`L1`–`L3`) oder „nicht verfügbar“. */
    fun consumptionPhase(phase: String): Measurement =
        consumptionPhaseSeries[phase]?.latest()
            ?: Measurement.unavailable(DataPoint.CONSUMPTION, MeasurementKind.CURRENT)

    fun measurements(): Map<DataPoint, Measurement> =
        DataPoint.entries.associateWith { measurement(it) }

    fun statusForCode(code: String): DataStatus {
        val dataPoint = DataPoint.fromApiCode(code)
        if (dataPoint != null) return measurement(dataPoint).status
        return if (code in unknownCodes) DataStatus.UNKNOWN else DataStatus.UNAVAILABLE
    }

    fun withFreshness(nowEpochMillis: Long, maxAgeMillis: Long): MeasurementSnapshot {
        require(maxAgeMillis >= 0L)
        return copy(
            series = series.mapValues { (_, s) ->
                s.withFreshness(nowEpochMillis, maxAgeMillis)
            },
            consumptionPhaseSeries = consumptionPhaseSeries.mapValues { (_, s) ->
                s.withFreshness(nowEpochMillis, maxAgeMillis)
            },
        )
    }
}

/** Ergebnis eines erfolgreichen Messwert-Abrufs für eine Anlage. */
data class SiteMeasurements(
    val siteId: Long,
    val snapshot: MeasurementSnapshot,
    val fetchedAt: Timestamp,
    val freshnessMaxAgeMillis: Long,
)

/** Interne Anlage, unabhängig vom VRM-DTO. */
data class Installation(
    val id: Long,
    val name: String,
    val accessLevel: Int? = null,
    val timezone: String? = null,
    val lastDataTimestamp: Timestamp? = null,
    val hasMains: Boolean? = null,
    val hasGenerator: Boolean? = null,
)
