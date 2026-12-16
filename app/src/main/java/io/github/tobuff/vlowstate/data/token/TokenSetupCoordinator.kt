// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.token

import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.data.vrm.VrmApiError
import io.github.tobuff.vlowstate.data.vrm.VrmApiResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class TokenRejection {
    EMPTY,
    INVALID_TOKEN,
    FORBIDDEN,
    RATE_LIMITED,
    SERVER_ERROR,
    TIMEOUT,
    OFFLINE,
    INVALID_RESPONSE,
    STORAGE_ERROR,
}

sealed interface TokenSubmitResult {
    data object Saved : TokenSubmitResult
    data class Rejected(val reason: TokenRejection) : TokenSubmitResult
}

/**
 * Prüft einen Token ausschließlich über GET /users/me und speichert ihn erst
 * nach erfolgreicher Prüfung verschlüsselt. Fehlermeldungen enthalten keine
 * Token-Werte und keine rohen Serverantworten.
 */
class TokenSetupCoordinator(
    private val repository: TokenRepository,
    private val apiClientFactory: (String) -> VrmApiClient = { token -> VrmApiClient(token) },
) {
    suspend fun checkPresence(): TokenPresence = withContext(Dispatchers.IO) {
        repository.checkTokenPresence()
    }

    suspend fun submit(rawToken: String): TokenSubmitResult {
        val token = rawToken.trim()
        if (token.isEmpty()) {
            return TokenSubmitResult.Rejected(TokenRejection.EMPTY)
        }

        val apiError = try {
            when (val result = apiClientFactory(token).getCurrentUser()) {
                is VrmApiResult.Success -> null
                is VrmApiResult.Failure -> result.error
            }
        } catch (e: Exception) {
            return TokenSubmitResult.Rejected(TokenRejection.INVALID_RESPONSE)
        }
        if (apiError != null) {
            return TokenSubmitResult.Rejected(apiError.toRejection())
        }

        val saved = withContext(Dispatchers.IO) {
            repository.saveToken(token)
        }
        return if (saved) {
            TokenSubmitResult.Saved
        } else {
            TokenSubmitResult.Rejected(TokenRejection.STORAGE_ERROR)
        }
    }

    suspend fun deleteToken(): Boolean = withContext(Dispatchers.IO) {
        repository.deleteToken()
    }

    private fun VrmApiError.toRejection(): TokenRejection = when (this) {
        is VrmApiError.Unauthorized -> TokenRejection.INVALID_TOKEN
        is VrmApiError.Forbidden -> TokenRejection.FORBIDDEN
        is VrmApiError.RateLimited -> TokenRejection.RATE_LIMITED
        is VrmApiError.ServerError -> TokenRejection.SERVER_ERROR
        VrmApiError.Timeout -> TokenRejection.TIMEOUT
        VrmApiError.Offline -> TokenRejection.OFFLINE
        is VrmApiError.HttpError -> TokenRejection.INVALID_RESPONSE
        is VrmApiError.InvalidResponse -> TokenRejection.INVALID_RESPONSE
    }
}
