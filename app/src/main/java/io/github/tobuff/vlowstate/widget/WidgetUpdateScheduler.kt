// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Plant die gemeinsame Widget-Aktualisierung ausschließlich über WorkManager:
 * - ein einmaliger Lauf direkt nach dem Hinzufügen,
 * - danach ein periodischer Lauf alle 15 Minuten (Mindestintervall).
 * Ein gemeinsamer Worker aktualisiert alle drei Widget-Typen. Es gibt keinen
 * Foreground Service, keine Benachrichtigung und kein klassisches
 * `updatePeriodMillis` in den Widget-Providern.
 */
object WidgetUpdateScheduler {
    const val PERIODIC_WORK_NAME: String = "vlowstate_widgets_periodic"
    const val IMMEDIATE_WORK_NAME: String = "vlowstate_widgets_immediate"

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<WidgetUpdateWorker>(
            WidgetFormatter.UPDATE_INTERVAL_MINUTES,
            TimeUnit.MINUTES,
        )
            .setConstraints(Constraints.NONE)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun enqueueImmediate(context: Context) {
        val request = OneTimeWorkRequestBuilder<WidgetUpdateWorker>()
            .setConstraints(Constraints.NONE)
            .build()
        // REPLACE statt KEEP: Ein Lauf, der noch vor dem Binden des Widgets
        // gestartet wurde, darf den direkten Lauf nach dem Hinzufügen bzw.
        // Konfigurieren nicht verdrängen.
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun cancelAll(context: Context) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
        workManager.cancelUniqueWork(IMMEDIATE_WORK_NAME)
    }
}
