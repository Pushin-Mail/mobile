package io.github.pushinmail.mobile.servers

import android.util.Log
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.connectors.companion.CompanionClient
import io.github.pushinmail.mobile.connectors.companion.CompanionFailure
import io.github.pushinmail.mobile.connectors.companion.CompanionResult
import io.github.pushinmail.mobile.connectors.companion.PairingCode
import io.github.pushinmail.mobile.connectors.companion.PushConnection
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.secrets.describeSafely
import io.github.pushinmail.mobile.data.storage.NewPairing
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.ServerSecret
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class PairingFailure {
    ALREADY_PAIRED,
    CODE_REFUSED,
    SERVER_UNSUPPORTED,
    SERVER_NOT_READY,
    NOT_REACHED,
    REPLY_LOST,
    NOT_SAVED
}

sealed interface PairingOutcome {
    data class Paired(val sourceId: String) : PairingOutcome
    data class Failed(val reason: PairingFailure) : PairingOutcome
}

class ServerPairing(
    private val servers: PairedServers,
    private val companion: CompanionClient,
    private val calls: Mutex
) {
    suspend fun pair(code: PairingCode, deviceName: String, onWaiting: () -> Unit = {}): PairingOutcome = calls.withLock {
        if (servers.all().any { it.deviceId == code.deviceId }) return PairingOutcome.Failed(PairingFailure.ALREADY_PAIRED)
        try {
            servers.checkSecretsCanBeSaved()
            val topicUrl = code.pushServer.newTopicUrl()
            when (val claimed = claim(code, topicUrl, deviceName, onWaiting)) {
                is CompanionResult.Success -> PairingOutcome.Paired(servers.connect(newPairing(code, topicUrl, claimed.value)))
                is CompanionResult.Failure -> {
                    Log.w(LOG_TAG, "Pairing failed: ${claimed.reason}")
                    PairingOutcome.Failed(failureFor(claimed.reason))
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(LOG_TAG, "Could not save a pairing: ${describeSafely(error)}")
            PairingOutcome.Failed(PairingFailure.NOT_SAVED)
        }
    }

    private fun newPairing(code: PairingCode, topicUrl: String, apiToken: String) = NewPairing(
        serverUrl = code.serverUrl,
        deviceId = code.deviceId,
        label = code.serverHost,
        secrets = mapOf(
            ServerSecret.E2EE_KEY to SecretValue(code.e2eeKey),
            ServerSecret.TOPIC_URL to SecretValue.ofText(topicUrl),
            ServerSecret.API_TOKEN to SecretValue.ofText(apiToken),
            ServerSecret.REGISTERED_ENDPOINT to SecretValue.ofText(topicUrl),
            ServerSecret.REPORTED_CONNECTION to SecretValue.ofText(PushConnection.BUILT_IN.code)
        )
    )

    private suspend fun claim(
        code: PairingCode,
        topicUrl: String,
        deviceName: String,
        onWaiting: () -> Unit
    ): CompanionResult<String> {
        var result = companion.claimPairing(code, topicUrl, deviceName)
        for (wait in refusedRetryDelays) {
            if (result != CompanionResult.Failure(CompanionFailure.UNAUTHORIZED)) break
            onWaiting()
            delay(wait)
            result = companion.claimPairing(code, topicUrl, deviceName)
        }
        return result
    }

    private fun failureFor(reason: CompanionFailure): PairingFailure = when (reason) {
        CompanionFailure.UNAUTHORIZED -> PairingFailure.CODE_REFUSED
        CompanionFailure.NOT_FOUND, CompanionFailure.REJECTED -> PairingFailure.SERVER_UNSUPPORTED
        CompanionFailure.SERVER_NOT_READY -> PairingFailure.SERVER_NOT_READY
        CompanionFailure.NOT_REACHED -> PairingFailure.NOT_REACHED
        CompanionFailure.SERVER_ERROR, CompanionFailure.INVALID_REPLY, CompanionFailure.CONNECTION_LOST ->
            PairingFailure.REPLY_LOST
    }

    private companion object {
        val refusedRetryDelays = listOf(5_000L, 10_000L, 20_000L, 30_000L)
    }
}
