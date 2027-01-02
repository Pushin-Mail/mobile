package io.github.pushinmail.mobile

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import io.github.pushinmail.mobile.data.storage.AppSettings
import io.github.pushinmail.mobile.data.storage.SettingsRepository
import io.github.pushinmail.mobile.notifications.AlertKey
import io.github.pushinmail.mobile.notifications.alertKeyFrom
import io.github.pushinmail.mobile.notifications.createAlertChannels
import io.github.pushinmail.mobile.notifications.openMessageApp
import io.github.pushinmail.mobile.push.PushApp
import io.github.pushinmail.mobile.push.isBatteryRestricted
import io.github.pushinmail.mobile.push.openBatterySettings
import io.github.pushinmail.mobile.servers.PairingController
import io.github.pushinmail.mobile.ui.HomeActions
import io.github.pushinmail.mobile.ui.HomeRoute
import io.github.pushinmail.mobile.ui.PairingStep
import kotlinx.coroutines.launch

private const val OPENED_ALERT = "opened_alert"

class MainScreenState(private val saved: SavedStateHandle) : ViewModel() {
    private var opened by mutableStateOf(saved.get<ArrayList<String>>(OPENED_ALERT)?.let { (source, alert) -> AlertKey(source, alert) })
    var unlocked by mutableStateOf(false)
    var notificationsBlocked by mutableStateOf(false)
    var canLock by mutableStateOf(false)
    var pushApps by mutableStateOf(emptyList<PushApp>())
    var batteryRestricted by mutableStateOf(false)
    var pairing by mutableStateOf<PairingStep>(PairingStep.Closed)
    var openedAlert: AlertKey?
        get() = opened
        set(key) {
            opened = key
            saved[OPENED_ALERT] = key?.let { arrayListOf(it.sourceId, it.alertId) }
        }
}

class MainActivity : AppCompatActivity() {
    private val container by lazy { (application as PushinMailApplication).container }
    private val screen: MainScreenState by viewModels()
    private val pairing = PairingController(this, { container }, { screen })
    private val permissionRequest = registerForActivityResult(RequestPermission()) { granted ->
        when {
            granted -> refreshNotifications()
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) -> openNotificationSettings()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        createAlertChannels(this)
        if (savedInstanceState == null) screen.openedAlert = alertKeyFrom(intent)
        setContent { HomeRoute(container, screen, homeActions(), pairing.actions) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        alertKeyFrom(intent)?.let { screen.openedAlert = it }
    }

    override fun onStart() {
        super.onStart()
        container.scope.launch { container.refreshServersOnOpen() }
        container.push.restore()
    }

    override fun onResume() {
        super.onResume()
        screen.canLock = canAuthenticate(this)
        screen.pushApps = container.push.installedApps()
        screen.batteryRestricted = isBatteryRestricted(this)
        refreshNotifications()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) screen.unlocked = false
    }

    private fun homeActions() = HomeActions(
        turnOnNotifications = ::turnOnNotifications,
        unlock = { authenticate(this) { screen.unlocked = true } },
        setLock = { enabled -> authenticate(this) { saveLock(enabled) } },
        hideFromRecents = ::setSecure,
        dismissKeystoreWarning = { updateSettings { it.copy(softwareKeystoreWarningSeen = true) } },
        retryStorage = { container.scope.launch { container.resumeWork() } },
        connectServer = pairing::start,
        refreshServer = { sourceId -> container.scope.launch { container.refreshServer(sourceId) } },
        removeServer = { sourceId -> container.scope.launch { container.unpair(sourceId) } },
        choosePushApp = { choice -> updateSettings { it.copy(pushDistributor = choice) } },
        allowBackground = { openBatterySettings(this) },
        openAlert = { screen.openedAlert = it },
        closeAlert = { screen.openedAlert = null },
        openMessageApp = { openMessageApp(this, it.provider, it.sourceKind) },
        eraseStorage = { container.scope.launch { container.eraseUnreadableData() } },
        sendTestAlerts = testAlerts?.let { send ->
            {
                container.scope.launch { container.open()?.let { send(applicationContext, it, container.delivery(it)) } }
            }
        }
    )

    private fun saveLock(enabled: Boolean) {
        screen.unlocked = true
        updateSettings { it.copy(uiLockEnabled = enabled) }
    }

    private fun updateSettings(change: (AppSettings) -> AppSettings) {
        container.scope.launch { container.open()?.let { SettingsRepository(it).update(change) } }
    }

    private fun setSecure(secure: Boolean) {
        if (secure) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun refreshNotifications() {
        val blocked = container.notifier.isBlocked()
        val wasBlocked = screen.notificationsBlocked
        screen.notificationsBlocked = blocked
        if (wasBlocked && !blocked) lifecycleScope.launch { container.resumeWork() }
    }

    private fun turnOnNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
    }

    private fun openNotificationSettings() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        )
    }
}
