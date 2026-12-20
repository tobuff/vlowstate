// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.data.energy.EnergySummary
import io.github.tobuff.vlowstate.data.energy.EnergySummaryRange
import io.github.tobuff.vlowstate.data.energy.EnergyTotals
import io.github.tobuff.vlowstate.data.measurements.MeasurementLoadError
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.Measurement
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.SiteMeasurements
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
    val nowMillis = rememberLiveClockMillis()
    var consumptionPhasesVisible by rememberSaveable(state.siteId) {
        mutableStateOf(false)
    }

    val backDescription = stringResource(R.string.dashboard_back)

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = onChangeInstallation,
                    enabled = !state.isLoading,
                ) {
                    BackArrow(
                        color = MaterialTheme.colorScheme.onSurface.copy(
                            alpha = if (state.isLoading) 0.38f else 1f,
                        ),
                        modifier = Modifier
                            .size(24.dp)
                            .semantics { contentDescription = backDescription },
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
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
            }
            Text(
                text = state.siteName ?: stringResource(R.string.dashboard_site_unknown),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth(),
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

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val current = state.current
                if (current != null) {
                    val snapshot = current.snapshot.withFreshness(
                        nowMillis,
                        current.freshnessMaxAgeMillis,
                    )
                    val measurements = snapshot.measurements()
                    val newestDataAtMillis = newestLiveDataMillis(current)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .widthIn(max = 420.dp)
                            .fillMaxWidth()
                            .offset(y = (-40).dp),
                    ) {
                        EnergyDashboard(
                            measurements = measurements,
                            locale = locale,
                            onConsumptionClick = {
                                consumptionPhasesVisible = !consumptionPhasesVisible
                            },
                            consumptionOnClickLabel = stringResource(
                                R.string.dashboard_consumption_phases_toggle,
                            ),
                            consumptionPhases = if (consumptionPhasesVisible) {
                                {
                                    ConsumptionPhases(
                                        snapshot = snapshot,
                                        locale = locale,
                                    )
                                }
                            } else {
                                null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (
                        shouldShowConnecting(
                            state.connection.status,
                            measurements,
                            newestDataAtMillis,
                            nowMillis,
                        )
                    ) {
                        ConnectingIndicator(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 4.dp),
                        )
                    }
                } else {
                    ConnectingIndicator()
                }
            }

            EnergySummarySection(
                summary = state.energySummary,
                range = state.energyRange,
                locale = locale,
                onToggle = controller::toggleEnergyRange,
            )
        }
    }
}

/**
 * Solange kein einziger Messwert aktuell ist (alle veraltet oder nicht
 * verfügbar), zeigt das Dashboard im oberen Bereich „Verbinde …“ an.
 */
internal fun hasCurrentMeasurements(measurements: Map<DataPoint, Measurement>): Boolean =
    measurements.values.any { it.status == DataStatus.CURRENT }

/**
 * Zeitpunkt der neuesten empfangenen Information: der letzte REST-Abruf bzw.
 * die letzte per MQTT empfangene Nachricht (inklusive Verbrauchsphasen).
 * Maßeinheit ist die lokale Uhr, damit keine Uhrabweichung zum Server stört.
 */
internal fun newestLiveDataMillis(current: SiteMeasurements): Long {
    var newest = current.fetchedAt.epochMillis
    current.snapshot.series.values.forEach { series ->
        val received = series.receivedAt?.epochMillis
        if (received != null && received > newest) newest = received
    }
    current.snapshot.consumptionPhaseSeries.values.forEach { series ->
        val received = series.receivedAt?.epochMillis
        if (received != null && received > newest) newest = received
    }
    return newest
}

/**
 * „Verbinde …“ erscheint bei laufendem Verbindungsaufbau oder
 * Wiederverbindungsversuch (z. B. nach WLAN-Verlust), ohne aktuellen Messwert
 * und immer dann, wenn die neuesten Informationen älter als
 * [CONNECTING_AFTER_DATA_AGE_MILLIS] sind – unabhängig davon, ob die
 * Broker-Verbindung noch steht.
 */
internal fun shouldShowConnecting(
    connectionStatus: DashboardConnectionStatus,
    measurements: Map<DataPoint, Measurement>,
    newestDataAtMillis: Long,
    nowMillis: Long,
): Boolean {
    if (
        connectionStatus == DashboardConnectionStatus.CONNECTING ||
        connectionStatus == DashboardConnectionStatus.RECONNECTING
    ) {
        return true
    }
    if (!hasCurrentMeasurements(measurements)) return true
    return nowMillis - newestDataAtMillis > CONNECTING_AFTER_DATA_AGE_MILLIS
}

/**
 * Zeigt die drei Verbrauchsphasen unter dem Verbrauchskreis an. Werte ohne
 * gültigen Messwert erscheinen als Platzhalter, niemals als erfundene `0`.
 */
@Composable
private fun ConsumptionPhases(
    snapshot: MeasurementSnapshot,
    locale: Locale,
    modifier: Modifier = Modifier,
) {
    val unavailable = stringResource(R.string.dashboard_value_unavailable)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier.padding(top = 2.dp),
    ) {
        listOf("L1", "L2", "L3").forEach { phase ->
            val measurement = snapshot.consumptionPhase(phase)
            val value = DashboardFormatter.formatValue(measurement, locale) ?: unavailable
            Text(
                text = "$phase: $value",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun ConnectingIndicator(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
        )
        Text(
            text = stringResource(R.string.dashboard_connecting),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun EnergySummarySection(
    summary: EnergySummary?,
    range: EnergySummaryRange,
    locale: Locale,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val totals = summary?.totalsFor(range) ?: EnergyTotals.EMPTY
    val heading = when (range) {
        EnergySummaryRange.SINCE_MIDNIGHT ->
            stringResource(R.string.dashboard_energy_since_midnight)
        EnergySummaryRange.LAST_24_HOURS ->
            stringResource(R.string.dashboard_energy_last_24h)
    }
    val unavailable = stringResource(R.string.dashboard_value_unavailable)
    val maxValue = listOfNotNull(
        totals.solarYieldKwh,
        totals.gridImportKwh,
        totals.consumptionKwh,
    )
        .filter { value -> value.isFinite() && value > 0.0 }
        .maxOrNull()
    val rows = listOf(
        EnergyRow(
            label = stringResource(R.string.dashboard_energy_solar),
            parts = DashboardFormatter.formatEnergyKwhParts(totals.solarYieldKwh, locale),
            value = totals.solarYieldKwh,
            color = PvColor,
        ),
        EnergyRow(
            label = stringResource(R.string.dashboard_energy_grid),
            parts = DashboardFormatter.formatEnergyKwhParts(totals.gridImportKwh, locale),
            value = totals.gridImportKwh,
            color = GridColor,
        ),
        EnergyRow(
            label = stringResource(R.string.dashboard_energy_consumption),
            parts = DashboardFormatter.formatEnergyKwhParts(totals.consumptionKwh, locale),
            value = totals.consumptionKwh,
            color = ConsumptionColor,
        ),
    )
    val rowStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = 17.sp,
        lineHeight = 24.sp,
    )
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .offset(y = (-70).dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                text = heading,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
            )
            Row {
                Column(horizontalAlignment = Alignment.End) {
                    rows.forEach { row ->
                        Text(
                            text = "${row.label}:",
                            style = rowStyle,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    rows.forEach { row ->
                        Text(
                            text = row.parts?.whole ?: unavailable,
                            style = rowStyle,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.Start) {
                    rows.forEach { row ->
                        Text(
                            text = row.parts?.fraction.orEmpty(),
                            style = rowStyle,
                            textAlign = TextAlign.Start,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    rows.forEach { row ->
                        Box(
                            modifier = Modifier.height(24.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            EnergyBar(
                                fraction = DashboardFormatter.energyBarFraction(
                                    row.value,
                                    maxValue,
                                ),
                                color = row.color,
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class EnergyRow(
    val label: String,
    val parts: EnergyKwhParts?,
    val value: Double?,
    val color: Color,
)

@Composable
private fun EnergyBar(
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier = modifier
            .width(56.dp)
            .height(9.dp)
            .clip(shape)
            .background(color.copy(alpha = 0.16f)),
    ) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(9.dp)
                    .clip(shape)
                    .background(color),
            )
        }
    }
}

@Composable
private fun BackArrow(
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        drawBackArrow(color)
    }
}

private fun DrawScope.drawBackArrow(color: androidx.compose.ui.graphics.Color) {
    val stroke = size.minDimension * 0.11f
    val tip = Offset(size.width * 0.28f, size.height * 0.5f)
    drawLine(
        color = color,
        start = tip,
        end = Offset(size.width * 0.78f, size.height * 0.5f),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = tip,
        end = Offset(size.width * 0.52f, size.height * 0.24f),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = tip,
        end = Offset(size.width * 0.52f, size.height * 0.76f),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
    )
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
