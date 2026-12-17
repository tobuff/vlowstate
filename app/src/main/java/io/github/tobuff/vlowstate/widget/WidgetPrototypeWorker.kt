// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/**
 * Aktualisiert den Zustand des Widget-Prototyps und stößt die
 * Glance-Aktualisierung an. Liest keine VRM-Daten und verwendet keine
 * Zugangsdaten; die echten Widget-Daten folgen in Etappe 12.
 */
class WidgetPrototypeWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = try {
        val stored = WidgetPrototypeStorage(applicationContext)
            .writeLastUpdatedAt(System.currentTimeMillis())
        if (!stored) {
            Result.failure()
        } else {
            VlowstateWidgetPrototype().updateAll(applicationContext)
            Result.success()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure()
    }
}
