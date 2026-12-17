// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class EnergySummaryRefreshTest {
    @Test
    fun intervalIsOneMinute() {
        assertEquals(60_000L, EnergySummaryRefresh.INTERVAL_MILLIS)
    }

    @Test
    fun refresherRepeatsUntilCancelled() = runBlocking {
        val counter = AtomicInteger(0)
        val job = launch {
            EnergySummaryRefresher(intervalMillis = 10L).run {
                counter.incrementAndGet()
            }
        }
        delay(80)
        job.cancelAndJoin()
        val stoppedAt = counter.get()
        assertTrue(stoppedAt >= 2)
        delay(60)
        assertEquals(stoppedAt, counter.get())
    }
}
