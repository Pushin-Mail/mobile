package io.github.pushinmail.mobile.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.data.secrets.FileSecretBlobStore
import io.github.pushinmail.mobile.data.secrets.KeystoreSecretVault
import io.github.pushinmail.mobile.data.secrets.SecretRead
import io.github.pushinmail.mobile.data.secrets.SecretScope
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.storage.AlertFeedback
import io.github.pushinmail.mobile.data.storage.AlertRecord
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.Retention
import io.github.pushinmail.mobile.data.storage.RoomConversationBufferStorage
import io.github.pushinmail.mobile.data.storage.SeenMessages
import io.github.pushinmail.mobile.data.storage.SettingsEntity
import io.github.pushinmail.mobile.data.storage.SettingsRepository
import io.github.pushinmail.mobile.domain.AlertChannel
import io.github.pushinmail.mobile.domain.PriorityMapping
import io.github.pushinmail.mobile.data.storage.SourceEntity
import io.github.pushinmail.mobile.data.storage.SourceKind
import io.github.pushinmail.mobile.data.storage.SourceRepository
import io.github.pushinmail.mobile.domain.Conversation
import io.github.pushinmail.mobile.domain.ConversationBuffer
import io.github.pushinmail.mobile.domain.EnvelopeBatch
import io.github.pushinmail.mobile.domain.MessageEnvelope
import io.github.pushinmail.mobile.domain.MessageSource
import io.github.pushinmail.mobile.domain.SenderIdentity
import io.github.pushinmail.mobile.domain.evaluatePreRules
import java.io.File
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

private const val DAY = 24L * 60 * 60 * 1000
private const val NOW = 1_800_000_000_000L

@RunWith(AndroidJUnit4::class)
class StorageTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var now = NOW
    private lateinit var database: PushinMailDatabase
    private val keystore = FakeKeystoreBridge()
    private val vault by lazy { KeystoreSecretVault(keystore, FileSecretBlobStore(folder.root)) }
    private val flushed = mutableListOf<EnvelopeBatch>()

    @Before
    fun open() = runTest {
        database = openFile()
        sources().save(source("phone", SourceKind.ON_DEVICE))
        sources().save(source("server", SourceKind.PAIRED_SERVER))
    }

    @After
    fun close() = database.close()

    private fun openFile() = Room.databaseBuilder(
        ApplicationProvider.getApplicationContext(),
        PushinMailDatabase::class.java,
        "storage-test.db"
    ).build()

    private fun source(id: String, kind: SourceKind) = SourceEntity(id, kind, "matrix", "Synthetic", NOW)

    private fun sources() = SourceRepository(database, vault)

    private fun buffer() = ConversationBuffer(
        storage = RoomConversationBufferStorage(database) { now },
        now = { now },
        newClaimId = { "claim-$now-${flushed.size}" },
        onFlush = { flushed += it }
    )

    private fun chat(id: String, body: String = "hello", account: String = "phone") = MessageEnvelope(
        id = id,
        source = MessageSource("chat", "matrix"),
        accountId = account,
        conversation = Conversation("room-1", "dm", "Room"),
        sender = SenderIdentity(id = "@ann:example.com", displayName = "Ann"),
        bodyText = body,
        bodyHtml = "<p>$body</p>"
    )

    private fun alert(id: String, at: Long = now, account: String = "phone", body: String = "body") = AlertRecord(
        sourceId = account,
        alertId = id,
        receivedAt = at,
        sourceKind = "email",
        provider = "gmail",
        conversationId = "thread-1",
        sender = SenderIdentity(displayName = "Ann", address = "ann@example.com"),
        title = "Title",
        bodyText = body,
        triageSource = "rule",
        priority = 2,
        isUrgent = true
    )

    @Test
    fun `a burst survives process death and flushes once in order`() = runTest {
        buffer().ingest(chat("1"))
        buffer().ingest(chat("2"))
        database.close()
        database = openFile()
        now += 60_000

        buffer().flushDue()
        buffer().flushDue()

        assertEquals(listOf(listOf("1", "2")), flushed.map { batch -> batch.messages.map { it.id } })
    }

    @Test
    fun `overlapping workers deliver one burst once`() = runTest {
        buffer().ingest(chat("1"))
        now += 60_000
        List(4) { async { buffer().flushDue() } }.awaitAll()
        assertEquals(1, flushed.size)
    }

    @Test
    fun `stored chat bodies are bounded and carry no html`() = runTest {
        buffer().ingest(chat("1", body = "x".repeat(10_000)))
        now += 60_000
        buffer().flushDue()
        val message = flushed.single().messages.single()
        assertEquals(2000, message.bodyText.length)
        assertEquals("", message.bodyHtml)
    }

    @Test
    fun `alerts and bursts expire just after the retention cutoff`() = runTest {
        val alerts = AlertRepository(database)
        alerts.recordDelivered(alert("at-cutoff", NOW - 30 * DAY), 4000)
        alerts.recordDelivered(alert("expired", NOW - 30 * DAY - 1), 4000)
        alerts.recordSuppressed(alert("quiet-at-cutoff", NOW - 30 * DAY), "rule")
        alerts.recordSuppressed(alert("quiet-expired", NOW - 30 * DAY - 1), "rule")
        val seen = SeenMessages(database) { now }
        now = NOW - 30 * DAY
        buffer().ingest(chat("1"))
        seen.markFirstSeen("phone", "at-cutoff")
        now = NOW - 30 * DAY - 1
        buffer().ingest(chat("2", account = "server"))
        seen.markFirstSeen("phone", "expired")
        now = NOW

        Retention(database) { now }.prune()

        assertNotNull(alerts.find("phone", "at-cutoff"))
        assertNotNull(alerts.find("phone", "quiet-at-cutoff"))
        assertNull(alerts.find("phone", "expired"))
        assertNull(alerts.find("phone", "quiet-expired"))
        assertTrue(seen.isSeen("phone", "at-cutoff"))
        assertFalse(seen.isSeen("phone", "expired"))
        buffer().flushDue()
        assertEquals(listOf("1"), flushed.flatMap { it.messages }.map { it.id })
    }

    @Test
    fun `a shorter retention period applies at the next prune`() = runTest {
        val alerts = AlertRepository(database)
        alerts.recordDelivered(alert("old", NOW - 8 * DAY), 4000)
        Retention(database) { now }.prune()
        assertNotNull(alerts.find("phone", "old"))
        SettingsRepository(database).update { it.copy(retentionDays = 7) }
        Retention(database) { now }.prune()
        assertNull(alerts.find("phone", "old"))
    }

    @Test
    fun `finished conversations do not keep message text for weeks`() = runTest {
        buffer().ingest(chat("1"))
        now += 60_000
        buffer().flushDue()
        assertEquals(1, database.pendingConversations().keys().size)
        now += DAY + 1
        Retention(database) { now }.prune()
        assertEquals(0, database.pendingConversations().keys().size)
    }

    @Test
    fun `a suppressed message keeps a preview but never its full body`() = runTest {
        val body = "a".repeat(250) + "SYNTHETIC-TAIL"
        AlertRepository(database).recordSuppressed(alert("s", body = body).copy(summary = body), "rule")
        val stored = checkNotNull(AlertRepository(database).find("phone", "s"))
        assertNull(stored.bodyText)
        assertEquals(200, stored.preview.length)
        assertFalse(stored.toString().contains("SYNTHETIC-TAIL"))
        assertTrue(AlertRepository(database).recordDelivered(alert("d", body = body), 4000))
        assertEquals(body, AlertRepository(database).find("phone", "d")?.bodyText)
        assertFalse(AlertRepository(database).recordDelivered(alert("d"), 4000))
    }

    @Test
    fun `removing an account removes its cursors, secrets and bursts only`() = runTest {
        val sources = sources()
        listOf("phone", "server").forEach { id ->
            sources.saveCursor(id, "inbox", "42", now)
            vault.save(SecretScope(id, "token"), SecretValue.ofText("synthetic"))
            buffer().ingest(chat("m", account = id))
        }
        sources.remove("phone")
        sources.remove("phone")

        assertNull(sources.cursor("phone", "inbox"))
        assertEquals(SecretRead.Missing, vault.read(SecretScope("phone", "token")))
        assertEquals("42", sources.cursor("server", "inbox"))
        assertTrue(vault.read(SecretScope("server", "token")) is SecretRead.Found)
        assertEquals(1, database.pendingConversations().keys().size)
        assertTrue(runCatching { buffer().ingest(chat("late")) }.isFailure)
    }

    @Test
    fun `dedupe marks a message once per source`() = runTest {
        val seen = SeenMessages(database) { now }
        assertTrue(seen.markFirstSeen("phone", "m"))
        assertFalse(seen.markFirstSeen("phone", "m"))
        assertTrue(seen.markFirstSeen("server", "m"))
        seen.forget("phone", "m")
        assertTrue(seen.markFirstSeen("phone", "m"))
    }

    @Test
    fun `feedback on a phone account writes rules that change the next verdict`() = runTest {
        val alerts = AlertRepository(database)
        alerts.recordDelivered(alert("a"), 4000)
        val stored = checkNotNull(alerts.find("phone", "a"))
        val feedback = AlertFeedback(database) { now }
        val mail = MessageEnvelope(
            conversation = Conversation("thread-1", "email"),
            sender = SenderIdentity(address = "ann@example.com"),
            bodyText = "urgent"
        )
        SettingsRepository(database).update {
            it.copy(triage = it.triage.copy(rules = it.triage.rules.copy(urgentKeywords = listOf("urgent"))))
        }
        suspend fun verdict(envelope: MessageEnvelope) =
            evaluatePreRules(envelope, SettingsRepository(database).load().triage.rules)?.isUrgent

        assertEquals(true, verdict(mail))
        repeat(2) { assertTrue(feedback.muteThread(stored)) }
        assertEquals(false, verdict(mail))
        assertEquals(true, verdict(mail.copy(conversation = Conversation("thread-2", "email"))))
        repeat(2) { assertTrue(feedback.markSenderNotUrgent(stored)) }
        assertEquals(false, verdict(mail.copy(conversation = Conversation("thread-2", "email"))))
        assertEquals(1, SettingsRepository(database).load().triage.rules.neverUrgentSenders.size)
    }

    @Test
    fun `feedback on a server alert stays on this phone and out of the rules`() = runTest {
        val record = alert("a", account = "server")
        AlertRepository(database).recordDelivered(record, 4000)
        val stored = checkNotNull(AlertRepository(database).find("server", "a"))
        val feedback = AlertFeedback(database) { now }

        assertNull(feedback.suppressionFor(record))
        feedback.muteThread(stored)
        assertEquals("device_thread_muted", feedback.suppressionFor(record))
        assertNull(feedback.suppressionFor(record.copy(conversationId = "thread-2")))
        feedback.markSenderNotUrgent(stored)
        assertEquals("device_sender_muted", feedback.suppressionFor(record.copy(conversationId = "thread-2")))
        assertNull(feedback.suppressionFor(record.copy(sourceId = "phone")))
        assertEquals(emptyList<String>(), SettingsRepository(database).load().triage.rules.neverUrgentSenders)
    }

    @Test
    fun `mutes saved in one language still match in another`() = runTest {
        val original = Locale.getDefault()
        val record = alert("a", account = "server").copy(
            sender = SenderIdentity(address = "INFO@EXAMPLE.COM"),
            conversationId = "THREAD-ID"
        )
        AlertRepository(database).recordDelivered(record, 4000)
        val stored = checkNotNull(AlertRepository(database).find("server", "a"))
        val feedback = AlertFeedback(database) { now }
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            feedback.markSenderNotUrgent(stored)
            feedback.muteThread(stored)
        } finally {
            Locale.setDefault(original)
        }
        assertEquals("device_sender_muted", feedback.suppressionFor(record))
        assertEquals("device_thread_muted", feedback.suppressionFor(record.copy(sender = SenderIdentity(id = "other"))))
    }

    @Test
    fun `a sender cannot widen a mute with wildcards`() = runTest {
        val hostile = alert("a").copy(sender = SenderIdentity(address = "*@*"), conversationId = "*")
        AlertRepository(database).recordDelivered(hostile, 4000)
        val stored = checkNotNull(AlertRepository(database).find("phone", "a"))
        val feedback = AlertFeedback(database) { now }
        feedback.markSenderNotUrgent(stored)
        feedback.muteThread(stored)

        val rules = SettingsRepository(database).load().triage.rules
        assertEquals(emptyList<String>(), rules.neverUrgentSenders + rules.ignoreConversations)
        assertNull(feedback.suppressionFor(alert("b")))
        assertEquals("device_sender_muted", feedback.suppressionFor(hostile))
    }

    @Test
    fun `the biometric lock setting leaves background keys alone and exports hold no secrets`() = runTest {
        val scope = SecretScope("phone", "token")
        val settings = SettingsRepository(database)
        vault.save(scope, SecretValue.ofText("synthetic-token-value"))
        listOf(true, false).forEach { enabled ->
            settings.update { it.copy(uiLockEnabled = enabled) }
            assertTrue(vault.read(scope) is SecretRead.Found)
        }
        assertEquals(1, keystore.usedSpecs.distinct().size)
        assertFalse(settings.export().contains("synthetic-token-value"))
    }

    @Test
    fun `a saved earlier default mapping follows the new default and a changed one is kept`() = runTest {
        val settings = SettingsRepository(database)
        fun mapping(vararg channels: String) = channels.joinToString(",", "[", "]") { "\"$it\"" }
        suspend fun saveEarlier(channels: String) = database.settings().save(
            SettingsEntity(
                1,
                """{"retentionDays":7,"priorityMapping":{"urgentByPriority":$channels,""" +
                    """"urgentWithQuietHoursOverride":"CRITICAL","notUrgent":"QUIET","urgentByCategory":{}}}"""
            )
        )

        saveEarlier(mapping("QUIET", "QUIET", "URGENT", "CRITICAL"))
        assertEquals(AlertChannel.URGENT, settings.load().priorityMapping.urgentByPriority[1])
        settings.update { it.copy(uiLockEnabled = true) }
        assertEquals(AlertChannel.URGENT, settings.load().priorityMapping.urgentByPriority[1])
        assertEquals(7, settings.load().retentionDays)

        saveEarlier(mapping("QUIET", "QUIET", "QUIET", "CRITICAL"))
        val changed = PriorityMapping(listOf(AlertChannel.QUIET, AlertChannel.QUIET, AlertChannel.QUIET, AlertChannel.CRITICAL))
        assertEquals(changed, settings.load().priorityMapping)
        settings.update { it.copy(uiLockEnabled = true) }
        assertEquals(changed, settings.load().priorityMapping)
    }

    @Test
    fun `a mapping chosen after the change is kept even when it equals the earlier default`() = runTest {
        val settings = SettingsRepository(database)
        val chosen = PriorityMapping(listOf(AlertChannel.QUIET, AlertChannel.QUIET, AlertChannel.URGENT, AlertChannel.CRITICAL))
        settings.update { it.copy(customPriorityMapping = chosen) }
        settings.update { it.copy(uiLockEnabled = true) }
        assertEquals(chosen, settings.load().priorityMapping)
    }

    @Test
    fun `upgrading the first version keeps saved alerts and matches the new schema`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val name = "upgrade-test.db"
        val schema = Json.parseToJsonElement(File("schemas/${PushinMailDatabase::class.java.name}/1.json").readText())
            .jsonObject.getValue("database").jsonObject
        context.openOrCreateDatabase(name, 0, null).use { old ->
            schema.getValue("entities").jsonArray.map { it.jsonObject }.forEach { entity ->
                val table = entity.getValue("tableName").jsonPrimitive.content
                val indices = entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
                (listOf(entity) + indices).forEach {
                    old.execSQL(it.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema.getValue("setupQueries").jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
            old.execSQL("INSERT INTO sources VALUES ('phone', 'ON_DEVICE', 'gmail', 'Synthetic', 1)")
            old.execSQL(
                "INSERT INTO alerts VALUES ('phone', 'kept', 1, 'email', 'gmail', 'c', 'c', 'c', '', '', 'Ann', '', 'Kept title', " +
                    "'', NULL, '', '', 'rule', NULL, 2, 1, 0, NULL, NULL)"
            )
            old.version = 1
        }
        val upgraded = Room.databaseBuilder(context, PushinMailDatabase::class.java, name)
            .addMigrations(*PushinMailDatabase.migrations).build()
        assertEquals("Synthetic", upgraded.sources().find("phone")?.label)
        assertEquals("Kept title", upgraded.alerts().find("phone", "kept")?.title)
        assertEquals(emptyList<Any>(), upgraded.pairedServers().all())
        upgraded.close()
    }

    @Test
    fun `every schema version is exported and no destructive migration exists`() {
        val version = database.openHelper.readableDatabase.version
        val schemas = File("schemas/${PushinMailDatabase::class.java.name}").list().orEmpty().toSet()
        assertEquals((1..version).map { "$it.json" }.toSet(), schemas)
        assertEquals(
            (1 until version).map { it to it + 1 },
            PushinMailDatabase.migrations.map { it.startVersion to it.endVersion }
        )
        val sources = File("src/main").walk().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        assertFalse(sources.contains("fallbackToDestructive"))
    }
}
