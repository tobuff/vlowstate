// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.widget

import android.content.Context
import androidx.annotation.StringRes
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.data.widget.WidgetValue
import io.github.tobuff.vlowstate.data.widget.WidgetValueKind
import io.github.tobuff.vlowstate.data.widget.WidgetValueStatus
import io.github.tobuff.vlowstate.data.widget.WidgetValues
import io.github.tobuff.vlowstate.domain.model.DataPoint
import java.time.ZoneId
import java.util.Locale

data class SingleWidgetText(
    val title: String,
    val value: String,
    val detail: String,
    val status: String,
    val isStale: Boolean,
)

data class EnergyRowText(
    val label: String,
    val value: String,
)

data class EnergyOverviewText(
    val title: String,
    val rows: List<EnergyRowText>,
    val detail: String,
    val status: String,
    val isStale: Boolean,
)

private data class MetricText(
    val value: String,
    val detail: String,
    val status: String,
    val isStale: Boolean,
)

/**
 * Bildet ausgewertete Widget-Werte auf lokalisierte Texte ab. Modus,
 * Zeitfenster, Datenalter und Aktualitätsstatus werden immer sichtbar
 * gemacht; „Letzter Wert“ und „Nicht verfügbar“ sind klar von einem
 * 15-Minuten-Mittel unterscheidbar.
 */
object WidgetTextMapper {
    fun waiting(context: Context, title: String): SingleWidgetText = SingleWidgetText(
        title = title,
        value = context.getString(R.string.widget_value_unavailable),
        detail = context.getString(R.string.widget_waiting),
        status = "",
        isStale = false,
    )

    fun noSite(context: Context, title: String): SingleWidgetText = SingleWidgetText(
        title = title,
        value = context.getString(R.string.widget_value_unavailable),
        detail = context.getString(R.string.widget_no_site),
        status = "",
        isStale = false,
    )

    fun single(
        context: Context,
        title: String,
        metric: WidgetValue,
        dataPoint: DataPoint,
        nowMillis: Long,
        zoneId: ZoneId,
        locale: Locale,
    ): SingleWidgetText {
        val text = metricText(context, metric, dataPoint, nowMillis, zoneId, locale)
        return SingleWidgetText(
            title = title,
            value = text.value,
            detail = text.detail,
            status = text.status,
            isStale = text.isStale,
        )
    }

    fun energyOverview(
        context: Context,
        values: WidgetValues,
        nowMillis: Long,
        zoneId: ZoneId,
        locale: Locale,
    ): EnergyOverviewText {
        val solar = metricText(context, values.solarPower, DataPoint.PV_POWER, nowMillis, zoneId, locale)
        val consumption = metricText(
            context,
            values.consumption,
            DataPoint.CONSUMPTION,
            nowMillis,
            zoneId,
            locale,
        )
        val grid = metricText(
            context,
            values.gridImport,
            DataPoint.GRID_IMPORT_ENERGY,
            nowMillis,
            zoneId,
            locale,
        )
        val rows = listOf(
            EnergyRowText(
                rowLabel(context, R.string.widget_energy_row_solar, values.solarPower),
                solar.value,
            ),
            EnergyRowText(
                rowLabel(context, R.string.widget_energy_row_consumption, values.consumption),
                consumption.value,
            ),
            EnergyRowText(
                rowLabel(context, R.string.widget_energy_row_grid_import, values.gridImport),
                grid.value,
            ),
        )
        val metrics = listOf(values.solarPower, values.consumption, values.gridImport)
        val available = metrics.filter {
            it.kind != WidgetValueKind.UNAVAILABLE && it.value != null
        }
        if (available.isEmpty()) {
            return EnergyOverviewText(
                title = context.getString(R.string.widget_energy_title),
                rows = rows,
                detail = context.getString(R.string.widget_mode_unavailable),
                status = context.getString(R.string.widget_no_data),
                isStale = false,
            )
        }
        val reference = available.maxByOrNull { it.windowEndMillis ?: Long.MIN_VALUE } ?: available.first()
        val kinds = available.map { it.kind }.distinct()
        val window = reference.windowStartMillis?.let { start ->
            reference.windowEndMillis?.let { end ->
                WidgetFormatter.formatWindow(start, end, zoneId, locale)
            }
        }
        val detail = when {
            window == null && kinds.size == 1 -> modeLabel(context, kinds.single())
            window == null -> context.getString(R.string.widget_mode_unavailable)
            kinds.size == 1 -> context.getString(
                R.string.widget_detail_with_window,
                modeLabel(context, kinds.single()),
                window,
            )
            else -> window
        }
        val stale = available.any { it.status == WidgetValueStatus.STALE }
        val status = statusText(
            context = context,
            status = if (stale) WidgetValueStatus.STALE else WidgetValueStatus.CURRENT,
            windowEndMillis = reference.windowEndMillis,
            nowMillis = nowMillis,
        )
        return EnergyOverviewText(
            title = context.getString(R.string.widget_energy_title),
            rows = rows,
            detail = detail,
            status = status,
            isStale = stale,
        )
    }

    private fun metricText(
        context: Context,
        metric: WidgetValue,
        dataPoint: DataPoint,
        nowMillis: Long,
        zoneId: ZoneId,
        locale: Locale,
    ): MetricText {
        if (metric.kind == WidgetValueKind.UNAVAILABLE) {
            return MetricText(
                value = context.getString(R.string.widget_value_unavailable),
                detail = context.getString(R.string.widget_mode_unavailable),
                status = context.getString(R.string.widget_no_data),
                isStale = false,
            )
        }
        val value = metric.value?.takeIf { it.isFinite() }?.let { raw ->
            if (dataPoint == DataPoint.BATTERY_SOC) {
                WidgetFormatter.formatBatterySoc(raw, locale)
            } else {
                WidgetFormatter.formatPowerWatts(raw, locale)
            }
        } ?: context.getString(R.string.widget_value_unavailable)
        val mode = modeLabel(context, metric.kind)
        val window = metric.windowStartMillis?.let { start ->
            metric.windowEndMillis?.let { end ->
                WidgetFormatter.formatWindow(start, end, zoneId, locale)
            }
        }
        val detail = if (window == null) {
            mode
        } else {
            context.getString(R.string.widget_detail_with_window, mode, window)
        }
        val stale = metric.status == WidgetValueStatus.STALE
        val status = statusText(
            context = context,
            status = if (stale) WidgetValueStatus.STALE else WidgetValueStatus.CURRENT,
            windowEndMillis = metric.windowEndMillis,
            nowMillis = nowMillis,
        )
        return MetricText(
            value = value,
            detail = detail,
            status = status,
            isStale = stale,
        )
    }

    private fun rowLabel(
        context: Context,
        @StringRes baseRes: Int,
        metric: WidgetValue,
    ): String {
        val base = context.getString(baseRes)
        return when (metric.kind) {
            WidgetValueKind.AVERAGE_15_MIN -> base
            WidgetValueKind.LAST_VALUE -> context.getString(
                R.string.widget_row_with_mode,
                base,
                context.getString(R.string.widget_mode_last),
            )
            WidgetValueKind.UNAVAILABLE -> context.getString(
                R.string.widget_row_with_mode,
                base,
                context.getString(R.string.widget_mode_unavailable),
            )
        }
    }

    private fun modeLabel(context: Context, kind: WidgetValueKind): String = when (kind) {
        WidgetValueKind.AVERAGE_15_MIN -> context.getString(R.string.widget_mode_average)
        WidgetValueKind.LAST_VALUE -> context.getString(R.string.widget_mode_last)
        WidgetValueKind.UNAVAILABLE -> context.getString(R.string.widget_mode_unavailable)
    }

    private fun statusText(
        context: Context,
        status: WidgetValueStatus,
        windowEndMillis: Long?,
        nowMillis: Long,
    ): String {
        val statusWord = if (status == WidgetValueStatus.STALE) {
            context.getString(R.string.widget_status_stale)
        } else {
            context.getString(R.string.widget_status_current)
        }
        val age = WidgetFormatter.ageMinutes(nowMillis, windowEndMillis)
            .coerceIn(0L, Int.MAX_VALUE.toLong())
            .toInt()
        return context.resources.getQuantityString(
            R.plurals.widget_status_with_age,
            age,
            statusWord,
            age,
        )
    }
}
