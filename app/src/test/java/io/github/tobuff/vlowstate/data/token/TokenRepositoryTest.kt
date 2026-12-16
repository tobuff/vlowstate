// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.token

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class TokenRepositoryTest {
    private val token = "test-token-abcdef-123456"

    @Test
    fun saveAndLoad_returnsTokenAfterRepositoryRecreation() {
        val storage = InMemoryTokenStorage()
        val cipher = FakeTokenCipher()
        val first = TokenRepository(cipher, storage)

        assertTrue(first.saveToken(token))

        // Simulation eines App-Neustarts: neues Repository, gleiche Ablage.
        val restarted = TokenRepository(cipher, storage)
        assertEquals(TokenLoadResult.Available(token), restarted.loadToken())
        assertEquals(TokenPresence.PRESENT, restarted.checkTokenPresence())
    }

    @Test
    fun save_storesOnlyCiphertext() {
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)

        assertTrue(repository.saveToken(token))

        val stored = storage.value
        assertTrue(stored != null)
        assertFalse(stored == token)
        assertFalse(stored!!.contains(token))
        assertEquals("enc:" + Base64.getEncoder().encodeToString(("v1:$token").toByteArray()), stored)
    }

    @Test
    fun load_withoutStoredData_returnsAbsent() {
        val repository = TokenRepository(FakeTokenCipher(), InMemoryTokenStorage())

        assertEquals(TokenLoadResult.Absent, repository.loadToken())
        assertEquals(TokenPresence.ABSENT, repository.checkTokenPresence())
    }

    @Test
    fun load_withDecryptFailure_clearsCiphertextAndReturnsUnreadable() {
        val storage = InMemoryTokenStorage(value = "enc:kaputt")
        val cipher = FakeTokenCipher(failDecrypt = true)
        val repository = TokenRepository(cipher, storage)

        assertEquals(TokenLoadResult.Unreadable, repository.loadToken())

        assertNull(storage.value)
        assertEquals(1, storage.clearAttempts)
        assertFalse(storage.value?.contains(token) == true)
    }

    @Test
    fun save_withEncryptionFailure_storesNothing() {
        val storage = InMemoryTokenStorage()
        val cipher = FakeTokenCipher(failEncrypt = true)
        val repository = TokenRepository(cipher, storage)

        assertFalse(repository.saveToken(token))

        assertNull(storage.value)
        assertEquals(0, storage.writeAttempts)
    }

    @Test
    fun save_withStorageFailure_returnsFalse() {
        val storage = InMemoryTokenStorage(writeSucceeds = false)
        val repository = TokenRepository(FakeTokenCipher(), storage)

        assertFalse(repository.saveToken(token))

        assertNull(storage.value)
        assertEquals(1, storage.writeAttempts)
    }

    @Test
    fun save_blankToken_isRejectedWithoutWrite() {
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)

        assertFalse(repository.saveToken("   "))

        assertNull(storage.value)
        assertEquals(0, storage.writeAttempts)
    }

    @Test
    fun replaceToken_overwritesOldCiphertext() {
        val storage = InMemoryTokenStorage()
        val repository = TokenRepository(FakeTokenCipher(), storage)

        assertTrue(repository.saveToken("old-token-value"))
        val oldCiphertext = storage.value
        assertTrue(repository.saveToken("new-token-value"))

        assertFalse(oldCiphertext == storage.value)
        assertEquals(TokenLoadResult.Available("new-token-value"), repository.loadToken())
        assertFalse(storage.value.orEmpty().contains("old-token-value"))
        assertFalse(storage.value.orEmpty().contains("new-token-value"))
    }

    @Test
    fun deleteToken_clearsCiphertextAndDeletesKey() {
        val storage = InMemoryTokenStorage()
        val cipher = FakeTokenCipher()
        val repository = TokenRepository(cipher, storage)
        assertTrue(repository.saveToken(token))

        assertTrue(repository.deleteToken())

        assertNull(storage.value)
        assertTrue(cipher.deleteKeyCalled)
        assertEquals(TokenLoadResult.Absent, repository.loadToken())
    }

    @Test
    fun deleteToken_withStorageFailure_returnsFalseButDeletesKey() {
        val storage = InMemoryTokenStorage()
        val cipher = FakeTokenCipher()
        val repository = TokenRepository(cipher, storage)
        assertTrue(repository.saveToken(token))
        storage.clearSucceeds = false

        assertFalse(repository.deleteToken())

        assertTrue(cipher.deleteKeyCalled)
    }

    @Test
    fun payloadCodec_roundTripsIvAndCiphertext() {
        val iv = ByteArray(12) { (it + 1).toByte() }
        val ciphertext = ByteArray(32) { (it + 7).toByte() }

        val encoded = TokenPayloadCodec.encode(iv, ciphertext)
        val decoded = TokenPayloadCodec.decode(encoded)

        assertTrue(decoded != null)
        assertArrayEquals(iv, decoded!!.iv)
        assertArrayEquals(ciphertext, decoded.ciphertext)
        assertFalse(encoded.contains(token))
    }

    @Test
    fun payloadCodec_rejectsMalformedData() {
        assertNull(TokenPayloadCodec.decode("kein-base64!!!"))
        assertNull(TokenPayloadCodec.decode(Base64.getEncoder().encodeToString(ByteArray(5))))

        val iv = ByteArray(12) { 1 }
        val ciphertext = ByteArray(16) { 2 }
        val wrongVersion = Base64.getDecoder().decode(TokenPayloadCodec.encode(iv, ciphertext))
        wrongVersion[0] = 2
        assertNull(TokenPayloadCodec.decode(Base64.getEncoder().encodeToString(wrongVersion)))

        val wrongIvLength = ByteArray(1 + 11 + 16) { 1 }
        wrongIvLength[0] = 1
        assertNull(TokenPayloadCodec.decode(Base64.getEncoder().encodeToString(wrongIvLength)))
    }
}
