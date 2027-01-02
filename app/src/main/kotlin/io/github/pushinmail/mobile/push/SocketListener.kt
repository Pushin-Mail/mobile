package io.github.pushinmail.mobile.push

import android.util.Log
import io.github.pushinmail.mobile.AppContainer
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.connectors.push.KtorPushSocket
import io.github.pushinmail.mobile.connectors.push.NtfySubscription
import io.github.pushinmail.mobile.connectors.push.PushSocket
import io.github.pushinmail.mobile.connectors.push.SubscriptionHost
import io.github.pushinmail.mobile.connectors.push.createPushSocketHttp
import io.github.pushinmail.mobile.data.secrets.describeSafely
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.data.storage.SourceRepository
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SocketListener(
    private val container: AppContainer,
    private val receive: suspend (sourceId: String, message: ByteArray) -> Unit,
    newSocket: () -> PushSocket = { KtorPushSocket(createPushSocketHttp()) }
) {
    private val socket by lazy(newSocket)
    private val open = MutableStateFlow<Set<String>>(emptySet())
    private val lastAlive = ConcurrentHashMap<String, Long>()
    val connected: StateFlow<Set<String>> = open.asStateFlow()

    suspend fun listen(sourceId: String, awake: suspend (suspend () -> Unit) -> Unit) {
        val database = container.open() ?: return
        val topic = container.servers(database).readSecret(sourceId, ServerSecret.TOPIC_URL)?.revealText() ?: return
        val sources = container.sources(database)
        try {
            NtfySubscription(socket, topic, host(sourceId, topic, sources, awake)).run()
        } finally {
            open.update { it - sourceId }
        }
    }

    private fun host(
        sourceId: String,
        topic: String,
        sources: SourceRepository,
        awake: suspend (suspend () -> Unit) -> Unit
    ) = object : SubscriptionHost {
        override suspend fun lastMessageId(): String? =
            sources.cursor(sourceId, PUSH_STREAM)?.split(' ')?.takeIf { it.first() == markOf(topic) }?.last()

        override suspend fun saveLastMessageId(id: String) =
            sources.saveCursor(sourceId, PUSH_STREAM, "${markOf(topic)} $id", container.now())

        override suspend fun onConnected() {
            open.update { it + sourceId }
            val silentFor = lastAlive[sourceId]?.let { container.now() - it }
            if (silentFor == null || silentFor !in 0..MAX_SILENCE_MS) {
                container.scope.launch { container.refreshServer(sourceId) }
            }
            onAlive()
        }

        override suspend fun onAlive() {
            lastAlive[sourceId] = container.now()
        }

        override suspend fun onMessage(body: ByteArray) = awake { receive(sourceId, body) }

        override suspend fun onDisconnected(error: Exception?) {
            open.update { it - sourceId }
            if (error != null) Log.w(LOG_TAG, "The push connection closed: ${describeSafely(error)}")
        }
    }

    private fun markOf(topic: String): String = Integer.toHexString(topic.hashCode())

    private companion object {
        const val PUSH_STREAM = "push"
        const val MAX_SILENCE_MS = 60L * 60 * 1000
    }
}
