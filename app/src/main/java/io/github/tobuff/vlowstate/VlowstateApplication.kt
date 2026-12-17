// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import android.app.Application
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
import io.github.tobuff.vlowstate.data.token.KeystoreTokenCipher
import io.github.tobuff.vlowstate.data.token.SharedPreferencesTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.token.TokenSetupCoordinator
import io.github.tobuff.vlowstate.ui.dashboard.DashboardController

/**
 * App-weite gemeinsame Instanzen für Oberfläche, Widgets und Hintergrundarbeit.
 * Der Token bleibt ausschließlich im verschlüsselten TokenRepository; das
 * MeasurementRepository ist die gemeinsame Datenquelle für Messwerte.
 */
class VlowstateApplication : Application() {
    private val tokenRepository: TokenRepository by lazy {
        TokenRepository(
            cipher = KeystoreTokenCipher(),
            storage = SharedPreferencesTokenStorage(applicationContext),
        )
    }

    private val selectionStorage: InstallationSelectionStorage by lazy {
        SharedPreferencesInstallationSelectionStorage(applicationContext)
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
        )
    }

    val measurementRepository: MeasurementRepository by lazy {
        MeasurementRepository(
            tokenRepository = tokenRepository,
            selectionStorage = selectionStorage,
            cacheStorage = SharedPreferencesMeasurementCacheStorage(applicationContext),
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
        )
    }
}
