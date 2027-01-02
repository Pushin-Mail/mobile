package io.github.pushinmail.mobile.data.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceDao {
    @Upsert
    suspend fun save(source: SourceEntity)

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun find(id: String): SourceEntity?

    @Query("SELECT label FROM sources")
    suspend fun labels(): List<String>

    @Query("SELECT * FROM sources ORDER BY created_at, id")
    fun observeAll(): Flow<List<SourceEntity>>

    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun delete(id: String)

    @Upsert
    suspend fun saveCursor(cursor: SyncCursorEntity)

    @Query("SELECT position FROM sync_cursors WHERE source_id = :sourceId AND stream = :stream")
    suspend fun cursor(sourceId: String, stream: String): String?

    @Query("DELETE FROM sync_cursors WHERE source_id = :sourceId")
    suspend fun deleteCursors(sourceId: String)
}

@Dao
interface PairedServerDao {
    @Upsert
    suspend fun save(server: PairedServerEntity)

    @Query("SELECT * FROM paired_servers WHERE source_id = :sourceId")
    suspend fun find(sourceId: String): PairedServerEntity?

    @Query("SELECT * FROM paired_servers ORDER BY rowid")
    suspend fun all(): List<PairedServerEntity>

    @Query("SELECT * FROM paired_servers ORDER BY rowid")
    fun observeAll(): Flow<List<PairedServerEntity>>

    @Query(
        "UPDATE paired_servers SET unauthorized_since = :since " +
            "WHERE source_id = :sourceId AND device_id = :deviceId AND status = 'CONNECTED'"
    )
    suspend fun setUnauthorizedSince(sourceId: String, deviceId: String, since: Long?)

    @Query(
        "UPDATE paired_servers SET status = 'NEEDS_PAIRING' " +
            "WHERE source_id = :sourceId AND device_id = :deviceId AND status = 'CONNECTED'"
    )
    suspend fun markNeedsPairing(sourceId: String, deviceId: String): Int
}

@Dao
interface AlertDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(alert: AlertEntity): Long

    @Query("SELECT * FROM alerts WHERE source_id = :sourceId AND alert_id = :alertId")
    suspend fun find(sourceId: String, alertId: String): AlertEntity?

    @Query("SELECT * FROM alerts WHERE source_id = :sourceId AND alert_id = :alertId")
    fun observe(sourceId: String, alertId: String): Flow<AlertEntity?>

    @Query("SELECT * FROM alerts WHERE suppression_code IS NULL ORDER BY received_at DESC, rowid DESC LIMIT :limit")
    fun observeDelivered(limit: Int): Flow<List<AlertEntity>>

    @Query(
        "SELECT * FROM alerts AS waiting WHERE suppression_code IS NULL AND notified_at IS NULL " +
            "AND received_at >= :since AND NOT EXISTS (SELECT 1 FROM alerts AS newer " +
            "WHERE newer.source_id = waiting.source_id AND newer.collapse_id = waiting.collapse_id " +
            "AND newer.suppression_code IS NULL " +
            "AND (newer.received_at, newer.rowid) > (waiting.received_at, waiting.rowid)) " +
            "ORDER BY received_at, rowid"
    )
    suspend fun findUnnotified(since: Long): List<AlertEntity>

    @Query("UPDATE alerts SET notified_at = :at WHERE source_id = :sourceId AND alert_id = :alertId")
    suspend fun markNotified(sourceId: String, alertId: String, at: Long)

    @Query(
        "UPDATE alerts SET body_text = :bodyText, preview = :preview " +
            "WHERE source_id = :sourceId AND alert_id = :alertId AND suppression_code IS NULL AND body_text IS NULL"
    )
    suspend fun saveBody(sourceId: String, alertId: String, bodyText: String, preview: String): Int

    @Update
    suspend fun update(alert: AlertEntity)

    @Query("DELETE FROM alerts WHERE received_at < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long): Int
}

@Dao
interface PendingConversationDao {
    @Query("SELECT conversation_key FROM pending_conversations ORDER BY conversation_key")
    suspend fun keys(): List<String>

    @Query("SELECT state_json FROM pending_conversations WHERE conversation_key = :key")
    suspend fun stateJson(key: String): String?

    @Upsert
    suspend fun save(conversation: PendingConversationEntity)

    @Query("DELETE FROM pending_conversations WHERE conversation_key = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM pending_conversations WHERE oldest_message_at < :cutoff")
    suspend fun deletePendingOlderThan(cutoff: Long): Int

    @Query("DELETE FROM pending_conversations WHERE oldest_message_at IS NULL AND updated_at < :cutoff")
    suspend fun deleteIdleOlderThan(cutoff: Long): Int
}

@Dao
interface SeenMessageDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(message: SeenMessageEntity): Long

    @Query("SELECT COUNT(*) FROM seen_messages WHERE source_id = :sourceId AND message_id = :messageId")
    suspend fun count(sourceId: String, messageId: String): Int

    @Query("DELETE FROM seen_messages WHERE source_id = :sourceId AND message_id = :messageId")
    suspend fun delete(sourceId: String, messageId: String)

    @Query("DELETE FROM seen_messages WHERE seen_at < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long): Int
}

@Dao
interface LocalMuteDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(mute: LocalMuteEntity): Long

    @Query("SELECT COUNT(*) FROM local_mutes WHERE source_id = :sourceId AND kind = :kind AND value = :value")
    suspend fun count(sourceId: String, kind: MuteKind, value: String): Int
}

@Dao
interface SettingsDao {
    @Query("SELECT settings_json FROM settings WHERE id = 1")
    suspend fun load(): String?

    @Query("SELECT settings_json FROM settings WHERE id = 1")
    fun observe(): Flow<String?>

    @Upsert
    suspend fun save(settings: SettingsEntity)
}
