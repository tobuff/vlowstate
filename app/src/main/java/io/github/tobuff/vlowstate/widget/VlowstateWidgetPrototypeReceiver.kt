// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver

/**
 * Widget-Provider des Prototyps. Beim Hinzufügen wird die sofortige und die
 * 15-Minuten-Aktualisierung über WorkManager eingerichtet; beim Entfernen des
 * letzten Widgets werden die Arbeiten abbestellt.
 */
class VlowstateWidgetPrototypeReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = VlowstateWidgetPrototype()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetPrototypeScheduler.schedulePeriodic(context)
        WidgetPrototypeScheduler.enqueueImmediate(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        WidgetPrototypeScheduler.schedulePeriodic(context)
        WidgetPrototypeScheduler.enqueueImmediate(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetPrototypeScheduler.cancelAll(context)
    }
}
