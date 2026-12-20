// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.tobuff.vlowstate.VlowstateApplication
import io.github.tobuff.vlowstate.data.widget.WidgetUpdatePlan
import kotlinx.coroutines.CancellationException

/**
 * Gemeinsamer WorkManager-Worker für alle drei Widgets. Er ermittelt die
 * aktiven Widgets, löst je Widget die Anlage auf (feste Zuordnung oder
 * Standardanlage) und führt pro Anlage höchstens einen Datenabruf aus.
 * `live_feed` wird nur geladen, wenn für die Anlage mindestens eine
 * Energieübersicht aktiv ist. Fehler lassen den Cache unangetastet; die
 * Widgets werden trotzdem neu gezeichnet, damit Veraltet-/Offline-Zustände
 * sichtbar aktualisiert werden. Kein Logging, keine Zugangsdatenausgabe.
 */
class WidgetUpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        try {
            val app = applicationContext as? VlowstateApplication ?: return Result.success()
            val context = applicationContext
            val active = WidgetCatalog.activeWidgets(context)
            if (active.isEmpty()) return Result.success()
            val plans = WidgetUpdatePlan.build(
                activeWidgets = active,
                assignedSiteIdOf = { widgetId -> app.widgetAssignmentStorage.readSiteId(widgetId) },
                selectedSiteId = app.installationCoordinator.selectedSiteId(),
            )
            var failed = false
            for (plan in plans) {
                try {
                    val refreshed = app.widgetDataRepository.refresh(
                        siteId = plan.siteId,
                        includeGridImport = plan.needsGridImport,
                    )
                    if (!refreshed) failed = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Cache behalten; ein Wiederholungslauf versucht es erneut.
                    failed = true
                }
            }
            WidgetCatalog.updateAll(context)
            if (failed && runAttemptCount < MAX_REFRESH_ATTEMPTS) {
                return Result.retry()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Ein Zeichenfehler darf den periodischen Lauf nicht eskalieren lassen.
        }
        return Result.success()
    }

    private companion object {
        const val MAX_REFRESH_ATTEMPTS = 3
    }
}
