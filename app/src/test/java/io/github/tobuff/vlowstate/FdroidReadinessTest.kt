// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Statische Prüfung der F-Droid-Vorbereitung (Roadmap-Etappe 18).
 * Ein echter Lauf von fdroidserver, ein unabhängiger Nachbau auf dem
 * F-Droid-Buildserver und die tatsächliche Einreichung sind damit nicht
 * ersetzt; sie sind in docs/etappe-18-f-droid-vorbereitung.md dokumentiert.
 */
class FdroidReadinessTest {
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

    private fun projectText(relativePath: String): String = projectFile(relativePath).readText()

    @Test
    fun fastlaneMetadataIsCompleteAndWithinFdroidLimits() {
        for (locale in listOf("en-US", "de-DE")) {
            val base = "fastlane/metadata/android/$locale"
            val title = projectText("$base/title.txt").trim()
            val short = projectText("$base/short_description.txt").trim()
            val full = projectText("$base/full_description.txt").trim()
            val changelog = projectText("$base/changelogs/1.txt").trim()

            assertTrue("$locale: Titel leer", title.isNotEmpty())
            assertTrue("$locale: Titel zu lang (${title.length})", title.length <= 50)
            assertTrue("$locale: Kurzbeschreibung leer", short.isNotEmpty())
            assertTrue("$locale: Kurzbeschreibung zu lang (${short.length})", short.length <= 80)
            assertFalse("$locale: Kurzbeschreibung mit Schlusspunkt", short.endsWith("."))
            assertTrue("$locale: Langtext leer", full.isNotEmpty())
            assertTrue("$locale: Langtext zu lang (${full.length})", full.length <= 4_000)
            assertTrue("$locale: Changelog leer", changelog.isNotEmpty())
            assertTrue("$locale: Changelog zu lang (${changelog.length})", changelog.length <= 500)
            assertTrue("$locale: Nur-Lese fehlt", full.contains("read-only", ignoreCase = true) || full.contains("lesend", ignoreCase = true))
            assertTrue("$locale: Widgets fehlen", full.contains("widget", ignoreCase = true))
            assertTrue("$locale: GPL fehlt", full.contains("GPL-3.0-or-later"))
            assertTrue("$locale: Unabhängigkeit fehlt", full.contains("Victron Energy"))
        }
        assertEquals("Vlowstate", projectText("fastlane/metadata/android/en-US/title.txt").trim())
    }

    @Test
    fun buildRecipeTemplateMatchesReleaseAndSigningKey() {
        val recipe = projectText("f-droid/io.github.tobuff.vlowstate.yml")
        for (needle in listOf(
            "License: GPL-3.0-or-later",
            "SourceCode: https://github.com/tobuff/vlowstate",
            "IssueTracker: https://github.com/tobuff/vlowstate/issues",
            "RepoType: git",
            "Repo: https://github.com/tobuff/vlowstate.git",
            "Binaries: https://github.com/tobuff/vlowstate/releases/download/v%v/vlowstate-v%v.apk",
            "versionName: 1.0.0",
            "versionCode: 1",
            "commit: v1.0.0",
            "gradle:",
            "- yes",
            "AllowedAPKSigningKeys: 88c3f05aa9317eb3e298deaf39db4d899b91b124dc26bfa45b3b5fa58662c2f3",
            "AutoUpdateMode: Version",
            "UpdateCheckMode: Tags",
            "CurrentVersion: 1.0.0",
            "CurrentVersionCode: 1",
            "16. Juni 2027",
            "docs/etappe-18-f-droid-vorbereitung.md",
        )) {
            assertTrue("Rezept enthält nicht: $needle", recipe.contains(needle))
        }
        assertTrue(recipe.length <= 4_000)
        assertFalse(recipe.contains("storePassword"))
        assertFalse(recipe.contains("keyPassword"))
    }

    @Test
    fun releaseBuildUsesFdroidCompatibleSigningToolsAndDeterministicSettings() {
        val build = projectText("app/build.gradle.kts")
        assertTrue(build.contains("""buildToolsVersion = "34.0.0""""))
        assertTrue(build.contains("vcsInfo {"))
        assertTrue(build.contains("include = false"))

        val releaseScript = projectText("scripts/build-release.sh")
        assertTrue(releaseScript.contains("build-tools/34.0.0"))
        assertFalse(releaseScript.contains("build-tools/35.0.0"))

        val releaseWorkflow = projectText(".github/workflows/release.yml")
        assertTrue(releaseWorkflow.contains("\"build-tools;34.0.0\""))
        assertTrue(releaseWorkflow.contains("build-tools/34.0.0/apksigner"))
        assertFalse(releaseWorkflow.contains("35.0.0"))

        val ciWorkflow = projectText(".github/workflows/ci.yml")
        assertTrue(ciWorkflow.contains("\"build-tools;34.0.0\""))
        assertFalse(ciWorkflow.contains("35.0.0"))

        val verifyScript = projectFile("scripts/verify-reproducible-build.sh")
        assertTrue(verifyScript.isFile)
        assertTrue(verifyScript.canExecute())
        val verifyText = verifyScript.readText()
        assertTrue(verifyText.contains("SOURCE_DATE_EPOCH"))
        assertTrue(verifyText.contains("sha256sum"))
        assertTrue(verifyText.contains("--exclude='./.git'"))
    }

    @Test
    fun fdroidDocumentationRecordsPolicyAuditAndRemainingSteps() {
        val stageDoc = projectText("docs/etappe-18-f-droid-vorbereitung.md")
        for (needle in listOf(
            "Inclusion Policy",
            "18. Dezember 2026",
            "16. Dezember 2026",
            "16. Juni 2027",
            "sechs Monate",
            "GPL-3.0-or-later",
            "AllowedAPKSigningKeys",
            "apksigcopier",
            "Build-Tools 34.0.0",
            "88:C3:F0:5A:A9:31:7E:B3:E2:98:DE:AF:39:DB:4D:89:9B:91:B1:24:DC:26:BF:A4:5B:3B:5F:A5:86:62:C2:F3",
            "Paho",
            "EPL-2.0",
            "Apache-2.0",
            "MIT",
            "venus_ca.crt",
            "kein Gerät",
            "nicht gepusht",
        )) {
            assertTrue("Etappenbericht enthält nicht: $needle", stageDoc.contains(needle))
        }

        val submissionDoc = projectText("docs/f-droid-einreichung.md")
        for (needle in listOf(
            "fdroid rewritemeta",
            "fdroid lint",
            "fdroid build",
            "16. Juni 2027",
            "GPL-3.0-or-later",
            "AllowedAPKSigningKeys",
            "vlowstate-v1.0.0.apk",
            "nichts gepusht",
        )) {
            assertTrue("Einreichungsunterlage enthält nicht: $needle", submissionDoc.contains(needle))
        }

        val readme = projectText("README.md")
        assertTrue(readme.contains("docs/etappe-18-f-droid-vorbereitung.md"))
        assertTrue(readme.contains("docs/f-droid-einreichung.md"))
        assertTrue(readme.contains("16. Juni 2027"))
        assertTrue(readme.contains("verify-reproducible-build.sh"))
    }
}
