// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.vrm

import io.github.tobuff.vlowstate.domain.model.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VrmInstallationTranslatorTest {
    @Test
    fun mapsExtendedFieldsIntoDomainModel() {
        val dto = VrmInstallation(
            idSite = 101,
            name = "Beispielanlage",
            accessLevel = 3,
            timezone = "Europe/Berlin",
            lastTimestamp = 1700000000L,
            hasMains = 1,
            hasGenerator = 0,
        )

        val site = dto.toDomain()

        assertEquals(101L, site.id)
        assertEquals("Beispielanlage", site.name)
        assertEquals(3, site.accessLevel)
        assertEquals("Europe/Berlin", site.timezone)
        assertEquals(Timestamp.fromSeconds(1700000000L), site.lastDataTimestamp)
        assertEquals(1_700_000_000_000L, site.lastDataTimestamp?.epochMillis)
        assertEquals(true, site.hasMains)
        assertEquals(false, site.hasGenerator)
    }

    @Test
    fun missingOptionalFieldsAndUnknownFlagsRemainNull() {
        val dto = VrmInstallation(
            idSite = 7,
            name = "",
            timezone = " ",
            lastTimestamp = 0L,
            hasMains = 5,
            hasGenerator = null,
        )

        val site = dto.toDomain()

        assertEquals(7L, site.id)
        assertEquals("", site.name)
        assertNull(site.accessLevel)
        assertNull(site.timezone)
        assertNull(site.lastDataTimestamp)
        assertNull(site.hasMains)
        assertNull(site.hasGenerator)
    }
}
