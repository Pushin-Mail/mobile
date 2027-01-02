package io.github.pushinmail.mobile

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.pushinmail.mobile.data.storage.AlertRecord
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.SourceEntity
import io.github.pushinmail.mobile.data.storage.SourceKind
import io.github.pushinmail.mobile.domain.SenderIdentity

const val TEST_NOW = 1_800_000_000_000L

fun testContext(): Context = ApplicationProvider.getApplicationContext()

fun inMemoryDatabase(): PushinMailDatabase =
    Room.inMemoryDatabaseBuilder(testContext(), PushinMailDatabase::class.java).build()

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
