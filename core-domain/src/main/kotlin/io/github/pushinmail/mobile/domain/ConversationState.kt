package io.github.pushinmail.mobile.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
public enum class BatchMode {
    @SerialName("immediate")
    IMMEDIATE,

    @SerialName("buffered")
    BUFFERED
}

@Serializable
public data class ConversationState(
    val accountId: String,
    val source: MessageSource,
    val conversation: Conversation,
    val pending: List<MessageEnvelope> = emptyList(),
    val inFlight: InFlightFlush? = null,
    val context: List<ContextMessage> = emptyList(),
    val recentArrivalTimes: List<Long> = emptyList(),
    val firstPendingAt: Long? = null,
    val nextFlushAt: Long? = null,
    val lastAlertedAt: Long? = null,
    val lastAlertPriority: Int? = null
)

@Serializable
public data class InFlightFlush(
    val claimId: String,
    val messages: List<MessageEnvelope>,
    val firstPendingAt: Long,
    val leaseExpiresAt: Long
)

@Serializable
public data class ContextMessage(val message: MessageEnvelope, val bufferedAt: Long)

public data class StateChange<T>(val state: ConversationState?, val result: T)

public interface ConversationBufferStorage {
    public suspend fun keys(): List<String>

    public suspend fun <T> update(key: String, change: (ConversationState?) -> StateChange<T>): T
}
