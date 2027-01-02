package io.github.pushinmail.mobile.servers

import io.github.pushinmail.mobile.connectors.companion.ServerAlert
import io.github.pushinmail.mobile.data.storage.AlertRecord
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.domain.CompanionPayload
import io.github.pushinmail.mobile.domain.SenderIdentity
import java.time.DateTimeException
import java.time.OffsetDateTime

const val TRIAGE_ON_SERVER = "server"

private const val OPERATIONAL_KIND = "notification"
private const val ACTIONABLE_PRIORITY = 2
private const val LIST_BODY_LENGTH = 200
private val serverReasons = setOf("not_urgent", "quiet_hours", "cooldown", "hook")
private val addressedSender = Regex("^(.*?)<([^<>]+)>\\s*$")

fun CompanionPayload.Alert.toRecord(sourceId: String, now: Long): AlertRecord = AlertRecord(
    sourceId = sourceId,
    alertId = alertId,
    receivedAt = sentAtMillis(sentAt, now),
    sourceKind = sourceKind,
    provider = PairedServers.CORE_PROVIDER,
    conversationId = conversationId,
    groupKey = groupKey.ifBlank { conversationId.ifBlank { alertId } },
    collapseId = collapseId.ifBlank { alertId },
    sender = parseSender(subtitle),
    title = title,
    bodyText = body,
    summary = summary,
    reason = reason,
    triageSource = TRIAGE_ON_SERVER,
    categoryId = categoryId,
    priority = priority,
    isUrgent = isUrgent || (sourceKind == OPERATIONAL_KIND && priority >= ACTIONABLE_PRIORITY),
    quietHoursOverride = quietHoursOverride
)

fun ServerAlert.toListRecord(sourceId: String, now: Long): AlertRecord =
    alert.toRecord(sourceId, now).copy(bodyIsPartial = alert.body.length >= LIST_BODY_LENGTH - 1)

fun serverSuppressionCode(reason: String): String = if (reason in serverReasons) "server_$reason" else "server_other"

fun sentAtMillis(sentAt: String, now: Long): Long = try {
    OffsetDateTime.parse(sentAt).toInstant().toEpochMilli().coerceAtMost(now)
} catch (_: DateTimeException) {
    now
} catch (_: ArithmeticException) {
    now
}

private fun parseSender(text: String): SenderIdentity {
    val sender = text.trim()
    val addressed = addressedSender.find(sender)
    return when {
        addressed != null -> SenderIdentity(
            displayName = addressed.groupValues[1].trim().trim('"', '\''),
            address = addressed.groupValues[2].trim()
        )
        '@' in sender && sender.none(Char::isWhitespace) -> SenderIdentity(address = sender)
        else -> SenderIdentity(displayName = sender)
    }
}
