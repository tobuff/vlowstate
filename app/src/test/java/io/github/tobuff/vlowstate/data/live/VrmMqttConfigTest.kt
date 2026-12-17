// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VrmMqttConfigTest {
    @Test
    fun constants_matchAdrAndVerifiedPort() {
        assertEquals("ssl", VrmMqttConfig.MQTT_SCHEME)
        assertEquals(8883, VrmMqttConfig.MQTT_PORT)
        assertEquals(30, VrmMqttConfig.PROTOCOL_KEEP_ALIVE_SECONDS)
        assertEquals(10, VrmMqttConfig.CONNECT_TIMEOUT_SECONDS)
        assertEquals(1000L, VrmMqttConfig.BACKOFF_INITIAL_MILLIS)
        assertEquals(2.0, VrmMqttConfig.BACKOFF_FACTOR, 0.0)
        assertEquals(60_000L, VrmMqttConfig.BACKOFF_MAX_MILLIS)
        assertEquals(0.2, VrmMqttConfig.BACKOFF_JITTER_FRACTION, 0.0)
        assertEquals("Token ", VrmMqttConfig.MQTT_PASSWORD_PREFIX)
        assertEquals(30_000L, VrmMqttConfig.KEEPALIVE_INTERVAL_MILLIS)
    }

    @Test
    fun keepAliveRequest_usesOnlyFixedPortalBoundReadTopicAndDocumentedPayloads() {
        val portalId = "portal-abc"
        val topic = VrmMqttConfig.keepAliveTopic(portalId)
        assertEquals("R/$portalId/keepalive", topic)
        assertFalse(topic.startsWith("W/"))
        assertFalse(topic.contains("#"))
        assertFalse(topic.contains("+"))
        assertEquals("", VrmMqttConfig.keepAlivePayload(suppressRepublish = false))
        assertEquals(
            """{"keepalive-options":["suppress-republish"]}""",
            VrmMqttConfig.keepAlivePayload(suppressRepublish = true),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun keepAliveTopic_rejectsWildcardPortalId() {
        VrmMqttConfig.keepAliveTopic("portal/#")
    }

    @Test(expected = IllegalArgumentException::class)
    fun keepAliveTopic_rejectsBlankPortalId() {
        VrmMqttConfig.keepAliveTopic(" ")
    }

    @Test
    fun topicFilters_areBoundToPortalAndContainNoWriteOrBroadWildcards() {
        val portalId = "portal-abc"
        val filters = VrmMqttConfig.topicFiltersForPortal(portalId)

        assertEquals(8, filters.size)
        assertTrue(filters.contains("N/$portalId/system/0/Dc/Battery/Soc"))
        assertTrue(filters.contains("N/$portalId/system/0/Dc/Battery/Power"))
        assertTrue(filters.contains("N/$portalId/system/0/Dc/Battery/Temperature"))
        assertTrue(filters.contains("N/$portalId/pvinverter/+/Ac/Power"))
        assertTrue(filters.contains("N/$portalId/system/0/Dc/Pv/Power"))
        assertTrue(filters.contains("N/$portalId/system/0/Ac/Consumption/+/Power"))
        assertTrue(filters.contains("N/$portalId/grid/+/Ac/Power"))
        assertTrue(filters.contains("N/$portalId/system/0/Ac/Grid/+/Power"))

        for (filter in filters) {
            assertTrue(filter.startsWith("N/$portalId/"))
            assertFalse(filter.contains("#"))
            assertFalse(filter.startsWith("W/"))
            assertFalse(filter.startsWith("R/"))
            assertTrue(VrmMqttConfig.isAllowedTopicFilterForPortal(filter, portalId))
        }
        assertFalse(VrmMqttConfig.isAllowedTopicFilterForPortal("N/$portalId/#", portalId))
        assertFalse(VrmMqttConfig.isAllowedTopicFilterForPortal("N/other/system/0/Dc/Battery/Soc", portalId))
        assertFalse(VrmMqttConfig.isAllowedTopicFilterForPortal("W/$portalId/system/0/Dc/Battery/Soc", portalId))
        assertFalse(VrmMqttConfig.isAllowedTopicFilterForPortal("R/$portalId/keepalive", portalId))
    }

    @Test(expected = IllegalArgumentException::class)
    fun topicFilters_rejectPortalIdWithWildcard() {
        VrmMqttConfig.topicFiltersForPortal("portal/#")
    }

    @Test(expected = IllegalArgumentException::class)
    fun topicFilters_rejectBlankPortalId() {
        VrmMqttConfig.topicFiltersForPortal(" ")
    }

    @Test
    fun portalIdValidation_rejectsSeparatorsAndWildcards() {
        assertTrue(VrmMqttConfig.isValidPortalId("portal-abc_123.example"))
        assertFalse(VrmMqttConfig.isValidPortalId(""))
        assertFalse(VrmMqttConfig.isValidPortalId("portal/abc"))
        assertFalse(VrmMqttConfig.isValidPortalId("portal+abc"))
        assertFalse(VrmMqttConfig.isValidPortalId("portal#abc"))
        assertFalse(VrmMqttConfig.isValidPortalId("portal abc"))
        assertFalse(VrmMqttConfig.isValidPortalId("portal\nabc"))
    }

    @Test
    fun brokerHostValidation_acceptsDnsNamesAndRejectsSchemesAndPaths() {
        assertTrue(VrmMqttConfig.isValidBrokerHost("mqtt50.victronenergy.com"))
        assertTrue(VrmMqttConfig.isValidBrokerHost("localhost"))
        assertFalse(VrmMqttConfig.isValidBrokerHost(""))
        assertFalse(VrmMqttConfig.isValidBrokerHost("ssl://mqtt.example.invalid"))
        assertFalse(VrmMqttConfig.isValidBrokerHost("mqtt.example.invalid/path"))
        assertFalse(VrmMqttConfig.isValidBrokerHost("mqtt.example.invalid:8883"))
        assertFalse(VrmMqttConfig.isValidBrokerHost("mqtt example.invalid"))
        assertFalse(VrmMqttConfig.isValidBrokerHost("mqtt..example.invalid"))
    }

    @Test
    fun brokerUri_usesTlsSchemeAndPort() {
        assertEquals(
            "ssl://mqtt.example.invalid:8883",
            VrmMqttConfig.brokerUri("mqtt.example.invalid"),
        )
        assertEquals(
            "ssl://localhost:12345",
            VrmMqttConfig.brokerUri("localhost", 12345),
        )
    }

    @Test
    fun clientId_isUniqueAndValid() {
        val first = VrmMqttConfig.newClientId(101L)
        val second = VrmMqttConfig.newClientId(101L)

        assertTrue(first.startsWith("vlowstate-101-"))
        assertTrue(Regex("^vlowstate-101-[0-9a-f]{8}$").matches(first))
        assertTrue(VrmMqttConfig.isValidClientId(first))
        assertNotEquals(first, second)
    }

    @Test
    fun backoff_isExponentialCappedAndJittered() {
        val center = LiveBackoff(random = { 0.5 })
        assertEquals(1000L, center.delayMillisForAttempt(1))
        assertEquals(2000L, center.delayMillisForAttempt(2))
        assertEquals(4000L, center.delayMillisForAttempt(3))
        assertEquals(60_000L, center.delayMillisForAttempt(7))
        assertEquals(60_000L, center.delayMillisForAttempt(100))

        val low = LiveBackoff(random = { 0.0 })
        assertEquals(800L, low.delayMillisForAttempt(1))
        assertEquals(1600L, low.delayMillisForAttempt(2))
        assertEquals(48_000L, low.delayMillisForAttempt(7))

        val high = LiveBackoff(random = { 1.0 })
        assertEquals(1200L, high.delayMillisForAttempt(1))
        assertEquals(2400L, high.delayMillisForAttempt(2))
        assertEquals(60_000L, high.delayMillisForAttempt(7))
    }

    @Test
    fun backoff_neverExceedsCapOrFallsBelowZero() {
        val low = LiveBackoff(random = { 0.0 })
        val high = LiveBackoff(random = { 1.0 })
        for (attempt in 1..20) {
            assertTrue(low.delayMillisForAttempt(attempt) in 0L..60_000L)
            assertTrue(high.delayMillisForAttempt(attempt) in 0L..60_000L)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun backoff_rejectsZeroAttempt() {
        LiveBackoff().delayMillisForAttempt(0)
    }
}
