// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.widget

import android.content.Context
import io.github.tobuff.vlowstate.data.measurements.MeasurementCacheCodec
import io.github.tobuff.vlowstate.data.measurements.MeasurementCacheStorage
import io.github.tobuff.vlowstate.data.token.TokenLoadResult
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.data.vrm.VrmApiResult
import io.github.tobuff.vlowstate.data.vrm.VrmStatsType
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementSeries
import io.github.tobuff.vlowstate.domain.model.MeasurementSnapshot
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
import io.github.tobuff.vlowstate.domain.model.SiteMeasurements
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Art, wie ein Widget-Wert aus der 15-Minuten-Zeitreihe stammt. */
enum class WidgetValueKind {
    /** Wert des letzten vollständig verfügbaren 15-Minuten-Fensters. */
    AVERAGE_15_MIN,

    /** Letzter verfügbarer Wert, weil das erwartete Fenster fehlt. */
    LAST_VALUE,

    /** Kein gültiger Wert vorhanden. */
    UNAVAILABLE,
}

enum class WidgetValueStatus {
    CURRENT,
    STALE,
    UNAVAILABLE,
}

/**
 * Ausgewerteter Widget-Wert. Nicht verfügbare Werte tragen niemals `0.0`;
 * ein echter `0.0`-Messwert bleibt gültig.
 */
data class WidgetValue(
    val value: Double?,
    val kind: WidgetValueKind,
    val status: WidgetValueStatus,
    val windowStartMillis: Long? = null,
    val windowEndMillis: Long? = null,
)

data class WidgetValues(
    val batterySoc: WidgetValue,
    val solarPower: WidgetValue,
    val consumption: WidgetValue,
    val gridImport: WidgetValue,
)

data class WidgetStatsWindow(
    val startMillis: Long,
    val endMillis: Long,
) {
    val startSeconds: Long get() = startMillis / 1000L
    val endSeconds: Long get() = endMillis / 1000L
}

/**
 * Zeitfenster für die Widget-Abfrage: 24 Stunden in 15-Minuten-Buckets,
 * ausgerichtet auf UTC-Viertelstunden. Der rechte Rand ist der Beginn der
 * aktuell laufenden Viertelstunde; dadurch enthält die Abfrage nur
 * vollständige Buckets.
 */
object WidgetWindow {
    const val BUCKET_MILLIS: Long = 15L * 60L * 1000L
    const val BUCKET_SECONDS: Long = 15L * 60L
    private const val BUCKETS_PER_DAY = 96
    const val QUERY_DURATION_MILLIS: Long = BUCKETS_PER_DAY * BUCKET_MILLIS

    fun windowFor(nowMillis: Long): WidgetStatsWindow {
        val alignedEnd = floorBucket(nowMillis)
        return WidgetStatsWindow(
            startMillis = alignedEnd - QUERY_DURATION_MILLIS,
            endMillis = alignedEnd,
        )
    }

    /** Beginn des letzten zum Zeitpunkt [nowMillis] vollständig abgeschlossenen Buckets. */
    fun expectedBucketStart(nowMillis: Long): Long = floorBucket(nowMillis) - BUCKET_MILLIS

    fun floorBucket(millis: Long): Long = millis - Math.floorMod(millis, BUCKET_MILLIS)
}

/**
 * Reine Auswertung der Widget-Werte aus `/stats`-15-Minuten-Reihen.
 *
 * - Bevorzugt den Mittelwert des letzten vollständig verfügbaren Buckets
 *   (`AVERAGE_15_MIN`); fehlt dieser Punkt, wird der letzte vollständige
 *   verfügbare Punkt als `LAST_VALUE` gekennzeichnet.
 * - Noch laufende Buckets werden ignoriert; fehlende Punkte werden niemals
 *   mit `0` aufgefüllt.
 * - Akzeptiert ausschließlich 15-Minuten-Mittel aus `VRM_STATS`; REST-Live-
 *   oder MQTT-Werte werden nicht als Widget-Mittel ausgegeben.
 * - Netzbezug wird aus `grid_history_from` (kWh je 15-Minuten-Bucket) in
 *   mittlere Bezugsleistung umgerechnet: `kWh / 0,25 h * 1000 = kWh * 4000 W`.
 * - Die Aktualität bezieht sich auf das Ende des Buckets; älter als
 *   `maxAgeMillis` gilt als `STALE`.
 */
object WidgetMetricsCalculator {
    const val DEFAULT_MAX_AGE_MILLIS: Long = 45L * 60L * 1000L
    private const val GRID_IMPORT_POWER_FACTOR: Double = 4000.0
    private val unavailable = WidgetValue(
        value = null,
        kind = WidgetValueKind.UNAVAILABLE,
        status = WidgetValueStatus.UNAVAILABLE,
    )

    fun compute(
        snapshot: MeasurementSnapshot,
        nowMillis: Long,
        maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS,
    ): WidgetValues {
        require(maxAgeMillis >= 0L)
        val expectedBucketStart = WidgetWindow.expectedBucketStart(nowMillis)
        return WidgetValues(
            batterySoc = metric(
                series = snapshot.series[DataPoint.BATTERY_SOC],
                dataPoint = DataPoint.BATTERY_SOC,
                expectedBucketStart = expectedBucketStart,
                nowMillis = nowMillis,
                maxAgeMillis = maxAgeMillis,
            ),
            solarPower = metric(
                series = snapshot.series[DataPoint.PV_POWER],
                dataPoint = DataPoint.PV_POWER,
                expectedBucketStart = expectedBucketStart,
                nowMillis = nowMillis,
                maxAgeMillis = maxAgeMillis,
            ),
            consumption = metric(
                series = snapshot.series[DataPoint.CONSUMPTION],
                dataPoint = DataPoint.CONSUMPTION,
                expectedBucketStart = expectedBucketStart,
                nowMillis = nowMillis,
                maxAgeMillis = maxAgeMillis,
            ),
            gridImport = metric(
                series = snapshot.series[DataPoint.GRID_IMPORT_ENERGY],
                dataPoint = DataPoint.GRID_IMPORT_ENERGY,
                expectedBucketStart = expectedBucketStart,
                nowMillis = nowMillis,
                maxAgeMillis = maxAgeMillis,
                transform = { kWh -> kWh * GRID_IMPORT_POWER_FACTOR },
            ),
        )
    }

    private fun metric(
        series: MeasurementSeries?,
        dataPoint: DataPoint,
        expectedBucketStart: Long,
        nowMillis: Long,
        maxAgeMillis: Long,
        transform: (Double) -> Double = { it },
    ): WidgetValue {
        if (series == null) return unavailable
        if (series.dataPoint != dataPoint) return unavailable
        if (series.kind != MeasurementKind.AVERAGE_15_MIN) return unavailable
        if (series.source != MeasurementSource.VRM_STATS) return unavailable
        if (series.status != DataStatus.CURRENT && series.status != DataStatus.STALE) {
            return unavailable
        }
        val completeEnd = expectedBucketStart + WidgetWindow.BUCKET_MILLIS
        val completePoints = series.points.filter { point ->
            val start = point.timestamp.epochMillis
            start > 0L &&
                start + WidgetWindow.BUCKET_MILLIS <= completeEnd &&
                point.mean.isFinite()
        }
        if (completePoints.isEmpty()) return unavailable

        val expectedPoint = completePoints.firstOrNull {
            it.timestamp.epochMillis == expectedBucketStart
        }
        val selectedPoint = expectedPoint
            ?: completePoints.maxByOrNull { it.timestamp.epochMillis }
            ?: return unavailable
        val kind = if (expectedPoint != null) {
            WidgetValueKind.AVERAGE_15_MIN
        } else {
            WidgetValueKind.LAST_VALUE
        }
        val transformed = transform(selectedPoint.mean)
        if (!transformed.isFinite()) return unavailable
        val windowStart = selectedPoint.timestamp.epochMillis
        val windowEnd = windowStart + WidgetWindow.BUCKET_MILLIS
        val status = if (nowMillis - windowEnd <= maxAgeMillis) {
            WidgetValueStatus.CURRENT
        } else {
            WidgetValueStatus.STALE
        }
        return WidgetValue(
            value = transformed,
            kind = kind,
            status = status,
            windowStartMillis = windowStart,
            windowEndMillis = windowEnd,
        )
    }
}

/** Widget-Typen, die dieselbe gemeinsame Aktualisierung nutzen. */
enum class WidgetType {
    BATTERY,
    SOLAR,
    ENERGY_OVERVIEW,
}

data class ActiveWidget(
    val type: WidgetType,
    val appWidgetId: Int,
)

/**
 * Ein Datenabruf pro Anlage und Zyklus. Mehrere Widgets derselben Anlage
 * teilen sich den Abruf; `needsGridImport` ist nur gesetzt, wenn mindestens
 * ein Energieübersicht-Widget für die Anlage aktiv ist.
 */
data class WidgetSitePlan(
    val siteId: Long,
    val needsGridImport: Boolean,
)

object WidgetUpdatePlan {
    fun build(
        activeWidgets: List<ActiveWidget>,
        assignedSiteIdOf: (Int) -> Long?,
        selectedSiteId: Long?,
    ): List<WidgetSitePlan> {
        val selected = selectedSiteId?.takeIf { it > 0L }
        val grouped = linkedMapOf<Long, MutableSet<WidgetType>>()
        for (widget in activeWidgets) {
            if (widget.appWidgetId <= 0) continue
            val assigned = assignedSiteIdOf(widget.appWidgetId)?.takeIf { it > 0L }
            val siteId = assigned ?: selected ?: continue
            grouped.getOrPut(siteId) { mutableSetOf() }.add(widget.type)
        }
        return grouped.map { (siteId, types) ->
            WidgetSitePlan(
                siteId = siteId,
                needsGridImport = WidgetType.ENERGY_OVERVIEW in types,
            )
        }
    }
}

interface WidgetAssignmentStorage {
    fun readSiteId(appWidgetId: Int): Long?

    /** Speichert eine feste Anlage; `null` entfernt die Zuordnung (Standardanlage). */
    fun writeSiteId(appWidgetId: Int, siteId: Long?): Boolean

    fun clearSiteId(appWidgetId: Int)
}

/**
 * Private Zuordnung Widget-ID → Anlagen-ID. Die Standardanlage wird nicht
 * dupliziert, sondern über die bestehende Anlagenauswahl der App aufgelöst.
 */
class SharedPreferencesWidgetAssignmentStorage(context: Context) : WidgetAssignmentStorage {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)

    override fun readSiteId(appWidgetId: Int): Long? {
        if (appWidgetId <= 0) return null
        if (!prefs.contains(key(appWidgetId))) return null
        return prefs.getLong(key(appWidgetId), INVALID_SITE_ID).takeIf { it > 0L }
    }

    @Suppress("ApplySharedPref")
    override fun writeSiteId(appWidgetId: Int, siteId: Long?): Boolean {
        if (appWidgetId <= 0) return false
        if (siteId != null && siteId <= 0L) return false
        val editor = prefs.edit()
        if (siteId == null) {
            editor.remove(key(appWidgetId))
        } else {
            editor.putLong(key(appWidgetId), siteId)
        }
        return editor.commit()
    }

    override fun clearSiteId(appWidgetId: Int) {
        if (appWidgetId <= 0) return
        prefs.edit().remove(key(appWidgetId)).apply()
    }

    private fun key(appWidgetId: Int): String = "$KEY_PREFIX$appWidgetId"

    companion object {
        const val PREFS_FILE_NAME: String = "vlowstate_widget_assignment"
        private const val KEY_PREFIX = "site_"
        private const val INVALID_SITE_ID = -1L
    }
}

/**
 * Gemeinsamer, rein lesender Widget-Datenabruf über `/stats` mit
 * `interval=15mins`. Es wird pro Anlage und Zyklus höchstens ein Venus- und
 * bei Bedarf ein Live-Feed-Abruf ausgeführt. Der Cache verwendet denselben
 * Codec und dieselbe Speichergrenze wie der Messwert-Cache der App
 * (`MeasurementCacheCodec`, Version 3), aber eine eigene private Datei.
 * Fehler lassen den zuletzt erfolgreichen Cache unverändert; Zugangsdaten
 * werden weder gespeichert noch protokolliert.
 */
class WidgetDataRepository(
    private val tokenRepository: TokenRepository,
    private val cacheStorage: MeasurementCacheStorage,
    private val apiClientFactory: (String) -> VrmApiClient = { token -> VrmApiClient(token) },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val freshnessMaxAgeMillis: Long = WidgetMetricsCalculator.DEFAULT_MAX_AGE_MILLIS,
) {
    private val mutex = Mutex()

    init {
        require(freshnessMaxAgeMillis >= 0L)
    }

    fun readCached(siteId: Long): SiteMeasurements? {
        if (siteId <= 0L) return null
        return try {
            val raw = cacheStorage.read(siteId) ?: return null
            MeasurementCacheCodec.decode(siteId, raw)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Aktualisiert die 15-Minuten-Reihen einer Anlage. Liefert `true`, wenn
     * ein neuer Stand gespeichert wurde. Bei einem Venus-Fehler bleibt der
     * bestehende Cache vollständig erhalten und der Aufruf liefert `false`.
     */
    suspend fun refresh(siteId: Long, includeGridImport: Boolean): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            refreshLocked(siteId, includeGridImport)
        }
    }

    private suspend fun refreshLocked(siteId: Long, includeGridImport: Boolean): Boolean {
        if (siteId <= 0L) return false
        val token = when (val loaded = tokenRepository.loadToken()) {
            TokenLoadResult.Absent,
            TokenLoadResult.Unreadable,
            -> return false
            is TokenLoadResult.Available -> loaded.token
        }
        val nowMillis = clock()
        val window = WidgetWindow.windowFor(nowMillis)
        if (window.startSeconds <= 0L || window.endSeconds <= window.startSeconds) {
            return false
        }
        val client = try {
            apiClientFactory(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }

        val venusSnapshot = try {
            when (
                val result = client.getStats(
                    idSite = siteId,
                    startSeconds = window.startSeconds,
                    endSeconds = window.endSeconds,
                    type = VrmStatsType.VENUS,
                )
            ) {
                is VrmApiResult.Success -> result.value
                is VrmApiResult.Failure -> return false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }

        val existing = readCached(siteId)
        val existingGrid = existing?.snapshot?.series?.get(DataPoint.GRID_IMPORT_ENERGY)
        val gridSeries = if (!includeGridImport) {
            existingGrid
        } else {
            val liveFeed = try {
                when (
                    val result = client.getStats(
                        idSite = siteId,
                        startSeconds = window.startSeconds,
                        endSeconds = window.endSeconds,
                        type = VrmStatsType.LIVE_FEED,
                    )
                ) {
                    is VrmApiResult.Success -> result.value
                    is VrmApiResult.Failure -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val freshGrid = liveFeed?.series?.get(DataPoint.GRID_IMPORT_ENERGY)
            if (freshGrid != null && freshGrid.hasUsablePoints()) freshGrid else existingGrid ?: freshGrid
        }

        val series = linkedMapOf<DataPoint, MeasurementSeries>()
        for (point in WIDGET_VENUS_POINTS) {
            val fresh = venusSnapshot.series[point]
            val previous = existing?.snapshot?.series?.get(point)
            val selected = if (fresh != null && fresh.hasUsablePoints()) {
                fresh
            } else {
                previous ?: fresh
            }
            if (selected != null) series[point] = selected
        }
        if (gridSeries != null) series[DataPoint.GRID_IMPORT_ENERGY] = gridSeries

        val merged = SiteMeasurements(
            siteId = siteId,
            snapshot = MeasurementSnapshot(series = series),
            fetchedAt = Timestamp.fromMillis(nowMillis),
            freshnessMaxAgeMillis = freshnessMaxAgeMillis,
        )
        return try {
            cacheStorage.write(siteId, MeasurementCacheCodec.encode(merged))
        } catch (e: Exception) {
            false
        }
    }

    private fun MeasurementSeries.hasUsablePoints(): Boolean =
        (status == DataStatus.CURRENT || status == DataStatus.STALE) && points.isNotEmpty()

    companion object {
        const val PREFS_FILE_NAME: String = "vlowstate_widget_stats"
        private val WIDGET_VENUS_POINTS = listOf(
            DataPoint.BATTERY_SOC,
            DataPoint.PV_POWER,
            DataPoint.CONSUMPTION,
        )
    }
}
