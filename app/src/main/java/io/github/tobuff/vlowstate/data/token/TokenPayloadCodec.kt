// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.token

import java.util.Base64

internal data class TokenPayload(
    val iv: ByteArray,
    val ciphertext: ByteArray,
)

/**
 * Serialisiert Version, Nonce/IV und Ciphertext als Base64 für die Ablage.
 *
 * Format (vor Base64): [Version 1 Byte][IV 12 Bytes][Ciphertext inkl. GCM-Tag].
 */
internal object TokenPayloadCodec {
    private const val VERSION: Byte = 1
    private const val IV_LENGTH = 12
    private const val MIN_CIPHERTEXT_LENGTH = 16

    fun encode(iv: ByteArray, ciphertext: ByteArray): String {
        require(iv.size == IV_LENGTH) { "Ungültige IV-Länge" }
        require(ciphertext.isNotEmpty()) { "Leerer Ciphertext" }
        val payload = ByteArray(1 + iv.size + ciphertext.size)
        payload[0] = VERSION
        iv.copyInto(payload, destinationOffset = 1)
        ciphertext.copyInto(payload, destinationOffset = 1 + iv.size)
        return Base64.getEncoder().withoutPadding().encodeToString(payload)
    }

    fun decode(encoded: String): TokenPayload? {
        val bytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (bytes.size < 1 + IV_LENGTH + MIN_CIPHERTEXT_LENGTH) return null
        if (bytes[0] != VERSION) return null
        val iv = bytes.copyOfRange(1, 1 + IV_LENGTH)
        val ciphertext = bytes.copyOfRange(1 + IV_LENGTH, bytes.size)
        return TokenPayload(iv, ciphertext)
    }
}
