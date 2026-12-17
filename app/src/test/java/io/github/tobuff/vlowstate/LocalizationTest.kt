// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class LocalizationTest {
    private fun projectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("vlowstate-app/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Datei nicht gefunden: $relativePath (cwd=${File("").absolutePath})")
    }

    private fun resourceDocument(relativePath: String): Element {
        val doc = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(projectFile(relativePath))
        return doc.documentElement
    }

    private fun keys(root: Element): Set<String> {
        val result = mutableSetOf<String>()
        val strings = root.getElementsByTagName("string")
        for (index in 0 until strings.length) {
            val element = strings.item(index) as Element
            result.add("string:${element.getAttribute("name")}")
            assertTrue(
                "Leerer Text: ${element.getAttribute("name")}",
                element.textContent.isNotBlank(),
            )
        }
        val plurals = root.getElementsByTagName("plurals")
        for (index in 0 until plurals.length) {
            val element = plurals.item(index) as Element
            result.add("plurals:${element.getAttribute("name")}")
            val items = element.getElementsByTagName("item")
            assertTrue("Plural ohne Einträge: ${element.getAttribute("name")}", items.length >= 2)
            for (itemIndex in 0 until items.length) {
                val item = items.item(itemIndex) as Element
                assertTrue(
                    "Leerer Plural-Eintrag: ${element.getAttribute("name")}",
                    item.textContent.isNotBlank(),
                )
            }
        }
        return result
    }

    @Test
    fun germanAndEnglishContainTheSameCompleteStringKeys() {
        val german = keys(resourceDocument("src/main/res/values/strings.xml"))
        val english = keys(resourceDocument("src/main/res/values-en/strings.xml"))
        assertEquals(german, english)
        assertTrue(german.contains("string:settings_title"))
        assertTrue(german.contains("string:settings_language_title"))
        assertTrue(german.contains("string:settings_theme_title"))
        assertTrue(german.contains("string:settings_license_text"))
        assertTrue(german.contains("string:settings_privacy_text"))
        assertTrue(german.contains("plurals:widget_status_with_age"))
    }

    @Test
    fun settingsScreenUsesStringResourcesInsteadOfHardcodedText() {
        val source = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/ui/settings/SettingsScreen.kt",
        ).readText()
        assertTrue(source.contains("stringResource(R.string.settings_title)"))
        assertTrue(source.contains("stringResource(R.string.settings_license_text)"))
        assertTrue(source.contains("stringResource(R.string.settings_privacy_text)"))
        assertFalse(Regex("""Text\(\s*"""").containsMatchIn(source))
    }

    @Test
    fun widgetsUseTheStoredAppLanguage() {
        for (name in listOf("BatteryWidget.kt", "SolarWidget.kt", "EnergyOverviewWidget.kt")) {
            val source = projectFile(
                "src/main/java/io/github/tobuff/vlowstate/widget/$name",
            ).readText()
            assertTrue(name, source.contains("AppLanguageManager.localized(context)"))
        }
    }
}
