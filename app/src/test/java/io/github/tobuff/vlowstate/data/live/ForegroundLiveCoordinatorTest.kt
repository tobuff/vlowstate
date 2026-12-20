// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import io.github.tobuff.vlowstate.data.token.FakeTokenCipher
import io.github.tobuff.vlowstate.data.token.InMemoryTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocketFactory

class ForegroundLiveCoordinatorTest {
    private val token1 = "test-token-one-12345"
    private val token2 = "test-token-two-67890"
    private val fixedNow = 1_700_001_900_000L
    private val portalId = "portal-abc"

    private class FakeResolver : VrmLiveConnectionResolver {
        val calls = CopyOnWriteArrayList<Pair<Long, String>>()

        @Volatile
        var provider: (Long, String) -> VrmLiveConnectionResolution = { siteId, token ->
            VrmLiveConnectionResolution.Success(
                ResolvedLiveConnection(
                    siteId = siteId,
                    host = "mqtt.example.invalid",
                    portalId = "portal-abc",
                    username = "user@example.invalid",
                    token = token,
                ),
            )
        }

        override suspend fun resolve(
            siteId: Long,
            token: String,
        ): VrmLiveConnectionResolution {
            calls.add(siteId to token)
            return provider(siteId, token)
        }
    }

    private class FakeTransport : VrmMqttTransport {
        val connectConfigs = CopyOnWriteArrayList<VrmMqttConnectionConfig>()
        val subscribeCalls = CopyOnWriteArrayList<Pair<String, List<String>>>()
        val connectResults = ConcurrentLinkedQueue<VrmMqttTransportResult>()
        val subscribeResults = ConcurrentLinkedQueue<VrmMqttTransportResult>()
        val keepAliveCalls = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val keepAliveResults = ConcurrentLinkedQueue<VrmMqttTransportResult>()
        val disconnectCount = AtomicInteger(0)

        @Volatile
        var listener: VrmMqttTransportListener? = null

        @Volatile
        var connectGate: CompletableDeferred<Unit>? = null

        override suspend fun connect(
            config: VrmMqttConnectionConfig,
            listener: VrmMqttTransportListener,
        ): VrmMqttTransportResult {
            connectConfigs.add(config)
            connectGate?.await()
            val result = connectResults.poll() ?: VrmMqttTransportResult.Success
            if (result is VrmMqttTransportResult.Success) {
                this.listener = listener
            }
            return result
        }

        override suspend fun subscribeToInstallation(
            portalId: String,
            topicFilters: List<String>,
        ): VrmMqttTransportResult {
            subscribeCalls.add(portalId to topicFilters)
            return subscribeResults.poll() ?: VrmMqttTransportResult.Success
        }

        override suspend fun requestKeepAlive(
            portalId: String,
            suppressRepublish: Boolean,
        ): VrmMqttTransportResult {
            keepAliveCalls.add(portalId to suppressRepublish)
            return keepAliveResults.poll() ?: VrmMqttTransportResult.Success
        }

        override suspend fun disconnect() {
            disconnectCount.incrementAndGet()
            listener = null
        }

        fun emit(topic: String, payload: String) {
            listener?.onMessage(topic, payload.toByteArray(Charsets.UTF_8))
        }

        fun lose(error: VrmMqttTransportError = VrmMqttTransportError.NETWORK_UNAVAILABLE) {
            listener?.onConnectionLost(error)
        }
    }

    private class FakeSnapshotRefresher : LiveSnapshotRefresher {
        val sites = CopyOnWriteArrayList<Long>()

        override suspend fun refresh(siteId: Long): Boolean {
            sites.add(siteId)
            return true
        }
    }

    private class FakeNetworkMonitor : NetworkMonitor {
        val startCount = AtomicInteger(0)
        val stopCount = AtomicInteger(0)

        @Volatile
        var listener: ((NetworkStatusEvent) -> Unit)? = null

        override fun start(listener: (NetworkStatusEvent) -> Unit) {
            startCount.incrementAndGet()
            this.listener = listener
        }

        override fun stop() {
            stopCount.incrementAndGet()
            listener = null
        }

        fun emit(event: NetworkStatusEvent) {
            listener?.invoke(event)
        }
    }

    private class Fixture(
        val tokenRepository: TokenRepository,
        fixedNow: Long,
        sslSocketFactory: SSLSocketFactory,
        updateBatchWindowMillis: Long = 0L,
        val resolver: FakeResolver = FakeResolver(),
        val transport: FakeTransport = FakeTransport(),
        val snapshot: FakeSnapshotRefresher = FakeSnapshotRefresher(),
        val networkMonitor: FakeNetworkMonitor = FakeNetworkMonitor(),
    ) {
        val delays = CopyOnWriteArrayList<Long>()
        val updateSites = CopyOnWriteArrayList<Long>()
        val updates = CopyOnWriteArrayList<LiveMeasurementUpdate>()
        val batches = CopyOnWriteArrayList<List<LiveMeasurementUpdate>>()
        val batchWaits = CopyOnWriteArrayList<Long>()
        val keepAliveWaits = CopyOnWriteArrayList<Long>()
        val keepAliveTicks = Channel<Unit>(Channel.UNLIMITED)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        @Volatile
        var now: Long = fixedNow

        @Volatile
        var delayGate: CompletableDeferred<Unit>? = null

        @Volatile
        var batchGate: CompletableDeferred<Unit>? = null

        val coordinator: ForegroundLiveCoordinator = ForegroundLiveCoordinator(
            tokenRepository = tokenRepository,
            resolver = resolver,
            transport = transport,
            snapshotRefresher = snapshot,
            sslSocketFactory = sslSocketFactory,
            backoff = LiveBackoff(random = { 0.5 }),
            clock = { now },
            delayMillis = { millis ->
                delays.add(millis)
                delayGate?.await()
            },
            keepAliveWait = { millis ->
                keepAliveWaits.add(millis)
                keepAliveTicks.receive()
            },
            onLiveUpdates = { siteId, batch ->
                batches.add(batch)
                batch.forEach { update ->
                    updateSites.add(siteId)
                    updates.add(update)
                }
            },
            networkMonitor = networkMonitor,
            updateBatchWindowMillis = updateBatchWindowMillis,
            updateBatchWait = { millis ->
                batchWaits.add(millis)
                batchGate?.await()
            },
            scope = scope,
        )
    }

    private fun withFixture(
        tokenRepository: TokenRepository = tokenRepository(),
        updateBatchWindowMillis: Long = 0L,
        block: suspend (Fixture) -> Unit,
    ) = runBlocking {
        val fixture = Fixture(
            tokenRepository = tokenRepository,
            fixedNow = fixedNow,
            sslSocketFactory = testSslSocketFactory,
            updateBatchWindowMillis = updateBatchWindowMillis,
        )
        try {
            block(fixture)
        } finally {
            runCatching { fixture.coordinator.stop() }
            fixture.scope.cancel()
        }
    }

    private suspend fun ForegroundLiveCoordinator.awaitState(
        predicate: (LiveConnectionState) -> Boolean,
    ): LiveConnectionState = withTimeout(3000) { state.first(predicate) }

    private suspend fun awaitCondition(
        timeoutMillis: Long = 3000L,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            delay(10)
        }
        assertTrue("Bedingung wurde nicht rechtzeitig erfüllt", condition())
    }

    @Test
    fun startConnectsAuthenticatesSubscribesAndLoadsRestSnapshot() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        val live = fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }

        assertEquals(101L, live.siteId)
        assertNull(live.error)
        assertEquals(0, live.attempt)

        val config = fixture.transport.connectConfigs.single()
        assertEquals("mqtt.example.invalid", config.host)
        assertEquals(8883, config.port)
        assertTrue(config.clientId.startsWith("vlowstate-101-"))
        assertEquals(30, config.keepAliveSeconds)
        assertEquals(10, config.connectTimeoutSeconds)
        assertEquals("user@example.invalid", config.credentials.username)
        assertEquals(
            "Token $token1",
            config.credentials.passwordCopy().concatToString(),
        )
        assertFalse(config.toString().contains(token1))
        assertFalse(config.toString().contains("user@example.invalid"))

        assertEquals(
            listOf(portalId to VrmMqttConfig.topicFiltersForPortal(portalId)),
            fixture.transport.subscribeCalls.toList(),
        )
        assertEquals(listOf(101L), fixture.snapshot.sites.toList())
        assertEquals(listOf(101L to token1), fixture.resolver.calls.toList())
        assertFalse(fixture.coordinator.state.value.toString().contains(token1))
        assertFalse(fixture.coordinator.state.value.toString().contains("user@example.invalid"))
    }

    @Test
    fun incomingMessagesAreNormalizedAndUnknownOrInvalidAreIgnored() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        val topic = "N/$portalId/system/0/Dc/Battery/Soc"

        fixture.transport.emit(topic, """{"value":71.0}""")
        assertEquals(1, fixture.updates.size)
        assertEquals(listOf(101L), fixture.updateSites.toList())
        val update = fixture.updates[0]
        assertEquals(DataPoint.BATTERY_SOC, update.dataPoint)
        assertEquals(71.0, update.value!!, 0.0)
        assertEquals(DataStatus.CURRENT, update.status)
        assertEquals(topic, update.topic)
        assertEquals(fixedNow, update.receivedAt.epochMillis)

        fixture.transport.emit("W/$portalId/system/0/Dc/Battery/Soc", """{"value":1}""")
        fixture.transport.emit("R/$portalId/keepalive", """{"value":1}""")
        fixture.transport.emit("N/other/system/0/Dc/Battery/Soc", """{"value":1}""")
        fixture.transport.emit(topic, "{kaputt")
        fixture.transport.emit(topic, """{"foo":1}""")
        fixture.transport.emit(topic, """{"value":"71"}""")
        fixture.transport.emit(topic, """{"value":false}""")
        assertEquals(1, fixture.updates.size)

        fixture.transport.emit(topic, """{"value":null}""")
        assertEquals(2, fixture.updates.size)
        assertEquals(DataStatus.UNAVAILABLE, fixture.updates[1].status)
        assertNull(fixture.updates[1].value)

        fixture.transport.emit(topic, """{"value":71.0}""")
        fixture.transport.emit(topic, """{"value":71.0}""")
        assertEquals(4, fixture.updates.size)
        assertEquals(fixture.updates[2], fixture.updates[3])
        assertTrue(fixture.updateSites.all { it == 101L })
    }

    @Test
    fun connectionLossReconnectsWithBackoffResubscribesAndResyncsSnapshot() = withFixture { fixture ->
        fixture.delayGate = CompletableDeferred()
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        assertEquals(listOf(101L), fixture.snapshot.sites.toList())

        fixture.transport.lose(VrmMqttTransportError.NETWORK_UNAVAILABLE)
        val reconnecting = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.RECONNECTING
        }
        assertEquals(LiveConnectionError.NETWORK_UNAVAILABLE, reconnecting.error)
        assertEquals(1, reconnecting.attempt)
        assertEquals(listOf(1000L), fixture.delays.toList())
        assertTrue(fixture.transport.disconnectCount.get() >= 1)

        fixture.delayGate!!.complete(Unit)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        assertEquals(2, fixture.transport.connectConfigs.size)
        assertEquals(2, fixture.transport.subscribeCalls.size)
        assertEquals(listOf(101L, 101L), fixture.snapshot.sites.toList())

        // Backoff wurde nach erfolgreichem CONNACK + SUBACK zurückgesetzt.
        fixture.delayGate = CompletableDeferred()
        fixture.transport.lose(VrmMqttTransportError.BROKER_UNAVAILABLE)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.RECONNECTING }
        assertEquals(listOf(1000L, 1000L), fixture.delays.toList())

        fixture.delayGate!!.complete(Unit)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        assertEquals(3, fixture.transport.connectConfigs.size)
        assertEquals(listOf(101L, 101L, 101L), fixture.snapshot.sites.toList())
    }

    @Test
    fun authenticationFailureStopsWithoutRetries() = withFixture { fixture ->
        fixture.transport.connectResults.add(
            VrmMqttTransportResult.Failure(VrmMqttTransportError.AUTHENTICATION_FAILED),
        )

        fixture.coordinator.start(101L)
        val state = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.AUTH_FAILED
        }

        assertEquals(LiveConnectionError.AUTHENTICATION_FAILED, state.error)
        assertEquals(0, state.attempt)
        assertEquals(1, fixture.transport.connectConfigs.size)
        assertTrue(fixture.delays.isEmpty())
        assertTrue(fixture.snapshot.sites.isEmpty())
        assertTrue(fixture.transport.disconnectCount.get() >= 1)
        yield()
        assertEquals(1, fixture.transport.connectConfigs.size)
    }

    @Test
    fun tlsAndSubscribeFailuresUseBoundedReconnect() = withFixture { fixture ->
        fixture.delayGate = CompletableDeferred()
        fixture.transport.connectResults.add(
            VrmMqttTransportResult.Failure(VrmMqttTransportError.TLS_FAILURE),
        )

        fixture.coordinator.start(101L)
        val tlsState = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.RECONNECTING
        }
        assertEquals(LiveConnectionError.TLS_FAILURE, tlsState.error)
        assertEquals(1, tlsState.attempt)
        assertEquals(listOf(1000L), fixture.delays.toList())
        assertEquals(1, fixture.transport.connectConfigs.size)
        assertTrue(fixture.snapshot.sites.isEmpty())
    }

    @Test
    fun subscribeFailureDisconnectsAndRetries() = withFixture { fixture ->
        fixture.delayGate = CompletableDeferred()
        fixture.transport.subscribeResults.add(
            VrmMqttTransportResult.Failure(VrmMqttTransportError.SUBSCRIBE_FAILED),
        )

        fixture.coordinator.start(101L)
        val state = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.RECONNECTING
        }
        assertEquals(LiveConnectionError.SUBSCRIBE_FAILED, state.error)
        assertEquals(listOf(1000L), fixture.delays.toList())
        assertEquals(1, fixture.transport.connectConfigs.size)
        assertEquals(1, fixture.transport.subscribeCalls.size)
        assertTrue(fixture.snapshot.sites.isEmpty())
        assertTrue(fixture.transport.disconnectCount.get() >= 1)
    }

    @Test
    fun resolverTransientAndNonRetryableFailuresAreDistinguished() = withFixture { fixture ->
        fixture.delayGate = CompletableDeferred()
        fixture.resolver.provider = { _, _ ->
            VrmLiveConnectionResolution.Failure(LiveConnectionError.NETWORK_UNAVAILABLE)
        }
        fixture.coordinator.start(101L)
        val retry = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.RECONNECTING
        }
        assertEquals(LiveConnectionError.NETWORK_UNAVAILABLE, retry.error)
        assertEquals(listOf(1000L), fixture.delays.toList())
        assertTrue(fixture.transport.connectConfigs.isEmpty())
    }

    @Test
    fun resolverAuthFailureStopsWithoutConnect() = withFixture { fixture ->
        fixture.resolver.provider = { _, _ ->
            VrmLiveConnectionResolution.Failure(LiveConnectionError.AUTHENTICATION_FAILED)
        }
        fixture.coordinator.start(101L)
        val state = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.AUTH_FAILED
        }
        assertEquals(LiveConnectionError.AUTHENTICATION_FAILED, state.error)
        assertTrue(fixture.transport.connectConfigs.isEmpty())
        assertTrue(fixture.delays.isEmpty())
    }

    @Test
    fun resolverConfigurationFailureIsUnavailableWithoutRetry() = withFixture { fixture ->
        fixture.resolver.provider = { _, _ ->
            VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION)
        }
        fixture.coordinator.start(101L)
        val state = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.UNAVAILABLE
        }
        assertEquals(LiveConnectionError.CONFIGURATION, state.error)
        assertTrue(fixture.transport.connectConfigs.isEmpty())
        assertTrue(fixture.delays.isEmpty())
    }

    @Test
    fun missingOrUnreadableTokenIsAuthFailureWithoutResolverOrConnect() {
        val emptyRepo = TokenRepository(FakeTokenCipher(), InMemoryTokenStorage())
        withFixture(tokenRepository = emptyRepo) { fixture ->
            fixture.coordinator.start(101L)
            val state = fixture.coordinator.awaitState {
                it.status == LiveConnectionStatus.AUTH_FAILED
            }
            assertEquals(LiveConnectionError.TOKEN_MISSING, state.error)
            assertTrue(fixture.resolver.calls.isEmpty())
            assertTrue(fixture.transport.connectConfigs.isEmpty())
        }

        val brokenStorage = InMemoryTokenStorage(value = "enc:vorhanden")
        val brokenRepo = TokenRepository(FakeTokenCipher(failDecrypt = true), brokenStorage)
        withFixture(tokenRepository = brokenRepo) { fixture ->
            fixture.coordinator.start(101L)
            val state = fixture.coordinator.awaitState {
                it.status == LiveConnectionStatus.AUTH_FAILED
            }
            assertEquals(LiveConnectionError.TOKEN_UNREADABLE, state.error)
            assertTrue(fixture.resolver.calls.isEmpty())
            assertTrue(fixture.transport.connectConfigs.isEmpty())
        }
    }

    @Test
    fun tokenChangeDisconnectsOldSessionAndUsesNewCredentials() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        val oldListener = fixture.transport.listener

        assertTrue(fixture.tokenRepository.saveToken(token2))
        fixture.coordinator.onTokenChanged()
        fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.LIVE &&
                fixture.transport.connectConfigs.size == 2
        }

        assertEquals(
            listOf(101L to token1, 101L to token2),
            fixture.resolver.calls.toList(),
        )
        assertEquals(
            "Token $token2",
            fixture.transport.connectConfigs[1].credentials.passwordCopy().concatToString(),
        )
        assertEquals(2, fixture.transport.subscribeCalls.size)
        assertTrue(fixture.transport.disconnectCount.get() >= 1)

        oldListener?.onMessage(
            "N/$portalId/system/0/Dc/Battery/Soc",
            """{"value":5}""".toByteArray(),
        )
        oldListener?.onConnectionLost(VrmMqttTransportError.NETWORK_UNAVAILABLE)
        assertTrue(fixture.updates.isEmpty())
        assertEquals(LiveConnectionStatus.LIVE, fixture.coordinator.state.value.status)
    }

    @Test
    fun installationChangeTearsDownOldTopicsAndDoesNotMixValues() = withFixture { fixture ->
        fixture.resolver.provider = { siteId, token ->
            val portal = if (siteId == 202L) "portal-xyz" else portalId
            VrmLiveConnectionResolution.Success(
                ResolvedLiveConnection(
                    siteId = siteId,
                    host = "mqtt.example.invalid",
                    portalId = portal,
                    username = "user@example.invalid",
                    token = token,
                ),
            )
        }
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        val oldListener = fixture.transport.listener

        fixture.coordinator.onInstallationChanged(202L)
        val state = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.LIVE && it.siteId == 202L
        }
        assertEquals(202L, state.siteId)
        assertEquals(2, fixture.transport.connectConfigs.size)
        assertEquals(2, fixture.transport.subscribeCalls.size)
        assertEquals("portal-xyz", fixture.transport.subscribeCalls[1].first)
        assertTrue(
            fixture.transport.subscribeCalls[1].second.all {
                it.startsWith("N/portal-xyz/")
            },
        )
        assertEquals(listOf(101L, 202L), fixture.snapshot.sites.toList())

        oldListener?.onMessage(
            "N/$portalId/system/0/Dc/Battery/Soc",
            """{"value":5}""".toByteArray(),
        )
        assertTrue(fixture.updates.isEmpty())

        fixture.transport.emit(
            "N/portal-xyz/system/0/Dc/Battery/Soc",
            """{"value":66.0}""",
        )
        assertEquals(1, fixture.updates.size)
        assertEquals(66.0, fixture.updates[0].value!!, 0.0)
        assertEquals(
            "N/portal-xyz/system/0/Dc/Battery/Soc",
            fixture.updates[0].topic,
        )
    }

    @Test
    fun freshCoordinatorIsIdleAndDoesNotConnectBeforeStart() = withFixture { fixture ->
        assertEquals(LiveConnectionStatus.IDLE, fixture.coordinator.state.value.status)
        assertTrue(fixture.transport.connectConfigs.isEmpty())
        assertTrue(fixture.resolver.calls.isEmpty())
        assertEquals(0, fixture.networkMonitor.startCount.get())

        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        assertEquals(1, fixture.networkMonitor.startCount.get())
        assertEquals(1, fixture.transport.connectConfigs.size)

        fixture.coordinator.stop()
        assertEquals(1, fixture.networkMonitor.stopCount.get())
        assertEquals(LiveConnectionStatus.IDLE, fixture.coordinator.state.value.status)
    }

    @Test
    fun networkSwitchTriggersControlledReconnectWithResubscribeAndSnapshot() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        val oldListener = fixture.transport.listener
        assertEquals(listOf(101L), fixture.snapshot.sites.toList())

        fixture.networkMonitor.emit(NetworkStatusEvent.AVAILABLE)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        awaitCondition { fixture.snapshot.sites.size == 2 }
        assertEquals(2, fixture.transport.subscribeCalls.size)
        assertEquals(listOf(101L, 101L), fixture.snapshot.sites.toList())
        assertTrue(fixture.transport.disconnectCount.get() >= 1)
        assertEquals(1, fixture.networkMonitor.startCount.get())

        oldListener?.onMessage(
            "N/$portalId/system/0/Dc/Battery/Soc",
            """{"value":5}""".toByteArray(),
        )
        assertTrue(fixture.updates.isEmpty())
    }

    @Test
    fun networkLossShowsReconnectingAndNetworkReturnReconnectsImmediately() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        fixture.delayGate = CompletableDeferred()
        fixture.resolver.provider = { _, _ ->
            VrmLiveConnectionResolution.Failure(LiveConnectionError.NETWORK_UNAVAILABLE)
        }

        fixture.networkMonitor.emit(NetworkStatusEvent.LOST)
        val reconnecting = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.RECONNECTING
        }
        assertEquals(LiveConnectionError.NETWORK_UNAVAILABLE, reconnecting.error)
        assertEquals(1, reconnecting.attempt)
        assertEquals(listOf(1000L), fixture.delays.toList())
        assertEquals(1, fixture.transport.connectConfigs.size)

        fixture.resolver.provider = { siteId, token ->
            VrmLiveConnectionResolution.Success(
                ResolvedLiveConnection(
                    siteId = siteId,
                    host = "mqtt.example.invalid",
                    portalId = portalId,
                    username = "user@example.invalid",
                    token = token,
                ),
            )
        }
        fixture.networkMonitor.emit(NetworkStatusEvent.AVAILABLE)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        awaitCondition { fixture.snapshot.sites.size == 2 }
        assertEquals(listOf(1000L), fixture.delays.toList())
        assertEquals(2, fixture.transport.subscribeCalls.size)
        assertEquals(listOf(101L, 101L), fixture.snapshot.sites.toList())
    }

    @Test
    fun networkEventsDoNotReconnectAfterStopOrAuthFailure() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        fixture.coordinator.stop()
        val connectsAfterStop = fixture.transport.connectConfigs.size
        fixture.networkMonitor.emit(NetworkStatusEvent.AVAILABLE)
        fixture.networkMonitor.emit(NetworkStatusEvent.LOST)
        yield()
        assertEquals(connectsAfterStop, fixture.transport.connectConfigs.size)
        assertTrue(fixture.networkMonitor.stopCount.get() >= 1)

        fixture.transport.connectResults.add(
            VrmMqttTransportResult.Failure(VrmMqttTransportError.AUTHENTICATION_FAILED),
        )
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.AUTH_FAILED }
        val connectsAfterAuth = fixture.transport.connectConfigs.size
        val startsAfterAuth = fixture.networkMonitor.startCount.get()
        fixture.networkMonitor.emit(NetworkStatusEvent.AVAILABLE)
        yield()
        assertEquals(connectsAfterAuth, fixture.transport.connectConfigs.size)
        assertEquals(startsAfterAuth, fixture.networkMonitor.startCount.get())
        assertTrue(fixture.networkMonitor.stopCount.get() >= 2)
    }

    @Test
    fun tokenChangeAfterAuthFailureReconnectsWithNewToken() = withFixture { fixture ->
        fixture.transport.connectResults.add(
            VrmMqttTransportResult.Failure(VrmMqttTransportError.AUTHENTICATION_FAILED),
        )
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.AUTH_FAILED }
        assertTrue(fixture.tokenRepository.saveToken(token2))

        fixture.coordinator.onTokenChanged()
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        awaitCondition { fixture.snapshot.sites.size == 1 }
        assertEquals(
            listOf(101L to token1, 101L to token2),
            fixture.resolver.calls.toList(),
        )
        assertEquals(
            "Token $token2",
            fixture.transport.connectConfigs[1].credentials.passwordCopy().concatToString(),
        )
        assertEquals(1, fixture.transport.subscribeCalls.size)
        assertEquals(listOf(101L), fixture.snapshot.sites.toList())
        assertTrue(fixture.networkMonitor.startCount.get() >= 2)
    }

    @Test
    fun stopDisconnectsAndIgnoresLateCallbacks() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        val listener = fixture.transport.listener

        fixture.coordinator.stop()

        assertEquals(LiveConnectionStatus.IDLE, fixture.coordinator.state.value.status)
        assertNull(fixture.coordinator.state.value.siteId)
        assertTrue(fixture.transport.disconnectCount.get() >= 1)
        listener?.onMessage(
            "N/$portalId/system/0/Dc/Battery/Soc",
            """{"value":5}""".toByteArray(),
        )
        listener?.onConnectionLost(VrmMqttTransportError.NETWORK_UNAVAILABLE)
        assertTrue(fixture.updates.isEmpty())
        assertEquals(1, fixture.transport.connectConfigs.size)
        assertEquals(LiveConnectionStatus.IDLE, fixture.coordinator.state.value.status)
    }

    @Test
    fun startSendsInitialEmptyKeepAliveThenPeriodicSuppressAndStopsWithSession() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        awaitCondition {
            fixture.transport.keepAliveCalls.size == 1 &&
                fixture.snapshot.sites.size == 1
        }
        assertEquals(listOf(portalId to false), fixture.transport.keepAliveCalls.toList())

        fixture.keepAliveTicks.trySend(Unit)
        awaitCondition {
            fixture.transport.keepAliveCalls.size == 2 &&
                fixture.transport.keepAliveCalls[1] == (portalId to true)
        }
        assertEquals(
            listOf(portalId to false, portalId to true),
            fixture.transport.keepAliveCalls.toList(),
        )
        assertTrue(fixture.keepAliveWaits.isNotEmpty())
        assertTrue(fixture.keepAliveWaits.all { it == 30_000L })

        fixture.coordinator.stop()
        val callsAfterStop = fixture.transport.keepAliveCalls.size
        fixture.keepAliveTicks.trySend(Unit)
        delay(100)
        assertEquals(callsAfterStop, fixture.transport.keepAliveCalls.size)
    }

    @Test
    fun initialKeepAliveFailureUsesBoundedRetryWithoutRestSnapshot() = withFixture { fixture ->
        fixture.transport.keepAliveResults.add(
            VrmMqttTransportResult.Failure(VrmMqttTransportError.NOT_CONNECTED),
        )
        fixture.delayGate = CompletableDeferred()

        fixture.coordinator.start(101L)
        val state = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.RECONNECTING
        }

        assertEquals(LiveConnectionError.NETWORK_UNAVAILABLE, state.error)
        assertEquals(1, state.attempt)
        assertEquals(listOf(1000L), fixture.delays.toList())
        assertTrue(fixture.snapshot.sites.isEmpty())
        assertEquals(listOf(portalId to false), fixture.transport.keepAliveCalls.toList())
        assertTrue(fixture.transport.disconnectCount.get() >= 1)
    }

    @Test
    fun periodicKeepAliveFailureDisconnectsAndReconnectsWithFreshInitialKeepAlive() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        awaitCondition {
            fixture.transport.keepAliveCalls.size == 1 &&
                fixture.snapshot.sites.size == 1
        }
        fixture.delayGate = CompletableDeferred()
        fixture.transport.keepAliveResults.add(
            VrmMqttTransportResult.Failure(VrmMqttTransportError.BROKER_UNAVAILABLE),
        )

        fixture.keepAliveTicks.trySend(Unit)
        val reconnecting = fixture.coordinator.awaitState {
            it.status == LiveConnectionStatus.RECONNECTING
        }
        assertEquals(LiveConnectionError.BROKER_UNAVAILABLE, reconnecting.error)
        assertEquals(1, reconnecting.attempt)
        assertEquals(listOf(1000L), fixture.delays.toList())
        assertTrue(fixture.transport.disconnectCount.get() >= 1)
        assertEquals(
            listOf(portalId to false, portalId to true),
            fixture.transport.keepAliveCalls.toList(),
        )

        fixture.delayGate!!.complete(Unit)
        awaitCondition {
            fixture.coordinator.state.value.status == LiveConnectionStatus.LIVE &&
                fixture.transport.keepAliveCalls.size == 3 &&
                fixture.snapshot.sites.size == 2
        }
        assertEquals(
            listOf(portalId to false, portalId to true, portalId to false),
            fixture.transport.keepAliveCalls.toList(),
        )
        assertEquals(listOf(1000L), fixture.delays.toList())
    }

    @Test
    fun consumptionPhaseUpdatesAreCoalescedIntoOneBatch() =
        withFixture(updateBatchWindowMillis = 150L) { fixture ->
            fixture.batchGate = CompletableDeferred()
            fixture.coordinator.start(101L)
            fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }

            fixture.transport.emit(
                "N/$portalId/system/0/Ac/Consumption/L1/Power",
                """{"value":100.0}""",
            )
            fixture.transport.emit(
                "N/$portalId/system/0/Ac/Consumption/L2/Power",
                """{"value":200.0}""",
            )
            fixture.transport.emit(
                "N/$portalId/system/0/Ac/Consumption/L3/Power",
                """{"value":300.0}""",
            )
            assertTrue(fixture.batches.isEmpty())
            awaitCondition { fixture.batchWaits.size == 1 }
            assertEquals(listOf(150L), fixture.batchWaits.toList())

            fixture.batchGate!!.complete(Unit)
            awaitCondition { fixture.batches.size == 1 }
            val batch = fixture.batches.single()
            assertEquals(listOf("L1", "L2", "L3"), batch.map { it.consumptionPhase })
            assertEquals(listOf(100.0, 200.0, 300.0), batch.map { it.value })
            assertEquals(3, fixture.updates.size)
        }

    @Test
    fun silenceTriggersFullRepublishOnNextKeepAliveThenReturnsToSuppress() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        awaitCondition {
            fixture.transport.keepAliveCalls.size == 1 &&
                fixture.snapshot.sites.size == 1
        }
        assertEquals(listOf(portalId to false), fixture.transport.keepAliveCalls.toList())

        // Ohne eingehende Nachricht über das 60-Sekunden-Fenster (GX-/Bridge-Ausfall)
        // wird beim nächsten Takt wieder leer gesendet, damit der GX alles republiziert.
        fixture.now += VrmMqttConfig.KEEPALIVE_RESYNC_SILENCE_MILLIS
        fixture.keepAliveTicks.trySend(Unit)
        awaitCondition { fixture.transport.keepAliveCalls.size == 2 }
        assertEquals(
            listOf(portalId to false, portalId to false),
            fixture.transport.keepAliveCalls.toList(),
        )

        // Eingehende Nachricht setzt die Stille zurück; der nächste Takt sendet suppress.
        fixture.transport.emit(
            "N/$portalId/system/0/Dc/Battery/Soc",
            """{"value":71.0}""",
        )
        fixture.now += 1_000L
        fixture.keepAliveTicks.trySend(Unit)
        awaitCondition { fixture.transport.keepAliveCalls.size == 3 }
        assertEquals(
            listOf(portalId to false, portalId to false, portalId to true),
            fixture.transport.keepAliveCalls.toList(),
        )
    }

    @Test
    fun prolongedSilenceFlagsDataStallAndNextInboundMessageClearsIt() = withFixture { fixture ->
        fixture.coordinator.start(101L)
        fixture.coordinator.awaitState { it.status == LiveConnectionStatus.LIVE }
        awaitCondition {
            fixture.transport.keepAliveCalls.size == 1 &&
                fixture.snapshot.sites.size == 1
        }
        assertFalse(fixture.coordinator.state.value.dataStalled)

        fixture.now += VrmMqttConfig.LIVE_DATA_STALL_TIMEOUT_MILLIS
        fixture.keepAliveTicks.trySend(Unit)
        awaitCondition { fixture.coordinator.state.value.dataStalled }
        assertEquals(LiveConnectionStatus.LIVE, fixture.coordinator.state.value.status)

        fixture.transport.emit(
            "N/$portalId/system/0/Dc/Battery/Soc",
            """{"value":71.0}""",
        )
        awaitCondition { !fixture.coordinator.state.value.dataStalled }
        assertEquals(1, fixture.updates.size)
    }

    companion object {
        private val testSslSocketFactory: SSLSocketFactory by lazy {
            val pem = checkNotNull(
                ForegroundLiveCoordinatorTest::class.java.getResource("/tls/test-ca.pem"),
            ).readText()
            VrmMqttTls.createSocketFactory(pem)
        }

        private fun tokenRepository(): TokenRepository {
            val repository = TokenRepository(FakeTokenCipher(), InMemoryTokenStorage())
            check(repository.saveToken("test-token-one-12345"))
            return repository
        }
    }
}
