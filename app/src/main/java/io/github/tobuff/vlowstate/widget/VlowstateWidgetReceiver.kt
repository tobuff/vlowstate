// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import io.github.tobuff.vlowstate.VlowstateApplication
import io.github.tobuff.vlowstate.data.widget.SharedPreferencesWidgetAssignmentStorage

/**
 * Gemeinsame Receiver-Basis: plant die Aktualisierung beim Hinzufügen bzw.
 * bei System-Updates, entfernt die Anlagenzuordnung gelöschter Widgets und
 * bestellt die Arbeit ab, sobald kein Widget des App-Widgets mehr existiert.
 */
abstract class VlowstateWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetUpdateScheduler.schedulePeriodic(context)
        WidgetUpdateScheduler.enqueueImmediate(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        WidgetUpdateScheduler.schedulePeriodic(context)
        WidgetUpdateScheduler.enqueueImmediate(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val app = context.applicationContext as? VlowstateApplication
        for (appWidgetId in appWidgetIds) {
            if (app != null) {
                app.widgetAssignmentStorage.clearSiteId(appWidgetId)
            } else {
                SharedPreferencesWidgetAssignmentStorage(context).clearSiteId(appWidgetId)
            }
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        if (!WidgetCatalog.anyActive(context)) {
            WidgetUpdateScheduler.cancelAll(context)
        }
    }
}
