// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.settings

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

/**
 * Wendet die gewählte App-Sprache ohne Zusatzbibliothek auf Kontexte an
 * (minSdk 26). Aktivitäten und Widgets lesen die Sprache bei jedem Aufbau
 * neu; dadurch wirkt ein Sprachwechsel auch ohne Prozessneustart.
 */
object AppLanguageManager {
    fun wrapContext(base: Context): Context {
        val language = readLanguage(base)
        val locale = language.resolveLocale(systemLocale())
        Locale.setDefault(locale)
        val configuration = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(configuration)
    }

    /** Liefert einen Kontext mit der aktuell gespeicherten App-Sprache. */
    fun localized(context: Context): Context = wrapContext(context)

    fun applyDefaultLocale(language: AppLanguage) {
        Locale.setDefault(language.resolveLocale(systemLocale()))
    }

    fun readLanguage(context: Context): AppLanguage = runCatching {
        val prefs = context.getSharedPreferences(
            SharedPreferencesAppSettingsStorage.PREFS_FILE_NAME,
            Context.MODE_PRIVATE,
        )
        AppLanguage.fromStored(
            prefs.getString(SharedPreferencesAppSettingsStorage.KEY_LANGUAGE, null),
        )
    }.getOrDefault(AppLanguage.SYSTEM)

    private fun systemLocale(): Locale =
        Resources.getSystem().configuration.locales[0] ?: Locale.getDefault()
}
