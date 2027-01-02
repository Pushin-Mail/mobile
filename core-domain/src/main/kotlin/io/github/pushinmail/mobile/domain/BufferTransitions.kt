package io.github.pushinmail.mobile.domain

private const val MIN_RETRY_DELAY_MS = 1_000L
private const val CLOCK_TOLERANCE = 2

internal sealed interface IngestTransition {
    data class Dropped(val reason: String) : IngestTransition
    data class Ignored(val verdict: RuleVerdict) : IngestTransition
    data class Flush(val reason: String, val verdict: RuleVerdict?) : IngestTransition
    data class Buffered(val pendingCount: Int, val nextFlushAt: Long) : IngestTransition
}

internal fun isEmptyMessageContent(envelope: MessageEnvelope): Boolean =
    envelope.bodyText.jsTrim().isEmpty() &&
        envelope.attachmentsMeta.isEmpty() &&
        envelope.signals.attachmentTypes.isEmpty()

internal fun applyIngestTransition(
    existing: ConversationState?,
    envelope: MessageEnvelope,
    settings: TriageSettings,
    config: BufferConfig,
    currentMs: Long
): StateChange<IngestTransition> {
    val isCountable = config.burstThreshold > 0 &&
        isGroupLike(envelope.conversation.type) &&
        !(config.dropSystemEvents && envelope.signals.isSystemEvent) &&
        !(config.dropEmptyMessages && isEmptyMessageContent(envelope))
    val preWindowMs = if (config.burstWindowMs > 0L) config.burstWindowMs else DEFAULT_BURST_WINDOW_MS
    val previewArrivals = if (isCountable) {
        existing?.recentArrivalTimes.orEmpty().filter { currentMs - it <= preWindowMs } + currentMs
    } else {
        existing?.recentArrivalTimes.orEmpty()
    }

    val filter = evaluateStructuralFilter(envelope, config, settings.rules, previewArrivals, currentMs)
    if (filter.drop) {
        val reason = filter.reason ?: "dropped"
        if (reason == "unmentioned_group" && isCountable) {
            val base = existing ?: createEmptyState(envelope)
            val updated = base.copy(
                conversation = envelope.conversation,
                recentArrivalTimes = previewArrivals
            )
            return StateChange(updated, IngestTransition.Dropped(reason))
        }
        return StateChange(existing, IngestTransition.Dropped(reason))
    }

    val isVip = matchesSenderPattern(envelope.sender, settings.rules.alwaysUrgentSenders) != null
    val isDirect = filter.directTrigger ||
        isVip ||
        matchesConversationPattern(envelope.conversation, settings.rules.alwaysUrgentConversations) != null
    val effectiveRules = if (config.allowMentionsInMuted && isDirect) {
        settings.rules.copy(ignoreConversations = emptyList())
    } else {
        settings.rules
    }
    val ruleVerdict = evaluatePreRules(envelope, effectiveRules)
    if (ruleVerdict != null && !ruleVerdict.isUrgent) {
        return StateChange(existing, IngestTransition.Ignored(ruleVerdict))
    }

    val base = existing ?: createEmptyState(envelope)
    val newPending = base.pending + envelope
    val newFirstPendingAt = base.firstPendingAt ?: currentMs
    val updatedBase = base.copy(
        accountId = envelope.accountId,
        source = envelope.source,
        conversation = envelope.conversation,
        pending = newPending,
        firstPendingAt = newFirstPendingAt,
        recentArrivalTimes = if (isCountable) previewArrivals else base.recentArrivalTimes
    )

    if (ruleVerdict?.isUrgent == true) {
        return StateChange(
            updatedBase.copy(nextFlushAt = currentMs),
            IngestTransition.Flush("urgent_fast_path", ruleVerdict)
        )
    }
    if (newPending.size >= config.maxBatchSize.coerceAtLeast(1)) {
        return StateChange(
            updatedBase.copy(nextFlushAt = currentMs),
            IngestTransition.Flush("max_batch_size", null)
        )
    }

    val maxWaitDeadline = newFirstPendingAt + config.maxWaitMs.coerceAtLeast(0L)
    val debounceDeadline = currentMs + config.debounceMs.coerceAtLeast(0L)
    val nextFlushAt = minOf(debounceDeadline, maxWaitDeadline)
    return StateChange(
        updatedBase.copy(nextFlushAt = nextFlushAt),
        IngestTransition.Buffered(newPending.size, nextFlushAt)
    )
}

internal fun applyClaimTransition(
    state: ConversationState?,
    key: String,
    reason: String,
    config: BufferConfig,
    claimId: String,
    currentMs: Long,
    onlyIfDue: Boolean
): StateChange<EnvelopeBatch?> {
    if (state == null) return StateChange(null, null)
    if (onlyIfDue && !isFlushDue(state, config, currentMs)) return StateChange(state, null)

    val inFlight = state.inFlight
    val messages: List<MessageEnvelope>
    val claimedFirstPendingAt: Long
    if (inFlight != null) {
        if (!isFlushDue(state, config, currentMs)) return StateChange(state, null)
        messages = inFlight.messages + state.pending
        claimedFirstPendingAt = inFlight.firstPendingAt
    } else {
        if (state.pending.isEmpty()) return StateChange(state, null)
        messages = state.pending
        claimedFirstPendingAt = state.firstPendingAt ?: currentMs
    }

    val freshContext = if (config.contextTtlMs > 0L) {
        state.context.filter { currentMs - it.bufferedAt <= config.contextTtlMs }
    } else {
        state.context
    }
    val leaseExpiresAt = currentMs + config.claimLeaseMs.coerceAtLeast(0L)
    val newInFlight = InFlightFlush(
        claimId = claimId,
        messages = messages,
        firstPendingAt = claimedFirstPendingAt,
        leaseExpiresAt = leaseExpiresAt
    )
    val batch = EnvelopeBatch(
        key = key,
        accountId = state.accountId,
        source = state.source,
        conversation = state.conversation,
        messages = messages,
        contextMessages = freshContext.map { it.message },
        reason = reason,
        flushedAtMs = currentMs
    )
    val nextState = state.copy(
        pending = emptyList(),
        inFlight = newInFlight,
        context = freshContext,
        firstPendingAt = null,
        nextFlushAt = null
    )
    return StateChange(nextState, batch)
}

internal fun applyFlushSuccess(
    state: ConversationState?,
    claimId: String,
    messages: List<MessageEnvelope>,
    config: BufferConfig,
    currentMs: Long
): StateChange<Unit> {
    if (state == null || state.inFlight?.claimId != claimId) return StateChange(state, Unit)
    val maxCtx = config.maxContextMessages.coerceAtLeast(0)
    val appended = state.context + messages.map { ContextMessage(it, currentMs) }
    val trimmed = when {
        maxCtx == 0 -> emptyList()
        appended.size > maxCtx -> appended.takeLast(maxCtx)
        else -> appended
    }
    return StateChange(state.copy(inFlight = null, context = trimmed), Unit)
}

internal fun applyFlushFailure(
    state: ConversationState?,
    claimId: String,
    config: BufferConfig,
    currentMs: Long
): StateChange<Unit> {
    if (state == null || state.inFlight?.claimId != claimId) return StateChange(state, Unit)
    val claimed = state.inFlight
    val retryDelay = config.debounceMs.coerceAtLeast(MIN_RETRY_DELAY_MS)
    val nextState = state.copy(
        pending = claimed.messages + state.pending,
        inFlight = null,
        firstPendingAt = state.firstPendingAt ?: claimed.firstPendingAt,
        nextFlushAt = currentMs + retryDelay
    )
    return StateChange(nextState, Unit)
}

internal fun evaluateAlertCooldown(
    state: ConversationState?,
    priority: Int,
    config: BufferConfig,
    atMs: Long
): CooldownDecision {
    val lastAlertedAt = state?.lastAlertedAt
    val lastAlertPriority = state?.lastAlertPriority
    val cooldownMs = config.alertCooldownMs
    val expired = lastAlertedAt == null ||
        alertIsFromTheFuture(lastAlertedAt, config, atMs) ||
        atMs - lastAlertedAt >= cooldownMs
    if (cooldownMs <= 0L || expired) {
        return CooldownDecision(
            suppressed = false,
            escalated = false,
            lastAlertedAt = lastAlertedAt,
            lastAlertPriority = lastAlertPriority
        )
    }
    val escalated = priority > (lastAlertPriority ?: -1)
    return CooldownDecision(
        suppressed = !escalated,
        escalated = escalated,
        lastAlertedAt = lastAlertedAt,
        lastAlertPriority = lastAlertPriority
    )
}

internal fun applyRecordAlert(
    state: ConversationState?,
    priority: Int,
    config: BufferConfig,
    atMs: Long
): StateChange<Unit> {
    if (state == null) return StateChange(null, Unit)
    val currentLast = state.lastAlertedAt
    return if (currentLast == null || atMs >= currentLast || alertIsFromTheFuture(currentLast, config, atMs)) {
        StateChange(state.copy(lastAlertedAt = atMs, lastAlertPriority = priority), Unit)
    } else {
        StateChange(state, Unit)
    }
}

private fun alertIsFromTheFuture(lastAlertedAt: Long, config: BufferConfig, atMs: Long): Boolean =
    lastAlertedAt - atMs > config.claimLeaseMs

internal fun dueAt(state: ConversationState?, config: BufferConfig, atMs: Long): Long? {
    if (state == null) return null
    val inFlight = state.inFlight
    val scheduledAt = when {
        inFlight != null -> inFlight.leaseExpiresAt
        state.pending.isNotEmpty() -> state.nextFlushAt ?: return null
        else -> return null
    }
    val longestWait = if (inFlight != null) config.claimLeaseMs else maxOf(config.debounceMs, MIN_RETRY_DELAY_MS)
    val clockMovedBack = scheduledAt > atMs + CLOCK_TOLERANCE * longestWait.coerceAtLeast(0L)
    return if (clockMovedBack) atMs else scheduledAt
}

internal fun isFlushDue(state: ConversationState?, config: BufferConfig, atMs: Long): Boolean {
    val due = dueAt(state, config, atMs) ?: return false
    return due <= atMs
}

private fun createEmptyState(envelope: MessageEnvelope): ConversationState = ConversationState(
    accountId = envelope.accountId,
    source = envelope.source,
    conversation = envelope.conversation
)

private fun isGroupLike(type: String): Boolean = type == "group" || type == "channel"
