// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import javax.net.ssl.SSLSocketFactory

enum class VrmMqttTransportError {
    AUTHENTICATION_FAILED,
    NOT_AUTHORIZED,
    TLS_FAILURE,
    NETWORK_UNAVAILABLE,
    TIMEOUT,
    BROKER_UNAVAILABLE,
    PROTOCOL_ERROR,
    NOT_CONNECTED,
    SUBSCRIBE_FAILED,
    INVALID_CONFIGURATION,
    UNKNOWN,
}

sealed interface VrmMqttTransportResult {
    data object Success : VrmMqttTransportResult
    data class Failure(val error: VrmMqttTransportError) : VrmMqttTransportResult
}

/**
 * Zugangsdaten für den Broker. E-Mail und Token bleiben ausschließlich im
 * Speicher und werden bei der Textdarstellung vollständig redigiert.
 */
class VrmMqttCredentials(
    internal val username: String,
    password: CharArray,
) {
    private val passwordChars: CharArray = password.copyOf()

    internal fun passwordCopy(): CharArray = passwordChars.copyOf()

    override fun toString(): String =
        "VrmMqttCredentials(username=[redacted], password=[redacted])"
}

class VrmMqttConnectionConfig(
    val host: String,
    val port: Int,
    val clientId: String,
    val keepAliveSeconds: Int,
    val connectTimeoutSeconds: Int,
    val credentials: VrmMqttCredentials,
    val socketFactory: SSLSocketFactory,
) {
    init {
        require(VrmMqttConfig.isValidBrokerHost(host)) { "Ungültiger Broker-Hostname" }
        require(port in 1..65535) { "Ungültiger Broker-Port" }
        require(VrmMqttConfig.isValidClientId(clientId)) { "Ungültige MQTT-Client-ID" }
        require(keepAliveSeconds >= 0) { "Ungültiges MQTT-Keep-alive" }
        require(connectTimeoutSeconds > 0) { "Ungültiger Verbindungs-Timeout" }
        require(credentials.username.isNotBlank()) { "MQTT-Benutzername fehlt" }
    }

    override fun toString(): String =
        "VrmMqttConnectionConfig(host=$host, port=$port, clientId=$clientId, " +
            "keepAliveSeconds=$keepAliveSeconds, connectTimeoutSeconds=$connectTimeoutSeconds, " +
            "credentials=[redacted])"
}

interface VrmMqttTransportListener {
    fun onConnectionLost(error: VrmMqttTransportError)
    fun onMessage(topic: String, payload: ByteArray)
}

/**
 * Eng begrenzte Transport-API. Es gibt bewusst weder eine generische
 * `publish(topic, payload)`-Methode noch Unterstützung für `W/`- oder
 * `R/`-Topics. Zulässig sind ausschließlich Verbinden, Abonnieren der
 * konkreten Installation und Trennen.
 */
interface VrmMqttTransport {
    suspend fun connect(
        config: VrmMqttConnectionConfig,
        listener: VrmMqttTransportListener,
    ): VrmMqttTransportResult

    suspend fun subscribeToInstallation(
        portalId: String,
        topicFilters: List<String>,
    ): VrmMqttTransportResult

    suspend fun disconnect()
}
