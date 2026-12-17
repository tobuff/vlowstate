// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Reine Formatierungs- und Zeitlogik der Widgets. Die Anzeige verwendet
 * lokale Zeit der Gerätezeitzone; die Fensterausrichtung selbst erfolgt
 * unabhängig von Sommer-/Winterzeit auf UTC-Viertelstunden.
 */
object WidgetFormatter {
    /** WorkManager erlaubt für periodische Arbeit frühestens 15 Minuten. */
    const val UPDATE_INTERVAL_MINUTES: Long = 15L

    fun formatBatterySoc(value: Double, locale: Locale): String? {
        if (!value.isFinite()) return null
        return "${decimalFormat("#,##0", locale).format(value)} %"
    }

    fun formatPowerWatts(value: Double, locale: Locale): String? {
        if (!value.isFinite()) return null
        return "${decimalFormat("#,##0", locale).format(value)} W"
    }

    /** Formatiert das 15-Minuten-Fenster in lokaler Zeit, inklusive Datum bei Tageswechsel. */
    fun formatWindow(
        startMillis: Long,
        endMillis: Long,
        zoneId: ZoneId,
        locale: Locale,
    ): String {
        val start = Instant.ofEpochMilli(startMillis).atZone(zoneId)
        val end = Instant.ofEpochMilli(endMillis).atZone(zoneId)
        return if (start.toLocalDate() == end.toLocalDate()) {
            val formatter = DateTimeFormatter.ofPattern("HH:mm", locale)
            "${formatter.format(start)}–${formatter.format(end)}"
        } else {
            val formatter = DateTimeFormatter.ofPattern("dd.MM., HH:mm", locale)
            "${formatter.format(start)}–${formatter.format(end)}"
        }
    }

    /** Alter eines Bucket-Endes in vollen Minuten; Werte in der Zukunft ergeben 0. */
    fun ageMinutes(nowMillis: Long, referenceMillis: Long?): Long {
        if (referenceMillis == null) return 0L
        return ((nowMillis - referenceMillis).coerceAtLeast(0L)) / 60_000L
    }

    private fun decimalFormat(pattern: String, locale: Locale): DecimalFormat =
        DecimalFormat(pattern, DecimalFormatSymbols(locale)).apply { isGroupingUsed = true }
}
