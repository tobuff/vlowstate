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
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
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

    private fun meResponse(userId: Long = 123456L): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody("""{"success":true,"user":{"id":$userId,"accessLevel":1}}""")

    private fun installationsResponse(
        body: String = fixture("installations_extended_live.json"),
    ): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody(body)

    private fun enqueueInitialLiveFetch(body: String = fixture("installations_extended_live.json")) {
        server.enqueue(meResponse())
        server.enqueue(installationsResponse(body))
    }

    @Test
    fun refreshSelected_fetchesLiveValuesFromExtendedAndUsesCurrentKind() = runBlocking {
        enqueueInitialLiveFetch()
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
        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(55.4, soc.value!!, 0.0001)
        assertEquals(MeasurementUnit.PERCENT, soc.unit)
        assertEquals(DataStatus.CURRENT, soc.status)
        assertEquals(MeasurementKind.CURRENT, soc.kind)
        assertEquals(Timestamp.fromSeconds(1700001000L), soc.timestamp)
        assertNull(soc.windowSeconds)

        val pv = snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(1380.0, pv.value!!, 0.0001)
        assertEquals("solar_yield", pv.sourceCode)
        assertEquals(MeasurementKind.CURRENT, pv.kind)

        val consumption = snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(810.0, consumption.value!!, 0.0001)
        assertEquals("consumption", consumption.sourceCode)

        val net = snapshot.measurement(DataPoint.GRID_NET_POWER)
        assertEquals(-20.1, net.value!!, 0.0001)
        assertEquals("from_to_grid", net.sourceCode)
        assertEquals(MeasurementUnit.WATT, net.unit)

        val gridImport = snapshot.measurement(DataPoint.GRID_IMPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, gridImport.status)
        assertNull(gridImport.value)
        val gridExport = snapshot.measurement(DataPoint.GRID_EXPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, gridExport.status)
        assertNull(gridExport.value)
        assertTrue("custom_mystery" in snapshot.unknownCodes)

        val meRequest = server.takeRequest()
        assertEquals("GET", meRequest.method)
        assertEquals("/users/me", meRequest.path)
        assertEquals("Token $token", meRequest.getHeader("x-authorization"))

        val installationsRequest = server.takeRequest()
        assertEquals("GET", installationsRequest.method)
        assertEquals("/users/123456/installations?extended=1", installationsRequest.path)
        assertEquals("Token $token", installationsRequest.getHeader("x-authorization"))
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
    fun refresh_forbiddenOnInstallations_returnsForbidden() = runBlocking {
        server.enqueue(meResponse())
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
        enqueueInitialLiveFetch()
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
    fun refresh_manualRepeat_reusesUserIdButStartsNewLiveFetch() = runBlocking {
        server.enqueue(meResponse())
        server.enqueue(installationsResponse())
        server.enqueue(installationsResponse())
        val repository = repository()

        val first = repository.refresh(101L)
        val second = repository.refresh(101L)

        assertTrue(first is MeasurementLoadResult.Success)
        assertTrue(second is MeasurementLoadResult.Success)
        assertEquals(3, server.requestCount)
        assertEquals("/users/me", server.takeRequest().path)
        assertEquals("/users/123456/installations?extended=1", server.takeRequest().path)
        assertEquals("/users/123456/installations?extended=1", server.takeRequest().path)
    }

    @Test
    fun refresh_tokenChangedWhileUserIdCachedFallsBackToCurrentUser() = runBlocking {
        server.enqueue(meResponse(123456L))
        server.enqueue(installationsResponse())
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"success":false,"errors":"forbidden","error_code":"forbidden"}"""),
        )
        server.enqueue(meResponse(999L))
        server.enqueue(installationsResponse())
        val repository = repository()

        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)
        val second = repository.refresh(101L)

        assertTrue(second is MeasurementLoadResult.Success)
        assertEquals(5, server.requestCount)
        assertEquals("/users/me", server.takeRequest().path)
        assertEquals("/users/123456/installations?extended=1", server.takeRequest().path)
        assertEquals("/users/123456/installations?extended=1", server.takeRequest().path)
        assertEquals("/users/me", server.takeRequest().path)
        assertEquals("/users/999/installations?extended=1", server.takeRequest().path)
    }

    @Test
    fun concurrentRefreshCalls_shareSingleFetchSequence() = runBlocking {
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                release.await(2, TimeUnit.SECONDS)
                return if (request.path == "/users/me") {
                    meResponse()
                } else {
                    installationsResponse()
                }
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
                return if (request.path == "/users/me") {
                    meResponse()
                } else {
                    installationsResponse()
                }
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
    fun refresh_liveZeroIsValidAndMissingValuesStayUnavailable() = runBlocking {
        val body = """
            {
              "success": true,
              "records": [{
                "idSite": 101,
                "name": "Testanlage",
                "last_timestamp": 1700001000,
                "extended": [
                  {"code": "bs", "rawValue": 0, "timestamp": 1700001000},
                  {"code": "solar_yield", "rawValue": false},
                  {"code": "consumption", "rawValue": null, "timestamp": 1700001000},
                  {"code": "from_to_grid", "rawValue": "", "timestamp": 1700001000}
                ]
              }]
            }
        """.trimIndent()
        enqueueInitialLiveFetch(body)
        val repository = repository()

        val result = repository.refresh(101L)

        assertTrue(result is MeasurementLoadResult.Success)
        val snapshot = (result as MeasurementLoadResult.Success).data.snapshot
        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(0.0, soc.value!!, 0.0001)
        assertEquals(DataStatus.CURRENT, soc.status)
        assertEquals(MeasurementUnit.PERCENT, soc.unit)

        for (point in listOf(
            DataPoint.PV_POWER,
            DataPoint.CONSUMPTION,
            DataPoint.GRID_NET_POWER,
        )) {
            val measurement = snapshot.measurement(point)
            assertEquals("Status für $point", DataStatus.UNAVAILABLE, measurement.status)
            assertNull("Wert für $point", measurement.value)
        }
    }

    @Test
    fun refresh_appliesFreshnessWindowToLiveData() = runBlocking {
        enqueueInitialLiveFetch()
        val repository = repository(freshnessMaxAgeMillis = 5L * 60L * 1000L)

        val result = repository.refresh(101L)

        assertTrue(result is MeasurementLoadResult.Success)
        val snapshot = (result as MeasurementLoadResult.Success).data.snapshot
        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.STALE, soc.status)
        assertEquals(55.4, soc.value!!, 0.0001)
        assertEquals(Timestamp.fromMillis(1700001000000L), soc.timestamp)

        val pv = snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(DataStatus.STALE, pv.status)
        assertEquals(1380.0, pv.value!!, 0.0001)

        val gridExport = snapshot.measurement(DataPoint.GRID_EXPORT_ENERGY)
        assertEquals(DataStatus.UNAVAILABLE, gridExport.status)
        assertNull(gridExport.value)
    }

    @Test
    fun refresh_successStoresCacheWithoutCredentials() = runBlocking {
        enqueueInitialLiveFetch()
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
        val soc = decoded!!.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(55.4, soc.value!!, 0.0001)
        assertEquals(DataStatus.CURRENT, soc.status)
        assertEquals(MeasurementKind.CURRENT, soc.kind)
        assertEquals(Timestamp.fromMillis(1700001000000L), soc.timestamp)
    }

    @Test
    fun offlineRestart_showsCachedValuesAsStaleWithOriginalTimestamp() = runBlocking {
        val cache = InMemoryMeasurementCacheStorage()
        val selection = InMemoryInstallationSelectionStorage(value = 101L)
        enqueueInitialLiveFetch()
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
        enqueueInitialLiveFetch()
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
        val updatedInstallations = """
            {
              "success": true,
              "records": [{
                "idSite": 101,
                "name": "Testanlage",
                "last_timestamp": 1700001900,
                "extended": [
                  {"code": "bs", "rawValue": "66.6", "timestamp": 1700001900},
                  {"code": "consumption", "rawValue": 700.0, "timestamp": 1700001900},
                  {"code": "solar_yield", "rawValue": 900.0, "timestamp": 1700001900},
                  {"code": "from_to_grid", "rawValue": 12.0, "timestamp": 1700001900}
                ]
              }]
            }
        """.trimIndent()
        server.enqueue(installationsResponse(updatedInstallations))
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
        enqueueInitialLiveFetch()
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
