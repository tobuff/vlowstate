// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Reine Formatierungs- und Konfigurationslogik des Widget-Prototyps. */
object WidgetPrototypeFormatter {
    /**
     * WorkManager erlaubt für periodische Arbeit frühestens 15 Minuten.
     * Der Wert entspricht dem Zielintervall der späteren Widgets.
     */
    const val UPDATE_INTERVAL_MINUTES: Long = 15L

    fun formatLastUpdated(
        epochMillis: Long?,
        zoneId: ZoneId,
        locale: Locale,
    ): String? {
        if (epochMillis == null || epochMillis <= 0L) return null
        return DateTimeFormatter.ofPattern("dd.MM., HH:mm", locale)
            .format(Instant.ofEpochMilli(epochMillis).atZone(zoneId))
    }
}
