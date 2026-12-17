// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Statische Sicherheits- und Datenschutzprüfung (Roadmap-Etappe 14).
 * Netzverkehr auf einem Gerät und das zusammengeführte Manifest werden
 * zusätzlich manuell geprüft und in docs/sicherheits-datenschutz-pruefung.md
 * dokumentiert.
 */
class SecurityAuditTest {
    private fun repositoryRoot(): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            if (File(directory, "app/src/main/AndroidManifest.xml").isFile) {
                return directory
            }
            directory = directory.parentFile
        }
        error("Projektwurzel nicht gefunden (cwd=${File("").absolutePath})")
    }

    private fun projectFile(relativePath: String): File {
        val file = File(repositoryRoot(), relativePath)
        require(file.isFile) { "Datei nicht gefunden: $relativePath" }
        return file
    }

    private fun projectDirectory(relativePath: String): File {
        val directory = File(repositoryRoot(), relativePath)
        require(directory.isDirectory) { "Verzeichnis nicht gefunden: $relativePath" }
        return directory
    }

    @Test
    fun productionSourcesUseOnlyDocumentedHttpsHosts() {
        val allowedHosts = setOf(
            "vrmapi.victronenergy.com",
            "vrm.victronenergy.com",
            "www.gnu.org",
        )
        val urlPattern = Regex("""https?://[^\s"'<>)]+""")
        val foundHosts = mutableSetOf<String>()
        val files = projectDirectory("app/src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()
        assertTrue(files.isNotEmpty())
        for (file in files) {
            val source = file.readText()
            assertFalse("${file.name}: http://", source.contains("http://"))
            for (url in urlPattern.findAll(source).map { it.value }.toList()) {
                val host = url.removePrefix("https://").substringBefore('/')
                foundHosts.add(host)
                assertTrue("${file.name}: unerwarteter Host $host", host in allowedHosts)
            }
        }
        assertTrue(foundHosts.contains("vrmapi.victronenergy.com"))
        assertTrue(foundHosts.contains("vrm.victronenergy.com"))
        assertTrue(foundHosts.contains("www.gnu.org"))
    }

    @Test
    fun productionSourcesContainNoWebViewOrTrackingSdkReferences() {
        val forbidden = listOf(
            "WebView",
            "loadUrl",
            "FirebaseAnalytics",
            "Crashlytics",
            "Sentry",
            "Mixpanel",
            "Appsflyer",
            "Amplitude",
            "Matomo",
            "Adjust",
        )
        val files = projectDirectory("app/src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()
        for (file in files) {
            val source = file.readText()
            for (needle in forbidden) {
                assertFalse("${file.name}: $needle", source.contains(needle))
            }
        }
    }

    @Test
    fun buildConfigurationDeclaresNoTrackingOrGooglePlaySdk() {
        val configuration = listOf(
            "build.gradle.kts",
            "app/build.gradle.kts",
            "gradle/libs.versions.toml",
        ).joinToString("\n") { projectFile(it).readText().lowercase() }
        val forbidden = listOf(
            "play-services",
            "com.google.android.gms",
            "firebase",
            "crashlytics",
            "sentry",
            "appsflyer",
            "amplitude",
            "mixpanel",
            "matomo",
            "adjust",
            "segment",
            "analytics",
            "telemetry",
            "tracking",
        )
        for (needle in forbidden) {
            assertFalse("Build-Konfiguration enthält $needle", configuration.contains(needle))
        }
        assertTrue(configuration.contains("org.eclipse.paho"))
    }

    @Test
    fun securityAuditDocumentationIsPresentAndComplete() {
        val document = projectFile("docs/sicherheits-datenschutz-pruefung.md").readText()
        val requiredSections = listOf(
            "Berechtigungen",
            "Netzwerkverkehr",
            "Logs und Token",
            "Backup-Regeln",
            "Abhängigkeiten und Lizenzen",
            "Tracking und Google Play",
            "Offene Punkte",
        )
        for (section in requiredSections) {
            assertTrue("Abschnitt fehlt: $section", document.contains(section))
        }
        for (entry in listOf(
            "org.eclipse.paho",
            "EPL-2.0",
            "Apache-2.0",
            "vrmapi.victronenergy.com",
            "venus_ca.crt",
            "FOREGROUND_SERVICE",
        )) {
            assertTrue("Eintrag fehlt: $entry", document.contains(entry))
        }
    }
}
