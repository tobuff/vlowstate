// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.token

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Verschlüsselt den Token mit einem nicht exportierbaren AES-GCM-Schlüssel
 * im Android Keystore. Es gibt bewusst keinen Klartext-Fallback.
 */
class KeystoreTokenCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : TokenCipher {

    override fun encrypt(plaintext: String): String {
        try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            if (iv == null || iv.size != IV_LENGTH) {
                throw TokenCipherException("Keystore hat keine gültige IV geliefert")
            }
            val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            return TokenPayloadCodec.encode(iv, ciphertext)
        } catch (e: TokenCipherException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw TokenCipherException("Verschlüsselung über Android Keystore fehlgeschlagen", e)
        } catch (e: IOException) {
            throw TokenCipherException("Android Keystore nicht verfügbar", e)
        } catch (e: IllegalArgumentException) {
            throw TokenCipherException("Token konnte nicht verschlüsselt werden", e)
        }
    }

    override fun decrypt(ciphertext: String): String {
        val payload = TokenPayloadCodec.decode(ciphertext)
            ?: throw TokenCipherException("Gespeicherte Token-Daten sind ungültig")
        try {
            val key = loadKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, payload.iv))
            val plaintext = cipher.doFinal(payload.ciphertext)
            return String(plaintext, Charsets.UTF_8)
        } catch (e: TokenCipherException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw TokenCipherException("Entschlüsselung über Android Keystore fehlgeschlagen", e)
        } catch (e: IOException) {
            throw TokenCipherException("Android Keystore nicht verfügbar", e)
        } catch (e: IllegalArgumentException) {
            throw TokenCipherException("Gespeicherte Token-Daten sind ungültig", e)
        }
    }

    override fun deleteKey() {
        try {
            val keyStore = keyStore()
            if (keyStore.containsAlias(keyAlias)) {
                keyStore.deleteEntry(keyAlias)
            }
        } catch (e: GeneralSecurityException) {
            // Der Ciphertext wurde bereits entfernt; ein verwaister Schlüssel enthält keinen Token.
        } catch (e: IOException) {
            // Siehe oben: Löschen des Ciphertexts hat Vorrang und ist bereits erfolgt.
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = keyStore()
        val existing = try {
            keyStore.getKey(keyAlias, null) as? SecretKey
        } catch (e: GeneralSecurityException) {
            null
        }
        if (existing != null) return existing

        if (keyStore.containsAlias(keyAlias)) {
            keyStore.deleteEntry(keyAlias)
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun loadKey(): SecretKey {
        val keyStore = keyStore()
        val key = try {
            keyStore.getKey(keyAlias, null) as? SecretKey
        } catch (e: GeneralSecurityException) {
            throw TokenCipherException("Android-Keystore-Schlüssel konnte nicht gelesen werden", e)
        }
        return key ?: throw TokenCipherException("Android-Keystore-Schlüssel fehlt")
    }

    private fun keyStore(): KeyStore {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE)
        keyStore.load(null)
        return keyStore
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "vlowstate_token_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
    }
}
