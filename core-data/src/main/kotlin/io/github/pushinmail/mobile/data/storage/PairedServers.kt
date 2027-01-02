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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class ServerSecret(val code: String) {
    API_TOKEN("api-token"),
    E2EE_KEY("e2ee-key"),
    TOPIC_URL("topic-url"),
    REGISTERED_ENDPOINT("registered-endpoint"),
    REPORTED_CONNECTION("reported-connection"),
    DISTRIBUTOR_ENDPOINT("distributor-endpoint")
}

class NewPairing(
    val serverUrl: String,
    val deviceId: String,
    val label: String,
    val secrets: Map<ServerSecret, SecretValue>
)

class PairedServers(
    private val database: PushinMailDatabase,
    private val vault: SecretVault,
    private val now: () -> Long
) {
    private val servers = database.pairedServers()

    fun observeAll(): Flow<List<PairedServerEntity>> = servers.observeAll()

    suspend fun all(): List<PairedServerEntity> = servers.all()

    suspend fun find(sourceId: String): PairedServerEntity? = servers.find(sourceId)

    suspend fun checkSecretsCanBeSaved() = withContext(Dispatchers.IO) {
        vault.save(storageCheck, SecretValue.ofText("check"))
        vault.delete(storageCheck)
    }

    suspend fun connect(pairing: NewPairing): String = changes.withLock {
        val reused = servers.all().firstOrNull {
            it.serverUrl == pairing.serverUrl && it.status == ServerStatus.NEEDS_PAIRING
        }
        val sourceId = reused?.sourceId ?: addSource(pairing)
        try {
            deleteSecret(sourceId, ServerSecret.DISTRIBUTOR_ENDPOINT)
            pairing.secrets.forEach { (name, value) -> saveSecret(sourceId, name, value) }
            database.withTransaction {
                database.sources().deleteCursors(sourceId)
                servers.save(PairedServerEntity(sourceId, pairing.serverUrl, pairing.deviceId, ServerStatus.CONNECTED))
            }
        } catch (error: Exception) {
            if (reused == null) withContext(NonCancellable) { SourceRepository(database, vault).remove(sourceId) }
            throw error
        }
        sourceId
    }

    private suspend fun addSource(pairing: NewPairing): String = database.withTransaction {
        val sourceId = UUID.randomUUID().toString()
        database.sources().save(
            SourceEntity(sourceId, SourceKind.PAIRED_SERVER, CORE_PROVIDER, uniqueLabel(pairing.label), now())
        )
        servers.save(PairedServerEntity(sourceId, pairing.serverUrl, pairing.deviceId, ServerStatus.NEEDS_PAIRING))
        sourceId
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

    suspend fun <T> whilePaired(server: PairedServerEntity, work: suspend () -> T): T? = changes.withLock {
        val current = servers.find(server.sourceId)
        if (current?.deviceId == server.deviceId && current.status == ServerStatus.CONNECTED) work() else null
    }

    suspend fun savePushState(server: PairedServerEntity, name: ServerSecret, value: String): Boolean =
        whilePaired(server) { saveSecret(server.sourceId, name, SecretValue.ofText(value)) } != null

    suspend fun deleteSecret(sourceId: String, name: ServerSecret) =
        withContext(Dispatchers.IO) { vault.delete(SecretScope(sourceId, name.code)) }

    suspend fun readSecret(sourceId: String, name: ServerSecret): SecretValue? = withContext(Dispatchers.IO) {
        when (val read = vault.read(SecretScope(sourceId, name.code))) {
            is SecretRead.Found -> read.value
            SecretRead.Missing -> null
            is SecretRead.Lost ->
                if (read.failure == SecretFailure.KEYSTORE_UNAVAILABLE) throw SecretVaultException(read.failure) else null
        }
    }

    suspend fun remove(sourceId: String) = changes.withLock { SourceRepository(database, vault).remove(sourceId) }

    private suspend fun uniqueLabel(label: String): String {
        val taken = database.sources().labels().toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) label else "$label ($it)" }.first { it !in taken }
    }

    companion object {
        private val changes = Mutex()
        private val storageCheck = SecretScope("pairing", "storage-check")
        const val STALE_TOKEN_WINDOW_MS = 90_000L
        const val CORE_PROVIDER = "core"
    }
}
