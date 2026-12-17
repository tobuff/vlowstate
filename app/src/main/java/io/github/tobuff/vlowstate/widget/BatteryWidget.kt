// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.provideContent
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.data.settings.AppLanguageManager
import io.github.tobuff.vlowstate.domain.model.DataPoint
import java.time.ZoneId
import java.util.Locale

/** Batterie-Widget: 15-Minuten-Mittel des Ladezustands (SoC). */
class BatteryWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val localized = AppLanguageManager.localized(context)
        val title = localized.getString(R.string.widget_battery_title)
        val zoneId = ZoneId.systemDefault()
        val locale = localized.resources.configuration.locales[0] ?: Locale.getDefault()
        val text = when (val scene = WidgetSceneLoader.load(context, id)) {
            WidgetScene.NoSite -> WidgetTextMapper.noSite(localized, title)
            WidgetScene.Waiting -> WidgetTextMapper.waiting(localized, title)
            is WidgetScene.Ready -> WidgetTextMapper.single(
                context = localized,
                title = title,
                metric = scene.values.batterySoc,
                dataPoint = DataPoint.BATTERY_SOC,
                nowMillis = scene.nowMillis,
                zoneId = zoneId,
                locale = locale,
            )
        }
        provideContent {
            SingleWidgetContent(text = text, accent = BatteryWidgetAccent)
        }
    }
}

class BatteryWidgetReceiver : VlowstateWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BatteryWidget()
}
