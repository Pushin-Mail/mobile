package io.github.pushinmail.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.pushinmail.mobile.R
import io.github.pushinmail.mobile.connectors.companion.PairingCode
import io.github.pushinmail.mobile.connectors.companion.PairingCodeProblem
import io.github.pushinmail.mobile.servers.PairingFailure

sealed interface PairingStep {
    data object Closed : PairingStep
    data class Start(@param:StringRes val problem: Int? = null) : PairingStep
    data object Scanning : PairingStep
    data class Confirm(val code: PairingCode) : PairingStep
    data class Connecting(val serverHost: String, val waiting: Boolean) : PairingStep
    data class Done(val serverHost: String) : PairingStep
}

class PairingActions(
    val scan: () -> Unit,
    val paste: () -> Unit,
    val readCode: (String) -> Unit,
    val cameraUnavailable: () -> Unit,
    val connect: (PairingCode) -> Unit,
    val close: () -> Unit
)

@Composable
fun PairingScreen(step: PairingStep, actions: PairingActions) {
    BackHandler(enabled = step !is PairingStep.Connecting, onBack = actions.close)
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp).testTag("pairing_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        when (step) {
            PairingStep.Closed -> Unit
            is PairingStep.Start -> StartStep(step.problem, actions)
            PairingStep.Scanning -> ScanStep(actions)
            is PairingStep.Confirm -> ConfirmStep(step.code, actions)
            is PairingStep.Connecting -> ConnectingStep(step)
            is PairingStep.Done -> DoneStep(step.serverHost, actions)
        }
    }
}

@Composable
private fun StartStep(@StringRes problem: Int?, actions: PairingActions) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.pairing_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.pairing_text))
        if (problem != null) {
            Text(
                text = stringResource(problem),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("pairing_problem").semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        Button(actions.scan, Modifier.fillMaxWidth().testTag("pairing_scan")) {
            Text(stringResource(R.string.pairing_scan))
        }
        OutlinedButton(actions.paste, Modifier.fillMaxWidth().testTag("pairing_paste")) {
            Text(stringResource(R.string.pairing_paste))
        }
        TextButton(actions.close, Modifier.testTag("pairing_cancel")) { Text(stringResource(R.string.action_cancel)) }
    }
}

@Composable
private fun ColumnScope.ScanStep(actions: PairingActions) {
    Text(stringResource(R.string.pairing_scan_hint))
    QrScanner(Modifier.fillMaxWidth().weight(1f), actions.readCode, actions.cameraUnavailable)
    TextButton(actions.close, Modifier.testTag("pairing_cancel")) { Text(stringResource(R.string.action_cancel)) }
}

@Composable
private fun ConfirmStep(code: PairingCode, actions: PairingActions) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.pairing_confirm_title), style = MaterialTheme.typography.headlineSmall)
        Text(code.serverHost, Modifier.testTag("pairing_server"), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.pairing_confirm_text))
        Text(stringResource(R.string.pairing_confirm_push, code.pushServer.host), Modifier.testTag("pairing_push_server"))
        Button({ actions.connect(code) }, Modifier.fillMaxWidth().testTag("pairing_connect")) {
            Text(stringResource(R.string.pairing_connect))
        }
        TextButton(actions.close, Modifier.testTag("pairing_cancel")) { Text(stringResource(R.string.action_cancel)) }
    }
}

@Composable
private fun ConnectingStep(step: PairingStep.Connecting) {
    CircularProgressIndicator()
    Text(
        text = if (step.waiting) {
            stringResource(R.string.pairing_waiting, step.serverHost)
        } else {
            stringResource(R.string.pairing_connecting, step.serverHost)
        },
        modifier = Modifier.testTag("pairing_progress").semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@Composable
private fun DoneStep(serverHost: String, actions: PairingActions) {
    Text(stringResource(R.string.pairing_done_title, serverHost), style = MaterialTheme.typography.headlineSmall)
    Text(stringResource(R.string.pairing_done_text))
    Button(actions.close, Modifier.fillMaxWidth().testTag("pairing_done")) { Text(stringResource(R.string.action_done)) }
}

@StringRes
fun messageFor(problem: PairingCodeProblem): Int = when (problem) {
    PairingCodeProblem.NOT_A_PAIRING_CODE -> R.string.pairing_problem_not_code
    PairingCodeProblem.WRONG_TYPE -> R.string.pairing_problem_type
    PairingCodeProblem.UNSUPPORTED_VERSION -> R.string.pairing_problem_version
    PairingCodeProblem.INSECURE_SERVER -> R.string.pairing_problem_https
    PairingCodeProblem.INVALID_SERVER,
    PairingCodeProblem.INVALID_CREDENTIALS,
    PairingCodeProblem.INVALID_PUSH_SERVER -> R.string.pairing_problem_damaged
}

@StringRes
fun messageFor(failure: PairingFailure): Int = when (failure) {
    PairingFailure.ALREADY_PAIRED -> R.string.pairing_failed_already
    PairingFailure.CODE_REFUSED -> R.string.pairing_failed_refused
    PairingFailure.SERVER_UNSUPPORTED -> R.string.pairing_failed_unsupported
    PairingFailure.SERVER_NOT_READY -> R.string.pairing_failed_not_ready
    PairingFailure.NOT_REACHED -> R.string.pairing_failed_not_reached
    PairingFailure.REPLY_LOST -> R.string.pairing_failed_reply_lost
    PairingFailure.NOT_SAVED -> R.string.pairing_failed_not_saved
}
