package io.github.pushinmail.mobile.data.storage

import androidx.room.withTransaction
import io.github.pushinmail.mobile.domain.ConversationBufferStorage
import io.github.pushinmail.mobile.domain.ConversationState
import io.github.pushinmail.mobile.domain.MessageEnvelope
import io.github.pushinmail.mobile.domain.StateChange
import io.github.pushinmail.mobile.domain.truncateText

class RoomConversationBufferStorage(
    private val database: PushinMailDatabase,
    private val now: () -> Long
) : ConversationBufferStorage {
    private val conversations = database.pendingConversations()

    override suspend fun keys(): List<String> = conversations.keys()

    override suspend fun <T> update(key: String, change: (ConversationState?) -> StateChange<T>): T =
        database.withTransaction {
            val current = conversations.stateJson(key)?.let { storageJson.decodeFromString<ConversationState>(it) }
            val changed = change(current)
            when (val next = changed.state) {
                null -> if (current != null) conversations.delete(key)
                current -> Unit
                else -> save(key, next)
            }
            changed.result
        }

    private suspend fun save(key: String, state: ConversationState) {
        checkNotNull(database.sources().find(state.accountId)) { "The source of this conversation was removed" }
        val maxBodyLength = SettingsRepository(database).load().triage.maxBodyLength
        conversations.save(
            PendingConversationEntity(
                key = key,
                sourceId = state.accountId,
                stateJson = storageJson.encodeToString(bounded(state, maxBodyLength)),
                oldestMessageAt = listOfNotNull(state.inFlight?.firstPendingAt, state.firstPendingAt).minOrNull(),
                updatedAt = now()
            )
        )
    }

    private fun bounded(state: ConversationState, maxBodyLength: Int): ConversationState {
        fun MessageEnvelope.bounded() =
            copy(bodyText = truncateText(bodyText, maxBodyLength), bodyHtml = "", headers = emptyMap())
        return state.copy(
            pending = state.pending.map { it.bounded() },
            inFlight = state.inFlight?.let { flight -> flight.copy(messages = flight.messages.map { it.bounded() }) },
            context = state.context.map { it.copy(message = it.message.bounded()) }
        )
    }
}
