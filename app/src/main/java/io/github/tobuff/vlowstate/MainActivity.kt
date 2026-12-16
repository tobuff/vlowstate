// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.tobuff.vlowstate.data.token.KeystoreTokenCipher
import io.github.tobuff.vlowstate.data.token.SharedPreferencesTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.token.TokenSetupCoordinator
import io.github.tobuff.vlowstate.ui.theme.VlowstateTheme
import io.github.tobuff.vlowstate.ui.token.TokenSetupApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = TokenRepository(
            cipher = KeystoreTokenCipher(),
            storage = SharedPreferencesTokenStorage(applicationContext),
        )
        val coordinator = TokenSetupCoordinator(repository = repository)
        setContent {
            VlowstateTheme {
                TokenSetupApp(coordinator = coordinator)
            }
        }
    }
}
