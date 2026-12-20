// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import io.github.tobuff.vlowstate.data.energy.EnergySummary
import io.github.tobuff.vlowstate.data.energy.EnergySummaryRange
import io.github.tobuff.vlowstate.data.energy.EnergySummaryRangeStorage
import io.github.tobuff.vlowstate.data.energy.EnergySummarySource
import io.github.tobuff.vlowstate.data.live.LiveConnectionError
import io.github.tobuff.vlowstate.data.live.LiveConnectionState
import io.github.tobuff.vlowstate.data.live.LiveConnectionStatus
import io.github.tobuff.vlowstate.data.live.LiveSession
import io.github.tobuff.vlowstate.data.measurements.MeasurementLoadError
import io.github.tobuff.vlowstate.data.measurements.MeasurementLoadResult
import io.github.tobuff.vlowstate.data.measurements.MeasurementRepository
import io.github.tobuff.vlowstate.domain.model.SiteMeasurements
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

/** Verbindungszustand der Live-Sitzung, getrennt von der Wertalterung. */
enum class DashboardConnectionStatus {
    CONNECTING,
    LIVE,
    RECONNECTING,
    OFFLINE,
}

data class DashboardConnectionUi(
    val status: DashboardConnectionStatus = DashboardConnectionStatus.OFFLINE,
    val error: LiveConnectionError? = null,
)

/**
 * Reine Abbildung der Sitzungszustände auf die sichtbaren Statuswerte.
 * `AUTH_FAILED` und `UNAVAILABLE` werden zu „Offline“ mit Fehlerhinweis;
 * Wertalterung (`STALE`) bleibt davon unabhängig pro Messwert erhalten.
 */
fun mapLiveConnectionState(state: LiveConnectionState): DashboardConnectionUi = when (state.status) {
    LiveConnectionStatus.IDLE -> DashboardConnectionUi(
        status = DashboardConnectionStatus.OFFLINE,
        error = null,
    )
    LiveConnectionStatus.CONNECTING -> DashboardConnectionUi(
        status = DashboardConnectionStatus.CONNECTING,
        error = null,
    )
    LiveConnectionStatus.LIVE -> if (state.dataStalled) {
        DashboardConnectionUi(
            status = DashboardConnectionStatus.RECONNECTING,
            error = LiveConnectionError.NETWORK_UNAVAILABLE,
        )
    } else {
        DashboardConnectionUi(
            status = DashboardConnectionStatus.LIVE,
            error = null,
        )
    }
    LiveConnectionStatus.RECONNECTING -> DashboardConnectionUi(
        status = DashboardConnectionStatus.RECONNECTING,
        error = state.error,
    )
    LiveConnectionStatus.AUTH_FAILED,
    LiveConnectionStatus.UNAVAILABLE,
    -> DashboardConnectionUi(
        status = DashboardConnectionStatus.OFFLINE,
        error = state.error,
    )
}

/**
 * Von der Oberfläche beobachteter Dashboard-Zustand. Er kombiniert den
 * Repository-Stand (inklusive MQTT-Live-Updates) mit dem Verbindungsstatus,
 * ohne dass Composables selbst Netzwerk- oder Repository-Aufrufe ausführen.
 */
data class DashboardUiState(
    val siteId: Long? = null,
    val siteName: String? = null,
    val isLoading: Boolean = false,
    val current: SiteMeasurements? = null,
    val error: MeasurementLoadError? = null,
    val lastUpdatedAt: Timestamp? = null,
    val connection: DashboardConnectionUi = DashboardConnectionUi(),
    val energyRange: EnergySummaryRange = EnergySummaryRange.SINCE_MIDNIGHT,
    val energySummary: EnergySummary? = null,
)

private data class SiteMetadata(
    val siteId: Long? = null,
    val siteName: String? = null,
)

/**
 * Steuert die Dashboard-Live-Sitzung ausschließlich im Vordergrund und nur,
 * solange das Dashboard sichtbar ist.
 *
 * - Kein periodisches REST-Polling: beim Aktivieren bzw. Wiederöffnen wird
 *   genau ein REST-Snapshot angestoßen; danach aktualisieren MQTT-Updates den
 *   sichtbaren Stand über den `StateFlow` des Repositories.
 * - Der manuelle Refresh bleibt ein bewusster einmaliger REST-Abruf.
 * - Verlassen des Vordergrunds oder des Dashboards beendet die Live-Sitzung.
 */
class DashboardController(
    private val repository: MeasurementRepository,
    private val selectedSiteId: () -> Long?,
    private val resolveSiteName: suspend (Long) -> String?,
    private val liveSession: LiveSession?,
    private val energySummarySource: EnergySummarySource? = null,
    private val energyRangeStorage: EnergySummaryRangeStorage? = null,
    private val resolveSiteTimeZone: suspend (Long) -> String? = { null },
    private val onManualRefreshSuccess: suspend (Long) -> Unit = {},
    private val energyRefreshIntervalMillis: Long = EnergySummaryRefresh.INTERVAL_MILLIS,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val energySummaryRefresher = EnergySummaryRefresher(energyRefreshIntervalMillis)
    private val siteMetadata = MutableStateFlow(SiteMetadata(siteId = selectedSiteId()))
    private val energyRange = MutableStateFlow(
        runCatching { energyRangeStorage?.read() }.getOrNull()
            ?: EnergySummaryRange.SINCE_MIDNIGHT,
    )
    private val energySummary = MutableStateFlow<EnergySummary?>(null)
    private val syncMutex = Mutex()

    @Volatile
    private var foreground = false

    @Volatile
    private var dashboardVisible = false

    @Volatile
    private var activeSiteId: Long? = null

    private var snapshotJob: Job? = null
    private var nameJob: Job? = null
    private var energyJob: Job? = null
    private var energySummarySiteId: Long? = null

    val uiState: StateFlow<DashboardUiState> =
        combine(
            repository.state,
            liveSession?.state ?: MutableStateFlow(LiveConnectionState()),
            siteMetadata,
            energySummary,
            energyRange,
        ) { repositoryState, liveState, site, summary, range ->
            DashboardUiState(
                siteId = site.siteId,
                siteName = site.siteName,
                isLoading = repositoryState.isLoading,
                current = repositoryState.current,
                error = repositoryState.error,
                lastUpdatedAt = repositoryState.lastUpdatedAt,
                connection = mapLiveConnectionState(liveState),
                energyRange = range,
                energySummary = summary,
            )
        }.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = DashboardUiState(
                siteId = selectedSiteId(),
                energyRange = energyRange.value,
            ),
        )

    fun onForeground() {
        foreground = true
        requestSync()
    }

    fun onBackground() {
        foreground = false
        requestSync()
    }

    fun setDashboardVisible(visible: Boolean) {
        dashboardVisible = visible
        requestSync()
    }

    /** Meldet einen Anlagenwechsel; alte Sitzung wird getrennt, neue Anlage gestartet. */
    fun onInstallationChanged() {
        requestSync()
    }

    /** Meldet einen Tokenwechsel; alte Sitzung und alte Daten werden verworfen. */
    fun onTokenChanged() {
        scope.launch {
            syncMutex.withLock {
                activeSiteId = null
                cancelSiteJobsLocked()
                energySummarySiteId = null
                energySummary.value = null
                stopLiveSession()
                siteMetadata.value = SiteMetadata(siteId = selectedSiteId())
            }
            requestSync()
        }
    }

    /** Manueller REST-Refresh; ersetzt das frühere periodische Polling. */
    fun refresh() {
        scope.launch {
            // Fehler werden bereits über den Repository-State angezeigt.
            val result = safely { repository.refreshSelected() }
            val refreshedSiteId = (result as? MeasurementLoadResult.Success)
                ?.data
                ?.siteId
                ?.takeIf { it > 0L }
            if (refreshedSiteId != null) {
                scope.launch {
                    safely { onManualRefreshSuccess(refreshedSiteId) }
                }
            }
            syncMutex.withLock {
                val site = activeSiteId
                if (site != null && foreground && dashboardVisible) {
                    startEnergyLoadLocked(site)
                }
            }
        }
    }

    /**
     * Wechselt die kWh-Anzeige zwischen „Seit 0:00 Uhr“ und „In den letzten
     * 24h“ und speichert die zuletzt gewählte Ansicht dauerhaft.
     */
    fun toggleEnergyRange() {
        val next = energyRange.value.toggled()
        energyRange.value = next
        val storage = energyRangeStorage ?: return
        // Ein Speicherfehler darf die Anzeige nicht blockieren.
        runCatching { storage.write(next) }
    }

    private fun requestSync() {
        scope.launch {
            syncMutex.withLock {
                val target = if (foreground && dashboardVisible) {
                    selectedSiteId()?.takeIf { it > 0L }
                } else {
                    null
                }
                val previousTarget = activeSiteId
                if (target == previousTarget) return@withLock

                activeSiteId = target
                val previousSnapshot = cancelSiteJobsLocked()

                if (target == null) {
                    stopLiveSession()
                    // Im Hintergrund bleibt das zuletzt angezeigte Dashboard
                    // erhalten; erst beim Verlassen des Dashboards wird die
                    // Anlagenzuordnung geleert. Sonst würde das Entsperren zum
                    // Anlagenauswahl-Bildschirm zurückführen.
                    if (!dashboardVisible) {
                        siteMetadata.value = SiteMetadata()
                    }
                    return@withLock
                }

                if (previousTarget != null) {
                    stopLiveSession()
                }

                siteMetadata.value = SiteMetadata(siteId = target, siteName = null)
                // Sitzungsfehler werden über den LiveConnectionState angezeigt.
                safely { liveSession?.start(target) }

                snapshotJob = scope.launch {
                    previousSnapshot?.join()
                    if (activeSiteId != target) return@launch
                    // Fehler werden über den Repository-State angezeigt.
                    safely { repository.refresh(target) }
                }
                nameJob = scope.launch {
                    val name = safely {
                        resolveSiteName(target)?.takeIf { it.isNotBlank() }
                    }
                    if (activeSiteId == target) {
                        siteMetadata.update { metadata ->
                            if (metadata.siteId == target) {
                                metadata.copy(siteName = name)
                            } else {
                                metadata
                            }
                        }
                    }
                }
                startEnergyLoadLocked(target)
            }
        }
    }

    private fun startEnergyLoadLocked(siteId: Long) {
        val source = energySummarySource ?: return
        energyJob?.cancel()
        energyJob = null
        if (energySummarySiteId != siteId) {
            energySummarySiteId = siteId
            energySummary.value = null
        }
        energyJob = scope.launch {
            val zoneId = safely {
                resolveSiteTimeZone(siteId)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { zone -> runCatching { ZoneId.of(zone) }.getOrNull() }
            } ?: ZoneId.systemDefault()
            energySummaryRefresher.run {
                if (activeSiteId != siteId || !foreground || !dashboardVisible) return@run
                val summary = safely { source.load(siteId, zoneId) }
                if (activeSiteId == siteId && summary != null) {
                    energySummary.value = summary
                }
            }
        }
    }

    private suspend fun stopLiveSession() {
        // Ein Stoppfehler darf die UI nicht blockieren.
        safely { liveSession?.stop() }
    }

    private fun cancelSiteJobsLocked(): Job? {
        nameJob?.cancel()
        nameJob = null
        val previousSnapshot = snapshotJob
        previousSnapshot?.cancel()
        snapshotJob = null
        energyJob?.cancel()
        energyJob = null
        return previousSnapshot
    }

    private suspend fun <T> safely(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
