package io.github.pushinmail.mobile

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.data.secrets.KeyProtection
import io.github.pushinmail.mobile.data.storage.AlertRecord
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.SettingsRepository
import io.github.pushinmail.mobile.data.storage.SourceRepository
import io.github.pushinmail.mobile.data.storage.TRIAGE_PLACEHOLDER
import io.github.pushinmail.mobile.notifications.AlertKey
import io.github.pushinmail.mobile.ui.HomeActions
import io.github.pushinmail.mobile.ui.HomeRoute
import io.github.pushinmail.mobile.ui.PairingActions
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class AlertScreenTest {
    @get:Rule(order = 0)
    val host = object : ExternalResource() {
        override fun before() {
            val name = ComponentName(testContext(), ComponentActivity::class.java)
            shadowOf(testContext().packageManager).addActivityIfNotPresent(name)
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val core = FakeCoreServer()
    private val vault = MemoryVault()
    private val savedState = SavedStateHandle()
    private var screen = MainScreenState(savedState)
    private var appOpens = false
    private lateinit var database: PushinMailDatabase
    private lateinit var container: AppContainer

    @Before
    fun open() = runBlocking {
        database = inMemoryDatabase()
        database.addTestSources()
        container = AppContainer(
            context = testContext(),
            vault = vault,
            keyProtection = { KeyProtection.HARDWARE },
            openDatabase = { database },
            deleteDatabase = {},
            now = { TEST_NOW },
            newHttpClient = core::http
        )
        container.open()
        Unit
    }

    @After
    fun close() = database.close()

    private val actions = HomeActions(
        turnOnNotifications = {},
        unlock = {},
        setLock = {},
        hideFromRecents = {},
        dismissKeystoreWarning = {},
        retryStorage = {},
        eraseStorage = {},
        connectServer = {},
        refreshServer = {},
        removeServer = {},
        choosePushApp = {},
        allowBackground = {},
        openAlert = { screen.openedAlert = it },
        closeAlert = { screen.openedAlert = null },
        openMessageApp = { appOpens },
        sendTestAlerts = null
    )
    private val pairing = PairingActions({}, {}, {}, {}, {}, {})

    private fun save(vararg alerts: AlertRecord) = runBlocking {
        alerts.forEach { AlertRepository(database).recordDelivered(it, 4000) }
    }

    private fun saveMany() = save(*Array(40) { testAlert("$it", "t$it").copy(receivedAt = TEST_NOW - it) })

    private fun show() = compose.setContent { HomeRoute(container, screen, actions, pairing) }

    private fun waitFor(tag: String) = compose.waitUntil(WAIT_MS) {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun openFromList(title: String) {
        waitFor("home_list")
        compose.onNodeWithTag("home_list").performScrollToNode(hasText(title))
        compose.onNodeWithText(title).performClick()
        waitFor("alert_title")
    }

    private fun visibleAlerts() = compose.onAllNodesWithTag("home_alert").fetchSemanticsNodes().map {
        it.config[SemanticsProperties.Text].first().text to it.positionInRoot.y
    }

    @Test
    fun `a tap shows the full text and back returns to the same place in the same order`() {
        saveMany()
        save(testAlert("long", "long").copy(receivedAt = TEST_NOW - 20, bodyText = "word ".repeat(300) + "end"))
        show()
        waitFor("home_list")
        compose.onNodeWithTag("home_list").performScrollToNode(hasText("Title long"))
        val before = visibleAlerts()
        assertTrue(before.size > 1 && before.any { it.first == "Title long" })
        openFromList("Title long")
        compose.onNodeWithTag("alert_body").assertTextEquals("word ".repeat(300) + "end")
        assertEquals(0, compose.onAllNodesWithTag("home_list").fetchSemanticsNodes().size)

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor("home_list")
        assertEquals(before, visibleAlerts())
    }

    @Test
    fun `locking keeps the alert hidden and the place in the list`() {
        saveMany()
        runBlocking { SettingsRepository(database).update { it.copy(uiLockEnabled = true) } }
        screen.canLock = true
        screen.unlocked = true
        show()
        openFromList("Title 30")
        screen.unlocked = false
        waitFor("lock_screen")
        assertEquals(0, compose.onAllNodesWithTag("alert_screen").fetchSemanticsNodes().size)
        screen.unlocked = true
        waitFor("alert_title")
        compose.onNodeWithTag("alert_back").performClick()
        waitFor("home_list")
        compose.onNodeWithText("Title 30").assertIsDisplayed()
    }

    @Test
    fun `a recreated screen keeps the opened alert and the place in the list`() {
        saveMany()
        val recreation = StateRestorationTester(compose)
        recreation.setContent { HomeRoute(container, screen, actions, pairing) }
        openFromList("Title 30")
        screen = MainScreenState(savedState)
        recreation.emulateSavedInstanceStateRestore()
        waitFor("alert_title")
        compose.onNodeWithTag("alert_title").assertTextEquals("Title 30")
        compose.onNodeWithTag("alert_back").performClick()
        waitFor("home_list")
        compose.onNodeWithText("Title 30").assertIsDisplayed()
        assertNull(MainScreenState(savedState).openedAlert)
    }

    @Test
    fun `a list recreated while visible keeps its place`() {
        saveMany()
        val recreation = StateRestorationTester(compose)
        recreation.setContent { HomeRoute(container, screen, actions, pairing) }
        waitFor("home_list")
        compose.onNodeWithTag("home_list").performScrollToNode(hasText("Title 30"))
        recreation.emulateSavedInstanceStateRestore()
        waitFor("home_list")
        compose.onNodeWithText("Title 30").assertIsDisplayed()
    }

    @Test
    fun `text that did not load explains itself and can be loaded again`() {
        val source = runBlocking { PairedServers(database, vault) { TEST_NOW }.connectForPush() }
        val waiting = testAlert("al_1", source = source).copy(
            title = "", bodyText = "", sourceKind = "", triageSource = TRIAGE_PLACEHOLDER, bodyIsPartial = true
        )
        save(waiting)
        core.queuedStatuses += 500
        screen.openedAlert = AlertKey(source, "al_1")
        show()
        waitFor("alert_load_failed")
        assertEquals(0, compose.onAllNodesWithTag("alert_open_app").fetchSemanticsNodes().size)

        core.history += FakeCoreServer.Entry("al_1", TEST_NOW, "Synthetic body")
        compose.onNodeWithTag("alert_load_again").performClick()
        waitFor("alert_body")
        compose.onNodeWithTag("alert_title").assertTextEquals("Title al_1")
        compose.onNodeWithTag("alert_body").assertTextEquals("Synthetic body")
        assertEquals(0, compose.onAllNodesWithTag("alert_load_failed").fetchSemanticsNodes().size)
    }

    @Test
    fun `a muted alert shows its saved start without asking the server`() {
        val source = runBlocking { PairedServers(database, vault) { TEST_NOW }.connectForPush() }
        runBlocking { AlertRepository(database).recordSuppressed(testAlert("al_1", source = source), "device_thread_muted") }
        screen.openedAlert = AlertKey(source, "al_1")
        show()
        waitFor("alert_shortened")
        compose.onNodeWithTag("alert_body").assertTextEquals("Body al_1")
        runBlocking { container.loadFullText(AlertKey(source, "al_1")) }
        assertEquals(0, core.requests.size)
    }

    @Test
    fun `an alert whose server is removed while open says so and can be left`() {
        save(testAlert("a", source = "server"))
        screen.openedAlert = AlertKey("server", "a")
        show()
        waitFor("alert_title")
        runBlocking { SourceRepository(database, vault).remove("server") }
        waitFor("alert_gone")
        compose.onNodeWithTag("alert_back").performClick()
        waitFor("home_empty")
    }

    @Test
    fun `a missing mail app is explained and another tap tries again`() {
        save(testAlert("a"))
        screen.openedAlert = AlertKey("phone", "a")
        show()
        waitFor("alert_open_app")
        compose.onNodeWithTag("alert_open_app").performScrollTo().performClick()
        waitFor("alert_no_app")
        assertEquals(AlertKey("phone", "a"), screen.openedAlert)
        appOpens = true
        compose.onNodeWithTag("alert_open_app").performClick()
        compose.waitUntil(WAIT_MS) { compose.onAllNodes(hasTestTag("alert_no_app")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `a chat without a known app shows an explanation instead of a button`() {
        save(testAlert("a", source = "server").copy(provider = "core", sourceKind = "chat"))
        screen.openedAlert = AlertKey("server", "a")
        show()
        waitFor("alert_no_app")
        assertEquals(0, compose.onAllNodesWithTag("alert_open_app").fetchSemanticsNodes().size)
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
