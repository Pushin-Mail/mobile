package io.github.pushinmail.mobile.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pushinmail.mobile.AppContainer
import io.github.pushinmail.mobile.R
import io.github.pushinmail.mobile.data.storage.AlertEntity
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.notifications.AlertKey
import io.github.pushinmail.mobile.notifications.MessageApp
import io.github.pushinmail.mobile.notifications.messageAppFor
import kotlinx.coroutines.flow.map

private class SavedAlert(val alert: AlertEntity?)

@Composable
fun AlertRoute(
    container: AppContainer,
    database: PushinMailDatabase,
    opened: AlertKey,
    sourceLabel: String?,
    actions: HomeActions
) {
    val savedFlow = remember(database, opened) {
        AlertRepository(database).observe(opened.sourceId, opened.alertId).map(::SavedAlert)
    }
    val saved by savedFlow.collectAsStateWithLifecycle(initialValue = null)
    var attempt by remember { mutableIntStateOf(0) }
    var loadFailed by remember(opened, attempt) { mutableStateOf(false) }
    LaunchedEffect(opened, attempt) { loadFailed = !container.loadFullText(opened) }

    BackHandler(onBack = actions.closeAlert)
    val title = stringResource(R.string.alert_screen_title)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .semantics { paneTitle = title }
            .testTag("alert_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(actions.closeAlert, Modifier.testTag("alert_back")) { Text(stringResource(R.string.alert_back)) }
        val current = saved
        when {
            current == null -> Status(R.string.home_loading, "alert_opening")
            current.alert == null -> Status(R.string.alert_gone, "alert_gone")
            else -> AlertText(current.alert, sourceLabel, loadFailed, actions) { attempt++ }
        }
    }
}

@Composable
private fun AlertText(
    alert: AlertEntity,
    sourceLabel: String?,
    loadFailed: Boolean,
    actions: HomeActions,
    onLoadAgain: () -> Unit
) {
    Text(
        text = alert.title.ifBlank { stringResource(R.string.alert_untitled) },
        modifier = Modifier.testTag("alert_title").semantics { heading() },
        style = MaterialTheme.typography.headlineSmall
    )
    AlertOrigin(alert, sourceLabel)
    if (alert.summary.isNotBlank()) {
        Text(
            text = stringResource(R.string.alert_summary_label),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall
        )
        Text(alert.summary, Modifier.testTag("alert_summary"))
    }
    val text = alert.bodyText ?: alert.preview
    if (text.isNotBlank()) Text(text, Modifier.testTag("alert_body"))
    when {
        alert.bodyText != null -> Unit
        alert.suppressionCode != null -> Status(R.string.alert_shortened, "alert_shortened")
        loadFailed -> {
            Status(R.string.alert_load_failed, "alert_load_failed")
            OutlinedButton(onLoadAgain, Modifier.testTag("alert_load_again")) {
                Text(stringResource(R.string.alert_load_again))
            }
        }
        else -> Status(R.string.alert_loading, "alert_loading")
    }
    OpenAppButton(alert, actions.openMessageApp)
}

@Composable
private fun AlertOrigin(alert: AlertEntity, sourceLabel: String?) {
    val sender = senderOf(alert)
    val time = DateUtils.formatDateTime(
        LocalContext.current,
        alert.receivedAt,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (sender.isNotBlank()) Text(sender, style = MaterialTheme.typography.labelLarge)
        if (alert.senderAddress.isNotBlank() && alert.senderAddress != sender) {
            Text(alert.senderAddress, style = MaterialTheme.typography.labelMedium)
        }
        sourceLabel?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
        Text(time, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun OpenAppButton(alert: AlertEntity, open: (AlertEntity) -> Boolean) {
    val context = LocalContext.current
    val app = remember(alert.provider, alert.sourceKind) { messageAppFor(context, alert.provider, alert.sourceKind) }
    var notOpened by rememberSaveable { mutableStateOf(false) }
    val isMail = app == MessageApp.MAIL
    if (isMail || app == MessageApp.CHAT) {
        Button({ notOpened = !open(alert) }, Modifier.fillMaxWidth().testTag("alert_open_app")) {
            Text(stringResource(if (isMail) R.string.alert_open_mail else R.string.alert_open_chat))
        }
    }
    if (notOpened || app == MessageApp.UNKNOWN_CHAT) {
        Status(if (isMail) R.string.alert_no_mail_app else R.string.alert_no_chat_app, "alert_no_app")
    }
}

@Composable
private fun Status(@StringRes message: Int, tag: String) {
    Text(stringResource(message), Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite })
}
