package io.github.pushinmail.mobile.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.pushinmail.mobile.PushinMailApplication
import io.github.pushinmail.mobile.data.storage.AlertEntity
import io.github.pushinmail.mobile.data.storage.AlertFeedback
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import kotlinx.coroutines.launch

class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as PushinMailApplication).container
        val pending = goAsync()
        container.scope.launch {
            try {
                container.open()?.let { applyAlertAction(intent, it, container.notifier::dismiss, container.now) }
            } finally {
                pending.finish()
            }
        }
    }
}

suspend fun applyAlertAction(
    intent: Intent,
    database: PushinMailDatabase,
    dismiss: (AlertEntity) -> Unit,
    now: () -> Long
): Boolean {
    val action = AlertAction.entries.firstOrNull { it.id == intent.action } ?: return false
    val key = alertKeyFrom(intent) ?: return false
    val alert = AlertRepository(database).find(key.sourceId, key.alertId) ?: return false
    val feedback = AlertFeedback(database, now)
    val saved = when (action) {
        AlertAction.NOT_URGENT -> feedback.markSenderNotUrgent(alert)
        AlertAction.MUTE_THREAD -> feedback.muteThread(alert)
    }
    if (saved) dismiss(alert)
    return saved
}
