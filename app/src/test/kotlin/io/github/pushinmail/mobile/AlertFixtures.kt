package io.github.pushinmail.mobile

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteStatement
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import io.github.pushinmail.mobile.data.storage.AlertRecord
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.SourceEntity
import io.github.pushinmail.mobile.data.storage.SourceKind
import io.github.pushinmail.mobile.domain.SenderIdentity

const val TEST_NOW = 1_800_000_000_000L

fun testContext(): Context = ApplicationProvider.getApplicationContext()

fun inMemoryDatabase(beforeWrite: (() -> Unit)? = null): PushinMailDatabase {
    val builder = Room.inMemoryDatabaseBuilder(testContext(), PushinMailDatabase::class.java)
    if (beforeWrite != null) {
        builder.openHelperFactory { settings ->
            InterruptibleHelper(FrameworkSQLiteOpenHelperFactory().create(settings), beforeWrite)
        }
    }
    return builder.build()
}

private val writes = Regex("^\\s*(INSERT|UPDATE|DELETE)", RegexOption.IGNORE_CASE)

private class InterruptibleHelper(
    private val helper: SupportSQLiteOpenHelper,
    private val beforeWrite: () -> Unit
) : SupportSQLiteOpenHelper by helper {
    override val writableDatabase get() = InterruptibleDatabase(helper.writableDatabase, beforeWrite)
    override val readableDatabase get() = InterruptibleDatabase(helper.readableDatabase, beforeWrite)
}

private class InterruptibleDatabase(
    private val database: SupportSQLiteDatabase,
    private val beforeWrite: () -> Unit
) : SupportSQLiteDatabase by database {
    override fun compileStatement(sql: String): SupportSQLiteStatement {
        if (writes.containsMatchIn(sql)) beforeWrite()
        return database.compileStatement(sql)
    }
}

suspend fun PushinMailDatabase.addTestSources() {
    sources().save(SourceEntity("phone", SourceKind.ON_DEVICE, "gmail", "Synthetic phone", TEST_NOW))
    sources().save(SourceEntity("server", SourceKind.PAIRED_SERVER, "core", "Synthetic server", TEST_NOW))
}

fun testAlert(id: String, thread: String = "thread-1", source: String = "phone", collapse: String = thread) = AlertRecord(
    sourceId = source,
    alertId = id,
    receivedAt = TEST_NOW,
    sourceKind = "email",
    provider = "gmail",
    conversationId = thread,
    collapseId = collapse,
    sender = SenderIdentity(displayName = "Ann", address = "ann@example.com"),
    title = "Title $id",
    bodyText = "Body $id",
    triageSource = "rule",
    priority = 2,
    isUrgent = true
)
