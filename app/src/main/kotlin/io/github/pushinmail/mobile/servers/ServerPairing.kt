package io.github.pushinmail.mobile.servers

import android.util.Log
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.connectors.companion.CompanionClient
import io.github.pushinmail.mobile.connectors.companion.CompanionFailure
import io.github.pushinmail.mobile.connectors.companion.CompanionResult
import io.github.pushinmail.mobile.connectors.companion.PairingCode
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.secrets.describeSafely
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.PairingSlot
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
        var slot: PairingSlot? = null
        try {
            val topicUrl = code.pushServer.newTopicUrl()
            slot = servers.reserve(code.serverUrl, code.deviceId, code.serverHost)
            servers.saveSecret(slot.sourceId, ServerSecret.E2EE_KEY, SecretValue(code.e2eeKey))
            servers.saveSecret(slot.sourceId, ServerSecret.TOPIC_URL, SecretValue.ofText(topicUrl))
            finish(slot, topicUrl, claim(code, topicUrl, deviceName, onWaiting))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(LOG_TAG, "Could not save a pairing: ${describeSafely(error)}")
            slot?.let { discard(it) }
            PairingOutcome.Failed(PairingFailure.NOT_SAVED)
        }
    }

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

    private suspend fun finish(slot: PairingSlot, topicUrl: String, claimed: CompanionResult<String>): PairingOutcome =
        when (claimed) {
            is CompanionResult.Success -> {
                servers.saveSecret(slot.sourceId, ServerSecret.API_TOKEN, SecretValue.ofText(claimed.value))
                servers.saveSecret(slot.sourceId, ServerSecret.REGISTERED_ENDPOINT, SecretValue.ofText(topicUrl))
                check(servers.connect(slot)) { "The pairing was removed while it was being saved" }
                PairingOutcome.Paired(slot.sourceId)
            }
            is CompanionResult.Failure -> {
                Log.w(LOG_TAG, "Pairing failed: ${claimed.reason}")
                discard(slot)
                PairingOutcome.Failed(failureFor(claimed.reason))
            }
        }

    private suspend fun discard(slot: PairingSlot) {
        if (!slot.isNew) return
        try {
            servers.remove(slot.sourceId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(LOG_TAG, "Could not clear an unfinished pairing: ${describeSafely(error)}")
        }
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
