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
import io.github.pushinmail.mobile.domain.PriorityMapper
import io.github.pushinmail.mobile.domain.PrioritySignal
import kotlin.coroutines.cancellation.CancellationException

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
        val mutedBy = feedback.suppressionFor(record)
        if (mutedBy != null) {
            val isNew = alerts.recordSuppressed(record, mutedBy)
            return if (isNew) DeliveryResult.Suppressed(mutedBy) else DeliveryResult.AlreadyHandled
        }
        alerts.recordDelivered(record, settings.load().triage.maxBodyLength)
        val stored = alerts.find(record.sourceId, record.alertId)
        return if (stored == null || stored.notifiedAt != null || stored.suppressionCode != null) {
            DeliveryResult.AlreadyHandled
        } else {
            notify(stored)
        }
    }

    suspend fun deliverPending() {
        alerts.findUnnotified(since = now() - MAX_LATE_DELIVERY_MS).forEach { notify(it) }
    }

    private suspend fun notify(alert: AlertEntity): DeliveryResult {
        val mapper = PriorityMapper(settings.load().priorityMapping)
        val channel = mapper.channelFor(
            PrioritySignal(alert.priority, alert.categoryId, alert.quietHoursOverride, alert.isUrgent)
        )
        val result = try {
            poster.post(alert, channel)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(LOG_TAG, "Could not show an alert: ${describeSafely(error)}")
            return DeliveryResult.Failed(error)
        }
        if (result == PostResult.BLOCKED) return DeliveryResult.Blocked
        alerts.markNotified(alert, now())
        return DeliveryResult.Notified
    }

    private companion object {
        const val MAX_LATE_DELIVERY_MS = 24L * 60 * 60 * 1000
    }
}
