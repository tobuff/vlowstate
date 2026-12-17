// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.tobuff.vlowstate.data.settings.AppLanguageManager
import io.github.tobuff.vlowstate.ui.VlowstateApp
import io.github.tobuff.vlowstate.ui.theme.VlowstateTheme

class MainActivity : ComponentActivity() {
    private val vlowstateApp: VlowstateApplication
        get() = application as VlowstateApplication

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = vlowstateApp
        setContent {
            val settings by app.settingsRepository.settings.collectAsState()
            VlowstateTheme(theme = settings.theme) {
                VlowstateApp(
                    tokenCoordinator = app.tokenSetupCoordinator,
                    installationCoordinator = app.installationCoordinator,
                    dashboardController = app.dashboardController,
                    settingsRepository = app.settingsRepository,
                    onLanguageChanged = {
                        AppLanguageManager.applyDefaultLocale(app.settingsRepository.language())
                        recreate()
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vlowstateApp.dashboardController.onForeground()
    }

    override fun onStop() {
        vlowstateApp.dashboardController.onBackground()
        super.onStop()
    }
}
