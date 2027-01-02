package io.github.pushinmail.mobile.domain

import kotlinx.serialization.Serializable

@Serializable
public data class MessageEnvelope(
    val id: String = "",
    val messageId: String = "",
    val source: MessageSource = MessageSource(),
    val accountId: String = "default",
    val conversation: Conversation = Conversation(),
    val threadId: String = "",
    val inReplyTo: String = "",
    val sender: SenderIdentity = SenderIdentity(),
    val to: String = "",
    val cc: String = "",
    val replyTo: String = "",
    val subject: String = "",
    val headers: Map<String, String> = emptyMap(),
    val date: String = "",
    val labels: List<String> = emptyList(),
    val bodyText: String = "",
    val bodyHtml: String = "",
    val quotedMessage: QuotedMessage? = null,
    val attachmentsMeta: List<AttachmentMeta> = emptyList(),
    val signals: MessageSignals = MessageSignals(),
    val batchMode: BatchMode? = null
)

@Serializable
public data class MessageSource(val kind: String = "email", val provider: String = "email")

@Serializable
public data class Conversation(val id: String = "", val type: String = "", val name: String = "")

@Serializable
public data class SenderIdentity(
    val id: String = "",
    val handle: String = "",
    val displayName: String = "",
    val address: String = ""
)

@Serializable
public data class QuotedMessage(val sender: String = "", val text: String = "", val messageId: String = "")

@Serializable
public data class AttachmentMeta(
    val name: String = "",
    val mimeType: String = "",
    val durationSec: Double? = null,
    val sizeBytes: Double? = null
)

@Serializable
public data class MessageSignals(
    val isDirectMessage: Boolean = false,
    val mentionsMe: Boolean = false,
    val isReplyToMe: Boolean = false,
    val isSystemEvent: Boolean = false,
    val attachmentTypes: List<String> = emptyList()
)

@Serializable
public data class EnvelopeBatch(
    val key: String = "",
    val accountId: String = "default",
    val source: MessageSource = MessageSource(),
    val conversation: Conversation = Conversation(),
    val messages: List<MessageEnvelope> = emptyList(),
    val contextMessages: List<MessageEnvelope> = emptyList(),
    val reason: String = "",
    val flushedAtMs: Long = 0
)
