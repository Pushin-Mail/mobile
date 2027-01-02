package io.github.pushinmail.mobile.data.storage

import androidx.room.withTransaction

class Retention(private val database: PushinMailDatabase, private val now: () -> Long) {
    suspend fun prune() = database.withTransaction {
        val cutoff = now() - SettingsRepository(database).load().retentionDays * DAY_MS
        database.alerts().deleteOlderThan(cutoff)
        database.seenMessages().deleteOlderThan(cutoff)
        database.pendingConversations().deletePendingOlderThan(cutoff)
        database.pendingConversations().deleteIdleOlderThan(now() - DAY_MS)
        Unit
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
