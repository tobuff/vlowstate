// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import io.github.tobuff.vlowstate.data.vrm.VrmUser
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

        for (file in files) {
            val source = file.readText()
            assertFalse("${file.name}: android.util.Log", source.contains("android.util.Log"))
            assertFalse("${file.name}: Log.", source.contains("Log."))
            assertFalse("${file.name}: println", source.contains("println("))
            assertFalse("${file.name}: printStackTrace", source.contains("printStackTrace"))
            assertFalse("${file.name}: System.out", source.contains("System.out"))
            assertFalse("${file.name}: System.err", source.contains("System.err"))
            assertFalse("${file.name}: Timber", source.contains("Timber"))
            assertFalse("${file.name}: publish-Aufruf", source.contains(".publish("))
        }
    }

    @Test
    fun publicApiExposesNoWriteOrKeepAliveOperations() {
        val transportNames = VrmMqttTransport::class.java.methods.map { it.name.lowercase() }
        assertTrue(transportNames.none { it.contains("publish") })
        assertTrue(transportNames.none { it.contains("keepalive") })
        assertTrue(transportNames.none { it.contains("write") })

        val coordinatorNames = ForegroundLiveCoordinator::class.java.methods
            .map { it.name.lowercase() }
        assertTrue(coordinatorNames.none { it.contains("publish") })
        assertTrue(coordinatorNames.none { it.contains("keepalive") })
        assertTrue(coordinatorNames.none { it.contains("send") })

        val pahoNames = PahoVrmMqttTransport::class.java.declaredMethods
            .map { it.name.lowercase() }
        assertTrue(pahoNames.none { it.contains("publish") })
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
