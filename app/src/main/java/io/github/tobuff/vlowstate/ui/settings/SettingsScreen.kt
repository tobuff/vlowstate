// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.data.settings.AppLanguage
import io.github.tobuff.vlowstate.data.settings.AppSettingsRepository
import io.github.tobuff.vlowstate.data.settings.AppTheme

private enum class SettingsPage {
    MAIN,
    LICENSE,
    PRIVACY,
}

@Composable
fun SettingsApp(
    repository: AppSettingsRepository,
    onBack: () -> Unit,
    onManageInstallations: () -> Unit,
    onManageToken: () -> Unit,
    onLanguageChanged: () -> Unit,
) {
    var page by remember { mutableStateOf(SettingsPage.MAIN) }
    val settings by repository.settings.collectAsState()

    BackHandler {
        if (page == SettingsPage.MAIN) {
            onBack()
        } else {
            page = SettingsPage.MAIN
        }
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge,
            )
            when (page) {
                SettingsPage.MAIN -> SettingsMain(
                    language = settings.language,
                    theme = settings.theme,
                    onLanguageSelected = { language ->
                        val saved = if (language == settings.language) {
                            true
                        } else {
                            repository.setLanguage(language)
                        }
                        if (saved && language != settings.language) {
                            onLanguageChanged()
                        }
                        saved
                    },
                    onThemeSelected = { theme ->
                        if (theme == settings.theme) {
                            true
                        } else {
                            repository.setTheme(theme)
                        }
                    },
                    onManageInstallations = onManageInstallations,
                    onManageToken = onManageToken,
                    onOpenLicense = { page = SettingsPage.LICENSE },
                    onOpenPrivacy = { page = SettingsPage.PRIVACY },
                    onBack = onBack,
                )
                SettingsPage.LICENSE -> LicenseContent(onBack = { page = SettingsPage.MAIN })
                SettingsPage.PRIVACY -> PrivacyContent(onBack = { page = SettingsPage.MAIN })
            }
        }
    }
}

@Composable
private fun SettingsMain(
    language: AppLanguage,
    theme: AppTheme,
    onLanguageSelected: (AppLanguage) -> Boolean,
    onThemeSelected: (AppTheme) -> Boolean,
    onManageInstallations: () -> Unit,
    onManageToken: () -> Unit,
    onOpenLicense: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onBack: () -> Unit,
) {
    var saveError by remember { mutableStateOf(false) }

    Text(
        text = stringResource(R.string.settings_title),
        style = MaterialTheme.typography.titleLarge,
    )

    Text(
        text = stringResource(R.string.settings_language_title),
        style = MaterialTheme.typography.titleMedium,
    )
    SelectableRow(
        label = stringResource(R.string.settings_language_system),
        selected = language == AppLanguage.SYSTEM,
        onClick = {
            saveError = !onLanguageSelected(AppLanguage.SYSTEM)
        },
    )
    SelectableRow(
        label = stringResource(R.string.settings_language_german),
        selected = language == AppLanguage.GERMAN,
        onClick = {
            saveError = !onLanguageSelected(AppLanguage.GERMAN)
        },
    )
    SelectableRow(
        label = stringResource(R.string.settings_language_english),
        selected = language == AppLanguage.ENGLISH,
        onClick = {
            saveError = !onLanguageSelected(AppLanguage.ENGLISH)
        },
    )
    Text(
        text = stringResource(R.string.settings_language_hint),
        style = MaterialTheme.typography.bodySmall,
    )

    Text(
        text = stringResource(R.string.settings_theme_title),
        style = MaterialTheme.typography.titleMedium,
    )
    SelectableRow(
        label = stringResource(R.string.settings_theme_system),
        selected = theme == AppTheme.SYSTEM,
        onClick = {
            saveError = !onThemeSelected(AppTheme.SYSTEM)
        },
    )
    SelectableRow(
        label = stringResource(R.string.settings_theme_light),
        selected = theme == AppTheme.LIGHT,
        onClick = {
            saveError = !onThemeSelected(AppTheme.LIGHT)
        },
    )
    SelectableRow(
        label = stringResource(R.string.settings_theme_dark),
        selected = theme == AppTheme.DARK,
        onClick = {
            saveError = !onThemeSelected(AppTheme.DARK)
        },
    )
    Text(
        text = stringResource(R.string.settings_theme_hint),
        style = MaterialTheme.typography.bodySmall,
    )

    if (saveError) {
        Text(
            text = stringResource(R.string.settings_save_error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }

    Text(
        text = stringResource(R.string.settings_management_title),
        style = MaterialTheme.typography.titleMedium,
    )
    OutlinedButton(
        onClick = onManageInstallations,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.settings_manage_installations))
    }
    OutlinedButton(
        onClick = onManageToken,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.settings_manage_token))
    }

    Text(
        text = stringResource(R.string.settings_info_title),
        style = MaterialTheme.typography.titleMedium,
    )
    OutlinedButton(
        onClick = onOpenLicense,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.settings_license))
    }
    OutlinedButton(
        onClick = onOpenPrivacy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.settings_privacy))
    }
    OutlinedButton(
        onClick = onBack,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.settings_back))
    }
}

@Composable
private fun SelectableRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
        )
        Text(
            text = label,
            modifier = Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun LicenseContent(onBack: () -> Unit) {
    val uriHandler = LocalUriHandler.current

    Text(
        text = stringResource(R.string.settings_license_title),
        style = MaterialTheme.typography.titleLarge,
    )
    Text(
        text = stringResource(R.string.settings_license_text),
        style = MaterialTheme.typography.bodyMedium,
    )
    TextButton(onClick = { uriHandler.openUri(GPL_URL) }) {
        Text(stringResource(R.string.settings_license_open))
    }
    OutlinedButton(
        onClick = onBack,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.settings_back))
    }
}

@Composable
private fun PrivacyContent(onBack: () -> Unit) {
    Text(
        text = stringResource(R.string.settings_privacy_title),
        style = MaterialTheme.typography.titleLarge,
    )
    Text(
        text = stringResource(R.string.settings_privacy_text),
        style = MaterialTheme.typography.bodyMedium,
    )
    OutlinedButton(
        onClick = onBack,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.settings_back))
    }
}

private const val GPL_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
