// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.energy

import io.github.tobuff.vlowstate.data.token.FakeTokenCipher
import io.github.tobuff.vlowstate.data.token.InMemoryTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class VrmEnergySummaryRepositoryTest {
    private lateinit var server: MockWebServer
    private val token = "test-token-valid-abcdef-123456"
    private val nowMillis = Instant.parse("2026-12-17T10:07:00Z").toEpochMilli()
    private val berlin = ZoneId.of("Europe/Berlin")

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun tokenRepository(): TokenRepository {
        val repository = TokenRepository(FakeTokenCipher(), InMemoryTokenStorage())
        repository.saveToken(token)
        return repository
    }

    private fun repository(): VrmEnergySummaryRepository = VrmEnergySummaryRepository(
        tokenRepository = tokenRepository(),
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

    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilli()

    @Test
    fun load_requestsLiveFeed15MinutesAndSumsBothRanges() = runBlocking {
        val body = """
            {
              "success": true,
              "records": {
                "total_solar_yield": [
                  [${ms("2026-12-16T22:45:00Z")}, 1.0],
                  [${ms("2026-12-16T23:00:00Z")}, 2.0],
                  [${ms("2026-12-17T09:30:00Z")}, 3.0]
                ],
                "grid_history_from": [
                  [${ms("2026-12-16T23:00:00Z")}, 0.0],
                  [${ms("2026-12-17T09:30:00Z")}, 0.5]
                ],
                "total_consumption": [
                  [${ms("2026-12-17T09:30:00Z")}, 1.25]
                ]
              }
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(body))

        val summary = repository().load(101L, berlin)

        assertEquals(5.0, summary!!.sinceMidnight.solarYieldKwh!!, 0.0001)
        assertEquals(0.5, summary.sinceMidnight.gridImportKwh!!, 0.0001)
        assertEquals(1.25, summary.sinceMidnight.consumptionKwh!!, 0.0001)
        assertEquals(6.0, summary.last24Hours.solarYieldKwh!!, 0.0001)
        assertEquals(0.5, summary.last24Hours.gridImportKwh!!, 0.0001)
        assertEquals(1.25, summary.last24Hours.consumptionKwh!!, 0.0001)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        val path = request.path.orEmpty()
        assertTrue(path.startsWith("/installations/101/stats?"))
        assertTrue(path.contains("type=live_feed"))
        assertTrue(path.contains("interval=15mins"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun load_returnsNullOnApiFailureWithoutInventingValues() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"success":false,"errors":"forbidden","error_code":"forbidden"}"""),
        )

        assertNull(repository().load(101L, berlin))
    }
}
