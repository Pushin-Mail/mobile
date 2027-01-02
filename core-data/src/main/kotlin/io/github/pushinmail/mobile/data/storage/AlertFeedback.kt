package io.github.pushinmail.mobile.data.storage

import androidx.room.withTransaction
import io.github.pushinmail.mobile.domain.RuleSet
import io.github.pushinmail.mobile.domain.SenderIdentity

class AlertFeedback(private val database: PushinMailDatabase, private val now: () -> Long) {
    private val settings = SettingsRepository(database)

    suspend fun markSenderNotUrgent(alert: AlertEntity): Boolean {
        val sender = SenderIdentity(alert.senderId, alert.senderHandle, alert.senderName, alert.senderAddress)
        val identity = exactSenderKey(sender) ?: return false
        return remember(alert.sourceId, MuteKind.SENDER, identity, senderRule(sender)) { rules, rule ->
            rules.copy(neverUrgentSenders = (rules.neverUrgentSenders + rule).distinct())
        }
    }

    suspend fun muteThread(alert: AlertEntity): Boolean {
        val conversation = alert.conversationId.trim().ifEmpty { return false }
        val rule = "id:$conversation".takeIf { isLiteralRuleValue(conversation) }
        return remember(alert.sourceId, MuteKind.THREAD, conversation.lowercase(), rule) { rules, newRule ->
            rules.copy(ignoreConversations = (rules.ignoreConversations + newRule).distinct())
        }
    }

    suspend fun suppressionFor(alert: AlertRecord): String? {
        val mutes = database.localMutes()
        val sender = exactSenderKey(alert.sender)
        val conversation = alert.conversationId.trim().lowercase()
        return when {
            sender != null && mutes.count(alert.sourceId, MuteKind.SENDER, sender) > 0 -> "device_sender_muted"
            mutes.count(alert.sourceId, MuteKind.THREAD, conversation) > 0 -> "device_thread_muted"
            else -> null
        }
    }

    private suspend fun remember(
        sourceId: String,
        kind: MuteKind,
        value: String,
        rule: String?,
        addRule: (RuleSet, String) -> RuleSet
    ): Boolean = database.withTransaction {
        val source = database.sources().find(sourceId) ?: return@withTransaction false
        if (source.kind == SourceKind.ON_DEVICE && rule != null) {
            settings.update { it.copy(triage = it.triage.copy(rules = addRule(it.triage.rules, rule))) }
        } else {
            database.localMutes().insert(LocalMuteEntity(sourceId, kind, value, now()))
        }
        true
    }
}

fun canIdentifySender(alert: AlertEntity): Boolean =
    exactSenderKey(SenderIdentity(alert.senderId, alert.senderHandle, alert.senderName, alert.senderAddress)) != null

private fun exactSenderKey(sender: SenderIdentity): String? = listOf(
    "id" to sender.id,
    "email" to sender.address,
    "handle" to sender.handle,
    "name" to sender.displayName
).firstOrNull { it.second.isNotBlank() }?.let { (kind, value) -> "$kind:${value.trim().lowercase()}" }

private fun senderRule(sender: SenderIdentity): String? {
    val address = sender.address.trim()
    return when {
        sender.id.isNotBlank() -> "id:${sender.id.trim()}".takeIf { isLiteralRuleValue(sender.id) }
        address.indexOf('@') > 0 -> "email:$address".takeIf { isLiteralRuleValue(address) }
        address.isEmpty() && sender.handle.isNotBlank() ->
            "handle:${sender.handle.trim()}".takeIf { isLiteralRuleValue(sender.handle) }
        else -> null
    }
}

private fun isLiteralRuleValue(value: String): Boolean = value.none { it == '*' || it == ',' || it == '\n' }
