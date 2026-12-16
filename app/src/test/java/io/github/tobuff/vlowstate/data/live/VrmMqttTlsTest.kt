// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class VrmMqttTlsTest {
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
    fun bundledVenusCaMatchesDocumentedSha256AndBuildsStrictSocketFactory() {
        val caFile = projectFile("src/main/res/raw/venus_ca.crt")
        val bytes = caFile.readBytes()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = digest.joinToString("") { "%02x".format(it) }
        assertEquals(VrmMqttTls.VENUS_CA_SHA256, hex)

        val pem = caFile.readText()
        assertTrue(pem.contains("BEGIN CERTIFICATE"))
        assertNotNull(VrmMqttTls.createSocketFactory(pem))
    }

    @Test
    fun testCaBuildsSocketFactory() {
        val pem = checkNotNull(javaClass.getResource("/tls/test-ca.pem")).readText()
        assertNotNull(VrmMqttTls.createSocketFactory(pem))
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyPemIsRejected() {
        VrmMqttTls.createSocketFactory("")
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidPemIsRejected() {
        VrmMqttTls.createSocketFactory("kein zertifikat")
    }
}
