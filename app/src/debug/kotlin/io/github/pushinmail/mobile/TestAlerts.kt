package io.github.pushinmail.mobile

import android.content.Context
import io.github.pushinmail.mobile.data.storage.AlertRecord
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.SettingsRepository
import io.github.pushinmail.mobile.data.storage.SourceEntity
import io.github.pushinmail.mobile.data.storage.SourceKind
import io.github.pushinmail.mobile.domain.Conversation
import io.github.pushinmail.mobile.domain.MessageEnvelope
import io.github.pushinmail.mobile.domain.MessageSource
import io.github.pushinmail.mobile.domain.SenderIdentity
import io.github.pushinmail.mobile.domain.evaluatePreRules
import io.github.pushinmail.mobile.notifications.AlertDelivery
import java.util.UUID
import kotlinx.coroutines.delay

val testAlerts: (suspend (Context, PushinMailDatabase, AlertDelivery) -> Unit)? = ::sendTestAlerts
val testAlertsLabel: Int = R.string.test_alerts_action

private const val PHONE = "test-phone"
private const val SERVER = "test-server"
private const val NORMAL_ALERT_DELAY_MS = 10_000L

private suspend fun sendTestAlerts(context: Context, database: PushinMailDatabase, delivery: AlertDelivery) {
    val now = System.currentTimeMillis()
    val phone = SourceEntity(PHONE, SourceKind.ON_DEVICE, "gmail", context.getString(R.string.test_phone_source), now)
    val server = SourceEntity(SERVER, SourceKind.PAIRED_SERVER, "core", context.getString(R.string.test_server_source), now)
    listOf(phone, server).forEach { database.sources().save(it) }

    fun person(name: Int, address: String) = SenderIdentity(displayName = context.getString(name), address = address)
    val builds = person(R.string.test_sender_builds, "builds@example.com")
    val ann = person(R.string.test_sender_ann, "ann@example.com")
    val ben = person(R.string.test_sender_ben, "ben@example.com")

    fun alert(source: String, kind: String, thread: String, sender: SenderIdentity, heading: Int, text: Int) = AlertRecord(
        sourceId = source,
        alertId = UUID.randomUUID().toString(),
        receivedAt = System.currentTimeMillis(),
        sourceKind = kind,
        provider = if (kind == "email") "gmail" else "matrix",
        conversationId = thread,
        sender = sender,
        title = context.getString(heading),
        bodyText = context.getString(text),
        triageSource = "test",
        priority = 2,
        isUrgent = true
    )

    val build = alert(PHONE, "email", "build-thread", builds, R.string.test_build_title, R.string.test_build_first)
    val update = alert(PHONE, "email", "build-thread", builds, R.string.test_build_title, R.string.test_build_update)
    val invoice = alert(PHONE, "email", "invoice-thread", ann, R.string.test_invoice_title, R.string.test_invoice_text)
    listOf(build, update, invoice).forEach { triageOnPhone(it, database, delivery) }

    val first = alert(SERVER, "chat", "room-1", ann, R.string.test_room_title, R.string.test_room_first)
    val second = alert(SERVER, "chat", "room-1", ben, R.string.test_room_title, R.string.test_room_second)
    delivery.deliver(first.copy(collapseId = "room-1-first", priority = 3))
    delivery.deliver(second.copy(collapseId = "room-1-second", priority = 3))
    val quiet = alert(SERVER, "email", "report-thread", builds, R.string.test_quiet_title, R.string.test_quiet_text)
    delivery.deliver(quiet.copy(isUrgent = false, priority = 0))

    delay(NORMAL_ALERT_DELAY_MS)
    val normal = alert(SERVER, "email", "normal-thread", ann, R.string.test_normal_title, R.string.test_normal_text)
    delivery.deliver(normal.copy(priority = 1))
}

private suspend fun triageOnPhone(alert: AlertRecord, database: PushinMailDatabase, delivery: AlertDelivery) {
    val rules = SettingsRepository(database).load().triage.rules
    val envelope = MessageEnvelope(
        id = alert.alertId,
        source = MessageSource(alert.sourceKind, alert.provider),
        accountId = alert.sourceId,
        conversation = Conversation(alert.conversationId, "email", alert.title),
        sender = alert.sender,
        subject = alert.title,
        bodyText = alert.bodyText
    )
    val verdict = evaluatePreRules(envelope, rules)
    if (verdict?.isUrgent == false) {
        AlertRepository(database).recordSuppressed(alert, verdict.rule)
    } else {
        delivery.deliver(alert)
    }
}
