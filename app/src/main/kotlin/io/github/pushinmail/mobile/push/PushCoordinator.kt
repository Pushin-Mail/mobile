package io.github.pushinmail.mobile.push

import android.util.Log
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.connectors.PushTransport
import io.github.pushinmail.mobile.connectors.companion.isHttpsAddress
import io.github.pushinmail.mobile.data.storage.AppSettings
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.data.storage.ServerStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface DistributorTransport : PushTransport {
    fun installed(): List<String>

    fun use(distributor: String?): Boolean

    fun drop(sourceId: String)
}

class PushParts(val servers: PairedServers, val endpoints: PushEndpoints, val distributorChoice: suspend () -> String?)

class PushCoordinator(
    private val open: suspend () -> PushParts?,
    private val distributor: DistributorTransport,
    private val socket: PushTransport,
    private val scheduleSync: (String) -> Unit
) {
    private val changes = Mutex()
    private val distributed = MutableStateFlow<Set<String>>(emptySet())
    val servedByDistributor: StateFlow<Set<String>> = distributed.asStateFlow()

    suspend fun reconcile() = changes.withLock {
        val parts = open() ?: return@withLock
        val all = parts.servers.all()
        val connected = all.filter { it.status == ServerStatus.CONNECTED }.map { it.sourceId }.toSet()
        val chosen = chooseDistributor(parts.distributorChoice(), distributor.installed())
        val hasChanged = distributor.use(chosen)
        all.map { it.sourceId }.filter { chosen == null || hasChanged || it !in connected }
            .forEach { parts.servers.deleteSecret(it, ServerSecret.DISTRIBUTOR_ENDPOINT) }
        distributor.serve(if (chosen == null) emptySet() else connected)
        apply(parts)
    }

    suspend fun afterSync(sourceId: String, result: SyncResult) = changes.withLock {
        val hasFailed = result == SyncResult.TRY_LATER || result == SyncResult.REFUSED
        open()?.let { apply(it, alreadyTried = sourceId.takeIf { hasFailed }) }
    }

    suspend fun onEndpoint(sourceId: String, endpoint: String) = changes.withLock {
        val parts = open() ?: return@withLock
        val server = parts.servers.find(sourceId)
        when {
            server?.status != ServerStatus.CONNECTED -> distributor.drop(sourceId)
            !isHttpsAddress(endpoint) -> Log.w(LOG_TAG, "The push app's address does not use HTTPS")
            parts.servers.savePushAddress(server, ServerSecret.DISTRIBUTOR_ENDPOINT, endpoint) -> apply(parts)
        }
    }

    suspend fun onDistributorLost(sourceId: String) = changes.withLock {
        val parts = open() ?: return@withLock
        parts.servers.deleteSecret(sourceId, ServerSecret.DISTRIBUTOR_ENDPOINT)
        apply(parts)
    }

    suspend fun forget(sourceId: String) = changes.withLock { distributor.drop(sourceId) }

    private suspend fun apply(parts: PushParts, alreadyTried: String? = null) {
        val connected = parts.servers.all().filter { it.status == ServerStatus.CONNECTED }.map { it.sourceId }
        connected.filter { it != alreadyTried && parts.endpoints.needsSync(it) }.forEach(scheduleSync)
        val (onSocket, onDistributor) = connected.partition { parts.endpoints.needsSocket(it) }
        distributed.value = onDistributor.toSet()
        socket.serve(onSocket.toSet())
    }
}

internal fun chooseDistributor(preference: String?, installed: List<String>): String? = when (preference) {
    null -> installed.singleOrNull()
    AppSettings.BUILT_IN_PUSH -> null
    else -> preference.takeIf { it in installed }
}
