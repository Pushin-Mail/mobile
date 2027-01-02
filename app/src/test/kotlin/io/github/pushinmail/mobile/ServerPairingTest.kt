package io.github.pushinmail.mobile

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.connectors.companion.PairingCode
import io.github.pushinmail.mobile.connectors.companion.PairingCodeResult
import io.github.pushinmail.mobile.connectors.companion.parsePairingCode
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.data.storage.ServerStatus
import io.github.pushinmail.mobile.servers.PairingFailure
import io.github.pushinmail.mobile.servers.PairingOutcome
import io.github.pushinmail.mobile.servers.ServerPairing
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLog

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ServerPairingTest {
    private lateinit var database: PushinMailDatabase
    private val vault = MemoryVault()
    private val core = FakeCoreServer()
    private val client by lazy { core.client() }
    private val servers by lazy { PairedServers(database, vault) { TEST_NOW } }
    private val calls = Mutex()

    @Before
    fun open() {
        database = inMemoryDatabase()
    }

    @After
    fun close() = database.close()

    private fun code(host: String = "core.example.com", device: String = TEST_DEVICE_ID): PairingCode =
        (parsePairingCode(pairingCodeText(host, device)) as PairingCodeResult.Valid).code

    private suspend fun pair(code: PairingCode = code()) = ServerPairing(servers, client, calls).pair(code, "Synthetic phone")

    private suspend fun assertNothingSaved() {
        assertTrue(vault.saved.isEmpty())
        assertTrue(database.sources().observeAll().first().isEmpty())
    }

    @Test
    fun `a claimed code saves the replacement token and one labeled source`() = runTest {
        val sourceId = (pair() as PairingOutcome.Paired).sourceId

        val server = checkNotNull(servers.find(sourceId))
        assertEquals(ServerStatus.CONNECTED, server.status)
        assertEquals("https://core.example.com", server.serverUrl)
        assertEquals("core.example.com", database.sources().find(sourceId)?.label)
        assertEquals(PHONE_TOKEN, servers.readSecret(sourceId, ServerSecret.API_TOKEN)?.revealText())
        val topic = checkNotNull(servers.readSecret(sourceId, ServerSecret.TOPIC_URL)).revealText()
        assertEquals(topic, servers.readSecret(sourceId, ServerSecret.REGISTERED_ENDPOINT)?.revealText())
        assertEquals("""{"pushEndpoint":"$topic","connectionType":"mobile-e2ee","name":"Synthetic phone"}""", core.lastBody())
        assertFalse(vault.saved.values.any { it.revealText() == PAIRING_TOKEN })
    }

    @Test
    fun `an expired or used code is retried for a minute, then leaves nothing behind`() = runTest {
        repeat(5) { core.queuedStatuses += 401 }
        var waits = 0
        val outcome = ServerPairing(servers, client, calls).pair(code(), "Phone") { waits++ }
        assertEquals(PairingOutcome.Failed(PairingFailure.CODE_REFUSED), outcome)
        assertEquals(4, waits)
        assertEquals(65_000L, testScheduler.currentTime)
        assertNothingSaved()
    }

    @Test
    fun `a new code that the server does not see yet still pairs`() = runTest {
        repeat(2) { core.queuedStatuses += 401 }
        assertTrue(pair() is PairingOutcome.Paired)
        assertEquals(3, core.requests.size)
    }

    @Test
    fun `a claim that may have arrived is never sent twice`() = runTest {
        core.beforeReply = { throw IOException("reset") }
        assertEquals(PairingOutcome.Failed(PairingFailure.REPLY_LOST), pair())
        assertEquals(1, core.requests.size)
        assertNothingSaved()
    }

    @Test
    fun `each failure has its own message and leaves nothing behind`() = runTest {
        mapOf(
            500 to PairingFailure.REPLY_LOST,
            503 to PairingFailure.SERVER_NOT_READY,
            404 to PairingFailure.SERVER_UNSUPPORTED,
            302 to PairingFailure.SERVER_UNSUPPORTED
        ).forEach { (status, failure) ->
            core.queuedStatuses += status
            assertEquals(PairingOutcome.Failed(failure), pair())
            assertNothingSaved()
        }
        core.beforeReply = { throw UnknownHostException("core.example.com") }
        assertEquals(PairingOutcome.Failed(PairingFailure.NOT_REACHED), pair())
        core.beforeReply = {}
        core.claimReply = """{"status":"claimed"}"""
        assertEquals(PairingOutcome.Failed(PairingFailure.REPLY_LOST), pair())
        assertNothingSaved()
    }

    @Test
    fun `a storage failure at any write is reported and logs no secret`() = runTest {
        (ServerSecret.entries - ServerSecret.DISTRIBUTOR_ENDPOINT).forEach { name ->
            vault.failOnSave = name.code
            assertEquals(name.code, PairingOutcome.Failed(PairingFailure.NOT_SAVED), pair())
            assertNothingSaved()
        }
        val logged = ShadowLog.getLogs().joinToString("\n") { "${it.msg} ${it.throwable}" }
        listOf(PAIRING_TOKEN, PHONE_TOKEN, TEST_KEY_BASE64, "ntfy.sh/up").forEach { assertFalse(it, logged.contains(it)) }
    }

    @Test
    fun `a process that stops mid-claim leaves nothing behind`() = runTest {
        core.beforeReply = { assertNothingSaved() }
        assertTrue(pair() is PairingOutcome.Paired)
    }

    @Test
    fun `scanning the same code twice claims it once`() = runTest {
        val outcomes = listOf(async { pair() }, async { pair() }).awaitAll()
        assertEquals(1, outcomes.count { it is PairingOutcome.Paired })
        assertEquals(1, outcomes.count { it == PairingOutcome.Failed(PairingFailure.ALREADY_PAIRED) })
        assertEquals(1, core.requests.size)
    }

    @Test
    fun `removing a server while it is paired again leaves no secret without a server`() = runTest {
        val first = (pair() as PairingOutcome.Paired).sourceId
        database.pairedServers().markNeedsPairing(first, TEST_DEVICE_ID)
        core.beforeReply = { servers.remove(first) }
        val second = (pair(code(device = "dev_2")) as PairingOutcome.Paired).sourceId
        assertEquals(listOf(second), servers.all().map { it.sourceId })
        assertEquals(setOf(second), vault.saved.keys.map { it.accountId }.toSet())
    }

    @Test
    fun `pairing a disconnected server again keeps its source and a second server gets its own label`() = runTest {
        val first = (pair() as PairingOutcome.Paired).sourceId
        database.pairedServers().markNeedsPairing(first, TEST_DEVICE_ID)
        val before = servers.find(first) to vault.saved.toMap()
        core.beforeReply = { throw UnknownHostException("core.example.com") }
        assertEquals(PairingOutcome.Failed(PairingFailure.NOT_REACHED), pair(code(device = "dev_2")))
        assertEquals(before, servers.find(first) to vault.saved.toMap())

        core.beforeReply = {}
        assertEquals(PairingOutcome.Paired(first), pair(code(device = "dev_2")))
        assertEquals(ServerStatus.CONNECTED, servers.find(first)?.status)
        val second = (pair(code(device = "dev_4")) as PairingOutcome.Paired).sourceId
        assertEquals("core.example.com (2)", database.sources().find(second)?.label)
    }
}
