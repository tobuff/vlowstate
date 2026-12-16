// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.installations

import io.github.tobuff.vlowstate.data.token.FakeTokenCipher
import io.github.tobuff.vlowstate.data.token.InMemoryTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.domain.model.Installation
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class InMemoryInstallationSelectionStorage(
    var value: Long? = null,
    var writeSucceeds: Boolean = true,
    var clearSucceeds: Boolean = true,
) : InstallationSelectionStorage {
    var writeAttempts: Int = 0

    override fun readSelectedSiteId(): Long? = value

    override fun writeSelectedSiteId(siteId: Long): Boolean {
        writeAttempts++
        if (!writeSucceeds) return false
        value = siteId
        return true
    }

    override fun clearSelectedSiteId(): Boolean {
        if (!clearSucceeds) return false
        value = null
        return true
    }
}

class InstallationCoordinatorTest {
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

    private fun tokenRepository(
        storage: InMemoryTokenStorage = InMemoryTokenStorage(),
        cipher: FakeTokenCipher = FakeTokenCipher(),
    ): TokenRepository {
        val repository = TokenRepository(cipher, storage)
        repository.saveToken(token)
        return repository
    }

    private fun coordinator(
        tokenRepository: TokenRepository,
        selectionStorage: InstallationSelectionStorage,
        maxAttempts: Int = 1,
        baseUrl: String = server.url("/").toString(),
    ): InstallationCoordinator = InstallationCoordinator(
        tokenRepository = tokenRepository,
        selectionStorage = selectionStorage,
        apiClientFactory = { candidate ->
            VrmApiClient(
                token = candidate,
                baseUrl = baseUrl.toHttpUrl(),
                httpClient = fastHttpClient(),
                maxAttempts = maxAttempts,
                retryBaseDelayMillis = 0L,
            )
        },
    )

    private fun meResponse(): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody("""{"success":true,"user":{"id":123456,"accessLevel":1}}""")

    private fun installationsResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody(body)

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/fixtures/$name")) { "Fixture fehlt: $name" }.readText()

    private val twoInstallationsBody = """
        {
          "success": true,
          "records": [
            {"idSite": 101, "name": "Anlage A", "accessLevel": 1},
            {"idSite": 202, "name": "Anlage B", "accessLevel": 3}
          ]
        }
    """.trimIndent()

    @Test
    fun load_usesMeThenInstallationsAndReturnsMultipleInstallations() = runBlocking {
        server.enqueue(meResponse())
        server.enqueue(installationsResponse(twoInstallationsBody))
        val repository = tokenRepository()
        val coordinator = coordinator(repository, InMemoryInstallationSelectionStorage())

        val result = coordinator.loadInstallations()

        assertTrue(result is InstallationsLoadResult.Success)
        val installations = (result as InstallationsLoadResult.Success).installations
        assertEquals(2, installations.size)
        assertEquals(Installation(101, "Anlage A", accessLevel = 1), installations[0])
        assertEquals(Installation(202, "Anlage B", accessLevel = 3), installations[1])
        assertFalse(result.toString().contains(token))

        val meRequest = server.takeRequest()
        assertEquals("GET", meRequest.method)
        assertEquals("/users/me", meRequest.path)
        assertEquals("Token $token", meRequest.getHeader("x-authorization"))

        val listRequest = server.takeRequest()
        assertEquals("GET", listRequest.method)
        assertEquals("/users/123456/installations?extended=1", listRequest.path)
        assertEquals("Token $token", listRequest.getHeader("x-authorization"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun load_mapsExtendedInstallationFieldsToDomainModel() = runBlocking {
        server.enqueue(meResponse())
        server.enqueue(installationsResponse(fixture("installations_extended.json")))
        val coordinator = coordinator(tokenRepository(), InMemoryInstallationSelectionStorage())

        val result = coordinator.loadInstallations()

        assertTrue(result is InstallationsLoadResult.Success)
        val site = (result as InstallationsLoadResult.Success).installations.single()
        assertEquals(101L, site.id)
        assertEquals("Beispielanlage", site.name)
        assertEquals(3, site.accessLevel)
        assertEquals("Europe/Berlin", site.timezone)
        assertEquals(Timestamp.fromSeconds(1700000000L), site.lastDataTimestamp)
        assertEquals(true, site.hasMains)
        assertEquals(false, site.hasGenerator)
    }

    @Test
    fun load_emptyInstallationList_returnsSuccessWithEmptyList() = runBlocking {
        server.enqueue(meResponse())
        server.enqueue(installationsResponse("""{"success":true,"records":[]}"""))
        val coordinator = coordinator(tokenRepository(), InMemoryInstallationSelectionStorage())

        val result = coordinator.loadInstallations()

        assertTrue(result is InstallationsLoadResult.Success)
        assertTrue((result as InstallationsLoadResult.Success).installations.isEmpty())
    }

    @Test
    fun load_withoutToken_failsWithoutNetworkCall() = runBlocking {
        val repository = TokenRepository(FakeTokenCipher(), InMemoryTokenStorage())
        val coordinator = coordinator(repository, InMemoryInstallationSelectionStorage())

        val result = coordinator.loadInstallations()

        assertEquals(
            InstallationsLoadResult.Failure(InstallationLoadError.TOKEN_MISSING),
            result,
        )
        assertEquals(0, server.requestCount)
    }

    @Test
    fun load_withUnreadableToken_failsWithoutNetworkCall() = runBlocking {
        val storage = InMemoryTokenStorage(value = "enc:vorhanden")
        val repository = TokenRepository(FakeTokenCipher(failDecrypt = true), storage)
        val coordinator = coordinator(repository, InMemoryInstallationSelectionStorage())

        val result = coordinator.loadInstallations()

        assertEquals(
            InstallationsLoadResult.Failure(InstallationLoadError.TOKEN_UNREADABLE),
            result,
        )
        assertEquals(0, server.requestCount)
    }

    @Test
    fun load_invalidToken_returnsUnauthorizedWithoutTokenLeak() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"success":false,"errors":"Invalid accesstoken received","error_code":"invalid_token"}"""),
        )
        val coordinator = coordinator(tokenRepository(), InMemoryInstallationSelectionStorage())

        val result = coordinator.loadInstallations()

        assertEquals(
            InstallationsLoadResult.Failure(InstallationLoadError.UNAUTHORIZED),
            result,
        )
        assertFalse(result.toString().contains(token))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun load_forbiddenInstallationList_returnsForbidden() = runBlocking {
        server.enqueue(meResponse())
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"success":false,"errors":"forbidden","error_code":"forbidden"}"""),
        )
        val coordinator = coordinator(tokenRepository(), InMemoryInstallationSelectionStorage())

        val result = coordinator.loadInstallations()

        assertEquals(
            InstallationsLoadResult.Failure(InstallationLoadError.FORBIDDEN),
            result,
        )
        assertEquals(2, server.requestCount)
    }

    @Test
    fun load_serverErrorWithTokenInBody_doesNotExposeToken() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"success":false,"errors":"bad token $token rejected","error_code":"bad_token"}"""),
        )
        val coordinator = coordinator(tokenRepository(), InMemoryInstallationSelectionStorage())

        val result = coordinator.loadInstallations()

        assertEquals(
            InstallationsLoadResult.Failure(InstallationLoadError.INVALID_RESPONSE),
            result,
        )
        assertFalse(result.toString().contains(token))
    }

    @Test
    fun selectInstallation_persistsAcrossCoordinatorRestart() = runBlocking {
        val storage = InMemoryInstallationSelectionStorage()
        val repository = tokenRepository()
        val first = coordinator(repository, storage)

        assertTrue(first.selectInstallation(202L))

        // Simulation eines App-Neustarts: neuer Coordinator, gleiche Ablage.
        val restarted = coordinator(repository, storage)
        assertEquals(202L, restarted.selectedSiteId())
    }

    @Test
    fun selectInstallation_switchingUpdatesSelection() = runBlocking {
        val storage = InMemoryInstallationSelectionStorage()
        val coordinator = coordinator(tokenRepository(), storage)

        assertTrue(coordinator.selectInstallation(101L))
        assertEquals(101L, coordinator.selectedSiteId())

        assertTrue(coordinator.selectInstallation(202L))
        assertEquals(202L, coordinator.selectedSiteId())
        assertEquals(202L, storage.value)
    }

    @Test
    fun selectInstallation_rejectsInvalidSiteId() = runBlocking {
        val storage = InMemoryInstallationSelectionStorage()
        val coordinator = coordinator(tokenRepository(), storage)

        assertFalse(coordinator.selectInstallation(0L))
        assertFalse(coordinator.selectInstallation(-5L))
        assertNull(coordinator.selectedSiteId())
        assertEquals(0, storage.writeAttempts)
    }

    @Test
    fun resolveSelection_keepsValidAndClearsStaleSelection() = runBlocking {
        val installations = listOf(
            Installation(101, "Anlage A"),
            Installation(202, "Anlage B"),
        )
        val storage = InMemoryInstallationSelectionStorage(value = 202L)
        val coordinator = coordinator(tokenRepository(), storage)

        assertEquals(202L, coordinator.resolveSelection(installations))
        assertEquals(202L, storage.value)

        storage.value = 999L
        assertNull(coordinator.resolveSelection(installations))
        assertNull(storage.value)
    }

    @Test
    fun resolveSiteName_usesCachedListAndDoesNotFetchAgain() = runBlocking {
        server.enqueue(meResponse())
        server.enqueue(installationsResponse(twoInstallationsBody))
        val coordinator = coordinator(tokenRepository(), InMemoryInstallationSelectionStorage())

        val loaded = coordinator.loadInstallations()
        assertTrue(loaded is InstallationsLoadResult.Success)
        assertEquals("Anlage A", coordinator.resolveSiteName(101L))
        assertEquals("Anlage B", coordinator.resolveSiteName(202L))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun resolveSiteName_withoutCache_returnsNullOnError() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"success":false,"errors":"unauthorized","error_code":"invalid_token"}"""),
        )
        val coordinator = coordinator(tokenRepository(), InMemoryInstallationSelectionStorage())

        assertNull(coordinator.resolveSiteName(101L))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun mainSources_containNoHardcodedSiteId() {
        val sourceRoot = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
            File("vlowstate-app/src/main/java"),
        ).firstOrNull { it.isDirectory }
            ?: error("Quellverzeichnis nicht gefunden (cwd=${File("").absolutePath})")
        val fixedSitePattern = Regex("""installations/\d+""")
        val fixedIdPattern = Regex("""idSite\s*=\s*\d+""")

        sourceRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                assertFalse(
                    "Feste Site-ID in ${file.path}",
                    fixedSitePattern.containsMatchIn(text),
                )
                assertFalse(
                    "Feste idSite in ${file.path}",
                    fixedIdPattern.containsMatchIn(text),
                )
            }
    }
}
