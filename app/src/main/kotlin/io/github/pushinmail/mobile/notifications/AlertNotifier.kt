package io.github.pushinmail.mobile.notifications

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.pushinmail.mobile.R
import io.github.pushinmail.mobile.data.storage.AlertEntity
import io.github.pushinmail.mobile.data.storage.isPlaceholder
import io.github.pushinmail.mobile.data.storage.canIdentifySender
import io.github.pushinmail.mobile.domain.AlertChannel
import io.github.pushinmail.mobile.domain.truncateText

enum class PostResult { POSTED, BLOCKED }

fun interface AlertPoster {
    fun post(alert: AlertEntity, channel: AlertChannel): PostResult

    fun replace(shown: AlertEntity, alert: AlertEntity?, channel: AlertChannel) = Unit
}

internal data class NotificationPlacement(val tag: String, val group: String)

internal fun placementOf(alert: AlertEntity): NotificationPlacement {
    val scope = sourceScope(alert.sourceId)
    return NotificationPlacement(tag = "alert:$scope${alert.collapseId}", group = "group:$scope${alert.groupKey}")
}

private fun sourceScope(sourceId: String) = "${sourceId.length}:$sourceId:"

class AlertNotifier(private val context: Context) : AlertPoster {
    private val manager = NotificationManagerCompat.from(context)
    private val system = context.getSystemService(NotificationManager::class.java)

    fun isBlocked(): Boolean = !manager.areNotificationsEnabled()

    override fun post(alert: AlertEntity, channel: AlertChannel): PostResult = post(alert, channel, isSilent = false)

    override fun replace(shown: AlertEntity, alert: AlertEntity?, channel: AlertChannel) = synchronized(groupUpdates) {
        val placement = placementOf(shown)
        if (placement.tag in childrenIn(placement.group)) {
            val isMoving = alert == null || placementOf(alert).tag != placement.tag
            if (isMoving) dismiss(placement)
            if (alert != null) post(alert, channel, isSilent = true, replaced = placement.tag)
        }
    }

    private fun post(alert: AlertEntity, channel: AlertChannel, isSilent: Boolean, replaced: String? = null): PostResult = synchronized(groupUpdates) {
        if (isBlocked()) return@synchronized PostResult.BLOCKED
        val visibleChannel = if (channel == AlertChannel.BACKGROUND_SYNC) AlertChannel.QUIET else channel
        val placement = placementOf(alert)
        system.notify(placement.tag, ALERT_ID, alertNotification(alert, visibleChannel, placement, isSilent))
        val others = childrenIn(placement.group) - setOfNotNull(placement.tag, replaced)
        if (others.isNotEmpty()) {
            system.notify(placement.group, SUMMARY_ID, summaryNotification(alert, visibleChannel, placement, others.size + 1))
        }
        PostResult.POSTED
    }

    fun dismissSource(sourceId: String) = synchronized(groupUpdates) {
        val scope = sourceScope(sourceId)
        system.activeNotifications
            .filter { it.tag?.startsWith("alert:$scope") == true || it.tag?.startsWith("group:$scope") == true }
            .forEach { system.cancel(it.tag, it.id) }
    }

    fun dismiss(alert: AlertEntity) = dismiss(placementOf(alert))

    internal fun dismiss(placement: NotificationPlacement) = synchronized(groupUpdates) {
        system.cancel(placement.tag, ALERT_ID)
        if ((childrenIn(placement.group) - placement.tag).isEmpty()) system.cancel(placement.group, SUMMARY_ID)
    }

    private fun childrenIn(group: String): Set<String> = system.activeNotifications
        .filter { it.id == ALERT_ID && it.notification.group == group }
        .mapNotNull { it.tag }
        .toSet()

    private fun alertNotification(
        alert: AlertEntity,
        channel: AlertChannel,
        placement: NotificationPlacement,
        isSilent: Boolean
    ): Notification {
        val strings = ContextCompat.getContextForLanguage(context)
        val text = if (alert.isPlaceholder) {
            strings.getString(R.string.alert_not_loaded)
        } else {
            truncateText(alert.summary.ifBlank { alert.bodyText ?: alert.preview }, MAX_NOTIFICATION_TEXT)
        }
        val sender = alert.senderName.ifBlank { alert.senderAddress.ifBlank { alert.senderHandle } }
        return base(channel, placement)
            .setContentTitle(alert.title.ifBlank { strings.getString(R.string.alert_untitled) })
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSubText(truncateText(sender, MAX_SENDER_TEXT))
            .setWhen(alert.receivedAt)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setSilent(isSilent)
            .setContentIntent(openAlertPendingIntent(context, alert))
            .setPublicVersion(
                base(channel, placement).setContentTitle(strings.getString(R.string.alert_hidden_title)).build()
            )
            .apply {
                if (canIdentifySender(alert)) addAction(strings, alert, AlertAction.NOT_URGENT, R.string.action_not_urgent)
                if (alert.conversationId.isNotBlank()) {
                    addAction(strings, alert, AlertAction.MUTE_THREAD, R.string.action_mute_thread)
                }
            }
            .build()
    }

    private fun summaryNotification(
        alert: AlertEntity,
        channel: AlertChannel,
        placement: NotificationPlacement,
        count: Int
    ): Notification {
        val strings = ContextCompat.getContextForLanguage(context)
        return base(channel, placement)
            .setContentTitle(strings.resources.getQuantityString(R.plurals.alert_group_title, count, count))
            .setContentText(alert.title)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .build()
    }

    private fun base(channel: AlertChannel, placement: NotificationPlacement) =
        NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_alert)
            .setColor(context.getColor(R.color.brand))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setGroup(placement.group)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)

    private fun NotificationCompat.Builder.addAction(
        strings: Context,
        alert: AlertEntity,
        action: AlertAction,
        label: Int
    ) = addAction(0, strings.getString(label), actionPendingIntent(context, alert, action))

    private companion object {
        val groupUpdates = Any()
        const val ALERT_ID = 1
        const val SUMMARY_ID = 2
        const val MAX_NOTIFICATION_TEXT = 1000
        const val MAX_SENDER_TEXT = 80
    }
}
