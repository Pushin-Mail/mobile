package io.github.pushinmail.mobile.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.pushinmail.mobile.R
import io.github.pushinmail.mobile.domain.AlertChannel

fun createAlertChannels(context: Context) {
    val strings = ContextCompat.getContextForLanguage(context)
    context.getSystemService(NotificationManager::class.java).createNotificationChannels(
        AlertChannel.entries.map { channel ->
            val (name, description) = labelsOf(channel)
            NotificationChannel(channel.id, strings.getString(name), importanceOf(channel)).apply {
                this.description = strings.getString(description)
                enableVibration(channel == AlertChannel.CRITICAL || channel == AlertChannel.URGENT)
                setShowBadge(channel != AlertChannel.BACKGROUND_SYNC)
                if (channel == AlertChannel.BACKGROUND_SYNC) lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
        }
    )
}

fun backgroundSyncNotification(context: Context): Notification {
    val strings = ContextCompat.getContextForLanguage(context)
    return NotificationCompat.Builder(context, AlertChannel.BACKGROUND_SYNC.id)
        .setSmallIcon(R.drawable.ic_sync_status)
        .setContentTitle(strings.getString(R.string.sync_notification_title))
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setVisibility(NotificationCompat.VISIBILITY_SECRET)
        .setBadgeIconType(NotificationCompat.BADGE_ICON_NONE)
        .setShowWhen(false)
        .setSilent(true)
        .setOnlyAlertOnce(true)
        .build()
}

private fun importanceOf(channel: AlertChannel): Int = when (channel) {
    AlertChannel.CRITICAL -> NotificationManager.IMPORTANCE_HIGH
    AlertChannel.URGENT -> NotificationManager.IMPORTANCE_DEFAULT
    AlertChannel.QUIET, AlertChannel.BACKGROUND_SYNC -> NotificationManager.IMPORTANCE_LOW
}

private fun labelsOf(channel: AlertChannel): Pair<Int, Int> = when (channel) {
    AlertChannel.CRITICAL -> R.string.channel_critical_name to R.string.channel_critical_description
    AlertChannel.URGENT -> R.string.channel_urgent_name to R.string.channel_urgent_description
    AlertChannel.QUIET -> R.string.channel_quiet_name to R.string.channel_quiet_description
    AlertChannel.BACKGROUND_SYNC -> R.string.channel_sync_name to R.string.channel_sync_description
}
