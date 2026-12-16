// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.token

import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.data.vrm.VrmApiConfig
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class TokenSetupCoordinatorTest {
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

    private fun fastHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(300, TimeUnit.MILLISECONDS)
        .readTimeout(300, TimeUnit.MILLISECONDS)
        .writeTimeout(300, TimeUnit.MILLISECONDS)
        .callTimeout(800, TimeUnit.MILLISECONDS)
        .build()

    private fun coordinator(
        repository: TokenRepository,
        maxAttempts: Int = 1,
        baseUrl: String = server.url("/").toString(),
        httpClient: OkHttpClient = fastHttpClient(),
        onTokenChanged: suspend () -> Unit = {},
    ): TokenSetupCoordinator = TokenSetupCoordinator(
        repository = repository,
        apiClientFactory = { candidate ->
            VrmApiClient(
                token = candidate,
                baseUrl = baseUrl.toHttpUrl(),
                httpClient = httpClient,
                maxAttempts = maxAttempts,
                retryBaseDelayMillis = 0L,
            )
        },
        onTokenChanged = onTokenChanged,
    )

    private fun okUserResponse(): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody("""{"success":true,"user":{"id":123456,"accessLevel":1}}""")

    @Test
    fun submit_validToken_validatesWithGetAndStoresCiphertextOnly() = runBlocking {
        server.enqueue(okUserResponse())
        val storage = InMemoryTokenStorage()
        val cipher = FakeTokenCipher()
        val repository = TokenRepository(cipher, storage)

        val result = coordinator(repository).submit("  $token  ")

        assertEquals(TokenSubmitResult.Saved, result)
        assertTrue(storage.value != null)
        assertFalse(storage.value!!.contains(token))
        assertEquals(TokenLoadResult.Available(token), repository.loadToken())

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/users/me", request.path)
        assertEquals("${VrmApiConfig.AUTH_SCHEME} $token", request.getHeader("x-authorization"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun submit_invalidToken_returnsInvalidTokenAndStoresNothing() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"success":false,"errors":"Invalid accesstoken received","error_code":"invalid_token"}"""),
        )
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)

        val result = coordinator(repository).submit(token)

        assertEquals(TokenSubmitResult.Rejected(TokenRejection.INVALID_TOKEN), result)
        assertNull(storage.value)
        assertEquals(0, storage.writeAttempts)
        assertFalse(result.toString().contains(token))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun submit_forbiddenToken_returnsForbiddenAndStoresNothing() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"success":false,"errors":"forbidden","error_code":"forbidden"}"""),
        )
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)

        val result = coordinator(repository).submit(token)

        assertEquals(TokenSubmitResult.Rejected(TokenRejection.FORBIDDEN), result)
        assertNull(storage.value)
    }

    @Test
    fun submit_rateLimited_returnsRateLimited() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "0")
                .setBody("""{"success":false,"errors":"Too many requests","error_code":"rate_limited"}"""),
        )
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)

        val result = coordinator(repository).submit(token)

        assertEquals(TokenSubmitResult.Rejected(TokenRejection.RATE_LIMITED), result)
        assertNull(storage.value)
    }

    @Test
    fun submit_serverError_returnsServerErrorAndStoresNothing() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("internal error"))
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)

        val result = coordinator(repository).submit(token)

        assertEquals(TokenSubmitResult.Rejected(TokenRejection.SERVER_ERROR), result)
        assertNull(storage.value)
    }

    @Test
    fun submit_timeout_returnsTimeoutAndStoresNothing() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)

        val result = coordinator(repository).submit(token)

        assertEquals(TokenSubmitResult.Rejected(TokenRejection.TIMEOUT), result)
        assertNull(storage.value)
    }

    @Test
    fun submit_offline_returnsOfflineAndStoresNothing() = runBlocking {
        val deadServer = MockWebServer().also { it.start() }
        val deadUrl = deadServer.url("/").toString()
        deadServer.shutdown()
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)

        val result = coordinator(repository, baseUrl = deadUrl).submit(token)

        assertEquals(TokenSubmitResult.Rejected(TokenRejection.OFFLINE), result)
        assertNull(storage.value)
    }

    @Test
    fun submit_emptyToken_returnsEmptyWithoutNetworkCall() = runBlocking {
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)

        val result = coordinator(repository).submit("   ")

        assertEquals(TokenSubmitResult.Rejected(TokenRejection.EMPTY), result)
        assertNull(storage.value)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun submit_storageFailure_returnsStorageErrorWithoutPlaintext() = runBlocking {
        server.enqueue(okUserResponse())
        val storage = InMemoryTokenStorage(writeSucceeds = false)
        val repository = TokenRepository(FakeTokenCipher(), storage)

        val result = coordinator(repository).submit(token)

        assertEquals(TokenSubmitResult.Rejected(TokenRejection.STORAGE_ERROR), result)
        assertNull(storage.value)
        assertEquals(1, storage.writeAttempts)
    }

    @Test
    fun submit_encryptionFailure_returnsStorageErrorWithoutWriteOrPlaintext() = runBlocking {
        server.enqueue(okUserResponse())
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(failEncrypt = true), storage)

        val result = coordinator(repository).submit(token)

        assertEquals(TokenSubmitResult.Rejected(TokenRejection.STORAGE_ERROR), result)
        assertNull(storage.value)
        assertEquals(0, storage.writeAttempts)
    }

    @Test
    fun delete_removesStoredTokenAndKey() = runBlocking {
        server.enqueue(okUserResponse())
        val storage = InMemoryTokenStorage()
        val cipher = FakeTokenCipher()
        val repository = TokenRepository(cipher, storage)
        val coordinator = coordinator(repository)
        assertEquals(TokenSubmitResult.Saved, coordinator.submit(token))

        assertTrue(coordinator.deleteToken())

        assertNull(storage.value)
        assertTrue(cipher.deleteKeyCalled)
        assertEquals(TokenPresence.ABSENT, coordinator.checkPresence())
    }

    @Test
    fun submitAndDeleteNotifyTokenChangedOnlyOnSuccess() = runBlocking {
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)
        var notifications = 0
        val coordinator = coordinator(
            repository = repository,
            onTokenChanged = { notifications++ },
        )

        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"success":false,"errors":"invalid","error_code":"invalid_token"}"""),
        )
        assertEquals(
            TokenSubmitResult.Rejected(TokenRejection.INVALID_TOKEN),
            coordinator.submit(token),
        )
        assertEquals(0, notifications)

        server.enqueue(okUserResponse())
        assertEquals(TokenSubmitResult.Saved, coordinator.submit(token))
        assertEquals(1, notifications)

        assertTrue(coordinator.deleteToken())
        assertEquals(2, notifications)
    }

    @Test
    fun checkPresence_withDecryptFailure_returnsUnreadableAndClearsStorage() = runBlocking {
        val storage = InMemoryTokenStorage(value = "enc:vorhanden")
        val cipher = FakeTokenCipher(failDecrypt = true)
        val repository = TokenRepository(cipher, storage)

        val presence = coordinator(repository).checkPresence()

        assertEquals(TokenPresence.UNREADABLE, presence)
        assertNull(storage.value)
    }
}
