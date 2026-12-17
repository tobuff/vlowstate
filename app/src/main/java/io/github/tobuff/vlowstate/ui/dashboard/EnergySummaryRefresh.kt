// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Takt für den Energietextblock unter dem Dashboard. Die 15-Minuten-Statistik
 * wird nur bei sichtbarem Dashboard im Vordergrund einmal pro Minute neu
 * geladen; im Hintergrund läuft keine Aktualisierung. Die Live-Messwerte
 * bleiben ereignisgesteuert über MQTT und werden nicht gepollt.
 */
object EnergySummaryRefresh {
    const val INTERVAL_MILLIS: Long = 60_000L
}

class EnergySummaryRefresher(
    private val intervalMillis: Long = EnergySummaryRefresh.INTERVAL_MILLIS,
) {
    init {
        require(intervalMillis > 0L) { "Aktualisierungsintervall muss positiv sein" }
    }

    suspend fun run(refresh: suspend () -> Unit) {
        while (currentCoroutineContext().isActive) {
            refresh()
            delay(intervalMillis)
        }
    }
}
