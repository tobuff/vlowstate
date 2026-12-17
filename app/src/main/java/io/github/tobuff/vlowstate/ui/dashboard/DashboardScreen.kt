// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.data.live.LiveConnectionError
import io.github.tobuff.vlowstate.data.measurements.MeasurementLoadError
import java.util.Locale

@Composable
fun DashboardApp(
    controller: DashboardController,
    onChangeInstallation: () -> Unit,
) {
    val state by controller.uiState.collectAsState()

    LaunchedEffect(state.siteId) {
        if (state.siteId == null) {
            onChangeInstallation()
        }
    }

    val locale = Locale.getDefault()

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.alignByBaseline(),
                )
                Text(
                    text = stringResource(R.string.dashboard_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.alignByBaseline(),
                )
            }
            Text(
                text = state.siteName ?: stringResource(R.string.dashboard_site_unknown),
                style = MaterialTheme.typography.titleMedium,
            )
            ConnectionStatusCard(connection = state.connection)

            val error = state.error
            if (error != null) {
                Text(
                    text = stringResource(error.messageRes()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                if (state.current != null) {
                    Text(
                        text = stringResource(R.string.dashboard_error_with_previous),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            val current = state.current
            if (current != null) {
                val snapshot = current.snapshot.withFreshness(
                    System.currentTimeMillis(),
                    current.freshnessMaxAgeMillis,
                )
                EnergyDashboard(
                    measurements = snapshot.measurements(),
                    locale = locale,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .widthIn(max = 420.dp)
                        .fillMaxWidth(),
                )
            } else if (state.isLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = stringResource(R.string.dashboard_loading),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else if (error == null) {
                Text(
                    text = stringResource(R.string.dashboard_no_data),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Button(
                onClick = {
                    if (!state.isLoading) {
                        controller.refresh()
                    }
                },
                enabled = !state.isLoading && state.siteId != null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(
                        if (state.isLoading) R.string.dashboard_refreshing else R.string.dashboard_refresh,
                    ),
                )
            }
            OutlinedButton(
                onClick = onChangeInstallation,
                enabled = !state.isLoading,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.dashboard_change_installation))
            }
        }
    }
}

@Composable
private fun ConnectionStatusCard(connection: DashboardConnectionUi) {
    val containerColor = when (connection.status) {
        DashboardConnectionStatus.LIVE -> MaterialTheme.colorScheme.primaryContainer
        DashboardConnectionStatus.CONNECTING,
        DashboardConnectionStatus.RECONNECTING,
        -> MaterialTheme.colorScheme.tertiaryContainer
        DashboardConnectionStatus.OFFLINE -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when (connection.status) {
        DashboardConnectionStatus.LIVE -> MaterialTheme.colorScheme.onPrimaryContainer
        DashboardConnectionStatus.CONNECTING,
        DashboardConnectionStatus.RECONNECTING,
        -> MaterialTheme.colorScheme.onTertiaryContainer
        DashboardConnectionStatus.OFFLINE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(connection.status.labelRes()),
                style = MaterialTheme.typography.titleSmall,
                color = contentColor,
            )
            connection.detailRes()?.let { detailRes ->
                Text(
                    text = stringResource(detailRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                )
            }
        }
    }
}

@StringRes
private fun DashboardConnectionStatus.labelRes(): Int = when (this) {
    DashboardConnectionStatus.CONNECTING -> R.string.dashboard_live_connecting
    DashboardConnectionStatus.LIVE -> R.string.dashboard_live_live
    DashboardConnectionStatus.RECONNECTING -> R.string.dashboard_live_reconnecting
    DashboardConnectionStatus.OFFLINE -> R.string.dashboard_live_offline
}

@StringRes
private fun DashboardConnectionUi.detailRes(): Int? = when {
    status == DashboardConnectionStatus.RECONNECTING &&
        (error == LiveConnectionError.NETWORK_UNAVAILABLE ||
            error == LiveConnectionError.TIMEOUT ||
            error == LiveConnectionError.BROKER_UNAVAILABLE ||
            error == LiveConnectionError.TLS_FAILURE)
    -> R.string.dashboard_live_detail_network
    status == DashboardConnectionStatus.RECONNECTING -> R.string.dashboard_live_detail_unavailable
    status != DashboardConnectionStatus.OFFLINE -> null
    error == LiveConnectionError.TOKEN_MISSING ||
        error == LiveConnectionError.TOKEN_UNREADABLE ||
        error == LiveConnectionError.AUTHENTICATION_FAILED ||
        error == LiveConnectionError.NOT_AUTHORIZED
    -> R.string.dashboard_live_detail_auth
    error == LiveConnectionError.CONFIGURATION -> R.string.dashboard_live_detail_config
    error == LiveConnectionError.NETWORK_UNAVAILABLE ||
        error == LiveConnectionError.TIMEOUT ||
        error == LiveConnectionError.BROKER_UNAVAILABLE ||
        error == LiveConnectionError.TLS_FAILURE
    -> R.string.dashboard_live_detail_unavailable
    else -> null
}

@StringRes
private fun MeasurementLoadError.messageRes(): Int = when (this) {
    MeasurementLoadError.NO_SITE_SELECTED -> R.string.dashboard_error_no_site
    MeasurementLoadError.TOKEN_MISSING -> R.string.installation_error_token_missing
    MeasurementLoadError.TOKEN_UNREADABLE -> R.string.token_error_unreadable
    MeasurementLoadError.UNAUTHORIZED -> R.string.token_error_invalid
    MeasurementLoadError.FORBIDDEN -> R.string.token_error_forbidden
    MeasurementLoadError.RATE_LIMITED -> R.string.token_error_rate_limited
    MeasurementLoadError.SERVER_ERROR -> R.string.token_error_server
    MeasurementLoadError.TIMEOUT -> R.string.token_error_timeout
    MeasurementLoadError.OFFLINE -> R.string.token_error_offline
    MeasurementLoadError.INVALID_RESPONSE -> R.string.token_error_unexpected
}
