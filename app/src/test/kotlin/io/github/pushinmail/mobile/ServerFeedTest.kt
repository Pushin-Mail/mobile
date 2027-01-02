package io.github.pushinmail.mobile

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.data.secrets.SecretScope
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.NewPairing
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.data.storage.ServerStatus
import io.github.pushinmail.mobile.data.storage.SyncCursorEntity
import io.github.pushinmail.mobile.notifications.AlertDelivery
import io.github.pushinmail.mobile.notifications.AlertNotifier
import io.github.pushinmail.mobile.notifications.createAlertChannels
import io.github.pushinmail.mobile.servers.FeedResult
import io.github.pushinmail.mobile.servers.ServerFeed
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE

@RunWith(AndroidJUnit4::class)
class ServerFeedTest {
    private val context = testContext()
    private val system = context.getSystemService(NotificationManager::class.java)
    private val notifier = AlertNotifier(context)
    private lateinit var database: PushinMailDatabase
    private val vault = MemoryVault()
    private var now = TEST_NOW
    private val checks = mutableListOf<String>()
    private val servers by lazy { PairedServers(database, vault) { now } }

    @Before
    fun open() {
        createAlertChannels(context)
        database = inMemoryDatabase()
    }

    @After
    fun close() = database.close()

    private suspend fun connect(host: String, device: String = host): String {
        val secrets = mapOf(ServerSecret.API_TOKEN to SecretValue.ofText(PHONE_TOKEN))
        return servers.connect(NewPairing("https://$host", device, host, secrets))
    }

    private fun feed(core: FakeCoreServer) =
        ServerFeed(database, servers, core.client(), AlertDelivery(database, notifier) { now }, { now }) { checks += it }

    private suspend fun delivered() = AlertRepository(database).observeDelivered(500).first()

    private fun titles() = system.activeNotifications.mapNotNull { it.notification.extras.getCharSequence("android.title")?.toString() }.toSet()

    private fun entry(number: Int, sentAt: Long, body: String = "Body") =
        FakeCoreServer.Entry("al_%04d".format(java.util.Locale.ROOT, 9999 - number), sentAt, body)

    @Test
    fun `two servers and a phone account share one feed with their own labels`() = runTest {
        database.addTestSources()
        AlertDelivery(database, notifier) { now }.deliver(testAlert("local"))
        listOf("one.example.com", "two.example.com").forEach { host ->
            val core = FakeCoreServer().apply { history += entry(1, now) }
            assertEquals(FeedResult.UPDATED, feed(core).refresh(connect(host)))
        }
        val labels = database.sources().observeAll().first().associate { it.id to it.label }
        assertEquals(
            setOf("Synthetic phone", "one.example.com", "two.example.com"),
            delivered().map { labels[it.sourceId] }.toSet()
        )
    }

    @Test
    fun `history from before pairing is silent and later alerts notify once`() = runTest {
        val core = FakeCoreServer().apply { history += entry(1, now - MINUTE) }
        val source = connect("core.example.com")
        feed(core).refresh(source)
        assertEquals(emptySet<String>(), titles())

        now += MINUTE
        core.history += entry(2, now)
        feed(core).refresh(source)
        assertEquals(setOf("Title al_9997"), titles())
        system.cancelAll()
        feed(core).refresh(source)
        assertEquals(emptySet<String>(), titles())

        now += 3 * DAY
        core.history += entry(3, now - 2 * DAY)
        feed(core).refresh(source)
        assertEquals(emptySet<String>(), titles())
        assertEquals(3, delivered().size)
        assertEquals(setOf("Bearer $PHONE_TOKEN"), core.tokens().toSet())
    }

    @Test
    fun `reads every page once and then only what is new`() = runTest {
        val core = FakeCoreServer().apply {
            pageSize = 2
            repeat(5) { history += entry(it, now - DAY + it) }
        }
        val source = connect("core.example.com")
        feed(core).refresh(source)
        assertEquals(3, core.requests.size)
        assertEquals(5, delivered().size)
        core.requests.clear()
        core.history += entry(6, now)
        feed(core).refresh(source)
        assertEquals(1, core.requests.size)
        assertEquals(6, delivered().size)
    }

    @Test
    fun `a failure on any page saves nothing and the next refresh has no gap`() = runTest {
        val core = FakeCoreServer().apply {
            pageSize = 2
            repeat(5) { history += entry(it, now) }
        }
        val source = connect("core.example.com")
        repeat(3) { page ->
            core.requests.clear()
            core.beforeReply = { if (core.requests.size == page + 1) throw IOException("reset") }
            assertEquals(FeedResult.UNAVAILABLE, feed(core).refresh(source))
            assertEquals(0, delivered().size)
        }
        core.beforeReply = {}
        feed(core).refresh(source)
        assertEquals(5, delivered().size)
    }

    @Test
    fun `an empty or sent-only history is normal and skipped mail never notifies`() = runTest {
        val core = FakeCoreServer()
        val source = connect("core.example.com")
        assertEquals(FeedResult.UPDATED, feed(core).refresh(source))
        core.history += entry(1, now).copy(suppressed = "quiet_hours")
        core.history += entry(2, now).copy(suppressed = "made_up")
        feed(core).refresh(source)
        assertEquals(0, delivered().size)
        assertEquals(emptySet<String>(), titles())
        assertEquals("server_quiet_hours", AlertRepository(database).find(source, "al_9998")?.suppressionCode)
        assertEquals("server_other", AlertRepository(database).find(source, "al_9997")?.suppressionCode)
    }

    @Test
    fun `operational alerts keep their urgency and senders can be muted`() = runTest {
        val core = FakeCoreServer().apply { history += entry(1, now).copy(kind = "notification") }
        val source = connect("core.example.com")
        feed(core).refresh(source)
        val alert = delivered().single()
        assertTrue(alert.isUrgent)
        assertEquals("Ann Example" to "ann@example.com", alert.senderName to alert.senderAddress)
    }

    @Test
    fun `a long alert loads its full text when opened`() = runTest {
        val core = FakeCoreServer().apply { history += entry(1, now, body = "x".repeat(900)) }
        val source = connect("core.example.com")
        feed(core).refresh(source)
        val listed = delivered().single()
        assertNull(listed.bodyText)
        assertEquals(200, listed.preview.length)
        feed(core).loadFullText(listed)
        assertEquals(900, delivered().single().bodyText?.length)
    }

    @Test
    fun `one refusal is checked again and only a lasting one disconnects the phone`() = runTest {
        val core = FakeCoreServer()
        val source = connect("core.example.com")
        core.queuedStatuses += 401
        assertEquals(FeedResult.NOT_CONFIRMED, feed(core).refresh(source))
        assertEquals(listOf(source), checks)
        now += MINUTE
        assertEquals(FeedResult.UPDATED, feed(core).refresh(source))
        assertNull(servers.find(source)?.unauthorizedSince)

        core.queuedStatuses += listOf(401, 401, 401)
        feed(core).refresh(source)
        now += MINUTE
        assertEquals(FeedResult.NOT_CONFIRMED, feed(core).refresh(source))
        now += MINUTE
        assertEquals(FeedResult.NEEDS_PAIRING, feed(core).refresh(source))
        assertEquals(ServerStatus.NEEDS_PAIRING, servers.find(source)?.status)
        core.requests.clear()
        assertEquals(FeedResult.NEEDS_PAIRING, feed(core).refresh(source))
        assertEquals(0, core.requests.size)
    }

    @Test
    fun `an old refusal cannot disconnect a server that was just paired again`() = runTest {
        val source = connect("core.example.com", device = "dev_old")
        val stale = checkNotNull(servers.find(source))
        servers.recordUnauthorized(stale)
        database.pairedServers().markNeedsPairing(source, "dev_old")
        connect("core.example.com", device = "dev_new")
        now += 10 * MINUTE
        assertEquals(false, servers.recordUnauthorized(stale))
        assertEquals(ServerStatus.CONNECTED, servers.find(source)?.status)
        assertNull(servers.find(source)?.unauthorizedSince)
    }

    @Test
    fun `a refresh from before pairing again saves nothing`() = runTest {
        val core = FakeCoreServer().apply { history += entry(1, now) }
        val source = connect("core.example.com", device = "dev_old")
        core.beforeReply = {
            database.pairedServers().markNeedsPairing(source, "dev_old")
            assertEquals(source, connect("core.example.com", device = "dev_new"))
        }
        feed(core).refresh(source)
        assertEquals(0, delivered().size)
        assertNull(database.sources().cursor(source, "alerts"))
    }

    @Test
    fun `an overlapping older refresh never moves the position back`() = runTest {
        val core = FakeCoreServer().apply { history += entry(1, now) }
        val source = connect("core.example.com")
        core.beforeReply = {
            core.beforeReply = {}
            database.sources().saveCursor(SyncCursorEntity(source, "alerts", "al_0001", now))
        }
        feed(core).refresh(source)
        assertEquals("al_0001", database.sources().cursor(source, "alerts"))
    }

    @Test
    fun `unpairing waits for a notification that is being shown and then clears it`() = runTest {
        val source = connect("core.example.com")
        var removal: Job? = null
        val delivery = AlertDelivery(database, { alert, channel ->
            removal = launch {
                AlertDelivery.withoutNotifying {
                    servers.remove(source)
                    notifier.dismissSource(source)
                }
            }
            notifier.post(alert, channel)
        }) { now }
        delivery.deliver(testAlert("late", source = source))
        checkNotNull(removal).join()
        assertEquals(emptySet<String>(), titles())
        assertEquals(0, delivered().size)
    }

    @Test
    fun `unpairing during a refresh deletes everything and saves nothing afterwards`() = runTest {
        val core = FakeCoreServer().apply { history += entry(1, now) }
        val source = connect("core.example.com")
        val other = connect("other.example.com")
        feed(core).refresh(source)
        core.history += entry(2, now)
        core.beforeReply = {
            servers.remove(source)
            notifier.dismissSource(source)
        }
        feed(core).refresh(source)
        assertEquals(0, delivered().size)
        assertEquals(emptySet<String>(), titles())
        assertEquals(setOf(other), vault.saved.keys.map(SecretScope::accountId).toSet())
        assertEquals(listOf(other), servers.all().map { it.sourceId })
    }
}
