// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import io.github.tobuff.vlowstate.data.token.SharedPreferencesTokenStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Statische Prüfung der Manifest- und Backup-Regeln. Ein echter
 * Backup-/Restore-Lauf mit Android Auto Backup bzw. Geräteübertragung ist auf
 * einem Gerät durchzuführen und war in der Entwicklungsumgebung nicht möglich.
 */
class ManifestAndBackupRulesTest {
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
    fun manifest_requestsOnlyInternetAndDisablesCleartextAndBackup() {
        val manifest = projectFile("src/main/AndroidManifest.xml").readText()

        assertTrue(manifest.contains("""android:allowBackup="false""""))
        assertTrue(manifest.contains("""android:fullBackupContent="@xml/backup_rules""""))
        assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
        assertTrue(manifest.contains("""android:usesCleartextTraffic="false""""))

        val permissions = Regex("""<uses-permission\s+android:name="([^"]+)"\s*/>""")
            .findAll(manifest)
            .map { it.groupValues[1] }
            .toList()
        assertEquals(
            listOf(
                "android.permission.INTERNET",
                "android.permission.ACCESS_NETWORK_STATE",
            ),
            permissions,
        )
    }

    @Test
    fun manifest_declaresNoServiceOrForegroundServicePermission() {
        val manifest = projectFile("src/main/AndroidManifest.xml").readText()

        assertFalse(manifest.contains("<service"))
        assertFalse(manifest.contains("FOREGROUND_SERVICE"))
        assertFalse(manifest.contains("POST_NOTIFICATIONS"))
        assertFalse(manifest.contains("WAKE_LOCK"))
    }

    @Test
    fun legacyBackupRules_excludeTokenPreferencesFile() {
        val doc = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(projectFile("src/main/res/xml/backup_rules.xml"))
        val excludes = doc.getElementsByTagName("exclude")
        assertEquals(1, excludes.length)
        val exclude = excludes.item(0) as Element
        assertEquals("sharedpref", exclude.getAttribute("domain"))
        assertEquals(SharedPreferencesTokenStorage.PREFS_FILE_NAME, exclude.getAttribute("path"))
    }

    @Test
    fun dataExtractionRules_excludeTokenPreferencesFromCloudBackupAndDeviceTransfer() {
        val doc = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(projectFile("src/main/res/xml/data_extraction_rules.xml"))

        for (sectionName in listOf("cloud-backup", "device-transfer")) {
            val sections = doc.getElementsByTagName(sectionName)
            assertEquals("Abschnitt $sectionName", 1, sections.length)
            val excludes = (sections.item(0) as Element).getElementsByTagName("exclude")
            assertEquals("Ausschlüsse in $sectionName", 1, excludes.length)
            val exclude = excludes.item(0) as Element
            assertEquals("sharedpref", exclude.getAttribute("domain"))
            assertEquals(
                SharedPreferencesTokenStorage.PREFS_FILE_NAME,
                exclude.getAttribute("path"),
            )
        }
    }
}
