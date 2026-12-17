// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import io.github.tobuff.vlowstate.VlowstateApplication
import io.github.tobuff.vlowstate.data.widget.WidgetMetricsCalculator
import io.github.tobuff.vlowstate.data.widget.WidgetValues

internal sealed interface WidgetScene {
    data object NoSite : WidgetScene
    data object Waiting : WidgetScene
    data class Ready(val values: WidgetValues, val nowMillis: Long) : WidgetScene
}

/**
 * Lädt den Anzeigezustand eines Widgets aus dem gemeinsamen Cache. Die
 * Anlagenzuordnung des Widgets hat Vorrang; ohne Zuordnung wird die aktuell
 * in der App gewählte Anlage verwendet. Es werden hier keine Netzwerkaufrufe
 * ausgeführt.
 */
internal object WidgetSceneLoader {
    fun load(
        context: Context,
        id: GlanceId,
        nowMillis: Long = System.currentTimeMillis(),
    ): WidgetScene {
        val app = context.applicationContext as? VlowstateApplication ?: return WidgetScene.Waiting
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        }.getOrDefault(AppWidgetManager.INVALID_APPWIDGET_ID)
        val assigned = runCatching {
            app.widgetAssignmentStorage.readSiteId(appWidgetId)
        }.getOrNull()
        val siteId = (assigned ?: app.installationCoordinator.selectedSiteId())
            ?.takeIf { it > 0L }
            ?: return WidgetScene.NoSite
        val cached = app.widgetDataRepository.readCached(siteId) ?: return WidgetScene.Waiting
        val values = WidgetMetricsCalculator.compute(
            snapshot = cached.snapshot,
            nowMillis = nowMillis,
            maxAgeMillis = cached.freshnessMaxAgeMillis,
        )
        return WidgetScene.Ready(values = values, nowMillis = nowMillis)
    }
}
