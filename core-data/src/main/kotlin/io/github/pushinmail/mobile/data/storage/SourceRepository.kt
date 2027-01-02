package io.github.pushinmail.mobile.data.storage

import io.github.pushinmail.mobile.data.secrets.SecretVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class SourceRepository(private val database: PushinMailDatabase, private val vault: SecretVault) {
    private val sources = database.sources()

    suspend fun save(source: SourceEntity) = sources.save(source)

    suspend fun find(id: String): SourceEntity? = sources.find(id)

    fun observeAll(): Flow<List<SourceEntity>> = sources.observeAll()

    suspend fun saveCursor(sourceId: String, stream: String, position: String, at: Long) =
        sources.saveCursor(SyncCursorEntity(sourceId, stream, position, at))

    suspend fun cursor(sourceId: String, stream: String): String? = sources.cursor(sourceId, stream)

    suspend fun remove(id: String) {
        withContext(Dispatchers.IO) { vault.deleteAccount(id) }
        sources.delete(id)
    }
}

class SeenMessages(private val database: PushinMailDatabase, private val now: () -> Long) {
    suspend fun markFirstSeen(sourceId: String, messageId: String): Boolean =
        database.seenMessages().insert(SeenMessageEntity(sourceId, messageId, now())) != -1L

    suspend fun isSeen(sourceId: String, messageId: String): Boolean =
        database.seenMessages().count(sourceId, messageId) > 0

    suspend fun forget(sourceId: String, messageId: String) = database.seenMessages().delete(sourceId, messageId)
}
