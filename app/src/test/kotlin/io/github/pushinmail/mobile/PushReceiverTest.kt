package io.github.pushinmail.mobile

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.data.storage.AlertEntity
import io.github.pushinmail.mobile.data.storage.AlertFeedback
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.ServerStatus
import io.github.pushinmail.mobile.data.storage.isPlaceholder
import io.github.pushinmail.mobile.domain.AlertChannel
import io.github.pushinmail.mobile.domain.CompanionPayload
import io.github.pushinmail.mobile.notifications.AlertDelivery
import io.github.pushinmail.mobile.notifications.AlertNotifier
import io.github.pushinmail.mobile.notifications.createAlertChannels
import io.github.pushinmail.mobile.push.LoadResult
import io.github.pushinmail.mobile.push.PushReceiver
import io.github.pushinmail.mobile.push.WakeupAlerts
import io.github.pushinmail.mobile.servers.ServerFeed
import java.io.IOException
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLog

private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE

@RunWith(AndroidJUnit4::class)
class PushReceiverTest {
    private val context = testContext()
    private val system = context.getSystemService(NotificationManager::class.java)
    private val notifier = AlertNotifier(context)
    private lateinit var database: PushinMailDatabase
    private val vault = MemoryVault()
    private var now = TEST_NOW
    private val core = FakeCoreServer()
    private val loads = mutableListOf<Pair<String, String>>()
    private val servers by lazy { PairedServers(database, vault) { now } }
    private val delivery by lazy { AlertDelivery(database, notifier) { now } }
    private val feed by lazy { ServerFeed(database, servers, core.client(), delivery, { now }) {} }
    private val wakeups by lazy {
        WakeupAlerts(AlertRepository(database), feed, delivery, { now }) { source, alert -> loads += source to alert }
    }
    private val receiver by lazy { PushReceiver(servers, delivery, wakeups, { 30 * DAY }) { now } }
    private val fixture = Json.parseToJsonElement(
        checkNotNull(javaClass.getResource("/mobile-e2ee.json")).readText()
    ).jsonObject

    @Before
    fun open() {
        createAlertChannels(context)
        database = inMemoryDatabase()
    }

    @After
    fun close() = database.close()

    private fun shown() = system.activeNotifications.associate {
        it.notification.extras.getCharSequence("android.title").toString() to it.notification.channelId
    }

    private suspend fun saved(source: String, id: String): AlertEntity? = AlertRepository(database).find(source, id)

    private fun vectors() = fixture.getValue("vectors").jsonArray.map { it.jsonObject }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private suspend fun connectVectorPhone(
        key: String = fixture.text("keyBase64"),
        device: String = vectors().first().text("deviceId")
    ) = servers.connectForPush(device = device, key = Base64.getDecoder().decode(key))

    private fun frameOf(vector: JsonObject) = vector.getValue("wireEnvelope").toString().encodeToByteArray()

    @Test
    fun `both published vectors notify`() = runBlocking<Unit> {
        now = Instant.parse("2026-01-15T12:06:00Z").toEpochMilli()
        core.beforeReply = { throw IOException("offline") }
        val source = connectVectorPhone()
        vectors().forEach { receiver.receive(source, frameOf(it)) }
        assertEquals(
            mapOf(
                "Security Alert: Sign-in from new device" to AlertChannel.CRITICAL.id,
                "New message" to AlertChannel.URGENT.id
            ),
            shown()
        )
        assertEquals("A new sign-in was detected on your synthetic account.", saved(source, "alert-synth-001")?.bodyText)
        assertEquals(listOf(source to "alert-synth-002"), loads)
    }

    @Test
    fun `a wrong key, device or changed byte never notifies or logs content`() = runBlocking<Unit> {
        now = Instant.parse("2026-01-15T12:06:00Z").toEpochMilli()
        val wrong = fixture.getValue("negativeCases").jsonObject
        val rightDevice = connectVectorPhone()
        val wrongKey = connectVectorPhone(key = wrong.text("wrongKeyBase64"))
        val wrongDevice = connectVectorPhone(device = wrong.text("wrongAadDeviceId"))
        vectors().forEach { vector ->
            receiver.receive(wrongKey, frameOf(vector))
            receiver.receive(wrongDevice, frameOf(vector))
            val relabeled = frameOf(vector).decodeToString().replace(vector.text("deviceId"), wrong.text("wrongAadDeviceId"))
            receiver.receive(wrongDevice, relabeled.encodeToByteArray())
            val data = Base64.getDecoder().decode(vector.getValue("wireEnvelope").jsonObject.text("data"))
            val original = Base64.getEncoder().encodeToString(data)
            data[data.lastIndex] = (data.last().toInt() xor 1).toByte()
            val tampered = frameOf(vector).decodeToString().replace(original, Base64.getEncoder().encodeToString(data))
            receiver.receive(rightDevice, tampered.encodeToByteArray())
        }
        listOf("", "{}", "not json", "{\"v\":2}", "x".repeat(5000)).forEach { receiver.receive(rightDevice, it.encodeToByteArray()) }
        receiver.receive("unknown", frameOf(vectors().first()))
        assertEquals(emptyMap<String, String>(), shown())
        assertEquals(0, AlertRepository(database).observeDelivered().first().size)
        val logs = ShadowLog.getLogsForTag(LOG_TAG).map { it.msg }
        assertEquals(14, logs.size)
        assertTrue(logs.toString(), logs.all { it.matches(Regex("Ignored a push message: [A-Z_]+")) })
    }

    @Test
    fun `one alert that arrives by every route notifies once`() = runBlocking<Unit> {
        val source = servers.connectForPush()
        core.history += FakeCoreServer.Entry("al_1", now, "Synthetic body")
        val push = sealedPush(alertPayload("al_1"))
        receiver.receive(source, push)
        assertEquals(1, shown().size)
        system.cancelAll()
        receiver.receive(source, push)
        receiver.receive(source, sealedPush(wakeupPayload("al_1")))
        feed.refresh(source)
        assertEquals(emptyMap<String, String>(), shown())
        assertEquals(1, AlertRepository(database).observeDelivered().first().size)
    }

    @Test
    fun `old alerts are saved quietly and expired ones are dropped`() = runBlocking<Unit> {
        val source = servers.connectForPush()
        receiver.receive(source, sealedPush(alertPayload("al_old", now - 2 * DAY)))
        receiver.receive(source, sealedPush(wakeupPayload("al_long", now - 2 * DAY)))
        receiver.receive(source, sealedPush(alertPayload("al_expired", now - 31 * DAY)))
        receiver.receive(source, sealedPush(alertPayload("../settings")))
        assertEquals(emptyMap<String, String>(), shown())
        assertEquals(setOf("al_old", "al_long"), AlertRepository(database).observeDelivered().first().map { it.alertId }.toSet())
    }

    @Test
    fun `a disconnected server cannot notify`() = runBlocking<Unit> {
        val source = servers.connectForPush()
        database.pairedServers().markNeedsPairing(source, TEST_DEVICE_ID)
        receiver.receive(source, sealedPush(alertPayload("al_1")))
        assertEquals(emptyMap<String, String>(), shown())
    }

    @Test
    fun `a long alert is loaded before it notifies`() = runBlocking<Unit> {
        val source = servers.connectForPush()
        core.history += FakeCoreServer.Entry("al_1", now, "x".repeat(900))
        receiver.receive(source, sealedPush(wakeupPayload("al_1")))
        assertEquals(mapOf("Title al_1" to AlertChannel.URGENT.id), shown())
        assertEquals(900, saved(source, "al_1")?.bodyText?.length)
        assertEquals(LoadResult.DONE, wakeups.load(source, "al_1"))
        assertEquals(1, core.requests.size)
    }

    @Test
    fun `a long alert that cannot load yet shows a general alert and is replaced without a second sound`() = runBlocking<Unit> {
        val source = servers.connectForPush()
        core.queuedStatuses += listOf(404, 401, 500)
        receiver.receive(source, sealedPush(wakeupPayload("al_1", priority = 3)))
        assertEquals(mapOf("New message" to AlertChannel.CRITICAL.id), shown())
        repeat(2) { assertEquals(LoadResult.TRY_LATER, wakeups.load(source, "al_1")) }

        core.history += FakeCoreServer.Entry("al_1", now, "Synthetic body")
        assertEquals(LoadResult.DONE, wakeups.load(source, "al_1"))
        val replaced = system.activeNotifications.single().notification
        assertEquals("Title al_1", replaced.extras.getCharSequence("android.title").toString())
        assertEquals(android.app.Notification.GROUP_ALERT_SUMMARY, replaced.groupAlertBehavior)
        assertFalse(checkNotNull(saved(source, "al_1")).isPlaceholder)
    }

    @Test
    fun `replacing a general alert leaves no group summary behind`() = runBlocking<Unit> {
        val source = servers.connectForPush()
        core.queuedStatuses += 500
        receiver.receive(source, sealedPush(wakeupPayload("al_1", conversation = "thread")))
        val full = alertPayload("al_1").copy(conversationId = "thread", groupKey = "thread", collapseId = "thread")
        receiver.receive(source, sealedPush(full))
        assertEquals(listOf("Title al_1"), system.activeNotifications.map {
            it.notification.extras.getCharSequence("android.title").toString()
        })
    }

    @Test
    fun `a dismissed general alert does not come back when its text loads`() = runBlocking<Unit> {
        val source = servers.connectForPush()
        core.queuedStatuses += 500
        receiver.receive(source, sealedPush(wakeupPayload("al_1")))
        system.cancelAll()
        core.history += FakeCoreServer.Entry("al_1", now, "Synthetic body")
        feed.refresh(source)
        assertEquals(emptyMap<String, String>(), shown())
        assertEquals("Title al_1", saved(source, "al_1")?.title)
    }

    @Test
    fun `a refused or missing long alert stops retrying and keeps the general alert`() = runBlocking<Unit> {
        val source = servers.connectForPush()
        core.queuedStatuses += 404
        receiver.receive(source, sealedPush(wakeupPayload("al_gone")))
        now += 6 * MINUTE
        assertEquals(LoadResult.UNAVAILABLE, wakeups.load(source, "al_gone"))
        core.queuedStatuses += listOf(401, 401)
        assertEquals(LoadResult.TRY_LATER, wakeups.load(source, "al_gone"))
        now += 2 * MINUTE
        wakeups.load(source, "al_gone")
        assertEquals(ServerStatus.NEEDS_PAIRING, servers.find(source)?.status)
        assertEquals(LoadResult.UNAVAILABLE, wakeups.load(source, "al_gone"))
        assertEquals(setOf("New message"), shown().keys)
    }

    @Test
    fun `mutes apply to long alerts before and after they load`() = runBlocking<Unit> {
        val source = servers.connectForPush()
        receiver.receive(source, sealedPush(alertPayload("al_1").copy(conversationId = "quiet")))
        val first = checkNotNull(saved(source, "al_1"))
        AlertFeedback(database) { now }.muteThread(first)
        system.cancelAll()
        receiver.receive(source, sealedPush(wakeupPayload("al_2", conversation = "quiet")))
        assertEquals(emptyMap<String, String>(), shown())
        assertEquals(emptyList<Any>(), loads)

        AlertFeedback(database) { now }.markSenderNotUrgent(first)
        core.queuedStatuses += 500
        receiver.receive(source, sealedPush(wakeupPayload("al_3")))
        assertEquals(1, shown().size)
        core.history += FakeCoreServer.Entry("al_3", now, "Synthetic body")
        wakeups.load(source, "al_3")
        assertEquals(emptyMap<String, String>(), shown())
        assertEquals("device_sender_muted", saved(source, "al_3")?.suppressionCode)
    }

    @Test
    fun `a payload without text still opens`() = runBlocking<Unit> {
        val source = servers.connectForPush()
        receiver.receive(source, sealedPush(CompanionPayload.Alert("al_1", "not a date")))
        assertEquals(setOf("New message"), shown().keys)
        assertNull(saved(source, "al_1")?.suppressionCode)
    }
}
