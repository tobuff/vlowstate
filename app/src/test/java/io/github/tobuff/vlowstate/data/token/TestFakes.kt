// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.token

import java.util.Base64

class InMemoryTokenStorage(
    var value: String? = null,
    var writeSucceeds: Boolean = true,
    var clearSucceeds: Boolean = true,
) : TokenStorage {
    var writeAttempts: Int = 0
    var clearAttempts: Int = 0

    override fun readCiphertext(): String? = value

    override fun writeCiphertext(ciphertext: String): Boolean {
        writeAttempts++
        if (!writeSucceeds) return false
        value = ciphertext
        return true
    }

    override fun clearCiphertext(): Boolean {
        clearAttempts++
        if (!clearSucceeds) return false
        value = null
        return true
    }
}

/**
 * Testdoppel, das den Klartext nicht wörtlich in den "Ciphertext" schreibt.
 * Die echte Verschlüsselung über Android Keystore wird auf dem Gerät geprüft.
 */
class FakeTokenCipher(
    var failEncrypt: Boolean = false,
    var failDecrypt: Boolean = false,
) : TokenCipher {
    var deleteKeyCalled: Boolean = false

    override fun encrypt(plaintext: String): String {
        if (failEncrypt) throw TokenCipherException("Encrypt failed")
        val bytes = ("v1:" + plaintext).toByteArray(Charsets.UTF_8)
        return "enc:" + Base64.getEncoder().encodeToString(bytes)
    }

    override fun decrypt(ciphertext: String): String {
        if (failDecrypt) throw TokenCipherException("Decrypt failed")
        require(ciphertext.startsWith("enc:"))
        val decoded = String(
            Base64.getDecoder().decode(ciphertext.removePrefix("enc:")),
            Charsets.UTF_8,
        )
        return decoded.removePrefix("v1:")
    }

    override fun deleteKey() {
        deleteKeyCalled = true
    }
}
