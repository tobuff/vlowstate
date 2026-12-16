// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import android.content.Context
import io.github.tobuff.vlowstate.R
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

/**
 * Strikte TLS-Vertrauensstellung für den Victron-Cloud-MQTT-Broker.
 *
 * Als Vertrauensanker dient ausschließlich die offizielle `venus-ca.crt` aus
 * `victronenergy/dbus-flashmq` (MIT-Lizenz, Master-Commit
 * `88d485fe45a0573940a0d7ab84fa2827a467bb9d`, SHA-256
 * `cb326b3788d11109fc0a1d16006c62e1e4996e7b6eb141c680cca1a3d7058710`).
 * Es gibt keinen Trust-all-Manager; die Hostnameprüfung erfolgt im
 * Paho-Transport über die HTTPS-Endpunkt-Identifikation.
 */
object VrmMqttTls {
    const val VENUS_CA_SHA256: String =
        "cb326b3788d11109fc0a1d16006c62e1e4996e7b6eb141c680cca1a3d7058710"

    fun loadVenusCa(context: Context): String =
        context.applicationContext.resources
            .openRawResource(R.raw.venus_ca)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }

    fun createSocketFactoryFromResource(context: Context): SSLSocketFactory =
        createSocketFactory(loadVenusCa(context))

    fun createSocketFactory(caPem: String): SSLSocketFactory {
        val certificates = try {
            parseCertificates(caPem)
        } catch (e: CertificateException) {
            throw IllegalArgumentException("CA-PEM konnte nicht gelesen werden")
        }
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
        }
        certificates.forEachIndexed { index, certificate ->
            keyStore.setCertificateEntry("ca-$index", certificate)
        }
        val trustManagerFactory = TrustManagerFactory.getInstance(
            TrustManagerFactory.getDefaultAlgorithm(),
        ).apply {
            init(keyStore)
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, trustManagerFactory.trustManagers, null)
        }
        return sslContext.socketFactory
    }

    private fun parseCertificates(caPem: String): List<X509Certificate> {
        require(caPem.isNotBlank()) { "CA-PEM ist leer" }
        val certificateFactory = CertificateFactory.getInstance("X.509")
        val certificates = certificateFactory
            .generateCertificates(ByteArrayInputStream(caPem.toByteArray(Charsets.UTF_8)))
            .toList()
        require(certificates.isNotEmpty()) { "CA-PEM enthält kein Zertifikat" }
        return certificates.map { certificate ->
            certificate as? X509Certificate
                ?: error("Unerwarteter Zertifikatstyp in CA-PEM")
        }
    }
}
