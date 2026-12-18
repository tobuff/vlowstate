// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Statische Prüfung der Release-1.0-Voraussetzungen (Roadmap-Etappe 17).
 * Ein realer Installations-/Update-Lauf auf einem Android-Gerät war in der
 * Entwicklungsumgebung nicht möglich.
 */
class ReleaseReadinessTest {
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
    fun releaseIdentityAndVersionAreFinal() {
        val build = projectText("app/build.gradle.kts")
        assertTrue(build.contains("""applicationId = "io.github.tobuff.vlowstate""""))
        assertTrue(build.contains("""versionName = "1.0.0""""))
        assertTrue(build.contains("versionCode = 1"))
        assertTrue(projectText("app/src/main/res/values/strings.xml").contains(
            """<string name="app_name">Vlowstate</string>""",
        ))
        assertTrue(projectText("README.md").contains("https://github.com/tobuff/vlowstate"))
    }

    @Test
    fun releaseBuildHasNoDebugConfigurationOrEmbeddedDependencyMetadata() {
        val build = projectText("app/build.gradle.kts")
        assertTrue(build.contains("isDebuggable = false"))
        assertTrue(build.contains("isJniDebuggable = false"))
        assertTrue(build.contains("signingConfigs.findByName(\"release\")"))
        assertTrue(build.contains("includeInApk = false"))
        assertTrue(build.contains("includeInBundle = false"))
        assertFalse(build.contains("signingConfig = signingConfigs.getByName(\"debug\")"))
        assertFalse(build.contains("debuggable = true"))
    }

    @Test
    fun appIconIsOwnAdaptiveVectorIconAndDeclaredInManifest() {
        val manifest = projectText("app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("""android:icon="@mipmap/ic_launcher""""))
        assertTrue(manifest.contains("""android:roundIcon="@mipmap/ic_launcher_round""""))
        for (path in listOf(
            "app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
            "app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml",
            "app/src/main/res/drawable/ic_launcher_foreground.xml",
            "app/src/main/res/values/colors.xml",
        )) {
            assertTrue("Icon-Datei fehlt: $path", projectFile(path).isFile)
        }
        val adaptive = projectText("app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml")
        assertTrue(adaptive.contains("adaptive-icon"))
        assertTrue(adaptive.contains("@drawable/ic_launcher_foreground"))
        assertTrue(adaptive.contains("@color/ic_launcher_background"))
    }

    @Test
    fun licenseAndPublicDocumentationAreComplete() {
        val license = projectText("LICENSE")
        assertTrue(license.contains("GNU GENERAL PUBLIC LICENSE"))
        assertTrue(license.contains("Version 3, 29 June 2007"))
        assertTrue(license.contains("TERMS AND CONDITIONS"))

        val readme = projectText("README.md")
        for (needle in listOf(
            "docs/installation.md",
            "docs/datenschutz.md",
            "docs/release-notes-1.0.0.md",
            "docs/release-signing.md",
            "GPL-3.0-or-later",
            "F-Droid",
            "Deinstallation",
        )) {
            assertTrue("README enthält nicht: $needle", readme.contains(needle))
        }

        val privacy = projectText("docs/datenschutz.md")
        for (needle in listOf(
            "VRM Access Token",
            "Android Keystore",
            "kein Tracking",
            "keine Werbung",
            "keine Analyse",
            "GPL-3.0-or-later",
        )) {
            assertTrue("Datenschutzinfo enthält nicht: $needle", privacy.contains(needle))
        }

        val installation = projectText("docs/installation.md")
        assertTrue(installation.contains("vlowstate-v1.0.0.apk"))
        assertTrue(installation.contains("F-Droid"))
        assertTrue(installation.contains("Deinstallation"))

        val notes = projectText("docs/release-notes-1.0.0.md")
        assertTrue(notes.contains("1.0.0"))
        assertTrue(notes.contains("F-Droid"))
        assertTrue(notes.contains("Deinstallation"))
        assertTrue(notes.contains("GPL-3.0-or-later"))
    }

    @Test
    fun releaseWorkflowUsesSecretsAndVerifiesSignature() {
        val workflow = projectText(".github/workflows/release.yml")
        for (needle in listOf(
            "tags:",
            "contents: write",
            "secrets.RELEASE_KEYSTORE_BASE64",
            "secrets.RELEASE_KEYSTORE_PASSWORD",
            "secrets.RELEASE_KEY_ALIAS",
            "secrets.RELEASE_KEY_PASSWORD",
            "apksigner",
            "verify --verbose --print-certs",
            "sha256sum",
            "gh release create",
            "docs/release-notes-1.0.0.md",
            "rm -f",
        )) {
            assertTrue("Release-Workflow enthält nicht: $needle", workflow.contains(needle))
        }
        assertFalse(workflow.contains("storePassword ="))
        assertFalse(workflow.contains("VLOWSTATE_KEYSTORE_PASSWORD="))
    }

    @Test
    fun signingDocumentationContainsFingerprintAndFdroidWarning() {
        val doc = projectText("docs/release-signing.md")
        assertTrue(doc.contains("88:C3:F0:5A:A9:31:7E:B3:E2:98:DE:AF:39:DB:4D:89:9B:91:B1:24:DC:26:BF:A4:5B:3B:5F:A5:86:62:C2:F3"))
        assertTrue(doc.contains("außerhalb des Git-Repositories"))
        assertTrue(doc.contains("F-Droid"))
        assertTrue(doc.contains("Deinstallation"))
        assertTrue(doc.contains("apksigner"))
        assertTrue(projectFile("scripts/build-release.sh").isFile)
    }

    @Test
    fun repositoryContainsNoSigningKeysOrPasswordFiles() {
        val root = repositoryRoot()
        val ignoredDirectories = setOf(".git", ".gradle", ".kotlin", "build")
        val forbiddenNames = listOf("keystore.properties", "release.env", "keystore-password.txt")
        val forbiddenExtensions = setOf("jks", "keystore")
        val offenders = root.walkTopDown()
            .onEnter { directory ->
                directory.name !in ignoredDirectories && directory.name != "build"
            }
            .filter { it.isFile }
            .filter { file ->
                file.name in forbiddenNames ||
                    file.extension.lowercase() in forbiddenExtensions
            }
            .map { it.relativeTo(root).path }
            .toList()
        assertTrue("Schlüssel-/Passwortdateien im Repository: $offenders", offenders.isEmpty())
    }
}
