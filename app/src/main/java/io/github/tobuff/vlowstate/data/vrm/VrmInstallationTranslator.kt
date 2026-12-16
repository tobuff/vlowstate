// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.vrm

import io.github.tobuff.vlowstate.domain.model.Installation
import io.github.tobuff.vlowstate.domain.model.Timestamp

/**
 * Übersetzt eine Anlage aus der VRM-Antwort in das interne Modell.
 * `last_timestamp` der Anlagenliste ist in Sekunden angegeben und wird über
 * [Timestamp.fromSeconds] eindeutig in Millisekunden umgerechnet.
 */
fun VrmInstallation.toDomain(): Installation = Installation(
    id = idSite,
    name = name,
    accessLevel = accessLevel,
    timezone = timezone?.takeIf { it.isNotBlank() },
    lastDataTimestamp = lastTimestamp?.takeIf { it > 0L }?.let { Timestamp.fromSeconds(it) },
    hasMains = hasMains.toOptionalBoolean(),
    hasGenerator = hasGenerator.toOptionalBoolean(),
)

private fun Int?.toOptionalBoolean(): Boolean? = when (this) {
    1 -> true
    0 -> false
    else -> null
}
