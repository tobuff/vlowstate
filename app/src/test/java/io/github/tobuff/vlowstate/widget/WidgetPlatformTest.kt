// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class WidgetPlatformTest {
    private fun projectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("vlowstate-app/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Datei nicht gefunden: $relativePath (cwd=${File("").absolutePath})")
    }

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
    fun manifest_declaresThreeWidgetsConfigActivityAndNoPrototype() {
        val manifest = projectFile("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains(".widget.BatteryWidgetReceiver"))
        assertTrue(manifest.contains(".widget.SolarWidgetReceiver"))
        assertTrue(manifest.contains(".widget.EnergyOverviewWidgetReceiver"))
        assertTrue(manifest.contains(".widget.WidgetConfigActivity"))
        assertTrue(manifest.contains("android.appwidget.action.APPWIDGET_CONFIGURE"))
        assertTrue(manifest.contains("@xml/vlowstate_widget_battery_info"))
        assertTrue(manifest.contains("@xml/vlowstate_widget_solar_info"))
        assertTrue(manifest.contains("@xml/vlowstate_widget_energy_overview_info"))
        assertFalse(manifest.contains("WidgetPrototype"))
        assertFalse(manifest.contains("widget_prototype"))
    }

    @Test
    fun providerInfo_usesWorkManagerAndConfigurationActivityInsteadOfClassicUpdatePeriod() {
        val expectedSizes = mapOf(
            "vlowstate_widget_battery_info.xml" to Triple("110dp", "2", "2"),
            "vlowstate_widget_solar_info.xml" to Triple("110dp", "2", "2"),
            "vlowstate_widget_energy_overview_info.xml" to Triple("180dp", "3", "2"),
        )
        for ((name, expected) in expectedSizes) {
            val doc = DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(projectFile("src/main/res/xml/$name"))
            val provider = doc.documentElement as Element
            assertEquals(name, "0", provider.getAttribute("android:updatePeriodMillis"))
            assertEquals(
                name,
                "io.github.tobuff.vlowstate.widget.WidgetConfigActivity",
                provider.getAttribute("android:configure"),
            )
            assertEquals(
                name,
                "@layout/glance_default_loading_layout",
                provider.getAttribute("android:initialLayout"),
            )
            assertTrue(name, provider.getAttribute("android:description").isNotBlank())
            assertEquals(name, expected.first, provider.getAttribute("android:minWidth"))
            assertEquals(name, "110dp", provider.getAttribute("android:minHeight"))
            assertEquals(name, expected.second, provider.getAttribute("android:targetCellWidth"))
            assertEquals(name, expected.third, provider.getAttribute("android:targetCellHeight"))
            assertEquals(name, "none", provider.getAttribute("android:resizeMode"))
        }
    }

    @Test
    fun sharedWorkerSchedulesFifteenMinutesAndUpdatesAllWidgetsWithoutForegroundService() {
        val worker = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/widget/WidgetUpdateWorker.kt",
        ).readText()
        assertTrue(worker.contains("CoroutineWorker"))
        assertTrue(worker.contains("WidgetUpdatePlan.build"))
        assertTrue(worker.contains("widgetDataRepository.refresh"))
        assertTrue(worker.contains("WidgetCatalog.updateAll(context)"))
        assertTrue(worker.contains("Result.retry()"))

        val scheduler = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/widget/WidgetUpdateScheduler.kt",
        ).readText()
        assertTrue(scheduler.contains("WidgetFormatter.UPDATE_INTERVAL_MINUTES"))
        assertTrue(scheduler.contains("PeriodicWorkRequestBuilder"))
        assertTrue(scheduler.contains("enqueueUniquePeriodicWork"))
        assertTrue(scheduler.contains("enqueueUniqueWork"))
        assertTrue(scheduler.contains("ExistingWorkPolicy.REPLACE"))
        assertFalse(scheduler.contains("setForeground"))
        assertFalse(scheduler.contains("setExpedited"))

        val catalog = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/widget/WidgetCatalog.kt",
        ).readText()
        assertTrue(catalog.contains("BatteryWidget().updateAll(context)"))
        assertTrue(catalog.contains("SolarWidget().updateAll(context)"))
        assertTrue(catalog.contains("EnergyOverviewWidget().updateAll(context)"))
    }

    @Test
    fun widgetsOpenAppAndKeepNetworkCallsOutOfCompose() {
        val content = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/widget/WidgetContent.kt",
        ).readText()
        assertTrue(content.contains("actionStartActivity<MainActivity>()"))

        for (name in listOf("BatteryWidget.kt", "SolarWidget.kt", "EnergyOverviewWidget.kt")) {
            val source = projectFile(
                "src/main/java/io/github/tobuff/vlowstate/widget/$name",
            ).readText()
            assertTrue(name, source.contains("GlanceAppWidget"))
            assertTrue(name, source.contains("provideContent"))
            assertTrue(name, source.contains("WidgetSceneLoader.load"))
            assertFalse(name, source.contains("VrmApiClient"))
            assertFalse(name, source.contains("http"))
        }
    }

    @Test
    fun widgetConfigAndRepositoryStayFreeOfWriteOperationsAndLogging() {
        val widgetDir = projectDirectory("src/main/java/io/github/tobuff/vlowstate/widget")
        val widgetFiles = widgetDir.listFiles { file -> file.isFile && file.extension == "kt" }
            ?.toList()
            .orEmpty()
        assertTrue(widgetFiles.isNotEmpty())
        val dataWidgetDir = projectDirectory("src/main/java/io/github/tobuff/vlowstate/data/widget")
        val dataWidgetFiles = dataWidgetDir.listFiles { file -> file.isFile && file.extension == "kt" }
            ?.toList()
            .orEmpty()
        assertTrue(dataWidgetFiles.isNotEmpty())

        for (file in widgetFiles + dataWidgetFiles) {
            val source = file.readText()
            assertFalse("${file.name}: Logging", source.contains("Log."))
            assertFalse("${file.name}: println", source.contains("println("))
            assertFalse("${file.name}: publish", source.contains(".publish("))
            assertFalse("${file.name}: W/-Topic", source.contains("\"W/"))
        }

        val repository = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/data/widget/WidgetMetrics.kt",
        ).readText()
        assertTrue(repository.contains("MeasurementCacheCodec.encode"))
        assertTrue(repository.contains("VrmStatsType.VENUS"))
        assertTrue(repository.contains("VrmStatsType.LIVE_FEED"))
        assertTrue(repository.contains("DataPoint.GRID_IMPORT_ENERGY"))

        val config = projectFile(
            "src/main/java/io/github/tobuff/vlowstate/widget/WidgetConfigActivity.kt",
        ).readText()
        assertTrue(config.contains("widgetAssignmentStorage.writeSiteId"))
        assertTrue(config.contains("loadInstallations"))
    }

    @Test
    fun prototypeStringsAndResourcesAreRemoved() {
        val strings = projectFile("src/main/res/values/strings.xml").readText()
        assertFalse(strings.contains("widget_prototype"))
        assertTrue(strings.contains("widget_mode_last"))
        assertTrue(strings.contains("widget_status_stale"))
        assertTrue(strings.contains("widget_energy_row_grid_import"))
        assertFalse(projectDirectory("src/main/res/xml").walkTopDown()
            .any { it.isFile && it.name.contains("prototype") })
    }
}
