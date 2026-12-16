// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import io.github.tobuff.vlowstate.data.installations.InMemoryInstallationSelectionStorage
import io.github.tobuff.vlowstate.data.live.LiveConnectionError
import io.github.tobuff.vlowstate.data.live.LiveConnectionState
import io.github.tobuff.vlowstate.data.live.LiveConnectionStatus
import io.github.tobuff.vlowstate.data.live.LiveMeasurementUpdate
import io.github.tobuff.vlowstate.data.live.LiveSession
import io.github.tobuff.vlowstate.data.measurements.MeasurementCacheStorage
import io.github.tobuff.vlowstate.data.measurements.MeasurementRepository
import io.github.tobuff.vlowstate.data.measurements.NoOpMeasurementCacheStorage
import io.github.tobuff.vlowstate.data.token.FakeTokenCipher
import io.github.tobuff.vlowstate.data.token.InMemoryTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DashboardControllerTest {
    private lateinit var server: MockWebServer
    private val token = "test-token-valid-abcdef-123456"
    private val fixedNow = 1700001900000L
    private val topicSoc = "N/portal-abc/system/0/Dc/Battery/Soc"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/fixtures/$name")) {
            "Fixture fehlt: $name"
        }.readText()

    private fun fastHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(300, TimeUnit.MILLISECONDS)
        .readTimeout(300, TimeUnit.MILLISECONDS)
        .writeTimeout(300, TimeUnit.MILLISECONDS)
        .callTimeout(800, TimeUnit.MILLISECONDS)
        .build()

    private fun tokenRepository(): TokenRepository {
        val repository = TokenRepository(FakeTokenCipher(), InMemoryTokenStorage())
        repository.saveToken(token)
        return repository
    }

    private fun repository(
        cacheStorage: MeasurementCacheStorage = NoOpMeasurementCacheStorage,
        clock: () -> Long = { fixedNow },
        baseUrl: String = server.url("/").toString(),
    ): MeasurementRepository = MeasurementRepository(
        tokenRepository = tokenRepository(),
        selectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
        cacheStorage = cacheStorage,
        apiClientFactory = { candidate ->
            VrmApiClient(
                token = candidate,
                baseUrl = baseUrl.toHttpUrl(),
                httpClient = fastHttpClient(),
                maxAttempts = 1,
                retryBaseDelayMillis = 0L,
            )
        },
        clock = clock,
    )

    private fun meResponse(): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody("""{"success":true,"user":{"id":123456,"accessLevel":1}}""")

    private fun installationsResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody(body)

    private fun installDefaultDispatcher() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/users/me") {
                    meResponse()
                } else {
                    installationsResponse(fixture("installations_extended_live.json"))
                }
        }
    }

    private class FakeLiveSession : LiveSession {
        private val _state = MutableStateFlow(LiveConnectionState())
        override val state = _state
        val starts = CopyOnWriteArrayList<Long>()
        val stops = AtomicInteger(0)

        override suspend fun start(siteId: Long) {
            starts.add(siteId)
            _state.value = LiveConnectionState(
                status = LiveConnectionStatus.LIVE,
                siteId = siteId,
            )
        }

        override suspend fun stop() {
            stops.incrementAndGet()
            _state.value = LiveConnectionState()
        }

        fun emit(state: LiveConnectionState) {
            _state.value = state
        }
    }

    private fun update(
        point: DataPoint,
        value: Double,
        topic: String = topicSoc,
        receivedAt: Timestamp,
    ): LiveMeasurementUpdate = LiveMeasurementUpdate(
        dataPoint = point,
        value = value,
        unit = point.unit,
        status = DataStatus.CURRENT,
        topic = topic,
        receivedAt = receivedAt,
    )

    private suspend fun awaitUntil(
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
    fun connectionStateMappingSeparatesStatusFromErrors() {
        assertEquals(
            DashboardConnectionStatus.OFFLINE,
            mapLiveConnectionState(LiveConnectionState()).status,
        )
        assertEquals(
            DashboardConnectionStatus.CONNECTING,
            mapLiveConnectionState(
                LiveConnectionState(status = LiveConnectionStatus.CONNECTING),
            ).status,
        )
        assertEquals(
            DashboardConnectionStatus.LIVE,
            mapLiveConnectionState(
                LiveConnectionState(status = LiveConnectionStatus.LIVE),
            ).status,
        )

        val reconnecting = mapLiveConnectionState(
            LiveConnectionState(
                status = LiveConnectionStatus.RECONNECTING,
                error = LiveConnectionError.NETWORK_UNAVAILABLE,
                attempt = 2,
            ),
        )
        assertEquals(DashboardConnectionStatus.RECONNECTING, reconnecting.status)
        assertEquals(LiveConnectionError.NETWORK_UNAVAILABLE, reconnecting.error)

        val authFailed = mapLiveConnectionState(
            LiveConnectionState(
                status = LiveConnectionStatus.AUTH_FAILED,
                error = LiveConnectionError.AUTHENTICATION_FAILED,
            ),
        )
        assertEquals(DashboardConnectionStatus.OFFLINE, authFailed.status)
        assertEquals(LiveConnectionError.AUTHENTICATION_FAILED, authFailed.error)

        val unavailable = mapLiveConnectionState(
            LiveConnectionState(
                status = LiveConnectionStatus.UNAVAILABLE,
                error = LiveConnectionError.CONFIGURATION,
            ),
        )
        assertEquals(DashboardConnectionStatus.OFFLINE, unavailable.status)
        assertEquals(LiveConnectionError.CONFIGURATION, unavailable.error)
    }

    @Test
    fun foregroundDashboardStartsLiveSessionAndLoadsOneSnapshotWithoutPolling() = runBlocking {
        installDefaultDispatcher()
        val live = FakeLiveSession()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = DashboardController(
            repository = repository(),
            selectedSiteId = { 101L },
            resolveSiteName = { "Testanlage" },
            liveSession = live,
            scope = scope,
        )
        try {
            controller.onForeground()
            controller.setDashboardVisible(true)

            awaitUntil {
                live.starts.toList() == listOf(101L) &&
                    controller.uiState.value.current?.siteId == 101L &&
                    controller.uiState.value.siteName == "Testanlage"
            }
            assertEquals(DashboardConnectionStatus.LIVE, controller.uiState.value.connection.status)
            awaitUntil { server.requestCount == 2 }

            // Kein periodisches REST-Polling mehr: trotz Wartezeit keine weiteren Abrufe.
            delay(300)
            assertEquals(2, server.requestCount)

            controller.refresh()
            awaitUntil { server.requestCount >= 3 }
            delay(200)
            assertEquals(3, server.requestCount)

            live.emit(
                LiveConnectionState(
                    status = LiveConnectionStatus.RECONNECTING,
                    siteId = 101L,
                    error = LiveConnectionError.BROKER_UNAVAILABLE,
                    attempt = 1,
                ),
            )
            awaitUntil {
                controller.uiState.value.connection.status == DashboardConnectionStatus.RECONNECTING
            }

            controller.onBackground()
            awaitUntil {
                live.stops.get() >= 1 &&
                    controller.uiState.value.connection.status == DashboardConnectionStatus.OFFLINE
            }
            val requestsAfterStop = server.requestCount
            delay(250)
            assertEquals(requestsAfterStop, server.requestCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun mqttValueChangeUpdatesUiStateAndOnlyAffectedPointChanges() = runBlocking {
        installDefaultDispatcher()
        val live = FakeLiveSession()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = repository()
        val controller = DashboardController(
            repository = repository,
            selectedSiteId = { 101L },
            resolveSiteName = { "Testanlage" },
            liveSession = live,
            scope = scope,
        )
        try {
            controller.onForeground()
            controller.setDashboardVisible(true)
            awaitUntil { controller.uiState.value.current?.siteId == 101L }

            val before = controller.uiState.value.current!!.snapshot
            val pvBefore = before.series[DataPoint.PV_POWER]
            val consumptionBefore = before.series[DataPoint.CONSUMPTION]

            assertTrue(
                repository.applyLiveUpdates(
                    101L,
                    listOf(
                        update(
                            DataPoint.BATTERY_SOC,
                            61.2,
                            receivedAt = Timestamp.fromMillis(fixedNow + 1_000L),
                        ),
                    ),
                ),
            )
            awaitUntil {
                controller.uiState.value.current
                    ?.snapshot?.measurement(DataPoint.BATTERY_SOC)?.value == 61.2
            }
            val afterFirst = controller.uiState.value.current!!.snapshot
            val socFirst = afterFirst.measurement(DataPoint.BATTERY_SOC)
            assertEquals(DataStatus.CURRENT, socFirst.status)
            assertEquals(MeasurementSource.VRM_MQTT, socFirst.source)
            assertEquals(topicSoc, socFirst.sourceCode)
            assertEquals(Timestamp.fromMillis(fixedNow + 1_000L), socFirst.receivedAt)
            assertNull("Empfangszeit darf nicht als Messzeitpunkt erscheinen", socFirst.timestamp)
            assertEquals(pvBefore, afterFirst.series[DataPoint.PV_POWER])
            assertEquals(consumptionBefore, afterFirst.series[DataPoint.CONSUMPTION])
            assertEquals(
                MeasurementSource.VRM_REST_LIVE,
                afterFirst.measurement(DataPoint.PV_POWER).source,
            )

            // Wiederholte Änderung aktualisiert nur den betroffenen Datenpunkt.
            assertTrue(
                repository.applyLiveUpdates(
                    101L,
                    listOf(
                        update(
                            DataPoint.BATTERY_SOC,
                            62.4,
                            receivedAt = Timestamp.fromMillis(fixedNow + 2_000L),
                        ),
                    ),
                ),
            )
            awaitUntil {
                controller.uiState.value.current
                    ?.snapshot?.measurement(DataPoint.BATTERY_SOC)?.value == 62.4
            }
            val afterSecond = controller.uiState.value.current!!.snapshot
            assertEquals(pvBefore, afterSecond.series[DataPoint.PV_POWER])
            assertEquals(consumptionBefore, afterSecond.series[DataPoint.CONSUMPTION])

            // Gleichbleibender Wert erzeugt keine künstliche Wertänderung.
            val formattedBefore = DashboardFormatter.formatValue(
                afterSecond.measurement(DataPoint.BATTERY_SOC),
                java.util.Locale.GERMANY,
            )
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.BATTERY_SOC,
                        62.4,
                        receivedAt = Timestamp.fromMillis(fixedNow + 3_000L),
                    ),
                ),
            )
            val afterRepeat = controller.uiState.value.current!!.snapshot
            val socRepeat = afterRepeat.measurement(DataPoint.BATTERY_SOC)
            assertEquals(62.4, socRepeat.value!!, 0.0001)
            assertEquals(DataStatus.CURRENT, socRepeat.status)
            assertEquals(formattedBefore, DashboardFormatter.formatValue(socRepeat, java.util.Locale.GERMANY))
            assertEquals(pvBefore, afterRepeat.series[DataPoint.PV_POWER])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun uiStateReceivesMqttUpdatesWhileRestRefreshIsBlocked() = runBlocking {
        val requestSeen = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/users/me" -> meResponse()
                else -> {
                    requestSeen.countDown()
                    release.await(2, TimeUnit.SECONDS)
                    installationsResponse(fixture("installations_extended_live.json"))
                }
            }
        }
        val live = FakeLiveSession()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = repository()
        val controller = DashboardController(
            repository = repository,
            selectedSiteId = { 101L },
            resolveSiteName = { "Testanlage" },
            liveSession = live,
            scope = scope,
        )
        try {
            controller.onForeground()
            controller.setDashboardVisible(true)
            assertTrue(requestSeen.await(2, TimeUnit.SECONDS))

            // Während der REST-Abruf noch aussteht, erscheint ein MQTT-Wert in der UI.
            assertTrue(
                repository.applyLiveUpdates(
                    101L,
                    listOf(
                        update(
                            DataPoint.BATTERY_SOC,
                            70.0,
                            receivedAt = Timestamp.fromMillis(fixedNow + 1_000L),
                        ),
                    ),
                ),
            )
            awaitUntil {
                controller.uiState.value.current
                    ?.snapshot?.measurement(DataPoint.BATTERY_SOC)?.value == 70.0
            }
            assertEquals(
                MeasurementSource.VRM_MQTT,
                controller.uiState.value.current!!
                    .snapshot.measurement(DataPoint.BATTERY_SOC).source,
            )

            release.countDown()
            awaitUntil {
                controller.uiState.value.current
                    ?.snapshot?.measurement(DataPoint.PV_POWER)?.value == 1380.0
            }
            val merged = controller.uiState.value.current!!.snapshot
            assertEquals(70.0, merged.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
            assertEquals(
                MeasurementSource.VRM_MQTT,
                merged.measurement(DataPoint.BATTERY_SOC).source,
            )
            assertEquals(
                MeasurementSource.VRM_REST_LIVE,
                merged.measurement(DataPoint.PV_POWER).source,
            )
        } finally {
            release.countDown()
            scope.cancel()
        }
    }
}
