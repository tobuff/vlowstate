// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.data.live.LiveConnectionError
import io.github.tobuff.vlowstate.data.measurements.MeasurementLoadError
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.Measurement
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
import java.time.ZoneId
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
    val zoneId = ZoneId.systemDefault()

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge,
            )
            Text(
                text = stringResource(R.string.dashboard_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = state.siteName ?: stringResource(R.string.dashboard_site_unknown),
                style = MaterialTheme.typography.titleMedium,
            )
            ConnectionStatusCard(connection = state.connection)
            Text(
                text = state.lastUpdatedAt?.let { updatedAt ->
                    stringResource(
                        R.string.dashboard_last_updated,
                        DashboardFormatter.formatTimestamp(updatedAt.epochMillis, zoneId, locale),
                    )
                } ?: stringResource(R.string.dashboard_never_updated),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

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

            val current = state.current
            if (current != null) {
                val snapshot = current.snapshot.withFreshness(
                    System.currentTimeMillis(),
                    current.freshnessMaxAgeMillis,
                )
                val measurements = snapshot.measurements()
                val displayPoints = listOf(
                    DataPoint.BATTERY_SOC,
                    DataPoint.PV_POWER,
                    DataPoint.CONSUMPTION,
                    DataPoint.GRID_NET_POWER,
                )
                val tiles = displayPoints.mapNotNull { point ->
                    measurements[point]?.let { point to it }
                }
                val twoColumns = LocalConfiguration.current.screenWidthDp >= 600
                if (twoColumns) {
                    tiles.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            rowItems.forEach { (point, measurement) ->
                                MeasurementTile(
                                    dataPoint = point,
                                    measurement = measurement,
                                    locale = locale,
                                    zoneId = zoneId,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (rowItems.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    tiles.forEach { (point, measurement) ->
                        MeasurementTile(
                            dataPoint = point,
                            measurement = measurement,
                            locale = locale,
                            zoneId = zoneId,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.dashboard_live_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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

@Composable
private fun MeasurementTile(
    dataPoint: DataPoint,
    measurement: Measurement,
    locale: Locale,
    zoneId: ZoneId,
    modifier: Modifier = Modifier,
) {
    val displayStatus = DashboardFormatter.displayStatus(measurement.status)
    val valueText = DashboardFormatter.formatValue(measurement, locale)
    Card(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(dataPoint.labelRes()),
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = valueText ?: stringResource(R.string.dashboard_value_unavailable),
                style = MaterialTheme.typography.headlineMedium,
                color = when (displayStatus) {
                    DashboardDisplayStatus.CURRENT -> MaterialTheme.colorScheme.onSurface
                    DashboardDisplayStatus.STALE,
                    DashboardDisplayStatus.UNAVAILABLE,
                    -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            StatusBadge(displayStatus)
            if (dataPoint == DataPoint.GRID_NET_POWER) {
                Text(
                    text = stringResource(R.string.dashboard_grid_net_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (valueText != null) {
                // REST-Werte tragen einen echten VRM-Messzeitpunkt; MQTT-Werte
                // haben keinen Messzeitpunkt und zeigen ausschließlich die
                // lokale Empfangszeit, nie als Messzeitpunkt beschriftet.
                measurement.timestamp?.let { timestamp ->
                    Text(
                        text = stringResource(
                            R.string.dashboard_value_time,
                            DashboardFormatter.formatValueTime(timestamp.epochMillis, zoneId, locale),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (measurement.source == MeasurementSource.VRM_MQTT) {
                    measurement.receivedAt?.let { receivedAt ->
                        Text(
                            text = stringResource(
                                R.string.dashboard_received_time,
                                DashboardFormatter.formatValueTime(receivedAt.epochMillis, zoneId, locale),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    text = stringResource(measurement.source.labelRes()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatusBadge(status: DashboardDisplayStatus) {
    val containerColor = when (status) {
        DashboardDisplayStatus.CURRENT -> MaterialTheme.colorScheme.primaryContainer
        DashboardDisplayStatus.STALE -> MaterialTheme.colorScheme.tertiaryContainer
        DashboardDisplayStatus.UNAVAILABLE -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when (status) {
        DashboardDisplayStatus.CURRENT -> MaterialTheme.colorScheme.onPrimaryContainer
        DashboardDisplayStatus.STALE -> MaterialTheme.colorScheme.onTertiaryContainer
        DashboardDisplayStatus.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = stringResource(status.labelRes()),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
        )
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
private fun DashboardDisplayStatus.labelRes(): Int = when (this) {
    DashboardDisplayStatus.CURRENT -> R.string.dashboard_status_current
    DashboardDisplayStatus.STALE -> R.string.dashboard_status_stale
    DashboardDisplayStatus.UNAVAILABLE -> R.string.dashboard_status_unavailable
}

@StringRes
private fun MeasurementSource.labelRes(): Int = when (this) {
    MeasurementSource.VRM_MQTT -> R.string.dashboard_source_mqtt
    MeasurementSource.VRM_REST_LIVE -> R.string.dashboard_source_rest
    MeasurementSource.VRM_STATS -> R.string.dashboard_source_stats
}

@StringRes
private fun DataPoint.labelRes(): Int = when (this) {
    DataPoint.BATTERY_SOC -> R.string.dashboard_label_soc
    DataPoint.PV_POWER -> R.string.dashboard_label_pv
    DataPoint.CONSUMPTION -> R.string.dashboard_label_consumption
    DataPoint.GRID_IMPORT_ENERGY -> R.string.dashboard_label_grid_import
    DataPoint.GRID_EXPORT_ENERGY -> R.string.dashboard_label_grid_export
    DataPoint.GRID_NET_POWER -> R.string.dashboard_label_grid_net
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
