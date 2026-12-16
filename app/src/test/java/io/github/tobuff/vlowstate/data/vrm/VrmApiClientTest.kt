// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.vrm

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.MeasurementUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class VrmApiClientTest {
    private lateinit var server: MockWebServer
    private val fakeToken = "test-token-not-a-real-secret-12345"

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/fixtures/$name")) {
            "Fixture fehlt: $name"
        }.readText()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client(
        token: String = fakeToken,
        maxAttempts: Int = 1,
        retryBaseDelayMillis: Long = 0L,
        httpClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(1, TimeUnit.SECONDS)
            .readTimeout(1, TimeUnit.SECONDS)
            .writeTimeout(1, TimeUnit.SECONDS)
            .callTimeout(2, TimeUnit.SECONDS)
            .build(),
    ): VrmApiClient = VrmApiClient(
        token = token,
        baseUrl = server.url("/"),
        httpClient = httpClient,
        maxAttempts = maxAttempts,
        retryBaseDelayMillis = retryBaseDelayMillis,
    )

    @Test
    fun getCurrentUser_usesGetWithTokenHeaderAndParsesUser() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "success": true,
                      "user": {
                        "id": 123456,
                        "name": "Beispiel",
                        "email": "beispiel@example.invalid",
                        "country": "XX",
                        "accessLevel": 1,
                        "idAccessToken": 999999
                      }
                    }
                    """.trimIndent(),
                ),
        )

        val result = client().getCurrentUser()

        assertTrue(result is VrmApiResult.Success)
        val user = (result as VrmApiResult.Success).value
        assertEquals(123456L, user.id)
        assertEquals(1, user.accessLevel)
        assertEquals("beispiel@example.invalid", user.email)
        assertFalse(result.toString().contains(fakeToken))
        assertFalse(user.toString().contains(fakeToken))
        assertFalse(user.toString().contains("beispiel@example.invalid"))

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/users/me", request.path)
        assertEquals("Token $fakeToken", request.getHeader("x-authorization"))
        assertEquals("application/json", request.getHeader("Accept"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun invalidToken_maps401ToUnauthorizedWithoutRetry() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody(
                    """{"success":false,"errors":"Invalid accesstoken received","error_code":"invalid_token"}""",
                ),
        )

        val result = client(maxAttempts = 3).getCurrentUser()

        assertTrue(result is VrmApiResult.Failure)
        val error = (result as VrmApiResult.Failure).error
        assertTrue(error is VrmApiError.Unauthorized)
        error as VrmApiError.Unauthorized
        assertEquals("invalid_token", error.errorCode)
        assertEquals("Invalid accesstoken received", error.message)
        assertFalse(result.toString().contains(fakeToken))
        assertFalse(error.toString().contains(fakeToken))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun forbidden_maps403ToForbiddenWithoutRetry() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody(
                    """{"success":false,"errors":"You don't have sufficient rights to perform this action.","error_code":"forbidden"}""",
                ),
        )

        val result = client(maxAttempts = 3).getCurrentUser()

        val error = (result as VrmApiResult.Failure).error
        assertTrue(error is VrmApiError.Forbidden)
        error as VrmApiError.Forbidden
        assertEquals("forbidden", error.errorCode)
        assertFalse(result.toString().contains(fakeToken))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun rateLimited_retriesAndReturnsRateLimitedAfterMaxAttempts() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "0")
                .setBody("""{"success":false,"errors":"Too many requests","error_code":"rate_limited"}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "7")
                .setBody("""{"success":false,"errors":"Too many requests","error_code":"rate_limited"}"""),
        )

        val result = client(maxAttempts = 2).getCurrentUser()

        val error = (result as VrmApiResult.Failure).error
        assertTrue(error is VrmApiError.RateLimited)
        assertEquals(7L, (error as VrmApiError.RateLimited).retryAfterSeconds)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun rateLimited_canRecoverOnRetry() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "0")
                .setBody("""{"success":false,"errors":"Too many requests","error_code":"rate_limited"}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"success":true,"user":{"id":42}}"""),
        )

        val result = client(maxAttempts = 2).getCurrentUser()

        assertTrue(result is VrmApiResult.Success)
        assertEquals(42L, (result as VrmApiResult.Success).value.id)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun serverError_retriesThenReturnsServerError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("internal error"))
        server.enqueue(MockResponse().setResponseCode(503).setBody("unavailable"))

        val result = client(maxAttempts = 2).getCurrentUser()

        val error = (result as VrmApiResult.Failure).error
        assertTrue(error is VrmApiError.ServerError)
        assertEquals(503, (error as VrmApiError.ServerError).statusCode)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun timeout_returnsTimeout() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val fastTimeoutClient = OkHttpClient.Builder()
            .connectTimeout(200, TimeUnit.MILLISECONDS)
            .readTimeout(200, TimeUnit.MILLISECONDS)
            .writeTimeout(200, TimeUnit.MILLISECONDS)
            .callTimeout(500, TimeUnit.MILLISECONDS)
            .build()

        val result = client(maxAttempts = 1, httpClient = fastTimeoutClient).getCurrentUser()

        assertTrue(result is VrmApiResult.Failure)
        assertEquals(VrmApiError.Timeout, (result as VrmApiResult.Failure).error)
        assertFalse(result.toString().contains(fakeToken))
    }

    @Test
    fun offline_returnsOffline() = runBlocking {
        val unavailableUrl = server.url("/")
        server.shutdown()

        val result = VrmApiClient(
            token = fakeToken,
            baseUrl = unavailableUrl,
            httpClient = OkHttpClient.Builder()
                .connectTimeout(300, TimeUnit.MILLISECONDS)
                .readTimeout(300, TimeUnit.MILLISECONDS)
                .writeTimeout(300, TimeUnit.MILLISECONDS)
                .callTimeout(600, TimeUnit.MILLISECONDS)
                .build(),
            maxAttempts = 1,
            retryBaseDelayMillis = 0L,
        ).getCurrentUser()

        assertTrue(result is VrmApiResult.Failure)
        assertEquals(VrmApiError.Offline, (result as VrmApiResult.Failure).error)
        assertFalse(result.toString().contains(fakeToken))
    }

    @Test
    fun invalidJson_returnsInvalidResponse() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("kein json"))

        val result = client().getCurrentUser()

        assertTrue(result is VrmApiResult.Failure)
        assertTrue((result as VrmApiResult.Failure).error is VrmApiError.InvalidResponse)
    }

    @Test
    fun errorMessageContainingTokenIsRedacted() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody(
                    """{"success":false,"errors":"bad token $fakeToken rejected","error_code":"bad_token"}""",
                ),
        )

        val result = client().getCurrentUser()

        val error = (result as VrmApiResult.Failure).error
        assertTrue(error is VrmApiError.HttpError)
        error as VrmApiError.HttpError
        assertEquals(400, error.statusCode)
        assertEquals("bad_token", error.errorCode)
        assertFalse(result.toString().contains(fakeToken))
        assertTrue(error.message.orEmpty().contains("[redacted]"))
        assertFalse(error.message.orEmpty().contains(fakeToken))
    }

    @Test
    fun getInstallations_usesGetWithExtendedAndParsesMultipleRecords() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "success": true,
                      "records": [
                        {
                          "idSite": 101,
                          "name": "Anlage A",
                          "accessLevel": 1,
                          "timezone": "Europe/Berlin",
                          "hasMains": 1,
                          "identifier": "portal-abc",
                          "mqtt_host": "mqtt.example.invalid",
                          "extended": [{"code": "bs", "rawValue": "55"}]
                        },
                        {
                          "idSite": 202,
                          "name": "Anlage B",
                          "accessLevel": 3,
                          "hasMains": 0
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val result = client().getInstallations(123456L)

        assertTrue(result is VrmApiResult.Success)
        val installations = (result as VrmApiResult.Success).value
        assertEquals(2, installations.size)
        assertEquals(101L, installations[0].idSite)
        assertEquals("Anlage A", installations[0].name)
        assertEquals(1, installations[0].accessLevel)
        assertEquals("portal-abc", installations[0].identifier)
        assertEquals("mqtt.example.invalid", installations[0].mqttHost)
        assertEquals(1, installations[0].extended?.size)
        assertEquals("bs", installations[0].extended?.first()?.code)
        assertEquals(202L, installations[1].idSite)
        assertEquals("Anlage B", installations[1].name)
        assertFalse(result.toString().contains(fakeToken))

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/users/123456/installations?extended=1", request.path)
        assertEquals("Token $fakeToken", request.getHeader("x-authorization"))
        assertEquals("application/json", request.getHeader("Accept"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun getInstallations_emptyRecords_returnsEmptyList() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"success":true,"records":[]}"""),
        )

        val result = client().getInstallations(42L)

        assertTrue(result is VrmApiResult.Success)
        assertTrue((result as VrmApiResult.Success).value.isEmpty())
        assertEquals("/users/42/installations?extended=1", server.takeRequest().path)
    }

    @Test
    fun getInstallations_forbidden_maps403WithoutRetry() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody(
                    """{"success":false,"errors":"You don't have sufficient rights to perform this action.","error_code":"forbidden"}""",
                ),
        )

        val result = client(maxAttempts = 3).getInstallations(1L)

        assertTrue(result is VrmApiResult.Failure)
        val error = (result as VrmApiResult.Failure).error
        assertTrue(error is VrmApiError.Forbidden)
        assertFalse(result.toString().contains(fakeToken))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun getStats_usesGetWithConfirmedQueryAndTranslatesSnapshot() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(fixture("stats_venus_15min.json")),
        )

        val result = client().getStats(
            idSite = 101L,
            startSeconds = 1699915500L,
            endSeconds = 1700001900L,
            type = VrmStatsType.VENUS,
        )

        assertTrue(result is VrmApiResult.Success)
        val snapshot = (result as VrmApiResult.Success).value
        val soc = snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(55.4, soc.value!!, 0.0001)
        assertEquals(MeasurementUnit.PERCENT, soc.unit)
        assertFalse(result.toString().contains(fakeToken))

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals(
            "/installations/101/stats?start=1699915500&end=1700001900&type=venus&interval=15mins",
            request.path,
        )
        assertEquals("Token $fakeToken", request.getHeader("x-authorization"))
        assertEquals("application/json", request.getHeader("Accept"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun getStats_liveFeedMapsForbiddenWithoutRetry() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody(
                    """{"success":false,"errors":"You don't have sufficient rights to perform this action.","error_code":"forbidden"}""",
                ),
        )

        val result = client(maxAttempts = 3).getStats(
            idSite = 101L,
            startSeconds = 1699915500L,
            endSeconds = 1700001900L,
            type = VrmStatsType.LIVE_FEED,
        )

        assertTrue(result is VrmApiResult.Failure)
        val error = (result as VrmApiResult.Failure).error
        assertTrue(error is VrmApiError.Forbidden)
        assertFalse(result.toString().contains(fakeToken))
        assertEquals(1, server.requestCount)
        assertEquals(
            "/installations/101/stats?start=1699915500&end=1700001900&type=live_feed&interval=15mins",
            server.takeRequest().path,
        )
    }

    @Test
    fun getStats_invalidJsonReturnsInvalidResponse() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("kein json"))

        val result = client().getStats(
            idSite = 101L,
            startSeconds = 1699915500L,
            endSeconds = 1700001900L,
            type = VrmStatsType.VENUS,
        )

        assertTrue(result is VrmApiResult.Failure)
        assertTrue((result as VrmApiResult.Failure).error is VrmApiError.InvalidResponse)
    }

    @Test
    fun getStats_invalidRangeFailsWithoutNetworkCall() = runBlocking {
        val result = client().getStats(
            idSite = 101L,
            startSeconds = 1700001900L,
            endSeconds = 1700001900L,
            type = VrmStatsType.VENUS,
        )

        assertTrue(result is VrmApiResult.Failure)
        assertTrue((result as VrmApiResult.Failure).error is VrmApiError.InvalidResponse)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun baseUrlIsCentralAndHttps() {
        assertEquals("https://vrmapi.victronenergy.com/v2/", VrmApiConfig.BASE_URL)
        assertEquals("x-authorization", VrmApiConfig.AUTH_HEADER_NAME)
        assertEquals("Token", VrmApiConfig.AUTH_SCHEME)
    }
}
