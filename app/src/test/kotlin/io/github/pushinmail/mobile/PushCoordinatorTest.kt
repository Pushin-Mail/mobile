package io.github.pushinmail.mobile

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.connectors.PushTransport
import io.github.pushinmail.mobile.data.storage.AppSettings
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.data.storage.ServerStatus
import io.github.pushinmail.mobile.notifications.AlertDelivery
import io.github.pushinmail.mobile.notifications.AlertNotifier
import io.github.pushinmail.mobile.push.DistributorTransport
import io.github.pushinmail.mobile.push.PushCoordinator
import io.github.pushinmail.mobile.push.PushEndpoints
import io.github.pushinmail.mobile.push.PushParts
import io.github.pushinmail.mobile.push.SyncResult
import io.github.pushinmail.mobile.push.chooseDistributor
import io.github.pushinmail.mobile.servers.ServerFeed
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLog

private const val PUSH_APP = "org.example.push"
private const val APP_ENDPOINT = "https://push.example.com/upBBBBBBBBBBBB?up=1"

@RunWith(AndroidJUnit4::class)
class PushCoordinatorTest {
    private class FakeDistributor : DistributorTransport {
        override val code = "unifiedpush"
        var apps = listOf(PUSH_APP)
        var current: String? = null
        var served = emptySet<String>()
        val dropped = mutableListOf<String>()

        override fun installed() = apps
        override fun use(distributor: String?): Boolean = (current != distributor).also { current = distributor }
        override fun drop(sourceId: String) {
            dropped += sourceId
        }
        override suspend fun serve(sourceIds: Set<String>) {
            served = sourceIds
        }
    }

    private class FakeSocket : PushTransport {
        override val code = "websocket"
        var served = emptySet<String>()
        override suspend fun serve(sourceIds: Set<String>) {
            served = sourceIds
        }
    }

    private lateinit var database: PushinMailDatabase
    private val vault = MemoryVault()
    private val core = FakeCoreServer()
    private val distributor = FakeDistributor()
    private val socket = FakeSocket()
    private val syncs = mutableListOf<String>()
    private var choice: String? = null
    private val servers by lazy { PairedServers(database, vault) { TEST_NOW } }
    private val endpoints by lazy {
        val client = core.client()
        val delivery = AlertDelivery(database, AlertNotifier(testContext())) { TEST_NOW }
        PushEndpoints(servers, ServerFeed(database, servers, client, delivery, { TEST_NOW }) {}, client)
    }
    private val coordinator by lazy {
        PushCoordinator({ PushParts(servers, endpoints) { choice } }, distributor, socket) { syncs += it }
    }

    @Before
    fun open() {
        database = inMemoryDatabase()
    }

    @After
    fun close() = database.close()

    private suspend fun registered(source: String) =
        servers.readSecret(source, ServerSecret.REGISTERED_ENDPOINT)?.revealText()

    private suspend fun sync(source: String): SyncResult = endpoints.sync(source).also { coordinator.afterSync(source, it) }

    private suspend fun connectThroughApp(): String {
        val source = servers.connectForPush()
        coordinator.reconcile()
        coordinator.onEndpoint(source, APP_ENDPOINT)
        assertEquals(SyncResult.CHANGED, sync(source))
        return source
    }

    @Test
    fun `a push app replaces the built-in connection only after the server accepts its address`() = runTest {
        val source = servers.connectForPush()
        coordinator.reconcile()
        assertEquals(setOf(source), distributor.served)
        assertEquals(setOf(source), socket.served)

        coordinator.onEndpoint(source, APP_ENDPOINT)
        assertEquals(listOf(source), syncs)
        assertEquals(setOf(source), socket.served)
        assertEquals(SyncResult.CHANGED, sync(source))
        assertEquals("""{"pushEndpoint":"$APP_ENDPOINT","connectionType":"unifiedpush"}""", core.lastBody())
        assertEquals(emptySet<String>(), socket.served)
        assertEquals(setOf(source), coordinator.servedByDistributor.value)
        assertEquals(SyncResult.UNCHANGED, sync(source))
        assertEquals(1, core.requests.size)
    }

    @Test
    fun `a phone paired before connection types existed reports its type once and keeps its connection`() = runTest {
        val builtIn = servers.connectForPush()
        servers.deleteSecret(builtIn, ServerSecret.REPORTED_CONNECTION)
        distributor.apps = emptyList()
        coordinator.reconcile()
        assertEquals(listOf(builtIn), syncs)
        core.beforeReply = { throw IOException("reset") }
        assertEquals(SyncResult.TRY_LATER, sync(builtIn))
        assertEquals("the address did not change", TEST_TOPIC, registered(builtIn))
        assertEquals(1, syncs.size)
        core.beforeReply = {}
        assertEquals(SyncResult.UNCHANGED, sync(builtIn))
        assertEquals("""{"pushEndpoint":"$TEST_TOPIC","connectionType":"mobile-e2ee"}""", core.lastBody())
        coordinator.reconcile()
        assertEquals(1, syncs.size)

        distributor.apps = listOf(PUSH_APP)
        coordinator.reconcile()
        coordinator.onEndpoint(builtIn, APP_ENDPOINT)
        assertEquals(SyncResult.CHANGED, sync(builtIn))
        servers.deleteSecret(builtIn, ServerSecret.REPORTED_CONNECTION)
        coordinator.reconcile()
        assertEquals("the push app keeps serving while the type is reported", emptySet<String>(), socket.served)
        assertEquals(SyncResult.UNCHANGED, sync(builtIn))
        assertEquals("""{"pushEndpoint":"$APP_ENDPOINT","connectionType":"unifiedpush"}""", core.lastBody())

        servers.deleteSecret(builtIn, ServerSecret.REPORTED_CONNECTION)
        core.queuedStatuses += 400
        assertEquals(SyncResult.CHANGED, sync(builtIn))
        assertEquals("""{"pushEndpoint":"$TEST_TOPIC","connectionType":"mobile-e2ee"}""", core.lastBody())
        assertEquals(setOf(builtIn), socket.served)
    }

    @Test
    fun `a switch that stops between saving its type and its address is sent again as a new address`() = runTest {
        listOf(ServerSecret.REPORTED_CONNECTION, ServerSecret.REGISTERED_ENDPOINT).forEach { failing ->
            val source = servers.connectForPush(host = "${failing.code}.example.com")
            coordinator.reconcile()
            coordinator.onEndpoint(source, APP_ENDPOINT)
            vault.failOnSave = failing.code
            assertEquals(true, runCatching { endpoints.sync(source) }.isFailure)
            vault.failOnSave = null
            coordinator.reconcile()
            assertEquals(setOf(source), socket.served)
            assertEquals(SyncResult.CHANGED, sync(source))
            assertEquals(APP_ENDPOINT, registered(source))
            assertEquals(emptySet<String>(), socket.served)
        }
    }

    @Test
    fun `a refused old address does not discard a newer one`() = runTest {
        val source = connectThroughApp()
        servers.deleteSecret(source, ServerSecret.REPORTED_CONNECTION)
        val newer = APP_ENDPOINT.replace("B", "C")
        core.queuedStatuses += 400
        core.beforeReply = {
            core.beforeReply = {}
            coordinator.onEndpoint(source, newer)
        }
        assertEquals(SyncResult.CHANGED, sync(source))
        assertEquals(newer, registered(source))
    }

    @Test
    fun `a new address from the push app is registered again`() = runTest {
        val source = connectThroughApp()
        syncs.clear()
        val rotated = APP_ENDPOINT.replace("B", "C")
        coordinator.onEndpoint(source, rotated)
        assertEquals(listOf(source), syncs)
        assertEquals(SyncResult.CHANGED, sync(source))
        assertEquals(rotated, registered(source))
    }

    @Test
    fun `losing the push app returns to the built-in connection and keeps the pairing`() = runTest {
        val source = connectThroughApp()
        val token = servers.readSecret(source, ServerSecret.API_TOKEN)
        distributor.apps = emptyList()
        coordinator.reconcile()
        assertEquals(setOf(source), socket.served)
        assertEquals(SyncResult.CHANGED, sync(source))
        assertEquals("""{"pushEndpoint":"$TEST_TOPIC","connectionType":"mobile-e2ee"}""", core.lastBody())
        assertEquals(TEST_TOPIC, registered(source))
        assertEquals(setOf(source), socket.served)
        assertEquals(ServerStatus.CONNECTED, servers.find(source)?.status)
        assertEquals(token, servers.readSecret(source, ServerSecret.API_TOKEN))
    }

    @Test
    fun `a registration the push app ends also returns to the built-in connection`() = runTest {
        val source = connectThroughApp()
        coordinator.onDistributorLost(source)
        assertEquals(setOf(source), socket.served)
        assertEquals(SyncResult.CHANGED, sync(source))
        assertEquals(TEST_TOPIC, registered(source))
    }

    @Test
    fun `a lost reply is registered again even when the address changes back`() = runTest {
        val source = servers.connectForPush()
        coordinator.reconcile()
        coordinator.onEndpoint(source, APP_ENDPOINT)
        core.beforeReply = { throw IOException("reset") }
        assertEquals(SyncResult.TRY_LATER, sync(source))
        assertNull(registered(source))
        assertEquals(setOf(source), socket.served)
        assertEquals("a failed update waits for its own retry", 1, syncs.size)

        core.beforeReply = {}
        coordinator.onDistributorLost(source)
        assertEquals(SyncResult.CHANGED, sync(source))
        assertEquals(TEST_TOPIC, registered(source))
    }

    @Test
    fun `an address the server refuses keeps the built-in connection`() = runTest {
        val source = servers.connectForPush()
        coordinator.reconcile()
        coordinator.onEndpoint(source, "http://push.example.com/up")
        assertEquals(emptyList<String>(), syncs)
        coordinator.onEndpoint(source, APP_ENDPOINT)
        core.queuedStatuses += 400
        assertEquals(SyncResult.CHANGED, sync(source))
        assertEquals(TEST_TOPIC, registered(source))
        assertEquals(setOf(source), socket.served)
        val logs = ShadowLog.getLogsForTag(LOG_TAG).joinToString { it.msg }
        assertEquals(false, logs.contains("upBBBB"))

        coordinator.onEndpoint(source, APP_ENDPOINT)
        syncs.clear()
        core.queuedStatuses += listOf(400, 400)
        assertEquals(SyncResult.REFUSED, sync(source))
        assertEquals(emptyList<String>(), syncs)
    }

    @Test
    fun `an update that ends after the server is removed or paired again saves nothing`() = runTest {
        val source = servers.connectForPush()
        coordinator.onEndpoint(source, APP_ENDPOINT)
        core.beforeReply = {
            database.pairedServers().markNeedsPairing(source, TEST_DEVICE_ID)
            servers.connectForPush(device = "dev_new")
        }
        assertEquals(SyncResult.UNCHANGED, endpoints.sync(source))
        assertEquals(TEST_TOPIC, registered(source))

        coordinator.onEndpoint(source, APP_ENDPOINT)
        core.beforeReply = { servers.remove(source) }
        assertEquals(SyncResult.UNCHANGED, endpoints.sync(source))
        assertEquals(emptySet<Any>(), vault.saved.keys)
    }

    @Test
    fun `a server that needs pairing uses no transport and an unknown registration is dropped`() = runTest {
        val source = connectThroughApp()
        database.pairedServers().markNeedsPairing(source, TEST_DEVICE_ID)
        coordinator.reconcile()
        assertEquals(emptySet<String>(), distributor.served + socket.served)
        coordinator.onEndpoint(source, APP_ENDPOINT)
        coordinator.onEndpoint("removed", APP_ENDPOINT)
        assertEquals(listOf(source, "removed"), distributor.dropped)
        assertEquals(source, servers.connectForPush(device = "dev_new"))
        assertNull(servers.readSecret(source, ServerSecret.DISTRIBUTOR_ENDPOINT))
    }

    @Test
    fun `the user's choice wins and several push apps wait for one`() = runTest {
        assertEquals(PUSH_APP, chooseDistributor(null, listOf(PUSH_APP)))
        assertNull(chooseDistributor(null, listOf(PUSH_APP, "org.example.other")))
        assertEquals("org.example.other", chooseDistributor("org.example.other", listOf(PUSH_APP, "org.example.other")))
        assertNull(chooseDistributor("org.example.removed", listOf(PUSH_APP)))
        val source = connectThroughApp()
        choice = AppSettings.BUILT_IN_PUSH
        coordinator.reconcile()
        assertEquals(emptySet<String>(), distributor.served)
        assertEquals(setOf(source), socket.served)
    }
}
