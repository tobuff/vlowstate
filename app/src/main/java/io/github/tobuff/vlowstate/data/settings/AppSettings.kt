// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class AppLanguage {
    SYSTEM,
    GERMAN,
    ENGLISH;

    fun resolveLocale(systemLocale: Locale): Locale = when (this) {
        // Unterstützt werden Deutsch und Englisch; jede andere Systemsprache
        // fällt ausdrücklich auf Englisch zurück.
        SYSTEM -> if (systemLocale.language.equals("de", ignoreCase = true)) {
            Locale.GERMAN
        } else {
            Locale.ENGLISH
        }
        GERMAN -> Locale.GERMAN
        ENGLISH -> Locale.ENGLISH
    }

    companion object {
        fun fromStored(value: String?): AppLanguage =
            entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

enum class AppTheme {
    SYSTEM,
    LIGHT,
    DARK;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun fromStored(value: String?): AppTheme =
            entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

data class AppSettings(
    val language: AppLanguage = AppLanguage.SYSTEM,
    val theme: AppTheme = AppTheme.SYSTEM,
)

interface AppSettingsStorage {
    fun read(): AppSettings
    fun writeLanguage(language: AppLanguage): Boolean
    fun writeTheme(theme: AppTheme): Boolean
}

/**
 * Speichert ausschließlich Sprache und Darstellung in privaten
 * SharedPreferences. Zugangsdaten werden hier nicht abgelegt.
 */
class SharedPreferencesAppSettingsStorage(context: Context) : AppSettingsStorage {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)

    override fun read(): AppSettings = AppSettings(
        language = AppLanguage.fromStored(prefs.getString(KEY_LANGUAGE, null)),
        theme = AppTheme.fromStored(prefs.getString(KEY_THEME, null)),
    )

    @Suppress("ApplySharedPref")
    override fun writeLanguage(language: AppLanguage): Boolean =
        prefs.edit().putString(KEY_LANGUAGE, language.name).commit()

    @Suppress("ApplySharedPref")
    override fun writeTheme(theme: AppTheme): Boolean =
        prefs.edit().putString(KEY_THEME, theme.name).commit()

    companion object {
        const val PREFS_FILE_NAME: String = "vlowstate_settings"
        const val KEY_LANGUAGE: String = "language"
        const val KEY_THEME: String = "theme"
    }
}

class AppSettingsRepository(
    private val storage: AppSettingsStorage,
) {
    private val _settings = MutableStateFlow(
        runCatching { storage.read() }.getOrDefault(AppSettings()),
    )
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun language(): AppLanguage = _settings.value.language
    fun theme(): AppTheme = _settings.value.theme

    fun setLanguage(language: AppLanguage): Boolean {
        val saved = runCatching { storage.writeLanguage(language) }.getOrDefault(false)
        if (saved) {
            _settings.value = _settings.value.copy(language = language)
        }
        return saved
    }

    fun setTheme(theme: AppTheme): Boolean {
        val saved = runCatching { storage.writeTheme(theme) }.getOrDefault(false)
        if (saved) {
            _settings.value = _settings.value.copy(theme = theme)
        }
        return saved
    }
}
