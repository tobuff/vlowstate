// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

/**
 * Erkannte, aus Etappe B belegte Notification-Topics einer Installation.
 * Die Topic-Pfade sind nicht an eine bestimmte Anlage oder Geräteinstanz
 * gebunden; die Portal-ID wird gegen die aktive Anlage geprüft.
 */
sealed interface VrmNotificationTopic {
    val portalId: String
    val topic: String

    data class BatterySoc(
        override val portalId: String,
        override val topic: String,
    ) : VrmNotificationTopic

    data class BatteryPower(
        override val portalId: String,
        override val topic: String,
    ) : VrmNotificationTopic

    data class BatteryTemperature(
        override val portalId: String,
        override val topic: String,
    ) : VrmNotificationTopic

    data class PvAcPower(
        override val portalId: String,
        override val topic: String,
        val deviceInstance: String,
    ) : VrmNotificationTopic

    data class PvDcPower(
        override val portalId: String,
        override val topic: String,
    ) : VrmNotificationTopic

    data class ConsumptionPhasePower(
        override val portalId: String,
        override val topic: String,
        val phase: String,
    ) : VrmNotificationTopic

    data class GridAcPower(
        override val portalId: String,
        override val topic: String,
        val deviceInstance: String,
    ) : VrmNotificationTopic

    data class GridPhasePower(
        override val portalId: String,
        override val topic: String,
        val phase: String,
    ) : VrmNotificationTopic
}

/**
 * Parst und validiert eingehende `N/<portal-id>/<service>/<instance>/<path>`-
 * Notifications. Fremde Portal-IDs, `W/`-, `R/`-, Wildcard- und unbekannte
 * Topics werden verworfen und gelangen nicht in die UI. Insbesondere wird
 * `R/<portal-id>/keepalive` nie als Notification verarbeitet.
 */
class VrmNotificationTopicParser {
    fun parse(topic: String, expectedPortalId: String): VrmNotificationTopic? {
        if (!VrmMqttConfig.isValidPortalId(expectedPortalId)) return null
        if (topic.isEmpty() || topic.length > MAX_TOPIC_LENGTH) return null
        if (topic.any { it.isWhitespace() || it.code < 0x20 || it == '#' || it == '+' }) {
            return null
        }
        if (!topic.startsWith("N/")) return null
        val segments = topic.split('/')
        if (segments.size < 5 || segments.any { it.isEmpty() }) return null
        if (segments[0] != "N") return null
        val portalId = segments[1]
        if (portalId != expectedPortalId) return null
        val rest = segments.drop(2)

        return when {
            rest == listOf("system", "0", "Dc", "Battery", "Soc") ->
                VrmNotificationTopic.BatterySoc(portalId, topic)

            rest == listOf("system", "0", "Dc", "Battery", "Power") ->
                VrmNotificationTopic.BatteryPower(portalId, topic)

            rest == listOf("system", "0", "Dc", "Battery", "Temperature") ->
                VrmNotificationTopic.BatteryTemperature(portalId, topic)

            rest.size == 4 &&
                rest[0] == "pvinverter" &&
                rest[2] == "Ac" &&
                rest[3] == "Power" &&
                isDeviceInstance(rest[1]) ->
                VrmNotificationTopic.PvAcPower(portalId, topic, rest[1])

            rest == listOf("system", "0", "Dc", "Pv", "Power") ->
                VrmNotificationTopic.PvDcPower(portalId, topic)

            rest.size == 6 &&
                rest[0] == "system" &&
                rest[1] == "0" &&
                rest[2] == "Ac" &&
                rest[3] == "Consumption" &&
                isPhase(rest[4]) &&
                rest[5] == "Power" ->
                VrmNotificationTopic.ConsumptionPhasePower(portalId, topic, rest[4])

            rest.size == 4 &&
                rest[0] == "grid" &&
                rest[2] == "Ac" &&
                rest[3] == "Power" &&
                isDeviceInstance(rest[1]) ->
                VrmNotificationTopic.GridAcPower(portalId, topic, rest[1])

            rest.size == 6 &&
                rest[0] == "system" &&
                rest[1] == "0" &&
                rest[2] == "Ac" &&
                rest[3] == "Grid" &&
                isPhase(rest[4]) &&
                rest[5] == "Power" ->
                VrmNotificationTopic.GridPhasePower(portalId, topic, rest[4])

            else -> null
        }
    }

    fun isAllowedFilter(filter: String, portalId: String): Boolean =
        VrmMqttConfig.isAllowedTopicFilterForPortal(filter, portalId)

    private fun isDeviceInstance(segment: String): Boolean =
        segment.length in 1..6 && segment.all { it.isDigit() }

    private fun isPhase(segment: String): Boolean = segment == "L1" || segment == "L2" || segment == "L3"

    companion object {
        private const val MAX_TOPIC_LENGTH = 512
    }
}
