// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.tobuff.vlowstate.ui.VlowstateApp
import io.github.tobuff.vlowstate.ui.theme.VlowstateTheme

class MainActivity : ComponentActivity() {
    private val vlowstateApp: VlowstateApplication
        get() = application as VlowstateApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = vlowstateApp
        setContent {
            VlowstateTheme {
                VlowstateApp(
                    tokenCoordinator = app.tokenSetupCoordinator,
                    installationCoordinator = app.installationCoordinator,
                    dashboardController = app.dashboardController,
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
