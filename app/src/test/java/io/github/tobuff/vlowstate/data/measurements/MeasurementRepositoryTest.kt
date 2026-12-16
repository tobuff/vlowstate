// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.measurements

import io.github.tobuff.vlowstate.data.installations.InMemoryInstallationSelectionStorage
import io.github.tobuff.vlowstate.data.installations.InstallationSelectionStorage
import io.github.tobuff.vlowstate.data.token.FakeTokenCipher
import io.github.tobuff.vlowstate.data.token.InMemoryTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementUnit
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MeasurementRepositoryTest {
    private lateinit var server: MockWebServer
    private var serverShutDown = false
    private val token = "test-token-valid-abcdef-123456"
    private val fixedNow = 1700001900000L

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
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

    private fun tokenRepository(
        storage: InMemoryTokenStorage = InMemoryTokenStorage(),
        cipher: FakeTokenCipher = FakeTokenCipher(),
    ): TokenRepository {
        val repository = TokenRepository(cipher, storage)
        repository.saveToken(token)
        return repository
    }

    private fun repository(
        tokenRepo: TokenRepository = tokenRepository(),
        selectionStorage: InstallationSelectionStorage = InMemoryInstallationSelectionStorage(),
        cacheStorage: MeasurementCacheStorage = NoOpMeasurementCacheStorage,
        baseUrl: String = server.url("/").toString(),
        clock: () -> Long = { fixedNow },
        freshnessMaxAgeMillis: Long = 45L * 60L * 1000L,
        maxAttempts: Int = 1,
        httpClient: OkHttpClient = fastHttpClient(),
    ): MeasurementRepository = MeasurementRepository(
        tokenRepository = tokenRepo,
        selectionStorage = selectionStorage,
        cacheStorage = cacheStorage,
        apiClientFactory = { candidate ->
            VrmApiClient(
                token = candidate,
                baseUrl = baseUrl.toHttpUrl(),
                httpClient = httpClient,
                maxAttempts = maxAttempts,
                retryBaseDelayMillis = 0L,
            )
        },
        clock = clock,
        freshnessMaxAgeMillis = freshnessMaxAgeMillis,
    )

    private fun okStats(name: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody(fixture(name))

    @Test
    fun refreshSelected_fetchesVenusThenLiveFeedAndMergesMeasurements() = runBlocking {
        server.enqueue(okStats("stats_venus_15min.json"))
        server.enqueue(okStats("stats_live_feed_15min.json"))
        val storage = InMemoryInstallationSelectionStorage(value = 101L)
        val repository = repository(selectionStorage = storage)

        val result = repository.refreshSelected()

        assertTrue(result is MeasurementLoadResult.Success)
        val data = (result as MeasurementLoadResult.Success).data
        assertEquals(101L, data.siteId)
        assertEquals(Timestamp.fromMillis(fixedNow), data.fetchedAt)
        assertEquals(45L * 60L * 1000L, data.freshnessMaxAgeMillis)
        assertFalse(result.toString().contains(token))

        val snapshot = data.snapshot
        assertEquals(55.4, snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        assertEquals(1380.0, snapshot.measurement(DataPoint.PV_POWER).value!!, 0.0001)
        assertEquals(810.0, snapshot.measurement(DataPoint.CONSUMPTION).value!!, 0.0001)

        val net = snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals(-20.1, net.value!!, 0.0001)
        assertEquals("from_to_grid", net.sourceCode)
        assertEquals(MeasurementUnit.WATT, net.unit)

        val gridImport = snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals("grid_history_from", gridImport.sourceCode)
        assertEquals(MeasurementUnit.KILOWATT_HOUR, gridImport.unit)
        assertEquals(0.0, gridImport.value!!, 0.0001)
        assertEquals(DataStatus.CURRENT, gridImport.status)

        val gridExport = snapshot.measurement(DataPoint.GRID_EXPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, gridExport.status)
        assertNull(gridExport.value)

        assertEquals(DataStatus.CURRENT, snapshot.measurement(DataPoint.BATTERY_SOC).status)

        val venusRequest = server.takeRequest()
        assertEquals("GET", venusRequest.method)
        assertEquals(
            "/installations/101/stats?start=1699915500&end=1700001900&type=venus&interval=15mins",
            venusRequest.path,
        )
        assertEquals("Token $token", venusRequest.getHeader("x-authorization"))

        val liveFeedRequest = server.takeRequest()
        assertEquals("GET", liveFeedRequest.method)
        assertEquals(
            "/installations/101/stats?start=1699915500&end=1700001900&type=live_feed&interval=15mins",
            liveFeedRequest.path,
        )
        assertEquals("Token $token", liveFeedRequest.getHeader("x-authorization"))
        assertEquals(2, server.requestCount)

        val state = repository.state.value
        assertFalse(state.isLoading)
        assertNull(state.error)
        assertEquals(data, state.current)
        assertEquals(Timestamp.fromMillis(fixedNow), state.lastUpdatedAt)
        assertFalse(state.toString().contains(token))
    }

    @Test
    fun refreshSelected_withoutSelection_failsWithoutNetworkCall() = runBlocking {
        val repository = repository(selectionStorage = InMemoryInstallationSelectionStorage())

        val result = repository.refreshSelected()

        assertEquals(
            MeasurementLoadResult.Failure(MeasurementLoadError.NO_SITE_SELECTED),
            result,
        )
        assertEquals(0, server.requestCount)
        assertEquals(MeasurementLoadError.NO_SITE_SELECTED, repository.state.value.error)
        assertNull(repository.state.value.current)
    }

    @Test
    fun refresh_withoutToken_failsWithoutNetworkCall() = runBlocking {
        val emptyTokenRepo = TokenRepository(FakeTokenCipher(), InMemoryTokenStorage())
        val repository = repository(tokenRepo = emptyTokenRepo)

        val result = repository.refresh(101L)

        assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.TOKEN_MISSING), result)
        assertEquals(0, server.requestCount)
        assertEquals(MeasurementLoadError.TOKEN_MISSING, repository.state.value.error)
    }

    @Test
    fun refresh_withUnreadableToken_failsWithoutNetworkCall() = runBlocking {
        val brokenStorage = InMemoryTokenStorage(value = "enc:vorhanden")
        val brokenRepo = TokenRepository(FakeTokenCipher(failDecrypt = true), brokenStorage)
        val repository = repository(tokenRepo = brokenRepo)

        val result = repository.refresh(101L)

        assertEquals(
            MeasurementLoadResult.Failure(MeasurementLoadError.TOKEN_UNREADABLE),
            result,
        )
        assertEquals(0, server.requestCount)
    }

    @Test
    fun refresh_invalidToken_returnsUnauthorizedWithoutSecondRequest() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody(
                    """{"success":false,"errors":"Invalid accesstoken received","error_code":"invalid_token"}""",
                ),
        )
        val repository = repository()

        val result = repository.refresh(101L)

        assertEquals(
            MeasurementLoadResult.Failure(MeasurementLoadError.UNAUTHORIZED),
            result,
        )
        assertEquals(1, server.requestCount)
        assertEquals(MeasurementLoadError.UNAUTHORIZED, repository.state.value.error)
        assertNull(repository.state.value.current)
        assertFalse(result.toString().contains(token))
    }

    @Test
    fun refresh_forbiddenOnLiveFeed_returnsForbidden() = runBlocking {
        server.enqueue(okStats("stats_venus_15min.json"))
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"success":false,"errors":"forbidden","error_code":"forbidden"}"""),
        )
        val repository = repository()

        val result = repository.refresh(101L)

        assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.FORBIDDEN), result)
        assertEquals(2, server.requestCount)
        assertEquals(MeasurementLoadError.FORBIDDEN, repository.state.value.error)
        assertNull(repository.state.value.current)
    }

    @Test
    fun refresh_networkInterruption_returnsOfflineAndPreservesPreviousData() = runBlocking {
        server.enqueue(okStats("stats_venus_15min.json"))
        server.enqueue(okStats("stats_live_feed_15min.json"))
        val repository = repository()

        val first = repository.refresh(101L)
        assertTrue(first is MeasurementLoadResult.Success)
        val stateAfterSuccess = repository.state.value
        val previousData = stateAfterSuccess.current
        assertTrue(previousData != null)

        // Netzwerkunterbrechung simulieren: Server ist für den zweiten Abruf nicht mehr erreichbar.
        server.shutdown()
        serverShutDown = true
        val second = repository.refresh(101L)

        assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.OFFLINE), second)
        val stateAfterFailure = repository.state.value
        assertFalse(stateAfterFailure.isLoading)
        assertEquals(MeasurementLoadError.OFFLINE, stateAfterFailure.error)
        assertEquals(previousData, stateAfterFailure.current)
        assertEquals(stateAfterSuccess.lastUpdatedAt, stateAfterFailure.lastUpdatedAt)
    }

    @Test
    fun refresh_offlineServer_exposesOfflineErrorWithoutCurrentData() = runBlocking {
        val deadServer = MockWebServer().also { it.start() }
        val deadUrl = deadServer.url("/").toString()
        deadServer.shutdown()
        val repository = repository(baseUrl = deadUrl)

        val result = repository.refresh(101L)

        assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.OFFLINE), result)
        val state = repository.state.value
        assertFalse(state.isLoading)
        assertNull(state.current)
        assertEquals(MeasurementLoadError.OFFLINE, state.error)
    }

    @Test
    fun refresh_serverError_returnsServerError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("internal error"))
        val repository = repository()

        val result = repository.refresh(101L)

        assertEquals(
            MeasurementLoadResult.Failure(MeasurementLoadError.SERVER_ERROR),
            result,
        )
        assertEquals(MeasurementLoadError.SERVER_ERROR, repository.state.value.error)
        assertNull(repository.state.value.current)
    }

    @Test
    fun refresh_manualRepeat_startsNewFetch() = runBlocking {
        repeat(2) {
            server.enqueue(okStats("stats_venus_15min.json"))
            server.enqueue(okStats("stats_live_feed_15min.json"))
        }
        val repository = repository()

        val first = repository.refresh(101L)
        val second = repository.refresh(101L)

        assertTrue(first is MeasurementLoadResult.Success)
        assertTrue(second is MeasurementLoadResult.Success)
        assertEquals(4, server.requestCount)
        repeat(2) {
            assertEquals(
                "/installations/101/stats?start=1699915500&end=1700001900&type=venus&interval=15mins",
                server.takeRequest().path,
            )
            assertEquals(
                "/installations/101/stats?start=1699915500&end=1700001900&type=live_feed&interval=15mins",
                server.takeRequest().path,
            )
        }
    }

    @Test
    fun concurrentRefreshCalls_shareSingleFetchSequence() = runBlocking {
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                release.await(2, TimeUnit.SECONDS)
                return MockResponse()
                    .setResponseCode(200)
                    .setBody(fixture("stats_venus_15min.json"))
            }
        }
        val repository = repository(
            selectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
        )

        val jobs = (1..5).map {
            async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                repository.refresh(101L)
            }
        }
        assertTrue(repository.state.value.isLoading)
        release.countDown()
        val results = jobs.awaitAll()

        results.forEach { assertTrue(it is MeasurementLoadResult.Success) }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun refresh_exposesLoadingStateDuringFetch() = runBlocking {
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                release.await(2, TimeUnit.SECONDS)
                val body = if (request.path.orEmpty().contains("type=venus")) {
                    fixture("stats_venus_15min.json")
                } else {
                    fixture("stats_live_feed_15min.json")
                }
                return MockResponse().setResponseCode(200).setBody(body)
            }
        }
        val repository = repository()

        val job = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            repository.refresh(101L)
        }
        val loadingState = repository.state.value
        assertTrue(loadingState.isLoading)
        assertNull(loadingState.error)
        assertNull(loadingState.current)

        release.countDown()
        val result = job.await()

        assertTrue(result is MeasurementLoadResult.Success)
        val finalState = repository.state.value
        assertFalse(finalState.isLoading)
        assertNull(finalState.error)
        assertTrue(finalState.current != null)
    }

    @Test
    fun refresh_usesOnlyCompleteBucketsBeforeWindowEnd() = runBlocking {
        server.enqueue(okStats("stats_venus_15min.json"))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"success":true,"records":{"bs":[[1700001000000,55.2]],"grid_history_from":[[1700001000000,0.01],[1700001900000,0.99]]}}""",
            ),
        )
        val repository = repository()

        val first = repository.refresh(101L)
        assertTrue(first is MeasurementLoadResult.Success)
        val gridImport = (first as MeasurementLoadResult.Success).data.snapshot
            .measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals(0.01, gridImport.value!!, 0.0001)
        assertEquals(Timestamp.fromMillis(1700001000000L), gridImport.timestamp)

        server.enqueue(okStats("stats_venus_15min.json"))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"success":true,"records":{"grid_history_from":[[1700001900000,0.99]]}}""",
            ),
        )

        val second = repository.refresh(101L)
        assertTrue(second is MeasurementLoadResult.Success)
        val runningOnly = (second as MeasurementLoadResult.Success).data.snapshot
            .measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, runningOnly.status)
        assertNull(runningOnly.value)
    }

    @Test
    fun refresh_appliesFreshnessWindowToMergedData() = runBlocking {
        server.enqueue(okStats("stats_venus_15min.json"))
        server.enqueue(okStats("stats_live_feed_15min.json"))
        val repository = repository(freshnessMaxAgeMillis = 5L * 60L * 1000L)

        val result = repository.refresh(101L)

        assertTrue(result is MeasurementLoadResult.Success)
        val snapshot = (result as MeasurementLoadResult.Success).data.snapshot
        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.STALE, soc.status)
        assertEquals(55.4, soc.value!!, 0.0001)
        assertEquals(Timestamp.fromMillis(1700001000000L), soc.timestamp)

        val gridImport = snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals(DataStatus.STALE, gridImport.status)
        assertEquals(0.0, gridImport.value!!, 0.0001)

        val gridExport = snapshot.measurement(DataPoint.GRID_EXPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, gridExport.status)
        assertNull(gridExport.value)
    }

    @Test
    fun refresh_successStoresCacheWithoutCredentials() = runBlocking {
        server.enqueue(okStats("stats_venus_15min.json"))
        server.enqueue(okStats("stats_live_feed_15min.json"))
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(
            selectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
            cacheStorage = cache,
        )

        val result = repository.refreshSelected()

        assertTrue(result is MeasurementLoadResult.Success)
        val raw = cache.payloadFor(101L)
        assertNotNull(raw)
        assertFalse(raw!!.contains(token))
        assertFalse(raw.lowercase().contains("authorization"))
        val decoded = MeasurementCacheCodec.decode(101L, raw)
        assertNotNull(decoded)
        assertEquals(55.4, decoded!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        assertEquals(
            Timestamp.fromMillis(1700001000000L),
            decoded.snapshot.measurement(DataPoint.BATTERY_SOC).timestamp,
        )
    }

    @Test
    fun offlineRestart_showsCachedValuesAsStaleWithOriginalTimestamp() = runBlocking {
        val cache = InMemoryMeasurementCacheStorage()
        val selection = InMemoryInstallationSelectionStorage(value = 101L)
        server.enqueue(okStats("stats_venus_15min.json"))
        server.enqueue(okStats("stats_live_feed_15min.json"))
        val baseUrl = server.url("/").toString()
        val online = repository(
            selectionStorage = selection,
            cacheStorage = cache,
            baseUrl = baseUrl,
            clock = { fixedNow },
        )
        assertTrue(online.refreshSelected() is MeasurementLoadResult.Success)

        server.shutdown()
        serverShutDown = true
        val later = fixedNow + 60L * 60L * 1000L
        val offline = repository(
            selectionStorage = selection,
            cacheStorage = cache,
            baseUrl = baseUrl,
            clock = { later },
        )

        val result = offline.refreshSelected()

        assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.OFFLINE), result)
        val state = offline.state.value
        assertFalse(state.isLoading)
        assertEquals(MeasurementLoadError.OFFLINE, state.error)
        assertEquals(Timestamp.fromMillis(fixedNow), state.lastUpdatedAt)
        val cached = state.current
        assertNotNull(cached)
        assertEquals(101L, cached!!.siteId)
        assertEquals(Timestamp.fromMillis(fixedNow), cached.fetchedAt)
        val soc = cached.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.STALE, soc.status)
        assertEquals(55.4, soc.value!!, 0.0001)
        assertEquals(Timestamp.fromMillis(1700001000000L), soc.timestamp)
        val gridImport = cached.snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals(DataStatus.STALE, gridImport.status)
        assertEquals(0.0, gridImport.value!!, 0.0001)
        val gridExport = cached.snapshot.measurement(DataPoint.GRID_EXPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, gridExport.status)
        assertNull(gridExport.value)
    }

    @Test
    fun refresh_withCorruptedCacheDoesNotCrashAndHasNoCurrentData() = runBlocking {
        val cache = InMemoryMeasurementCacheStorage()
        cache.put(101L, "{kaputte cache-daten")
        val deadServer = MockWebServer().also { it.start() }
        val deadUrl = deadServer.url("/").toString()
        deadServer.shutdown()
        val repository = repository(
            selectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
            cacheStorage = cache,
            baseUrl = deadUrl,
        )

        val result = repository.refreshSelected()

        assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.OFFLINE), result)
        val state = repository.state.value
        assertNull(state.current)
        assertNull(state.lastUpdatedAt)
        assertEquals(MeasurementLoadError.OFFLINE, state.error)
    }

    @Test
    fun refresh_offlineThenReconnectUpdatesValuesAndCache() = runBlocking {
        val cache = InMemoryMeasurementCacheStorage()
        val selection = InMemoryInstallationSelectionStorage(value = 101L)
        val onlineBaseUrl = server.url("/").toString()
        val deadServer = MockWebServer().also { it.start() }
        val deadUrl = deadServer.url("/").toString()
        deadServer.shutdown()
        var baseUrl = onlineBaseUrl
        var now = fixedNow
        val repository = MeasurementRepository(
            tokenRepository = tokenRepository(),
            selectionStorage = selection,
            cacheStorage = cache,
            apiClientFactory = { candidate ->
                VrmApiClient(
                    token = candidate,
                    baseUrl = baseUrl.toHttpUrl(),
                    httpClient = fastHttpClient(),
                    maxAttempts = 1,
                    retryBaseDelayMillis = 0L,
                )
            },
            clock = { now },
        )
        server.enqueue(okStats("stats_venus_15min.json"))
        server.enqueue(okStats("stats_live_feed_15min.json"))
        assertTrue(repository.refreshSelected() is MeasurementLoadResult.Success)

        baseUrl = deadUrl
        val offline = repository.refresh(101L)
        assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.OFFLINE), offline)
        assertEquals(MeasurementLoadError.OFFLINE, repository.state.value.error)
        assertEquals(
            55.4,
            repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!,
            0.0001,
        )

        baseUrl = onlineBaseUrl
        now = fixedNow + 15L * 60L * 1000L
        val updatedVenus = """{"success":true,"records":{"bs":[[1700001900000,66.6,65,67]],"consumption":[[1700001900000,700.0]],"solar_yield":[[1700001900000,900.0]],"from_to_grid":[[1700001900000,12.0]]}}"""
        server.enqueue(MockResponse().setResponseCode(200).setBody(updatedVenus))
        server.enqueue(okStats("stats_live_feed_15min.json"))
        val reconnected = repository.refresh(101L)

        assertTrue(reconnected is MeasurementLoadResult.Success)
        val state = repository.state.value
        assertFalse(state.isLoading)
        assertNull(state.error)
        assertEquals(Timestamp.fromMillis(now), state.lastUpdatedAt)
        assertEquals(
            66.6,
            state.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!,
            0.0001,
        )
        val decoded = MeasurementCacheCodec.decode(101L, cache.payloadFor(101L)!!)
        assertEquals(66.6, decoded!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        assertEquals(Timestamp.fromMillis(now), decoded.fetchedAt)
    }

    @Test
    fun refresh_cacheWriteFailureStillReturnsSuccess() = runBlocking {
        server.enqueue(okStats("stats_venus_15min.json"))
        server.enqueue(okStats("stats_live_feed_15min.json"))
        val cache = InMemoryMeasurementCacheStorage(writeSucceeds = false)
        val repository = repository(
            selectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
            cacheStorage = cache,
        )

        val result = repository.refreshSelected()

        assertTrue(result is MeasurementLoadResult.Success)
        assertNull(repository.state.value.error)
        assertNotNull(repository.state.value.current)
        assertEquals(1, cache.writeAttempts)
    }
}
