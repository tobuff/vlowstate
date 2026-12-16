// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.vrm

/**
 * Zentrale, unveränderliche Konfiguration des VRM-API-Clients.
 *
 * Der Client ist ausschließlich lesend (GET) und dient dem Monitoring.
 */
object VrmApiConfig {
    const val BASE_URL: String = "https://vrmapi.victronenergy.com/v2/"

    const val AUTH_HEADER_NAME: String = "x-authorization"
    const val AUTH_SCHEME: String = "Token"

    const val DEFAULT_MAX_ATTEMPTS: Int = 3
    const val DEFAULT_RETRY_BASE_DELAY_MILLIS: Long = 500L
    const val MAX_RETRY_AFTER_SECONDS: Long = 60L

    const val CONNECT_TIMEOUT_SECONDS: Long = 10L
    const val READ_TIMEOUT_SECONDS: Long = 15L
    const val WRITE_TIMEOUT_SECONDS: Long = 10L
    const val CALL_TIMEOUT_SECONDS: Long = 20L
}
