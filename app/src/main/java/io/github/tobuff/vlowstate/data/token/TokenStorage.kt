// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.token

import android.content.Context

interface TokenStorage {
    fun readCiphertext(): String?
    fun writeCiphertext(ciphertext: String): Boolean
    fun clearCiphertext(): Boolean
}

/**
 * Speichert ausschließlich den Base64-kodierten Ciphertext in den privaten
 * SharedPreferences der App. Die Datei ist von Backups und Geräteübertragung
 * ausgeschlossen (siehe res/xml/backup_rules.xml und data_extraction_rules.xml).
 */
class SharedPreferencesTokenStorage(context: Context) : TokenStorage {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun readCiphertext(): String? = prefs.getString(KEY_TOKEN_CIPHERTEXT, null)

    @Suppress("ApplySharedPref")
    override fun writeCiphertext(ciphertext: String): Boolean =
        prefs.edit().putString(KEY_TOKEN_CIPHERTEXT, ciphertext).commit()

    @Suppress("ApplySharedPref")
    override fun clearCiphertext(): Boolean =
        prefs.edit().remove(KEY_TOKEN_CIPHERTEXT).commit()

    companion object {
        const val PREFS_NAME: String = "vlowstate_token"
        const val PREFS_FILE_NAME: String = "$PREFS_NAME.xml"
        const val KEY_TOKEN_CIPHERTEXT: String = "token_ciphertext"
    }
}
