// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AppSettingsTest {
    private class FakeSettingsStorage(
        initial: AppSettings = AppSettings(),
    ) : AppSettingsStorage {
        var stored: AppSettings = initial
        var failWrites: Boolean = false

        override fun read(): AppSettings = stored

        override fun writeLanguage(language: AppLanguage): Boolean {
            if (failWrites) return false
            stored = stored.copy(language = language)
            return true
        }

        override fun writeTheme(theme: AppTheme): Boolean {
            if (failWrites) return false
            stored = stored.copy(theme = theme)
            return true
        }
    }

    @Test
    fun defaultsAreSystemLanguageAndSystemTheme() {
        val repository = AppSettingsRepository(FakeSettingsStorage())
        assertEquals(AppLanguage.SYSTEM, repository.language())
        assertEquals(AppTheme.SYSTEM, repository.theme())
    }

    @Test
    fun languageAndThemePersistAcrossRepositoryRecreation() {
        val storage = FakeSettingsStorage()
        val repository = AppSettingsRepository(storage)

        assertTrue(repository.setLanguage(AppLanguage.ENGLISH))
        assertTrue(repository.setTheme(AppTheme.DARK))
        assertEquals(AppLanguage.ENGLISH, repository.language())
        assertEquals(AppTheme.DARK, repository.theme())

        val recreated = AppSettingsRepository(storage)
        assertEquals(AppLanguage.ENGLISH, recreated.language())
        assertEquals(AppTheme.DARK, recreated.theme())
    }

    @Test
    fun unknownStoredValuesFallBackToSystem() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStored(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStored("FRENCH"))
        assertEquals(AppTheme.SYSTEM, AppTheme.fromStored(null))
        assertEquals(AppTheme.SYSTEM, AppTheme.fromStored("BLUE"))
    }

    @Test
    fun writeFailureKeepsPreviousSettings() {
        val storage = FakeSettingsStorage(initial = AppSettings(AppLanguage.GERMAN, AppTheme.LIGHT))
        val repository = AppSettingsRepository(storage)
        storage.failWrites = true

        assertFalse(repository.setLanguage(AppLanguage.ENGLISH))
        assertFalse(repository.setTheme(AppTheme.DARK))
        assertEquals(AppLanguage.GERMAN, repository.language())
        assertEquals(AppTheme.LIGHT, repository.theme())
    }

    @Test
    fun languageResolvesExplicitLocalesAndSystemLocale() {
        assertEquals(Locale.GERMAN, AppLanguage.GERMAN.resolveLocale(Locale.US))
        assertEquals(Locale.ENGLISH, AppLanguage.ENGLISH.resolveLocale(Locale.GERMANY))
        assertEquals(Locale.GERMAN, AppLanguage.SYSTEM.resolveLocale(Locale.GERMANY))
        assertEquals(Locale.GERMAN, AppLanguage.SYSTEM.resolveLocale(Locale("de", "AT")))
        assertEquals(Locale.ENGLISH, AppLanguage.SYSTEM.resolveLocale(Locale.US))
    }

    @Test
    fun unsupportedSystemLanguagesFallBackToEnglish() {
        assertEquals(Locale.ENGLISH, AppLanguage.SYSTEM.resolveLocale(Locale.FRANCE))
        assertEquals(Locale.ENGLISH, AppLanguage.SYSTEM.resolveLocale(Locale.JAPAN))
        assertEquals(Locale.ENGLISH, AppLanguage.SYSTEM.resolveLocale(Locale("tr", "TR")))
        assertEquals(Locale.ENGLISH, AppLanguage.SYSTEM.resolveLocale(Locale.ROOT))
    }

    @Test
    fun themeResolvesSystemLightAndDark() {
        assertTrue(AppTheme.SYSTEM.isDark(systemDark = true))
        assertFalse(AppTheme.SYSTEM.isDark(systemDark = false))
        assertFalse(AppTheme.LIGHT.isDark(systemDark = true))
        assertFalse(AppTheme.LIGHT.isDark(systemDark = false))
        assertTrue(AppTheme.DARK.isDark(systemDark = false))
        assertTrue(AppTheme.DARK.isDark(systemDark = true))
    }
}
