// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.measurements

import io.github.tobuff.vlowstate.data.installations.InstallationSelectionStorage
import io.github.tobuff.vlowstate.data.token.TokenLoadResult
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.data.vrm.VrmApiError
import io.github.tobuff.vlowstate.data.vrm.VrmApiResult
import io.github.tobuff.vlowstate.data.vrm.VrmStatsType
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementSeries
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.SiteMeasurements
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class MeasurementLoadError {
    NO_SITE_SELECTED,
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

sealed interface MeasurementLoadResult {
    data class Success(val data: SiteMeasurements) : MeasurementLoadResult
    data class Failure(val error: MeasurementLoadError) : MeasurementLoadResult
}

/**
 * Zustand des gemeinsamen Messwert-Repositories für App und Widgets.
 * Bei einem Fehler bleibt der letzte erfolgreiche Stand (`current`) erhalten,
 * damit die Oberfläche ihn als veraltet/offline kennzeichnen kann.
 */
data class MeasurementRepositoryState(
    val isLoading: Boolean = false,
    val current: SiteMeasurements? = null,
    val error: MeasurementLoadError? = null,
    val lastUpdatedAt: Timestamp? = null,
)

/**
 * Gemeinsame Datenquelle für aktuelle Messwerte einer ausgewählten Anlage.
 *
 * Es werden ausschließlich lesende GET-Aufrufe an
 * `GET /installations/{idSite}/stats` (Typ `venus` und `live_feed`,
 * `interval=15mins`, 24-Stunden-Fenster auf 15-Minuten-Grenzen ausgerichtet)
 * ausgeführt. Pro Anlage läuft höchstens ein Abruf gleichzeitig; parallele
 * Aufrufer warten auf dasselbe Ergebnis, statt doppelte Requests zu erzeugen.
 */
class MeasurementRepository(
    private val tokenRepository: TokenRepository,
    private val selectionStorage: InstallationSelectionStorage,
    private val cacheStorage: MeasurementCacheStorage = NoOpMeasurementCacheStorage,
    private val apiClientFactory: (String) -> VrmApiClient = { token -> VrmApiClient(token) },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val freshnessMaxAgeMillis: Long = DEFAULT_FRESHNESS_MAX_AGE_MILLIS,
    private val windowSeconds: Long = DEFAULT_WINDOW_SECONDS,
) {
    private val mutex = Mutex()
    private var inFlightSiteId: Long? = null
    private var inFlight: CompletableDeferred<MeasurementLoadResult>? = null

    private val _state = MutableStateFlow(MeasurementRepositoryState())
    val state: StateFlow<MeasurementRepositoryState> = _state.asStateFlow()

    init {
        require(freshnessMaxAgeMillis >= 0L)
        require(windowSeconds in 1L..MAX_STATS_RANGE_SECONDS)
    }

    /** Manuelle Aktualisierung der lokal gespeicherten Standardanlage. */
    suspend fun refreshSelected(): MeasurementLoadResult {
        val siteId = try {
            selectionStorage.readSelectedSiteId()?.takeIf { it > 0L }
        } catch (e: Exception) {
            null
        }
        if (siteId == null) {
            return failImmediately(MeasurementLoadError.NO_SITE_SELECTED)
        }
        return refresh(siteId)
    }

    /** Manuelle Aktualisierung einer bestimmten Anlage. */
    suspend fun refresh(siteId: Long): MeasurementLoadResult {
        if (siteId <= 0L) {
            return failImmediately(MeasurementLoadError.NO_SITE_SELECTED)
        }

        val (deferred, isOwner) = mutex.withLock {
            val current = inFlight
            if (current != null && inFlightSiteId == siteId && !current.isCompleted) {
                current to false
            } else {
                val newDeferred = CompletableDeferred<MeasurementLoadResult>()
                inFlight = newDeferred
                inFlightSiteId = siteId
                newDeferred to true
            }
        }
        if (!isOwner) return deferred.await()

        // Nach einem App-Neustart steht der zuletzt gespeicherte Stand sofort
        // bereit, bevor der Netzwerkabruf beginnt. Die Aktualität wird dabei
        // immer neu gegen die aktuelle Uhrzeit bewertet.
        restoreCachedIfNeeded(siteId)
        _state.update { it.copy(isLoading = true, error = null) }
        val result = try {
            performRefresh(siteId)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                clearInFlight(deferred)
                deferred.completeExceptionally(e)
            }
            throw e
        } catch (e: Exception) {
            MeasurementLoadResult.Failure(MeasurementLoadError.INVALID_RESPONSE)
        }

        when (result) {
            is MeasurementLoadResult.Success -> {
                saveCached(result.data)
                _state.update {
                    it.copy(
                        isLoading = false,
                        current = result.data,
                        error = null,
                        lastUpdatedAt = result.data.fetchedAt,
                    )
                }
            }
            is MeasurementLoadResult.Failure -> _state.update {
                it.copy(isLoading = false, error = result.error)
            }
        }
        withContext(NonCancellable) {
            clearInFlight(deferred)
            deferred.complete(result)
        }
        return result
    }

    private suspend fun restoreCachedIfNeeded(siteId: Long) {
        if (cacheStorage === NoOpMeasurementCacheStorage) return
        if (_state.value.current?.siteId == siteId) return
        val cached = readCached(siteId)
        _state.update { state ->
            if (state.current?.siteId == siteId) {
                state
            } else {
                state.copy(
                    current = cached,
                    lastUpdatedAt = cached?.fetchedAt,
                )
            }
        }
    }

    private suspend fun readCached(siteId: Long): SiteMeasurements? =
        withContext(Dispatchers.IO) {
            try {
                val raw = cacheStorage.read(siteId) ?: return@withContext null
                val decoded = MeasurementCacheCodec.decode(siteId, raw)
                    ?: return@withContext null
                decoded.copy(
                    snapshot = decoded.snapshot.withFreshness(
                        clock(),
                        decoded.freshnessMaxAgeMillis,
                    ),
                )
            } catch (e: Exception) {
                null
            }
        }

    private suspend fun saveCached(data: SiteMeasurements) {
        if (cacheStorage === NoOpMeasurementCacheStorage) return
        withContext(Dispatchers.IO) {
            try {
                val payload = MeasurementCacheCodec.encode(data)
                cacheStorage.write(data.siteId, payload)
            } catch (e: Exception) {
                // Ein Cache-Schreibfehler darf den erfolgreichen Abruf nicht verhindern.
            }
        }
    }

    private suspend fun failImmediately(error: MeasurementLoadError): MeasurementLoadResult {
        _state.update { it.copy(isLoading = false, error = error) }
        return MeasurementLoadResult.Failure(error)
    }

    private suspend fun clearInFlight(deferred: CompletableDeferred<MeasurementLoadResult>) {
        mutex.withLock {
            if (inFlight === deferred) {
                inFlight = null
                inFlightSiteId = null
            }
        }
    }

    private suspend fun performRefresh(siteId: Long): MeasurementLoadResult =
        withContext(Dispatchers.IO) {
            val token = when (val loaded = tokenRepository.loadToken()) {
                TokenLoadResult.Absent -> return@withContext MeasurementLoadResult.Failure(
                    MeasurementLoadError.TOKEN_MISSING,
                )
                TokenLoadResult.Unreadable -> return@withContext MeasurementLoadResult.Failure(
                    MeasurementLoadError.TOKEN_UNREADABLE,
                )
                is TokenLoadResult.Available -> loaded.token
            }

            val client = try {
                apiClientFactory(token)
            } catch (e: Exception) {
                return@withContext MeasurementLoadResult.Failure(
                    MeasurementLoadError.INVALID_RESPONSE,
                )
            }

            val nowMillis = clock()
            val endSeconds = (nowMillis / 1000L / BUCKET_SECONDS) * BUCKET_SECONDS
            val startSeconds = endSeconds - windowSeconds
            if (startSeconds <= 0L) {
                return@withContext MeasurementLoadResult.Failure(
                    MeasurementLoadError.INVALID_RESPONSE,
                )
            }

            val venusSnapshot = try {
                when (val result = client.getStats(siteId, startSeconds, endSeconds, VrmStatsType.VENUS)) {
                    is VrmApiResult.Success -> result.value
                    is VrmApiResult.Failure -> return@withContext MeasurementLoadResult.Failure(
                        result.error.toLoadError(),
                    )
                }
            } catch (e: Exception) {
                return@withContext MeasurementLoadResult.Failure(
                    MeasurementLoadError.INVALID_RESPONSE,
                )
            }

            val liveFeedSnapshot = try {
                when (val result = client.getStats(
                    siteId,
                    startSeconds,
                    endSeconds,
                    VrmStatsType.LIVE_FEED,
                )) {
                    is VrmApiResult.Success -> result.value
                    is VrmApiResult.Failure -> return@withContext MeasurementLoadResult.Failure(
                        result.error.toLoadError(),
                    )
                }
            } catch (e: Exception) {
                return@withContext MeasurementLoadResult.Failure(
                    MeasurementLoadError.INVALID_RESPONSE,
                )
            }

            val merged = mergeSnapshots(venusSnapshot, liveFeedSnapshot)
                .onlyCompleteBuckets(startSeconds, endSeconds)
                .withFreshness(nowMillis, freshnessMaxAgeMillis)
            MeasurementLoadResult.Success(
                SiteMeasurements(
                    siteId = siteId,
                    snapshot = merged,
                    fetchedAt = Timestamp.fromMillis(nowMillis),
                    freshnessMaxAgeMillis = freshnessMaxAgeMillis,
                ),
            )
        }

    /**
     * Verwirft Punkte außerhalb des angefragten Fensters und den ggf.
     * zusätzlich gelieferten, noch laufenden Bucket am Fensterende
     * (`timestamp >= end`). Eine Reihe ohne vollständigen Bucket gilt als
     * nicht verfügbar.
     */
    private fun MeasurementSnapshot.onlyCompleteBuckets(
        startSeconds: Long,
        endSeconds: Long,
    ): MeasurementSnapshot {
        val startMillis = startSeconds * 1000L
        val endMillis = endSeconds * 1000L
        val filtered = series.mapValues { (_, value) ->
            if (value.points.isEmpty()) {
                value
            } else {
                val complete = value.points.filter { point ->
                    val ts = point.timestamp.epochMillis
                    ts >= startMillis && ts < endMillis
                }
                if (complete.isEmpty() &&
                    (value.status == DataStatus.CURRENT || value.status == DataStatus.STALE)
                ) {
                    value.copy(points = emptyList(), status = DataStatus.UNAVAILABLE)
                } else {
                    value.copy(points = complete)
                }
            }
        }
        return copy(series = filtered)
    }

    private fun mergeSnapshots(
        primary: MeasurementSnapshot,
        secondary: MeasurementSnapshot,
    ): MeasurementSnapshot {
        val series = DataPoint.entries.associateWith { point ->
            val first = primary.series[point]
            val second = secondary.series[point]
            when {
                first == null && second == null -> MeasurementSeries(
                    dataPoint = point,
                    sourceCode = null,
                    unit = point.unit,
                    kind = MeasurementKind.AVERAGE_15_MIN,
                    status = DataStatus.UNAVAILABLE,
                    points = emptyList(),
                    windowSeconds = BUCKET_SECONDS,
                )
                first == null -> second!!
                second == null -> first
                first.status == DataStatus.UNAVAILABLE -> second
                else -> first
            }
        }
        return MeasurementSnapshot(
            series = series,
            unknownCodes = primary.unknownCodes + secondary.unknownCodes,
        )
    }

    private fun VrmApiError.toLoadError(): MeasurementLoadError = when (this) {
        is VrmApiError.Unauthorized -> MeasurementLoadError.UNAUTHORIZED
        is VrmApiError.Forbidden -> MeasurementLoadError.FORBIDDEN
        is VrmApiError.RateLimited -> MeasurementLoadError.RATE_LIMITED
        is VrmApiError.ServerError -> MeasurementLoadError.SERVER_ERROR
        VrmApiError.Timeout -> MeasurementLoadError.TIMEOUT
        VrmApiError.Offline -> MeasurementLoadError.OFFLINE
        is VrmApiError.HttpError -> MeasurementLoadError.INVALID_RESPONSE
        is VrmApiError.InvalidResponse -> MeasurementLoadError.INVALID_RESPONSE
    }

    companion object {
        const val BUCKET_SECONDS: Long = 900L
        const val DEFAULT_WINDOW_SECONDS: Long = 24L * 60L * 60L
        const val DEFAULT_FRESHNESS_MAX_AGE_MILLIS: Long = 45L * 60L * 1000L
        private const val MAX_STATS_RANGE_SECONDS: Long = 31L * 24L * 60L * 60L
    }
}
