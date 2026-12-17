// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.github.tobuff.vlowstate.MainActivity
import io.github.tobuff.vlowstate.R
import java.time.ZoneId
import java.util.Locale

/**
 * Minimales Testwidget der Etappe 11. Es zeigt den letzten erfolgreichen
 * WorkManager-Lauf und öffnet beim Tippen die App. Die drei produktiven
 * Widgets (Battery, Solar, Energy Overview) folgen in Etappe 12.
 */
class VlowstateWidgetPrototype : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val lastUpdated = WidgetPrototypeStorage(context).readLastUpdatedAt()
        val title = context.getString(R.string.widget_prototype_title)
        val subtitle = context.getString(R.string.widget_prototype_subtitle)
        val updatedLabel = WidgetPrototypeFormatter.formatLastUpdated(
            epochMillis = lastUpdated,
            zoneId = ZoneId.systemDefault(),
            locale = Locale.getDefault(),
        )?.let { time ->
            context.getString(R.string.widget_prototype_updated, time)
        } ?: context.getString(R.string.widget_prototype_waiting)

        provideContent {
            WidgetPrototypeContent(
                title = title,
                subtitle = subtitle,
                updatedLabel = updatedLabel,
            )
        }
    }
}

@Composable
private fun WidgetPrototypeContent(
    title: String,
    subtitle: String,
    updatedLabel: String,
) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(Color(0xFF1F3A4D)))
            .cornerRadius(16.dp)
            .padding(12.dp)
            .clickable(actionStartActivity<MainActivity>()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = TextStyle(
                color = ColorProvider(Color.White),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
        Text(
            text = subtitle,
            style = TextStyle(
                color = ColorProvider(Color(0xFFB8D4E3)),
                fontSize = 12.sp,
            ),
            maxLines = 1,
        )
        Text(
            text = updatedLabel,
            style = TextStyle(
                color = ColorProvider(Color(0xFFE3A23B)),
                fontSize = 11.sp,
            ),
            maxLines = 1,
        )
    }
}
