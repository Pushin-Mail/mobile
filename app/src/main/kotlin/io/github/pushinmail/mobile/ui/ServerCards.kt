package io.github.pushinmail.mobile.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.pushinmail.mobile.R
import io.github.pushinmail.mobile.data.storage.PairedServerEntity
import io.github.pushinmail.mobile.data.storage.ServerStatus
import io.github.pushinmail.mobile.servers.FeedResult

enum class PushState(@get:StringRes val text: Int) {
    PUSH_APP(R.string.push_through_app),
    CONNECTED(R.string.push_connected),
    CONNECTING(R.string.push_connecting)
}

data class ServerCardState(
    val sourceId: String,
    val label: String,
    val needsPairing: Boolean,
    @param:StringRes val statusText: Int,
    val push: PushState
)

fun serverCardState(server: PairedServerEntity, label: String, lastResult: FeedResult?, push: PushState): ServerCardState {
    val needsPairing = server.status == ServerStatus.NEEDS_PAIRING
    return ServerCardState(
        sourceId = server.sourceId,
        label = label,
        needsPairing = needsPairing,
        statusText = when {
            needsPairing -> R.string.server_needs_pairing
            server.unauthorizedSince != null -> R.string.server_checking
            lastResult == FeedResult.UNAVAILABLE -> R.string.server_unavailable
            else -> R.string.server_connected
        },
        push = push
    )
}

@Composable
fun ServerCard(server: ServerCardState, actions: HomeActions) {
    var confirmingRemoval by remember(server.sourceId) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().testTag("server_card")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(server.label, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(server.statusText), Modifier.testTag("server_status"))
            if (!server.needsPairing) Text(stringResource(server.push.text), Modifier.testTag("server_push"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (server.needsPairing) {
                    Button(actions.connectServer, Modifier.testTag("server_pair_again")) {
                        Text(stringResource(R.string.server_pair_again))
                    }
                } else {
                    TextButton({ actions.refreshServer(server.sourceId) }, Modifier.testTag("server_refresh")) {
                        Text(stringResource(R.string.server_refresh))
                    }
                }
                TextButton({ confirmingRemoval = true }, Modifier.testTag("server_remove")) {
                    Text(stringResource(R.string.server_remove))
                }
            }
        }
    }
    if (confirmingRemoval) {
        RemovalDialog(
            label = server.label,
            onConfirm = {
                confirmingRemoval = false
                actions.removeServer(server.sourceId)
            },
            onCancel = { confirmingRemoval = false }
        )
    }
}

@Composable
private fun RemovalDialog(label: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.server_remove_title, label)) },
        text = { Text(stringResource(R.string.server_remove_text)) },
        confirmButton = {
            TextButton(onConfirm, Modifier.testTag("server_remove_confirm")) { Text(stringResource(R.string.server_remove)) }
        },
        dismissButton = {
            TextButton(onCancel, Modifier.testTag("server_remove_cancel")) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
