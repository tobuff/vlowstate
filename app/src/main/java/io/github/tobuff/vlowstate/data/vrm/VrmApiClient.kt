// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.vrm

import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

sealed interface VrmApiResult<out T> {
    data class Success<T>(val value: T) : VrmApiResult<T>
    data class Failure(val error: VrmApiError) : VrmApiResult<Nothing>
}

sealed interface VrmApiError {
    data class Unauthorized(val errorCode: String?, val message: String?) : VrmApiError
    data class Forbidden(val errorCode: String?, val message: String?) : VrmApiError
    data class RateLimited(val retryAfterSeconds: Long?) : VrmApiError
    data class ServerError(val statusCode: Int) : VrmApiError
    data class HttpError(
        val statusCode: Int,
        val errorCode: String?,
        val message: String?,
    ) : VrmApiError
    data object Timeout : VrmApiError
    data object Offline : VrmApiError
    data class InvalidResponse(val message: String?) : VrmApiError
}

@Serializable
data class VrmUser(
    val id: Long,
    val accessLevel: Int? = null,
    val email: String? = null,
) {
    override fun toString(): String =
        "VrmUser(id=$id, accessLevel=$accessLevel, email=[redacted])"
}

@Serializable
data class VrmExtendedAttribute(
    val code: String = "",
    val rawValue: JsonElement? = null,
    val timestamp: JsonElement? = null,
)

@Serializable
data class VrmInstallation(
    val idSite: Long,
    val name: String = "",
    val accessLevel: Int? = null,
    val timezone: String? = null,
    @SerialName("last_timestamp") val lastTimestamp: Long? = null,
    val hasMains: Int? = null,
    val hasGenerator: Int? = null,
    val identifier: String? = null,
    @SerialName("mqtt_host") val mqttHost: String? = null,
    val extended: List<VrmExtendedAttribute>? = null,
)

enum class VrmStatsType(val apiValue: String) {
    VENUS("venus"),
    LIVE_FEED("live_feed"),
}

@Serializable
private data class VrmInstallationsResponse(
    val success: Boolean = false,
    val records: List<VrmInstallation>? = null,
    val errors: JsonElement? = null,
    @SerialName("error_code") val errorCode: String? = null,
)

@Serializable
private data class VrmMeResponse(
    val success: Boolean = false,
    val user: VrmUser? = null,
    val errors: JsonElement? = null,
    @SerialName("error_code") val errorCode: String? = null,
)

@Serializable
private data class VrmErrorResponse(
    val errors: JsonElement? = null,
    @SerialName("error_code") val errorCode: String? = null,
)

/**
 * Isolierter, ausschließlich lesender VRM-API-Client.
 *
 * Implementiert sind ausschließlich dokumentierte, ungefährliche GET-Endpunkte:
 * `GET /users/me` zur Token-Validierung und Benutzerermittlung,
 * `GET /users/{idUser}/installations?extended=1` für Anlagenliste und
 * Live-Messwerte (`extended[]`) sowie `GET /installations/{idSite}/stats`
 * (nur `venus`/`live_feed`, `interval=15mins`) für die späteren
 * 15-Minuten-Widgets. Es existieren keine schreibenden HTTP-Methoden.
 */
class VrmApiClient(
    private val token: String,
    baseUrl: HttpUrl = VrmApiConfig.BASE_URL.toHttpUrl(),
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val maxAttempts: Int = VrmApiConfig.DEFAULT_MAX_ATTEMPTS,
    private val retryBaseDelayMillis: Long = VrmApiConfig.DEFAULT_RETRY_BASE_DELAY_MILLIS,
) {
    private val baseUrl: HttpUrl = baseUrl
    private val json = Json {
        ignoreUnknownKeys = true
    }

    suspend fun getCurrentUser(): VrmApiResult<VrmUser> = withContext(Dispatchers.IO) {
        val bodyResult = executeGet("users/me")
        val body = when (bodyResult) {
            is RawResult.Success -> bodyResult.body
            is RawResult.Failure -> return@withContext VrmApiResult.Failure(bodyResult.error)
        }
        try {
            val response = json.decodeFromString<VrmMeResponse>(body)
            val user = response.user
            if (response.success && user != null) {
                VrmApiResult.Success(user)
            } else {
                val message = sanitize(
                    extractErrorMessage(response.errors) ?: response.errorCode,
                )
                VrmApiResult.Failure(
                    VrmApiError.InvalidResponse(message ?: "Unerwartete Antwort von /users/me"),
                )
            }
        } catch (e: SerializationException) {
            VrmApiResult.Failure(
                VrmApiError.InvalidResponse(
                    sanitize(e.message) ?: "Antwort konnte nicht gelesen werden",
                ),
            )
        }
    }

    suspend fun getInstallations(userId: Long): VrmApiResult<List<VrmInstallation>> = withContext(Dispatchers.IO) {
        val bodyResult = executeGet("users/$userId/installations?extended=1")
        val body = when (bodyResult) {
            is RawResult.Success -> bodyResult.body
            is RawResult.Failure -> return@withContext VrmApiResult.Failure(bodyResult.error)
        }
        try {
            val response = json.decodeFromString<VrmInstallationsResponse>(body)
            val records = response.records
            if (response.success && records != null) {
                VrmApiResult.Success(records)
            } else {
                val message = sanitize(
                    extractErrorMessage(response.errors) ?: response.errorCode,
                )
                VrmApiResult.Failure(
                    VrmApiError.InvalidResponse(message ?: "Unerwartete Antwort der Anlagenliste"),
                )
            }
        } catch (e: SerializationException) {
            VrmApiResult.Failure(
                VrmApiError.InvalidResponse(
                    sanitize(e.message) ?: "Antwort konnte nicht gelesen werden",
                ),
            )
        }
    }

    suspend fun getStats(
        idSite: Long,
        startSeconds: Long,
        endSeconds: Long,
        type: VrmStatsType,
    ): VrmApiResult<MeasurementSnapshot> = withContext(Dispatchers.IO) {
        if (idSite <= 0L || startSeconds <= 0L || endSeconds <= startSeconds ||
            endSeconds - startSeconds > MAX_STATS_RANGE_SECONDS
        ) {
            return@withContext VrmApiResult.Failure(
                VrmApiError.InvalidResponse("Ungültiger Zeitraum für die Statistikabfrage"),
            )
        }
        val path = "installations/$idSite/stats" +
            "?start=$startSeconds&end=$endSeconds" +
            "&type=${type.apiValue}&interval=15mins"
        val bodyResult = executeGet(path)
        val body = when (bodyResult) {
            is RawResult.Success -> bodyResult.body
            is RawResult.Failure -> return@withContext VrmApiResult.Failure(bodyResult.error)
        }
        when (val translated = VrmStatsTranslator.translate(body)) {
            is StatsTranslationResult.Success -> VrmApiResult.Success(translated.snapshot)
            is StatsTranslationResult.Failure -> VrmApiResult.Failure(
                VrmApiError.InvalidResponse("Stats-Antwort konnte nicht verarbeitet werden"),
            )
        }
    }

    private suspend fun executeGet(path: String): RawResult {
        val url = baseUrl.resolve(path)
            ?: return RawResult.Failure(VrmApiError.InvalidResponse("Ungültige API-Adresse"))
        var attempt = 1
        while (true) {
            val outcome = try {
                executeOnce(url)
            } catch (e: SocketTimeoutException) {
                AttemptOutcome.Retryable(VrmApiError.Timeout, delayMillis = null)
            } catch (e: InterruptedIOException) {
                AttemptOutcome.Retryable(VrmApiError.Timeout, delayMillis = null)
            } catch (e: IOException) {
                AttemptOutcome.Retryable(VrmApiError.Offline, delayMillis = null)
            }

            when (outcome) {
                is AttemptOutcome.Success -> return RawResult.Success(outcome.body)
                is AttemptOutcome.Failure -> {
                    if (!outcome.retryable || attempt >= maxAttempts) {
                        return RawResult.Failure(outcome.error)
                    }
                    val waitMillis = outcome.retryAfterMillis ?: backoffDelay(attempt)
                    if (waitMillis > 0L) {
                        delay(waitMillis)
                    }
                }
                is AttemptOutcome.Retryable -> {
                    if (attempt >= maxAttempts) {
                        return RawResult.Failure(outcome.error)
                    }
                    delay(outcome.delayMillis ?: backoffDelay(attempt))
                }
            }
            attempt++
        }
    }

    private fun executeOnce(url: HttpUrl): AttemptOutcome {
        val request = Request.Builder()
            .url(url)
            .get()
            .header(
                VrmApiConfig.AUTH_HEADER_NAME,
                "${VrmApiConfig.AUTH_SCHEME} $token",
            )
            .header("Accept", "application/json")
            .build()

        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                return AttemptOutcome.Success(body)
            }

            val parsed = parseError(body)
            val error: VrmApiError = when (response.code) {
                401 -> VrmApiError.Unauthorized(parsed.errorCode, parsed.message)
                403 -> VrmApiError.Forbidden(parsed.errorCode, parsed.message)
                429 -> VrmApiError.RateLimited(parseRetryAfter(response.header("Retry-After")))
                in 500..599 -> VrmApiError.ServerError(response.code)
                else -> VrmApiError.HttpError(response.code, parsed.errorCode, parsed.message)
            }
            val retryable = response.code == 429 || response.code in 500..599
            val retryAfterMillis = if (response.code == 429) {
                (error as VrmApiError.RateLimited).retryAfterSeconds
                    ?.coerceAtMost(VrmApiConfig.MAX_RETRY_AFTER_SECONDS)
                    ?.times(1000L)
            } else {
                null
            }
            return AttemptOutcome.Failure(
                error = error,
                retryable = retryable,
                retryAfterMillis = retryAfterMillis,
            )
        }
    }

    private fun parseError(body: String): ParsedError {
        if (body.isBlank()) {
            return ParsedError(null, null)
        }
        return try {
            val parsed = json.decodeFromString<VrmErrorResponse>(body)
            ParsedError(
                errorCode = sanitize(parsed.errorCode),
                message = sanitize(extractErrorMessage(parsed.errors)),
            )
        } catch (e: SerializationException) {
            ParsedError(null, null)
        }
    }

    private fun extractErrorMessage(element: JsonElement?): String? {
        return when (element) {
            null -> null
            is JsonPrimitive -> element.content
            else -> element.toString().take(MAX_ERROR_MESSAGE_LENGTH)
        }
    }

    private fun parseRetryAfter(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val seconds = value.trim().toLongOrNull() ?: return null
        return if (seconds >= 0L) seconds else null
    }

    private fun backoffDelay(attempt: Int): Long {
        val factor = 1L shl (attempt - 1).coerceIn(0, 4)
        return retryBaseDelayMillis * factor
    }

    private fun sanitize(text: String?): String? {
        if (text == null) return null
        val withoutToken = if (token.isNotEmpty()) text.replace(token, REDACTED) else text
        return withoutToken.take(MAX_ERROR_MESSAGE_LENGTH)
    }

    private sealed interface AttemptOutcome {
        data class Success(val body: String) : AttemptOutcome
        data class Failure(
            val error: VrmApiError,
            val retryable: Boolean,
            val retryAfterMillis: Long?,
        ) : AttemptOutcome
        data class Retryable(
            val error: VrmApiError,
            val delayMillis: Long?,
        ) : AttemptOutcome
    }

    private data class ParsedError(
        val errorCode: String?,
        val message: String?,
    )

    private sealed interface RawResult {
        data class Success(val body: String) : RawResult
        data class Failure(val error: VrmApiError) : RawResult
    }

    companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 300
        private const val REDACTED = "[redacted]"
        private const val MAX_STATS_RANGE_SECONDS = 31L * 24L * 60L * 60L

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(VrmApiConfig.CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(VrmApiConfig.READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(VrmApiConfig.WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(VrmApiConfig.CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }
}
