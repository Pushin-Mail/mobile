package io.github.pushinmail.mobile.notifications

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.pushinmail.mobile.MainActivity
import io.github.pushinmail.mobile.data.storage.AlertEntity

data class AlertKey(val sourceId: String, val alertId: String)

enum class AlertAction(val id: String) {
    NOT_URGENT("io.github.pushinmail.mobile.action.NOT_URGENT"),
    MUTE_THREAD("io.github.pushinmail.mobile.action.MUTE_THREAD")
}

private const val EXTRA_SOURCE = "io.github.pushinmail.mobile.extra.SOURCE"
private const val EXTRA_ALERT = "io.github.pushinmail.mobile.extra.ALERT"
private const val EXTRA_PROVIDER = "io.github.pushinmail.mobile.extra.PROVIDER"
private const val EXTRA_KIND = "io.github.pushinmail.mobile.extra.KIND"
private const val EXTRA_TAG = "io.github.pushinmail.mobile.extra.TAG"
private const val EXTRA_GROUP = "io.github.pushinmail.mobile.extra.GROUP"

fun alertKeyFrom(intent: Intent): AlertKey? {
    val source = intent.getStringExtra(EXTRA_SOURCE)
    val alert = intent.getStringExtra(EXTRA_ALERT)
    return if (source == null || alert == null) null else AlertKey(source, alert)
}

fun showAlertIntent(context: Context, key: AlertKey): Intent = Intent(context, MainActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    .putKey(key)

internal data class HandoffRequest(
    val key: AlertKey,
    val provider: String,
    val sourceKind: String,
    val placement: NotificationPlacement
)

internal fun handoffRequestFrom(intent: Intent): HandoffRequest? {
    val key = alertKeyFrom(intent) ?: return null
    return HandoffRequest(
        key = key,
        provider = intent.getStringExtra(EXTRA_PROVIDER).orEmpty(),
        sourceKind = intent.getStringExtra(EXTRA_KIND).orEmpty(),
        placement = NotificationPlacement(
            tag = intent.getStringExtra(EXTRA_TAG) ?: return null,
            group = intent.getStringExtra(EXTRA_GROUP) ?: return null
        )
    )
}

internal fun openAlertPendingIntent(context: Context, alert: AlertEntity): PendingIntent {
    val placement = placementOf(alert)
    val intent = Intent(context, AlertHandoffActivity::class.java)
        .setData(identityOf(alert))
        .putKey(AlertKey(alert.sourceId, alert.alertId))
        .putExtra(EXTRA_PROVIDER, alert.provider)
        .putExtra(EXTRA_KIND, alert.sourceKind)
        .putExtra(EXTRA_TAG, placement.tag)
        .putExtra(EXTRA_GROUP, placement.group)
    return PendingIntent.getActivity(context, 0, intent, PENDING_INTENT_FLAGS)
}

internal fun actionPendingIntent(context: Context, alert: AlertEntity, action: AlertAction): PendingIntent {
    val intent = Intent(context, AlertActionReceiver::class.java)
        .setAction(action.id)
        .setData(identityOf(alert))
        .putKey(AlertKey(alert.sourceId, alert.alertId))
    return PendingIntent.getBroadcast(context, 0, intent, PENDING_INTENT_FLAGS)
}

private fun Intent.putKey(key: AlertKey): Intent =
    putExtra(EXTRA_SOURCE, key.sourceId).putExtra(EXTRA_ALERT, key.alertId)

private fun identityOf(alert: AlertEntity): Uri =
    Uri.Builder().scheme("pushinmail").authority("alert").appendPath(alert.sourceId).appendPath(alert.alertId).build()

private const val PENDING_INTENT_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
