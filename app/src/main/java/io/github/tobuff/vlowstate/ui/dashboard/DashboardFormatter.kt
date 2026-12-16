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

/** Einheitliche Darstellungszustände für Messwerte im Dashboard. */
enum class DashboardDisplayStatus {
    CURRENT,
    STALE,
    UNAVAILABLE,
}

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
        val valid = measurement.status == DataStatus.CURRENT || measurement.status == DataStatus.STALE
        val value = measurement.value
        if (!valid || value == null) return null
        val pattern = when (measurement.dataPoint) {
            DataPoint.BATTERY_SOC,
            DataPoint.PV_POWER,
            DataPoint.CONSUMPTION,
            DataPoint.GRID_NET_POWER,
            -> "#,##0"

            DataPoint.GRID_IMPORT_ENERGY,
            DataPoint.GRID_EXPORT_ENERGY,
            -> "#,##0.00"
        }
        val format = DecimalFormat(pattern, DecimalFormatSymbols(locale))
        format.isGroupingUsed = true
        return "${format.format(value)} ${measurement.unit.symbol}"
    }

    fun formatTimestamp(epochMillis: Long, zoneId: ZoneId, locale: Locale): String =
        DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm:ss", locale)
            .format(Instant.ofEpochMilli(epochMillis).atZone(zoneId))

    fun formatValueTime(epochMillis: Long, zoneId: ZoneId, locale: Locale): String =
        DateTimeFormatter.ofPattern("dd.MM., HH:mm:ss", locale)
            .format(Instant.ofEpochMilli(epochMillis).atZone(zoneId))
}
