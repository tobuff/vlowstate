// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import io.github.tobuff.vlowstate.data.vrm.VrmUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiveLayerSecurityTest {
    private fun projectDirectory(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("vlowstate-app/$relativePath"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Verzeichnis nicht gefunden: $relativePath (cwd=${File("").absolutePath})")
    }

    @Test
    fun liveLayerContainsNoLoggingOrPublishCalls() {
        val liveDir = projectDirectory("src/main/java/io/github/tobuff/vlowstate/data/live")
        val files = liveDir.listFiles { file -> file.isFile && file.extension == "kt" }
            ?.toList()
            .orEmpty()
        assertTrue("Keine Dateien im data.live-Paket gefunden", files.isNotEmpty())

        val publishCall = Regex("""\.publish\(""")
        for (file in files) {
            val source = file.readText()
            assertFalse("${file.name}: android.util.Log", source.contains("android.util.Log"))
            assertFalse("${file.name}: Log.", source.contains("Log."))
            assertFalse("${file.name}: println", source.contains("println("))
            assertFalse("${file.name}: printStackTrace", source.contains("printStackTrace"))
            assertFalse("${file.name}: System.out", source.contains("System.out"))
            assertFalse("${file.name}: System.err", source.contains("System.err"))
            assertFalse("${file.name}: Timber", source.contains("Timber"))
            assertFalse("${file.name}: W/-Topic-Publish", source.contains("\"W/"))
            if (file.name == "PahoVrmMqttTransport.kt") {
                val matches = publishCall.findAll(source).toList()
                assertEquals("genau ein typisierter Keepalive-Publish", 1, matches.size)
                val methodStart = source.indexOf("override suspend fun requestKeepAlive(")
                val methodEnd = source.indexOf("override suspend fun disconnect()")
                assertTrue("requestKeepAlive vorhanden", methodStart >= 0 && methodEnd > methodStart)
                assertTrue(
                    "Publish ausschließlich in requestKeepAlive",
                    matches.single().range.first in methodStart until methodEnd,
                )
                assertTrue(source.contains("VrmMqttConfig.keepAliveTopic(portalId)"))
                assertTrue(source.contains("VrmMqttConfig.keepAlivePayload(suppressRepublish)"))
            } else {
                assertFalse("${file.name}: publish-Aufruf", publishCall.containsMatchIn(source))
            }
        }
    }

    @Test
    fun publicApiExposesNoWriteOrGenericPublishOperations() {
        val transportNames = VrmMqttTransport::class.java.methods.map { it.name.lowercase() }
        assertTrue(transportNames.none { it.contains("publish") })
        assertTrue(transportNames.none { it.contains("write") })
        assertTrue(transportNames.none { it.contains("send") })
        assertEquals(1, transportNames.count { it == "requestkeepalive" })

        val coordinatorNames = ForegroundLiveCoordinator::class.java.methods
            .map { it.name.lowercase() }
        assertTrue(coordinatorNames.none { it.contains("publish") })
        assertTrue(coordinatorNames.none { it.contains("write") })
        assertTrue(coordinatorNames.none { it == "send" })

        val pahoNames = PahoVrmMqttTransport::class.java.declaredMethods
            .map { it.name.lowercase() }
        assertTrue(pahoNames.none { it.contains("publish") })
    }

    @Test
    fun mainSourcesContainNoLoggingCalls() {
        val mainDir = projectDirectory("src/main/java")
        val files = mainDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()
        assertTrue("Keine Kotlin-Quellen in src/main gefunden", files.isNotEmpty())

        val forbidden = listOf(
            "android.util.Log",
            "Log.",
            "println(",
            "printStackTrace",
            "System.out",
            "System.err",
            "Timber",
        )
        for (file in files) {
            val source = file.readText()
            for (needle in forbidden) {
                assertFalse("${file.name}: $needle", source.contains(needle))
            }
        }
    }

    @Test
    fun tlsAndLifecycleConfigurationRemainsStrict() {
        val tls = projectFile("src/main/java/io/github/tobuff/vlowstate/data/live/VrmMqttTls.kt")
            .readText()
        assertTrue(tls.contains("TrustManagerFactory"))
        assertFalse(tls.contains("TrustAllCerts"))
        assertFalse(tls.contains("X509TrustManager"))
        assertFalse(tls.contains("HostnameVerifier"))

        val transport = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/data/live/PahoVrmMqttTransport.kt",
        ).readText()
        assertTrue(transport.contains("isHttpsHostnameVerificationEnabled = true"))
        assertTrue(transport.contains("isAutomaticReconnect = false"))
        assertTrue(transport.contains("isCleanSession = true"))

        val mqttConfig = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/data/live/VrmMqttConfig.kt",
        ).readText()
        assertTrue(mqttConfig.contains("MQTT_SCHEME: String = \"ssl\""))
        assertTrue(mqttConfig.contains("MQTT_PORT: Int = 8883"))

        val apiConfig = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/data/vrm/VrmApiConfig.kt",
        ).readText()
        assertTrue(apiConfig.contains("https://vrmapi.victronenergy.com/v2/"))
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
    fun sensitiveValuesAreRedactedInToString() {
        val email = "person@example.invalid"
        val token = "secret-token-value-12345"
        val user = VrmUser(id = 1L, accessLevel = 1, email = email)
        val credentials = VrmMqttCredentials(email, ("Token $token").toCharArray())
        val resolved = ResolvedLiveConnection(
            siteId = 101L,
            host = "mqtt.example.invalid",
            portalId = "portal-abc",
            username = email,
            token = token,
        )

        for (text in listOf(
            user.toString(),
            credentials.toString(),
            resolved.toString(),
        )) {
            assertFalse(text.contains(email))
            assertFalse(text.contains(token))
        }
    }
}
