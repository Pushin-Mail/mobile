package io.github.pushinmail.mobile

import android.app.NotificationManager
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.connectors.push.PushSocket
import io.github.pushinmail.mobile.data.secrets.KeyProtection
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.notifications.createAlertChannels
import io.github.pushinmail.mobile.push.SocketListener
import io.github.pushinmail.mobile.push.WebSocketTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SocketListenerTest {
    private val context = testContext()
    private lateinit var database: PushinMailDatabase
    private val vault = MemoryVault()
    private val container by lazy {
        AppContainer(
            context = context,
            vault = vault,
            keyProtection = { KeyProtection.HARDWARE },
            openDatabase = { database },
            deleteDatabase = {},
            now = { TEST_NOW },
            newHttpClient = { FakeCoreServer().http() },
            scheduleServerCheck = {}
        )
    }

    @Before
    fun open() {
        createAlertChannels(context)
        database = inMemoryDatabase()
    }

    @After
    fun close() = database.close()

    private suspend fun listenOnce(source: String, texts: List<String>): String = runBlocking {
        val url = CompletableDeferred<String>()
        val handled = CompletableDeferred<Unit>()
        val socket = PushSocket { address, onText ->
            texts.forEach { onText(it) }
            handled.complete(Unit)
            url.complete(address)
            awaitCancellation()
        }
        val received: suspend (String, ByteArray) -> Unit = { _, _ -> }
        val job: Job = launch { SocketListener(container, received) { socket }.listen(source) { work -> work() } }
        handled.await()
        url.await().also { job.cancel() }
    }

    @Test
    fun `remembers its place in a topic and starts over in a new one`() = runBlocking<Unit> {
        val servers = container.servers(checkNotNull(container.open()))
        val source = servers.connectForPush()
        val message = """{"id":"m1","event":"message","message":"ignored"}"""
        assertTrue(listenOnce(source, listOf(message)).endsWith("since=all"))
        assertTrue(listenOnce(source, emptyList()).endsWith("since=m1"))
        servers.saveSecret(source, ServerSecret.TOPIC_URL, SecretValue.ofText(TEST_TOPIC.replace('A', 'B')))
        assertTrue(listenOnce(source, emptyList()).endsWith("since=all"))
    }

    @Test
    fun `the connection service starts only when a server needs it`() = runBlocking<Unit> {
        val started = mutableListOf<Intent>()
        val transport = WebSocketTransport(context) { started += it }
        transport.serve(emptySet())
        assertEquals(0, started.size)
        transport.serve(setOf("one"))
        transport.serve(setOf("one", "two"))
        assertEquals(1, started.size)
        assertEquals(setOf("one", "two"), transport.sourceIds.value)
    }

    @Test
    fun `the user is told when Android refuses the connection service`() = runBlocking<Unit> {
        WebSocketTransport(context) { throw IllegalStateException("not allowed") }.serve(setOf("one"))
        val shown = context.getSystemService(NotificationManager::class.java).activeNotifications.single()
        assertEquals("New alerts are paused", shown.notification.extras.getCharSequence("android.title").toString())
    }
}
