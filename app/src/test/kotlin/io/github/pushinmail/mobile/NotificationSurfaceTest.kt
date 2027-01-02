package io.github.pushinmail.mobile

import android.app.Notification
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.domain.AlertChannel
import io.github.pushinmail.mobile.notifications.AlertHandoffActivity
import io.github.pushinmail.mobile.notifications.AlertKey
import io.github.pushinmail.mobile.notifications.AlertNotifier
import io.github.pushinmail.mobile.notifications.HandoffRequest
import io.github.pushinmail.mobile.notifications.MessageApp
import io.github.pushinmail.mobile.notifications.NotificationPlacement
import io.github.pushinmail.mobile.notifications.alertKeyFrom
import io.github.pushinmail.mobile.notifications.backgroundSyncNotification
import io.github.pushinmail.mobile.notifications.createAlertChannels
import io.github.pushinmail.mobile.notifications.messageAppFor
import io.github.pushinmail.mobile.notifications.openMessage
import io.github.pushinmail.mobile.notifications.openMessageApp
import io.github.pushinmail.mobile.data.storage.AlertRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class NotificationSurfaceTest {
    private val context = testContext()
    private val system = context.getSystemService(NotificationManager::class.java)

    @Test
    fun `first launch creates all four channels`() {
        createAlertChannels(context)
        createAlertChannels(context)
        assertEquals(
            mapOf(
                "critical_alert" to NotificationManager.IMPORTANCE_HIGH,
                "urgent_alert" to NotificationManager.IMPORTANCE_DEFAULT,
                "quiet_alert" to NotificationManager.IMPORTANCE_LOW,
                "background_sync" to NotificationManager.IMPORTANCE_LOW
            ),
            system.notificationChannels.associate { it.id to it.importance }
        )
        assertEquals(
            setOf("critical_alert", "urgent_alert"),
            system.notificationChannels.filter { it.shouldVibrate() }.map { it.id }.toSet()
        )
        assertEquals(Notification.VISIBILITY_SECRET, system.getNotificationChannel("background_sync").lockscreenVisibility)
        assertEquals(listOf("background_sync"), system.notificationChannels.filterNot { it.canShowBadge() }.map { it.id })
    }

    @Test
    @Config(qualifiers = "en-rXA")
    fun `channel names follow the app language`() {
        createAlertChannels(context)
        val expected = context.getString(R.string.channel_critical_name)
        assertEquals(expected, system.getNotificationChannel("critical_alert").name.toString())
    }

    @Test
    fun `background sync never badges or borrows the alert glyph`() {
        val notification = backgroundSyncNotification(context)
        assertEquals(AlertChannel.BACKGROUND_SYNC.id, notification.channelId)
        assertEquals(R.drawable.ic_sync_status, notification.smallIcon.resId)
        assertNotEquals(R.drawable.ic_alert, notification.smallIcon.resId)
        assertEquals(Notification.BADGE_ICON_NONE, notification.badgeIconType)
        assertEquals(0, notification.number)
    }

    @Test
    fun `alert intents are explicit, immutable and unique, and the lock screen hides content`() = runTest {
        createAlertChannels(context)
        val database = inMemoryDatabase().also { it.addTestSources() }
        val alerts = AlertRepository(database)
        listOf("a", "b").forEach { alerts.recordDelivered(testAlert(it, thread = it), 2000) }
        listOf("a", "b").forEach { AlertNotifier(context).post(checkNotNull(alerts.find("phone", it)), AlertChannel.URGENT) }
        database.close()

        val posted = system.activeNotifications.map { it.notification }
        val intents = posted.flatMap { notification -> notification.actions.map { it.actionIntent } + notification.contentIntent }
        assertEquals(6, intents.toSet().size)
        intents.forEach { pending ->
            assertTrue(pending.isImmutable)
            assertEquals(context.packageName, shadowOf(pending).savedIntent.component?.packageName)
        }
        posted.forEach { notification ->
            assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
            assertFalse(notification.publicVersion.extras.toString().contains("Title"))
            assertEquals(R.drawable.ic_alert, notification.smallIcon.resId)
        }
    }

    @Test
    fun `a tap opens the provider's app when it is installed`() {
        install("com.google.android.gm", Intent.CATEGORY_LAUNCHER)
        openMessage(context, request("gmail", "email"))
        assertEquals("com.google.android.gm", nextStarted().component?.packageName)
    }

    @Test
    fun `a mail alert falls back to any mail app`() {
        openMessage(context, request("posteo", "email"))
        assertTrue(nextStarted().selector?.hasCategory(Intent.CATEGORY_APP_EMAIL) == true)
    }

    @Test
    fun `with no app to open the alert lands in pushin mail`() {
        val onlyOwnApp = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                if (intent.component?.packageName != packageName) throw ActivityNotFoundException("none")
                super.startActivity(intent)
            }
        }
        listOf(onlyOwnApp to request("gmail", "email"), context to request("matrix", "chat")).forEach { (from, request) ->
            openMessage(from, request)
            val started = nextStarted()
            assertEquals(ComponentName(context, MainActivity::class.java), started.component)
            assertEquals(AlertKey("phone", "a"), alertKeyFrom(started))
        }
    }

    @Test
    fun `an alert offers only an app that can be opened and never returns to itself`() {
        assertEquals(MessageApp.MAIL, messageAppFor(context, "core", "email"))
        assertEquals(MessageApp.UNKNOWN_CHAT, messageAppFor(context, "core", "chat"))
        assertEquals(MessageApp.NONE, messageAppFor(context, "core", "notification"))
        assertEquals(MessageApp.NONE, messageAppFor(context, "core", ""))
        val noApps = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) = throw ActivityNotFoundException("none")
        }
        assertFalse(openMessageApp(noApps, "gmail", "email"))

        install("im.vector.app", Intent.CATEGORY_LAUNCHER)
        assertEquals(MessageApp.CHAT, messageAppFor(context, "matrix", "chat"))
        assertTrue(openMessageApp(context, "matrix", "chat"))
        assertEquals("im.vector.app", nextStarted().component?.packageName)
    }

    @Test
    fun `a handoff without an alert closes quietly`() {
        val activity = Robolectric.buildActivity(AlertHandoffActivity::class.java).create().get()
        assertTrue(activity.isFinishing)
        assertEquals(null, shadowOf(activity).nextStartedActivity)
    }

    private fun request(provider: String, kind: String) =
        HandoffRequest(AlertKey("phone", "a"), provider, kind, NotificationPlacement("tag", "group"))

    private fun nextStarted(): Intent = shadowOf(context as android.app.Application).nextStartedActivity

    private fun install(name: String, category: String) {
        val component = ComponentName(name, "$name.Main")
        shadowOf(context.packageManager).apply {
            installPackage(PackageInfo().apply { packageName = name })
            addOrUpdateActivity(ActivityInfo().apply { packageName = name; this.name = component.className })
            addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(category) })
        }
    }
}
