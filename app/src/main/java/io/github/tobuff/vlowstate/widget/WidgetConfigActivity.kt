// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import io.github.tobuff.vlowstate.VlowstateApplication
import io.github.tobuff.vlowstate.data.installations.InstallationsLoadResult
import io.github.tobuff.vlowstate.data.settings.AppLanguageManager
import io.github.tobuff.vlowstate.domain.model.Installation
import io.github.tobuff.vlowstate.ui.theme.VlowstateTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Konfiguration beim Hinzufügen eines Widgets: Standardanlage der App
 * verwenden oder eine bestimmte Anlage fest zuordnen. Die Zuordnung wird
 * privat je Widget-ID gespeichert; Zugangsdaten werden hier nicht abgelegt.
 */
class WidgetConfigActivity : ComponentActivity() {
    private val vlowstateApp: VlowstateApplication
        get() = application as VlowstateApplication

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent
            ?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId <= 0) {
            finish()
            return
        }
        setResult(RESULT_CANCELED)
        val theme = vlowstateApp.settingsRepository.theme()
        setContent {
            VlowstateTheme(theme = theme) {
                WidgetConfigScreen(appWidgetId)
            }
        }
    }

    @Composable
    private fun WidgetConfigScreen(appWidgetId: Int) {
        var state by remember { mutableStateOf<ConfigState>(ConfigState.Loading) }
        var saveError by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()

        fun finishWith(siteId: Long?) {
            if (vlowstateApp.widgetAssignmentStorage.writeSiteId(appWidgetId, siteId)) {
                WidgetUpdateScheduler.schedulePeriodic(applicationContext)
                WidgetUpdateScheduler.enqueueImmediate(applicationContext)
                setResult(
                    RESULT_OK,
                    Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
                )
                finish()
            } else {
                saveError = true
            }
        }

        fun loadInstallations() {
            scope.launch {
                state = ConfigState.Loading
                state = try {
                    when (
                        val result = vlowstateApp.installationCoordinator.loadInstallations()
                    ) {
                        is InstallationsLoadResult.Success -> ConfigState.Loaded(result.installations)
                        is InstallationsLoadResult.Failure -> ConfigState.Error
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ConfigState.Error
                }
            }
        }

        LaunchedEffect(Unit) {
            loadInstallations()
        }

        Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.widget_config_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = stringResource(R.string.widget_config_intro),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (saveError) {
                    Text(
                        text = stringResource(R.string.widget_config_save_error),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                OutlinedButton(
                    onClick = { finishWith(null) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.widget_config_default))
                }
                when (val current = state) {
                    ConfigState.Loading -> Text(
                        text = stringResource(R.string.widget_config_loading),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    ConfigState.Error -> {
                        Text(
                            text = stringResource(R.string.widget_config_error),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        OutlinedButton(
                            onClick = { loadInstallations() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.widget_config_retry))
                        }
                    }
                    is ConfigState.Loaded -> {
                        if (current.installations.isEmpty()) {
                            Text(
                                text = stringResource(R.string.widget_config_empty),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            current.installations.forEach { installation ->
                                InstallationRow(installation) { finishWith(installation.id) }
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = { finish() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.widget_config_cancel))
                }
            }
        }
    }

    @Composable
    private fun InstallationRow(
        installation: Installation,
        onClick: () -> Unit,
    ) {
        Text(
            text = installation.name.ifBlank {
                stringResource(R.string.widget_config_unnamed)
            },
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 12.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
    }

    private sealed interface ConfigState {
        data object Loading : ConfigState
        data object Error : ConfigState
        data class Loaded(val installations: List<Installation>) : ConfigState
    }
}
