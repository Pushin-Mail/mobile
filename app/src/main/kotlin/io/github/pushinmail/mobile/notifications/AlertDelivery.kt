package io.github.pushinmail.mobile.notifications

import android.util.Log
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.data.secrets.describeSafely
import io.github.pushinmail.mobile.data.storage.AlertEntity
import io.github.pushinmail.mobile.data.storage.AlertFeedback
import io.github.pushinmail.mobile.data.storage.AlertRecord
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.SettingsRepository
import io.github.pushinmail.mobile.domain.AlertChannel
import io.github.pushinmail.mobile.domain.PriorityMapper
import io.github.pushinmail.mobile.domain.PrioritySignal
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface DeliveryResult {
    data object Notified : DeliveryResult
    data object AlreadyHandled : DeliveryResult
    data object Blocked : DeliveryResult
    data class Suppressed(val code: String) : DeliveryResult
    data class Failed(val error: Exception) : DeliveryResult
}

class AlertDelivery(
    database: PushinMailDatabase,
    private val poster: AlertPoster,
    private val now: () -> Long
) {
    private val alerts = AlertRepository(database)
    private val settings = SettingsRepository(database)
    private val feedback = AlertFeedback(database, now)

    suspend fun deliver(record: AlertRecord): DeliveryResult {
        fillPlaceholder(record)
        val mutedBy = feedback.suppressionFor(record)
        if (mutedBy != null) {
            val isNew = alerts.recordSuppressed(record, mutedBy)
            return if (isNew) DeliveryResult.Suppressed(mutedBy) else DeliveryResult.AlreadyHandled
        }
        alerts.recordDelivered(record, settings.load().triage.maxBodyLength)
        return deliverSaved(record.sourceId, record.alertId)
    }

    suspend fun deliverSaved(sourceId: String, alertId: String): DeliveryResult =
        alerts.find(sourceId, alertId)?.let { notifyOnce(it) } ?: DeliveryResult.AlreadyHandled

    suspend fun fillPlaceholder(record: AlertRecord): Boolean = notifying.withLock {
        val mutedBy = feedback.suppressionFor(record)
        val placeholder = alerts.fillPlaceholder(record, settings.load().triage.maxBodyLength, mutedBy)
            ?: return@withLock false
        if (placeholder.notifiedAt != null) {
            val filled = alerts.find(record.sourceId, record.alertId)?.takeIf { it.suppressionCode == null }
            showSafely { poster.replace(placeholder, filled, channelFor(filled ?: placeholder)) }
        }
        true
    }

    suspend fun saveWithoutNotifying(record: AlertRecord) {
        alerts.recordDelivered(record, settings.load().triage.maxBodyLength, notifiedAt = now())
    }

    suspend fun saveForLater(record: AlertRecord) {
        val mutedBy = feedback.suppressionFor(record)
        if (mutedBy != null) {
            alerts.recordSuppressed(record, mutedBy)
        } else {
            alerts.recordDelivered(record, settings.load().triage.maxBodyLength)
        }
    }

    suspend fun deliverPending() {
        alerts.findUnnotified(since = now() - MAX_LATE_DELIVERY_MS).forEach { notifyOnce(it) }
    }

    private suspend fun notifyOnce(alert: AlertEntity): DeliveryResult = notifying.withLock {
        val current = alerts.find(alert.sourceId, alert.alertId)
        if (current == null || current.notifiedAt != null || current.suppressionCode != null) {
            DeliveryResult.AlreadyHandled
        } else {
            notify(current)
        }
    }

    private suspend fun notify(alert: AlertEntity): DeliveryResult {
        var posted = PostResult.BLOCKED
        showSafely { posted = poster.post(alert, channelFor(alert)) }?.let { return DeliveryResult.Failed(it) }
        if (posted == PostResult.BLOCKED) return DeliveryResult.Blocked
        alerts.markNotified(alert, now())
        return DeliveryResult.Notified
    }

    private suspend fun channelFor(alert: AlertEntity): AlertChannel = PriorityMapper(settings.load().priorityMapping)
        .channelFor(PrioritySignal(alert.priority, alert.categoryId, alert.quietHoursOverride, alert.isUrgent))

    private suspend fun showSafely(show: suspend () -> Unit): Exception? = try {
        show()
        null
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.e(LOG_TAG, "Could not show an alert: ${describeSafely(error)}")
        error
    }

    companion object {
        private val notifying = Mutex()

        suspend fun <T> withoutNotifying(change: suspend () -> T): T = notifying.withLock { change() }

        const val MAX_LATE_DELIVERY_MS = 24L * 60 * 60 * 1000
    }
}
