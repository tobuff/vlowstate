// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.token

class TokenCipherException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Verschlüsselt und entschlüsselt den Access Token.
 *
 * Implementierungen dürfen niemals Klartext-Fallbacks anbieten und keine
 * Zugangsdaten in Fehlermeldungen oder Logs aufnehmen.
 */
interface TokenCipher {
    @Throws(TokenCipherException::class)
    fun encrypt(plaintext: String): String

    @Throws(TokenCipherException::class)
    fun decrypt(ciphertext: String): String

    fun deleteKey()
}
