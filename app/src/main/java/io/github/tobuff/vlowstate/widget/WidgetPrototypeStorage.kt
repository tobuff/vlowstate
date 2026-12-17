// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.content.Context

/**
 * Kleiner privater Ablageort für den Widget-Prototyp-Zustand (letzter
 * erfolgreicher Aktualisierungszeitpunkt). Es werden keine Zugangsdaten
 * gespeichert; der Zustand bleibt unabhängig vom App-Prozess erhalten.
 */
class WidgetPrototypeStorage(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)

    fun readLastUpdatedAt(): Long? {
        if (!prefs.contains(KEY_LAST_UPDATED_AT)) return null
        val value = prefs.getLong(KEY_LAST_UPDATED_AT, 0L)
        return value.takeIf { it > 0L }
    }

    @Suppress("ApplySharedPref")
    fun writeLastUpdatedAt(epochMillis: Long): Boolean {
        if (epochMillis <= 0L) return false
        return prefs.edit().putLong(KEY_LAST_UPDATED_AT, epochMillis).commit()
    }

    companion object {
        const val PREFS_FILE_NAME: String = "vlowstate_widget_prototype"
        private const val KEY_LAST_UPDATED_AT = "last_updated_at"
    }
}
