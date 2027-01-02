package io.github.pushinmail.mobile.connectors.push

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val TOPIC = "https://ntfy.example.com/upAAAAAAAAAAAA?auth=c3ludGhldGlj"

@OptIn(ExperimentalCoroutinesApi::class)
class NtfySubscriptionTest {
    private class FakeHost : SubscriptionHost {
        var position: String? = null
        val received = mutableListOf<String>()
        var connections = 0
        var failures = 0
        var problem: Exception? = null

        override suspend fun lastMessageId() = position
        override suspend fun saveLastMessageId(id: String) {
            position = id
        }
        override suspend fun onConnected() {
            connections++
        }
        override suspend fun onAlive() = Unit
        override suspend fun onMessage(body: ByteArray) {
            problem?.let { throw it }
            received += body.decodeToString()
        }
        override suspend fun onDisconnected(error: Exception?) {
            failures++
        }
    }

    private fun message(id: String, body: String) = """{"id":"$id","time":1,"event":"message","topic":"t","message":"$body"}"""

    @Test
    fun `reads ntfy events and ignores anything else`() {
        assertEquals(NtfyEvent.Opened, parseNtfyEvent("""{"id":"a","event":"open"}"""))
        assertEquals(NtfyEvent.KeepAlive, parseNtfyEvent("""{"id":"a","event":"keepalive"}"""))
        val binary = parseNtfyEvent("""{"id":"a1","event":"message","message":"AAH/","encoding":"base64"}""") as NtfyEvent.Message
        assertArrayEquals(byteArrayOf(0, 1, -1), binary.body)
        listOf("", "[]", "{}", """{"event":"message"}""", """{"id":"a&b","event":"message"}""", """{"event":"other"}""")
            .forEach { assertNull(it, parseNtfyEvent(it)) }
        assertTrue(parseNtfyEvent(message("m1", "x".repeat(60_000))) is NtfyEvent.Message)
        assertNull(parseNtfyEvent(message("m1", "x".repeat(64 * 1024))))
        val damaged = parseNtfyEvent("""{"id":"a1","event":"message","message":"%%","encoding":"base64"}""") as NtfyEvent.Message
        assertEquals(0, damaged.body.size)
    }

    @Test
    fun `asks for everything missed since the last message over a secure connection`() {
        assertEquals("wss://ntfy.example.com/upAAAAAAAAAAAA/ws?auth=c3ludGhldGlj&since=all", ntfySocketUrl(TOPIC, null))
        assertEquals("wss://ntfy.example.com:8443/up1/ws?since=m1", ntfySocketUrl("https://ntfy.example.com:8443/up1", "m1"))
    }

    @Test
    fun `reconnects from the last processed message`() = runTest {
        val host = FakeHost()
        val urls = mutableListOf<String>()
        val subscription = NtfySubscription({ url, onText ->
            urls += url
            onText("""{"event":"open"}""")
            if (urls.size == 1) {
                onText(message("m1", "one"))
                throw IOException("reset")
            }
            awaitCancellation()
        }, TOPIC, host)
        val job = launch { subscription.run() }
        advanceTimeBy(5_000)
        assertEquals(listOf("one"), host.received)
        assertTrue(urls[0].endsWith("since=all"))
        assertTrue(urls[1].endsWith("since=m1"))
        assertEquals(2, host.connections)
        job.cancel()
    }

    @Test
    fun `a message that could not be processed is asked for again`() = runTest {
        val host = FakeHost().apply { problem = IllegalStateException("storage") }
        val subscription = NtfySubscription({ _, onText -> onText(message("m1", "one")) }, TOPIC, host)
        val job = launch { subscription.run() }
        runCurrent()
        assertNull(host.position)
        host.problem = null
        advanceTimeBy(2_001)
        assertEquals("m1" to listOf("one"), host.position to host.received)
        job.cancel()
    }

    @Test
    fun `waits longer after each failure, up to five minutes`() = runTest {
        val host = FakeHost()
        val starts = mutableListOf<Long>()
        val subscription = NtfySubscription({ _, _ ->
            starts += testScheduler.currentTime
            throw IOException("offline")
        }, TOPIC, host)
        val job = launch { subscription.run() }
        advanceTimeBy(30L * 60 * 1000)
        val waits = starts.zipWithNext { a, b -> b - a }
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 64_000L, 128_000L, 256_000L, 300_000L), waits.take(9))
        assertEquals(300_000L, waits.last())
        assertEquals(starts.size, host.failures)
        job.cancel()
    }
}
