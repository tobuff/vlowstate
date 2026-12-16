// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.data.vrm.VrmApiError
import io.github.tobuff.vlowstate.data.vrm.VrmApiResult

/**
 * Aufgelöste, nur im Speicher gehaltene Verbindungsdaten einer Anlage.
 * Benutzername (VRM-E-Mail) und Token werden in der Textdarstellung
 * vollständig redigiert.
 */
data class ResolvedLiveConnection(
    val siteId: Long,
    val host: String,
    val portalId: String,
    val username: String,
    val token: String,
) {
    override fun toString(): String =
        "ResolvedLiveConnection(siteId=$siteId, host=$host, portalId=$portalId, " +
            "username=[redacted], token=[redacted])"
}

sealed interface VrmLiveConnectionResolution {
    data class Success(val connection: ResolvedLiveConnection) : VrmLiveConnectionResolution
    data class Failure(val error: LiveConnectionError) : VrmLiveConnectionResolution
}

fun interface VrmLiveConnectionResolver {
    suspend fun resolve(siteId: Long, token: String): VrmLiveConnectionResolution
}

/**
 * Ermittelt Broker-Host (`mqtt_host`), Portal-ID (`identifier`) und
 * MQTT-Benutzername (VRM-E-Mail aus `/users/me`) ausschließlich lesend über
 * die bestehende VRM-REST-API. Es werden keine Zugangsdaten geloggt oder
 * gespeichert.
 */
class VrmRestLiveConnectionResolver(
    private val apiClientFactory: (String) -> VrmApiClient = { token -> VrmApiClient(token) },
) : VrmLiveConnectionResolver {
    override suspend fun resolve(
        siteId: Long,
        token: String,
    ): VrmLiveConnectionResolution {
        if (siteId <= 0L || token.isBlank()) {
            return VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION)
        }
        val client = try {
            apiClientFactory(token)
        } catch (e: Exception) {
            return VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION)
        }

        val user = when (val result = client.getCurrentUser()) {
            is VrmApiResult.Success -> result.value
            is VrmApiResult.Failure -> return VrmLiveConnectionResolution.Failure(
                result.error.toLiveConnectionError(),
            )
        }
        val username = user.email?.trim()?.takeIf { it.isNotBlank() }
            ?: return VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION)

        val installations = when (val result = client.getInstallations(user.id)) {
            is VrmApiResult.Success -> result.value
            is VrmApiResult.Failure -> return VrmLiveConnectionResolution.Failure(
                result.error.toLiveConnectionError(),
            )
        }
        val installation = installations.firstOrNull { it.idSite == siteId }
            ?: return VrmLiveConnectionResolution.Failure(LiveConnectionError.NOT_AUTHORIZED)

        val host = installation.mqttHost?.trim()?.takeIf { VrmMqttConfig.isValidBrokerHost(it) }
            ?: return VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION)
        val portalId = installation.identifier?.trim()?.takeIf { VrmMqttConfig.isValidPortalId(it) }
            ?: return VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION)

        return VrmLiveConnectionResolution.Success(
            ResolvedLiveConnection(
                siteId = siteId,
                host = host,
                portalId = portalId,
                username = username,
                token = token,
            ),
        )
    }
}

internal fun VrmApiError.toLiveConnectionError(): LiveConnectionError = when (this) {
    is VrmApiError.Unauthorized -> LiveConnectionError.AUTHENTICATION_FAILED
    is VrmApiError.Forbidden -> LiveConnectionError.NOT_AUTHORIZED
    is VrmApiError.RateLimited -> LiveConnectionError.RATE_LIMITED
    is VrmApiError.ServerError -> LiveConnectionError.SERVER_ERROR
    VrmApiError.Timeout -> LiveConnectionError.TIMEOUT
    VrmApiError.Offline -> LiveConnectionError.NETWORK_UNAVAILABLE
    is VrmApiError.HttpError -> LiveConnectionError.INVALID_RESPONSE
    is VrmApiError.InvalidResponse -> LiveConnectionError.INVALID_RESPONSE
}
