// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import javax.net.ssl.SSLSocketFactory

class PahoVrmMqttTransportTest {
    private val username = "user@example.invalid"
    private val token = "test-token-not-a-real-secret-12345"
    private val portalId = "portal-abc"

    private fun testSslSocketFactory(): SSLSocketFactory {
        val pem = checkNotNull(javaClass.getResource("/tls/test-ca.pem")).readText()
        return VrmMqttTls.createSocketFactory(pem)
    }

    private fun config(
        port: Int,
        connectTimeoutSeconds: Int = 2,
        socketFactory: SSLSocketFactory = testSslSocketFactory(),
    ): VrmMqttConnectionConfig = VrmMqttConnectionConfig(
        host = "localhost",
        port = port,
        clientId = "vlowstate-101-test",
        keepAliveSeconds = VrmMqttConfig.PROTOCOL_KEEP_ALIVE_SECONDS,
        connectTimeoutSeconds = connectTimeoutSeconds,
        credentials = VrmMqttCredentials(
            username = username,
            password = (VrmMqttConfig.MQTT_PASSWORD_PREFIX + token).toCharArray(),
        ),
        socketFactory = socketFactory,
    )

    private fun unusedPort(): Int = ServerSocket(0).use { it.localPort }

    @Test
    fun connectSubscribeReceiveAndDisconnect_usesTlsAuthAndNoImplicitPublish() = runBlocking {
        val server = TlsMqttTestServer("/tls/server-valid.p12")
        val transport = PahoVrmMqttTransport()
        val received = CompletableDeferred<Pair<String, ByteArray>>()
        val listener = object : VrmMqttTransportListener {
            override fun onConnectionLost(error: VrmMqttTransportError) = Unit
            override fun onMessage(topic: String, payload: ByteArray) {
                received.complete(topic to payload)
            }
        }
        try {
            val connectResult = transport.connect(config(server.port), listener)
            assertEquals(VrmMqttTransportResult.Success, connectResult)

            val info = server.connectInfo
            assertNotNull(info)
            assertEquals("vlowstate-101-test", info!!.clientId)
            assertEquals(username, info.username)
            assertEquals("Token $token", info.password)
            assertEquals(30, info.keepAliveSeconds)
            assertTrue(info.cleanSession)
            assertEquals(4, info.protocolLevel)

            val filters = VrmMqttConfig.topicFiltersForPortal(portalId)
            val subscribeResult = transport.subscribeToInstallation(portalId, filters)
            assertEquals(VrmMqttTransportResult.Success, subscribeResult)
            assertEquals(listOf(filters), server.subscriptions.toList())

            val topic = "N/$portalId/system/0/Dc/Battery/Soc"
            assertTrue(server.publish(topic, """{"value":71.0}""".toByteArray()))
            val (receivedTopic, payload) = withTimeout(2000) { received.await() }
            assertEquals(topic, receivedTopic)
            assertEquals("""{"value":71.0}""", payload.toString(Charsets.UTF_8))

            transport.disconnect()
            assertTrue(server.publishedTopics.isEmpty())
            assertTrue(server.publishedMessages.isEmpty())
        } finally {
            runCatching { transport.disconnect() }
            server.close()
        }
    }

    @Test
    fun requestKeepAliveSendsOnlyFixedReadTopicWithoutRetain() = runBlocking {
        val server = TlsMqttTestServer("/tls/server-valid.p12")
        val transport = PahoVrmMqttTransport()
        try {
            assertEquals(
                VrmMqttTransportResult.Success,
                transport.connect(config(server.port), object : VrmMqttTransportListener {
                    override fun onConnectionLost(error: VrmMqttTransportError) = Unit
                    override fun onMessage(topic: String, payload: ByteArray) = Unit
                }),
            )
            assertEquals(
                VrmMqttTransportResult.Success,
                transport.requestKeepAlive(portalId, suppressRepublish = false),
            )
            assertEquals(
                VrmMqttTransportResult.Success,
                transport.requestKeepAlive(portalId, suppressRepublish = true),
            )
            assertEquals(
                VrmMqttTransportResult.Failure(VrmMqttTransportError.INVALID_CONFIGURATION),
                transport.requestKeepAlive("portal/#", suppressRepublish = false),
            )
            withTimeout(2000) {
                while (server.publishedMessages.size < 2) delay(10)
            }
            val messages = server.publishedMessages.toList()
            assertEquals(2, messages.size)
            assertEquals("R/$portalId/keepalive", messages[0].topic)
            assertEquals("", messages[0].payload)
            assertFalse(messages[0].retain)
            assertEquals(0, messages[0].qos)
            assertEquals("R/$portalId/keepalive", messages[1].topic)
            assertEquals(
                """{"keepalive-options":["suppress-republish"]}""",
                messages[1].payload,
            )
            assertFalse(messages[1].retain)
            assertEquals(0, messages[1].qos)
            assertTrue(messages.all { it.topic == "R/$portalId/keepalive" })
            assertTrue(messages.none { it.topic.startsWith("W/") })

            transport.disconnect()
            assertEquals(
                VrmMqttTransportResult.Failure(VrmMqttTransportError.NOT_CONNECTED),
                transport.requestKeepAlive(portalId, suppressRepublish = false),
            )
        } finally {
            runCatching { transport.disconnect() }
            server.close()
        }
    }

    @Test
    fun authenticationFailureMapsToAuthError() = runBlocking {
        for ((code, expected) in listOf(
            VrmMqttTransportError.AUTHENTICATION_FAILED to 4,
            VrmMqttTransportError.NOT_AUTHORIZED to 5,
        )) {
            val server = TlsMqttTestServer("/tls/server-valid.p12", authReturnCode = expected)
            val transport = PahoVrmMqttTransport()
            try {
                val result = transport.connect(config(server.port), object : VrmMqttTransportListener {
                    override fun onConnectionLost(error: VrmMqttTransportError) = Unit
                    override fun onMessage(topic: String, payload: ByteArray) = Unit
                })
                assertEquals(VrmMqttTransportResult.Failure(code), result)
                assertFalse(result.toString().contains(token))
            } finally {
                runCatching { transport.disconnect() }
                server.close()
            }
        }
    }

    @Test
    fun untrustedCaIsRejectedAsTlsFailure() = runBlocking {
        val server = TlsMqttTestServer("/tls/server-untrusted.p12")
        val transport = PahoVrmMqttTransport()
        try {
            val result = transport.connect(config(server.port), object : VrmMqttTransportListener {
                override fun onConnectionLost(error: VrmMqttTransportError) = Unit
                override fun onMessage(topic: String, payload: ByteArray) = Unit
            })
            assertEquals(
                VrmMqttTransportResult.Failure(VrmMqttTransportError.TLS_FAILURE),
                result,
            )
        } finally {
            runCatching { transport.disconnect() }
            server.close()
        }
    }

    @Test
    fun hostnameMismatchIsRejectedAsTlsFailure() = runBlocking {
        val server = TlsMqttTestServer("/tls/server-wrong-host.p12")
        val transport = PahoVrmMqttTransport()
        try {
            val result = transport.connect(config(server.port), object : VrmMqttTransportListener {
                override fun onConnectionLost(error: VrmMqttTransportError) = Unit
                override fun onMessage(topic: String, payload: ByteArray) = Unit
            })
            assertEquals(
                VrmMqttTransportResult.Failure(VrmMqttTransportError.TLS_FAILURE),
                result,
            )
        } finally {
            runCatching { transport.disconnect() }
            server.close()
        }
    }

    @Test
    fun refusedConnectionMapsToNetworkUnavailable() = runBlocking {
        val transport = PahoVrmMqttTransport()
        val result = transport.connect(
            config(unusedPort(), connectTimeoutSeconds = 1),
            object : VrmMqttTransportListener {
                override fun onConnectionLost(error: VrmMqttTransportError) = Unit
                override fun onMessage(topic: String, payload: ByteArray) = Unit
            },
        )
        assertEquals(
            VrmMqttTransportResult.Failure(VrmMqttTransportError.NETWORK_UNAVAILABLE),
            result,
        )
    }

    @Test
    fun subscribeRejectsBroadWriteReadAndForeignFilters() = runBlocking {
        val server = TlsMqttTestServer("/tls/server-valid.p12")
        val transport = PahoVrmMqttTransport()
        try {
            assertEquals(
                VrmMqttTransportResult.Success,
                transport.connect(config(server.port), object : VrmMqttTransportListener {
                    override fun onConnectionLost(error: VrmMqttTransportError) = Unit
                    override fun onMessage(topic: String, payload: ByteArray) = Unit
                }),
            )
            val invalidFilters = listOf(
                listOf("N/$portalId/#"),
                listOf("N/#"),
                listOf("W/$portalId/system/0/Dc/Battery/Soc"),
                listOf("R/$portalId/keepalive"),
                listOf("N/other/system/0/Dc/Battery/Soc"),
                emptyList(),
            )
            for (filters in invalidFilters) {
                assertEquals(
                    "Filter: $filters",
                    VrmMqttTransportResult.Failure(VrmMqttTransportError.INVALID_CONFIGURATION),
                    transport.subscribeToInstallation(portalId, filters),
                )
            }
            assertTrue(server.subscriptions.isEmpty())
            assertTrue(server.publishedTopics.isEmpty())
        } finally {
            runCatching { transport.disconnect() }
            server.close()
        }
    }

    @Test
    fun transportApiHasNoGenericPublishAndOnlyFixedKeepAliveOperation() {
        val transportMethods = VrmMqttTransport::class.java.methods
            .map { it.name.lowercase() }
        assertTrue(transportMethods.none { it.contains("publish") })
        assertTrue(transportMethods.none { it.contains("write") })
        assertTrue(transportMethods.none { it.contains("send") })
        assertEquals(
            1,
            transportMethods.count { it == "requestkeepalive" },
        )

        val pahoMethods = PahoVrmMqttTransport::class.java.declaredMethods
            .map { it.name.lowercase() }
        assertTrue(pahoMethods.none { it.contains("publish") })

        val coordinatorMethods = ForegroundLiveCoordinator::class.java.methods
            .map { it.name.lowercase() }
        assertTrue(coordinatorMethods.none { it.contains("publish") })
        assertTrue(coordinatorMethods.none { it.contains("write") })
        assertTrue(coordinatorMethods.none { it == "send" })
    }

    @Test
    fun credentialsAndConfigRedactSensitiveValuesInToString() {
        val credentials = VrmMqttCredentials(
            username = username,
            password = ("Token $token").toCharArray(),
        )
        val config = config(8883)
        val resolved = ResolvedLiveConnection(
            siteId = 101L,
            host = "mqtt.example.invalid",
            portalId = portalId,
            username = username,
            token = token,
        )

        for (text in listOf(
            credentials.toString(),
            config.toString(),
            resolved.toString(),
        )) {
            assertFalse(text.contains(username))
            assertFalse(text.contains(token))
            assertFalse(text.contains("Token $token"))
        }
    }
}
