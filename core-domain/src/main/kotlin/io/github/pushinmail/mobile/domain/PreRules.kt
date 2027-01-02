package io.github.pushinmail.mobile.domain

private data class RuleEvaluationInput(
    val senders: List<SenderIdentity>,
    val conversation: Conversation?,
    val subject: String,
    val senderLabel: String,
    val combinedText: String
)

public fun evaluatePreRules(envelope: MessageEnvelope, rules: RuleSet): RuleVerdict? {
    val subject = envelope.subject.ifEmpty { envelope.conversation.name }
    val input = RuleEvaluationInput(
        senders = listOf(envelope.sender),
        conversation = envelope.conversation,
        subject = subject.ifEmpty { "(No Subject)" },
        senderLabel = formatSender(envelope.sender),
        combinedText = "$subject\n${envelope.bodyText}"
    )
    return evaluateRuleInput(input, rules)
}

public fun evaluatePreRules(batch: EnvelopeBatch, rules: RuleSet): RuleVerdict? {
    val messages = batch.messages
    val last = messages.lastOrNull()
    val subject = batch.conversation.name.ifEmpty { last?.subject.orEmpty() }.ifEmpty { "(No Subject)" }
    val combinedText = messages.joinToString("\n") { "${it.subject}\n${it.bodyText}" }
    val input = RuleEvaluationInput(
        senders = messages.map { it.sender },
        conversation = batch.conversation,
        subject = subject,
        senderLabel = formatSender(last?.sender ?: SenderIdentity()),
        combinedText = combinedText
    )
    return evaluateRuleInput(input, rules)
}

private fun evaluateRuleInput(input: RuleEvaluationInput, rules: RuleSet): RuleVerdict? {
    if (input.senders.isNotEmpty()) {
        val matchedNever = input.senders.map { matchesSenderPattern(it, rules.neverUrgentSenders) }
        if (matchedNever.all { it != null }) {
            val first = matchedNever.first()!!
            return RuleVerdict(
                isUrgent = false,
                accountType = "AUTOMATED",
                priority = 0,
                reason = "Matched ignore sender rule: $first",
                summary = "${input.subject} (ignored by sender rule)",
                rule = "neverUrgentSenders",
                pattern = first
            )
        }
    }

    val ignoreConv = matchesConversationPattern(input.conversation, rules.ignoreConversations)
    if (ignoreConv != null) {
        return RuleVerdict(
            isUrgent = false,
            accountType = "AUTOMATED",
            priority = 0,
            reason = "Matched ignore conversation rule: $ignoreConv",
            summary = "${input.subject} (ignored by conversation rule)",
            rule = "ignoreConversations",
            pattern = ignoreConv
        )
    }

    val ignoreKeyword = matchesKeyword(input.combinedText, rules.ignoreKeywords)
    if (ignoreKeyword != null) {
        return RuleVerdict(
            isUrgent = false,
            accountType = "AUTOMATED",
            priority = 0,
            reason = "Matched ignore keyword rule: $ignoreKeyword",
            summary = "${input.subject} (ignored by keyword rule)",
            rule = "ignoreKeywords",
            pattern = ignoreKeyword
        )
    }

    for (sender in input.senders) {
        val alwaysSender = matchesSenderPattern(sender, rules.alwaysUrgentSenders)
        if (alwaysSender != null) {
            return RuleVerdict(
                isUrgent = true,
                accountType = "PERSONAL",
                priority = 3,
                reason = "Matched priority sender rule: $alwaysSender",
                summary = "Priority email from ${formatSender(sender)}: ${input.subject}",
                rule = "alwaysUrgentSenders",
                pattern = alwaysSender
            )
        }
    }

    val alwaysConv = matchesConversationPattern(input.conversation, rules.alwaysUrgentConversations)
    if (alwaysConv != null) {
        val label = input.conversation?.name?.ifEmpty { input.conversation.id }.orEmpty()
        return RuleVerdict(
            isUrgent = true,
            accountType = "WORK",
            priority = 3,
            reason = "Matched priority conversation rule: $alwaysConv",
            summary = "Priority conversation ($label): ${input.subject}",
            rule = "alwaysUrgentConversations",
            pattern = alwaysConv
        )
    }

    val urgentKeyword = matchesKeyword(input.combinedText, rules.urgentKeywords)
    if (urgentKeyword != null) {
        return RuleVerdict(
            isUrgent = true,
            accountType = "WORK",
            priority = 2,
            reason = "Matched urgent keyword rule: $urgentKeyword",
            summary = "Urgent keyword (\"$urgentKeyword\") in email from ${input.senderLabel}: ${input.subject}",
            rule = "urgentKeywords",
            pattern = urgentKeyword
        )
    }

    return null
}
