package io.github.pushinmail.mobile.domain

public fun renderLegacyPrompt(
    template: String,
    input: PromptInput,
    settings: PromptSettings = PromptSettings()
): String {
    val flattened = flattenForLegacy(input)
    val replacements = listOf(
        "{{sender}}" to flattened.sender.ifEmpty { "Unknown Sender" },
        "{{subject}}" to flattened.subject.ifEmpty { "(No Subject)" },
        "{{body}}" to flattened.body,
        "{{to}}" to flattened.to,
        "{{date}}" to flattened.date
    )
    var prompt = template
    var hasTokens = false
    for ((token, value) in replacements) {
        if (token in prompt) {
            hasTokens = true
            prompt = prompt.replace(token, value)
        }
    }
    if (!hasTokens) {
        val sender = replacements[0].second
        val subject = replacements[1].second
        val body = replacements[2].second
        prompt += "\n\nINCOMING EMAIL:\n- SENDER: $sender\n- SUBJECT: $subject\n- BODY: $body"
    }
    return prompt + formatPromptModifiers(settings)
}

private data class FlattenedLegacyInput(
    val sender: String,
    val subject: String,
    val body: String,
    val to: String,
    val date: String
)

private fun flattenForLegacy(input: PromptInput): FlattenedLegacyInput = when (input) {
    is PromptInput.Batch -> {
        val messages = input.batch.messages
        val last = messages.lastOrNull()
        FlattenedLegacyInput(
            sender = if (last != null) formatSender(last.sender) else "Unknown Sender",
            subject = input.batch.conversation.name.ifEmpty { last?.subject?.ifEmpty { "(No Subject)" } ?: "(No Subject)" },
            body = messages.joinToString("\n", transform = ::formatChatLine),
            to = last?.to ?: "",
            date = last?.date ?: ""
        )
    }
    is PromptInput.Single -> {
        val envelope = input.envelope
        FlattenedLegacyInput(
            sender = formatSender(envelope.sender),
            subject = envelope.subject.ifEmpty { "(No Subject)" },
            body = envelope.bodyText,
            to = envelope.to,
            date = envelope.date
        )
    }
}
