// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import kotlinx.coroutines.flow.StateFlow

/**
 * Schmale Vordergrund-Sitzung für die Live-Verbindung. Die Umsetzung ist
 * [ForegroundLiveCoordinator]; für Tests und UI-Anbindung genügt diese
 * Schnittstelle. Sie enthält bewusst keine Publish- oder Keep-alive-Operation;
 * der typisierte GX-Keepalive bleibt vollständig innerhalb der Sitzung.
 */
interface LiveSession {
    val state: StateFlow<LiveConnectionState>

    suspend fun start(siteId: Long)

    suspend fun stop()
}
