package io.github.pushinmail.mobile.ui

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.pushinmail.mobile.R
import io.github.pushinmail.mobile.data.storage.AlertEntity
import io.github.pushinmail.mobile.data.storage.isPlaceholder
import io.github.pushinmail.mobile.push.PushApp
import io.github.pushinmail.mobile.notifications.AlertKey
import io.github.pushinmail.mobile.testAlertsLabel

data class HomeUiState(
    val alerts: List<AlertEntity>?,
    val opened: AlertEntity?,
    val sourceLabels: Map<String, String>,
    val servers: List<ServerCardState>,
    val pushApps: List<PushApp>,
    val selectedPushApp: String?,
    val batteryRestricted: Boolean,
    val notificationsBlocked: Boolean,
    val showKeystoreWarning: Boolean,
    val lockEnabled: Boolean,
    val canLock: Boolean
)

@Composable
fun HomeScreen(state: HomeUiState, actions: HomeActions) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("home_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.notificationsBlocked) {
            item { NoticeCard(blockedNotice, "home_blocked", actions.turnOnNotifications) }
        }
        if (state.showKeystoreWarning) {
            item { NoticeCard(keystoreNotice, "home_keystore", actions.dismissKeystoreWarning) }
        }
        if (state.batteryRestricted) {
            item { NoticeCard(batteryNotice, "home_battery", actions.allowBackground) }
        }
        state.opened?.let { alert -> item { AlertCard(alert, state.sourceLabels[alert.sourceId], actions, opened = true) } }
        items(state.servers, key = { "server:${it.sourceId}" }) { ServerCard(it, actions) }
        item {
            OutlinedButton(actions.connectServer, Modifier.fillMaxWidth().testTag("home_connect_server")) {
                Text(stringResource(R.string.home_connect_server))
            }
        }
        if (state.servers.isNotEmpty() && state.pushApps.isNotEmpty()) {
            item { PushAppPicker(state.pushApps, state.selectedPushApp, actions.choosePushApp) }
        }
        item { LockToggle(state.lockEnabled, state.canLock, actions.setLock) }
        actions.sendTestAlerts?.let { send ->
            item {
                OutlinedButton(send, Modifier.fillMaxWidth().testTag("home_test_alerts")) {
                    Text(stringResource(testAlertsLabel))
                }
            }
        }
        if (state.alerts?.isEmpty() == true) {
            item { Text(stringResource(R.string.home_empty), Modifier.testTag("home_empty")) }
        }
        items(
            items = state.alerts.orEmpty().filterNot { it.sourceId == state.opened?.sourceId && it.alertId == state.opened.alertId },
            key = { "${it.sourceId.length}:${it.sourceId}:${it.alertId}" }
        ) { AlertCard(it, state.sourceLabels[it.sourceId], actions, opened = false) }
    }
}

@Composable
private fun AlertCard(alert: AlertEntity, sourceLabel: String?, actions: HomeActions, opened: Boolean) {
    val colors = if (opened) {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    } else {
        CardDefaults.cardColors()
    }
    Card(
        onClick = { actions.openAlert(AlertKey(alert.sourceId, alert.alertId)) },
        modifier = Modifier.fillMaxWidth().testTag(if (opened) "home_opened_alert" else "home_alert"),
        colors = colors
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = alert.title.ifBlank { stringResource(R.string.alert_untitled) },
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = alert.senderName.ifBlank { alert.senderAddress.ifBlank { alert.senderHandle } },
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                text = if (alert.isPlaceholder) {
                    stringResource(R.string.alert_waiting)
                } else {
                    alert.summary.ifBlank { alert.bodyText ?: alert.preview }
                },
                maxLines = if (opened) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis
            )
            if (opened && alert.summary.isNotBlank()) Text(alert.bodyText ?: alert.preview, Modifier.testTag("home_opened_body"))
            sourceLabel?.let {
                Text(it, Modifier.testTag("home_alert_source"), style = MaterialTheme.typography.labelSmall)
            }
            Text(
                text = DateUtils.getRelativeTimeSpanString(alert.receivedAt).toString(),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun LockToggle(enabled: Boolean, canLock: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = enabled, enabled = canLock, role = Role.Switch, onValueChange = onChange)
            .testTag("home_lock"),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.home_lock_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(if (canLock) R.string.home_lock_text else R.string.home_lock_unavailable))
        }
        Switch(checked = enabled, onCheckedChange = null, enabled = canLock)
    }
}

private class Notice(@get:StringRes val heading: Int, @get:StringRes val text: Int, @get:StringRes val action: Int)

private val blockedNotice =
    Notice(R.string.home_blocked_title, R.string.home_blocked_text, R.string.home_blocked_action)
private val keystoreNotice =
    Notice(R.string.home_keystore_title, R.string.home_keystore_text, R.string.home_keystore_action)
private val batteryNotice =
    Notice(R.string.home_battery_title, R.string.home_battery_text, R.string.home_battery_action)
private val lostNotice = Notice(R.string.storage_lost_title, R.string.storage_lost_text, R.string.storage_lost_action)
private val failedNotice =
    Notice(R.string.storage_failed_title, R.string.storage_failed_text, R.string.storage_failed_action)

@Composable
private fun NoticeCard(notice: Notice, tag: String, onAction: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(notice.heading), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(notice.text))
            Button(onAction, Modifier.testTag("${tag}_action")) { Text(stringResource(notice.action)) }
        }
    }
}

@Composable
fun StorageProblem(dataIsLost: Boolean, actions: HomeActions) {
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        if (dataIsLost) {
            NoticeCard(lostNotice, "storage_lost", actions.eraseStorage)
        } else {
            NoticeCard(failedNotice, "storage_failed", actions.retryStorage)
        }
    }
}

@Composable
fun LockedScreen(onUnlock: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp).testTag("lock_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Button(onUnlock, Modifier.testTag("lock_unlock")) { Text(stringResource(R.string.lock_action)) }
    }
}

@Composable
fun CenteredMessage(@StringRes message: Int, tag: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(stringResource(message), Modifier.testTag(tag))
    }
}
