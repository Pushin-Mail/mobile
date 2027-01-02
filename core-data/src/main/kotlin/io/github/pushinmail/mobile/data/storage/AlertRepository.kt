package io.github.pushinmail.mobile.data.storage

import androidx.room.withTransaction
import io.github.pushinmail.mobile.domain.SenderIdentity
import io.github.pushinmail.mobile.domain.truncateText
import kotlinx.coroutines.flow.Flow

data class AlertRecord(
    val sourceId: String,
    val alertId: String,
    val receivedAt: Long,
    val sourceKind: String,
    val provider: String,
    val conversationId: String,
    val groupKey: String = conversationId,
    val collapseId: String = groupKey,
    val sender: SenderIdentity,
    val title: String,
    val bodyText: String,
    val summary: String = "",
    val reason: String = "",
    val triageSource: String,
    val categoryId: String? = null,
    val priority: Int,
    val isUrgent: Boolean,
    val quietHoursOverride: Boolean = false,
    val bodyIsPartial: Boolean = false
)

const val TRIAGE_PLACEHOLDER = "server_wakeup"

val AlertEntity.isPlaceholder: Boolean get() = triageSource == TRIAGE_PLACEHOLDER

class AlertRepository(private val database: PushinMailDatabase) {
    private val alerts = database.alerts()

    suspend fun recordDelivered(alert: AlertRecord, maxBodyLength: Int, notifiedAt: Long? = null): Boolean {
        val body = truncateText(alert.bodyText, maxBodyLength).takeUnless { alert.bodyIsPartial }
        return alerts.insert(alert.toEntity(body, suppressionCode = null).copy(notifiedAt = notifiedAt)) != IGNORED
    }

    suspend fun saveFullBody(alert: AlertEntity, bodyText: String, maxBodyLength: Int): Boolean = alerts.saveBody(
        alert.sourceId,
        alert.alertId,
        truncateText(bodyText, maxBodyLength),
        truncateText(bodyText, PREVIEW_LENGTH)
    ) > 0

    suspend fun recordSuppressed(alert: AlertRecord, suppressionCode: String): Boolean =
        alerts.insert(alert.toEntity(bodyText = null, suppressionCode = suppressionCode)) != IGNORED

    suspend fun fillPlaceholder(alert: AlertRecord, maxBodyLength: Int, suppressionCode: String?): AlertEntity? =
        database.withTransaction {
            val placeholder = alerts.find(alert.sourceId, alert.alertId)?.takeIf(AlertEntity::isPlaceholder)
                ?: return@withTransaction null
            val body = truncateText(alert.bodyText, maxBodyLength).takeUnless { alert.bodyIsPartial || suppressionCode != null }
            alerts.update(alert.toEntity(body, suppressionCode).copy(notifiedAt = placeholder.notifiedAt))
            placeholder
        }

    suspend fun find(sourceId: String, alertId: String): AlertEntity? = alerts.find(sourceId, alertId)

    fun observe(sourceId: String, alertId: String): Flow<AlertEntity?> = alerts.observe(sourceId, alertId)

    fun observeDelivered(limit: Int = 100): Flow<List<AlertEntity>> = alerts.observeDelivered(limit)

    suspend fun findUnnotified(since: Long): List<AlertEntity> = alerts.findUnnotified(since)

    suspend fun markNotified(alert: AlertEntity, at: Long) = alerts.markNotified(alert.sourceId, alert.alertId, at)

    private fun AlertRecord.toEntity(bodyText: String?, suppressionCode: String?) = AlertEntity(
        sourceId = sourceId,
        alertId = alertId,
        receivedAt = receivedAt,
        sourceKind = sourceKind,
        provider = provider,
        conversationId = conversationId,
        groupKey = groupKey,
        collapseId = collapseId,
        senderId = sender.id,
        senderHandle = sender.handle,
        senderName = truncateText(sender.displayName, MAX_LINE_LENGTH),
        senderAddress = sender.address,
        title = truncateText(title, MAX_LINE_LENGTH),
        preview = truncateText(this.bodyText, PREVIEW_LENGTH),
        bodyText = bodyText,
        summary = truncateText(summary, if (suppressionCode == null) MAX_TEXT_LENGTH else PREVIEW_LENGTH),
        reason = truncateText(reason, MAX_LINE_LENGTH),
        triageSource = triageSource,
        categoryId = categoryId,
        priority = priority,
        isUrgent = isUrgent,
        quietHoursOverride = quietHoursOverride,
        suppressionCode = suppressionCode,
        notifiedAt = null
    )

    private companion object {
        const val IGNORED = -1L
        const val PREVIEW_LENGTH = 200
        const val MAX_LINE_LENGTH = 300
        const val MAX_TEXT_LENGTH = 1000
    }
}
