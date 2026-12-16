// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttException
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.MqttSecurityException
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/**
 * Dünner Adapter um den Eclipse-Paho-Java-Client (MQTT 3.1.1, QoS 0,
 * Clean Session, kein automatischer Paho-Reconnect).
 *
 * Der Adapter bietet keine Publish-Operation an. Zugangsdaten werden weder
 * geloggt noch in Fehlerobjekte übernommen; Fehler werden auf wenige
 * sichere Kategorien abgebildet.
 */
class PahoVrmMqttTransport(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clientFactory: (serverUri: String, clientId: String) -> MqttClient = { uri, id ->
        MqttClient(uri, id, MemoryPersistence())
    },
) : VrmMqttTransport {
    private val lock = Any()

    @Volatile
    private var generation: Long = 0L

    @Volatile
    private var client: MqttClient? = null

    @Volatile
    private var activeListener: VrmMqttTransportListener? = null

    @Volatile
    private var connected: Boolean = false

    @Volatile
    private var closing: Boolean = false

    override suspend fun connect(
        config: VrmMqttConnectionConfig,
        listener: VrmMqttTransportListener,
    ): VrmMqttTransportResult = withContext(ioDispatcher) {
        if (!VrmMqttConfig.isValidBrokerHost(config.host) ||
            !VrmMqttConfig.isValidClientId(config.clientId)
        ) {
            return@withContext VrmMqttTransportResult.Failure(
                VrmMqttTransportError.INVALID_CONFIGURATION,
            )
        }

        val newClient = try {
            clientFactory(
                VrmMqttConfig.brokerUri(config.host, config.port),
                config.clientId,
            )
        } catch (e: Exception) {
            return@withContext VrmMqttTransportResult.Failure(mapError(e))
        }

        val myGeneration: Long
        synchronized(lock) {
            val previous = client
            if (previous != null) {
                activeListener = null
                connected = false
                runCatching { previous.close(true) }
            }
            generation++
            myGeneration = generation
            client = newClient
            activeListener = listener
            connected = false
            closing = false
        }

        var options: MqttConnectOptions? = null
        try {
            newClient.setCallback(object : MqttCallback {
                override fun connectionLost(cause: Throwable?) {
                    val currentListener: VrmMqttTransportListener?
                    synchronized(lock) {
                        if (myGeneration != generation || closing) return
                        connected = false
                        currentListener = activeListener
                    }
                    currentListener?.onConnectionLost(mapError(cause))
                }

                override fun messageArrived(topic: String, message: MqttMessage) {
                    val currentListener: VrmMqttTransportListener?
                    synchronized(lock) {
                        if (myGeneration != generation || closing) return
                        currentListener = activeListener
                    }
                    currentListener?.onMessage(topic, message.payload ?: ByteArray(0))
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) {
                    // Es werden keine Nachrichten veröffentlicht.
                }
            })

            val password = config.credentials.passwordCopy()
            val connectOptions = MqttConnectOptions().apply {
                isAutomaticReconnect = false
                isCleanSession = true
                mqttVersion = MqttConnectOptions.MQTT_VERSION_3_1_1
                keepAliveInterval = config.keepAliveSeconds
                connectionTimeout = config.connectTimeoutSeconds
                userName = config.credentials.username
                setPassword(password)
                socketFactory = config.socketFactory
                isHttpsHostnameVerificationEnabled = true
            }
            password.fill('\u0000')
            options = connectOptions
            newClient.setTimeToWait((config.connectTimeoutSeconds * 1000L).coerceAtLeast(1000L))
            newClient.connect(connectOptions)

            val wasClosed: Boolean
            synchronized(lock) {
                if (myGeneration != generation) {
                    closing = true
                    wasClosed = true
                } else {
                    connected = true
                    wasClosed = false
                }
            }
            if (wasClosed) {
                runCatching { newClient.disconnectForcibly(0L, 1000L, true) }
                runCatching { newClient.close(true) }
                clearIfCurrent(newClient, myGeneration)
                return@withContext VrmMqttTransportResult.Failure(
                    VrmMqttTransportError.NOT_CONNECTED,
                )
            }
            VrmMqttTransportResult.Success
        } catch (e: MqttException) {
            closeOnFailure(newClient, myGeneration)
            VrmMqttTransportResult.Failure(mapError(e))
        } catch (e: Exception) {
            closeOnFailure(newClient, myGeneration)
            VrmMqttTransportResult.Failure(mapError(e))
        } finally {
            options?.password?.fill('\u0000')
        }
    }

    override suspend fun subscribeToInstallation(
        portalId: String,
        topicFilters: List<String>,
    ): VrmMqttTransportResult = withContext(ioDispatcher) {
        if (!VrmMqttConfig.isValidPortalId(portalId)) {
            return@withContext VrmMqttTransportResult.Failure(
                VrmMqttTransportError.INVALID_CONFIGURATION,
            )
        }
        val allowed = VrmMqttConfig.topicFiltersForPortal(portalId).toSet()
        if (topicFilters.isEmpty() || topicFilters.any { it !in allowed }) {
            return@withContext VrmMqttTransportResult.Failure(
                VrmMqttTransportError.INVALID_CONFIGURATION,
            )
        }
        val currentClient = synchronized(lock) {
            if (!connected) null else client
        } ?: return@withContext VrmMqttTransportResult.Failure(
            VrmMqttTransportError.NOT_CONNECTED,
        )
        try {
            currentClient.subscribe(
                topicFilters.toTypedArray(),
                IntArray(topicFilters.size) { VrmMqttConfig.MQTT_QOS },
            )
            VrmMqttTransportResult.Success
        } catch (e: MqttException) {
            VrmMqttTransportResult.Failure(mapError(e))
        } catch (e: Exception) {
            VrmMqttTransportResult.Failure(mapError(e))
        }
    }

    override suspend fun requestKeepAlive(
        portalId: String,
        suppressRepublish: Boolean,
    ): VrmMqttTransportResult = withContext(ioDispatcher) {
        if (!VrmMqttConfig.isValidPortalId(portalId)) {
            return@withContext VrmMqttTransportResult.Failure(
                VrmMqttTransportError.INVALID_CONFIGURATION,
            )
        }
        val currentClient = synchronized(lock) {
            if (!connected) null else client
        } ?: return@withContext VrmMqttTransportResult.Failure(
            VrmMqttTransportError.NOT_CONNECTED,
        )
        val topic = VrmMqttConfig.keepAliveTopic(portalId)
        val payload = VrmMqttConfig.keepAlivePayload(suppressRepublish)
        try {
            val message = MqttMessage(payload.toByteArray(Charsets.UTF_8)).apply {
                qos = VrmMqttConfig.MQTT_QOS
                isRetained = false
            }
            currentClient.publish(topic, message)
            VrmMqttTransportResult.Success
        } catch (e: MqttException) {
            VrmMqttTransportResult.Failure(mapError(e))
        } catch (e: Exception) {
            VrmMqttTransportResult.Failure(mapError(e))
        }
    }

    override suspend fun disconnect() = withContext(ioDispatcher) {
        val currentClient: MqttClient?
        synchronized(lock) {
            generation++
            closing = true
            activeListener = null
            connected = false
            currentClient = client
            client = null
        }
        if (currentClient != null) {
            try {
                if (currentClient.isConnected) {
                    currentClient.disconnectForcibly(
                        VrmMqttConfig.DISCONNECT_QUIESCE_TIMEOUT_MILLIS,
                        VrmMqttConfig.DISCONNECT_TIMEOUT_MILLIS,
                        true,
                    )
                }
            } catch (e: Exception) {
                // Trennen wird in jedem Fall fortgesetzt.
            }
            runCatching { currentClient.close(true) }
        }
    }

    private fun closeOnFailure(failedClient: MqttClient, failedGeneration: Long) {
        synchronized(lock) {
            if (failedGeneration == generation) {
                activeListener = null
                connected = false
                client = null
            }
        }
        runCatching { failedClient.close(true) }
    }

    private fun clearIfCurrent(candidate: MqttClient, candidateGeneration: Long) {
        synchronized(lock) {
            if (candidateGeneration == generation && client === candidate) {
                activeListener = null
                connected = false
                client = null
            }
        }
    }

    private fun mapError(throwable: Throwable?): VrmMqttTransportError {
        if (throwable == null) return VrmMqttTransportError.UNKNOWN
        val causes = generateSequence(throwable) { it.cause }
            .take(16)
            .toList()

        for (cause in causes) {
            if (cause is MqttException) {
                when (cause.reasonCode) {
                    MqttException.REASON_CODE_FAILED_AUTHENTICATION.toInt() ->
                        return VrmMqttTransportError.AUTHENTICATION_FAILED
                    MqttException.REASON_CODE_NOT_AUTHORIZED.toInt() ->
                        return VrmMqttTransportError.NOT_AUTHORIZED
                    MqttException.REASON_CODE_BROKER_UNAVAILABLE.toInt() ->
                        return VrmMqttTransportError.BROKER_UNAVAILABLE
                    MqttException.REASON_CODE_INVALID_PROTOCOL_VERSION.toInt(),
                    MqttException.REASON_CODE_INVALID_CLIENT_ID.toInt(),
                    -> return VrmMqttTransportError.PROTOCOL_ERROR
                    MqttException.REASON_CODE_CLIENT_TIMEOUT.toInt() ->
                        return VrmMqttTransportError.TIMEOUT
                    MqttException.REASON_CODE_SSL_CONFIG_ERROR.toInt() ->
                        return VrmMqttTransportError.TLS_FAILURE
                    MqttException.REASON_CODE_SUBSCRIBE_FAILED.toInt() ->
                        return VrmMqttTransportError.SUBSCRIBE_FAILED
                    MqttException.REASON_CODE_CLIENT_NOT_CONNECTED.toInt(),
                    MqttException.REASON_CODE_CLIENT_CLOSED.toInt(),
                    -> return VrmMqttTransportError.NOT_CONNECTED
                    MqttException.REASON_CODE_CONNECTION_LOST.toInt() ->
                        return VrmMqttTransportError.NETWORK_UNAVAILABLE
                    MqttException.REASON_CODE_SERVER_CONNECT_ERROR.toInt() -> {
                        val tlsCause = causes.any {
                            it is SSLException || it is CertificateException
                        }
                        return if (tlsCause) {
                            VrmMqttTransportError.TLS_FAILURE
                        } else {
                            VrmMqttTransportError.NETWORK_UNAVAILABLE
                        }
                    }
                }
            }
        }

        for (cause in causes) {
            when (cause) {
                is MqttSecurityException -> return VrmMqttTransportError.AUTHENTICATION_FAILED
                is SSLException, is CertificateException -> return VrmMqttTransportError.TLS_FAILURE
                is SocketTimeoutException -> return VrmMqttTransportError.TIMEOUT
                is UnknownHostException,
                is ConnectException,
                is NoRouteToHostException,
                -> return VrmMqttTransportError.NETWORK_UNAVAILABLE
                is IOException -> return VrmMqttTransportError.NETWORK_UNAVAILABLE
            }
        }
        return VrmMqttTransportError.UNKNOWN
    }
}
