// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import kotlin.random.Random

/**
 * Begrenzter exponentieller Backoff mit Jitter.
 *
 * Start 1 s, Faktor 2, Deckel 60 s, Jitter ±20 %. Der Deckel gilt auch für den
 * jitterbehafteten Wert, sodass kein Warteintervall über 60 s entsteht.
 */
class LiveBackoff(
    private val initialMillis: Long = VrmMqttConfig.BACKOFF_INITIAL_MILLIS,
    private val factor: Double = VrmMqttConfig.BACKOFF_FACTOR,
    private val maxMillis: Long = VrmMqttConfig.BACKOFF_MAX_MILLIS,
    private val jitterFraction: Double = VrmMqttConfig.BACKOFF_JITTER_FRACTION,
    private val random: () -> Double = { Random.nextDouble() },
) {
    init {
        require(initialMillis > 0L) { "Initialer Backoff muss positiv sein" }
        require(factor >= 1.0) { "Backoff-Faktor muss mindestens 1 sein" }
        require(maxMillis >= initialMillis) { "Maximaler Backoff darf nicht kleiner als der Startwert sein" }
        require(jitterFraction in 0.0..0.5) { "Jitter muss zwischen 0 und 0.5 liegen" }
    }

    /** [attempt] ist 1-basiert; der erste Wiederverbindungsversuch nutzt [initialMillis]. */
    fun delayMillisForAttempt(attempt: Int): Long {
        require(attempt >= 1) { "Versuch muss mindestens 1 sein" }
        var base = initialMillis.toDouble()
        val steps = attempt.coerceAtMost(64)
        for (index in 1 until steps) {
            base = (base * factor).coerceAtMost(maxMillis.toDouble())
        }
        base = base.coerceAtMost(maxMillis.toDouble())
        val jittered = base * (1.0 + (random().coerceIn(0.0, 1.0) * 2.0 - 1.0) * jitterFraction)
        return jittered.toLong().coerceIn(0L, maxMillis)
    }
}
