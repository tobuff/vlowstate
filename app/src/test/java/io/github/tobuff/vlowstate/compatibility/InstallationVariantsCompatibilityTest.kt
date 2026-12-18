// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.compatibility

import io.github.tobuff.vlowstate.data.installations.InMemoryInstallationSelectionStorage
import io.github.tobuff.vlowstate.data.installations.InstallationSelectionStorage
import io.github.tobuff.vlowstate.data.live.LiveMeasurementUpdate
import io.github.tobuff.vlowstate.data.measurements.InMemoryMeasurementCacheStorage
import io.github.tobuff.vlowstate.data.measurements.MeasurementCacheStorage
import io.github.tobuff.vlowstate.data.measurements.MeasurementLoadError
import io.github.tobuff.vlowstate.data.measurements.MeasurementLoadResult
import io.github.tobuff.vlowstate.data.measurements.MeasurementRepository
import io.github.tobuff.vlowstate.data.token.FakeTokenCipher
import io.github.tobuff.vlowstate.data.token.InMemoryTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.StatsTranslationResult
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.data.vrm.VrmStatsTranslator
import io.github.tobuff.vlowstate.data.widget.WidgetDataRepository
import io.github.tobuff.vlowstate.data.widget.WidgetMetricsCalculator
import io.github.tobuff.vlowstate.data.widget.WidgetValueKind
import io.github.tobuff.vlowstate.data.widget.WidgetValueStatus
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
import io.github.tobuff.vlowstate.domain.model.Timestamp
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Etappe 15 – Robustheit mit unterschiedlichen Anlagenkonfigurationen und
 * Fehlerfällen. Alle Daten sind anonymisierte Fixtures oder synthetische
 * Testantworten; das echte Token und echte Anlagen werden nicht verwendet.
 */
class InstallationVariantsCompatibilityTest {
    private lateinit var server: MockWebServer
    private var serverShutDown = false
    private val token = "test-token-valid-abcdef-123456"
    private val fixedNow = 1_700_001_900_000L

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/users/me" -> meResponse()
                request.path.orEmpty().startsWith("/users/123456/installations") ->
                    MockResponse().setResponseCode(200).setBody(fixture("installations_variants_extended.json"))
                else -> MockResponse().setResponseCode(404).setBody("")
            }
        }
    }

    @After
    fun tearDown() {
        if (!serverShutDown) {
            server.shutdown()
        }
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

    private fun meResponse(): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody("""{"success":true,"user":{"id":123456,"accessLevel":1}}""")

    private fun repository(
        tokenRepo: TokenRepository = tokenRepository(),
        selectionStorage: InstallationSelectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
        cacheStorage: MeasurementCacheStorage = InMemoryMeasurementCacheStorage(),
        baseUrl: String = server.url("/").toString(),
        clock: () -> Long = { fixedNow },
        maxAttempts: Int = 1,
    ): MeasurementRepository = MeasurementRepository(
        tokenRepository = tokenRepo,
        selectionStorage = selectionStorage,
        cacheStorage = cacheStorage,
        apiClientFactory = { candidate ->
            VrmApiClient(
                token = candidate,
                baseUrl = baseUrl.toHttpUrl(),
                httpClient = fastHttpClient(),
                maxAttempts = maxAttempts,
                retryBaseDelayMillis = 0L,
            )
        },
        clock = clock,
    )

    private fun liveUpdate(
        point: DataPoint,
        value: Double,
        topic: String,
        receivedAt: Timestamp,
    ): LiveMeasurementUpdate = LiveMeasurementUpdate(
        dataPoint = point,
        value = value,
        unit = point.unit,
        status = DataStatus.CURRENT,
        topic = topic,
        receivedAt = receivedAt,
    )

    private suspend fun refreshSuccess(repository: MeasurementRepository, siteId: Long) =
        (repository.refresh(siteId) as MeasurementLoadResult.Success).data

    @Test
    fun gridConnectedWithBattery_hasAllLiveValues() = runBlocking {
        val data = refreshSuccess(repository(), 101L)

        val snapshot = data.snapshot
        assertEquals(55.4, snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        assertEquals(1380.0, snapshot.measurement(DataPoint.PV_POWER).value!!, 0.0001)
        assertEquals(810.0, snapshot.measurement(DataPoint.CONSUMPTION).value!!, 0.0001)
        assertEquals(-20.1, snapshot.measurement(DataPoint.GRID_NET_POWER).value!!, 0.0001)
        for (point in listOf(
            DataPoint.BATTERY_SOC,
            DataPoint.PV_POWER,
            DataPoint.CONSUMPTION,
            DataPoint.GRID_NET_POWER,
        )) {
            assertEquals(DataStatus.CURRENT, snapshot.measurement(point).status)
        }
    }

    @Test
    fun withoutBattery_staysUnavailableAndNeverZero() = runBlocking {
        val data = refreshSuccess(repository(), 202L)

        val soc = data.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.UNAVAILABLE, soc.status)
        assertNull(soc.value)
        assertEquals(1600.0, data.snapshot.measurement(DataPoint.PV_POWER).value!!, 0.0001)
        assertEquals(950.0, data.snapshot.measurement(DataPoint.CONSUMPTION).value!!, 0.0001)
        assertEquals(120.0, data.snapshot.measurement(DataPoint.GRID_NET_POWER).value!!, 0.0001)
    }

    @Test
    fun multipleMppt_usesAggregatedPdcFallbackAndKeepsTrueZero() = runBlocking {
        val data = refreshSuccess(repository(), 303L)

        val pv = data.snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(2100.5, pv.value!!, 0.0001)
        assertEquals("Pdc", pv.sourceCode)
        assertEquals(DataStatus.CURRENT, pv.status)
        val grid = data.snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals(0.0, grid.value!!, 0.0)
        assertEquals(DataStatus.CURRENT, grid.status)
    }

    @Test
    fun multipleInvertersViaMqtt_firstValidTopicWinsWithoutSumming() = runBlocking {
        val repository = repository(selectionStorage = InMemoryInstallationSelectionStorage(value = 101L))
        refreshSuccess(repository, 101L)

        val applied = repository.applyLiveUpdates(
            101L,
            listOf(
                liveUpdate(
                    DataPoint.PV_POWER,
                    500.0,
                    "N/portal-abc/pvinverter/20/Ac/Power",
                    Timestamp.fromMillis(fixedNow + 1_000L),
                ),
                liveUpdate(
                    DataPoint.PV_POWER,
                    700.0,
                    "N/portal-abc/pvinverter/21/Ac/Power",
                    Timestamp.fromMillis(fixedNow + 2_000L),
                ),
            ),
        )

        assertTrue(applied)
        val pv = repository.state.value.current!!.snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(500.0, pv.value!!, 0.0001)
        assertEquals("N/portal-abc/pvinverter/20/Ac/Power", pv.sourceCode)
        assertEquals(MeasurementSource.VRM_MQTT, pv.source)
    }

    @Test
    fun offGridWithoutGridConnection_gridStaysUnavailableNeverZero() = runBlocking {
        val data = refreshSuccess(repository(), 404L)

        val grid = data.snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals(DataStatus.UNAVAILABLE, grid.status)
        assertNull(grid.value)
        assertEquals(88.0, data.snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        assertEquals(980.0, data.snapshot.measurement(DataPoint.PV_POWER).value!!, 0.0001)
        assertEquals(750.0, data.snapshot.measurement(DataPoint.CONSUMPTION).value!!, 0.0001)
    }

    @Test
    fun missingConsumptionMeter_consumptionStaysUnavailableNeverZero() = runBlocking {
        val data = refreshSuccess(repository(), 505L)

        val consumption = data.snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(DataStatus.UNAVAILABLE, consumption.status)
        assertNull(consumption.value)
        assertNull(consumption.sourceCode)
        assertEquals(64.0, data.snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        assertEquals(1120.0, data.snapshot.measurement(DataPoint.PV_POWER).value!!, 0.0001)
        assertEquals(45.0, data.snapshot.measurement(DataPoint.GRID_NET_POWER).value!!, 0.0001)
    }

    @Test
    fun generatorIsCapturedAsUnknownAndNeverShownAsSolarOrConsumption() = runBlocking {
        val data = refreshSuccess(repository(), 606L)

        assertTrue("generator" in data.snapshot.unknownCodes)
        assertEquals(820.0, data.snapshot.measurement(DataPoint.PV_POWER).value!!, 0.0001)
        assertEquals(1250.0, data.snapshot.measurement(DataPoint.CONSUMPTION).value!!, 0.0001)
        assertEquals(0.0, data.snapshot.measurement(DataPoint.GRID_NET_POWER).value!!, 0.0)
    }

    @Test
    fun unknownDevices_doNotBreakKnownValues() = runBlocking {
        val data = refreshSuccess(repository(), 707L)

        val unknown = data.snapshot.unknownCodes
        assertTrue("evcharger_power" in unknown)
        assertTrue("heatpump_power" in unknown)
        assertTrue("ac_out" in unknown)
        assertEquals(3000.0, data.snapshot.measurement(DataPoint.PV_POWER).value!!, 0.0001)
        assertEquals(900.0, data.snapshot.measurement(DataPoint.CONSUMPTION).value!!, 0.0001)
        assertEquals(50.0, data.snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        assertEquals(75.0, data.snapshot.measurement(DataPoint.GRID_NET_POWER).value!!, 0.0001)
    }

    @Test
    fun multipleInstallations_doNotMixValuesOrCaches() = runBlocking {
        val selection = InMemoryInstallationSelectionStorage(value = 101L)
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(selectionStorage = selection, cacheStorage = cache)

        val first = refreshSuccess(repository, 101L)
        assertEquals(55.4, first.snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        val second = refreshSuccess(repository, 202L)
        assertEquals(202L, second.siteId)
        assertNull(second.snapshot.measurement(DataPoint.BATTERY_SOC).value)
        assertEquals(1600.0, second.snapshot.measurement(DataPoint.PV_POWER).value!!, 0.0001)

        val applied = repository.applyLiveUpdates(
            101L,
            listOf(
                liveUpdate(
                    DataPoint.BATTERY_SOC,
                    99.0,
                    "N/portal-abc/system/0/Dc/Battery/Soc",
                    Timestamp.fromMillis(fixedNow + 5_000L),
                ),
            ),
        )
        assertFalse("Live-Update einer anderen Anlage darf nicht übernommen werden", applied)
        val current = repository.state.value.current!!
        assertEquals(202L, current.siteId)
        assertNull(current.snapshot.measurement(DataPoint.BATTERY_SOC).value)
        assertNotEquals(cache.payloadFor(101L), cache.payloadFor(202L))
        assertFalse(cache.payloadFor(101L).orEmpty().contains(token))
        assertFalse(cache.payloadFor(202L).orEmpty().contains(token))
    }

    @Test
    fun invalidToken_returnsUnauthorizedWithoutValuesOrCrash() = runBlocking {
        val local = MockWebServer()
        local.start()
        try {
            local.enqueue(
                MockResponse().setResponseCode(401)
                    .setBody("""{"success":false,"errors":"Invalid accesstoken received","error_code":"invalid_token"}"""),
            )
            val repository = repository(baseUrl = local.url("/").toString())

            val result = repository.refresh(101L)

            assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.UNAUTHORIZED), result)
            assertNull(repository.state.value.current)
            assertFalse(result.toString().contains(token))
            assertEquals(1, local.requestCount)
        } finally {
            local.shutdown()
        }
    }

    @Test
    fun revokedOrForbiddenToken_returnsForbiddenWithoutValues() = runBlocking {
        val local = MockWebServer()
        local.start()
        try {
            local.enqueue(meResponse())
            local.enqueue(
                MockResponse().setResponseCode(403)
                    .setBody("""{"success":false,"errors":"forbidden","error_code":"forbidden"}"""),
            )
            val repository = repository(baseUrl = local.url("/").toString())

            val result = repository.refresh(101L)

            assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.FORBIDDEN), result)
            assertNull(repository.state.value.current)
            assertEquals(MeasurementLoadError.FORBIDDEN, repository.state.value.error)
            assertEquals(2, local.requestCount)
        } finally {
            local.shutdown()
        }
    }

    @Test
    fun apiUnreachable_returnsOfflineWithoutValuesOrCrash() = runBlocking {
        val dead = MockWebServer()
        dead.start()
        val deadUrl = dead.url("/").toString()
        dead.shutdown()
        val repository = repository(baseUrl = deadUrl)

        val result = repository.refresh(101L)

        assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.OFFLINE), result)
        assertNull(repository.state.value.current)
        assertEquals(MeasurementLoadError.OFFLINE, repository.state.value.error)
        assertFalse(repository.state.value.isLoading)
    }

    @Test
    fun rateLimited_honorsRetryAfterAndStopsAtMaxAttempts() = runBlocking {
        val retryServer = MockWebServer()
        retryServer.start()
        try {
            retryServer.enqueue(
                MockResponse().setResponseCode(429).setHeader("Retry-After", "0"),
            )
            retryServer.enqueue(meResponse())
            retryServer.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody(fixture("installations_variants_extended.json")),
            )
            val retried = repository(
                baseUrl = retryServer.url("/").toString(),
                maxAttempts = 2,
            ).refresh(101L)

            assertTrue(retried is MeasurementLoadResult.Success)
            assertEquals(3, retryServer.requestCount)
        } finally {
            retryServer.shutdown()
        }

        val limitedServer = MockWebServer()
        limitedServer.start()
        try {
            limitedServer.enqueue(
                MockResponse().setResponseCode(429).setHeader("Retry-After", "0"),
            )
            limitedServer.enqueue(
                MockResponse().setResponseCode(429).setHeader("Retry-After", "0"),
            )
            val repository = repository(
                baseUrl = limitedServer.url("/").toString(),
                maxAttempts = 2,
            )

            val result = repository.refresh(101L)

            assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.RATE_LIMITED), result)
            assertEquals(2, limitedServer.requestCount)
            assertNull(repository.state.value.current)
        } finally {
            limitedServer.shutdown()
        }
    }

    @Test
    fun noInternetAfterRestart_restoresCachedValuesAsStaleNeverCurrentOrZero() = runBlocking {
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(cacheStorage = cache)
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)
        assertFalse(cache.payloadFor(101L).orEmpty().contains(token))

        server.shutdown()
        serverShutDown = true
        val restarted = repository(
            cacheStorage = cache,
            clock = { fixedNow + 3L * 60L * 60L * 1000L },
        )

        val result = restarted.refresh(101L)

        assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.OFFLINE), result)
        val current = restarted.state.value.current!!
        assertEquals(101L, current.siteId)
        val soc = current.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(55.4, soc.value!!, 0.0001)
        assertEquals(DataStatus.STALE, soc.status)
        assertEquals(Timestamp.fromSeconds(1_700_001_000L), soc.timestamp)
        val pv = current.snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(1380.0, pv.value!!, 0.0001)
        assertEquals(DataStatus.STALE, pv.status)
    }

    @Test
    fun widgetsWithoutBatteryConsumptionOrGrid_showUnavailableInsteadOfZero() {
        val now = Instant.parse("2026-12-17T10:07:00Z").toEpochMilli()
        val bucket = Instant.parse("2026-12-17T09:45:00Z").toEpochMilli()
        val venusJson = """
            {
              "success": true,
              "records": {
                "bs": false,
                "consumption": false,
                "solar_yield": false,
                "Pdc": [[$bucket, 1200.0]],
                "generator": [[$bucket, 3200.0]]
              }
            }
        """.trimIndent()
        val translated = VrmStatsTranslator.translate(venusJson)
        assertTrue(translated is StatsTranslationResult.Success)
        val snapshot = (translated as StatsTranslationResult.Success).snapshot
        assertTrue("generator" in snapshot.unknownCodes)

        val values = WidgetMetricsCalculator.compute(snapshot, now)
        assertNull(values.batterySoc.value)
        assertEquals(WidgetValueKind.UNAVAILABLE, values.batterySoc.kind)
        assertEquals(WidgetValueStatus.UNAVAILABLE, values.batterySoc.status)
        assertNull(values.consumption.value)
        assertEquals(WidgetValueKind.UNAVAILABLE, values.consumption.kind)
        assertEquals(1200.0, values.solarPower.value!!, 0.0001)
        assertEquals(WidgetValueKind.AVERAGE_15_MIN, values.solarPower.kind)

        val liveFeedJson = """
            {
              "success": true,
              "records": {
                "total_solar_yield": [[$bucket, 0.3]],
                "total_consumption": [[$bucket, 0.2]]
              }
            }
        """.trimIndent()
        val liveTranslated = VrmStatsTranslator.translate(liveFeedJson)
        assertTrue(liveTranslated is StatsTranslationResult.Success)
        val liveValues = WidgetMetricsCalculator.compute(
            (liveTranslated as StatsTranslationResult.Success).snapshot,
            now,
        )
        assertNull(liveValues.gridImport.value)
        assertEquals(WidgetValueKind.UNAVAILABLE, liveValues.gridImport.kind)
    }

    @Test
    fun widgetsAfterLongInactivity_stayStaleAndKeepCacheOnFailedRefresh() = runBlocking {
        val widgetNow = Instant.parse("2026-12-17T10:07:00Z").toEpochMilli()
        val bucket = Instant.parse("2026-12-17T09:45:00Z").toEpochMilli()
        val local = MockWebServer()
        local.start()
        var localShutDown = false
        try {
            local.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    return if (path.contains("type=venus")) {
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "success": true,
                              "records": {
                                "bs": [[$bucket, 55.2, 54, 56]],
                                "consumption": [[$bucket, 810.0]],
                                "solar_yield": [[$bucket, 1380.0]]
                              }
                            }
                            """.trimIndent(),
                        )
                    } else {
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "success": true,
                              "records": {
                                "grid_history_from": [[$bucket, 0.05]]
                              }
                            }
                            """.trimIndent(),
                        )
                    }
                }
            }
            val cache = InMemoryMeasurementCacheStorage()
            val repository = WidgetDataRepository(
                tokenRepository = tokenRepository(),
                cacheStorage = cache,
                apiClientFactory = { candidate ->
                    VrmApiClient(
                        token = candidate,
                        baseUrl = local.url("/"),
                        httpClient = fastHttpClient(),
                        maxAttempts = 1,
                        retryBaseDelayMillis = 0L,
                    )
                },
                clock = { widgetNow },
            )
            assertTrue(repository.refresh(101L, includeGridImport = true))
            val payloadBefore = cache.payloadFor(101L)
            assertTrue(payloadBefore != null)
            val valuesBefore = WidgetMetricsCalculator.compute(
                repository.readCached(101L)!!.snapshot,
                widgetNow,
            )
            assertEquals(WidgetValueStatus.CURRENT, valuesBefore.batterySoc.status)
            assertEquals(55.2, valuesBefore.batterySoc.value!!, 0.0001)
            assertEquals(200.0, valuesBefore.gridImport.value!!, 0.0001)

            val localUrl = local.url("/").toString()
            local.shutdown()
            localShutDown = true
            val laterNow = widgetNow + 2L * 60L * 60L * 1000L
            val restarted = WidgetDataRepository(
                tokenRepository = tokenRepository(),
                cacheStorage = cache,
                apiClientFactory = { candidate ->
                    VrmApiClient(
                        token = candidate,
                        baseUrl = localUrl.toHttpUrl(),
                        httpClient = fastHttpClient(),
                        maxAttempts = 1,
                        retryBaseDelayMillis = 0L,
                    )
                },
                clock = { laterNow },
            )
            assertFalse(restarted.refresh(101L, includeGridImport = true))
            assertEquals(payloadBefore, cache.payloadFor(101L))

            val valuesLater = WidgetMetricsCalculator.compute(
                restarted.readCached(101L)!!.snapshot,
                laterNow,
            )
            assertEquals(55.2, valuesLater.batterySoc.value!!, 0.0001)
            assertEquals(WidgetValueStatus.STALE, valuesLater.batterySoc.status)
            assertEquals(WidgetValueKind.LAST_VALUE, valuesLater.solarPower.kind)
            assertEquals(WidgetValueStatus.STALE, valuesLater.solarPower.status)
            assertEquals(200.0, valuesLater.gridImport.value!!, 0.0001)
            assertEquals(WidgetValueStatus.STALE, valuesLater.gridImport.status)
        } finally {
            if (!localShutDown) local.shutdown()
        }
    }

    private fun projectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("vlowstate-app/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Datei nicht gefunden: $relativePath (cwd=${File("").absolutePath})")
    }

    @Test
    fun dashboardConnectingMessageIsLocalizedAndAnimated() {
        val screen = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/ui/dashboard/DashboardScreen.kt",
        ).readText()
        assertTrue(screen.contains("dashboard_connecting"))
        assertTrue(screen.contains("ConnectingIndicator"))
        assertTrue(screen.contains("CircularProgressIndicator"))
        assertFalse(screen.contains("dashboard_loading"))
        assertFalse(screen.contains("dashboard_no_data"))

        val german = projectFile("src/main/res/values/strings.xml").readText()
        val english = projectFile("src/main/res/values-en/strings.xml").readText()
        assertTrue(german.contains("""<string name="dashboard_connecting">Verbinde …</string>"""))
        assertTrue(english.contains("""<string name="dashboard_connecting">Connecting …</string>"""))
    }
}
