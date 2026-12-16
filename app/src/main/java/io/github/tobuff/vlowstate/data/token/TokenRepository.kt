// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.token

sealed interface TokenLoadResult {
    data object Absent : TokenLoadResult
    data class Available(val token: String) : TokenLoadResult
    data object Unreadable : TokenLoadResult
}

enum class TokenPresence {
    ABSENT,
    PRESENT,
    UNREADABLE,
}

/**
 * Verwaltet den verschlüsselten Access Token. Klartext wird nur für die
 * Verschlüsselung bzw. Entschlüsselung kurzzeitig im Speicher gehalten und
 * niemals in Fehlermeldungen oder Logs geschrieben.
 */
class TokenRepository(
    private val cipher: TokenCipher,
    private val storage: TokenStorage,
) {
    fun loadToken(): TokenLoadResult {
        val ciphertext = try {
            storage.readCiphertext()
        } catch (e: Exception) {
            return TokenLoadResult.Unreadable
        }
        if (ciphertext.isNullOrBlank()) {
            return TokenLoadResult.Absent
        }
        return try {
            TokenLoadResult.Available(cipher.decrypt(ciphertext))
        } catch (e: Exception) {
            // Kein Klartext-Fallback: unlesbare Daten werden entfernt und
            // der Nutzer muss den Token kontrolliert neu eingeben.
            runCatching { storage.clearCiphertext() }
            TokenLoadResult.Unreadable
        }
    }

    fun checkTokenPresence(): TokenPresence = when (loadToken()) {
        TokenLoadResult.Absent -> TokenPresence.ABSENT
        is TokenLoadResult.Available -> TokenPresence.PRESENT
        TokenLoadResult.Unreadable -> TokenPresence.UNREADABLE
    }

    fun saveToken(token: String): Boolean {
        if (token.isBlank()) return false
        return try {
            val ciphertext = cipher.encrypt(token)
            storage.writeCiphertext(ciphertext)
        } catch (e: Exception) {
            // Keystore-/Speicherfehler: niemals auf Klartext ausweichen.
            false
        }
    }

    fun deleteToken(): Boolean {
        val cleared = runCatching { storage.clearCiphertext() }.getOrDefault(false)
        runCatching { cipher.deleteKey() }
        return cleared
    }
}
