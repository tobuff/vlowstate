// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.installations

import android.content.Context

interface InstallationSelectionStorage {
    fun readSelectedSiteId(): Long?
    fun writeSelectedSiteId(siteId: Long): Boolean
    fun clearSelectedSiteId(): Boolean
}

/**
 * Speichert ausschließlich die vom Nutzer gewählte Anlagen-ID in den privaten
 * SharedPreferences der App. Der Token wird hier nicht abgelegt.
 */
class SharedPreferencesInstallationSelectionStorage(context: Context) : InstallationSelectionStorage {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun readSelectedSiteId(): Long? {
        if (!prefs.contains(KEY_SELECTED_SITE_ID)) return null
        val value = prefs.getLong(KEY_SELECTED_SITE_ID, INVALID_SITE_ID)
        return value.takeIf { it > 0L }
    }

    @Suppress("ApplySharedPref")
    override fun writeSelectedSiteId(siteId: Long): Boolean =
        prefs.edit().putLong(KEY_SELECTED_SITE_ID, siteId).commit()

    @Suppress("ApplySharedPref")
    override fun clearSelectedSiteId(): Boolean =
        prefs.edit().remove(KEY_SELECTED_SITE_ID).commit()

    companion object {
        const val PREFS_NAME: String = "vlowstate_installation"
        const val KEY_SELECTED_SITE_ID: String = "selected_site_id"
        private const val INVALID_SITE_ID: Long = -1L
    }
}
