package io.github.pushinmail.mobile.data.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.github.pushinmail.mobile.data.secrets.SecretValue
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        SourceEntity::class,
        PairedServerEntity::class,
        SyncCursorEntity::class,
        AlertEntity::class,
        PendingConversationEntity::class,
        SeenMessageEntity::class,
        LocalMuteEntity::class,
        SettingsEntity::class
    ],
    version = 2
)
abstract class PushinMailDatabase : RoomDatabase() {
    abstract fun sources(): SourceDao

    abstract fun pairedServers(): PairedServerDao

    abstract fun alerts(): AlertDao

    abstract fun pendingConversations(): PendingConversationDao

    abstract fun seenMessages(): SeenMessageDao

    abstract fun localMutes(): LocalMuteDao

    abstract fun settings(): SettingsDao

    companion object {
        const val FILE_NAME = "pushinmail.db"
        val migrations: Array<Migration> = arrayOf(addPairedServers)
    }
}

private val addPairedServers = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(
        "CREATE TABLE IF NOT EXISTS `paired_servers` (`source_id` TEXT NOT NULL, `server_url` TEXT NOT NULL, " +
            "`device_id` TEXT NOT NULL, `status` TEXT NOT NULL, `unauthorized_since` INTEGER, PRIMARY KEY(`source_id`), " +
            "FOREIGN KEY(`source_id`) REFERENCES `sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
    )
}

fun openEncryptedDatabase(context: Context, key: SecretValue): PushinMailDatabase {
    System.loadLibrary("sqlcipher")
    return Room.databaseBuilder(context, PushinMailDatabase::class.java, PushinMailDatabase.FILE_NAME)
        .openHelperFactory(SupportOpenHelperFactory(rawKeyPassphrase(key)))
        .addMigrations(*PushinMailDatabase.migrations)
        .build()
}

private fun rawKeyPassphrase(key: SecretValue): ByteArray = "x'${key.reveal().toHexString()}'".encodeToByteArray()
