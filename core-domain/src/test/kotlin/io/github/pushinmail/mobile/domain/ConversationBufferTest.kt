package io.github.pushinmail.mobile.domain

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ConversationBufferTest {
    private fun chat(id: String, body: String, accountId: String = "acc-1", convId: String = "room-1") =
        MessageEnvelope(
            id = id,
            messageId = id,
            source = MessageSource(kind = "chat", provider = "matrix"),
            accountId = accountId,
            conversation = Conversation(id = convId, type = "dm", name = "Alice"),
            sender = SenderIdentity(id = "alice", displayName = "Alice"),
            bodyText = body
        )

    @Test
    fun `conformance conversation buffer fixture passes every vector`() {
        val count = runConversationBufferSuite(loadConformanceFixture("conversation-buffer.json"))
        assertTrue("Expected non-zero buffer vectors", count > 0)
    }

    @Test(expected = AssertionError::class)
    fun `buffer suite fails on unknown top-level section`() {
        val fixture = loadConformanceFixture("conversation-buffer.json")
        runConversationBufferSuite(JsonObject(fixture + ("extra" to buildJsonArray {})))
    }

    @Test
    fun `conversationKey cannot collide when ids contain separators`() {
        assertNotEquals(conversationKey("a:b", "c"), conversationKey("a", "b:c"))
        assertNotEquals(conversationKey("a:1:b", "c"), conversationKey("a", "1:b:c"))
        assertNotEquals(conversationKey("", "a:b"), conversationKey("a", "b"))
    }

    @Test
    fun `process death after ingest before flush recovers message`() = runBlocking {
        var nowMs = 1_000L
        var claims = 0
        val storage = FakeConversationBufferStorage()
        val flushed = mutableListOf<List<String>>()
        val config = BufferConfig(debounceMs = 5_000L, maxWaitMs = 20_000L, maxBatchSize = 1)
        val crashing = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) {
            error("simulated crash before flush")
        }
        try {
            crashing.ingest(chat("m1", "hi"))
            fail("expected crash")
        } catch (_: IllegalStateException) {
        }

        val recovered = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) {
            flushed.add(it.messages.map { m -> m.messageId })
        }
        nowMs = 6_000L
        val batches = recovered.flushDue()
        assertEquals(1, batches.size)
        assertEquals(listOf(listOf("m1")), flushed)
    }

    @Test
    fun `process death after claim and after onFlush recovers after lease expiry`() = runBlocking {
        var nowMs = 1_000L
        var claims = 0
        val storage = FakeConversationBufferStorage()
        val config = BufferConfig(debounceMs = 5_000L, maxWaitMs = 20_000L, claimLeaseMs = 30_000L)
        val key = conversationKey("acc-1", "room-1")

        val setup = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) {}
        setup.ingest(chat("m1", "one"))

        storage.update(key) { state ->
            applyClaimTransition(state, key, "manual", config, "c-dead", currentMs = 6_000L, onlyIfDue = false)
        }
        nowMs = 6_000L
        assertNull(setup.flush(key))
        assertEquals(36_000L, setup.nextDueAt())

        nowMs = 35_999L
        assertTrue(setup.flushDue().isEmpty())

        val delivered = mutableListOf<List<String>>()
        val recovered = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) {
            delivered.add(it.messages.map { m -> m.messageId })
        }
        nowMs = 36_000L
        val batches = recovered.flushDue()
        assertEquals(1, batches.size)
        assertEquals(listOf(listOf("m1")), delivered)
    }

    @Test
    fun `overlapping flushes respect live lease and reclaim expired lease in order`() = runBlocking {
        var nowMs = 1_000L
        var claims = 0
        val storage = FakeConversationBufferStorage()
        val config = BufferConfig(debounceMs = 5_000L, maxWaitMs = 40_000L, claimLeaseMs = 10_000L)
        val key = conversationKey("acc-1", "room-1")
        val received = mutableListOf<List<String>>()
        var workerBResult: EnvelopeBatch? = null
        var workerAReclaimedResult: EnvelopeBatch? = null

        val workerB = ConversationBuffer(storage, config, { nowMs }, { "b${++claims}" }) {
            received.add(it.messages.map { m -> m.messageId })
        }
        val workerA = ConversationBuffer(storage, config, { nowMs }, { "a${++claims}" }) { batch ->
            received.add(batch.messages.map { m -> m.messageId })
            workerBResult = workerB.flush(key)
            workerB.ingest(chat("m2", "arrived during flush"))
            nowMs = 20_000L
            workerAReclaimedResult = workerB.flush(key)
        }

        workerA.ingest(chat("m1", "first"))
        nowMs = 6_000L
        workerA.flush(key)

        assertNull(workerBResult)
        assertNotNull(workerAReclaimedResult)
        assertEquals(listOf("m1", "m2"), workerAReclaimedResult!!.messages.map { it.messageId })
        assertNull(storage.snapshot(key)?.inFlight)
        assertTrue(storage.snapshot(key)?.pending.orEmpty().isEmpty())
    }

    @Test
    fun `message arriving during flush stays pending and is flushed once`() = runBlocking {
        var nowMs = 1_000L
        var claims = 0
        val storage = FakeConversationBufferStorage()
        val config = BufferConfig(debounceMs = 5_000L, maxWaitMs = 40_000L, claimLeaseMs = 60_000L)
        val key = conversationKey("acc-1", "room-1")
        val seen = mutableListOf<List<String>>()
        lateinit var buffer: ConversationBuffer
        buffer = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) { batch ->
            seen.add(batch.messages.map { it.messageId })
            if (batch.messages.any { it.messageId == "m1" }) {
                nowMs = 7_000L
                buffer.ingest(chat("m2", "during"))
            }
        }

        buffer.ingest(chat("m1", "first"))
        nowMs = 6_000L
        buffer.flush(key)
        assertEquals(listOf(listOf("m1")), seen)
        assertEquals(listOf("m2"), storage.snapshot(key)?.pending?.map { it.messageId })
        assertEquals(12_000L, buffer.nextDueAt())

        nowMs = 12_000L
        val second = buffer.flushDue()
        assertEquals(1, second.size)
        assertEquals(listOf(listOf("m1"), listOf("m2")), seen)
        assertNull(buffer.nextDueAt())
    }

    @Test
    fun `failing onFlush restores messages in front of pending with retry delay`() = runBlocking {
        var nowMs = 1_000L
        var claims = 0
        var shouldFail = true
        val storage = FakeConversationBufferStorage()
        val config = BufferConfig(debounceMs = 500L, maxWaitMs = 20_000L, claimLeaseMs = 60_000L)
        val key = conversationKey("acc-1", "room-1")
        lateinit var buffer: ConversationBuffer
        buffer = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) {
            if (shouldFail) {
                nowMs = 2_000L
                buffer.ingest(chat("m2", "new"))
                throw IllegalStateException("downstream down")
            }
        }

        buffer.ingest(chat("m1", "orig"))
        try {
            buffer.flush(key)
            fail("expected failure")
        } catch (err: IllegalStateException) {
            assertEquals("downstream down", err.message)
        }
        val state = storage.snapshot(key)!!
        assertNull(state.inFlight)
        assertEquals(listOf("m1", "m2"), state.pending.map { it.messageId })
        assertEquals(2_000L, state.nextFlushAt)

        shouldFail = false
        nowMs = 2_000L
        val recovered = buffer.flushDue()
        assertEquals(listOf("m1", "m2"), recovered.single().messages.map { it.messageId })
    }

    @Test
    fun `failing onFlush preserves original error when rollback storage write fails`() = runBlocking {
        val storage = FakeConversationBufferStorage()
        val config = BufferConfig(debounceMs = 5_000L)
        val key = conversationKey("acc-1", "room-1")
        val buffer = ConversationBuffer(storage, config, { 1_000L }, { "c1" }) {
            storage.failUpdateWhen = { _, _ -> RuntimeException("disk full") }
            throw IllegalStateException("root failure")
        }
        buffer.ingest(chat("m1", "msg"))
        try {
            buffer.flush(key)
            fail("expected root failure")
        } catch (err: IllegalStateException) {
            assertEquals("root failure", err.message)
            assertEquals(1, err.suppressed.size)
            assertEquals("disk full", err.suppressed[0].message)
        }
    }

    @Test
    fun `a timeout in one conversation restores it and lets the others flush`() = runBlocking {
        var nowMs = 1_000L
        val storage = FakeConversationBufferStorage()
        val delivered = mutableListOf<String>()
        val buffer = ConversationBuffer(storage, BufferConfig(), { nowMs }, { "c1" }) { batch ->
            if (batch.conversation.id == "slow") withTimeout(1) { awaitCancellation() }
            delivered += batch.conversation.id
        }
        buffer.ingest(chat("m1", "msg", convId = "slow"))
        buffer.ingest(chat("m2", "msg", convId = "fast"))
        nowMs = 20_000L

        val failure = runCatching { buffer.flushDue() }.exceptionOrNull()

        assertTrue(failure is IllegalStateException && failure !is CancellationException)
        assertEquals(listOf("fast"), delivered)
        assertEquals(listOf("m1"), storage.snapshot(conversationKey("acc-1", "slow"))?.pending?.map { it.id })
    }

    @Test
    fun `cancelling the worker stops the flush and leaves the claim to its lease`() = runBlocking {
        val storage = FakeConversationBufferStorage()
        val key = conversationKey("acc-1", "room-1")
        val buffer = ConversationBuffer(storage, BufferConfig(), { 1_000L }, { "c1" }) { awaitCancellation() }
        buffer.ingest(chat("m1", "msg"))
        val worker = launch(start = CoroutineStart.UNDISPATCHED) { buffer.flush(key) }
        worker.cancelAndJoin()
        assertTrue(worker.isCancelled)
        assertEquals("c1", storage.snapshot(key)?.inFlight?.claimId)
    }

    @Test
    fun `a late result from an expired worker never touches the new claim`() = runBlocking {
        for (staleWorkerFails in listOf(false, true)) {
            var nowMs = 1_000L
            val storage = FakeConversationBufferStorage()
            val config = BufferConfig(debounceMs = 5_000L, claimLeaseMs = 10_000L)
            val key = conversationKey("acc-1", "room-1")
            val staleMayFinish = CompletableDeferred<Unit>()
            val stale = ConversationBuffer(storage, config, { nowMs }, { "stale" }) {
                staleMayFinish.await()
                if (staleWorkerFails) error("stale failure")
            }
            stale.ingest(chat("m1", "first"))
            val staleResult = async(start = CoroutineStart.UNDISPATCHED) { runCatching { stale.flush(key) } }
            stale.ingest(chat("m2", "second"))
            nowMs = 20_000L
            val current = ConversationBuffer(storage, config, { nowMs }, { "current" }) {
                staleMayFinish.complete(Unit)
                staleResult.await()
                assertEquals("current", storage.snapshot(key)?.inFlight?.claimId)
                error("current failure")
            }

            assertTrue(runCatching { current.flush(key) }.isFailure)

            val state = checkNotNull(storage.snapshot(key))
            assertNull(state.inFlight)
            assertEquals(listOf("m1", "m2"), state.pending.map { it.id })
        }
    }

    @Test
    fun `a clock that moves back does not strand pending or claimed messages`() = runBlocking {
        val day = 86_400_000L
        for (claimed in listOf(false, true)) {
            var nowMs = 2 * day
            val storage = FakeConversationBufferStorage()
            val config = BufferConfig()
            val key = conversationKey("acc-1", "room-1")
            val delivered = mutableListOf<String>()
            val buffer = ConversationBuffer(storage, config, { nowMs }, { "c" }) { batch ->
                delivered += batch.messages.map { it.id }
            }
            buffer.ingest(chat("m1", "msg"))
            if (claimed) {
                storage.update(key) { state ->
                    applyClaimTransition(state, key, "manual", config, "dead", nowMs, onlyIfDue = false)
                }
            }
            nowMs = day
            assertEquals(day, buffer.nextDueAt())
            buffer.flushDue()
            assertEquals(listOf("m1"), delivered)
        }
    }

    @Test
    fun `a worker with a slightly older clock cannot steal a live claim`() = runBlocking {
        val storage = FakeConversationBufferStorage()
        val key = conversationKey("acc-1", "room-1")
        val delivered = mutableListOf<String>()
        val late = ConversationBuffer(storage, BufferConfig(), { 1_000_000L }, { "late" }) { delivered += "late" }
        val live = ConversationBuffer(storage, BufferConfig(), { 1_000_001L }, { "live" }) {
            delivered += "live"
            assertNull(late.flush(key))
            assertTrue(late.flushDue().isEmpty())
        }
        live.ingest(chat("m1", "msg"))
        live.flush(key)
        assertEquals(listOf("live"), delivered)
    }

    @Test
    fun `a clock that moves back does not extend the alert cooldown`() {
        val state = ConversationState(
            accountId = "a",
            source = MessageSource("chat", "matrix"),
            conversation = Conversation("c", "dm"),
            lastAlertedAt = 1_000_000L,
            lastAlertPriority = 3
        )
        val config = BufferConfig(alertCooldownMs = 60_000L)
        assertTrue(evaluateAlertCooldown(state, 1, config, atMs = 1_000_001L).suppressed)
        assertTrue(!evaluateAlertCooldown(state, 1, config, atMs = 500_000L).suppressed)
        assertEquals(500_000L, applyRecordAlert(state, 1, config, atMs = 500_000L).state?.lastAlertedAt)
        assertEquals(1_000_000L, applyRecordAlert(state, 1, config, atMs = 999_999L).state?.lastAlertedAt)
    }

    @Test
    fun `a clock that moves back slightly keeps the alert cooldown on`() {
        val config = BufferConfig(alertCooldownMs = 60_000L)
        val state = ConversationState(
            accountId = "a",
            source = MessageSource("chat", "matrix"),
            conversation = Conversation("c", "dm"),
            lastAlertedAt = 1_000_000L,
            lastAlertPriority = 2
        )
        listOf(1_000_000L - config.claimLeaseMs, 940_000L, 941_000L).forEach { atMs ->
            assertTrue(evaluateAlertCooldown(state, 1, config, atMs).suppressed)
            assertTrue(evaluateAlertCooldown(state, 3, config, atMs).escalated)
        }
        val pastTolerance = 1_000_000L - config.claimLeaseMs - 1L
        assertTrue(!evaluateAlertCooldown(state, 1, config, pastTolerance).suppressed)
        val recorded = applyRecordAlert(state, 1, config, pastTolerance).state
        assertTrue(evaluateAlertCooldown(recorded, 1, config, pastTolerance + 1_000L).suppressed)
    }

    @Test
    fun `ingest cuts the body before rules and storage see it`() = runBlocking {
        val storage = FakeConversationBufferStorage()
        val buffer = ConversationBuffer(storage, BufferConfig(), { 1_000L }, { "c1" }) {}
        val settings = TriageSettings(rules = RuleSet(urgentKeywords = listOf("urgent")))
        val result = buffer.ingest(chat("m1", "x".repeat(3_000) + " urgent"), settings)
        assertTrue(result is IngestResult.Buffered)
        assertEquals(2_000, storage.snapshot(conversationKey("acc-1", "room-1"))?.pending?.single()?.bodyText?.length)
        assertEquals(IngestResult.Dropped("empty_message"), buffer.ingest(chat("m2", "\uFEFF")))
    }

    @Test
    fun `flushDue continues past failures and throws first with others suppressed`() = runBlocking {
        var nowMs = 1_000L
        var claims = 0
        val storage = FakeConversationBufferStorage()
        val config = BufferConfig(debounceMs = 1_000L)
        val succeeded = mutableListOf<String>()
        val buffer = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) { batch ->
            when (batch.conversation.id) {
                "bad-1" -> throw IllegalStateException("err-1")
                "bad-2" -> throw IllegalStateException("err-2")
                else -> succeeded.add(batch.conversation.id)
            }
        }
        buffer.ingest(chat("1", "a", convId = "bad-1"))
        buffer.ingest(chat("2", "b", convId = "good"))
        buffer.ingest(chat("3", "c", convId = "bad-2"))

        nowMs = 5_000L
        try {
            buffer.flushDue()
            fail("expected error")
        } catch (err: IllegalStateException) {
            assertEquals("err-1", err.message)
            assertEquals(1, err.suppressed.size)
            assertEquals("err-2", err.suppressed[0].message)
        }
        assertEquals(listOf("good"), succeeded)
    }

    @Test
    fun `context ttl and max size trim context without touching pending`() = runBlocking {
        var nowMs = 1_000L
        var claims = 0
        val storage = FakeConversationBufferStorage()
        val config = BufferConfig(debounceMs = 1_000L, maxContextMessages = 2, contextTtlMs = 5_000L)
        val key = conversationKey("acc-1", "room-1")
        val buffer = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) {}

        buffer.ingest(chat("m1", "1"))
        buffer.ingest(chat("m2", "2"))
        buffer.ingest(chat("m3", "3"))
        buffer.flush(key)
        assertEquals(listOf("m2", "m3"), storage.snapshot(key)!!.context.map { it.message.messageId })

        nowMs = 7_000L
        buffer.ingest(chat("m4", "4"))
        val batch = buffer.flush(key)!!
        assertTrue(batch.contextMessages.isEmpty())
    }

    @Test
    fun `urgent message arriving during live flush stays due for flushDue`() = runBlocking {
        var nowMs = 1_000L
        var claims = 0
        val storage = FakeConversationBufferStorage()
        val settings = TriageSettings(rules = RuleSet(urgentKeywords = listOf("urgent")))
        val config = BufferConfig(debounceMs = 10_000L, maxWaitMs = 40_000L, claimLeaseMs = 60_000L)
        val key = conversationKey("acc-1", "room-1")
        val seen = mutableListOf<List<String>>()
        var urgentIngestResult: IngestResult? = null
        lateinit var buffer: ConversationBuffer
        buffer = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) { batch ->
            seen.add(batch.messages.map { it.messageId })
            if (batch.messages.any { it.messageId == "m1" }) {
                nowMs = 2_000L
                urgentIngestResult = buffer.ingest(chat("m2", "urgent issue"), settings)
            }
        }

        buffer.ingest(chat("m1", "first"), settings)
        buffer.flush(key)

        assertEquals("urgent_fast_path", (urgentIngestResult as IngestResult.Queued).reason)
        assertEquals(listOf("m2"), storage.snapshot(key)?.pending?.map { it.messageId })
        assertEquals(2_000L, storage.snapshot(key)?.nextFlushAt)

        val recovered = buffer.flushDue()
        assertEquals(1, recovered.size)
        assertEquals(listOf("m2"), recovered.single().messages.map { it.messageId })
        assertEquals(listOf(listOf("m1"), listOf("m2")), seen)
    }

    @Test
    fun `process death after onFlush before commit keeps inFlight until lease expiry`() = runBlocking {
        var nowMs = 1_000L
        var claims = 0
        val storage = FakeConversationBufferStorage()
        val config = BufferConfig(debounceMs = 5_000L, claimLeaseMs = 20_000L)
        val key = conversationKey("acc-1", "room-1")
        val delivered = mutableListOf<String>()
        var failCommit = true
        storage.failUpdateWhen = { _, callIndex ->
            if (failCommit && callIndex == 3) RuntimeException("crash before commit") else null
        }

        val worker1 = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) { batch ->
            delivered.addAll(batch.messages.map { it.messageId })
        }
        worker1.ingest(chat("m1", "hello"))
        try {
            worker1.flush(key)
            fail("expected crash before commit")
        } catch (_: RuntimeException) {
        }
        assertEquals(listOf("m1"), delivered)
        assertNotNull(storage.snapshot(key)?.inFlight)
        assertEquals(21_000L, worker1.nextDueAt())

        failCommit = false
        nowMs = 21_000L
        val worker2 = ConversationBuffer(storage, config, { nowMs }, { "c${++claims}" }) { batch ->
            delivered.addAll(batch.messages.map { it.messageId })
        }
        val retried = worker2.flushDue()
        assertEquals(1, retried.size)
        assertEquals(listOf("m1"), retried.single().messages.map { it.messageId })
        assertNull(storage.snapshot(key)?.inFlight)
    }
}
