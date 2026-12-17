// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.updateAll
import io.github.tobuff.vlowstate.data.widget.ActiveWidget
import io.github.tobuff.vlowstate.data.widget.WidgetType

/** Fasst die drei Widget-Provider für gemeinsame Aktualisierungen zusammen. */
object WidgetCatalog {
    fun activeWidgets(context: Context): List<ActiveWidget> {
        val manager = AppWidgetManager.getInstance(context)
        val active = mutableListOf<ActiveWidget>()
        val types = listOf(
            WidgetType.BATTERY to BatteryWidgetReceiver::class.java,
            WidgetType.SOLAR to SolarWidgetReceiver::class.java,
            WidgetType.ENERGY_OVERVIEW to EnergyOverviewWidgetReceiver::class.java,
        )
        for ((type, receiverClass) in types) {
            val ids = manager.getAppWidgetIds(ComponentName(context, receiverClass))
            for (id in ids) {
                active.add(ActiveWidget(type = type, appWidgetId = id))
            }
        }
        return active
    }

    fun anyActive(context: Context): Boolean = activeWidgets(context).isNotEmpty()

    suspend fun updateAll(context: Context) {
        BatteryWidget().updateAll(context)
        SolarWidget().updateAll(context)
        EnergyOverviewWidget().updateAll(context)
    }
}
