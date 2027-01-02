package io.github.pushinmail.mobile.servers

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import io.github.pushinmail.mobile.AppContainer
import io.github.pushinmail.mobile.MainScreenState
import io.github.pushinmail.mobile.R
import io.github.pushinmail.mobile.connectors.companion.PairingCode
import io.github.pushinmail.mobile.connectors.companion.PairingCodeResult
import io.github.pushinmail.mobile.connectors.companion.parsePairingCode
import io.github.pushinmail.mobile.ui.PairingActions
import io.github.pushinmail.mobile.ui.PairingStep
import io.github.pushinmail.mobile.ui.messageFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PairingController(
    private val activity: AppCompatActivity,
    private val container: () -> AppContainer,
    private val screen: () -> MainScreenState
) {
    private val cameraRequest = activity.registerForActivityResult(RequestPermission()) { granted ->
        screen().pairing = if (granted) PairingStep.Scanning else PairingStep.Start(R.string.pairing_problem_camera)
    }

    val actions = PairingActions(
        scan = ::scan,
        paste = ::paste,
        readCode = { text -> if (screen().pairing == PairingStep.Scanning) readCode(text) },
        cameraUnavailable = {
            if (screen().pairing == PairingStep.Scanning) screen().pairing = PairingStep.Start(R.string.pairing_problem_camera)
        },
        connect = ::connect,
        close = { screen().pairing = PairingStep.Closed }
    )

    fun start() {
        screen().pairing = PairingStep.Start()
    }

    private fun scan() {
        val granted = ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA)
        if (granted == PackageManager.PERMISSION_GRANTED) {
            screen().pairing = PairingStep.Scanning
        } else {
            cameraRequest.launch(Manifest.permission.CAMERA)
        }
    }

    private fun paste() {
        val clip = activity.getSystemService(ClipboardManager::class.java).primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
        if (text.isBlank()) {
            screen().pairing = PairingStep.Start(R.string.pairing_problem_clipboard)
        } else {
            readCode(text)
            if (screen().pairing is PairingStep.Confirm) clearClipboard()
        }
    }

    private fun readCode(text: String) {
        screen().pairing = when (val result = parsePairingCode(text)) {
            is PairingCodeResult.Valid -> PairingStep.Confirm(result.code)
            is PairingCodeResult.Invalid -> PairingStep.Start(messageFor(result.problem))
        }
    }

    private fun clearClipboard() {
        val clipboard = activity.getSystemService(ClipboardManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            clipboard.clearPrimaryClip()
        } else {
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }

    private fun connect(code: PairingCode) {
        val target = container()
        val state = screen()
        if (state.pairing !is PairingStep.Confirm) return
        state.pairing = PairingStep.Connecting(code.serverHost, waiting = false)
        target.scope.launch(Dispatchers.Main) {
            val outcome = target.open()?.let { database ->
                target.pairing(database).pair(code, deviceName()) {
                    state.pairing = PairingStep.Connecting(code.serverHost, waiting = true)
                }
            } ?: PairingOutcome.Failed(PairingFailure.NOT_SAVED)
            when (outcome) {
                is PairingOutcome.Paired -> {
                    state.pairing = PairingStep.Done(code.serverHost)
                    target.refreshServer(outcome.sourceId)
                }
                is PairingOutcome.Failed -> state.pairing = PairingStep.Start(messageFor(outcome.reason))
            }
        }
    }

    private fun deviceName(): String {
        val brand = Build.MANUFACTURER.replaceFirstChar(Char::titlecase)
        return if (Build.MODEL.startsWith(brand, ignoreCase = true)) Build.MODEL else "$brand ${Build.MODEL}"
    }
}
