package io.github.pushinmail.mobile.push

import android.util.Log
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.connectors.companion.CompanionClient
import io.github.pushinmail.mobile.connectors.companion.CompanionFailure
import io.github.pushinmail.mobile.connectors.companion.CompanionResult
import io.github.pushinmail.mobile.connectors.companion.PushConnection
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.data.storage.ServerStatus
import io.github.pushinmail.mobile.servers.ServerFeed

enum class SyncResult { UNCHANGED, CHANGED, TRY_LATER, REFUSED }

class PushEndpoints(
    private val servers: PairedServers,
    private val feed: ServerFeed,
    private val companion: CompanionClient
) {
    suspend fun needsSync(sourceId: String): Boolean = unconfirmed(sourceId) != null

    suspend fun needsSocket(sourceId: String): Boolean {
        val topic = read(sourceId, ServerSecret.TOPIC_URL) ?: return false
        val wanted = wanted(sourceId)?.address
        return wanted == topic || registered(sourceId) != wanted
    }

    suspend fun sync(sourceId: String): SyncResult {
        val server = servers.find(sourceId)?.takeIf { it.status == ServerStatus.CONNECTED } ?: return SyncResult.UNCHANGED
        val (address, connection) = unconfirmed(sourceId) ?: return SyncResult.UNCHANGED
        val isNewAddress = address != registered(sourceId)
        if (isNewAddress) servers.deleteSecret(sourceId, ServerSecret.REGISTERED_ENDPOINT)
        val result = feed.call(server) { companion.replacePushEndpoint(it, address, connection) }
        return when (result) {
            is CompanionResult.Success -> {
                val isSaved = servers.savePushState(server, ServerSecret.REPORTED_CONNECTION, connection.code) &&
                    servers.savePushState(server, ServerSecret.REGISTERED_ENDPOINT, address)
                if (isSaved && isNewAddress) SyncResult.CHANGED else SyncResult.UNCHANGED
            }
            is CompanionResult.Failure -> {
                Log.w(LOG_TAG, "Could not update the push address: ${result.reason}")
                when {
                    result.reason != CompanionFailure.REJECTED -> SyncResult.TRY_LATER
                    connection == PushConnection.BUILT_IN -> SyncResult.REFUSED
                    else -> {
                        if (wanted(sourceId)?.address == address) servers.deleteSecret(sourceId, ServerSecret.DISTRIBUTOR_ENDPOINT)
                        sync(sourceId)
                    }
                }
            }
        }
    }

    private data class Registration(val address: String, val connection: PushConnection)

    private suspend fun wanted(sourceId: String): Registration? =
        read(sourceId, ServerSecret.DISTRIBUTOR_ENDPOINT)?.let { Registration(it, PushConnection.UNIFIED_PUSH) }
            ?: read(sourceId, ServerSecret.TOPIC_URL)?.let { Registration(it, PushConnection.BUILT_IN) }

    private suspend fun unconfirmed(sourceId: String): Registration? = wanted(sourceId)?.takeIf {
        it.address != registered(sourceId) || it.connection.code != read(sourceId, ServerSecret.REPORTED_CONNECTION)
    }

    private suspend fun registered(sourceId: String): String? = read(sourceId, ServerSecret.REGISTERED_ENDPOINT)

    private suspend fun read(sourceId: String, name: ServerSecret): String? = servers.readSecret(sourceId, name)?.revealText()
}
