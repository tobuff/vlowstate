// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import io.github.tobuff.vlowstate.data.token.TokenLoadResult
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.net.ssl.SSLSocketFactory

enum class LiveConnectionStatus {
    IDLE,
    CONNECTING,
    LIVE,
    RECONNECTING,
    AUTH_FAILED,
    UNAVAILABLE,
}

enum class LiveConnectionError {
    TOKEN_MISSING,
    TOKEN_UNREADABLE,
    AUTHENTICATION_FAILED,
    NOT_AUTHORIZED,
    TLS_FAILURE,
    NETWORK_UNAVAILABLE,
    TIMEOUT,
    BROKER_UNAVAILABLE,
    PROTOCOL_ERROR,
    RATE_LIMITED,
    SERVER_ERROR,
    INVALID_RESPONSE,
    SUBSCRIBE_FAILED,
    CONFIGURATION,
    UNKNOWN,
}

data class LiveConnectionState(
    val status: LiveConnectionStatus = LiveConnectionStatus.IDLE,
    val siteId: Long? = null,
    val error: LiveConnectionError? = null,
    val attempt: Int = 0,
)

fun interface LiveSnapshotRefresher {
    suspend fun refresh(siteId: Long): Boolean
}

/**
 * Vordergrund-Zustandsmaschine für die Cloud-MQTT-Verbindung einer Anlage.
 *
 * - Verbindet ausschließlich auf ausdrücklichen Vordergrund-Start (`start`).
 * - Genau eine aktive Sitzung; Anlagen-/Tokenwechsel trennt die alte Sitzung
 *   vollständig, bevor die neue beginnt.
 * - Nach jedem erfolgreichen CONNECT + SUBACK wird genau ein REST-Snapshot
 *   angestoßen (Initial-Snapshot bzw. Re-Sync nach Reconnect).
 * - Reconnect mit begrenztem Backoff/Jitter; bei Authentifizierungsfehlern
 *   oder ungültigem/fehlendem Token keine Endlos-Retries.
 * - Nur bei aktiver Vordergrund-Sitzung wird der eng begrenzte, strikt
 *   lesende GX-Keepalive (`R/<portal-id>/keepalive`) genutzt: initial leer,
 *   danach alle 30 s mit `suppress-republish`. Nach längerer Datenstille
 *   (z. B. nach einem GX-/Bridge-Ausfall) wird beim nächsten Takt erneut der
 *   leere Payload gesendet, damit der GX alle Topics neu veröffentlicht.
 *   Kein `W/`-Topic, keine Steuerung und keine generische Publish-Operation.
 */
class ForegroundLiveCoordinator(
    private val tokenRepository: TokenRepository,
    private val resolver: VrmLiveConnectionResolver,
    private val transport: VrmMqttTransport,
    private val snapshotRefresher: LiveSnapshotRefresher,
    private val sslSocketFactory: SSLSocketFactory,
    private val parser: VrmNotificationTopicParser = VrmNotificationTopicParser(),
    private val translator: VrmNotificationTranslator = VrmNotificationTranslator(parser),
    private val backoff: LiveBackoff = LiveBackoff(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val clientIdFactory: (Long) -> String = { siteId -> VrmMqttConfig.newClientId(siteId) },
    private val delayMillis: suspend (Long) -> Unit = { delay(it) },
    private val keepAliveIntervalMillis: Long = VrmMqttConfig.KEEPALIVE_INTERVAL_MILLIS,
    private val keepAliveWait: suspend (Long) -> Unit = { delay(it) },
    private val onLiveUpdates: (siteId: Long, updates: List<LiveMeasurementUpdate>) -> Unit =
        { _, _ -> },
    private val networkMonitor: NetworkMonitor? = null,
    private val updateBatchWindowMillis: Long = 0L,
    private val updateBatchWait: suspend (Long) -> Unit = { delay(it) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : LiveSession {
    init {
        require(keepAliveIntervalMillis > 0L) { "Keepalive-Intervall muss positiv sein" }
        require(updateBatchWindowMillis >= 0L) { "Sammelfenster darf nicht negativ sein" }
    }

    private val controlMutex = Mutex()
    private val batchLock = Any()
    private val pendingUpdates = ArrayList<LiveMeasurementUpdate>()
    private var batchFlushJob: Job? = null
    private var batchGeneration: Long = 0L

    private val _state = MutableStateFlow(LiveConnectionState())
    override val state: StateFlow<LiveConnectionState> = _state.asStateFlow()

    private var sessionJob: Job? = null
    private var activeSiteId: Long? = null
    private var monitorStarted: Boolean = false

    @Volatile
    private var generation: Long = 0L

    /** Lokaler Zeitpunkt der letzten eingehenden MQTT-Nachricht der aktiven Sitzung. */
    @Volatile
    private var lastInboundAtMillis: Long = 0L

    override suspend fun start(siteId: Long) = controlMutex.withLock {
        if (siteId <= 0L) return@withLock
        if (activeSiteId == siteId && sessionJob?.isActive == true) return@withLock
        stopSessionLocked(stopMonitor = false)
        activeSiteId = siteId
        ensureMonitorLocked()
        startSessionLocked(siteId)
    }

    override suspend fun stop() = controlMutex.withLock {
        activeSiteId = null
        stopSessionLocked(stopMonitor = true)
        _state.value = LiveConnectionState()
    }

    /** Nach einem Tokenwechsel wird die alte Sitzung geschlossen und neu verbunden. */
    suspend fun onTokenChanged() = controlMutex.withLock {
        val siteId = activeSiteId ?: return@withLock
        stopSessionLocked(stopMonitor = false)
        ensureMonitorLocked()
        startSessionLocked(siteId)
    }

    /** Anlagenwechsel: alte Sitzung vollständig beenden, dann neue Anlage starten. */
    suspend fun onInstallationChanged(siteId: Long) = start(siteId)

    private fun ensureMonitorLocked() {
        val monitor = networkMonitor ?: return
        if (monitorStarted) return
        monitorStarted = true
        try {
            monitor.start { event -> onNetworkEvent(event) }
        } catch (e: Exception) {
            monitorStarted = false
        }
    }

    private fun stopMonitorLocked() {
        val monitor = networkMonitor ?: return
        if (!monitorStarted) return
        monitorStarted = false
        runCatching { monitor.stop() }
    }

    /**
     * Netzwerkwechsel oder -ausfall lösen nur bei aktiver Vordergrund-Sitzung
     * einen kontrollierten Neuaufbau aus. Bei nicht wiederholbaren Fehlern
     * (Auth/Konfiguration) und nach `stop()` bleiben Ereignisse wirkungslos.
     */
    private fun onNetworkEvent(event: NetworkStatusEvent) {
        scope.launch {
            controlMutex.withLock {
                val siteId = activeSiteId ?: return@withLock
                val status = _state.value.status
                if (status == LiveConnectionStatus.IDLE ||
                    status == LiveConnectionStatus.AUTH_FAILED ||
                    status == LiveConnectionStatus.UNAVAILABLE
                ) {
                    return@withLock
                }
                if (sessionJob?.isActive != true) return@withLock
                stopSessionLocked(stopMonitor = false)
                ensureMonitorLocked()
                startSessionLocked(siteId)
            }
        }
    }

    private fun startSessionLocked(siteId: Long) {
        ensureMonitorLocked()
        val sessionGeneration = ++generation
        val clientId = try {
            clientIdFactory(siteId)
        } catch (e: Exception) {
            "vlowstate-$siteId"
        }
        _state.value = LiveConnectionState(
            status = LiveConnectionStatus.CONNECTING,
            siteId = siteId,
            error = null,
            attempt = 0,
        )
        sessionJob = scope.launch {
            runSession(siteId, sessionGeneration, clientId)
        }
    }

    private suspend fun stopSessionLocked(stopMonitor: Boolean) {
        generation++
        clearBatch(generation)
        val job = sessionJob
        sessionJob = null
        if (job != null) {
            job.cancel()
            runCatching { transport.disconnect() }
            job.join()
        }
        if (stopMonitor) {
            stopMonitorLocked()
        }
    }

    private suspend fun runSession(
        siteId: Long,
        sessionGeneration: Long,
        clientId: String,
    ) {
        var attempt = 0
        var resolved: ResolvedLiveConnection? = null
        var resolvedToken: String? = null

        while (currentCoroutineContext().isActive && generation == sessionGeneration) {
            val token = when (val loaded = tokenRepository.loadToken()) {
                TokenLoadResult.Absent -> {
                    failNonRetryable(
                        siteId,
                        LiveConnectionStatus.AUTH_FAILED,
                        LiveConnectionError.TOKEN_MISSING,
                        sessionGeneration,
                    )
                    return
                }
                TokenLoadResult.Unreadable -> {
                    failNonRetryable(
                        siteId,
                        LiveConnectionStatus.AUTH_FAILED,
                        LiveConnectionError.TOKEN_UNREADABLE,
                        sessionGeneration,
                    )
                    return
                }
                is TokenLoadResult.Available -> loaded.token
            }
            if (token.isBlank()) {
                failNonRetryable(
                    siteId,
                    LiveConnectionStatus.AUTH_FAILED,
                    LiveConnectionError.TOKEN_MISSING,
                    sessionGeneration,
                )
                return
            }

            if (resolved != null && resolvedToken != token) {
                runCatching { transport.disconnect() }
                resolved = null
                resolvedToken = null
            }

            val connection = resolved ?: when (val resolution = safeResolve(siteId, token)) {
                is VrmLiveConnectionResolution.Success -> {
                    resolved = resolution.connection
                    resolvedToken = token
                    resolution.connection
                }
                is VrmLiveConnectionResolution.Failure -> {
                    val error = resolution.error
                    if (error.isAuthFailure()) {
                        failNonRetryable(
                            siteId,
                            LiveConnectionStatus.AUTH_FAILED,
                            error,
                            sessionGeneration,
                        )
                        return
                    }
                    if (error == LiveConnectionError.CONFIGURATION) {
                        failNonRetryable(
                            siteId,
                            LiveConnectionStatus.UNAVAILABLE,
                            error,
                            sessionGeneration,
                        )
                        return
                    }
                    attempt = scheduleRetry(siteId, error, attempt, sessionGeneration)
                    continue
                }
            }

            if (generation != sessionGeneration) return
            _state.value = LiveConnectionState(
                status = LiveConnectionStatus.CONNECTING,
                siteId = siteId,
                error = null,
                attempt = attempt,
            )

            val lost = CompletableDeferred<LiveConnectionError>()
            val listener = object : VrmMqttTransportListener {
                override fun onConnectionLost(error: VrmMqttTransportError) {
                    if (generation == sessionGeneration) {
                        lost.complete(error.toLiveConnectionError())
                    }
                }

                override fun onMessage(topic: String, payload: ByteArray) {
                    if (generation == sessionGeneration) {
                        lastInboundAtMillis = clock()
                        processMessage(
                            siteId = siteId,
                            portalId = connection.portalId,
                            topic = topic,
                            payload = payload,
                            sessionGeneration = sessionGeneration,
                        )
                    }
                }
            }
            val config = VrmMqttConnectionConfig(
                host = connection.host,
                port = VrmMqttConfig.MQTT_PORT,
                clientId = clientId,
                keepAliveSeconds = VrmMqttConfig.PROTOCOL_KEEP_ALIVE_SECONDS,
                connectTimeoutSeconds = VrmMqttConfig.CONNECT_TIMEOUT_SECONDS,
                credentials = VrmMqttCredentials(
                    username = connection.username,
                    password = (VrmMqttConfig.MQTT_PASSWORD_PREFIX + token).toCharArray(),
                ),
                socketFactory = sslSocketFactory,
            )

            val connectResult = try {
                transport.connect(config, listener)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                VrmMqttTransportResult.Failure(VrmMqttTransportError.UNKNOWN)
            }
            if (generation != sessionGeneration) {
                runCatching { transport.disconnect() }
                return
            }
            if (connectResult is VrmMqttTransportResult.Failure) {
                val error = connectResult.error.toLiveConnectionError()
                runCatching { transport.disconnect() }
                if (generation != sessionGeneration) return
                if (error.isAuthFailure()) {
                    failNonRetryable(
                        siteId,
                        LiveConnectionStatus.AUTH_FAILED,
                        error,
                        sessionGeneration,
                    )
                    return
                }
                if (error == LiveConnectionError.CONFIGURATION) {
                    failNonRetryable(
                        siteId,
                        LiveConnectionStatus.UNAVAILABLE,
                        error,
                        sessionGeneration,
                    )
                    return
                }
                attempt = scheduleRetry(siteId, error, attempt, sessionGeneration)
                continue
            }

            val filters = try {
                VrmMqttConfig.topicFiltersForPortal(connection.portalId)
            } catch (e: Exception) {
                runCatching { transport.disconnect() }
                failNonRetryable(
                    siteId,
                    LiveConnectionStatus.UNAVAILABLE,
                    LiveConnectionError.CONFIGURATION,
                    sessionGeneration,
                )
                return
            }
            val subscribeResult = try {
                transport.subscribeToInstallation(connection.portalId, filters)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                VrmMqttTransportResult.Failure(VrmMqttTransportError.SUBSCRIBE_FAILED)
            }
            if (generation != sessionGeneration) {
                runCatching { transport.disconnect() }
                return
            }
            if (subscribeResult is VrmMqttTransportResult.Failure) {
                val error = subscribeResult.error.toLiveConnectionError()
                runCatching { transport.disconnect() }
                if (generation != sessionGeneration) return
                if (error.isAuthFailure()) {
                    failNonRetryable(
                        siteId,
                        LiveConnectionStatus.AUTH_FAILED,
                        error,
                        sessionGeneration,
                    )
                    return
                }
                attempt = scheduleRetry(siteId, error, attempt, sessionGeneration)
                continue
            }

            attempt = 0
            lastInboundAtMillis = clock()
            _state.value = LiveConnectionState(
                status = LiveConnectionStatus.LIVE,
                siteId = siteId,
                error = null,
                attempt = 0,
            )

            // Der GX veröffentlicht Wertänderungen nur, solange er durch
            // einen Keepalive-Read-Request "alive" ist. Initial leer weckt
            // ihn; danach hält der 30-Sekunden-Takt ihn mit suppress-republish
            // aktiv, ohne alle Topics neu zu senden. Nach längerer Datenstille
            // (z. B. GX-/Bridge-Ausfall) wird der leere Payload erneut
            // gesendet, damit alle Topics wieder veröffentlicht werden.
            val initialKeepAliveError = sendKeepAlive(
                portalId = connection.portalId,
                suppressRepublish = false,
            )
            if (generation != sessionGeneration) return
            if (initialKeepAliveError != null) {
                runCatching { transport.disconnect() }
                if (generation != sessionGeneration) return
                if (initialKeepAliveError.isAuthFailure()) {
                    failNonRetryable(
                        siteId,
                        LiveConnectionStatus.AUTH_FAILED,
                        initialKeepAliveError,
                        sessionGeneration,
                    )
                    return
                }
                if (initialKeepAliveError == LiveConnectionError.CONFIGURATION) {
                    failNonRetryable(
                        siteId,
                        LiveConnectionStatus.UNAVAILABLE,
                        initialKeepAliveError,
                        sessionGeneration,
                    )
                    return
                }
                attempt = scheduleRetry(siteId, initialKeepAliveError, attempt, sessionGeneration)
                continue
            }

            try {
                snapshotRefresher.refresh(siteId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ein REST-Snapshot-Fehler beendet die MQTT-Verbindung nicht;
                // der nächste Reconnect stößt erneut einen Snapshot an.
            }
            if (generation != sessionGeneration) return

            val lossError = coroutineScope {
                val keepAliveJob = launch {
                    while (currentCoroutineContext().isActive && generation == sessionGeneration) {
                        keepAliveWait(keepAliveIntervalMillis)
                        if (generation != sessionGeneration) break
                        val silentForMillis = clock() - lastInboundAtMillis
                        val keepAliveError = sendKeepAlive(
                            portalId = connection.portalId,
                            suppressRepublish = silentForMillis <
                                VrmMqttConfig.KEEPALIVE_RESYNC_SILENCE_MILLIS,
                        )
                        if (keepAliveError != null) {
                            runCatching { transport.disconnect() }
                            lost.complete(keepAliveError)
                            break
                        }
                    }
                }
                try {
                    lost.await()
                } finally {
                    keepAliveJob.cancel()
                }
            }
            runCatching { transport.disconnect() }
            if (generation != sessionGeneration) return
            attempt = scheduleRetry(
                siteId,
                lossError,
                attempt = 0,
                sessionGeneration = sessionGeneration,
            )
        }
    }

    private suspend fun sendKeepAlive(
        portalId: String,
        suppressRepublish: Boolean,
    ): LiveConnectionError? {
        val result = try {
            transport.requestKeepAlive(portalId, suppressRepublish)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            VrmMqttTransportResult.Failure(VrmMqttTransportError.UNKNOWN)
        }
        return (result as? VrmMqttTransportResult.Failure)
            ?.error
            ?.toLiveConnectionError()
    }

    private suspend fun safeResolve(
        siteId: Long,
        token: String,
    ): VrmLiveConnectionResolution = try {
        resolver.resolve(siteId, token)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        VrmLiveConnectionResolution.Failure(LiveConnectionError.UNKNOWN)
    }

    private suspend fun scheduleRetry(
        siteId: Long,
        error: LiveConnectionError,
        attempt: Int,
        sessionGeneration: Long,
    ): Int {
        if (generation != sessionGeneration) return attempt
        val nextAttempt = attempt + 1
        _state.value = LiveConnectionState(
            status = LiveConnectionStatus.RECONNECTING,
            siteId = siteId,
            error = error,
            attempt = nextAttempt,
        )
        delayMillis(backoff.delayMillisForAttempt(nextAttempt))
        return nextAttempt
    }

    private suspend fun failNonRetryable(
        siteId: Long,
        status: LiveConnectionStatus,
        error: LiveConnectionError,
        sessionGeneration: Long,
    ) {
        if (generation != sessionGeneration) return
        runCatching { transport.disconnect() }
        stopMonitorLocked()
        if (generation != sessionGeneration) return
        _state.value = LiveConnectionState(
            status = status,
            siteId = siteId,
            error = error,
            attempt = 0,
        )
    }

    private fun processMessage(
        siteId: Long,
        portalId: String,
        topic: String,
        payload: ByteArray,
        sessionGeneration: Long,
    ) {
        if (generation != sessionGeneration) return
        if (_state.value.status != LiveConnectionStatus.LIVE) return
        val receivedAt = Timestamp.fromMillis(clock())
        val translation = translator.translate(portalId, topic, payload, receivedAt)
        if (translation is VrmNotificationTranslation.Update) {
            if (updateBatchWindowMillis == 0L) {
                deliverUpdates(siteId, listOf(translation.update))
            } else {
                enqueueUpdate(siteId, translation.update, sessionGeneration)
            }
        }
    }

    private fun enqueueUpdate(
        siteId: Long,
        update: LiveMeasurementUpdate,
        sessionGeneration: Long,
    ) {
        synchronized(batchLock) {
            if (batchGeneration != sessionGeneration) {
                pendingUpdates.clear()
                batchFlushJob?.cancel()
                batchFlushJob = null
                batchGeneration = sessionGeneration
            }
            pendingUpdates.add(update)
            if (batchFlushJob?.isActive != true) {
                batchFlushJob = scope.launch {
                    updateBatchWait(updateBatchWindowMillis)
                    flushBatch(siteId, sessionGeneration)
                }
            }
        }
    }

    private fun flushBatch(siteId: Long, sessionGeneration: Long) {
        val updates = synchronized(batchLock) {
            if (batchGeneration != sessionGeneration) return
            batchFlushJob = null
            if (generation != sessionGeneration) {
                pendingUpdates.clear()
                return
            }
            val copy = pendingUpdates.toList()
            pendingUpdates.clear()
            copy
        }
        if (updates.isNotEmpty()) {
            deliverUpdates(siteId, updates)
        }
    }

    private fun clearBatch(currentGeneration: Long) {
        synchronized(batchLock) {
            batchFlushJob?.cancel()
            batchFlushJob = null
            pendingUpdates.clear()
            batchGeneration = currentGeneration
        }
    }

    private fun deliverUpdates(siteId: Long, updates: List<LiveMeasurementUpdate>) {
        try {
            onLiveUpdates(siteId, updates)
        } catch (e: Exception) {
            // Ein Fehler der Update-Senke darf den MQTT-Callback nicht stören.
        }
    }
}

private fun LiveConnectionError.isAuthFailure(): Boolean = when (this) {
    LiveConnectionError.TOKEN_MISSING,
    LiveConnectionError.TOKEN_UNREADABLE,
    LiveConnectionError.AUTHENTICATION_FAILED,
    LiveConnectionError.NOT_AUTHORIZED,
    -> true
    else -> false
}

private fun VrmMqttTransportError.toLiveConnectionError(): LiveConnectionError = when (this) {
    VrmMqttTransportError.AUTHENTICATION_FAILED -> LiveConnectionError.AUTHENTICATION_FAILED
    VrmMqttTransportError.NOT_AUTHORIZED -> LiveConnectionError.NOT_AUTHORIZED
    VrmMqttTransportError.TLS_FAILURE -> LiveConnectionError.TLS_FAILURE
    VrmMqttTransportError.NETWORK_UNAVAILABLE -> LiveConnectionError.NETWORK_UNAVAILABLE
    VrmMqttTransportError.TIMEOUT -> LiveConnectionError.TIMEOUT
    VrmMqttTransportError.BROKER_UNAVAILABLE -> LiveConnectionError.BROKER_UNAVAILABLE
    VrmMqttTransportError.PROTOCOL_ERROR -> LiveConnectionError.PROTOCOL_ERROR
    VrmMqttTransportError.NOT_CONNECTED -> LiveConnectionError.NETWORK_UNAVAILABLE
    VrmMqttTransportError.SUBSCRIBE_FAILED -> LiveConnectionError.SUBSCRIBE_FAILED
    VrmMqttTransportError.INVALID_CONFIGURATION -> LiveConnectionError.CONFIGURATION
    VrmMqttTransportError.UNKNOWN -> LiveConnectionError.UNKNOWN
}
