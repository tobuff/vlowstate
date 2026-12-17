// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.token

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.data.token.TokenPresence
import io.github.tobuff.vlowstate.data.token.TokenRejection
import io.github.tobuff.vlowstate.data.token.TokenSetupCoordinator
import io.github.tobuff.vlowstate.data.token.TokenSubmitResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class TokenScreen {
    LOADING,
    SETUP,
    MANAGE,
}

@Composable
fun TokenSetupApp(
    coordinator: TokenSetupCoordinator,
    showManageWhenPresent: Boolean = false,
    onTokenAvailable: () -> Unit = {},
    onTokenDeleted: () -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    var screen by remember { mutableStateOf(TokenScreen.LOADING) }
    var replaceMode by remember { mutableStateOf(false) }
    // Absichtlich nicht rememberSaveable: Der eingegebene Token darf nicht in
    // einem Saved-State-Bundle landen.
    var tokenInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    @StringRes var messageRes by remember { mutableStateOf<Int?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        when (coordinator.checkPresence()) {
            TokenPresence.ABSENT -> {
                screen = TokenScreen.SETUP
            }
            TokenPresence.PRESENT -> {
                if (showManageWhenPresent) {
                    screen = TokenScreen.MANAGE
                } else {
                    onTokenAvailable()
                }
            }
            TokenPresence.UNREADABLE -> {
                screen = TokenScreen.SETUP
                messageRes = R.string.token_error_unreadable
                messageIsError = true
            }
        }
    }

    fun submitToken() {
        if (busy) return
        val candidate = tokenInput
        if (candidate.trim().isEmpty()) {
            messageRes = R.string.token_error_empty
            messageIsError = true
            return
        }
        scope.launch {
            busy = true
            messageRes = null
            try {
                when (val result = coordinator.submit(candidate)) {
                    TokenSubmitResult.Saved -> {
                        tokenInput = ""
                        replaceMode = false
                        if (showManageWhenPresent) {
                            screen = TokenScreen.MANAGE
                            messageRes = R.string.token_saved
                            messageIsError = false
                        } else {
                            onTokenAvailable()
                        }
                    }
                    is TokenSubmitResult.Rejected -> {
                        messageRes = result.reason.messageRes()
                        messageIsError = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messageRes = R.string.token_error_unexpected
                messageIsError = true
            } finally {
                busy = false
            }
        }
    }

    fun deleteToken() {
        if (busy) return
        scope.launch {
            busy = true
            messageRes = null
            try {
                if (coordinator.deleteToken()) {
                    tokenInput = ""
                    replaceMode = false
                    if (showManageWhenPresent) {
                        onTokenDeleted()
                    } else {
                        screen = TokenScreen.SETUP
                        messageRes = R.string.token_deleted
                        messageIsError = false
                    }
                } else {
                    messageRes = R.string.token_error_delete
                    messageIsError = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messageRes = R.string.token_error_delete
                messageIsError = true
            } finally {
                busy = false
            }
        }
    }

    BackHandler(enabled = replaceMode && !busy) {
        replaceMode = false
        tokenInput = ""
        messageRes = null
    }

    if (onBack != null) {
        BackHandler(enabled = !replaceMode && !busy && screen == TokenScreen.MANAGE) {
            onBack()
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) showDeleteDialog = false },
            title = { Text(stringResource(R.string.token_delete_confirm_title)) },
            text = { Text(stringResource(R.string.token_delete_confirm_text)) },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        showDeleteDialog = false
                        deleteToken()
                    },
                ) {
                    Text(
                        text = stringResource(R.string.token_delete_confirm_action),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy,
                    onClick = { showDeleteDialog = false },
                ) {
                    Text(stringResource(R.string.token_cancel))
                }
            },
        )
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

            when (screen) {
                TokenScreen.LOADING -> LoadingContent()
                TokenScreen.SETUP -> {
                    if (!messageIsError) {
                        MessageText(messageRes = messageRes, isError = false)
                    }
                    SetupContent(
                        titleRes = R.string.token_setup_title,
                        introRes = R.string.token_setup_intro,
                        tokenInput = tokenInput,
                        onTokenInputChange = { tokenInput = it },
                        busy = busy,
                        inputErrorRes = if (messageIsError) messageRes else null,
                        confirmLabelRes = R.string.token_check_and_save,
                        onConfirm = { submitToken() },
                    )
                }
                TokenScreen.MANAGE -> {
                    if (!replaceMode || !messageIsError) {
                        MessageText(messageRes = messageRes, isError = messageIsError)
                    }
                    if (replaceMode) {
                        SetupContent(
                            titleRes = R.string.token_replace_title,
                            introRes = R.string.token_replace_intro,
                            tokenInput = tokenInput,
                            onTokenInputChange = { tokenInput = it },
                            busy = busy,
                            inputErrorRes = if (messageIsError) messageRes else null,
                            confirmLabelRes = R.string.token_check_and_replace,
                            onConfirm = { submitToken() },
                            cancelEnabled = !busy,
                            onCancel = {
                                replaceMode = false
                                tokenInput = ""
                                messageRes = null
                            },
                        )
                    } else {
                        ManageContent(
                            busy = busy,
                            onReplace = {
                                replaceMode = true
                                tokenInput = ""
                                messageRes = null
                            },
                            onDelete = { showDeleteDialog = true },
                            onBack = onBack,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingContent() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text(
                text = stringResource(R.string.token_loading),
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun MessageText(
    @StringRes messageRes: Int?,
    isError: Boolean,
) {
    if (messageRes == null) return
    Text(
        text = stringResource(messageRes),
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun SetupContent(
    @StringRes titleRes: Int,
    @StringRes introRes: Int,
    tokenInput: String,
    onTokenInputChange: (String) -> Unit,
    busy: Boolean,
    @StringRes inputErrorRes: Int?,
    @StringRes confirmLabelRes: Int,
    onConfirm: () -> Unit,
    cancelEnabled: Boolean = false,
    onCancel: (() -> Unit)? = null,
) {
    val uriHandler = LocalUriHandler.current

    Text(
        text = stringResource(titleRes),
        style = MaterialTheme.typography.titleLarge,
    )
    Text(
        text = stringResource(introRes),
        style = MaterialTheme.typography.bodyMedium,
    )

    Text(
        text = stringResource(R.string.token_instructions_title),
        style = MaterialTheme.typography.titleMedium,
    )
    Text(
        text = stringResource(R.string.token_instruction_1),
        style = MaterialTheme.typography.bodyMedium,
    )
    TextButton(
        enabled = !busy,
        onClick = { uriHandler.openUri(VRM_PORTAL_URL) },
    ) {
        Text(stringResource(R.string.token_open_portal))
    }
    Text(
        text = stringResource(R.string.token_instruction_2),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        text = stringResource(R.string.token_instruction_3),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        text = stringResource(R.string.token_instruction_4),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        text = stringResource(R.string.token_revoke_hint),
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        text = stringResource(R.string.token_independence_hint),
        style = MaterialTheme.typography.bodySmall,
    )

    if (inputErrorRes != null) {
        Text(
            text = stringResource(inputErrorRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }

    OutlinedTextField(
        value = tokenInput,
        onValueChange = onTokenInputChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = !busy,
        singleLine = true,
        label = { Text(stringResource(R.string.token_input_label)) },
        supportingText = { Text(stringResource(R.string.token_input_hint)) },
    )

    Button(
        onClick = onConfirm,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.padding(end = 12.dp),
                strokeWidth = 2.dp,
            )
            Text(stringResource(R.string.token_checking))
        } else {
            Text(stringResource(confirmLabelRes))
        }
    }

    if (onCancel != null) {
        OutlinedButton(
            onClick = onCancel,
            enabled = cancelEnabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.token_cancel))
        }
    }
}

@Composable
private fun ManageContent(
    busy: Boolean,
    onReplace: () -> Unit,
    onDelete: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    Text(
        text = stringResource(R.string.token_manage_title),
        style = MaterialTheme.typography.titleLarge,
    )
    Text(
        text = stringResource(R.string.token_manage_text),
        style = MaterialTheme.typography.bodyMedium,
    )
    Button(
        onClick = onReplace,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.token_replace))
    }
    OutlinedButton(
        onClick = onDelete,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(R.string.token_delete),
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (onBack != null) {
        OutlinedButton(
            onClick = onBack,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.token_back_to_installations))
        }
    }
}

@StringRes
private fun TokenRejection.messageRes(): Int = when (this) {
    TokenRejection.EMPTY -> R.string.token_error_empty
    TokenRejection.INVALID_TOKEN -> R.string.token_error_invalid
    TokenRejection.FORBIDDEN -> R.string.token_error_forbidden
    TokenRejection.RATE_LIMITED -> R.string.token_error_rate_limited
    TokenRejection.SERVER_ERROR -> R.string.token_error_server
    TokenRejection.TIMEOUT -> R.string.token_error_timeout
    TokenRejection.OFFLINE -> R.string.token_error_offline
    TokenRejection.INVALID_RESPONSE -> R.string.token_error_unexpected
    TokenRejection.STORAGE_ERROR -> R.string.token_error_storage
}

private const val VRM_PORTAL_URL = "https://vrm.victronenergy.com"
