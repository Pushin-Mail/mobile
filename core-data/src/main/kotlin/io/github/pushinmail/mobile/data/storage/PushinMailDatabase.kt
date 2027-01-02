package io.github.pushinmail.mobile.data.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import io.github.pushinmail.mobile.data.secrets.SecretValue
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        SourceEntity::class,
        SyncCursorEntity::class,
        AlertEntity::class,
        PendingConversationEntity::class,
        SeenMessageEntity::class,
        LocalMuteEntity::class,
        SettingsEntity::class
    ],
    version = 1
)
abstract class PushinMailDatabase : RoomDatabase() {
    abstract fun sources(): SourceDao

    abstract fun alerts(): AlertDao

    abstract fun pendingConversations(): PendingConversationDao

    abstract fun seenMessages(): SeenMessageDao

    abstract fun localMutes(): LocalMuteDao

    abstract fun settings(): SettingsDao

    companion object {
        const val FILE_NAME = "pushinmail.db"
        val migrations: Array<Migration> = emptyArray()
    }
}

fun openEncryptedDatabase(context: Context, key: SecretValue): PushinMailDatabase {
    System.loadLibrary("sqlcipher")
    return Room.databaseBuilder(context, PushinMailDatabase::class.java, PushinMailDatabase.FILE_NAME)
        .openHelperFactory(SupportOpenHelperFactory(rawKeyPassphrase(key)))
        .addMigrations(*PushinMailDatabase.migrations)
        .build()
}

private fun rawKeyPassphrase(key: SecretValue): ByteArray = "x'${key.reveal().toHexString()}'".encodeToByteArray()
