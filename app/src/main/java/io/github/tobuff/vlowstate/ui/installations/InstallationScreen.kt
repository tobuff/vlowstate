// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.installations

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.data.installations.InstallationCoordinator
import io.github.tobuff.vlowstate.data.installations.InstallationLoadError
import io.github.tobuff.vlowstate.data.installations.InstallationsLoadResult
import io.github.tobuff.vlowstate.domain.model.Installation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private sealed interface InstallationUiState {
    data object Loading : InstallationUiState
    data class Loaded(
        val installations: List<Installation>,
        val selectedSiteId: Long?,
    ) : InstallationUiState
    data class Error(val error: InstallationLoadError) : InstallationUiState
}

@Composable
fun InstallationApp(
    coordinator: InstallationCoordinator,
    onContinue: () -> Unit,
    onManageToken: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var state by remember { mutableStateOf<InstallationUiState>(InstallationUiState.Loading) }
    var busy by remember { mutableStateOf(false) }
    var selectionError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun reload() {
        if (busy) return
        scope.launch {
            busy = true
            selectionError = false
            state = InstallationUiState.Loading
            try {
                state = when (val result = coordinator.loadInstallations()) {
                    is InstallationsLoadResult.Success -> {
                        val selected = coordinator.resolveSelection(result.installations)
                        InstallationUiState.Loaded(result.installations, selected)
                    }
                    is InstallationsLoadResult.Failure -> {
                        InstallationUiState.Error(result.error)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = InstallationUiState.Error(InstallationLoadError.INVALID_RESPONSE)
            } finally {
                busy = false
            }
        }
    }

    fun select(siteId: Long) {
        if (busy) return
        val current = state as? InstallationUiState.Loaded ?: return
        if (current.selectedSiteId == siteId) return
        scope.launch {
            busy = true
            selectionError = false
            try {
                if (coordinator.selectInstallation(siteId)) {
                    state = current.copy(selectedSiteId = siteId)
                } else {
                    selectionError = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                selectionError = true
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        reload()
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge,
            )
            Text(
                text = stringResource(R.string.installation_title),
                style = MaterialTheme.typography.titleLarge,
            )

            if (selectionError) {
                Text(
                    text = stringResource(R.string.installation_switch_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            when (val current = state) {
                InstallationUiState.Loading -> LoadingContent()
                is InstallationUiState.Error -> ErrorContent(
                    error = current.error,
                    busy = busy,
                    onRetry = { reload() },
                )
                is InstallationUiState.Loaded -> LoadedContent(
                    installations = current.installations,
                    selectedSiteId = current.selectedSiteId,
                    busy = busy,
                    onSelect = { select(it) },
                    onContinue = onContinue,
                    onRefresh = { reload() },
                    onManageToken = onManageToken,
                )
            }

            if (state is InstallationUiState.Loading ||
                state is InstallationUiState.Error ||
                (state as? InstallationUiState.Loaded)?.installations?.isEmpty() == true
            ) {
                OutlinedButton(
                    onClick = onManageToken,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.installation_manage_token))
                }
            }

            OutlinedButton(
                onClick = onOpenSettings,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.settings_title))
            }
        }
    }
}

@Composable
private fun LoadingContent() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text(
                text = stringResource(R.string.installation_loading),
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ErrorContent(
    error: InstallationLoadError,
    busy: Boolean,
    onRetry: () -> Unit,
) {
    Text(
        text = stringResource(error.messageRes()),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
    )
    Button(
        onClick = onRetry,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.installation_retry))
    }
}

@Composable
private fun LoadedContent(
    installations: List<Installation>,
    selectedSiteId: Long?,
    busy: Boolean,
    onSelect: (Long) -> Unit,
    onContinue: () -> Unit,
    onRefresh: () -> Unit,
    onManageToken: () -> Unit,
) {
    if (installations.isEmpty()) {
        Text(
            text = stringResource(R.string.installation_empty),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = stringResource(R.string.installation_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(
            onClick = onRefresh,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.installation_refresh))
        }
        return
    }

    Text(
        text = stringResource(R.string.installation_intro),
        style = MaterialTheme.typography.bodyMedium,
    )

    if (selectedSiteId == null) {
        Text(
            text = stringResource(R.string.installation_no_selection),
            style = MaterialTheme.typography.bodySmall,
        )
    }

    installations.forEach { installation ->
        val isSelected = installation.id == selectedSiteId
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !busy) { onSelect(installation.id) }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = isSelected,
                enabled = !busy,
                onClick = { onSelect(installation.id) },
            )
            Column(modifier = Modifier.padding(start = 8.dp)) {
                Text(
                    text = installation.name.ifBlank {
                        stringResource(R.string.installation_unnamed)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (isSelected) {
                    Text(
                        text = stringResource(R.string.installation_standard_badge),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }

    Button(
        onClick = onContinue,
        enabled = !busy && selectedSiteId != null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.installation_continue))
    }
    OutlinedButton(
        onClick = onRefresh,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.installation_refresh))
    }
    OutlinedButton(
        onClick = onManageToken,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.installation_manage_token))
    }
}

@StringRes
private fun InstallationLoadError.messageRes(): Int = when (this) {
    InstallationLoadError.TOKEN_MISSING -> R.string.installation_error_token_missing
    InstallationLoadError.TOKEN_UNREADABLE -> R.string.token_error_unreadable
    InstallationLoadError.UNAUTHORIZED -> R.string.token_error_invalid
    InstallationLoadError.FORBIDDEN -> R.string.installation_error_forbidden
    InstallationLoadError.RATE_LIMITED -> R.string.token_error_rate_limited
    InstallationLoadError.SERVER_ERROR -> R.string.token_error_server
    InstallationLoadError.TIMEOUT -> R.string.token_error_timeout
    InstallationLoadError.OFFLINE -> R.string.token_error_offline
    InstallationLoadError.INVALID_RESPONSE -> R.string.token_error_unexpected
}
