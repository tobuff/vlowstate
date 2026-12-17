// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.installations

import io.github.tobuff.vlowstate.data.token.TokenLoadResult
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.data.vrm.VrmApiError
import io.github.tobuff.vlowstate.data.vrm.VrmApiResult
import io.github.tobuff.vlowstate.data.vrm.toDomain
import io.github.tobuff.vlowstate.domain.model.Installation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class InstallationLoadError {
    TOKEN_MISSING,
    TOKEN_UNREADABLE,
    UNAUTHORIZED,
    FORBIDDEN,
    RATE_LIMITED,
    SERVER_ERROR,
    TIMEOUT,
    OFFLINE,
    INVALID_RESPONSE,
}

sealed interface InstallationsLoadResult {
    data class Success(val installations: List<Installation>) : InstallationsLoadResult
    data class Failure(val error: InstallationLoadError) : InstallationsLoadResult
}

/**
 * Ruft die zugänglichen Anlagen ausschließlich lesend ab:
 * `GET /users/me` und danach `GET /users/{idUser}/installations?extended=1`.
 * Verwaltet zusätzlich die lokal gespeicherte Standardanlage.
 * Fehlermeldungen enthalten keine Token-Werte und keine rohen Serverantworten.
 */
class InstallationCoordinator(
    private val tokenRepository: TokenRepository,
    private val selectionStorage: InstallationSelectionStorage,
    private val apiClientFactory: (String) -> VrmApiClient = { token -> VrmApiClient(token) },
) {
    @Volatile
    private var cachedInstallations: List<Installation>? = null

    /** Nach einem Tokenwechsel wird der zwischengespeicherte Anlagenbestand verworfen. */
    fun onTokenChanged() {
        cachedInstallations = null
    }

    suspend fun loadInstallations(): InstallationsLoadResult = withContext(Dispatchers.IO) {
        val token = when (val loaded = tokenRepository.loadToken()) {
            TokenLoadResult.Absent -> return@withContext InstallationsLoadResult.Failure(
                InstallationLoadError.TOKEN_MISSING,
            )
            TokenLoadResult.Unreadable -> return@withContext InstallationsLoadResult.Failure(
                InstallationLoadError.TOKEN_UNREADABLE,
            )
            is TokenLoadResult.Available -> loaded.token
        }

        val client = try {
            apiClientFactory(token)
        } catch (e: Exception) {
            return@withContext InstallationsLoadResult.Failure(InstallationLoadError.INVALID_RESPONSE)
        }

        val user = try {
            when (val result = client.getCurrentUser()) {
                is VrmApiResult.Success -> result.value
                is VrmApiResult.Failure -> return@withContext InstallationsLoadResult.Failure(
                    result.error.toLoadError(),
                )
            }
        } catch (e: Exception) {
            return@withContext InstallationsLoadResult.Failure(InstallationLoadError.INVALID_RESPONSE)
        }

        try {
            when (val result = client.getInstallations(user.id)) {
                is VrmApiResult.Success -> {
                    val installations = result.value.map { it.toDomain() }
                    cachedInstallations = installations
                    InstallationsLoadResult.Success(installations)
                }
                is VrmApiResult.Failure -> InstallationsLoadResult.Failure(
                    result.error.toLoadError(),
                )
            }
        } catch (e: Exception) {
            InstallationsLoadResult.Failure(InstallationLoadError.INVALID_RESPONSE)
        }
    }

    suspend fun resolveSelection(installations: List<Installation>): Long? =
        withContext(Dispatchers.IO) {
            val saved = selectedSiteId() ?: return@withContext null
            if (installations.any { it.id == saved }) {
                saved
            } else {
                runCatching { selectionStorage.clearSelectedSiteId() }
                null
            }
        }

    /**
     * Liefert den Namen einer Anlage aus dem zuletzt erfolgreich geladenen
     * Bestand; nur wenn noch nichts geladen wurde, wird die Anlagenliste
     * einmalig nachgeladen. Fehler ergeben `null` (kein Fallback auf eine ID).
     */
    suspend fun resolveSiteName(siteId: Long): String? {
        if (siteId <= 0L) return null
        val cached = cachedInstallations?.firstOrNull { it.id == siteId }
        if (cached != null) return cached.name.takeIf { it.isNotBlank() }
        val loaded = loadInstallations() as? InstallationsLoadResult.Success ?: return null
        return loaded.installations.firstOrNull { it.id == siteId }?.name?.takeIf { it.isNotBlank() }
    }

    /**
     * Liefert die von VRM gemeldete Zeitzone der Anlage für die lokale
     * Tagesgrenze der kWh-Auswertung; Fehler ergeben `null`.
     */
    suspend fun resolveSiteTimezone(siteId: Long): String? {
        if (siteId <= 0L) return null
        val cached = cachedInstallations?.firstOrNull { it.id == siteId }
        if (cached != null) return cached.timezone
        val loaded = loadInstallations() as? InstallationsLoadResult.Success ?: return null
        return loaded.installations.firstOrNull { it.id == siteId }?.timezone
    }

    fun selectedSiteId(): Long? = try {
        selectionStorage.readSelectedSiteId()?.takeIf { it > 0L }
    } catch (e: Exception) {
        null
    }

    suspend fun selectInstallation(siteId: Long): Boolean = withContext(Dispatchers.IO) {
        if (siteId <= 0L) return@withContext false
        try {
            selectionStorage.writeSelectedSiteId(siteId)
        } catch (e: Exception) {
            false
        }
    }

    suspend fun clearSelection(): Boolean = withContext(Dispatchers.IO) {
        try {
            selectionStorage.clearSelectedSiteId()
        } catch (e: Exception) {
            false
        }
    }

    private fun VrmApiError.toLoadError(): InstallationLoadError = when (this) {
        is VrmApiError.Unauthorized -> InstallationLoadError.UNAUTHORIZED
        is VrmApiError.Forbidden -> InstallationLoadError.FORBIDDEN
        is VrmApiError.RateLimited -> InstallationLoadError.RATE_LIMITED
        is VrmApiError.ServerError -> InstallationLoadError.SERVER_ERROR
        VrmApiError.Timeout -> InstallationLoadError.TIMEOUT
        VrmApiError.Offline -> InstallationLoadError.OFFLINE
        is VrmApiError.HttpError -> InstallationLoadError.INVALID_RESPONSE
        is VrmApiError.InvalidResponse -> InstallationLoadError.INVALID_RESPONSE
    }
}
