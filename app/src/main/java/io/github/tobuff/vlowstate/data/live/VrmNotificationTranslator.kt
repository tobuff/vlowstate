// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementUnit
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Normalisierter Live-Messwert aus einer MQTT-Notification. Der
 * Empfangszeitpunkt ist die lokale Empfangszeit; ein Messzeitpunkt des
 * GX-Geräts ist im Payload nicht enthalten und wird nicht erfunden.
 */
data class LiveMeasurementUpdate(
    val dataPoint: DataPoint,
    val value: Double?,
    val unit: MeasurementUnit,
    val status: DataStatus,
    val topic: String,
    val receivedAt: Timestamp,
    /** Bei Verbrauchsphasen `L1`, `L2` oder `L3`; sonst `null`. */
    val consumptionPhase: String? = null,
)

enum class VrmNotificationIgnoreReason {
    UNSUPPORTED_OR_FOREIGN_TOPIC,
    INVALID_JSON,
    MISSING_VALUE,
    NON_NUMERIC_VALUE,
}

sealed interface VrmNotificationTranslation {
    data class Update(val update: LiveMeasurementUpdate) : VrmNotificationTranslation
    data class Ignored(val reason: VrmNotificationIgnoreReason) : VrmNotificationTranslation
}

/**
 * Reine Normalisierung von Topic + JSON-Payload + lokaler Empfangszeit.
 *
 * - Zahlenwerte inklusive `0.0` sind gültig.
 * - `{"value": null}`, JSON-`null` und leerer Payload bedeuten „Quelle nicht
 *   verfügbar“ und erzeugen niemals `0`.
 * - Fehlendes `value`, nichtnumerische Werte und kaputtes JSON werden
 *   ignoriert und überschreiben keinen gültigen Stand.
 * - Unbekannte/fremde Topics werden ignoriert.
 */
class VrmNotificationTranslator(
    private val parser: VrmNotificationTopicParser = VrmNotificationTopicParser(),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    fun translate(
        portalId: String,
        topic: String,
        payload: ByteArray,
        receivedAt: Timestamp,
    ): VrmNotificationTranslation =
        translate(portalId, topic, payload.toString(Charsets.UTF_8), receivedAt)

    fun translate(
        portalId: String,
        topic: String,
        payload: String,
        receivedAt: Timestamp,
    ): VrmNotificationTranslation {
        val parsed = parser.parse(topic, portalId)
            ?: return VrmNotificationTranslation.Ignored(
                VrmNotificationIgnoreReason.UNSUPPORTED_OR_FOREIGN_TOPIC,
            )
        val dataPoint = when (parsed) {
            is VrmNotificationTopic.BatterySoc -> DataPoint.BATTERY_SOC
            is VrmNotificationTopic.BatteryPower -> DataPoint.BATTERY_POWER
            is VrmNotificationTopic.BatteryTemperature -> DataPoint.BATTERY_TEMPERATURE
            is VrmNotificationTopic.PvAcPower,
            is VrmNotificationTopic.PvDcPower,
            -> DataPoint.PV_POWER
            is VrmNotificationTopic.ConsumptionPhasePower -> DataPoint.CONSUMPTION
            is VrmNotificationTopic.GridAcPower,
            is VrmNotificationTopic.GridPhasePower,
            -> DataPoint.GRID_NET_POWER
        }
        val unit = dataPoint.unit
        val consumptionPhase =
            (parsed as? VrmNotificationTopic.ConsumptionPhasePower)?.phase

        if (payload.isBlank()) {
            return unavailableUpdate(
                dataPoint,
                unit,
                topic,
                receivedAt,
                consumptionPhase,
            )
        }

        val element = try {
            json.parseToJsonElement(payload)
        } catch (e: SerializationException) {
            return VrmNotificationTranslation.Ignored(VrmNotificationIgnoreReason.INVALID_JSON)
        } catch (e: IllegalArgumentException) {
            return VrmNotificationTranslation.Ignored(VrmNotificationIgnoreReason.INVALID_JSON)
        }

        if (element is JsonNull) {
            return unavailableUpdate(
                dataPoint,
                unit,
                topic,
                receivedAt,
                consumptionPhase,
            )
        }
        if (element !is JsonObject) {
            return VrmNotificationTranslation.Ignored(VrmNotificationIgnoreReason.INVALID_JSON)
        }
        if (!element.containsKey("value")) {
            return VrmNotificationTranslation.Ignored(VrmNotificationIgnoreReason.MISSING_VALUE)
        }
        val valueElement = element["value"]
        if (valueElement == null || valueElement is JsonNull) {
            return unavailableUpdate(
                dataPoint,
                unit,
                topic,
                receivedAt,
                consumptionPhase,
            )
        }
        if (valueElement !is JsonPrimitive || valueElement.isString) {
            return VrmNotificationTranslation.Ignored(VrmNotificationIgnoreReason.NON_NUMERIC_VALUE)
        }
        val value = valueElement.doubleOrNull
        if (value == null || !value.isFinite()) {
            return VrmNotificationTranslation.Ignored(VrmNotificationIgnoreReason.NON_NUMERIC_VALUE)
        }
        return VrmNotificationTranslation.Update(
            LiveMeasurementUpdate(
                dataPoint = dataPoint,
                value = value,
                unit = unit,
                status = DataStatus.CURRENT,
                topic = topic,
                receivedAt = receivedAt,
                consumptionPhase = consumptionPhase,
            ),
        )
    }

    private fun unavailableUpdate(
        dataPoint: DataPoint,
        unit: MeasurementUnit,
        topic: String,
        receivedAt: Timestamp,
        consumptionPhase: String?,
    ): VrmNotificationTranslation = VrmNotificationTranslation.Update(
        LiveMeasurementUpdate(
            dataPoint = dataPoint,
            value = null,
            unit = unit,
            status = DataStatus.UNAVAILABLE,
            topic = topic,
            receivedAt = receivedAt,
            consumptionPhase = consumptionPhase,
        ),
    )
}
