// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.ui.dashboard

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tobuff.vlowstate.R
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.Measurement
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val OUTER_TILE_FRACTION = 0.33f
private const val CENTER_SYMBOL_FRACTION = 0.16f
private const val ARROW_MARGIN_FRACTION = 0.014f
private const val ARROW_TIP_INSET_FRACTION = 0.02f

private val PvColor = Color(0xFFE3A23B)
private val GridColor = Color(0xFF6B7FD7)
private val ConsumptionColor = Color(0xFF3E9A86)
private val BatteryColor = Color(0xFF56A76B)
private val BatteryWarningColor = Color(0xFFE38B2C)
private val BatteryCriticalColor = Color(0xFFD64545)
private val CenterBlue = Color(0xFF3B82F6)

@Composable
internal fun EnergyDashboard(
    measurements: Map<DataPoint, Measurement>,
    locale: Locale,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "energy-pulse")
    val centerPulse by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "center-pulse",
    )
    val arrowPulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "arrow-pulse",
    )

    BoxWithConstraints(modifier.aspectRatio(1f)) {
        val outerSize = maxWidth * OUTER_TILE_FRACTION
        val centerSize = maxWidth * CENTER_SYMBOL_FRACTION

        Canvas(modifier = Modifier.matchParentSize()) {
            drawFlowArrows(
                measurements = measurements,
                pulse = arrowPulse,
            )
        }

        FlowTile(
            dataPoint = DataPoint.PV_POWER,
            measurement = measurements.getValue(DataPoint.PV_POWER),
            locale = locale,
            size = outerSize,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        FlowTile(
            dataPoint = DataPoint.GRID_NET_POWER,
            measurement = measurements.getValue(DataPoint.GRID_NET_POWER),
            locale = locale,
            size = outerSize,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        FlowTile(
            dataPoint = DataPoint.CONSUMPTION,
            measurement = measurements.getValue(DataPoint.CONSUMPTION),
            locale = locale,
            size = outerSize,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
        FlowTile(
            dataPoint = DataPoint.BATTERY_SOC,
            measurement = measurements.getValue(DataPoint.BATTERY_SOC),
            batteryPower = measurements.getValue(DataPoint.BATTERY_POWER),
            batteryTemperature = measurements.getValue(DataPoint.BATTERY_TEMPERATURE),
            locale = locale,
            size = outerSize,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(centerSize)
                .graphicsLayer {
                    scaleX = centerPulse
                    scaleY = centerPulse
                },
        ) {
            Circle3D(color = CenterBlue, modifier = Modifier.matchParentSize())
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawLightningBolt()
            }
        }
    }
}

@Composable
private fun FlowTile(
    dataPoint: DataPoint,
    measurement: Measurement,
    locale: Locale,
    size: Dp,
    modifier: Modifier = Modifier,
    batteryPower: Measurement? = null,
    batteryTemperature: Measurement? = null,
) {
    val color = tileColor(dataPoint)
    val valueText = DashboardFormatter.formatValue(measurement, locale)
        ?: stringResource(R.string.dashboard_value_unavailable)
    val syncing = DashboardFormatter.displayStatus(measurement.status) !=
        DashboardDisplayStatus.CURRENT
    val secondaryText = if (dataPoint == DataPoint.BATTERY_SOC) {
        batteryPowerText(batteryPower, locale)
    } else {
        null
    }
    val temperatureText = if (dataPoint == DataPoint.BATTERY_SOC) {
        DashboardFormatter.formatBatteryTemperature(batteryTemperature, locale)
    } else {
        null
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Circle3D(color = color, modifier = Modifier.matchParentSize())
        if (dataPoint == DataPoint.BATTERY_SOC) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = 6.dp,
                        end = 6.dp,
                        top = size * 0.12f,
                        bottom = size * 0.06f,
                    ),
            ) {
                if (secondaryText != null) {
                    Text(
                        text = secondaryText,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset(y = size * 0.045f),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    BatteryIcon(
                        filledBars = DashboardFormatter.batteryBars(measurement.value),
                        color = color,
                        modifier = Modifier.size(size * 0.26f),
                    )
                    FlowValueText(valueText, fontSize = 23.sp)
                }
                if (temperatureText != null) {
                    Text(
                        text = temperatureText,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .offset(y = (-size * 0.09f)),
                    )
                } else if (syncing) {
                    FlowSyncingText(
                        color = color,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier.padding(horizontal = 6.dp),
            ) {
                DataPointIcon(
                    dataPoint = dataPoint,
                    color = color,
                    modifier = Modifier.size(size * 0.33f),
                )
                FlowValueText(valueText)
                if (syncing) {
                    FlowSyncingText(color = color)
                }
            }
        }
    }
}

@Composable
private fun FlowValueText(
    text: String,
    fontSize: TextUnit = 20.sp,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontSize = fontSize,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun FlowSyncingText(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Text(
        text = stringResource(R.string.dashboard_syncing),
        style = MaterialTheme.typography.labelSmall,
        fontSize = 11.sp,
        color = color,
        maxLines = 1,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

@Composable
private fun batteryPowerText(measurement: Measurement?, locale: Locale): String? {
    if (measurement == null) return null
    val valid = measurement.status == DataStatus.CURRENT || measurement.status == DataStatus.STALE
    val value = measurement.value
    if (!valid || value == null || !value.isFinite()) return null
    val absolute = measurement.copy(value = abs(value))
    val formatted = DashboardFormatter.formatValue(absolute, locale) ?: return null
    return when {
        value > 0.5 -> stringResource(R.string.dashboard_battery_charging, formatted)
        value < -0.5 -> stringResource(R.string.dashboard_battery_discharging, formatted)
        else -> formatted
    }
}

private fun tileColor(dataPoint: DataPoint): Color = when (dataPoint) {
    DataPoint.PV_POWER -> PvColor
    DataPoint.GRID_NET_POWER -> GridColor
    DataPoint.CONSUMPTION -> ConsumptionColor
    DataPoint.BATTERY_SOC,
    DataPoint.BATTERY_POWER,
    -> BatteryColor

    else -> CenterBlue
}

@Composable
private fun Circle3D(color: Color, modifier: Modifier = Modifier) {
    Canvas(
        modifier = modifier.shadow(
            elevation = 7.dp,
            shape = CircleShape,
            clip = false,
            ambientColor = color.copy(alpha = 0.45f),
            spotColor = color.copy(alpha = 0.45f),
        ),
    ) {
        val radius = size.minDimension / 2f
        val centerPoint = Offset(size.width / 2f, size.height / 2f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.92f),
                    color.copy(alpha = 0.14f),
                    color.copy(alpha = 0.30f),
                ),
                center = Offset(size.width * 0.34f, size.height * 0.28f),
                radius = size.minDimension * 0.92f,
            ),
            radius = radius,
            center = centerPoint,
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.45f),
            radius = radius * 0.98f,
            center = centerPoint,
            style = Stroke(width = size.minDimension * 0.015f),
        )
    }
}

private fun DrawScope.drawFlowArrows(
    measurements: Map<DataPoint, Measurement>,
    pulse: Float,
) {
    val width = size.width
    val height = size.height
    val centerX = width / 2f
    val centerY = height / 2f
    val outerPx = width * OUTER_TILE_FRACTION
    val centerPx = width * CENTER_SYMBOL_FRACTION
    val margin = width * ARROW_MARGIN_FRACTION

    drawFlowArrow(
        measurement = measurements.getValue(DataPoint.PV_POWER),
        dataPoint = DataPoint.PV_POWER,
        outerEdge = Offset(centerX, outerPx + margin),
        centerEdge = Offset(centerX, centerY - centerPx / 2f - margin),
        color = PvColor,
        pulse = pulse,
    )
    drawFlowArrow(
        measurement = measurements.getValue(DataPoint.GRID_NET_POWER),
        dataPoint = DataPoint.GRID_NET_POWER,
        outerEdge = Offset(outerPx + margin, centerY),
        centerEdge = Offset(centerX - centerPx / 2f - margin, centerY),
        color = GridColor,
        pulse = pulse,
    )
    drawFlowArrow(
        measurement = measurements.getValue(DataPoint.CONSUMPTION),
        dataPoint = DataPoint.CONSUMPTION,
        outerEdge = Offset(width - outerPx - margin, centerY),
        centerEdge = Offset(centerX + centerPx / 2f + margin, centerY),
        color = ConsumptionColor,
        pulse = pulse,
    )
    drawFlowArrow(
        measurement = measurements.getValue(DataPoint.BATTERY_POWER),
        dataPoint = DataPoint.BATTERY_POWER,
        outerEdge = Offset(centerX, height - outerPx - margin),
        centerEdge = Offset(centerX, centerY + centerPx / 2f + margin),
        color = BatteryColor,
        pulse = pulse,
    )
}

private fun DrawScope.drawFlowArrow(
    measurement: Measurement,
    dataPoint: DataPoint,
    outerEdge: Offset,
    centerEdge: Offset,
    color: Color,
    pulse: Float,
) {
    val direction = DashboardFormatter.flowDirection(dataPoint, measurement)
    if (direction == DashboardFlowDirection.NONE) return
    val start: Offset
    val end: Offset
    if (direction == DashboardFlowDirection.TOWARD_CENTER) {
        start = outerEdge
        end = centerEdge
    } else {
        start = centerEdge
        end = outerEdge
    }
    val delta = Offset(end.x - start.x, end.y - start.y)
    val length = kotlin.math.sqrt(delta.x * delta.x + delta.y * delta.y)
    if (length <= 0f) return
    val unit = Offset(delta.x / length, delta.y / length)
    val tipInset = minOf(size.width * ARROW_TIP_INSET_FRACTION, length * 0.25f)
    val tip = Offset(
        end.x - unit.x * tipInset,
        end.y - unit.y * tipInset,
    )
    val flankLength = minOf(length * 0.5f, size.width * 0.05f)
    val halfWidth = flankLength * 0.55f
    val notchDepth = flankLength * 0.42f
    val alpha = (0.45f + 0.55f * pulse).coerceIn(0f, 1f)
    val arrowColor = color.copy(alpha = 0.9f * alpha)
    val normal = Offset(-unit.y, unit.x)
    val leftWing = Offset(
        tip.x - unit.x * flankLength + normal.x * halfWidth,
        tip.y - unit.y * flankLength + normal.y * halfWidth,
    )
    val rightWing = Offset(
        tip.x - unit.x * flankLength - normal.x * halfWidth,
        tip.y - unit.y * flankLength - normal.y * halfWidth,
    )
    val notch = Offset(
        tip.x - unit.x * notchDepth,
        tip.y - unit.y * notchDepth,
    )
    val chevron = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(leftWing.x, leftWing.y)
        lineTo(notch.x, notch.y)
        lineTo(rightWing.x, rightWing.y)
        close()
    }
    val cornerRadius = minOf(size.width * 0.0045f, flankLength * 0.12f)
    drawPath(path = chevron, color = arrowColor)
    drawPath(
        path = chevron,
        color = arrowColor,
        style = Stroke(
            width = cornerRadius * 2f,
            join = StrokeJoin.Round,
            cap = StrokeCap.Round,
        ),
    )
}

@Composable
private fun DataPointIcon(
    dataPoint: DataPoint,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        when (dataPoint) {
            DataPoint.PV_POWER -> drawSun(color)
            DataPoint.GRID_NET_POWER -> drawPylon(color)
            DataPoint.CONSUMPTION -> drawHouseAndCar(color)
            else -> Unit
        }
    }
}

private fun DrawScope.pt(x: Float, y: Float): Offset =
    Offset(size.width * x, size.height * y)

private fun DrawScope.iconBrush(color: Color): Brush = Brush.linearGradient(
    colors = listOf(
        lerp(color, Color.White, 0.45f),
        color,
        lerp(color, Color.Black, 0.16f),
    ),
    start = Offset(0f, 0f),
    end = Offset(size.width, size.height),
)

private fun DrawScope.drawSun(color: Color) {
    val center = Offset(size.width * 0.5f, size.height * 0.5f)
    val radius = size.minDimension * 0.19f
    val rayStroke = size.minDimension * 0.072f
    for (index in 0 until 8) {
        val angle = index * Math.PI / 4.0
        val directionX = cos(angle).toFloat()
        val directionY = sin(angle).toFloat()
        drawLine(
            color = color.copy(alpha = 0.85f),
            start = Offset(
                center.x + directionX * radius * 1.6f,
                center.y + directionY * radius * 1.6f,
            ),
            end = Offset(
                center.x + directionX * radius * 2.15f,
                center.y + directionY * radius * 2.15f,
            ),
            strokeWidth = rayStroke,
            cap = StrokeCap.Round,
        )
    }
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                lerp(color, Color.White, 0.65f),
                color,
                lerp(color, Color.Black, 0.12f),
            ),
            center = Offset(center.x - radius * 0.35f, center.y - radius * 0.35f),
            radius = radius * 1.5f,
        ),
        radius = radius,
        center = center,
    )
}

private fun DrawScope.drawPylon(color: Color) {
    val stroke = size.minDimension * 0.062f
    val body = lerp(color, Color.Black, 0.08f)
    val light = lerp(color, Color.White, 0.35f)

    // Sich nach oben verjüngende Mastbeine.
    drawLine(body, pt(0.30f, 0.92f), pt(0.44f, 0.15f), stroke, cap = StrokeCap.Round)
    drawLine(body, pt(0.70f, 0.92f), pt(0.56f, 0.15f), stroke, cap = StrokeCap.Round)

    // Querausleger.
    drawLine(light, pt(0.25f, 0.34f), pt(0.75f, 0.34f), stroke * 0.8f, cap = StrokeCap.Round)
    drawLine(light, pt(0.16f, 0.54f), pt(0.84f, 0.54f), stroke * 0.8f, cap = StrokeCap.Round)
    drawLine(light, pt(0.08f, 0.74f), pt(0.92f, 0.74f), stroke * 0.8f, cap = StrokeCap.Round)

    // Dezente Verstrebungen.
    val brace = color.copy(alpha = 0.55f)
    drawLine(brace, pt(0.40f, 0.56f), pt(0.58f, 0.70f), stroke * 0.52f, cap = StrokeCap.Round)
    drawLine(brace, pt(0.60f, 0.56f), pt(0.42f, 0.70f), stroke * 0.52f, cap = StrokeCap.Round)
}

private fun DrawScope.drawHouseAndCar(color: Color) {
    val stroke = size.minDimension * 0.06f
    val house = lerp(color, Color.Black, 0.06f)
    val light = lerp(color, Color.White, 0.42f)

    // Haus: Dach und Wände.
    val roof = Path().apply {
        moveTo(pt(0.10f, 0.48f).x, pt(0.10f, 0.48f).y)
        lineTo(pt(0.40f, 0.17f).x, pt(0.40f, 0.17f).y)
        lineTo(pt(0.70f, 0.48f).x, pt(0.70f, 0.48f).y)
    }
    drawPath(
        path = roof,
        color = house,
        style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawLine(house, pt(0.18f, 0.46f), pt(0.18f, 0.78f), stroke, cap = StrokeCap.Round)
    drawLine(house, pt(0.62f, 0.46f), pt(0.62f, 0.78f), stroke, cap = StrokeCap.Round)
    drawLine(
        color = color.copy(alpha = 0.6f),
        start = pt(0.33f, 0.62f),
        end = pt(0.33f, 0.78f),
        strokeWidth = stroke * 0.75f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color.copy(alpha = 0.6f),
        start = pt(0.47f, 0.62f),
        end = pt(0.47f, 0.78f),
        strokeWidth = stroke * 0.75f,
        cap = StrokeCap.Round,
    )

    // Auto davor.
    drawRoundRect(
        brush = iconBrush(color),
        topLeft = pt(0.44f, 0.69f),
        size = Size(size.width * 0.46f, size.height * 0.15f),
        cornerRadius = CornerRadius(size.minDimension * 0.055f),
    )
    val cabin = Path().apply {
        moveTo(pt(0.55f, 0.69f).x, pt(0.55f, 0.69f).y)
        lineTo(pt(0.61f, 0.59f).x, pt(0.61f, 0.59f).y)
        lineTo(pt(0.77f, 0.59f).x, pt(0.77f, 0.59f).y)
        lineTo(pt(0.84f, 0.69f).x, pt(0.84f, 0.69f).y)
        close()
    }
    drawPath(path = cabin, color = light)
    val wheelRadius = size.minDimension * 0.06f
    drawCircle(color = house, radius = wheelRadius, center = pt(0.56f, 0.85f))
    drawCircle(color = house, radius = wheelRadius, center = pt(0.78f, 0.85f))
}

@Composable
private fun BatteryIcon(
    filledBars: Int,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val count = filledBars.coerceIn(0, 6)
    val effectiveColor = when {
        count <= 1 -> BatteryCriticalColor
        count == 2 -> BatteryWarningColor
        else -> color
    }
    Canvas(modifier = modifier) {
        val stroke = size.minDimension * 0.065f
        val outline = effectiveColor.copy(alpha = 0.85f)

        // Stehende Batterie: Pol oben, Körper vertikal.
        drawRoundRect(
            color = outline,
            topLeft = Offset(size.width * 0.42f, size.height * 0.05f),
            size = Size(size.width * 0.16f, size.height * 0.10f),
            cornerRadius = CornerRadius(size.minDimension * 0.04f),
        )
        val bodyLeft = size.width * 0.27f
        val bodyWidth = size.width * 0.46f
        val bodyTop = size.height * 0.14f
        val bodyHeight = size.height * 0.81f
        drawRoundRect(
            color = outline,
            topLeft = Offset(bodyLeft, bodyTop),
            size = Size(bodyWidth, bodyHeight),
            cornerRadius = CornerRadius(size.minDimension * 0.09f),
            style = Stroke(width = stroke),
        )

        // Sechs Balken von unten nach oben gefüllt.
        val barsLeft = size.width * 0.34f
        val barsRight = size.width * 0.66f
        val gap = size.height * 0.022f
        val barsTop = size.height * 0.21f
        val barsBottom = size.height * 0.88f
        val barHeight = (barsBottom - barsTop - gap * 5f) / 6f
        val barWidth = barsRight - barsLeft
        val barBrush = Brush.verticalGradient(
            colors = listOf(
                lerp(effectiveColor, Color.White, 0.45f),
                effectiveColor,
                lerp(effectiveColor, Color.Black, 0.15f),
            ),
        )
        for (index in 0 until count) {
            val top = barsBottom - (index + 1) * barHeight - index * gap
            drawRoundRect(
                brush = barBrush,
                topLeft = Offset(barsLeft, top),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barHeight * 0.3f),
            )
        }
    }
}

private fun DrawScope.drawLightningBolt() {
    val path = Path().apply {
        moveTo(size.width * 0.57f, size.height * 0.25f)
        lineTo(size.width * 0.35f, size.height * 0.54f)
        lineTo(size.width * 0.49f, size.height * 0.54f)
        lineTo(size.width * 0.43f, size.height * 0.77f)
        lineTo(size.width * 0.66f, size.height * 0.46f)
        lineTo(size.width * 0.52f, size.height * 0.46f)
        lineTo(size.width * 0.59f, size.height * 0.25f)
        close()
    }
    drawPath(
        path = path,
        brush = Brush.linearGradient(
            colors = listOf(
                Color(0xFF93C5FD),
                CenterBlue,
                Color(0xFF1D4ED8),
            ),
            start = Offset(size.width * 0.3f, size.height * 0.2f),
            end = Offset(size.width * 0.7f, size.height * 0.85f),
        ),
    )
}
