// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.tobuff.vlowstate.ui.VlowstateApp
import io.github.tobuff.vlowstate.ui.theme.VlowstateTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as VlowstateApplication
        setContent {
            VlowstateTheme {
                VlowstateApp(
                    tokenCoordinator = app.tokenSetupCoordinator,
                    installationCoordinator = app.installationCoordinator,
                    measurementRepository = app.measurementRepository,
                )
            }
        }
    }
}
