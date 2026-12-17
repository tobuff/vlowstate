// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.github.tobuff.vlowstate.MainActivity

private val CardColor = Color(0xFF1F3A4D)
private val PrimaryText = Color.White
private val SecondaryText = Color(0xFFB8D4E3)
private val StaleText = Color(0xFFFFB74D)

internal val BatteryWidgetAccent = Color(0xFF56A76B)
internal val SolarWidgetAccent = Color(0xFFE3A23B)
internal val EnergyWidgetAccent = Color(0xFF64B5F6)

private fun widgetCardModifier(): GlanceModifier = GlanceModifier
    .fillMaxSize()
    .background(ColorProvider(CardColor))
    .cornerRadius(16.dp)
    .padding(10.dp)
    .clickable(actionStartActivity<MainActivity>())

@Composable
internal fun SingleWidgetContent(
    text: SingleWidgetText,
    accent: Color,
) {
    Column(
        modifier = widgetCardModifier(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text.title,
            style = TextStyle(
                color = ColorProvider(accent),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
        Text(
            text = text.value,
            modifier = GlanceModifier.padding(top = 2.dp),
            style = TextStyle(
                color = ColorProvider(PrimaryText),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
        Text(
            text = text.detail,
            modifier = GlanceModifier.padding(top = 2.dp),
            style = TextStyle(
                color = ColorProvider(SecondaryText),
                fontSize = 11.sp,
            ),
            maxLines = 2,
        )
        if (text.status.isNotBlank()) {
            Text(
                text = text.status,
                modifier = GlanceModifier.padding(top = 2.dp),
                style = TextStyle(
                    color = ColorProvider(if (text.isStale) StaleText else SecondaryText),
                    fontSize = 10.sp,
                    fontWeight = if (text.isStale) FontWeight.Bold else FontWeight.Normal,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun EnergyOverviewWidgetContent(
    text: EnergyOverviewText,
    accent: Color,
) {
    Column(
        modifier = widgetCardModifier(),
        horizontalAlignment = Alignment.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text.title,
            style = TextStyle(
                color = ColorProvider(accent),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
        text.rows.forEach { row ->
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = row.label,
                    modifier = GlanceModifier.defaultWeight(),
                    style = TextStyle(
                        color = ColorProvider(SecondaryText),
                        fontSize = 10.sp,
                    ),
                    maxLines = 1,
                )
                Text(
                    text = row.value,
                    style = TextStyle(
                        color = ColorProvider(PrimaryText),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }
        }
        Text(
            text = text.detail,
            modifier = GlanceModifier.padding(top = 2.dp),
            style = TextStyle(
                color = ColorProvider(SecondaryText),
                fontSize = 10.sp,
            ),
            maxLines = 2,
        )
        if (text.status.isNotBlank()) {
            Text(
                text = text.status,
                modifier = GlanceModifier.padding(top = 2.dp),
                style = TextStyle(
                    color = ColorProvider(if (text.isStale) StaleText else SecondaryText),
                    fontSize = 10.sp,
                    fontWeight = if (text.isStale) FontWeight.Bold else FontWeight.Normal,
                ),
                maxLines = 1,
            )
        }
    }
}
