// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.measurements

import io.github.tobuff.vlowstate.data.installations.InstallationSelectionStorage
import io.github.tobuff.vlowstate.data.live.LiveMeasurementUpdate
import io.github.tobuff.vlowstate.data.token.TokenLoadResult
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.data.vrm.VrmApiError
import io.github.tobuff.vlowstate.data.vrm.VrmApiResult
import io.github.tobuff.vlowstate.data.vrm.VrmInstallation
import io.github.tobuff.vlowstate.data.vrm.VrmLiveMeasurementsTranslator
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementSeries
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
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

private class LiveLayers(
    val siteId: Long,
    val restSeries: MutableMap<DataPoint, MeasurementSeries>,
    val mqttSeries: MutableMap<DataPoint, MeasurementSeries>,
    val mqttSources: MutableMap<DataPoint, String>,
    val consumptionPhases: MutableMap<String, MeasurementSeries>,
    val fetchedAt: Timestamp,
    val freshnessMaxAgeMillis: Long,
    val unknownCodes: Set<String>,
)

/**
 * Gemeinsame Datenquelle für aktuelle Messwerte einer ausgewählten Anlage.
 *
 * Für die App werden ausschließlich lesende GET-Aufrufe an
 * `GET /users/me` (nur beim ersten Abruf bzw. nach Tokenwechsel) und
 * `GET /users/{idUser}/installations?extended=1` ausgeführt. Aus den
 * `extended[]`-Einträgen mit Sekunden-Zeitstempeln werden Momentanwerte
 * (Live-Daten) übersetzt; 15-Minuten-Mittelwerte aus `/stats` bleiben den
 * Widgets vorbehalten.
 *
 * Pro Anlage läuft höchstens ein Abruf gleichzeitig; parallele Aufrufer
 * warten auf dasselbe Ergebnis, statt doppelte Requests zu erzeugen.
 *
 * MQTT-Updates werden als eigene Schicht über die REST-Basis gelegt:
 * - Ein gültiger MQTT-Wert ersetzt einen älteren REST-Wert desselben
 *   Datenpunkts, ohne andere Punkte zu verändern.
 * - Ein REST-Snapshot überschreibt keinen MQTT-Wert, der nach Beginn des
 *   Snapshots empfangen wurde; ältere MQTT-Werte werden durch den neuen
 *   Snapshot ersetzt.
 * - MQTT „nicht verfügbar“ entfernt nur die MQTT-Quelle. Ist eine gültige
 *   REST-Quelle vorhanden, wird diese angezeigt; sonst bleibt der Wert
 *   „nicht verfügbar“ und wird niemals `0`.
 * - Für PV- und Netzwerte gilt pro Datenpunkt genau eine MQTT-Topic (erste
 *   gültige Topic gewinnt). Beim Verbrauch werden die Phasenwerte (`L1` bis
 *   `L3`) zusammengeführt: Der Live-Gesamtwert wird nur gebildet, solange
 *   alle bekannten Phasen gültig sind; fehlt eine Phase oder ist sie nicht
 *   verfügbar, bleibt der REST-Gesamtwert als Fallback stehen. So wird ein
 *   Teilwert niemals als Gesamtverbrauch angezeigt.
 */
class MeasurementRepository(
    private val tokenRepository: TokenRepository,
    private val selectionStorage: InstallationSelectionStorage,
    private val cacheStorage: MeasurementCacheStorage = NoOpMeasurementCacheStorage,
    private val apiClientFactory: (String) -> VrmApiClient = { token -> VrmApiClient(token) },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val freshnessMaxAgeMillis: Long = DEFAULT_FRESHNESS_MAX_AGE_MILLIS,
) {
    private val mutex = Mutex()
    private var inFlightSiteId: Long? = null
    private var inFlight: CompletableDeferred<MeasurementLoadResult>? = null

    private val layersLock = Any()
    private val cacheWriteLock = Any()
    private var layers: LiveLayers? = null

    @Volatile
    private var cachedUserId: Long? = null

    private val _state = MutableStateFlow(MeasurementRepositoryState())
    val state: StateFlow<MeasurementRepositoryState> = _state.asStateFlow()

    init {
        require(freshnessMaxAgeMillis >= 0L)
    }

    /**
     * Nach einem Tokenwechsel werden nur im Speicher gehaltene Zuordnungen
     * (Benutzer-ID, REST-/MQTT-Schichten und sichtbarer Stand) verworfen,
     * damit keine Daten des alten Tokens weiterverwendet werden.
     */
    fun onTokenChanged() {
        cachedUserId = null
        synchronized(layersLock) {
            layers = null
            _state.update { state ->
                state.copy(
                    isLoading = false,
                    current = null,
                    error = null,
                    lastUpdatedAt = null,
                )
            }
        }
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
        val refreshStartedAt = clock()
        val rawResult = try {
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

        val result = when (rawResult) {
            is MeasurementLoadResult.Success -> {
                val merged = synchronized(layersLock) {
                    mergeRestSnapshotLocked(siteId, rawResult.data, refreshStartedAt)
                }
                MeasurementLoadResult.Success(merged)
            }
            is MeasurementLoadResult.Failure -> {
                _state.update { it.copy(isLoading = false, error = rawResult.error) }
                rawResult
            }
        }
        withContext(NonCancellable) {
            clearInFlight(deferred)
            deferred.complete(result)
        }
        return result
    }

    /**
     * Übernimmt bereits normalisierte MQTT-Updates für die aktuell angezeigte
     * Anlage. Updates für andere Anlagen, für nicht ausgewählte Anlagen oder
     * unmittelbar nach einem Anlagenwechsel werden ignoriert. Die Methode ist
     * blockierungsarm und kann direkt aus dem MQTT-Callback aufgerufen werden.
     *
     * @return `true`, wenn mindestens ein Update den sichtbaren Stand verändert hat.
     */
    fun applyLiveUpdates(siteId: Long, updates: List<LiveMeasurementUpdate>): Boolean {
        if (siteId <= 0L || updates.isEmpty()) return false
        val selected = try {
            selectionStorage.readSelectedSiteId()?.takeIf { it > 0L }
        } catch (e: Exception) {
            null
        }
        if (selected != null && selected != siteId) return false

        return synchronized(layersLock) {
            val current = _state.value.current
            val existingLayers = layers?.takeIf { it.siteId == siteId }
            var createdLayers = false
            val target = when {
                existingLayers != null -> existingLayers
                current != null && current.siteId == siteId -> {
                    layersFromSnapshot(current).also { layers = it }
                }
                current == null && selected == siteId -> {
                    val nowMillis = clock()
                    val fallbackTime = when {
                        nowMillis > 0L -> Timestamp.fromMillis(nowMillis)
                        else -> updates.firstOrNull()?.receivedAt ?: return@synchronized false
                    }
                    val placeholder = LiveLayers(
                        siteId = siteId,
                        restSeries = mutableMapOf(),
                        mqttSeries = mutableMapOf(),
                        mqttSources = mutableMapOf(),
                        consumptionPhases = mutableMapOf(),
                        fetchedAt = fallbackTime,
                        freshnessMaxAgeMillis = freshnessMaxAgeMillis,
                        unknownCodes = emptySet(),
                    )
                    layers = placeholder
                    createdLayers = true
                    placeholder
                }
                else -> return@synchronized false
            }

            var changed = false
            for (update in updates) {
                if (applySingleUpdate(target, update)) changed = true
            }
            if (!changed) {
                if (createdLayers && _state.value.current == null) {
                    layers = null
                }
                return@synchronized false
            }

            val data = buildSiteMeasurements(target)
            _state.update { state ->
                state.copy(
                    current = data,
                    lastUpdatedAt = maxOfTimestamp(state.lastUpdatedAt, latestActivityAt(data)),
                )
            }
            persistCache(data)
            true
        }
    }

    private fun applySingleUpdate(layers: LiveLayers, update: LiveMeasurementUpdate): Boolean {
        val point = update.dataPoint
        if (!isValidLiveUpdate(update)) return false
        if (point == DataPoint.CONSUMPTION) {
            return applyConsumptionPhaseUpdate(layers, update)
        }
        val status = update.status
        val value = update.value
        val receivedAt = update.receivedAt

        val rest = layers.restSeries[point]
        if (rest != null && rest.kind != MeasurementKind.CURRENT) return false
        val existingMqtt = layers.mqttSeries[point]
        if (existingMqtt != null && existingMqtt.kind != MeasurementKind.CURRENT) return false
        val existingReceived = existingMqtt?.receivedAt?.epochMillis
        if (existingReceived != null && existingReceived > receivedAt.epochMillis) return false

        val lockedSource = layers.mqttSources[point]
        if (lockedSource != null && lockedSource != update.topic) return false

        if (status == DataStatus.CURRENT) {
            if (rest != null && isUsable(rest.status)) {
                val restReceived = rest.receivedAt?.epochMillis ?: layers.fetchedAt.epochMillis
                if (restReceived > receivedAt.epochMillis) return false
            }
            layers.mqttSeries[point] = MeasurementSeries(
                dataPoint = point,
                sourceCode = update.topic,
                unit = point.unit,
                kind = MeasurementKind.CURRENT,
                status = DataStatus.CURRENT,
                points = emptyList(),
                windowSeconds = null,
                source = MeasurementSource.VRM_MQTT,
                receivedAt = receivedAt,
                latestValue = value!!,
            )
            layers.mqttSources[point] = update.topic
            return true
        }

        layers.mqttSeries[point] = MeasurementSeries(
            dataPoint = point,
            sourceCode = update.topic,
            unit = point.unit,
            kind = MeasurementKind.CURRENT,
            status = DataStatus.UNAVAILABLE,
            points = emptyList(),
            windowSeconds = null,
            source = MeasurementSource.VRM_MQTT,
            receivedAt = receivedAt,
            latestValue = null,
        )
        return true
    }

    private fun isValidLiveUpdate(update: LiveMeasurementUpdate): Boolean {
        if (update.topic.isBlank()) return false
        if (update.unit != update.dataPoint.unit) return false
        val status = update.status
        if (status != DataStatus.CURRENT && status != DataStatus.UNAVAILABLE) return false
        val value = update.value
        if (status == DataStatus.CURRENT) {
            if (value == null || !value.isFinite()) return false
        } else {
            if (value != null) return false
        }
        return update.receivedAt.epochMillis > 0L
    }

    private fun applyConsumptionPhaseUpdate(
        layers: LiveLayers,
        update: LiveMeasurementUpdate,
    ): Boolean {
        val phase = update.consumptionPhase ?: return false
        if (phase !in CONSUMPTION_PHASES) return false
        val status = update.status
        val receivedAt = update.receivedAt
        val existing = layers.consumptionPhases[phase]
        val existingReceived = existing?.receivedAt?.epochMillis
        if (existingReceived != null && existingReceived > receivedAt.epochMillis) return false

        val phaseSeries = MeasurementSeries(
            dataPoint = DataPoint.CONSUMPTION,
            sourceCode = update.topic,
            unit = DataPoint.CONSUMPTION.unit,
            kind = MeasurementKind.CURRENT,
            status = status,
            points = emptyList(),
            windowSeconds = null,
            source = MeasurementSource.VRM_MQTT,
            receivedAt = receivedAt,
            latestValue = if (status == DataStatus.CURRENT) update.value else null,
        )
        if (existing == phaseSeries) return false
        layers.consumptionPhases[phase] = phaseSeries
        recomputeConsumptionTotal(layers, restCutoffMillis = null)
        return true
    }

    private fun recomputeConsumptionTotal(
        layers: LiveLayers,
        restCutoffMillis: Long?,
    ): Boolean {
        val previous = layers.mqttSeries[DataPoint.CONSUMPTION]
        val phases = layers.consumptionPhases.entries.sortedBy { it.key }
        if (phases.isEmpty()) {
            if (previous == null) return false
            layers.mqttSeries.remove(DataPoint.CONSUMPTION)
            return true
        }

        val latestReceivedAt = phases
            .mapNotNull { it.value.receivedAt }
            .maxByOrNull { it.epochMillis }
        val allCurrent = phases.all { (_, series) ->
            series.status == DataStatus.CURRENT &&
                series.latestValue?.isFinite() == true
        }
        val sourceCode = phases
            .mapNotNull { it.value.sourceCode }
            .joinToString(",")
        val total = if (allCurrent && latestReceivedAt != null) {
            MeasurementSeries(
                dataPoint = DataPoint.CONSUMPTION,
                sourceCode = sourceCode,
                unit = DataPoint.CONSUMPTION.unit,
                kind = MeasurementKind.CURRENT,
                status = DataStatus.CURRENT,
                points = emptyList(),
                windowSeconds = null,
                source = MeasurementSource.VRM_MQTT,
                receivedAt = latestReceivedAt,
                latestValue = phases.sumOf { it.value.latestValue!! },
            )
        } else {
            MeasurementSeries(
                dataPoint = DataPoint.CONSUMPTION,
                sourceCode = sourceCode,
                unit = DataPoint.CONSUMPTION.unit,
                kind = MeasurementKind.CURRENT,
                status = DataStatus.UNAVAILABLE,
                points = emptyList(),
                windowSeconds = null,
                source = MeasurementSource.VRM_MQTT,
                receivedAt = latestReceivedAt,
                latestValue = null,
            )
        }

        val suppressedByRest = if (restCutoffMillis != null) {
            latestReceivedAt == null || latestReceivedAt.epochMillis <= restCutoffMillis
        } else {
            val rest = layers.restSeries[DataPoint.CONSUMPTION]
            if (rest != null && isUsable(rest.status)) {
                val restReceived = rest.receivedAt?.epochMillis ?: layers.fetchedAt.epochMillis
                latestReceivedAt == null || restReceived > latestReceivedAt.epochMillis
            } else {
                false
            }
        }
        if (suppressedByRest) {
            if (previous == null) return false
            layers.mqttSeries.remove(DataPoint.CONSUMPTION)
            return true
        }
        if (previous == total) return false
        layers.mqttSeries[DataPoint.CONSUMPTION] = total
        return true
    }

    private fun mergeRestSnapshotLocked(
        siteId: Long,
        data: SiteMeasurements,
        refreshStartedAt: Long,
    ): SiteMeasurements {
        val restSeries = data.snapshot.series.toMutableMap()
        val keptMqtt = mutableMapOf<DataPoint, MeasurementSeries>()
        val keptSources = mutableMapOf<DataPoint, String>()
        val existing = layers
        var consumptionPhases = mutableMapOf<String, MeasurementSeries>()
        if (existing != null && existing.siteId == siteId) {
            consumptionPhases = existing.consumptionPhases.toMutableMap()
            for ((point, series) in existing.mqttSeries) {
                if (point == DataPoint.CONSUMPTION) continue
                if (!isUsable(series.status)) continue
                val received = series.receivedAt?.epochMillis ?: continue
                if (received > refreshStartedAt) {
                    keptMqtt[point] = series
                    existing.mqttSources[point]?.let { keptSources[point] = it }
                }
            }
        }
        val mergedLayers = LiveLayers(
            siteId = siteId,
            restSeries = restSeries,
            mqttSeries = keptMqtt,
            mqttSources = keptSources,
            consumptionPhases = consumptionPhases,
            fetchedAt = data.fetchedAt,
            freshnessMaxAgeMillis = data.freshnessMaxAgeMillis,
            unknownCodes = data.snapshot.unknownCodes,
        )
        recomputeConsumptionTotal(mergedLayers, restCutoffMillis = refreshStartedAt)
        layers = mergedLayers
        val effective = buildSiteMeasurements(mergedLayers)
        _state.update { state ->
            state.copy(
                isLoading = false,
                current = effective,
                error = null,
                lastUpdatedAt = maxOfTimestamp(state.lastUpdatedAt, latestActivityAt(effective)),
            )
        }
        persistCache(effective)
        return effective
    }

    private fun buildSiteMeasurements(layers: LiveLayers): SiteMeasurements {
        val points = linkedSetOf<DataPoint>()
        points.addAll(layers.restSeries.keys)
        points.addAll(layers.mqttSeries.keys)
        val series = linkedMapOf<DataPoint, MeasurementSeries>()
        for (point in points) {
            val mqtt = layers.mqttSeries[point]
            val rest = layers.restSeries[point]
            val selected = when {
                mqtt != null && isUsable(mqtt.status) -> mqtt
                rest != null && isUsable(rest.status) -> rest
                mqtt != null -> mqtt
                else -> rest
            }
            if (selected != null) series[point] = selected
        }
        return SiteMeasurements(
            siteId = layers.siteId,
            snapshot = MeasurementSnapshot(
                series = series,
                unknownCodes = layers.unknownCodes,
            ),
            fetchedAt = layers.fetchedAt,
            freshnessMaxAgeMillis = layers.freshnessMaxAgeMillis,
        )
    }

    private fun layersFromSnapshot(data: SiteMeasurements): LiveLayers {
        val rest = mutableMapOf<DataPoint, MeasurementSeries>()
        val mqtt = mutableMapOf<DataPoint, MeasurementSeries>()
        val sources = mutableMapOf<DataPoint, String>()
        for ((point, series) in data.snapshot.series) {
            if (series.source == MeasurementSource.VRM_MQTT) {
                mqtt[point] = series
                if (isUsable(series.status)) {
                    series.sourceCode?.let { sources[point] = it }
                }
            } else {
                rest[point] = series
            }
        }
        return LiveLayers(
            siteId = data.siteId,
            restSeries = rest,
            mqttSeries = mqtt,
            mqttSources = sources,
            consumptionPhases = mutableMapOf(),
            fetchedAt = data.fetchedAt,
            freshnessMaxAgeMillis = data.freshnessMaxAgeMillis,
            unknownCodes = data.snapshot.unknownCodes,
        )
    }

    private fun isUsable(status: DataStatus): Boolean =
        status == DataStatus.CURRENT || status == DataStatus.STALE

    private fun latestActivityAt(data: SiteMeasurements): Timestamp {
        var millis = data.fetchedAt.epochMillis
        for (series in data.snapshot.series.values) {
            series.receivedAt?.let { received ->
                if (received.epochMillis > millis) millis = received.epochMillis
            }
            if (series.source != MeasurementSource.VRM_MQTT) {
                series.points.maxOfOrNull { it.timestamp.epochMillis }?.let { pointMillis ->
                    if (pointMillis > millis) millis = pointMillis
                }
            }
        }
        return Timestamp.fromMillis(millis)
    }

    private fun maxOfTimestamp(first: Timestamp?, second: Timestamp?): Timestamp? = when {
        first == null -> second
        second == null -> first
        first.epochMillis >= second.epochMillis -> first
        else -> second
    }

    private suspend fun restoreCachedIfNeeded(siteId: Long) {
        if (_state.value.current?.siteId == siteId) return
        if (cacheStorage === NoOpMeasurementCacheStorage) {
            synchronized(layersLock) {
                if (_state.value.current?.siteId == siteId) return@synchronized
                layers = null
                _state.update { state ->
                    if (state.current?.siteId == siteId) {
                        state
                    } else {
                        state.copy(current = null, lastUpdatedAt = null)
                    }
                }
            }
            return
        }
        val cached = readCached(siteId)
        synchronized(layersLock) {
            if (_state.value.current?.siteId == siteId) return@synchronized
            if (cached != null) {
                layers = layersFromSnapshot(cached)
                _state.update { state ->
                    if (state.current?.siteId == siteId) {
                        state
                    } else {
                        state.copy(
                            current = cached,
                            lastUpdatedAt = latestActivityAt(cached),
                        )
                    }
                }
            } else {
                layers = null
                _state.update { state ->
                    if (state.current?.siteId == siteId) {
                        state
                    } else {
                        state.copy(current = null, lastUpdatedAt = null)
                    }
                }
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

    private fun persistCache(data: SiteMeasurements) {
        if (cacheStorage === NoOpMeasurementCacheStorage) return
        try {
            val payload = MeasurementCacheCodec.encode(data)
            synchronized(cacheWriteLock) {
                cacheStorage.write(data.siteId, payload)
            }
        } catch (e: Exception) {
            // Ein Cache-Schreibfehler darf den erfolgreichen Abruf oder ein
            // Live-Update nicht verhindern.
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
                TokenLoadResult.Absent -> {
                    cachedUserId = null
                    return@withContext MeasurementLoadResult.Failure(
                        MeasurementLoadError.TOKEN_MISSING,
                    )
                }
                TokenLoadResult.Unreadable -> {
                    cachedUserId = null
                    return@withContext MeasurementLoadResult.Failure(
                        MeasurementLoadError.TOKEN_UNREADABLE,
                    )
                }
                is TokenLoadResult.Available -> loaded.token
            }

            val client = try {
                apiClientFactory(token)
            } catch (e: Exception) {
                return@withContext MeasurementLoadResult.Failure(
                    MeasurementLoadError.INVALID_RESPONSE,
                )
            }

            val installation = when (val loaded = loadInstallation(client, siteId)) {
                is LiveInstallationResult.Success -> loaded.installation
                is LiveInstallationResult.Failure -> return@withContext MeasurementLoadResult.Failure(
                    loaded.error,
                )
            }

            val nowMillis = clock()
            val fetchedAt = Timestamp.fromMillis(nowMillis)
            val snapshot = VrmLiveMeasurementsTranslator.translate(installation)
                .let { translated ->
                    translated.copy(
                        series = translated.series.mapValues { (_, series) ->
                            series.copy(
                                source = MeasurementSource.VRM_REST_LIVE,
                                receivedAt = fetchedAt,
                                latestValue = null,
                            )
                        },
                    )
                }
                .withFreshness(nowMillis, freshnessMaxAgeMillis)
            MeasurementLoadResult.Success(
                SiteMeasurements(
                    siteId = siteId,
                    snapshot = snapshot,
                    fetchedAt = fetchedAt,
                    freshnessMaxAgeMillis = freshnessMaxAgeMillis,
                ),
            )
        }

    private suspend fun loadInstallation(
        client: VrmApiClient,
        siteId: Long,
    ): LiveInstallationResult {
        val cachedUser = cachedUserId
        if (cachedUser != null) {
            when (val result = client.getInstallations(cachedUser)) {
                is VrmApiResult.Success -> return result.value
                    .firstOrNull { it.idSite == siteId }
                    ?.let { LiveInstallationResult.Success(it) }
                    ?: LiveInstallationResult.Failure(MeasurementLoadError.FORBIDDEN)
                is VrmApiResult.Failure -> {
                    val error = result.error
                    if (error !is VrmApiError.Unauthorized && error !is VrmApiError.Forbidden) {
                        return LiveInstallationResult.Failure(error.toLoadError())
                    }
                    // Token wurde möglicherweise ersetzt; Benutzer-ID neu ermitteln.
                    cachedUserId = null
                }
            }
        }

        val user = when (val result = client.getCurrentUser()) {
            is VrmApiResult.Success -> result.value
            is VrmApiResult.Failure -> {
                val error = result.error
                if (error is VrmApiError.Unauthorized || error is VrmApiError.Forbidden) {
                    cachedUserId = null
                }
                return LiveInstallationResult.Failure(error.toLoadError())
            }
        }
        cachedUserId = user.id

        val installations = when (val result = client.getInstallations(user.id)) {
            is VrmApiResult.Success -> result.value
            is VrmApiResult.Failure -> {
                val error = result.error
                if (error is VrmApiError.Unauthorized || error is VrmApiError.Forbidden) {
                    cachedUserId = null
                }
                return LiveInstallationResult.Failure(error.toLoadError())
            }
        }
        return installations.firstOrNull { it.idSite == siteId }
            ?.let { LiveInstallationResult.Success(it) }
            ?: LiveInstallationResult.Failure(MeasurementLoadError.FORBIDDEN)
    }

    private sealed interface LiveInstallationResult {
        data class Success(val installation: VrmInstallation) : LiveInstallationResult
        data class Failure(val error: MeasurementLoadError) : LiveInstallationResult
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
        const val DEFAULT_FRESHNESS_MAX_AGE_MILLIS: Long = 45L * 60L * 1000L
        private val CONSUMPTION_PHASES = setOf("L1", "L2", "L3")
    }
}
