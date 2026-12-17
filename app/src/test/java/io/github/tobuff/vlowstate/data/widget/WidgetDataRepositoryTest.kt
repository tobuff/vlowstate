// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.widget

import io.github.tobuff.vlowstate.data.measurements.InMemoryMeasurementCacheStorage
import io.github.tobuff.vlowstate.data.token.FakeTokenCipher
import io.github.tobuff.vlowstate.data.token.InMemoryTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

class WidgetDataRepositoryTest {
    private lateinit var server: MockWebServer
    private val token = "test-token-valid-abcdef-123456"
    private val nowMillis = Instant.parse("2026-12-17T10:07:00Z").toEpochMilli()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun tokenRepository(withToken: Boolean = true): TokenRepository {
        val repository = TokenRepository(FakeTokenCipher(), InMemoryTokenStorage())
        if (withToken) repository.saveToken(token)
        return repository
    }

    private fun repository(
        cache: InMemoryMeasurementCacheStorage,
        withToken: Boolean = true,
    ): WidgetDataRepository = WidgetDataRepository(
        tokenRepository = tokenRepository(withToken),
        cacheStorage = cache,
        apiClientFactory = { candidate ->
            VrmApiClient(
                token = candidate,
                baseUrl = server.url("/"),
                httpClient = OkHttpClient.Builder()
                    .connectTimeout(300, TimeUnit.MILLISECONDS)
                    .readTimeout(300, TimeUnit.MILLISECONDS)
                    .writeTimeout(300, TimeUnit.MILLISECONDS)
                    .callTimeout(800, TimeUnit.MILLISECONDS)
                    .build(),
                maxAttempts = 1,
                retryBaseDelayMillis = 0L,
            )
        },
        clock = { nowMillis },
    )

    private fun venusBody(batterySoc: Double = 55.2, solar: Double = 1380.0): String {
        val bucket = ms("2026-12-17T09:45:00Z")
        return """
            {
              "success": true,
              "records": {
                "bs": [[$bucket, $batterySoc, 54, 56]],
                "consumption": [[$bucket, 810.0, 700, 950]],
                "solar_yield": [[$bucket, $solar]]
              }
            }
        """.trimIndent()
    }

    private fun liveFeedBody(gridImportKwh: Double? = 0.05): String {
        val bucket = ms("2026-12-17T09:45:00Z")
        val gridValue = if (gridImportKwh == null) "false" else "[[$bucket, $gridImportKwh]]"
        return """
            {
              "success": true,
              "records": {
                "grid_history_from": $gridValue
              }
            }
        """.trimIndent()
    }

    @Test
    fun refresh_withEnergyOverviewFetchesVenusAndLiveFeedOnceAndCachesStats() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(venusBody()))
        server.enqueue(MockResponse().setResponseCode(200).setBody(liveFeedBody()))
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(cache)

        assertTrue(repository.refresh(101L, includeGridImport = true))

        assertEquals(2, server.requestCount)
        val venusRequest = server.takeRequest()
        val liveFeedRequest = server.takeRequest()
        assertEquals("GET", venusRequest.method)
        val venusPath = venusRequest.path.orEmpty()
        val liveFeedPath = liveFeedRequest.path.orEmpty()
        assertTrue(venusPath.startsWith("/installations/101/stats?"))
        assertTrue(venusPath.contains("type=venus"))
        assertTrue(venusPath.contains("interval=15mins"))
        assertTrue(liveFeedPath.contains("type=live_feed"))
        assertTrue(liveFeedPath.contains("interval=15mins"))
        val startSeconds = ms("2026-12-16T10:00:00Z") / 1000L
        val endSeconds = ms("2026-12-17T10:00:00Z") / 1000L
        assertTrue(venusPath.contains("start=$startSeconds"))
        assertTrue(venusPath.contains("end=$endSeconds"))
        assertTrue(liveFeedPath.contains("start=$startSeconds"))
        assertTrue(liveFeedPath.contains("end=$endSeconds"))

        val cached = repository.readCached(101L)
        assertNotNull(cached)
        val snapshot = cached!!.snapshot
        assertEquals(MeasurementKind.AVERAGE_15_MIN, snapshot.series[DataPoint.BATTERY_SOC]!!.kind)
        assertEquals(MeasurementSource.VRM_STATS, snapshot.series[DataPoint.BATTERY_SOC]!!.source)
        val values = WidgetMetricsCalculator.compute(snapshot, nowMillis)
        assertEquals(55.2, values.batterySoc.value!!, 0.0001)
        assertEquals(1380.0, values.solarPower.value!!, 0.0001)
        assertEquals(810.0, values.consumption.value!!, 0.0001)
        assertEquals(200.0, values.gridImport.value!!, 0.0001)
        assertFalse(cache.payloadFor(101L).orEmpty().contains(token))
    }

    @Test
    fun refresh_batteryAndSolarOnlySkipsLiveFeedRequest() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(venusBody()))
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(cache)

        assertTrue(repository.refresh(101L, includeGridImport = false))

        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        assertTrue(request.path.orEmpty().contains("type=venus"))
        val cached = repository.readCached(101L)!!
        assertFalse(cached.snapshot.series.containsKey(DataPoint.GRID_IMPORT_ENERGY))
        assertNull(
            WidgetMetricsCalculator.compute(cached.snapshot, nowMillis).gridImport.value,
        )
    }

    @Test
    fun refresh_venusFailureKeepsExistingCacheUnchanged() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(venusBody(55.2)))
        server.enqueue(MockResponse().setResponseCode(200).setBody(liveFeedBody()))
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(cache)
        assertTrue(repository.refresh(101L, includeGridImport = true))
        val payloadBefore = cache.payloadFor(101L)
        assertEquals(2, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(500).setBody(""))
        assertFalse(repository.refresh(101L, includeGridImport = true))
        assertEquals(3, server.requestCount)
        assertEquals(payloadBefore, cache.payloadFor(101L))

        val cached = repository.readCached(101L)!!
        assertEquals(
            55.2,
            WidgetMetricsCalculator.compute(cached.snapshot, nowMillis).batterySoc.value!!,
            0.0001,
        )
    }

    @Test
    fun refresh_liveFeedFailureKeepsPreviousGridSeriesWhileUpdatingVenusData() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(venusBody(55.2, 1380.0)))
        server.enqueue(MockResponse().setResponseCode(200).setBody(liveFeedBody(0.05)))
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(cache)
        assertTrue(repository.refresh(101L, includeGridImport = true))

        server.enqueue(MockResponse().setResponseCode(200).setBody(venusBody(60.0, 1500.0)))
        server.enqueue(MockResponse().setResponseCode(500).setBody(""))
        assertTrue(repository.refresh(101L, includeGridImport = true))

        val cached = repository.readCached(101L)!!
        val values = WidgetMetricsCalculator.compute(cached.snapshot, nowMillis)
        assertEquals(60.0, values.batterySoc.value!!, 0.0001)
        assertEquals(1500.0, values.solarPower.value!!, 0.0001)
        assertEquals(200.0, values.gridImport.value!!, 0.0001)
        assertTrue(cached.snapshot.series.containsKey(DataPoint.GRID_IMPORT_ENERGY))
    }

    @Test
    fun refresh_unavailableGridSeriesWithoutPreviousCacheIsStoredAsUnavailable() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(venusBody()))
        server.enqueue(MockResponse().setResponseCode(200).setBody(liveFeedBody(gridImportKwh = null)))
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(cache)

        assertTrue(repository.refresh(101L, includeGridImport = true))

        val cached = repository.readCached(101L)!!
        val gridSeries = cached.snapshot.series[DataPoint.GRID_IMPORT_ENERGY]
        assertNotNull(gridSeries)
        assertEquals(DataStatus.UNAVAILABLE, gridSeries!!.status)
        assertNull(WidgetMetricsCalculator.compute(cached.snapshot, nowMillis).gridImport.value)
    }

    @Test
    fun refresh_withoutTokenFailsWithoutNetworkCall() = runBlocking {
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(cache, withToken = false)

        assertFalse(repository.refresh(101L, includeGridImport = true))
        assertEquals(0, server.requestCount)
        assertNull(repository.readCached(101L))
    }
}
