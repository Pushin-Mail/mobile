package io.github.pushinmail.mobile

import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.SettingsRepository
import io.github.pushinmail.mobile.domain.AlertChannel
import io.github.pushinmail.mobile.domain.Conversation
import io.github.pushinmail.mobile.domain.MessageEnvelope
import io.github.pushinmail.mobile.domain.PriorityMapping
import io.github.pushinmail.mobile.domain.SenderIdentity
import io.github.pushinmail.mobile.domain.evaluatePreRules
import io.github.pushinmail.mobile.notifications.AlertDelivery
import io.github.pushinmail.mobile.notifications.AlertNotifier
import io.github.pushinmail.mobile.notifications.AlertPoster
import io.github.pushinmail.mobile.notifications.DeliveryResult
import io.github.pushinmail.mobile.notifications.applyAlertAction
import io.github.pushinmail.mobile.notifications.createAlertChannels
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog

@RunWith(AndroidJUnit4::class)
class AlertDeliveryTest {
    private val context = testContext()
    private val system = context.getSystemService(NotificationManager::class.java)
    private val notifier = AlertNotifier(context)
    private lateinit var database: PushinMailDatabase
    private var now = TEST_NOW

    @Before
    fun open() = runTest {
        createAlertChannels(context)
        database = inMemoryDatabase()
        database.addTestSources()
    }

    @After
    fun close() = database.close()

    private fun delivery(poster: AlertPoster = notifier) = AlertDelivery(database, poster) { now }

    private fun active(summaries: Boolean = false) = system.activeNotifications.filter {
        (it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) == summaries
    }

    private fun titles() = active().map { it.notification.extras.getCharSequence("android.title").toString() }.toSet()

    private suspend fun tapAction(index: Int, title: String): Boolean {
        val posted = active().single { it.notification.extras.getCharSequence("android.title").toString() == title }
        val intent = shadowOf(posted.notification.actions[index].actionIntent).savedIntent
        return applyAlertAction(intent, database, notifier::dismiss) { now }
    }

    @Test
    fun `one thread updates in place and threads and sources stay separate`() = runTest {
        listOf(
            testAlert("first"),
            testAlert("second"),
            testAlert("other", thread = "thread-2"),
            testAlert("remote", source = "server")
        ).forEach { assertEquals(DeliveryResult.Notified, delivery().deliver(it)) }

        assertEquals(setOf("Title second", "Title other", "Title remote"), titles())
        assertEquals(3, active().map { it.notification.group }.toSet().size)
        assertEquals(0, active(summaries = true).size)
    }

    @Test
    fun `a group gets a summary that leaves with its last alert`() = runTest {
        delivery().deliver(testAlert("a", collapse = "a"))
        delivery().deliver(testAlert("b", collapse = "b"))
        val summary = active(summaries = true).single()
        assertEquals("2 alerts", summary.notification.extras.getCharSequence("android.title").toString())
        assertEquals(active().map { it.notification.group }.toSet(), setOf(summary.notification.group))

        listOf("a", "b").forEach { id ->
            assertEquals(1, active(summaries = true).size)
            notifier.dismiss(checkNotNull(AlertRepository(database).find("phone", id)))
        }
        assertEquals(0, system.activeNotifications.size)
    }

    @Test
    fun `only new alerts can make a sound, never a group summary`() = runTest {
        listOf("a", "b").forEach { delivery().deliver(testAlert(it, collapse = it).copy(priority = 1)) }
        assertEquals(List(2) { Notification.GROUP_ALERT_CHILDREN }, active().map { it.notification.groupAlertBehavior })
        assertEquals(Notification.GROUP_ALERT_CHILDREN, active(summaries = true).single().notification.groupAlertBehavior)
    }

    @Test
    fun `the same alert notifies once`() = runTest {
        assertEquals(DeliveryResult.Notified, delivery().deliver(testAlert("a")))
        system.cancelAll()
        assertEquals(DeliveryResult.AlreadyHandled, delivery().deliver(testAlert("a")))
        delivery().deliverPending()
        assertEquals(0, system.activeNotifications.size)
    }

    @Test
    fun `mapping decides the channel and never the sync channel`() = runTest {
        val cases = mapOf(
            testAlert("critical", "t1").copy(priority = 3) to AlertChannel.CRITICAL,
            testAlert("urgent", "t2") to AlertChannel.URGENT,
            testAlert("normal", "t5").copy(priority = 1) to AlertChannel.URGENT,
            testAlert("low", "t6").copy(priority = 0) to AlertChannel.QUIET,
            testAlert("calm", "t7").copy(priority = 1, isUrgent = false) to AlertChannel.QUIET,
            testAlert("quiet", "t3").copy(isUrgent = false) to AlertChannel.QUIET
        )
        cases.forEach { (alert, channel) ->
            delivery().deliver(alert)
            assertEquals(channel.id, active().single { it.tag.endsWith(alert.collapseId) }.notification.channelId)
        }
        val before = system.notificationChannels.map { it.id }.toSet()
        SettingsRepository(database).update {
            it.copy(customPriorityMapping = PriorityMapping(urgentByPriority = listOf(AlertChannel.BACKGROUND_SYNC)))
        }
        delivery().deliver(testAlert("odd", "t4"))
        assertEquals(AlertChannel.QUIET.id, active().single { it.tag.endsWith("t4") }.notification.channelId)
        assertEquals(before, system.notificationChannels.map { it.id }.toSet())
    }

    @Test
    fun `blocked notifications stay saved and appear once allowed`() = runTest {
        shadowOf(system).setNotificationsEnabled(false)
        assertTrue(notifier.isBlocked())
        assertEquals(DeliveryResult.Blocked, delivery().deliver(testAlert("a")))
        assertNull(AlertRepository(database).find("phone", "a")?.notifiedAt)

        shadowOf(system).setNotificationsEnabled(true)
        delivery().deliverPending()
        delivery().deliverPending()
        assertEquals(setOf("Title a"), titles())
    }

    @Test
    fun `catching up shows only the newest alert of a thread`() = runTest {
        shadowOf(system).setNotificationsEnabled(false)
        listOf("z-first", "a-second").forEach { delivery().deliver(testAlert(it)) }
        shadowOf(system).setNotificationsEnabled(true)
        val posted = mutableListOf<String>()
        val recording = AlertPoster { alert, channel ->
            posted += alert.alertId
            notifier.post(alert, channel)
        }
        repeat(2) { delivery(recording).deliverPending() }
        assertEquals(listOf("a-second"), posted)
    }

    @Test
    fun `alerts blocked for more than a day stay in the app`() = runTest {
        shadowOf(system).setNotificationsEnabled(false)
        delivery().deliver(testAlert("a"))
        shadowOf(system).setNotificationsEnabled(true)
        now += 24L * 60 * 60 * 1000 + 1
        delivery().deliverPending()
        assertEquals(0, system.activeNotifications.size)
    }

    @Test
    fun `a posting failure keeps its error, hides secrets and can be retried`() = runTest {
        val original = IllegalStateException("token=synthetic-secret-value")
        val result = delivery { _, _ -> throw original }.deliver(testAlert("a"))

        assertSame(original, (result as DeliveryResult.Failed).error)
        val logged = ShadowLog.getLogsForTag(LOG_TAG).map { it.msg }
        assertTrue(logged.any { it.contains("IllegalStateException") })
        assertFalse(logged.any { it.contains("synthetic-secret-value") })
        assertEquals(DeliveryResult.Notified, delivery().deliver(testAlert("a")))
    }

    @Test
    fun `cancellation is not reported as a posting failure`() = runTest {
        val failure = runCatching { delivery { _, _ -> throw CancellationException("stop") }.deliver(testAlert("a")) }
        assertTrue(failure.exceptionOrNull() is CancellationException)
    }

    @Test
    fun `not urgent on a phone account changes the next rule verdict`() = runTest {
        delivery().deliver(testAlert("a"))
        assertTrue(tapAction(0, "Title a"))
        assertEquals(0, system.activeNotifications.size)
        assertEquals(false, verdict("another-thread")?.isUrgent)
    }

    @Test
    fun `mute thread on a phone account changes the next rule verdict for that thread`() = runTest {
        delivery().deliver(testAlert("a"))
        assertTrue(tapAction(1, "Title a"))
        assertEquals(false, verdict("thread-1")?.isUrgent)
        assertNull(verdict("another-thread"))
    }

    @Test
    fun `actions on a server alert silence later alerts on this phone only`() = runTest {
        delivery().deliver(testAlert("a", source = "server"))
        assertTrue(tapAction(1, "Title a"))
        assertEquals(DeliveryResult.Suppressed("device_thread_muted"), delivery().deliver(testAlert("b", source = "server")))
        assertEquals(DeliveryResult.Notified, delivery().deliver(testAlert("c", "thread-2", source = "server")))
        assertTrue(tapAction(0, "Title c"))
        assertEquals(
            DeliveryResult.Suppressed("device_sender_muted"),
            delivery().deliver(testAlert("d", "thread-3", source = "server"))
        )
        assertNull(AlertRepository(database).find("server", "d")?.bodyText)
        assertNull(verdict("thread-1"))
    }

    private suspend fun verdict(thread: String) = evaluatePreRules(
        MessageEnvelope(
            conversation = Conversation(thread, "email"),
            sender = SenderIdentity(displayName = "Ann", address = "ann@example.com")
        ),
        SettingsRepository(database).load().triage.rules
    )
}
