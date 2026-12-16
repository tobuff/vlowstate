// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class VrmRestLiveConnectionResolverTest {
    private lateinit var server: MockWebServer
    private val token = "test-token-not-a-real-secret-12345"
    private val email = "user@example.invalid"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun fastHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(300, TimeUnit.MILLISECONDS)
        .readTimeout(300, TimeUnit.MILLISECONDS)
        .writeTimeout(300, TimeUnit.MILLISECONDS)
        .callTimeout(800, TimeUnit.MILLISECONDS)
        .build()

    private fun resolver(baseUrl: String = server.url("/").toString()): VrmRestLiveConnectionResolver =
        VrmRestLiveConnectionResolver { candidate ->
            VrmApiClient(
                token = candidate,
                baseUrl = baseUrl.toHttpUrl(),
                httpClient = fastHttpClient(),
                maxAttempts = 1,
                retryBaseDelayMillis = 0L,
            )
        }

    private fun meResponse(emailValue: String? = email): MockResponse {
        val emailField = if (emailValue == null) "" else ""","email":"$emailValue""""
        return MockResponse()
            .setResponseCode(200)
            .setBody("""{"success":true,"user":{"id":123456,"accessLevel":1$emailField}}""")
    }

    private fun installationsResponse(
        mqttHost: String? = "mqtt.example.invalid",
        identifier: String? = "portal-abc",
        idSite: Long = 101L,
    ): MockResponse {
        val hostField = if (mqttHost == null) "" else ""","mqtt_host":"$mqttHost""""
        val identifierField = if (identifier == null) "" else ""","identifier":"$identifier""""
        return MockResponse()
            .setResponseCode(200)
            .setBody(
                """{"success":true,"records":[{"idSite":$idSite,"name":"Beispielanlage","accessLevel":1$identifierField$hostField}]}""",
            )
    }

    @Test
    fun resolveReadsEmailInstallationHostAndIdentifierOverGet() = runBlocking {
        server.enqueue(meResponse())
        server.enqueue(installationsResponse())

        val result = resolver().resolve(101L, token)

        assertTrue(result is VrmLiveConnectionResolution.Success)
        val connection = (result as VrmLiveConnectionResolution.Success).connection
        assertEquals(101L, connection.siteId)
        assertEquals("mqtt.example.invalid", connection.host)
        assertEquals("portal-abc", connection.portalId)
        assertEquals(email, connection.username)
        assertEquals(token, connection.token)
        assertFalse(result.toString().contains(token))
        assertFalse(result.toString().contains(email))
        assertFalse(connection.toString().contains(token))
        assertFalse(connection.toString().contains(email))

        val meRequest = server.takeRequest()
        assertEquals("GET", meRequest.method)
        assertEquals("/users/me", meRequest.path)
        assertEquals("Token $token", meRequest.getHeader("x-authorization"))
        val installationsRequest = server.takeRequest()
        assertEquals("GET", installationsRequest.method)
        assertEquals("/users/123456/installations?extended=1", installationsRequest.path)
        assertEquals("Token $token", installationsRequest.getHeader("x-authorization"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun missingEmailOrBrokerFieldsIsConfigurationFailure() = runBlocking {
        server.enqueue(meResponse(emailValue = null))
        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION),
            resolver().resolve(101L, token),
        )
        assertEquals(1, server.requestCount)

        server.enqueue(meResponse())
        server.enqueue(installationsResponse(mqttHost = null))
        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION),
            resolver().resolve(101L, token),
        )

        server.enqueue(meResponse())
        server.enqueue(installationsResponse(identifier = null))
        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION),
            resolver().resolve(101L, token),
        )
    }

    @Test
    fun invalidBrokerFieldsAreRejected() = runBlocking {
        server.enqueue(meResponse())
        server.enqueue(installationsResponse(mqttHost = "mqtt.example.invalid/path"))
        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION),
            resolver().resolve(101L, token),
        )

        server.enqueue(meResponse())
        server.enqueue(installationsResponse(identifier = "portal/#"))
        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION),
            resolver().resolve(101L, token),
        )
    }

    @Test
    fun absentInstallationIsNotAuthorized() = runBlocking {
        server.enqueue(meResponse())
        server.enqueue(installationsResponse(idSite = 202L))
        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.NOT_AUTHORIZED),
            resolver().resolve(101L, token),
        )
    }

    @Test
    fun apiErrorsAreMappedWithoutLeakingToken() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setBody("""{"success":false,"errors":"Invalid accesstoken $token","error_code":"invalid_token"}"""),
        )
        val unauthorized = resolver().resolve(101L, token)
        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.AUTHENTICATION_FAILED),
            unauthorized,
        )
        assertFalse(unauthorized.toString().contains(token))

        server.enqueue(
            MockResponse().setResponseCode(403)
                .setBody("""{"success":false,"errors":"forbidden","error_code":"forbidden"}"""),
        )
        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.NOT_AUTHORIZED),
            resolver().resolve(101L, token),
        )

        server.enqueue(MockResponse().setResponseCode(200).setBody("kein json"))
        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.INVALID_RESPONSE),
            resolver().resolve(101L, token),
        )
    }

    @Test
    fun networkFailureIsMappedAndBlankTokenIsRejectedWithoutRequest() = runBlocking {
        val deadServer = MockWebServer().also { it.start() }
        val deadUrl = deadServer.url("/").toString()
        deadServer.shutdown()

        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.NETWORK_UNAVAILABLE),
            resolver(deadUrl).resolve(101L, token),
        )
        assertEquals(
            VrmLiveConnectionResolution.Failure(LiveConnectionError.CONFIGURATION),
            resolver().resolve(101L, " "),
        )
        assertEquals(0, server.requestCount)
    }
}
