// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import io.github.tobuff.vlowstate.data.installations.InMemoryInstallationSelectionStorage
import io.github.tobuff.vlowstate.data.measurements.MeasurementRepository
import io.github.tobuff.vlowstate.data.measurements.NoOpMeasurementCacheStorage
import io.github.tobuff.vlowstate.data.token.FakeTokenCipher
import io.github.tobuff.vlowstate.data.token.InMemoryTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class DashboardControllerWidgetRefreshTest {
    private lateinit var server: MockWebServer
    private val token = "test-token-valid-abcdef-123456"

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

    private fun repository(): MeasurementRepository {
        val tokenRepository = TokenRepository(FakeTokenCipher(), InMemoryTokenStorage())
        tokenRepository.saveToken(token)
        return MeasurementRepository(
            tokenRepository = tokenRepository,
            selectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
            cacheStorage = NoOpMeasurementCacheStorage,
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
        )
    }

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
    fun manualRefreshSuccessNotifiesWidgetUpdaterForRefreshedSite() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/users/me" -> MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"success":true,"user":{"id":123456,"accessLevel":1}}""")
                else -> MockResponse()
                    .setResponseCode(200)
                    .setBody(fixture("installations_extended_live.json"))
            }
        }
        val refreshedSites = CopyOnWriteArrayList<Long>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = DashboardController(
            repository = repository(),
            selectedSiteId = { 101L },
            resolveSiteName = { null },
            liveSession = null,
            onManualRefreshSuccess = { siteId -> refreshedSites.add(siteId) },
            scope = scope,
        )
        try {
            controller.refresh()
            awaitUntil { refreshedSites.toList() == listOf(101L) }
            assertEquals(listOf(101L), refreshedSites.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun manualRefreshFailureDoesNotNotifyWidgetUpdater() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/users/me" -> MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"success":true,"user":{"id":123456,"accessLevel":1}}""")
                else -> MockResponse()
                    .setResponseCode(403)
                    .setBody("""{"success":false,"errors":"forbidden","error_code":"forbidden"}""")
            }
        }
        val refreshedSites = CopyOnWriteArrayList<Long>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = DashboardController(
            repository = repository(),
            selectedSiteId = { 101L },
            resolveSiteName = { null },
            liveSession = null,
            onManualRefreshSuccess = { siteId -> refreshedSites.add(siteId) },
            scope = scope,
        )
        try {
            controller.refresh()
            delay(300)
            assertTrue(refreshedSites.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
