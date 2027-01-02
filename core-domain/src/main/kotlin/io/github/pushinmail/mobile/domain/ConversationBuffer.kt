package io.github.pushinmail.mobile.domain

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable

internal const val DEFAULT_BURST_WINDOW_MS: Long = 60_000L

@Serializable
public data class BufferConfig(
    val debounceMs: Long = 10_000L,
    val maxWaitMs: Long = 45_000L,
    val maxBatchSize: Int = 20,
    val maxContextMessages: Int = 15,
    val contextTtlMs: Long = 20L * 60L * 1_000L,
    val alertCooldownMs: Long = 0L,
    val bufferedKinds: List<String> = listOf("chat"),
    val dropSystemEvents: Boolean = true,
    val dropEmptyMessages: Boolean = true,
    val ignoreUnmentionedGroupMessages: Boolean = false,
    val allowMentionsInMuted: Boolean = false,
    val burstThreshold: Int = 0,
    val burstWindowMs: Long = DEFAULT_BURST_WINDOW_MS,
    val mutedConversationIds: List<String> = emptyList(),
    val claimLeaseMs: Long = 120_000L
)

public data class StructuralFilterResult(
    val drop: Boolean,
    val reason: String? = null,
    val directTrigger: Boolean = false
)

public data class CooldownDecision(
    val suppressed: Boolean,
    val escalated: Boolean,
    val lastAlertedAt: Long? = null,
    val lastAlertPriority: Int? = null
)

public sealed interface IngestResult {
    public data object Bypassed : IngestResult
    public data class Dropped(val reason: String) : IngestResult
    public data class Ignored(val verdict: RuleVerdict) : IngestResult
    public data class Flushed(
        val reason: String,
        val verdict: RuleVerdict? = null,
        val batch: EnvelopeBatch
    ) : IngestResult
    public data class Queued(val reason: String, val verdict: RuleVerdict? = null) : IngestResult
    public data class Buffered(val pendingCount: Int, val nextFlushAt: Long) : IngestResult
}

public fun conversationKey(accountId: String, conversationId: String): String =
    "conv:${accountId.length}:$accountId:${conversationId.length}:$conversationId"

public fun resolveBatchMode(
    envelope: MessageEnvelope,
    config: BufferConfig = BufferConfig()
): BatchMode {
    envelope.batchMode?.let { return it }
    val kind = envelope.source.kind.ifEmpty { "email" }
    if (kind == "email") return BatchMode.IMMEDIATE
    return if (kind in config.bufferedKinds) BatchMode.BUFFERED else BatchMode.IMMEDIATE
}

public fun evaluateStructuralFilter(
    envelope: MessageEnvelope,
    config: BufferConfig,
    rules: RuleSet,
    recentArrivalTimes: List<Long>,
    nowMs: Long
): StructuralFilterResult {
    if (config.dropSystemEvents && envelope.signals.isSystemEvent) {
        return StructuralFilterResult(drop = true, reason = "system_event", directTrigger = false)
    }
    if (config.dropEmptyMessages && isEmptyMessageContent(envelope)) {
        return StructuralFilterResult(drop = true, reason = "empty_message", directTrigger = false)
    }

    val isVip = matchesSenderPattern(envelope.sender, rules.alwaysUrgentSenders) != null
    val isDirectTrigger = envelope.signals.mentionsMe || envelope.signals.isReplyToMe || isVip
    val mutedPatterns = config.mutedConversationIds + rules.ignoreConversations
    if (matchesConversationPattern(envelope.conversation, mutedPatterns) != null &&
        !(config.allowMentionsInMuted && isDirectTrigger)
    ) {
        return StructuralFilterResult(drop = true, reason = "muted_conversation", directTrigger = isDirectTrigger)
    }

    val isGroupLike = envelope.conversation.type == "group" || envelope.conversation.type == "channel"
    val isAlwaysUrgentConv = matchesConversationPattern(envelope.conversation, rules.alwaysUrgentConversations) != null
    if (config.ignoreUnmentionedGroupMessages && isGroupLike && !isDirectTrigger && !isAlwaysUrgentConv) {
        val threshold = config.burstThreshold
        val windowMs = if (config.burstWindowMs > 0L) config.burstWindowMs else DEFAULT_BURST_WINDOW_MS
        val recentCount = if (threshold > 0) recentArrivalTimes.count { nowMs - it <= windowMs } else 0
        if (threshold <= 0 || recentCount < threshold) {
            return StructuralFilterResult(drop = true, reason = "unmentioned_group", directTrigger = false)
        }
    }

    return StructuralFilterResult(drop = false, reason = null, directTrigger = isDirectTrigger)
}

public class ConversationBuffer(
    private val storage: ConversationBufferStorage,
    private val config: BufferConfig = BufferConfig(),
    private val now: () -> Long,
    private val newClaimId: () -> String,
    private val onFlush: suspend (EnvelopeBatch) -> Unit
) {
    public suspend fun ingest(
        envelope: MessageEnvelope,
        settings: TriageSettings = TriageSettings()
    ): IngestResult {
        if (resolveBatchMode(envelope, config) == BatchMode.IMMEDIATE) {
            return IngestResult.Bypassed
        }
        val bounded = if (settings.maxBodyLength > 0) {
            envelope.copy(bodyText = envelope.bodyText.take(settings.maxBodyLength))
        } else {
            envelope
        }
        val key = conversationKey(envelope.accountId, envelope.conversation.id)
        val currentMs = now()
        val transition = storage.update(key) { existing ->
            applyIngestTransition(existing, bounded, settings, config, currentMs)
        }
        return when (transition) {
            is IngestTransition.Dropped -> IngestResult.Dropped(transition.reason)
            is IngestTransition.Ignored -> IngestResult.Ignored(transition.verdict)
            is IngestTransition.Buffered -> IngestResult.Buffered(transition.pendingCount, transition.nextFlushAt)
            is IngestTransition.Flush -> {
                val batch = flush(key, transition.reason)
                if (batch == null) {
                    IngestResult.Queued(transition.reason, transition.verdict)
                } else {
                    IngestResult.Flushed(transition.reason, transition.verdict, batch)
                }
            }
        }
    }

    public suspend fun flush(key: String, reason: String = "manual"): EnvelopeBatch? =
        flushInternal(key, reason, onlyIfDue = false)

    public suspend fun flushDue(): List<EnvelopeBatch> {
        val keys = storage.keys()
        val flushed = mutableListOf<EnvelopeBatch>()
        val errors = mutableListOf<Throwable>()
        for (key in keys) {
            try {
                val batch = flushInternal(key, "due", onlyIfDue = true)
                if (batch != null) flushed.add(batch)
            } catch (err: Throwable) {
                currentCoroutineContext().ensureActive()
                errors.add(err)
            }
        }
        if (errors.isNotEmpty()) {
            val first = errors.first()
            for (i in 1 until errors.size) {
                first.addSuppressed(errors[i])
            }
            throw first
        }
        return flushed
    }

    public suspend fun nextDueAt(): Long? {
        val atMs = now()
        val keys = storage.keys()
        var earliest: Long? = null
        for (key in keys) {
            val candidate = storage.update(key) { state -> StateChange(state, dueAt(state, config, atMs)) }
            if (candidate != null && (earliest == null || candidate < earliest)) {
                earliest = candidate
            }
        }
        return earliest
    }

    public suspend fun alertCooldown(key: String, priority: Int): CooldownDecision {
        val atMs = now()
        return storage.update(key) { state ->
            StateChange(state, evaluateAlertCooldown(state, priority, config, atMs))
        }
    }

    public suspend fun recordAlert(key: String, priority: Int) {
        val atMs = now()
        storage.update(key) { state -> applyRecordAlert(state, priority, config, atMs) }
    }

    private suspend fun flushInternal(
        key: String,
        reason: String,
        onlyIfDue: Boolean
    ): EnvelopeBatch? {
        val currentMs = now()
        val claimId = newClaimId()
        val batch = storage.update(key) { state ->
            applyClaimTransition(state, key, reason, config, claimId, currentMs, onlyIfDue)
        } ?: return null

        try {
            onFlush(batch)
        } catch (cause: Throwable) {
            currentCoroutineContext().ensureActive()
            val err = if (cause is CancellationException) IllegalStateException("Flush timed out", cause) else cause
            try {
                storage.update(key) { state -> applyFlushFailure(state, claimId, config, currentMs) }
            } catch (storageErr: Throwable) {
                err.addSuppressed(storageErr)
            }
            throw err
        }

        storage.update(key) { state ->
            applyFlushSuccess(state, claimId, batch.messages, config, currentMs)
        }
        return batch
    }
}
