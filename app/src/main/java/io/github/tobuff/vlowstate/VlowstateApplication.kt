// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import android.app.Application
import android.content.Context
import io.github.tobuff.vlowstate.data.energy.EnergySummaryRangeStorage
import io.github.tobuff.vlowstate.data.energy.EnergySummarySource
import io.github.tobuff.vlowstate.data.energy.SharedPreferencesEnergySummaryRangeStorage
import io.github.tobuff.vlowstate.data.energy.VrmEnergySummaryRepository
import io.github.tobuff.vlowstate.data.installations.InstallationCoordinator
import io.github.tobuff.vlowstate.data.installations.InstallationSelectionStorage
import io.github.tobuff.vlowstate.data.installations.SharedPreferencesInstallationSelectionStorage
import io.github.tobuff.vlowstate.data.live.AndroidNetworkMonitor
import io.github.tobuff.vlowstate.data.live.ForegroundLiveCoordinator
import io.github.tobuff.vlowstate.data.live.LiveSnapshotRefresher
import io.github.tobuff.vlowstate.data.live.PahoVrmMqttTransport
import io.github.tobuff.vlowstate.data.live.VrmMqttConfig
import io.github.tobuff.vlowstate.data.live.VrmMqttTls
import io.github.tobuff.vlowstate.data.live.VrmRestLiveConnectionResolver
import io.github.tobuff.vlowstate.data.measurements.MeasurementLoadResult
import io.github.tobuff.vlowstate.data.measurements.MeasurementRepository
import io.github.tobuff.vlowstate.data.measurements.SharedPreferencesMeasurementCacheStorage
import io.github.tobuff.vlowstate.data.settings.AppLanguageManager
import io.github.tobuff.vlowstate.data.settings.AppSettingsRepository
import io.github.tobuff.vlowstate.data.settings.SharedPreferencesAppSettingsStorage
import io.github.tobuff.vlowstate.data.token.KeystoreTokenCipher
import io.github.tobuff.vlowstate.data.token.SharedPreferencesTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.token.TokenSetupCoordinator
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.data.widget.SharedPreferencesWidgetAssignmentStorage
import io.github.tobuff.vlowstate.data.widget.WidgetAssignmentStorage
import io.github.tobuff.vlowstate.data.widget.WidgetDataRepository
import io.github.tobuff.vlowstate.data.widget.WidgetType
import io.github.tobuff.vlowstate.ui.dashboard.DashboardController
import io.github.tobuff.vlowstate.widget.WidgetCatalog

/**
 * App-weite gemeinsame Instanzen für Oberfläche, Widgets und Hintergrundarbeit.
 * Der Token bleibt ausschließlich im verschlüsselten TokenRepository; das
 * MeasurementRepository ist die gemeinsame Datenquelle für Messwerte.
 */
class VlowstateApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguageManager.wrapContext(base))
    }

    val settingsRepository: AppSettingsRepository by lazy {
        AppSettingsRepository(SharedPreferencesAppSettingsStorage(applicationContext))
    }

    private val tokenRepository: TokenRepository by lazy {
        TokenRepository(
            cipher = KeystoreTokenCipher(),
            storage = SharedPreferencesTokenStorage(applicationContext),
        )
    }

    private val selectionStorage: InstallationSelectionStorage by lazy {
        SharedPreferencesInstallationSelectionStorage(applicationContext)
    }

    private val energyRangeStorage: EnergySummaryRangeStorage by lazy {
        SharedPreferencesEnergySummaryRangeStorage(applicationContext)
    }

    // Ein gemeinsamer HTTP-Client für alle lesenden VRM-Aufrufe vermeidet
    // unnötige Thread- und Verbindungspools pro Anfrage.
    private val vrmHttpClient by lazy { VrmApiClient.defaultHttpClient() }

    private val vrmApiClientFactory: (String) -> VrmApiClient = { token ->
        VrmApiClient(token = token, httpClient = vrmHttpClient)
    }

    private val energySummaryRepository: EnergySummarySource by lazy {
        VrmEnergySummaryRepository(
            tokenRepository = tokenRepository,
            apiClientFactory = vrmApiClientFactory,
        )
    }

    val tokenSetupCoordinator: TokenSetupCoordinator by lazy {
        TokenSetupCoordinator(
            repository = tokenRepository,
            onTokenChanged = {
                measurementRepository.onTokenChanged()
                installationCoordinator.onTokenChanged()
                dashboardController.onTokenChanged()
            },
        )
    }

    val installationCoordinator: InstallationCoordinator by lazy {
        InstallationCoordinator(
            tokenRepository = tokenRepository,
            selectionStorage = selectionStorage,
            apiClientFactory = vrmApiClientFactory,
        )
    }

    val measurementRepository: MeasurementRepository by lazy {
        MeasurementRepository(
            tokenRepository = tokenRepository,
            selectionStorage = selectionStorage,
            cacheStorage = SharedPreferencesMeasurementCacheStorage(applicationContext),
            apiClientFactory = vrmApiClientFactory,
        )
    }

    val widgetAssignmentStorage: WidgetAssignmentStorage by lazy {
        SharedPreferencesWidgetAssignmentStorage(applicationContext)
    }

    /** Gemeinsamer 15-Minuten-Cache der Widgets; getrennte Datei vom Live-Cache. */
    val widgetDataRepository: WidgetDataRepository by lazy {
        WidgetDataRepository(
            tokenRepository = tokenRepository,
            cacheStorage = SharedPreferencesMeasurementCacheStorage(
                applicationContext,
                WidgetDataRepository.PREFS_FILE_NAME,
            ),
            apiClientFactory = vrmApiClientFactory,
        )
    }

    /**
     * App-weite Vordergrund-MQTT-Sitzung. Die Live-Updates werden an das
     * MeasurementRepository angebunden; der DashboardController startet und
     * beendet die Sitzung nur bei sichtbarem Dashboard im Vordergrund.
     */
    val foregroundLiveCoordinator: ForegroundLiveCoordinator by lazy {
        ForegroundLiveCoordinator(
            tokenRepository = tokenRepository,
            resolver = VrmRestLiveConnectionResolver(),
            transport = PahoVrmMqttTransport(),
            snapshotRefresher = LiveSnapshotRefresher { siteId ->
                measurementRepository.refresh(siteId) is MeasurementLoadResult.Success
            },
            sslSocketFactory = VrmMqttTls.createSocketFactoryFromResource(applicationContext),
            onLiveUpdates = { siteId, updates ->
                measurementRepository.applyLiveUpdates(siteId, updates)
            },
            networkMonitor = AndroidNetworkMonitor(applicationContext),
            updateBatchWindowMillis = VrmMqttConfig.MQTT_UPDATE_BATCH_WINDOW_MILLIS,
        )
    }

    /**
     * Verbindet Repository-State, Live-Verbindungsstatus und Vordergrund-
     * Lifecycle für das Dashboard. Composables führen keine Netzwerkaufrufe aus.
     */
    val dashboardController: DashboardController by lazy {
        DashboardController(
            repository = measurementRepository,
            selectedSiteId = { installationCoordinator.selectedSiteId() },
            resolveSiteName = { siteId -> installationCoordinator.resolveSiteName(siteId) },
            liveSession = foregroundLiveCoordinator,
            energySummarySource = energySummaryRepository,
            energyRangeStorage = energyRangeStorage,
            resolveSiteTimeZone = { siteId -> installationCoordinator.resolveSiteTimezone(siteId) },
            onManualRefreshSuccess = { siteId -> refreshWidgetsAfterManualRefresh(siteId) },
        )
    }

    /**
     * Nach einem erfolgreichen manuellen Refresh im Vordergrund werden die
     * Widget-Daten der Anlage neu geladen (nur wenn Widgets aktiv sind) und
     * alle vorhandenen Widgets aktualisiert. Kein Aufruf ohne aktive Widgets.
     */
    private suspend fun refreshWidgetsAfterManualRefresh(siteId: Long) {
        if (siteId <= 0L) return
        val active = runCatching { WidgetCatalog.activeWidgets(applicationContext) }.getOrNull()
            ?: return
        if (active.isEmpty()) return
        val needsGridImport = active.any { it.type == WidgetType.ENERGY_OVERVIEW }
        widgetDataRepository.refresh(siteId, includeGridImport = needsGridImport)
        WidgetCatalog.updateAll(applicationContext)
    }
}
