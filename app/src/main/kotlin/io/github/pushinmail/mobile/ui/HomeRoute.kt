package io.github.pushinmail.mobile.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import io.github.pushinmail.mobile.data.storage.SettingsRepository

class HomeActions(
    val turnOnNotifications: () -> Unit,
    val unlock: () -> Unit,
    val setLock: (Boolean) -> Unit,
    val hideFromRecents: (Boolean) -> Unit,
    val dismissKeystoreWarning: () -> Unit,
    val retryStorage: () -> Unit,
    val eraseStorage: () -> Unit,
    val sendTestAlerts: (() -> Unit)?
)

@Composable
fun HomeRoute(container: AppContainer, screen: MainScreenState, actions: HomeActions) {
    val storage by container.storage.collectAsStateWithLifecycle()
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Scaffold(modifier = Modifier.semantics { testTagsAsResourceId = true }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (val state = storage) {
                    StorageState.Opening -> CenteredMessage(R.string.home_loading, "home_loading")
                    is StorageState.Failed -> StorageProblem(state.failure?.needsReconnect == true, actions)
                    is StorageState.Ready -> ReadyHome(container, state.database, screen, actions)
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
    actions: HomeActions
) {
    val settingsFlow = remember(database) { SettingsRepository(database).observe() }
    val settings by settingsFlow.collectAsStateWithLifecycle(initialValue = null)
    val current = settings ?: return CenteredMessage(R.string.home_loading, "home_loading")
    LaunchedEffect(current.uiLockEnabled) { actions.hideFromRecents(current.uiLockEnabled) }
    if (current.uiLockEnabled && screen.canLock && !screen.unlocked) {
        LaunchedEffect(Unit) { actions.unlock() }
        LockedScreen(actions.unlock)
    } else {
        UnlockedHome(container, database, screen, current, actions)
    }
}

@Composable
private fun UnlockedHome(
    container: AppContainer,
    database: PushinMailDatabase,
    screen: MainScreenState,
    settings: AppSettings,
    actions: HomeActions
) {
    val alertsFlow = remember(database) { AlertRepository(database).observeDelivered() }
    val alerts by alertsFlow.collectAsStateWithLifecycle(initialValue = null)
    val softwareKeystore by produceState(false, container) { value = container.hasSoftwareKeystore() }
    val openedKey = screen.openedAlert
    val opened by produceState<AlertEntity?>(null, openedKey, database) {
        value = openedKey?.let { AlertRepository(database).find(it.sourceId, it.alertId) }
    }
    HomeScreen(
        state = HomeUiState(
            alerts = alerts,
            opened = opened,
            notificationsBlocked = screen.notificationsBlocked,
            showKeystoreWarning = softwareKeystore && !settings.softwareKeystoreWarningSeen,
            lockEnabled = settings.uiLockEnabled,
            canLock = screen.canLock
        ),
        actions = actions
    )
}
