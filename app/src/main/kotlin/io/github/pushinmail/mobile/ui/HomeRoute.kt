package io.github.pushinmail.mobile.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pushinmail.mobile.AppContainer
import io.github.pushinmail.mobile.MainScreenState
import io.github.pushinmail.mobile.R
import io.github.pushinmail.mobile.StorageState
import io.github.pushinmail.mobile.data.storage.AlertEntity
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.AppSettings
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.ServerStatus
import io.github.pushinmail.mobile.data.storage.SettingsRepository
import io.github.pushinmail.mobile.notifications.AlertKey

class HomeActions(
    val turnOnNotifications: () -> Unit,
    val unlock: () -> Unit,
    val setLock: (Boolean) -> Unit,
    val hideFromRecents: (Boolean) -> Unit,
    val dismissKeystoreWarning: () -> Unit,
    val retryStorage: () -> Unit,
    val eraseStorage: () -> Unit,
    val connectServer: () -> Unit,
    val refreshServer: (String) -> Unit,
    val removeServer: (String) -> Unit,
    val choosePushApp: (String) -> Unit,
    val allowBackground: () -> Unit,
    val openAlert: (AlertKey) -> Unit,
    val closeAlert: () -> Unit,
    val openMessageApp: (AlertEntity) -> Boolean,
    val sendTestAlerts: (() -> Unit)?
)

@Composable
fun HomeRoute(container: AppContainer, screen: MainScreenState, actions: HomeActions, pairing: PairingActions) {
    val storage by container.storage.collectAsStateWithLifecycle()
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Scaffold(modifier = Modifier.semantics { testTagsAsResourceId = true }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (val state = storage) {
                    StorageState.Opening -> CenteredMessage(R.string.home_loading, "home_loading")
                    is StorageState.Failed -> StorageProblem(state.failure?.needsReconnect == true, actions)
                    is StorageState.Ready -> ReadyHome(container, state.database, screen, actions, pairing)
                }
            }
        }
    }
}

@Composable
private fun ReadyHome(
    container: AppContainer,
    database: PushinMailDatabase,
    screen: MainScreenState,
    actions: HomeActions,
    pairing: PairingActions
) {
    val listState = rememberLazyListState()
    val settingsFlow = remember(database) { SettingsRepository(database).observe() }
    val settings by settingsFlow.collectAsStateWithLifecycle(initialValue = null)
    val current = settings ?: return CenteredMessage(R.string.home_loading, "home_loading")
    val hidden = current.uiLockEnabled || screen.pairing == PairingStep.Scanning
    LaunchedEffect(hidden) { actions.hideFromRecents(hidden) }
    if (current.uiLockEnabled && screen.canLock && !screen.unlocked) {
        LaunchedEffect(Unit) { actions.unlock() }
        LockedScreen(actions.unlock)
    } else if (screen.pairing != PairingStep.Closed) {
        PairingScreen(screen.pairing, pairing)
    } else {
        UnlockedHome(container, database, screen, current, actions, listState)
    }
}

@Composable
private fun UnlockedHome(
    container: AppContainer,
    database: PushinMailDatabase,
    screen: MainScreenState,
    settings: AppSettings,
    actions: HomeActions,
    listState: LazyListState
) {
    val alertsFlow = remember(database) { AlertRepository(database).observeDelivered() }
    val alerts by alertsFlow.collectAsStateWithLifecycle(initialValue = null)
    val softwareKeystore by produceState<Boolean?>(null, container) { value = container.hasSoftwareKeystore() }
    val sourcesFlow = remember(database) { database.sources().observeAll() }
    val sources by sourcesFlow.collectAsStateWithLifecycle(initialValue = null)
    val serversFlow = remember(database) { container.servers(database).observeAll() }
    val servers by serversFlow.collectAsStateWithLifecycle(initialValue = null)
    val feedResults by container.feedResults.collectAsStateWithLifecycle()
    val socketServers by container.push.listener.connected.collectAsStateWithLifecycle()
    val distributedServers by container.push.servedByDistributor.collectAsStateWithLifecycle()
    val labels = sources.orEmpty().associate { it.id to it.label }
    screen.openedAlert?.let { opened ->
        key(opened) { AlertRoute(container, database, opened, labels[opened.sourceId], actions) }
        return
    }
    val savedAlerts = alerts
    val savedServers = servers
    val keystoreIsSoftware = softwareKeystore
    if (savedAlerts == null || savedServers == null || sources == null || keystoreIsSoftware == null) {
        return CenteredMessage(R.string.home_loading, "home_loading")
    }
    HomeScreen(
        state = HomeUiState(
            alerts = savedAlerts,
            sourceLabels = labels,
            servers = savedServers.map {
                val push = when (it.sourceId) {
                    in distributedServers -> PushState.PUSH_APP
                    in socketServers -> PushState.CONNECTED
                    else -> PushState.CONNECTING
                }
                serverCardState(it, labels[it.sourceId].orEmpty(), feedResults[it.sourceId], push)
            },
            pushApps = screen.pushApps,
            selectedPushApp = settings.pushDistributor,
            batteryRestricted = screen.batteryRestricted &&
                savedServers.any { it.status == ServerStatus.CONNECTED && it.sourceId !in distributedServers },
            notificationsBlocked = screen.notificationsBlocked,
            showKeystoreWarning = keystoreIsSoftware && !settings.softwareKeystoreWarningSeen,
            lockEnabled = settings.uiLockEnabled,
            canLock = screen.canLock
        ),
        actions = actions,
        listState = listState
    )
}
