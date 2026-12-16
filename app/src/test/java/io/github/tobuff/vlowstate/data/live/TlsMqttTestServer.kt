// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.KeyStore
import java.util.Collections
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/**
 * Minimaler lokaler MQTT-3.1.1-Testserver über TLS. Er dient ausschließlich
 * Unit-Tests mit testlokalen Zertifikaten und akzeptiert CONNECT, SUBSCRIBE,
 * PINGREQ, DISCONNECT und clientseitige PUBLISH-Pakete. Client-Publishes
 * werden vollständig protokolliert, damit Tests den typisierten Keepalive
 * prüfen und unerwartete Publishes erkennen können.
 */
class TlsMqttTestServer(
    serverKeystoreResource: String,
    private val authReturnCode: Int = 0,
) : Closeable {
    data class ConnectInfo(
        val clientId: String,
        val username: String?,
        val password: String?,
        val keepAliveSeconds: Int,
        val cleanSession: Boolean,
        val protocolLevel: Int,
    )

    data class PublishedMessage(
        val topic: String,
        val payload: String,
        val retain: Boolean,
        val qos: Int,
    )

    private val serverSocket: SSLServerSocket
    private val thread: Thread
    private val outputLock = Any()

    @Volatile
    private var closed = false

    @Volatile
    private var currentSocket: Socket? = null

    @Volatile
    private var currentOutput: OutputStream? = null

    @Volatile
    var connectInfo: ConnectInfo? = null

    val subscriptions: MutableList<List<String>> =
        Collections.synchronizedList(mutableListOf())

    val publishedTopics: MutableList<String> =
        Collections.synchronizedList(mutableListOf())

    val publishedMessages: MutableList<PublishedMessage> =
        Collections.synchronizedList(mutableListOf())

    val port: Int get() = serverSocket.localPort

    init {
        val keyStore = KeyStore.getInstance("PKCS12")
        val stream = checkNotNull(javaClass.getResourceAsStream(serverKeystoreResource)) {
            "Test-Keystore fehlt: $serverKeystoreResource"
        }
        stream.use { keyStore.load(it, TEST_PASSWORD.toCharArray()) }
        val keyManagerFactory = KeyManagerFactory.getInstance(
            KeyManagerFactory.getDefaultAlgorithm(),
        )
        keyManagerFactory.init(keyStore, TEST_PASSWORD.toCharArray())
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(keyManagerFactory.keyManagers, null, null)
        }
        serverSocket = sslContext.serverSocketFactory.createServerSocket(0) as SSLServerSocket
        serverSocket.soTimeout = 500
        thread = Thread { acceptLoop() }.apply {
            isDaemon = true
            name = "tls-mqtt-test-server"
            start()
        }
    }

    fun publish(topic: String, payload: ByteArray): Boolean {
        val output = synchronized(outputLock) { currentOutput } ?: return false
        val topicBytes = topic.toByteArray(Charsets.UTF_8)
        val remaining = 2 + topicBytes.size + payload.size
        val packet = ByteArrayOutputStream()
        packet.write(0x30)
        writeRemainingLength(packet, remaining)
        packet.write((topicBytes.size ushr 8) and 0xFF)
        packet.write(topicBytes.size and 0xFF)
        packet.write(topicBytes)
        packet.write(payload)
        synchronized(outputLock) {
            output.write(packet.toByteArray())
            output.flush()
        }
        return true
    }

    override fun close() {
        closed = true
        runCatching { serverSocket.close() }
        runCatching { currentSocket?.close() }
        runCatching { thread.join(2000) }
    }

    private fun acceptLoop() {
        while (!closed) {
            val socket = try {
                serverSocket.accept() as SSLSocket
            } catch (e: SocketTimeoutException) {
                continue
            } catch (e: Exception) {
                if (closed) break else continue
            }
            currentSocket = socket
            try {
                socket.soTimeout = 5000
                socket.startHandshake()
                val input = socket.inputStream
                val output = socket.outputStream
                synchronized(outputLock) { currentOutput = output }
                handleConnection(input, output)
            } catch (e: Exception) {
                // Handshake-/Lesefehler sind in negativen TLS-Tests erwartet.
            } finally {
                synchronized(outputLock) {
                    if (currentSocket === socket) currentOutput = null
                }
                if (currentSocket === socket) currentSocket = null
                runCatching { socket.close() }
            }
        }
    }

    private fun handleConnection(input: InputStream, output: OutputStream) {
        val connectPacket = readPacket(input) ?: return
        if ((connectPacket.first ushr 4) != PACKET_CONNECT) return
        val info = parseConnect(connectPacket.second) ?: return
        connectInfo = info

        if (authReturnCode != 0) {
            output.write(byteArrayOf(0x20, 0x02, 0x00, authReturnCode.toByte()))
            output.flush()
            return
        }
        output.write(byteArrayOf(0x20, 0x02, 0x00, 0x00))
        output.flush()

        while (!closed) {
            val packet = readPacket(input) ?: break
            val type = packet.first ushr 4
            when (type) {
                PACKET_SUBSCRIBE -> handleSubscribe(packet.second, output)
                PACKET_PUBLISH -> recordClientPublish(packet.first, packet.second)
                PACKET_PINGREQ -> {
                    output.write(byteArrayOf(0xD0.toByte(), 0x00))
                    output.flush()
                }
                PACKET_DISCONNECT -> break
                else -> Unit
            }
        }
    }

    private fun handleSubscribe(payload: ByteArray, output: OutputStream) {
        if (payload.size < 2) return
        val packetId = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
        var position = 2
        val filters = mutableListOf<String>()
        while (position + 2 <= payload.size) {
            val length = ((payload[position].toInt() and 0xFF) shl 8) or
                (payload[position + 1].toInt() and 0xFF)
            position += 2
            if (position + length > payload.size) break
            filters.add(String(payload, position, length, Charsets.UTF_8))
            position += length
            if (position < payload.size) position += 1
        }
        subscriptions.add(filters)
        val suback = ByteArray(4 + filters.size)
        suback[0] = 0x90.toByte()
        suback[1] = (2 + filters.size).toByte()
        suback[2] = (packetId ushr 8).toByte()
        suback[3] = (packetId and 0xFF).toByte()
        for (index in filters.indices) {
            suback[4 + index] = 0x00
        }
        output.write(suback)
        output.flush()
    }

    private fun recordClientPublish(firstByte: Int, payload: ByteArray) {
        if (payload.size < 2) return
        val topicLength = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
        if (2 + topicLength > payload.size) return
        val topic = String(payload, 2, topicLength, Charsets.UTF_8)
        publishedTopics.add(topic)
        publishedMessages.add(
            PublishedMessage(
                topic = topic,
                payload = String(
                    payload.copyOfRange(2 + topicLength, payload.size),
                    Charsets.UTF_8,
                ),
                retain = (firstByte and 0x01) != 0,
                qos = (firstByte shr 1) and 0x03,
            ),
        )
    }

    private fun parseConnect(payload: ByteArray): ConnectInfo? {
        var position = 0

        fun readUInt16(): Int {
            val value = ((payload[position].toInt() and 0xFF) shl 8) or
                (payload[position + 1].toInt() and 0xFF)
            position += 2
            return value
        }

        fun readString(): String {
            val length = readUInt16()
            val value = String(payload, position, length, Charsets.UTF_8)
            position += length
            return value
        }

        fun readBytes(): ByteArray {
            val length = readUInt16()
            val value = payload.copyOfRange(position, position + length)
            position += length
            return value
        }

        val protocolName = readString()
        if (protocolName != "MQTT") return null
        val protocolLevel = payload[position++].toInt() and 0xFF
        val flags = payload[position++].toInt() and 0xFF
        val keepAlive = readUInt16()
        val clientId = readString()
        if ((flags and 0x04) != 0) {
            readString()
            readBytes()
        }
        val username = if ((flags and 0x80) != 0) readString() else null
        val password = if ((flags and 0x40) != 0) {
            String(readBytes(), Charsets.UTF_8)
        } else {
            null
        }
        return ConnectInfo(
            clientId = clientId,
            username = username,
            password = password,
            keepAliveSeconds = keepAlive,
            cleanSession = (flags and 0x02) != 0,
            protocolLevel = protocolLevel,
        )
    }

    private fun readPacket(input: InputStream): Pair<Int, ByteArray>? {
        val first = input.read()
        if (first < 0) return null
        var multiplier = 1
        var remaining = 0
        while (true) {
            val digit = input.read()
            if (digit < 0) return null
            remaining += (digit and 0x7F) * multiplier
            if ((digit and 0x80) == 0) break
            multiplier *= 128
            if (multiplier > 128 * 128 * 128 * 128) return null
        }
        val payload = ByteArray(remaining)
        var offset = 0
        while (offset < remaining) {
            val read = input.read(payload, offset, remaining - offset)
            if (read < 0) return null
            offset += read
        }
        return first to payload
    }

    private fun writeRemainingLength(output: ByteArrayOutputStream, value: Int) {
        var remaining = value
        do {
            var digit = remaining % 128
            remaining /= 128
            if (remaining > 0) digit = digit or 0x80
            output.write(digit)
        } while (remaining > 0)
    }

    companion object {
        private const val TEST_PASSWORD = "testpass"
        private const val PACKET_CONNECT = 1
        private const val PACKET_PUBLISH = 3
        private const val PACKET_SUBSCRIBE = 8
        private const val PACKET_PINGREQ = 12
        private const val PACKET_DISCONNECT = 14
    }
}
