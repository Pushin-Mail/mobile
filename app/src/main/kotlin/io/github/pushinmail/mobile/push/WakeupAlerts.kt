package io.github.pushinmail.mobile.push

import io.github.pushinmail.mobile.connectors.companion.CompanionFailure
import io.github.pushinmail.mobile.connectors.companion.CompanionResult
import io.github.pushinmail.mobile.data.storage.AlertEntity
import io.github.pushinmail.mobile.data.storage.AlertRecord
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.TRIAGE_PLACEHOLDER
import io.github.pushinmail.mobile.data.storage.isPlaceholder
import io.github.pushinmail.mobile.domain.CompanionPayload
import io.github.pushinmail.mobile.domain.SenderIdentity
import io.github.pushinmail.mobile.notifications.AlertDelivery
import io.github.pushinmail.mobile.servers.ServerFeed
import io.github.pushinmail.mobile.servers.sentAtMillis
import kotlinx.coroutines.withTimeoutOrNull

enum class LoadResult { DONE, TRY_LATER, UNAVAILABLE }

class WakeupAlerts(
    private val alerts: AlertRepository,
    private val feed: ServerFeed,
    private val delivery: AlertDelivery,
    private val now: () -> Long,
    private val scheduleLoad: (sourceId: String, alertId: String) -> Unit
) {
    suspend fun receive(sourceId: String, wakeup: CompanionPayload.Wakeup, isLate: Boolean) {
        val record = wakeup.toPlaceholder(sourceId, now())
        if (isLate) delivery.saveWithoutNotifying(record) else delivery.saveForLater(record)
        val waiting = placeholder(sourceId, wakeup.alertId)
        if (waiting != null) {
            scheduleLoad(sourceId, wakeup.alertId)
            withTimeoutOrNull(FIRST_LOAD_MS) { load(sourceId, wakeup.alertId) }
        }
        delivery.deliverSaved(sourceId, wakeup.alertId)
    }

    suspend fun load(sourceId: String, alertId: String): LoadResult {
        val waiting = placeholder(sourceId, alertId) ?: return LoadResult.DONE
        return when (val result = feed.fetch(sourceId, alertId)) {
            null -> LoadResult.UNAVAILABLE
            is CompanionResult.Success -> LoadResult.DONE
            is CompanionResult.Failure -> when (result.reason) {
                CompanionFailure.REJECTED, CompanionFailure.INVALID_REPLY -> LoadResult.UNAVAILABLE
                CompanionFailure.NOT_FOUND ->
                    if (now() - waiting.receivedAt < STORAGE_DELAY_MS) LoadResult.TRY_LATER else LoadResult.UNAVAILABLE
                else -> LoadResult.TRY_LATER
            }
        }
    }

    private suspend fun placeholder(sourceId: String, alertId: String): AlertEntity? =
        alerts.find(sourceId, alertId)?.takeIf { it.isPlaceholder && it.suppressionCode == null }

    private companion object {
        const val FIRST_LOAD_MS = 10_000L
        const val STORAGE_DELAY_MS = 5L * 60 * 1000
    }
}

private fun CompanionPayload.Wakeup.toPlaceholder(sourceId: String, now: Long) = AlertRecord(
    sourceId = sourceId,
    alertId = alertId,
    receivedAt = sentAtMillis(sentAt, now),
    sourceKind = "",
    provider = PairedServers.CORE_PROVIDER,
    conversationId = conversationId,
    groupKey = groupKey.ifBlank { conversationId.ifBlank { alertId } },
    collapseId = alertId,
    sender = SenderIdentity(),
    title = "",
    bodyText = "",
    triageSource = TRIAGE_PLACEHOLDER,
    priority = priority,
    isUrgent = true,
    bodyIsPartial = true
)
