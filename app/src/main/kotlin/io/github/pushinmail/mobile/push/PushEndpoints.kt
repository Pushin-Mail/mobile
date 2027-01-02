package io.github.pushinmail.mobile.push

import android.util.Log
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.connectors.companion.CompanionClient
import io.github.pushinmail.mobile.connectors.companion.CompanionFailure
import io.github.pushinmail.mobile.connectors.companion.CompanionResult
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
    suspend fun needsSync(sourceId: String): Boolean = wanted(sourceId).let { it != null && it != registered(sourceId) }

    suspend fun needsSocket(sourceId: String): Boolean {
        val topic = read(sourceId, ServerSecret.TOPIC_URL) ?: return false
        val wanted = wanted(sourceId)
        return wanted == topic || registered(sourceId) != wanted
    }

    suspend fun sync(sourceId: String): SyncResult {
        val server = servers.find(sourceId)?.takeIf { it.status == ServerStatus.CONNECTED } ?: return SyncResult.UNCHANGED
        val endpoint = wanted(sourceId)?.takeIf { it != registered(sourceId) } ?: return SyncResult.UNCHANGED
        servers.deleteSecret(sourceId, ServerSecret.REGISTERED_ENDPOINT)
        val result = feed.call(server) { companion.replacePushEndpoint(it, endpoint) }
        return when (result) {
            is CompanionResult.Success -> {
                val isSaved = servers.savePushAddress(server, ServerSecret.REGISTERED_ENDPOINT, endpoint)
                if (isSaved) SyncResult.CHANGED else SyncResult.UNCHANGED
            }
            is CompanionResult.Failure -> {
                Log.w(LOG_TAG, "Could not update the push address: ${result.reason}")
                when {
                    result.reason != CompanionFailure.REJECTED -> SyncResult.TRY_LATER
                    endpoint != read(sourceId, ServerSecret.DISTRIBUTOR_ENDPOINT) -> SyncResult.REFUSED
                    else -> {
                        servers.deleteSecret(sourceId, ServerSecret.DISTRIBUTOR_ENDPOINT)
                        sync(sourceId)
                    }
                }
            }
        }
    }

    private suspend fun wanted(sourceId: String): String? =
        read(sourceId, ServerSecret.DISTRIBUTOR_ENDPOINT) ?: read(sourceId, ServerSecret.TOPIC_URL)

    private suspend fun registered(sourceId: String): String? = read(sourceId, ServerSecret.REGISTERED_ENDPOINT)

    private suspend fun read(sourceId: String, name: ServerSecret): String? = servers.readSecret(sourceId, name)?.revealText()
}
