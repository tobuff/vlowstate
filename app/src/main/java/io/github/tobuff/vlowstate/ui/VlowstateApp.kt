// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.tobuff.vlowstate.data.installations.InstallationCoordinator
import io.github.tobuff.vlowstate.data.settings.AppSettingsRepository
import io.github.tobuff.vlowstate.data.token.TokenPresence
import io.github.tobuff.vlowstate.data.token.TokenSetupCoordinator
import io.github.tobuff.vlowstate.ui.dashboard.DashboardApp
import io.github.tobuff.vlowstate.ui.dashboard.DashboardController
import io.github.tobuff.vlowstate.ui.installations.InstallationApp
import io.github.tobuff.vlowstate.ui.settings.SettingsApp
import io.github.tobuff.vlowstate.ui.token.TokenSetupApp

private enum class RootScreen {
    LOADING,
    TOKEN_SETUP,
    INSTALLATIONS,
    DASHBOARD,
    TOKEN_MANAGE,
    SETTINGS,
}

@Composable
fun VlowstateApp(
    tokenCoordinator: TokenSetupCoordinator,
    installationCoordinator: InstallationCoordinator,
    dashboardController: DashboardController,
    settingsRepository: AppSettingsRepository,
    onLanguageChanged: () -> Unit,
) {
    var screen by remember { mutableStateOf(RootScreen.LOADING) }
    var settingsBackScreen by remember { mutableStateOf(RootScreen.INSTALLATIONS) }

    LaunchedEffect(Unit) {
        screen = when (tokenCoordinator.checkPresence()) {
            TokenPresence.PRESENT -> {
                if (installationCoordinator.selectedSiteId() != null) {
                    RootScreen.DASHBOARD
                } else {
                    RootScreen.INSTALLATIONS
                }
            }
            TokenPresence.ABSENT, TokenPresence.UNREADABLE -> RootScreen.TOKEN_SETUP
        }
    }

    val dashboardVisible = screen == RootScreen.DASHBOARD
    DisposableEffect(dashboardVisible) {
        dashboardController.setDashboardVisible(dashboardVisible)
        onDispose {
            if (dashboardVisible) {
                dashboardController.setDashboardVisible(false)
            }
        }
    }

    when (screen) {
        RootScreen.LOADING -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }
        RootScreen.TOKEN_SETUP -> TokenSetupApp(
            coordinator = tokenCoordinator,
            showManageWhenPresent = false,
            onTokenAvailable = { screen = RootScreen.INSTALLATIONS },
        )
        RootScreen.INSTALLATIONS -> InstallationApp(
            coordinator = installationCoordinator,
            onContinue = { screen = RootScreen.DASHBOARD },
            onManageToken = { screen = RootScreen.TOKEN_MANAGE },
            onOpenSettings = {
                settingsBackScreen = RootScreen.INSTALLATIONS
                screen = RootScreen.SETTINGS
            },
        )
        RootScreen.DASHBOARD -> DashboardApp(
            controller = dashboardController,
            onChangeInstallation = { screen = RootScreen.INSTALLATIONS },
            onOpenSettings = {
                settingsBackScreen = RootScreen.DASHBOARD
                screen = RootScreen.SETTINGS
            },
        )
        RootScreen.TOKEN_MANAGE -> TokenSetupApp(
            coordinator = tokenCoordinator,
            showManageWhenPresent = true,
            onTokenAvailable = { screen = RootScreen.INSTALLATIONS },
            onTokenDeleted = { screen = RootScreen.TOKEN_SETUP },
            onBack = { screen = RootScreen.INSTALLATIONS },
        )
        RootScreen.SETTINGS -> SettingsApp(
            repository = settingsRepository,
            onBack = { screen = settingsBackScreen },
            onManageInstallations = { screen = RootScreen.INSTALLATIONS },
            onManageToken = { screen = RootScreen.TOKEN_MANAGE },
            onLanguageChanged = onLanguageChanged,
        )
    }
}
