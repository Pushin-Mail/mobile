package io.github.pushinmail.mobile.notifications

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.pushinmail.mobile.MainActivity
import io.github.pushinmail.mobile.R
import io.github.pushinmail.mobile.domain.AlertChannel

const val SYNC_NOTIFICATION_ID = 3
private const val PAUSED_ID = 4

fun showPushPaused(context: Context) {
    val strings = ContextCompat.getContextForLanguage(context)
    val open = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val notification = NotificationCompat.Builder(context, AlertChannel.URGENT.id)
        .setSmallIcon(R.drawable.ic_alert)
        .setColor(context.getColor(R.color.brand))
        .setContentTitle(strings.getString(R.string.push_blocked_title))
        .setContentText(strings.getString(R.string.push_blocked_text))
        .setStyle(NotificationCompat.BigTextStyle().bigText(strings.getString(R.string.push_blocked_text)))
        .setContentIntent(open)
        .setAutoCancel(true)
        .setOnlyAlertOnce(true)
        .build()
    context.getSystemService(NotificationManager::class.java).notify(PAUSED_ID, notification)
}

fun clearPushPaused(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(PAUSED_ID)
