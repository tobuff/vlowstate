// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.energy

import android.content.Context
import io.github.tobuff.vlowstate.data.token.TokenLoadResult
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.data.vrm.VrmApiResult
import io.github.tobuff.vlowstate.data.vrm.VrmStatsType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** Quelle für die Tages- und 24-h-Energieauswertung einer Anlage. */
fun interface EnergySummarySource {
    suspend fun load(siteId: Long, zoneId: ZoneId): EnergySummary?
}

/**
 * Lädt ausschließlich lesend `GET /installations/{idSite}/stats` mit
 * `type=live_feed` und `interval=15mins` für ein Fenster, das die lokale
 * Mitternacht und die letzten 24 Stunden abdeckt. Es wird kein periodisches
 * Polling betrieben; Fehler liefern `null` und niemals erfundene Nullwerte.
 */
class VrmEnergySummaryRepository(
    private val tokenRepository: TokenRepository,
    private val apiClientFactory: (String) -> VrmApiClient = { token -> VrmApiClient(token) },
    private val clock: () -> Long = { System.currentTimeMillis() },
) : EnergySummarySource {
    override suspend fun load(siteId: Long, zoneId: ZoneId): EnergySummary? =
        withContext(Dispatchers.IO) {
            if (siteId <= 0L) return@withContext null
            val token = when (val loaded = tokenRepository.loadToken()) {
                TokenLoadResult.Absent,
                TokenLoadResult.Unreadable,
                -> return@withContext null
                is TokenLoadResult.Available -> loaded.token
            }
            val client = try {
                apiClientFactory(token)
            } catch (e: Exception) {
                return@withContext null
            }
            val nowMillis = clock()
            val window = EnergySummaryCalculator.windowFor(nowMillis, zoneId)
            if (window.startSeconds <= 0L || window.endSeconds <= window.startSeconds) {
                return@withContext null
            }
            try {
                when (
                    val result = client.getStats(
                        idSite = siteId,
                        startSeconds = window.startSeconds,
                        endSeconds = window.endSeconds,
                        type = VrmStatsType.LIVE_FEED,
                    )
                ) {
                    is VrmApiResult.Success -> EnergySummaryCalculator.summarise(
                        snapshot = result.value,
                        nowMillis = nowMillis,
                        zoneId = zoneId,
                    )
                    is VrmApiResult.Failure -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
}

interface EnergySummaryRangeStorage {
    fun read(): EnergySummaryRange?
    fun write(range: EnergySummaryRange): Boolean
}

/** Merkt sich die zuletzt gewählte Anzeige (seit 0:00 / letzte 24 h). */
class SharedPreferencesEnergySummaryRangeStorage(context: Context) : EnergySummaryRangeStorage {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)

    override fun read(): EnergySummaryRange? = when (prefs.getString(KEY_RANGE, null)) {
        EnergySummaryRange.SINCE_MIDNIGHT.name -> EnergySummaryRange.SINCE_MIDNIGHT
        EnergySummaryRange.LAST_24_HOURS.name -> EnergySummaryRange.LAST_24_HOURS
        else -> null
    }

    override fun write(range: EnergySummaryRange): Boolean {
        prefs.edit().putString(KEY_RANGE, range.name).apply()
        return true
    }

    companion object {
        const val PREFS_FILE_NAME: String = "vlowstate_energy_summary"
        private const val KEY_RANGE = "range"
    }
}
