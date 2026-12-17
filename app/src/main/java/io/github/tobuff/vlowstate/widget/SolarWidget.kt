// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.provideContent
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.domain.model.DataPoint
import java.time.ZoneId
import java.util.Locale

/** Solar-Widget: 15-Minuten-Mittel der PV-Leistung. */
class SolarWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val title = context.getString(R.string.widget_solar_title)
        val zoneId = ZoneId.systemDefault()
        val locale = Locale.getDefault()
        val text = when (val scene = WidgetSceneLoader.load(context, id)) {
            WidgetScene.NoSite -> WidgetTextMapper.noSite(context, title)
            WidgetScene.Waiting -> WidgetTextMapper.waiting(context, title)
            is WidgetScene.Ready -> WidgetTextMapper.single(
                context = context,
                title = title,
                metric = scene.values.solarPower,
                dataPoint = DataPoint.PV_POWER,
                nowMillis = scene.nowMillis,
                zoneId = zoneId,
                locale = locale,
            )
        }
        provideContent {
            SingleWidgetContent(text = text, accent = SolarWidgetAccent)
        }
    }
}

class SolarWidgetReceiver : VlowstateWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SolarWidget()
}
