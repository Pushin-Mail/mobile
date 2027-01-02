package io.github.pushinmail.mobile.domain

public sealed interface PromptInput {
    public data class Single(val envelope: MessageEnvelope) : PromptInput

    public data class Batch(val batch: EnvelopeBatch) : PromptInput
}

public data class PromptSettings(
    val sensitivity: String? = null,
    val summarize: Boolean = true,
    val defaultPriority: Int? = null
)

internal fun formatPromptModifiers(settings: PromptSettings): String {
    val builder = StringBuilder()
    when (settings.sensitivity) {
        "high" -> builder.append("\n\nSENSITIVITY: High. Err on the side of marking borderline messages as urgent.")
        "low" -> builder.append("\n\nSENSITIVITY: Low. Only mark truly critical or time-sensitive messages as urgent.")
    }
    if (!settings.summarize) {
        builder.append("\n\nSUMMARIZATION: Disabled. Do not generate a summary; set \"summary\" to \"\" or omit it.")
    }
    return builder.toString()
}

internal fun formatAttachmentsLine(attachmentsMeta: List<AttachmentMeta>): String {
    if (attachmentsMeta.isEmpty()) return ""
    return attachmentsMeta.joinToString(", ") { attachment ->
        val label = attachment.name.ifEmpty { attachment.mimeType.ifEmpty { "attachment" } }
        val duration = attachment.durationSec?.takeIf { it.isFinite() }
        val details = buildList {
            if (attachment.mimeType.isNotEmpty() && attachment.name.isNotEmpty()) {
                add(attachment.mimeType)
            }
            if (duration != null) {
                add("${formatJsNumber(duration)}s")
            }
        }
        if (details.isNotEmpty()) "$label (${details.joinToString(", ")})" else label
    }
}

internal fun formatChatLine(message: MessageEnvelope): String {
    val stamp = if (message.date.isNotEmpty()) "[${message.date}] " else ""
    val quoted = message.quotedMessage
    val quote = if (quoted != null && quoted.text.isNotEmpty()) {
        val quotedSender = if (quoted.sender.isNotEmpty()) "${quoted.sender}: " else ""
        " [replying to $quotedSender\"${quoted.text.take(120)}\"]"
    } else {
        ""
    }
    val attachments = formatAttachmentsLine(message.attachmentsMeta)
    val suffix = if (attachments.isNotEmpty()) " [attachments: $attachments]" else ""
    return "$stamp${formatSender(message.sender)}:$quote ${message.bodyText}$suffix".trim()
}

private fun formatJsNumber(value: Double): String {
    if (value == 0.0) return "0"
    val asLong = value.toLong()
    return if (asLong.toDouble() == value && value >= Long.MIN_VALUE.toDouble() && value <= Long.MAX_VALUE.toDouble()) {
        asLong.toString()
    } else {
        value.toString()
    }
}
