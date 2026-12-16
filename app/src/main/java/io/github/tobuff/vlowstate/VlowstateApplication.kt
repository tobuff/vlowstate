// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import android.app.Application
import io.github.tobuff.vlowstate.data.installations.InstallationCoordinator
import io.github.tobuff.vlowstate.data.installations.InstallationSelectionStorage
import io.github.tobuff.vlowstate.data.installations.SharedPreferencesInstallationSelectionStorage
import io.github.tobuff.vlowstate.data.measurements.MeasurementRepository
import io.github.tobuff.vlowstate.data.measurements.SharedPreferencesMeasurementCacheStorage
import io.github.tobuff.vlowstate.data.token.KeystoreTokenCipher
import io.github.tobuff.vlowstate.data.token.SharedPreferencesTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.token.TokenSetupCoordinator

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
        TokenSetupCoordinator(repository = tokenRepository)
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
}
