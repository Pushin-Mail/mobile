package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal val promptOutputJson: Json = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

public fun composePrompt(
    profile: PromptProfile?,
    input: PromptInput,
    settings: PromptSettings = PromptSettings()
): String {
    if (isBoxProfile(profile)) {
        return composeBoxPrompt(checkNotNull(profile), input, settings)
    }
    val enabled = normalizePromptProfile(profile)
        .categories
        .filter { it.enabled }
        .sortedByDescending { it.priority }
    val inclusions = enabled.filter { it.priority > 0 && it.notify != "never" }
    val exclusions = enabled.filter { it.priority == 0 || it.notify == "never" }
    val sections = mutableListOf(
        "You are an executive priority triage assistant. Classify the incoming message input using the prioritized categories below."
    )
    if (inclusions.isNotEmpty()) {
        val lines = inclusions.joinToString("\n") { category ->
            "- [priority ${category.priority}] ${category.id} (${category.label}, notify: ${category.notify}): ${category.promptGuidance}"
        }
        sections.add("CLASSIFICATION CATEGORIES (highest priority first):\n$lines")
    }
    if (exclusions.isNotEmpty()) {
        val lines = exclusions.joinToString("\n") { category ->
            "- ${category.id} (${category.label}): ${category.promptGuidance}"
        }
        sections.add("EXCLUSIONS (always \"is_urgent\": false, \"priority\": 0):\n$lines")
    }
    sections.add(renderInputSection(input))
    val primaryCategoryId = inclusions.firstOrNull()?.id?.ifEmpty { "work_blocker" } ?: "work_blocker"
    val outputShape = buildJsonObject {
        put("is_urgent", true)
        put("priority", 2)
        put("category_id", primaryCategoryId)
        put("account_type", "WORK")
        put("confidence", 0.9)
        put("reason", "1-sentence specific reason.")
        if (settings.summarize) {
            put("summary", "1-2 sentence concise summary.")
        }
    }
    return sections.joinToString("\n\n") +
        formatPromptModifiers(settings) +
        "\n\nOUTPUT SPECIFICATION:\nReturn ONLY a valid, parseable JSON object (no markdown backticks):\n" +
        promptOutputJson.encodeToString(JsonObject.serializer(), outputShape)
}

internal fun renderInputSection(input: PromptInput): String {
    if (input is PromptInput.Batch || (input is PromptInput.Single && input.envelope.source.kind == "chat")) {
        return renderChatSection(input)
    }
    val envelope = (input as PromptInput.Single).envelope
    val kind = envelope.source.kind.ifEmpty { "email" }
    val attachments = formatAttachmentsLine(envelope.attachmentsMeta)
    val lines = mutableListOf<String>()
    if (kind == "email") {
        lines.add("INCOMING EMAIL:")
        lines.add("- SOURCE: email/${envelope.source.provider.ifEmpty { "email" }}")
        lines.add("- FROM: ${formatSender(envelope.sender)}")
        lines.add("- TO: ${envelope.to}")
        lines.add("- DATE: ${envelope.date}")
        lines.add("- SUBJECT: ${envelope.subject.ifEmpty { "(No Subject)" }}")
        lines.add("- BODY: ${envelope.bodyText}")
    } else {
        lines.add(if (kind == "notification") "INCOMING NOTIFICATION:" else "INCOMING EVENT:")
        lines.add("- SOURCE: $kind/${envelope.source.provider.ifEmpty { kind }}")
        lines.add("- SENDER: ${formatSender(envelope.sender)}")
        val conversationType = envelope.conversation.type.ifEmpty { "broadcast" }
        val conversationLabel = envelope.conversation.name.ifEmpty { envelope.conversation.id }
        lines.add("- CONVERSATION: $conversationType \"$conversationLabel\"")
        lines.add("- SUBJECT: ${envelope.subject}")
        lines.add("- DATE: ${envelope.date}")
        lines.add("- LABELS: ${envelope.labels.joinToString(", ")}")
        lines.add("- BODY: ${envelope.bodyText}")
    }
    if (attachments.isNotEmpty()) {
        lines.add("- ATTACHMENTS: $attachments")
    }
    return lines.joinToString("\n")
}

private fun renderChatSection(input: PromptInput): String {
    val messages = when (input) {
        is PromptInput.Batch -> input.batch.messages
        is PromptInput.Single -> listOf(input.envelope)
    }
    val contextMessages = when (input) {
        is PromptInput.Batch -> input.batch.contextMessages
        is PromptInput.Single -> emptyList()
    }
    val conversation = when (input) {
        is PromptInput.Batch -> input.batch.conversation
        is PromptInput.Single -> input.envelope.conversation
    }
    val source = when (input) {
        is PromptInput.Batch -> input.batch.source
        is PromptInput.Single -> input.envelope.source
    }
    val flags = buildList {
        if (messages.any { it.signals.isDirectMessage }) add("DM")
        if (messages.any { it.signals.mentionsMe }) add("mentions_me")
        if (messages.any { it.signals.isReplyToMe }) add("reply_to_me")
        if (messages.any { it.signals.isSystemEvent }) add("system_event")
    }
    val lines = mutableListOf(
        "INCOMING CHAT:",
        "- SOURCE: ${source.kind.ifEmpty { "chat" }}/${source.provider.ifEmpty { "chat" }}",
        "- CONVERSATION: ${conversation.type.ifEmpty { "dm" }} \"${conversation.name.ifEmpty { conversation.id.ifEmpty { "unknown" } }}\" (id: ${conversation.id.ifEmpty { "unknown" }})",
        "- SIGNALS: ${if (flags.isNotEmpty()) flags.joinToString(", ") else "none"}"
    )
    if (contextMessages.isNotEmpty()) {
        lines.add("")
        lines.add("RECENT CONTEXT (already triaged):")
        contextMessages.mapTo(lines, ::formatChatLine)
    }
    lines.add("")
    lines.add("NEW MESSAGES TO EVALUATE:")
    messages.mapTo(lines, ::formatChatLine)
    return lines.joinToString("\n")
}
