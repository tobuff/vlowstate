// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import java.security.SecureRandom
import java.util.Locale

/**
 * Zentrale, unveränderliche Konfiguration der Cloud-MQTT-Verbindung.
 *
 * Der Broker-Hostname wird ausschließlich dynamisch aus der
 * VRM-Installationsantwort (`mqtt_host`) übernommen. Hier stehen nur
 * Protokoll-/Sicherheitskonstanten und die aus Etappe B belegten
 * installationsbezogenen Topic-Filter.
 */
object VrmMqttConfig {
    const val MQTT_SCHEME: String = "ssl"
    const val MQTT_PORT: Int = 8883
    const val PROTOCOL_KEEP_ALIVE_SECONDS: Int = 30
    const val CONNECT_TIMEOUT_SECONDS: Int = 10
    const val DISCONNECT_QUIESCE_TIMEOUT_MILLIS: Long = 0L
    const val DISCONNECT_TIMEOUT_MILLIS: Long = 1000L
    const val MQTT_QOS: Int = 0

    /**
     * Kurzes Sammelfenster für eingehende MQTT-Updates. Phasenwerte des
     * Verbrauchs (L1–L3) treffen kurz nacheinander ein und werden gemeinsam
     * an das Repository gegeben, damit keine Zwischensummen aufblitzen.
     */
    const val MQTT_UPDATE_BATCH_WINDOW_MILLIS: Long = 150L

    const val BACKOFF_INITIAL_MILLIS: Long = 1000L
    const val BACKOFF_FACTOR: Double = 2.0
    const val BACKOFF_MAX_MILLIS: Long = 60_000L
    const val BACKOFF_JITTER_FRACTION: Double = 0.2

    const val MQTT_PASSWORD_PREFIX: String = "Token "

    /**
     * GX-Keepalive: initial leer (weckt den GX und veröffentlicht einmalig),
     * danach alle 30 s mit `suppress-republish` (deutlich unter dem
     * 60-Sekunden-Timeout von `dbus-flashmq`).
     */
    const val KEEPALIVE_INTERVAL_MILLIS: Long = 30_000L

    /**
     * Ohne eingehende MQTT-Nachricht über mindestens zwei Keepalive-Intervalle
     * (entspricht dem 60-Sekunden-alive-Timeout des GX) gilt die Datenquelle
     * als stumm; der nächste Keepalive wird dann wieder leer gesendet, um
     * einen vollständigen Republish auszulösen.
     */
    const val KEEPALIVE_RESYNC_SILENCE_MILLIS: Long = 2 * KEEPALIVE_INTERVAL_MILLIS

    /**
     * Bleibt die Datenquelle trotz verbundener MQTT-Sitzung länger als drei
     * Keepalive-Intervalle stumm (z. B. WLAN-Ausfall des GX), gilt die
     * Live-Datenversorgung als gestört. Die Oberfläche zeigt dann wieder
     * „Verbinde …“, obwohl die Broker-Verbindung selbst noch steht.
     */
    const val LIVE_DATA_STALL_TIMEOUT_MILLIS: Long = 3 * KEEPALIVE_INTERVAL_MILLIS
    const val KEEPALIVE_PAYLOAD_SUPPRESS_REPUBLISH: String =
        "{\"keepalive-options\":[\"suppress-republish\"]}"

    private val brokerHostRegex = Regex("^[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?$")
    private val portalIdRegex = Regex("^[A-Za-z0-9._-]+$")
    private val clientIdRegex = Regex("^[A-Za-z0-9._-]{1,64}$")

    fun isValidBrokerHost(host: String): Boolean =
        host.length in 1..253 &&
            brokerHostRegex.matches(host) &&
            !host.contains("..")

    fun isValidPortalId(portalId: String): Boolean =
        portalId.length in 1..128 && portalIdRegex.matches(portalId)

    fun isValidClientId(clientId: String): Boolean = clientIdRegex.matches(clientId)

    fun brokerUri(host: String, port: Int = MQTT_PORT): String {
        require(isValidBrokerHost(host)) { "Ungültiger Broker-Hostname" }
        require(port in 1..65535) { "Ungültiger Broker-Port" }
        return "$MQTT_SCHEME://$host:$port"
    }

    /**
     * Erlaubte Abonnements: ausschließlich `N/<portal-id>/...` der aktiven
     * Installation. Kein `#`, kein `N/#`, kein `W/`-, kein `R/`-Topic.
     * `+` steht nur an den aus Etappe B belegten dynamischen Gerätepositionen.
     */
    fun topicFiltersForPortal(portalId: String): List<String> {
        require(isValidPortalId(portalId)) { "Ungültige Portal-ID" }
        return listOf(
            "N/$portalId/system/0/Dc/Battery/Soc",
            "N/$portalId/system/0/Dc/Battery/Power",
            "N/$portalId/system/0/Dc/Battery/Temperature",
            "N/$portalId/pvinverter/+/Ac/Power",
            "N/$portalId/system/0/Dc/Pv/Power",
            "N/$portalId/system/0/Ac/Consumption/+/Power",
            "N/$portalId/grid/+/Ac/Power",
            "N/$portalId/system/0/Ac/Grid/+/Power",
        )
    }

    fun isAllowedTopicFilterForPortal(filter: String, portalId: String): Boolean {
        if (!isValidPortalId(portalId)) return false
        return filter in topicFiltersForPortal(portalId)
    }

    /**
     * Einzige zulässige Leseanfrage an den GX: `R/<portal-id>/keepalive`.
     * Es werden keine weiteren `R/`- oder `W/`-Topics unterstützt.
     */
    fun keepAliveTopic(portalId: String): String {
        require(isValidPortalId(portalId)) { "Ungültige Portal-ID" }
        return "R/$portalId/keepalive"
    }

    fun keepAlivePayload(suppressRepublish: Boolean): String =
        if (suppressRepublish) KEEPALIVE_PAYLOAD_SUPPRESS_REPUBLISH else ""

    fun newClientId(siteId: Long, secureRandom: SecureRandom = SecureRandom()): String {
        require(siteId > 0L) { "Ungültige Anlagen-ID" }
        val bytes = ByteArray(4)
        secureRandom.nextBytes(bytes)
        val suffix = bytes.joinToString("") { byte ->
            String.format(Locale.ROOT, "%02x", byte.toInt() and 0xFF)
        }
        return "vlowstate-$siteId-$suffix"
    }
}
