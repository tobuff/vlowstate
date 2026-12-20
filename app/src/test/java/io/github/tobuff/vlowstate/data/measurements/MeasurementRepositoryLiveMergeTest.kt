// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

package io.github.tobuff.vlowstate.data.measurements

import io.github.tobuff.vlowstate.data.installations.InMemoryInstallationSelectionStorage
import io.github.tobuff.vlowstate.data.installations.InstallationSelectionStorage
import io.github.tobuff.vlowstate.data.live.LiveMeasurementUpdate
import io.github.tobuff.vlowstate.data.token.FakeTokenCipher
import io.github.tobuff.vlowstate.data.token.InMemoryTokenStorage
import io.github.tobuff.vlowstate.data.token.TokenRepository
import io.github.tobuff.vlowstate.data.vrm.VrmApiClient
import io.github.tobuff.vlowstate.domain.model.DataPoint
import io.github.tobuff.vlowstate.domain.model.DataStatus
import io.github.tobuff.vlowstate.domain.model.MeasurementKind
import io.github.tobuff.vlowstate.domain.model.MeasurementSource
import io.github.tobuff.vlowstate.domain.model.Timestamp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MeasurementRepositoryLiveMergeTest {
    private lateinit var server: MockWebServer
    private var serverShutDown = false
    private val token = "test-token-valid-abcdef-123456"
    private val fixedNow = 1700001900000L

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        if (!serverShutDown) {
            server.shutdown()
        }
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResource("/fixtures/$name")) {
            "Fixture fehlt: $name"
        }.readText()

    private fun fastHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(300, TimeUnit.MILLISECONDS)
        .readTimeout(300, TimeUnit.MILLISECONDS)
        .writeTimeout(300, TimeUnit.MILLISECONDS)
        .callTimeout(800, TimeUnit.MILLISECONDS)
        .build()

    private fun tokenRepository(): TokenRepository {
        val repository = TokenRepository(FakeTokenCipher(), InMemoryTokenStorage())
        repository.saveToken(token)
        return repository
    }

    private fun repository(
        selectionStorage: InstallationSelectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
        cacheStorage: MeasurementCacheStorage = NoOpMeasurementCacheStorage,
        clock: () -> Long = { fixedNow },
        baseUrl: String = server.url("/").toString(),
    ): MeasurementRepository = MeasurementRepository(
        tokenRepository = tokenRepository(),
        selectionStorage = selectionStorage,
        cacheStorage = cacheStorage,
        apiClientFactory = { candidate ->
            VrmApiClient(
                token = candidate,
                baseUrl = baseUrl.toHttpUrl(),
                httpClient = fastHttpClient(),
                maxAttempts = 1,
                retryBaseDelayMillis = 0L,
            )
        },
        clock = clock,
    )

    private fun meResponse(): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody("""{"success":true,"user":{"id":123456,"accessLevel":1}}""")

    private fun installationsResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody(body)

    private fun enqueueInitialLiveFetch() {
        server.enqueue(meResponse())
        server.enqueue(installationsResponse(fixture("installations_extended_live.json")))
    }

    private fun update(
        point: DataPoint,
        value: Double?,
        topic: String = "N/portal/device/${point.name}",
        receivedAt: Timestamp = Timestamp.fromMillis(fixedNow + 5_000L),
        status: DataStatus = if (value == null) DataStatus.UNAVAILABLE else DataStatus.CURRENT,
        consumptionPhase: String? = null,
    ): LiveMeasurementUpdate = LiveMeasurementUpdate(
        dataPoint = point,
        value = value,
        unit = point.unit,
        status = status,
        topic = topic,
        receivedAt = receivedAt,
        consumptionPhase = consumptionPhase,
    )

    @Test
    fun mqttUpdateChangesOnlyMatchingPointAndKeepsRestAsFallback() = runBlocking {
        enqueueInitialLiveFetch()
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(cacheStorage = cache)
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)

        val updateTime = Timestamp.fromMillis(fixedNow + 5_000L)
        val topic = "N/portal/device/battery/0/Soc"
        val applied = repository.applyLiveUpdates(
            101L,
            listOf(update(DataPoint.BATTERY_SOC, 61.2, topic, updateTime)),
        )

        assertTrue(applied)
        var state = repository.state.value
        assertEquals(updateTime, state.lastUpdatedAt)
        val mqttSoc = state.current!!.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(61.2, mqttSoc.value!!, 0.0001)
        assertEquals(DataStatus.CURRENT, mqttSoc.status)
        assertEquals(MeasurementKind.CURRENT, mqttSoc.kind)
        assertEquals(MeasurementSource.VRM_MQTT, mqttSoc.source)
        assertEquals(updateTime, mqttSoc.receivedAt)
        assertEquals(topic, mqttSoc.sourceCode)
        assertNull("MQTT liefert keinen Messzeitpunkt", mqttSoc.timestamp)

        val untouchedPv = state.current!!.snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(1380.0, untouchedPv.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_REST_LIVE, untouchedPv.source)
        assertEquals(Timestamp.fromSeconds(1700001000L), untouchedPv.timestamp)

        val cached = MeasurementCacheCodec.decode(101L, cache.payloadFor(101L)!!)!!
        val cachedSoc = cached.snapshot.series[DataPoint.BATTERY_SOC]!!
        assertEquals(MeasurementSource.VRM_MQTT, cachedSoc.source)
        assertEquals(updateTime, cachedSoc.receivedAt)
        assertEquals(61.2, cachedSoc.latestValue!!, 0.0001)
        assertTrue(cachedSoc.points.isEmpty())
        assertNull(cached.snapshot.measurement(DataPoint.BATTERY_SOC).timestamp)

        val unavailableAt = Timestamp.fromMillis(fixedNow + 6_000L)
        val unavailableApplied = repository.applyLiveUpdates(
            101L,
            listOf(
                update(
                    DataPoint.BATTERY_SOC,
                    null,
                    topic,
                    unavailableAt,
                    status = DataStatus.UNAVAILABLE,
                ),
            ),
        )
        assertTrue(unavailableApplied)
        state = repository.state.value
        val fallbackSoc = state.current!!.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(55.4, fallbackSoc.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_REST_LIVE, fallbackSoc.source)
        assertEquals(DataStatus.CURRENT, fallbackSoc.status)
        val cachedFallback = MeasurementCacheCodec.decode(101L, cache.payloadFor(101L)!!)!!
        assertEquals(
            MeasurementSource.VRM_REST_LIVE,
            cachedFallback.snapshot.series[DataPoint.BATTERY_SOC]!!.source,
        )
    }

    @Test
    fun mqttUnavailableWithoutRestFallbackStaysUnavailableAndIsNeverZero() = runBlocking {
        val body = """
            {
              "success": true,
              "records": [{
                "idSite": 101,
                "name": "Testanlage",
                "last_timestamp": 1700001000,
                "extended": [
                  {"code": "bs", "rawValue": null, "timestamp": 1700001000},
                  {"code": "solar_yield", "rawValue": 1000.0, "timestamp": 1700001000}
                ]
              }]
            }
        """.trimIndent()
        server.enqueue(meResponse())
        server.enqueue(installationsResponse(body))
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(cacheStorage = cache)
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)
        assertNull(repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).value)

        val topic = "N/portal/device/battery/0/Soc"
        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.BATTERY_SOC,
                        42.0,
                        topic,
                        Timestamp.fromMillis(fixedNow + 1_000L),
                    ),
                ),
            ),
        )
        assertEquals(
            42.0,
            repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!,
            0.0001,
        )

        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.BATTERY_SOC,
                        null,
                        topic,
                        Timestamp.fromMillis(fixedNow + 2_000L),
                        status = DataStatus.UNAVAILABLE,
                    ),
                ),
            ),
        )
        val soc = repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.UNAVAILABLE, soc.status)
        assertNull(soc.value)
        assertNull(soc.timestamp)
        assertEquals(MeasurementSource.VRM_MQTT, soc.source)
        val decoded = MeasurementCacheCodec.decode(101L, cache.payloadFor(101L)!!)!!
        val cachedSoc = decoded.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(DataStatus.UNAVAILABLE, cachedSoc.status)
        assertNull(cachedSoc.value)
    }

    @Test
    fun mqttOlderThanRestIsIgnoredButNewerMqttReplacesRest() = runBlocking {
        enqueueInitialLiveFetch()
        val repository = repository()
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)

        val older = repository.applyLiveUpdates(
            101L,
            listOf(
                update(
                    DataPoint.BATTERY_SOC,
                    70.0,
                    receivedAt = Timestamp.fromMillis(fixedNow - 1_000L),
                ),
            ),
        )
        assertFalse(older)
        assertEquals(
            55.4,
            repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!,
            0.0001,
        )

        val newer = repository.applyLiveUpdates(
            101L,
            listOf(
                update(
                    DataPoint.BATTERY_SOC,
                    70.0,
                    receivedAt = Timestamp.fromMillis(fixedNow + 1_000L),
                ),
            ),
        )
        assertTrue(newer)
        val soc = repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(70.0, soc.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_MQTT, soc.source)
    }

    @Test
    fun mqttUpdateDuringRestRefreshSurvivesSnapshotAndCache() = runBlocking {
        val requestSeen = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (request.path == "/users/me") {
                    meResponse()
                } else {
                    requestSeen.countDown()
                    release.await(2, TimeUnit.SECONDS)
                    installationsResponse(fixture("installations_extended_live.json"))
                }
            }
        }
        var now = fixedNow
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(
            selectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
            cacheStorage = cache,
            clock = { now },
        )

        val refreshJob = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            repository.refresh(101L)
        }
        assertTrue(requestSeen.await(2, TimeUnit.SECONDS))

        now = fixedNow + 1_000L
        val topic = "N/portal/device/battery/0/Soc"
        val updateTime = Timestamp.fromMillis(now)
        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(update(DataPoint.BATTERY_SOC, 70.0, topic, updateTime)),
            ),
        )
        assertEquals(
            70.0,
            repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!,
            0.0001,
        )

        release.countDown()
        val result = refreshJob.await()
        assertTrue(result is MeasurementLoadResult.Success)
        val data = (result as MeasurementLoadResult.Success).data
        val soc = data.snapshot.series[DataPoint.BATTERY_SOC]!!
        assertEquals(MeasurementSource.VRM_MQTT, soc.source)
        assertEquals(70.0, soc.latestValue!!, 0.0001)
        assertEquals(updateTime, soc.receivedAt)
        assertEquals(MeasurementSource.VRM_MQTT, data.snapshot.measurement(DataPoint.BATTERY_SOC).source)

        val pv = data.snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(1380.0, pv.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_REST_LIVE, pv.source)
        assertEquals(Timestamp.fromMillis(now), data.fetchedAt)

        val decoded = MeasurementCacheCodec.decode(101L, cache.payloadFor(101L)!!)!!
        val cachedSoc = decoded.snapshot.series[DataPoint.BATTERY_SOC]!!
        assertEquals(MeasurementSource.VRM_MQTT, cachedSoc.source)
        assertEquals(70.0, cachedSoc.latestValue!!, 0.0001)
        assertTrue(cachedSoc.points.isEmpty())
        assertEquals(
            MeasurementSource.VRM_REST_LIVE,
            decoded.snapshot.series[DataPoint.PV_POWER]!!.source,
        )
    }

    @Test
    fun newerRestSnapshotReplacesOlderMqttAfterReconnect() = runBlocking {
        enqueueInitialLiveFetch()
        var now = fixedNow
        val repository = repository(clock = { now })
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)
        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.BATTERY_SOC,
                        70.0,
                        receivedAt = Timestamp.fromMillis(fixedNow + 1_000L),
                    ),
                ),
            ),
        )
        assertEquals(
            MeasurementSource.VRM_MQTT,
            repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).source,
        )

        now = fixedNow + 2_000L
        val updatedInstallations = """
            {
              "success": true,
              "records": [{
                "idSite": 101,
                "name": "Testanlage",
                "last_timestamp": 1700001900,
                "extended": [
                  {"code": "bs", "rawValue": "66.6", "timestamp": 1700001900},
                  {"code": "solar_yield", "rawValue": 900.0, "timestamp": 1700001900}
                ]
              }]
            }
        """.trimIndent()
        server.enqueue(installationsResponse(updatedInstallations))
        val result = repository.refresh(101L)

        assertTrue(result is MeasurementLoadResult.Success)
        val soc = repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(66.6, soc.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_REST_LIVE, soc.source)
        assertEquals(Timestamp.fromSeconds(1700001900L), soc.timestamp)
    }

    @Test
    fun pvMultiSourceUsesFirstValidTopicAndIgnoresOtherTopic() = runBlocking {
        enqueueInitialLiveFetch()
        val repository = repository()
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)

        val topicA = "N/portal/device/pv/0/PvDcPower"
        val topicB = "N/portal/device/pv/1/PvDcPower"
        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.PV_POWER,
                        1200.0,
                        topicA,
                        Timestamp.fromMillis(fixedNow + 1_000L),
                    ),
                ),
            ),
        )
        assertFalse(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.PV_POWER,
                        1300.0,
                        topicB,
                        Timestamp.fromMillis(fixedNow + 2_000L),
                    ),
                ),
            ),
        )
        var pv = repository.state.value.current!!.snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(1200.0, pv.value!!, 0.0001)
        assertEquals(topicA, pv.sourceCode)

        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.PV_POWER,
                        1250.0,
                        topicA,
                        Timestamp.fromMillis(fixedNow + 3_000L),
                    ),
                ),
            ),
        )
        pv = repository.state.value.current!!.snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(1250.0, pv.value!!, 0.0001)
        assertEquals(topicA, pv.sourceCode)
    }

    @Test
    fun consumptionPhaseUpdatesSumToLiveTotalAndReplaceRest() = runBlocking {
        enqueueInitialLiveFetch()
        val cache = InMemoryMeasurementCacheStorage()
        val repository = repository(cacheStorage = cache)
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)
        val base = fixedNow + 1_000L
        val l1 = "N/portal/system/0/Ac/Consumption/L1/Power"
        val l2 = "N/portal/system/0/Ac/Consumption/L2/Power"
        val l3 = "N/portal/system/0/Ac/Consumption/L3/Power"

        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(DataPoint.CONSUMPTION, 200.0, l1, Timestamp.fromMillis(base), consumptionPhase = "L1"),
                    update(DataPoint.CONSUMPTION, 300.0, l2, Timestamp.fromMillis(base + 100L), consumptionPhase = "L2"),
                    update(DataPoint.CONSUMPTION, 100.0, l3, Timestamp.fromMillis(base + 200L), consumptionPhase = "L3"),
                ),
            ),
        )

        val consumption = repository.state.value.current!!.snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(600.0, consumption.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_MQTT, consumption.source)
        assertEquals(DataStatus.CURRENT, consumption.status)
        assertEquals(MeasurementKind.CURRENT, consumption.kind)
        assertEquals(Timestamp.fromMillis(base + 200L), consumption.receivedAt)
        assertNull(consumption.timestamp)
        assertTrue(consumption.sourceCode!!.contains(l1))
        assertTrue(consumption.sourceCode!!.contains(l2))
        assertTrue(consumption.sourceCode!!.contains(l3))

        val snapshot = repository.state.value.current!!.snapshot
        assertEquals(200.0, snapshot.consumptionPhase("L1").value!!, 0.0001)
        assertEquals(300.0, snapshot.consumptionPhase("L2").value!!, 0.0001)
        assertEquals(100.0, snapshot.consumptionPhase("L3").value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_MQTT, snapshot.consumptionPhase("L1").source)

        val cached = MeasurementCacheCodec.decode(101L, cache.payloadFor(101L)!!)!!
        val cachedConsumption = cached.snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(MeasurementSource.VRM_MQTT, cachedConsumption.source)
        assertEquals(600.0, cachedConsumption.value!!, 0.0001)
        assertEquals(200.0, cached.snapshot.consumptionPhase("L1").value!!, 0.0001)
        assertEquals(300.0, cached.snapshot.consumptionPhase("L2").value!!, 0.0001)
        assertEquals(100.0, cached.snapshot.consumptionPhase("L3").value!!, 0.0001)
    }

    @Test
    fun singleConsumptionPhaseBecomesLiveTotal() = runBlocking {
        enqueueInitialLiveFetch()
        val repository = repository()
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)

        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.CONSUMPTION,
                        123.5,
                        "N/portal/system/0/Ac/Consumption/L1/Power",
                        Timestamp.fromMillis(fixedNow + 1_000L),
                        consumptionPhase = "L1",
                    ),
                ),
            ),
        )

        val consumption = repository.state.value.current!!.snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(123.5, consumption.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_MQTT, consumption.source)
    }

    @Test
    fun unavailableConsumptionPhaseFallsBackToRestInsteadOfPartialSum() = runBlocking {
        enqueueInitialLiveFetch()
        val repository = repository()
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)
        val base = fixedNow + 1_000L
        val l1 = "N/portal/system/0/Ac/Consumption/L1/Power"
        val l2 = "N/portal/system/0/Ac/Consumption/L2/Power"
        val l3 = "N/portal/system/0/Ac/Consumption/L3/Power"

        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(DataPoint.CONSUMPTION, 200.0, l1, Timestamp.fromMillis(base), consumptionPhase = "L1"),
                    update(
                        DataPoint.CONSUMPTION,
                        null,
                        l2,
                        Timestamp.fromMillis(base + 100L),
                        status = DataStatus.UNAVAILABLE,
                        consumptionPhase = "L2",
                    ),
                ),
            ),
        )
        var consumption = repository.state.value.current!!.snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(810.0, consumption.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_REST_LIVE, consumption.source)

        assertFalse(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.CONSUMPTION,
                        999.0,
                        l1,
                        Timestamp.fromMillis(base - 100L),
                        consumptionPhase = "L1",
                    ),
                ),
            ),
        )

        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(DataPoint.CONSUMPTION, 300.0, l2, Timestamp.fromMillis(base + 200L), consumptionPhase = "L2"),
                    update(DataPoint.CONSUMPTION, 100.0, l3, Timestamp.fromMillis(base + 300L), consumptionPhase = "L3"),
                ),
            ),
        )
        consumption = repository.state.value.current!!.snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(600.0, consumption.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_MQTT, consumption.source)
    }

    @Test
    fun newerRestSnapshotReplacesComputedConsumptionUntilNewPhasesArrive() = runBlocking {
        enqueueInitialLiveFetch()
        var now = fixedNow
        val repository = repository(clock = { now })
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)
        val base = fixedNow + 1_000L
        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.CONSUMPTION,
                        200.0,
                        "N/portal/system/0/Ac/Consumption/L1/Power",
                        Timestamp.fromMillis(base),
                        consumptionPhase = "L1",
                    ),
                    update(
                        DataPoint.CONSUMPTION,
                        300.0,
                        "N/portal/system/0/Ac/Consumption/L2/Power",
                        Timestamp.fromMillis(base + 100L),
                        consumptionPhase = "L2",
                    ),
                ),
            ),
        )
        assertEquals(
            500.0,
            repository.state.value.current!!.snapshot.measurement(DataPoint.CONSUMPTION).value!!,
            0.0001,
        )

        now = fixedNow + 2_000L
        val updated = """
            {
              "success": true,
              "records": [{
                "idSite": 101,
                "name": "Testanlage",
                "last_timestamp": 1700002900,
                "extended": [
                  {"code": "consumption", "rawValue": 820.0, "timestamp": 1700002900}
                ]
              }]
            }
        """.trimIndent()
        server.enqueue(installationsResponse(updated))
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)
        var consumption = repository.state.value.current!!.snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(820.0, consumption.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_REST_LIVE, consumption.source)

        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.CONSUMPTION,
                        210.0,
                        "N/portal/system/0/Ac/Consumption/L1/Power",
                        Timestamp.fromMillis(now + 1_000L),
                        consumptionPhase = "L1",
                    ),
                    update(
                        DataPoint.CONSUMPTION,
                        310.0,
                        "N/portal/system/0/Ac/Consumption/L2/Power",
                        Timestamp.fromMillis(now + 1_100L),
                        consumptionPhase = "L2",
                    ),
                ),
            ),
        )
        consumption = repository.state.value.current!!.snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(520.0, consumption.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_MQTT, consumption.source)
    }

    @Test
    fun consumptionUpdateWithoutPhaseIsIgnored() = runBlocking {
        enqueueInitialLiveFetch()
        val repository = repository()
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)

        assertFalse(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.CONSUMPTION,
                        123.0,
                        "N/portal/device/consumption/1/Power",
                        Timestamp.fromMillis(fixedNow + 1_000L),
                    ),
                ),
            ),
        )
        val consumption = repository.state.value.current!!.snapshot.measurement(DataPoint.CONSUMPTION)
        assertEquals(810.0, consumption.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_REST_LIVE, consumption.source)
    }

    @Test
    fun invalidOrUnassignedUpdatesDoNotChangeVisibleState() = runBlocking {
        enqueueInitialLiveFetch()
        val repository = repository()
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)
        val before = repository.state.value

        val applied = repository.applyLiveUpdates(
            101L,
            listOf(
                update(DataPoint.PV_POWER, null, status = DataStatus.CURRENT),
                update(DataPoint.PV_POWER, 100.0, status = DataStatus.UNAVAILABLE),
                update(DataPoint.PV_POWER, 100.0, topic = " "),
                update(DataPoint.PV_POWER, 100.0).copy(unit = DataPoint.BATTERY_SOC.unit),
                update(DataPoint.PV_POWER, 100.0, receivedAt = Timestamp.fromMillis(0L)),
                update(DataPoint.PV_POWER, 100.0, status = DataStatus.INVALID),
            ),
        )

        assertFalse(applied)
        assertEquals(before, repository.state.value)
        val pv = repository.state.value.current!!.snapshot.measurement(DataPoint.PV_POWER)
        assertEquals(1380.0, pv.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_REST_LIVE, pv.source)
    }

    @Test
    fun updatesForOtherSiteOrAfterSiteSwitchAreIgnored() = runBlocking {
        val selection = InMemoryInstallationSelectionStorage(value = 101L)
        enqueueInitialLiveFetch()
        val repository = repository(selectionStorage = selection)
        assertTrue(repository.refresh(101L) is MeasurementLoadResult.Success)
        assertTrue(
            repository.applyLiveUpdates(
                101L,
                listOf(
                    update(
                        DataPoint.BATTERY_SOC,
                        61.2,
                        receivedAt = Timestamp.fromMillis(fixedNow + 1_000L),
                    ),
                ),
            ),
        )

        assertFalse(
            repository.applyLiveUpdates(
                102L,
                listOf(update(DataPoint.BATTERY_SOC, 99.0)),
            ),
        )
        assertEquals(101L, repository.state.value.current!!.siteId)
        assertEquals(
            61.2,
            repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!,
            0.0001,
        )

        val otherSiteBody = """
            {
              "success": true,
              "records": [{
                "idSite": 202,
                "name": "Zweite Anlage",
                "last_timestamp": 1700001000,
                "extended": [
                  {"code": "bs", "rawValue": 33.3, "timestamp": 1700001000}
                ]
              }]
            }
        """.trimIndent()
        server.enqueue(installationsResponse(otherSiteBody))
        assertTrue(repository.refresh(202L) is MeasurementLoadResult.Success)
        assertEquals(202L, repository.state.value.current!!.siteId)
        assertEquals(
            33.3,
            repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!,
            0.0001,
        )
        assertEquals(
            MeasurementSource.VRM_REST_LIVE,
            repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).source,
        )

        // Alte Anlage wird nicht vermischt; ausgewählte Anlage ist noch 101.
        assertFalse(
            repository.applyLiveUpdates(
                101L,
                listOf(update(DataPoint.BATTERY_SOC, 88.0)),
            ),
        )
        selection.value = 202L
        assertTrue(
            repository.applyLiveUpdates(
                202L,
                listOf(
                    update(
                        DataPoint.BATTERY_SOC,
                        44.4,
                        receivedAt = Timestamp.fromMillis(fixedNow + 10_000L),
                    ),
                ),
            ),
        )
        var state = repository.state.value
        assertEquals(202L, state.current!!.siteId)
        assertEquals(44.4, state.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
        assertEquals(
            MeasurementSource.VRM_MQTT,
            state.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).source,
        )

        assertFalse(
            repository.applyLiveUpdates(
                101L,
                listOf(update(DataPoint.BATTERY_SOC, 77.7)),
            ),
        )
        state = repository.state.value
        assertEquals(202L, state.current!!.siteId)
        assertEquals(44.4, state.current!!.snapshot.measurement(DataPoint.BATTERY_SOC).value!!, 0.0001)
    }

    @Test
    fun average15MinValuesAreNeverOverwrittenByMqtt() = runBlocking {
        val legacyV2 = """
            {
              "version": 2,
              "siteId": 101,
              "fetchedAtEpochMillis": 1700001900000,
              "freshnessMaxAgeMillis": 2700000,
              "series": [
                {
                  "dataPoint": "BATTERY_SOC",
                  "sourceCode": "bs",
                  "kind": "AVERAGE_15_MIN",
                  "status": "CURRENT",
                  "windowSeconds": 900,
                  "points": [{"timestampMillis": 1700001000000, "mean": 55.4}]
                }
              ]
            }
        """.trimIndent()
        val cache = InMemoryMeasurementCacheStorage()
        cache.put(101L, legacyV2)
        val deadServer = MockWebServer().also { it.start() }
        val deadUrl = deadServer.url("/").toString()
        deadServer.shutdown()
        val repository = repository(
            selectionStorage = InMemoryInstallationSelectionStorage(value = 101L),
            cacheStorage = cache,
            baseUrl = deadUrl,
        )

        val refresh = repository.refreshSelected()
        assertEquals(MeasurementLoadResult.Failure(MeasurementLoadError.OFFLINE), refresh)
        val before = repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(MeasurementKind.AVERAGE_15_MIN, before.kind)
        assertEquals(55.4, before.value!!, 0.0001)

        val applied = repository.applyLiveUpdates(
            101L,
            listOf(
                update(
                    DataPoint.BATTERY_SOC,
                    99.9,
                    receivedAt = Timestamp.fromMillis(fixedNow + 1_000L),
                ),
            ),
        )

        assertFalse(applied)
        val after = repository.state.value.current!!.snapshot.measurement(DataPoint.BATTERY_SOC)
        assertEquals(MeasurementKind.AVERAGE_15_MIN, after.kind)
        assertEquals(55.4, after.value!!, 0.0001)
        assertEquals(MeasurementSource.VRM_REST_LIVE, after.source)
        assertEquals(legacyV2, cache.payloadFor(101L))
    }
}
