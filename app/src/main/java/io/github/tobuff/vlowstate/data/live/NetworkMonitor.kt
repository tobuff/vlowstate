// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

enum class NetworkStatusEvent {
    AVAILABLE,
    LOST,
}

/**
 * Schmale, testbare Schnittstelle für Netzwerkwechsel im Vordergrund.
 * Die Umsetzung wird ausschließlich während einer aktiven Vordergrund-Sitzung
 * gestartet und beim Beenden der Sitzung wieder abgemeldet.
 */
interface NetworkMonitor {
    fun start(listener: (NetworkStatusEvent) -> Unit)

    fun stop()
}
