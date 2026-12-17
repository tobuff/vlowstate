// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.measurements

import android.content.Context

/**
 * Ablage für den zuletzt erfolgreich abgerufenen Messwertstand.
 * Gespeichert werden ausschließlich Messwerte und deren Zeitbezug, niemals
 * Zugangsdaten oder Authentifizierungsheader.
 */
interface MeasurementCacheStorage {
    fun read(siteId: Long): String?
    fun write(siteId: Long, payload: String): Boolean
    fun clear(siteId: Long): Boolean
}

/** Standard für Tests und Aufrufer ohne lokale Cache-Ablage. */
object NoOpMeasurementCacheStorage : MeasurementCacheStorage {
    override fun read(siteId: Long): String? = null
    override fun write(siteId: Long, payload: String): Boolean = false
    override fun clear(siteId: Long): Boolean = false
}

/**
 * Speichert den Cache je Anlage als JSON-Text in privaten SharedPreferences.
 * Es werden keine Zugangsdaten abgelegt; die Datei ist nicht Teil von
 * Backups (`android:allowBackup="false"`).
 */
class SharedPreferencesMeasurementCacheStorage(
    context: Context,
    prefsFileName: String = PREFS_FILE_NAME,
) : MeasurementCacheStorage {
    private val prefs = context.applicationContext
        .getSharedPreferences(prefsFileName, Context.MODE_PRIVATE)

    override fun read(siteId: Long): String? {
        if (siteId <= 0L) return null
        return prefs.getString(key(siteId), null)
    }

    override fun write(siteId: Long, payload: String): Boolean {
        if (siteId <= 0L) return false
        prefs.edit().putString(key(siteId), payload).apply()
        return true
    }

    override fun clear(siteId: Long): Boolean {
        if (siteId <= 0L) return false
        prefs.edit().remove(key(siteId)).apply()
        return true
    }

    private fun key(siteId: Long): String = "$KEY_PREFIX$siteId"

    companion object {
        const val PREFS_FILE_NAME: String = "vlowstate_measurement_cache"
        private const val KEY_PREFIX = "site_"
    }
}
