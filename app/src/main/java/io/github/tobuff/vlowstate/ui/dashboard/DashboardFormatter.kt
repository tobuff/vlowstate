// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.Measurement
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** Richtung des Energieflusses zwischen einem Außenbereich und der Mitte. */
enum class DashboardFlowDirection {
    NONE,
    TOWARD_CENTER,
    AWAY_FROM_CENTER,
}

/** Pfeile werden erst oberhalb dieses Betrags angezeigt (strikt größer). */
const val ENERGY_FLOW_ARROW_MIN_WATTS: Double = 100.0

/** Einheitliche Darstellungszustände für Messwerte im Dashboard. */
enum class DashboardDisplayStatus {
    CURRENT,
    STALE,
    UNAVAILABLE,
}

/** Aufgeteilte kWh-Anzeige, damit ganze Zahl und Nachkommateil getrennt
 * ausgerichtet werden können (Kommas bündig untereinander). */
data class EnergyKwhParts(
    val whole: String,
    val fraction: String,
)

/**
 * Reine Formatierungslogik des Dashboards, damit Einheiten, Vorzeichen und
 * Status unabhängig von der Compose-Oberfläche getestet werden können.
 * Nicht verfügbare, unbekannte oder ungültige Werte liefern niemals einen
 * Zahlenwert (insbesondere nicht `0`); `0` bleibt ein gültiger Messwert.
 */
object DashboardFormatter {
    fun displayStatus(status: DataStatus): DashboardDisplayStatus = when (status) {
        DataStatus.CURRENT -> DashboardDisplayStatus.CURRENT
        DataStatus.STALE -> DashboardDisplayStatus.STALE
        DataStatus.UNAVAILABLE, DataStatus.UNKNOWN, DataStatus.INVALID ->
            DashboardDisplayStatus.UNAVAILABLE
    }

    /**
     * Formatiert einen gültigen Messwert mit Einheit oder liefert `null`, wenn
     * der Wert nicht verfügbar/unbekannt/ungültig ist.
     */
    fun formatValue(measurement: Measurement, locale: Locale = Locale.getDefault()): String? {
        if (!measurement.status.isUsable()) return null
        val value = measurement.value ?: return null
        val pattern = when (measurement.dataPoint) {
            DataPoint.BATTERY_SOC,
            DataPoint.BATTERY_POWER,
            DataPoint.PV_POWER,
            DataPoint.CONSUMPTION,
            DataPoint.GRID_NET_POWER,
            -> "#,##0"

            DataPoint.BATTERY_TEMPERATURE -> "#,##0.0"

            DataPoint.GRID_IMPORT_ENERGY,
            DataPoint.GRID_EXPORT_ENERGY,
            DataPoint.SOLAR_YIELD_ENERGY,
            DataPoint.CONSUMPTION_ENERGY,
            -> "#,##0.00"
        }
        return "${decimalFormat(pattern, locale).format(value)} ${measurement.unit.symbol}"
    }

    /**
     * Zahl der vollständig geladenen Sechstel-Balken (0–6). Ein Balken
     * erscheint erst, wenn das entsprechende Sechstel vollständig geladen ist.
     */
    fun batteryBars(socPercent: Double?): Int {
        if (socPercent == null || !socPercent.isFinite() || socPercent <= 0.0) return 0
        if (socPercent >= 100.0) return 6
        return floor(socPercent * 6.0 / 100.0).toInt().coerceIn(0, 6)
    }

    /**
     * Bestimmt die Flussrichtung für einen Außenbereich. Positive Werte
     * bedeuten: PV und Netz speisen in die Mitte ein, Verbrauch und Batterie
     * (Laden) werden aus der Mitte versorgt. Bei höchstens 100 W Betrag oder
     * nicht gültigem Wert erscheint kein Pfeil.
     */
    fun flowDirection(dataPoint: DataPoint, measurement: Measurement): DashboardFlowDirection {
        val value = measurement.value
        if (!measurement.status.isUsable() || value == null || !value.isFinite()) {
            return DashboardFlowDirection.NONE
        }
        if (abs(value) <= ENERGY_FLOW_ARROW_MIN_WATTS) return DashboardFlowDirection.NONE
        return when (dataPoint) {
            DataPoint.PV_POWER,
            DataPoint.GRID_NET_POWER,
            -> if (value > 0.0) {
                DashboardFlowDirection.TOWARD_CENTER
            } else {
                DashboardFlowDirection.AWAY_FROM_CENTER
            }

            DataPoint.CONSUMPTION,
            DataPoint.BATTERY_POWER,
            -> if (value > 0.0) {
                DashboardFlowDirection.AWAY_FROM_CENTER
            } else {
                DashboardFlowDirection.TOWARD_CENTER
            }

            DataPoint.BATTERY_SOC,
            DataPoint.BATTERY_TEMPERATURE,
            DataPoint.GRID_IMPORT_ENERGY,
            DataPoint.GRID_EXPORT_ENERGY,
            DataPoint.SOLAR_YIELD_ENERGY,
            DataPoint.CONSUMPTION_ENERGY,
            -> DashboardFlowDirection.NONE
        }
    }

    /**
     * Formatiert eine Energie-Tagessumme in kWh mit zwei Dezimalstellen.
     * Fehlt der Wert, liefert die Funktion `null`; die Oberfläche zeigt dann
     * den Platzhalter statt einer erfundenen `0`.
     */
    fun formatEnergyKwh(
        value: Double?,
        locale: Locale = Locale.getDefault(),
    ): String? = formatEnergyKwhParts(value, locale)?.let { parts ->
        parts.whole + parts.fraction
    }

    /**
     * Zerlegt die kWh-Ausgabe am Dezimaltrennzeichen, damit die Oberfläche
     * die Kommas der verschiedenen Zeilen bündig ausrichten kann.
     */
    fun formatEnergyKwhParts(
        value: Double?,
        locale: Locale = Locale.getDefault(),
    ): EnergyKwhParts? {
        if (value == null || !value.isFinite()) return null
        val symbols = DecimalFormatSymbols(locale)
        val format = DecimalFormat("#,##0.00", symbols).apply { isGroupingUsed = true }
        val text = format.format(value)
        val separator = symbols.decimalSeparator
        val splitIndex = text.indexOf(separator)
        return if (splitIndex < 0) {
            EnergyKwhParts(whole = text, fraction = " kWh")
        } else {
            EnergyKwhParts(
                whole = text.substring(0, splitIndex),
                fraction = text.substring(splitIndex) + " kWh",
            )
        }
    }

    /**
     * Vorzeichen der Batterieleistung für die Anzeige: `+` beim Laden,
     * `-` beim Entladen; kleine Rundungsbeträge bis 0,5 W erhalten kein
     * Vorzeichen. Bei ungültigem Wert `null`.
     */
    fun batteryPowerSign(value: Double?): String? {
        if (value == null || !value.isFinite()) return null
        return when {
            value > 0.5 -> "+"
            value < -0.5 -> "-"
            else -> ""
        }
    }

    /**
     * Anteil (0–1) eines kWh-Werts für die horizontale Balkenanzeige,
     * bezogen auf den größten gültigen Wert der angezeigten Zeilen.
     */
    fun energyBarFraction(value: Double?, scaleMax: Double?): Float {
        if (value == null || !value.isFinite() || value <= 0.0) return 0f
        if (scaleMax == null || !scaleMax.isFinite() || scaleMax <= 0.0) return 0f
        return (value / scaleMax).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Formatiert die optionale Batterietemperatur. Fehlt der Wert oder ist er
     * nicht verfügbar/ungültig, liefert die Funktion `null`; die Oberfläche
     * blendet die Temperatur dann vollständig aus.
     */
    fun formatBatteryTemperature(
        measurement: Measurement?,
        locale: Locale = Locale.getDefault(),
    ): String? {
        if (measurement == null) return null
        if (measurement.dataPoint != DataPoint.BATTERY_TEMPERATURE) return null
        return formatValue(measurement, locale)
    }

    fun formatTimestamp(epochMillis: Long, zoneId: ZoneId, locale: Locale): String =
        DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm:ss", locale)
            .format(Instant.ofEpochMilli(epochMillis).atZone(zoneId))

    fun formatValueTime(epochMillis: Long, zoneId: ZoneId, locale: Locale): String =
        DateTimeFormatter.ofPattern("dd.MM., HH:mm:ss", locale)
            .format(Instant.ofEpochMilli(epochMillis).atZone(zoneId))

    private fun decimalFormat(pattern: String, locale: Locale): DecimalFormat =
        DecimalFormat(pattern, DecimalFormatSymbols(locale)).apply { isGroupingUsed = true }

    private fun DataStatus.isUsable(): Boolean =
        this == DataStatus.CURRENT || this == DataStatus.STALE
}
