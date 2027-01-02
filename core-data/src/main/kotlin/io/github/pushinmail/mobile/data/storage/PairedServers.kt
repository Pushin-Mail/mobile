package io.github.pushinmail.mobile.data.storage

import androidx.room.withTransaction
import io.github.pushinmail.mobile.data.secrets.SecretFailure
import io.github.pushinmail.mobile.data.secrets.SecretRead
import io.github.pushinmail.mobile.data.secrets.SecretScope
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.secrets.SecretVault
import io.github.pushinmail.mobile.data.secrets.SecretVaultException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

enum class ServerSecret(val code: String) {
    API_TOKEN("api-token"),
    E2EE_KEY("e2ee-key"),
    TOPIC_URL("topic-url"),
    REGISTERED_ENDPOINT("registered-endpoint")
}

data class PairingSlot(val sourceId: String, val isNew: Boolean)

class PairedServers(
    private val database: PushinMailDatabase,
    private val vault: SecretVault,
    private val now: () -> Long
) {
    private val servers = database.pairedServers()

    fun observeAll(): Flow<List<PairedServerEntity>> = servers.observeAll()

    suspend fun all(): List<PairedServerEntity> = servers.all()

    suspend fun find(sourceId: String): PairedServerEntity? = servers.find(sourceId)

    suspend fun reserve(serverUrl: String, deviceId: String, label: String): PairingSlot = database.withTransaction {
        val reusable = servers.all().firstOrNull { it.serverUrl == serverUrl && it.status == ServerStatus.NEEDS_PAIRING }
        val sourceId = reusable?.sourceId ?: UUID.randomUUID().toString()
        if (reusable == null) {
            database.sources().save(SourceEntity(sourceId, SourceKind.PAIRED_SERVER, CORE_PROVIDER, uniqueLabel(label), now()))
        }
        servers.save(PairedServerEntity(sourceId, serverUrl, deviceId, ServerStatus.NEEDS_PAIRING))
        PairingSlot(sourceId, isNew = reusable == null)
    }

    suspend fun connect(slot: PairingSlot): Boolean = database.withTransaction {
        val server = servers.find(slot.sourceId) ?: return@withTransaction false
        database.sources().deleteCursors(slot.sourceId)
        servers.save(server.copy(status = ServerStatus.CONNECTED, unauthorizedSince = null))
        true
    }

    suspend fun recordAuthorized(server: PairedServerEntity) {
        if (server.unauthorizedSince != null) servers.setUnauthorizedSince(server.sourceId, server.deviceId, null)
    }

    suspend fun recordUnauthorized(server: PairedServerEntity): Boolean = database.withTransaction {
        val current = servers.find(server.sourceId)
        if (current?.deviceId != server.deviceId || current.status != ServerStatus.CONNECTED) return@withTransaction false
        val waited = current.unauthorizedSince?.let { now() - it }
        if (waited == null || waited < 0) {
            servers.setUnauthorizedSince(server.sourceId, server.deviceId, now())
            return@withTransaction false
        }
        waited >= STALE_TOKEN_WINDOW_MS && servers.markNeedsPairing(server.sourceId, server.deviceId) > 0
    }

    suspend fun saveSecret(sourceId: String, name: ServerSecret, value: SecretValue) =
        withContext(Dispatchers.IO) { vault.save(SecretScope(sourceId, name.code), value) }

    suspend fun readSecret(sourceId: String, name: ServerSecret): SecretValue? = withContext(Dispatchers.IO) {
        when (val read = vault.read(SecretScope(sourceId, name.code))) {
            is SecretRead.Found -> read.value
            SecretRead.Missing -> null
            is SecretRead.Lost ->
                if (read.failure == SecretFailure.KEYSTORE_UNAVAILABLE) throw SecretVaultException(read.failure) else null
        }
    }

    suspend fun remove(sourceId: String) = SourceRepository(database, vault).remove(sourceId)

    private suspend fun uniqueLabel(label: String): String {
        val taken = database.sources().labels().toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) label else "$label ($it)" }.first { it !in taken }
    }

    companion object {
        const val STALE_TOKEN_WINDOW_MS = 90_000L
        const val CORE_PROVIDER = "core"
    }
}
