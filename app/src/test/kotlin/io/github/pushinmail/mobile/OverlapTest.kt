package io.github.pushinmail.mobile

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.NewPairing
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.data.storage.ServerStatus
import io.github.pushinmail.mobile.notifications.AlertDelivery
import io.github.pushinmail.mobile.notifications.AlertNotifier
import io.github.pushinmail.mobile.notifications.AlertPoster
import io.github.pushinmail.mobile.notifications.createAlertChannels
import io.github.pushinmail.mobile.push.PushEndpoints
import io.github.pushinmail.mobile.push.PushReceiver
import io.github.pushinmail.mobile.push.WakeupAlerts
import io.github.pushinmail.mobile.servers.ServerFeed
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val HOST = "core.example.com"
private const val APP_ADDRESS = "https://push.example.com/upBBBBBBBBBBBB?up=1"
private const val DAY_MS = 24L * 60 * 60 * 1000

@RunWith(AndroidJUnit4::class)
class OverlapTest {
    private class Phone(steps: Steps) {
        private val system = testContext().getSystemService(NotificationManager::class.java)
        private val notifier = AlertNotifier(testContext())
        private val addresses = ConcurrentHashMap<String, String>()
        val posted: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val database = inMemoryDatabase(steps::reach)
        val vault = MemoryVault().apply { beforeUse = steps::reach }
        val core = FakeCoreServer().apply {
            beforeReply = { request ->
                steps.reach()
                val address = Regex("\"pushEndpoint\":\"([^\"]+)\"").find(request.body.toByteArray().decodeToString())
                if (address != null) addresses[request.headers[HttpHeaders.Authorization].orEmpty()] = address.groupValues[1]
                steps.reach()
            }
        }
        private val client = core.client()
        val servers = PairedServers(database, vault) { TEST_NOW }
        private val poster = AlertPoster { alert, channel -> notifier.post(alert, channel).also { posted += alert.alertId } }
        private val delivery = AlertDelivery(database, poster) { TEST_NOW }
        val feed = ServerFeed(database, servers, client, delivery, { TEST_NOW }) {}
        val endpoints = PushEndpoints(servers, feed, client)
        private val wakeups = WakeupAlerts(AlertRepository(database), feed, delivery, { TEST_NOW }) { _, _ -> }
        private val receiver = PushReceiver(servers, delivery, wakeups, { 30 * DAY_MS }) { TEST_NOW }

        init {
            system.cancelAll()
            createAlertChannels(testContext())
        }

        suspend fun pair(device: String = TEST_DEVICE_ID): String {
            val token = "pmd_$device"
            addresses["Bearer $token"] = TEST_TOPIC
            val secrets = mapOf(
                ServerSecret.API_TOKEN to token,
                ServerSecret.TOPIC_URL to TEST_TOPIC,
                ServerSecret.REGISTERED_ENDPOINT to TEST_TOPIC,
                ServerSecret.REPORTED_CONNECTION to "mobile-e2ee"
            ).mapValues { SecretValue.ofText(it.value) } + (ServerSecret.E2EE_KEY to SecretValue(testKey))
            return servers.connect(NewPairing("https://$HOST", device, HOST, secrets))
        }

        suspend fun pairAgain() {
            servers.all().forEach { database.pairedServers().markNeedsPairing(it.sourceId, it.deviceId) }
            pair("dev_new")
        }

        suspend fun remove(source: String) = AlertDelivery.withoutNotifying {
            servers.remove(source)
            notifier.dismissSource(source)
        }

        suspend fun useAppAddress(source: String) =
            servers.saveSecret(source, ServerSecret.DISTRIBUTOR_ENDPOINT, SecretValue.ofText(APP_ADDRESS))

        suspend fun receiveAlert(source: String) = receiver.receive(source, sealedPush(alertPayload("al_1")))

        suspend fun receiveWakeup(source: String) = receiver.receive(source, sealedPush(wakeupPayload("al_1")))

        suspend fun assertConsistent(mostPosts: Int = 1) {
            val all = servers.all()
            assertEquals("secrets without a server", emptySet<String>(), vault.saved.keys.map { it.accountId }.toSet() - all.map { it.sourceId }.toSet())
            all.filter { it.status == ServerStatus.CONNECTED }.forEach { server ->
                val token = servers.readSecret(server.sourceId, ServerSecret.API_TOKEN)?.revealText()
                assertEquals("the token belongs to the paired device", "pmd_${server.deviceId}", token)
                val topic = servers.readSecret(server.sourceId, ServerSecret.TOPIC_URL)?.revealText()
                val wanted = servers.readSecret(server.sourceId, ServerSecret.DISTRIBUTOR_ENDPOINT)?.revealText() ?: topic
                if (!endpoints.needsSync(server.sourceId)) {
                    assertEquals("the server sends to the address the phone listens on", wanted, addresses["Bearer $token"])
                }
            }
            val delivered = AlertRepository(database).observeDelivered(50).first()
            val shown = system.activeNotifications.count { it.tag?.startsWith("alert:") == true }
            assertTrue("$shown notifications for ${delivered.size} alerts", shown <= delivered.size)
            assertTrue("notified too often: $posted", posted.size <= mostPosts)
        }

        suspend fun catchUp() {
            servers.all().filter { it.status == ServerStatus.CONNECTED }.forEach {
                endpoints.sync(it.sourceId)
                feed.refresh(it.sourceId)
            }
        }

        suspend fun deliveredIds() = AlertRepository(database).observeDelivered(50).first().map { it.alertId }
    }

    private val works: Map<String, suspend (Phone, String) -> Unit> = mapOf(
        "refresh" to { phone, source -> phone.feed.refresh(source) },
        "address update" to { phone, source -> phone.endpoints.sync(source) },
        "alert" to { phone, source -> phone.receiveAlert(source) },
        "long alert" to { phone, source -> phone.receiveWakeup(source) }
    )

    private suspend fun prepared(steps: Steps): Pair<Phone, String> {
        val phone = Phone(steps)
        phone.core.history += FakeCoreServer.Entry("al_1", TEST_NOW, "Synthetic body")
        val source = phone.pair()
        phone.useAppAddress(source)
        return phone to source
    }

    private fun overlapEveryWorkWith(check: suspend (Phone, String) -> Unit, other: suspend (Phone, String) -> Unit) = runBlocking {
        works.forEach { (name, work) ->
            atEveryStep(atLeast = 2) { steps ->
                val (phone, source) = prepared(steps)
                steps.overlapWith { other(phone, source) }
                val error = runCatching { work(phone, source) }.exceptionOrNull()
                val isReached = steps.wasReached
                steps.finish()
                try {
                    assertEquals("$name should end normally", null, error)
                    if (isReached) check(phone, source)
                    phone.assertConsistent()
                } catch (failure: AssertionError) {
                    throw AssertionError("$name: ${failure.message} (work ended with $error)", failure)
                } finally {
                    phone.database.close()
                }
            }
        }
    }

    @Test
    fun `removing a server during any work leaves nothing behind`() = overlapEveryWorkWith({ phone, _ ->
        assertEquals(emptyList<String>(), phone.deliveredIds())
        assertEquals(emptySet<Any>(), phone.vault.saved.keys.toSet())
    }) { phone, source -> phone.remove(source) }

    @Test
    fun `pairing again during any work keeps the new pairing complete`() = overlapEveryWorkWith({ phone, _ ->
        assertEquals(listOf("dev_new"), phone.servers.all().map { it.deviceId })
        phone.assertConsistent()
        phone.catchUp()
        assertEquals(listOf("al_1"), phone.deliveredIds())
    }) { phone, _ -> phone.pairAgain() }

    @Test
    fun `any two kinds of work together notify once and lose nothing`() {
        works.values.forEach { second ->
            overlapEveryWorkWith({ phone, _ ->
                phone.catchUp()
                assertEquals(listOf("al_1"), phone.deliveredIds())
                assertEquals(listOf("al_1"), phone.posted)
            }, second)
        }
    }

    @Test
    fun `work that stops at any step is finished by the next run`() = runBlocking {
        val all = works + mapOf("pairing again" to { phone: Phone, _: String -> phone.pairAgain() })
        all.forEach { (name, work) ->
            atEveryStep(atLeast = 2) { steps ->
                val (phone, source) = prepared(steps)
                steps.stopProcess()
                val error = runCatching { work(phone, source) }.exceptionOrNull()
                steps.finish()
                val ending = generateSequence(error) { it.cause }.any { it is ProcessStopped }
                assertTrue("$name ended with $error", if (steps.wasReached) ending else error == null)
                phone.assertConsistent()
                if (phone.servers.all().any { it.status == ServerStatus.NEEDS_PAIRING }) phone.pairAgain()
                work(phone, source)
                phone.catchUp()
                phone.assertConsistent(mostPosts = 2)
                assertEquals(name, listOf("al_1"), phone.deliveredIds())
                phone.database.close()
            }
        }
    }
}
