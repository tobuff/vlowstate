// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import io.github.tobuff.vlowstate.data.energy.EnergySummary
import io.github.tobuff.vlowstate.data.energy.EnergySummaryRange
import io.github.tobuff.vlowstate.data.energy.EnergySummaryRangeStorage
import io.github.tobuff.vlowstate.data.energy.EnergySummarySource
import io.github.tobuff.vlowstate.data.energy.EnergyTotals
import io.github.tobuff.vlowstate.data.installations.InMemoryInstallationSelectionStorage
import io.github.tobuff.vlowstate.data.installations.InstallationSelectionStorage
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
import org.junit.Assert.assertFalse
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
        selectionStorage: InstallationSelectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
    ): MeasurementRepository = MeasurementRepository(
        tokenRepository = tokenRepository(),
        selectionStorage = selectionStorage,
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
        assertEquals(
            DashboardConnectionStatus.RECONNECTING,
            mapLiveConnectionState(
                LiveConnectionState(
                    status = LiveConnectionStatus.LIVE,
                    dataStalled = true,
                ),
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
    fun reopenAfterBackgroundReconnectsAndRefreshesSnapshot() = runBlocking {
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
                    controller.uiState.value.current?.siteId == 101L
            }
            awaitUntil { server.requestCount == 2 }

            controller.onBackground()
            awaitUntil {
                live.stops.get() >= 1 &&
                    controller.uiState.value.connection.status == DashboardConnectionStatus.OFFLINE
            }
            // Beim Entsperren soll das Dashboard mit der zuletzt angezeigten
            // Anlage erhalten bleiben und nicht zur Auswahl zurückspringen.
            assertEquals(101L, controller.uiState.value.siteId)
            assertEquals("Testanlage", controller.uiState.value.siteName)
            val requestsWhileBackground = server.requestCount
            delay(200)
            assertEquals(requestsWhileBackground, server.requestCount)

            controller.onForeground()
            awaitUntil {
                live.starts.toList() == listOf(101L, 101L) &&
                    server.requestCount >= requestsWhileBackground + 1
            }
            assertEquals(DashboardConnectionStatus.LIVE, controller.uiState.value.connection.status)
            assertEquals(101L, controller.uiState.value.current?.siteId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun installationChangeStopsOldSessionAndShowsOnlyNewSiteData() = runBlocking {
        val bothSites = """{"success":true,"records":[
            {"idSite":101,"name":"Erste Anlage","accessLevel":3,"timezone":"Europe/Berlin","timezone_offset":3600,"last_timestamp":1700001000,"current_time":"12:30","hasMains":1,"hasGenerator":0,"extended":[{"code":"bs","rawValue":"55.4","timestamp":"1700001000"}]},
            {"idSite":202,"name":"Zweite Anlage","accessLevel":3,"timezone":"Europe/Berlin","timezone_offset":3600,"last_timestamp":1700001000,"current_time":"12:30","hasMains":1,"hasGenerator":0,"extended":[{"code":"bs","rawValue":"77.7","timestamp":"1700001000"}]}
        ]}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/users/me") {
                    meResponse()
                } else {
                    installationsResponse(bothSites)
                }
        }
        var selected = 101L
        val selection = InMemoryInstallationSelectionStorage(value = selected)
        val live = FakeLiveSession()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = repository(selectionStorage = selection)
        val controller = DashboardController(
            repository = repository,
            selectedSiteId = { selected },
            resolveSiteName = { siteId ->
                if (siteId == 202L) "Zweite Anlage" else "Erste Anlage"
            },
            liveSession = live,
            scope = scope,
        )
        try {
            controller.onForeground()
            controller.setDashboardVisible(true)
            awaitUntil {
                controller.uiState.value.current?.siteId == 101L &&
                    controller.uiState.value.siteName == "Erste Anlage"
            }
            assertEquals(
                55.4,
                controller.uiState.value.current!!
                    .snapshot.measurement(DataPoint.BATTERY_SOC).value!!,
                0.0001,
            )

            selected = 202L
            selection.value = 202L
            controller.onInstallationChanged()
            awaitUntil {
                controller.uiState.value.current?.siteId == 202L &&
                    controller.uiState.value.siteName == "Zweite Anlage"
            }
            assertEquals(listOf(101L, 202L), live.starts.toList())
            assertTrue(live.stops.get() >= 1)
            assertEquals(
                77.7,
                controller.uiState.value.current!!
                    .snapshot.measurement(DataPoint.BATTERY_SOC).value!!,
                0.0001,
            )

            // Updates der alten Anlage werden nach dem Wechsel ignoriert.
            assertFalse(
                repository.applyLiveUpdates(
                    101L,
                    listOf(
                        update(
                            DataPoint.BATTERY_SOC,
                            10.0,
                            receivedAt = Timestamp.fromMillis(fixedNow + 5_000L),
                        ),
                    ),
                ),
            )
            assertEquals(
                77.7,
                controller.uiState.value.current!!
                    .snapshot.measurement(DataPoint.BATTERY_SOC).value!!,
                0.0001,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun tokenChangeStopsSessionAndReloadsData() = runBlocking {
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
            awaitUntil {
                controller.uiState.value.current?.siteId == 101L &&
                    live.starts.toList() == listOf(101L)
            }
            val requestsBefore = server.requestCount

            repository.onTokenChanged()
            controller.onTokenChanged()
            awaitUntil {
                live.stops.get() >= 1 &&
                    live.starts.toList() == listOf(101L, 101L) &&
                    server.requestCount >= requestsBefore + 1 &&
                    controller.uiState.value.current?.siteId == 101L
            }
            assertEquals(DashboardConnectionStatus.LIVE, controller.uiState.value.connection.status)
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

    @Test
    fun restDataWorksWithoutAnyLiveSession() = runBlocking {
        installDefaultDispatcher()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = DashboardController(
            repository = repository(),
            selectedSiteId = { 101L },
            resolveSiteName = { "Testanlage" },
            liveSession = null,
            scope = scope,
        )
        try {
            controller.onForeground()
            controller.setDashboardVisible(true)
            awaitUntil {
                controller.uiState.value.current?.siteId == 101L &&
                    controller.uiState.value.siteName == "Testanlage"
            }
            assertEquals(
                DashboardConnectionStatus.OFFLINE,
                controller.uiState.value.connection.status,
            )
            assertNull(controller.uiState.value.connection.error)
            assertEquals(
                1380.0,
                controller.uiState.value.current!!.snapshot
                    .measurement(DataPoint.PV_POWER).value!!,
                0.0001,
            )
            awaitUntil { server.requestCount == 2 }
            delay(250)
            assertEquals(2, server.requestCount)

            controller.refresh()
            awaitUntil { server.requestCount >= 3 }
            delay(200)
            assertEquals(3, server.requestCount)
        } finally {
            scope.cancel()
        }
    }

    private class InMemoryEnergyRangeStorage(
        initial: EnergySummaryRange? = null,
    ) : EnergySummaryRangeStorage {
        var value: EnergySummaryRange? = initial
        var writes: Int = 0

        override fun read(): EnergySummaryRange? = value

        override fun write(range: EnergySummaryRange): Boolean {
            writes++
            value = range
            return true
        }
    }

    @Test
    fun energySummaryLoadsAndTogglePersistsAcrossRecreation() = runBlocking {
        installDefaultDispatcher()
        val live = FakeLiveSession()
        val storage = InMemoryEnergyRangeStorage()
        var requestedSite: Long? = null
        var requestedZone: String? = null
        val source = io.github.tobuff.vlowstate.data.energy.EnergySummarySource { siteId, zoneId ->
            requestedSite = siteId
            requestedZone = zoneId.id
            EnergySummary(
                sinceMidnight = EnergyTotals(
                    solarYieldKwh = 2.0,
                    gridImportKwh = 0.5,
                    consumptionKwh = 1.0,
                ),
                last24Hours = EnergyTotals(
                    solarYieldKwh = 4.0,
                    gridImportKwh = 1.0,
                    consumptionKwh = 2.0,
                ),
            )
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = DashboardController(
            repository = repository(),
            selectedSiteId = { 101L },
            resolveSiteName = { "Testanlage" },
            liveSession = live,
            energySummarySource = source,
            energyRangeStorage = storage,
            resolveSiteTimeZone = { "Europe/Berlin" },
            scope = scope,
        )
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            controller.onForeground()
            controller.setDashboardVisible(true)
            awaitUntil {
                controller.uiState.value.energySummary != null &&
                    controller.uiState.value.current?.siteId == 101L
            }
            assertEquals(101L, requestedSite)
            assertEquals("Europe/Berlin", requestedZone)
            assertEquals(EnergySummaryRange.SINCE_MIDNIGHT, controller.uiState.value.energyRange)
            assertEquals(
                2.0,
                controller.uiState.value.energySummary!!
                    .totalsFor(controller.uiState.value.energyRange).solarYieldKwh!!,
                0.0001,
            )

            controller.toggleEnergyRange()
            awaitUntil {
                controller.uiState.value.energyRange == EnergySummaryRange.LAST_24_HOURS
            }
            assertEquals(EnergySummaryRange.LAST_24_HOURS, storage.value)
            assertEquals(1, storage.writes)
            assertEquals(
                4.0,
                controller.uiState.value.energySummary!!
                    .totalsFor(controller.uiState.value.energyRange).solarYieldKwh!!,
                0.0001,
            )

            val recreated = DashboardController(
                repository = repository(),
                selectedSiteId = { 101L },
                resolveSiteName = { "Testanlage" },
                liveSession = live,
                energyRangeStorage = storage,
                scope = scope2,
            )
            awaitUntil {
                recreated.uiState.value.energyRange == EnergySummaryRange.LAST_24_HOURS
            }
        } finally {
            scope.cancel()
            scope2.cancel()
        }
    }

    @Test
    fun restDataRemainsAvailableWhenMqttSessionIsUnavailable() = runBlocking {
        installDefaultDispatcher()
        val failingSession = object : LiveSession {
            private val _state = MutableStateFlow(
                LiveConnectionState(
                    status = LiveConnectionStatus.UNAVAILABLE,
                    siteId = 101L,
                    error = LiveConnectionError.CONFIGURATION,
                ),
            )
            override val state = _state

            override suspend fun start(siteId: Long) {
                throw IllegalStateException("MQTT nicht verfügbar")
            }

            override suspend fun stop() {
                _state.value = LiveConnectionState()
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = DashboardController(
            repository = repository(),
            selectedSiteId = { 101L },
            resolveSiteName = { "Testanlage" },
            liveSession = failingSession,
            scope = scope,
        )
        try {
            controller.onForeground()
            controller.setDashboardVisible(true)
            awaitUntil {
                controller.uiState.value.current?.siteId == 101L &&
                    controller.uiState.value.siteName == "Testanlage"
            }
            assertEquals(
                DashboardConnectionStatus.OFFLINE,
                controller.uiState.value.connection.status,
            )
            assertEquals(
                LiveConnectionError.CONFIGURATION,
                controller.uiState.value.connection.error,
            )
            assertEquals(
                1380.0,
                controller.uiState.value.current!!.snapshot
                    .measurement(DataPoint.PV_POWER).value!!,
                0.0001,
            )
            awaitUntil { server.requestCount == 2 }
            delay(250)
            assertEquals(2, server.requestCount)

            controller.refresh()
            awaitUntil { server.requestCount >= 3 }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun energySummaryRefreshesEveryMinuteWhileVisibleAndStopsInBackground() = runBlocking {
        installDefaultDispatcher()
        val loads = AtomicInteger(0)
        val source = EnergySummarySource { _, _ ->
            val count = loads.incrementAndGet()
            EnergySummary(
                sinceMidnight = EnergyTotals(solarYieldKwh = count.toDouble()),
            )
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = DashboardController(
            repository = repository(),
            selectedSiteId = { 101L },
            resolveSiteName = { "Testanlage" },
            liveSession = null,
            energySummarySource = source,
            energyRefreshIntervalMillis = 40L,
            scope = scope,
        )
        try {
            controller.onForeground()
            controller.setDashboardVisible(true)
            awaitUntil {
                loads.get() >= 3 &&
                    (controller.uiState.value.energySummary?.sinceMidnight?.solarYieldKwh ?: 0.0) >= 3.0
            }
            assertTrue(
                controller.uiState.value.energySummary!!.sinceMidnight.solarYieldKwh!! >= 3.0,
            )

            controller.setDashboardVisible(false)
            awaitUntil { controller.uiState.value.siteId == null }
            val afterHide = loads.get()
            delay(150)
            assertEquals(afterHide, loads.get())

            controller.setDashboardVisible(true)
            awaitUntil { loads.get() >= afterHide + 2 }

            controller.onBackground()
            delay(150)
            val afterBackground = loads.get()
            delay(150)
            assertEquals(afterBackground, loads.get())
        } finally {
            scope.cancel()
        }
    }
}
