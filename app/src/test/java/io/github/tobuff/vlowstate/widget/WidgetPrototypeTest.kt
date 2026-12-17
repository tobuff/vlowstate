// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.time.ZoneOffset
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class WidgetPrototypeTest {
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
    fun updateInterval_respectsWorkManagerMinimumOfFifteenMinutes() {
        assertTrue(WidgetPrototypeFormatter.UPDATE_INTERVAL_MINUTES >= 15L)
    }

    @Test
    fun formatLastUpdated_usesShortDateAndTimeAndHandlesMissingValue() {
        val locale = Locale.GERMANY
        assertNull(WidgetPrototypeFormatter.formatLastUpdated(null, ZoneOffset.UTC, locale))
        assertNull(WidgetPrototypeFormatter.formatLastUpdated(0L, ZoneOffset.UTC, locale))
        assertEquals(
            "14.11., 22:45",
            WidgetPrototypeFormatter.formatLastUpdated(1_700_001_900_000L, ZoneOffset.UTC, locale),
        )
    }

    @Test
    fun manifest_declaresGlancePrototypeReceiverOnly() {
        val manifest = projectFile("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains(".widget.VlowstateWidgetPrototypeReceiver"))
        assertTrue(manifest.contains("android.appwidget.action.APPWIDGET_UPDATE"))
        assertTrue(manifest.contains("@xml/vlowstate_widget_prototype_info"))
    }

    @Test
    fun widgetProvider_usesWorkManagerInsteadOfClassicUpdatePeriod() {
        val doc = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(projectFile("src/main/res/xml/vlowstate_widget_prototype_info.xml"))
        val provider = doc.documentElement as Element
        assertEquals("0", provider.getAttribute("android:updatePeriodMillis"))

        val worker = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/widget/WidgetPrototypeWorker.kt",
        ).readText()
        assertTrue(worker.contains("CoroutineWorker"))
        assertTrue(worker.contains("updateAll(applicationContext)"))

        val scheduler = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/widget/WidgetPrototypeScheduler.kt",
        ).readText()
        assertTrue(scheduler.contains("enqueueUniquePeriodicWork"))
        assertTrue(scheduler.contains("enqueueUniqueWork"))
        assertTrue(scheduler.contains("PeriodicWorkRequestBuilder"))

        val widget = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/widget/VlowstateWidgetPrototype.kt",
        ).readText()
        assertTrue(widget.contains("GlanceAppWidget"))
        assertTrue(widget.contains("actionStartActivity<MainActivity>()"))
    }
}
