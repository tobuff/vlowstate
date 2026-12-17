// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.provideContent
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.data.settings.AppLanguageManager
import java.time.ZoneId
import java.util.Locale

/** Energieübersicht: Solar, Verbrauch und Netzbezug aus 15-Minuten-Werten. */
class EnergyOverviewWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val localized = AppLanguageManager.localized(context)
        val title = localized.getString(R.string.widget_energy_title)
        val zoneId = ZoneId.systemDefault()
        val locale = localized.resources.configuration.locales[0] ?: Locale.getDefault()
        val content: OverviewContent = when (val scene = WidgetSceneLoader.load(context, id)) {
            WidgetScene.NoSite -> OverviewContent.Placeholder(WidgetTextMapper.noSite(localized, title))
            WidgetScene.Waiting -> OverviewContent.Placeholder(WidgetTextMapper.waiting(localized, title))
            is WidgetScene.Ready -> OverviewContent.Overview(
                WidgetTextMapper.energyOverview(
                    context = localized,
                    values = scene.values,
                    nowMillis = scene.nowMillis,
                    zoneId = zoneId,
                    locale = locale,
                ),
            )
        }
        provideContent {
            when (content) {
                is OverviewContent.Placeholder -> SingleWidgetContent(
                    text = content.text,
                    accent = EnergyWidgetAccent,
                )
                is OverviewContent.Overview -> EnergyOverviewWidgetContent(
                    text = content.text,
                    accent = EnergyWidgetAccent,
                )
            }
        }
    }

    private sealed interface OverviewContent {
        data class Placeholder(val text: SingleWidgetText) : OverviewContent
        data class Overview(val text: EnergyOverviewText) : OverviewContent
    }
}

class EnergyOverviewWidgetReceiver : VlowstateWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = EnergyOverviewWidget()
}
