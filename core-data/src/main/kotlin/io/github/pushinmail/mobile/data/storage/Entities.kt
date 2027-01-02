package io.github.pushinmail.mobile.data.storage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class SourceKind { ON_DEVICE, PAIRED_SERVER }

enum class MuteKind { SENDER, THREAD }

@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey val id: String,
    val kind: SourceKind,
    val provider: String,
    val label: String,
    @ColumnInfo(name = "created_at") val createdAt: Long
)

enum class ServerStatus { CONNECTED, NEEDS_PAIRING }

@Entity(
    tableName = "paired_servers",
    foreignKeys = [
        ForeignKey(SourceEntity::class, ["id"], ["source_id"], onDelete = ForeignKey.CASCADE)
    ]
)
data class PairedServerEntity(
    @PrimaryKey @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "server_url") val serverUrl: String,
    @ColumnInfo(name = "device_id") val deviceId: String,
    val status: ServerStatus,
    @ColumnInfo(name = "unauthorized_since") val unauthorizedSince: Long? = null
)

@Entity(
    tableName = "sync_cursors",
    primaryKeys = ["source_id", "stream"],
    foreignKeys = [
        ForeignKey(SourceEntity::class, ["id"], ["source_id"], onDelete = ForeignKey.CASCADE)
    ]
)
data class SyncCursorEntity(
    @ColumnInfo(name = "source_id") val sourceId: String,
    val stream: String,
    val position: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "alerts",
    primaryKeys = ["source_id", "alert_id"],
    foreignKeys = [
        ForeignKey(SourceEntity::class, ["id"], ["source_id"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("received_at")]
)
data class AlertEntity(
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "alert_id") val alertId: String,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    @ColumnInfo(name = "source_kind") val sourceKind: String,
    val provider: String,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    @ColumnInfo(name = "group_key") val groupKey: String,
    @ColumnInfo(name = "collapse_id") val collapseId: String,
    @ColumnInfo(name = "sender_id") val senderId: String,
    @ColumnInfo(name = "sender_handle") val senderHandle: String,
    @ColumnInfo(name = "sender_name") val senderName: String,
    @ColumnInfo(name = "sender_address") val senderAddress: String,
    val title: String,
    val preview: String,
    @ColumnInfo(name = "body_text") val bodyText: String?,
    val summary: String,
    val reason: String,
    @ColumnInfo(name = "triage_source") val triageSource: String,
    @ColumnInfo(name = "category_id") val categoryId: String?,
    val priority: Int,
    @ColumnInfo(name = "is_urgent") val isUrgent: Boolean,
    @ColumnInfo(name = "quiet_hours_override") val quietHoursOverride: Boolean,
    @ColumnInfo(name = "suppression_code") val suppressionCode: String?,
    @ColumnInfo(name = "notified_at") val notifiedAt: Long?
)

@Entity(
    tableName = "pending_conversations",
    foreignKeys = [
        ForeignKey(SourceEntity::class, ["id"], ["source_id"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("source_id")]
)
data class PendingConversationEntity(
    @PrimaryKey @ColumnInfo(name = "conversation_key") val key: String,
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "state_json") val stateJson: String,
    @ColumnInfo(name = "oldest_message_at") val oldestMessageAt: Long?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "seen_messages",
    primaryKeys = ["source_id", "message_id"],
    foreignKeys = [
        ForeignKey(SourceEntity::class, ["id"], ["source_id"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index("seen_at")]
)
data class SeenMessageEntity(
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "message_id") val messageId: String,
    @ColumnInfo(name = "seen_at") val seenAt: Long
)

@Entity(
    tableName = "local_mutes",
    primaryKeys = ["source_id", "kind", "value"],
    foreignKeys = [
        ForeignKey(SourceEntity::class, ["id"], ["source_id"], onDelete = ForeignKey.CASCADE)
    ]
)
data class LocalMuteEntity(
    @ColumnInfo(name = "source_id") val sourceId: String,
    val kind: MuteKind,
    val value: String,
    @ColumnInfo(name = "created_at") val createdAt: Long
)

@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey val id: Int,
    @ColumnInfo(name = "settings_json") val settingsJson: String
)
