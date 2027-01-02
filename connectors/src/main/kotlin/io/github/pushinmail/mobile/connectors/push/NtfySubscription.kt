package io.github.pushinmail.mobile.connectors.push

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

fun interface PushSocket {
    suspend fun listen(url: String, onText: suspend (String) -> Unit)
}

class KtorPushSocket(private val http: HttpClient) : PushSocket {
    override suspend fun listen(url: String, onText: suspend (String) -> Unit) = http.webSocket(url) {
        for (frame in incoming) {
            if (frame is Frame.Text) onText(frame.readText())
        }
    }
}

fun createPushSocketHttp(): HttpClient = HttpClient(OkHttp) {
    followRedirects = false
    install(WebSockets)
    engine {
        config {
            connectTimeout(20, TimeUnit.SECONDS)
            pingInterval(60, TimeUnit.SECONDS)
        }
    }
}

interface SubscriptionHost {
    suspend fun lastMessageId(): String?
    suspend fun saveLastMessageId(id: String)
    suspend fun onConnected()
    suspend fun onAlive()
    suspend fun onMessage(body: ByteArray)
    suspend fun onDisconnected(error: Exception?)
}

class NtfySubscription(
    private val socket: PushSocket,
    private val topicUrl: String,
    private val host: SubscriptionHost
) {
    private var failures = 0

    suspend fun run(): Nothing {
        while (true) {
            var problem: Exception? = null
            try {
                socket.listen(ntfySocketUrl(topicUrl, host.lastMessageId()), ::handle)
            } catch (error: CancellationException) {
                currentCoroutineContext().ensureActive()
                problem = error
            } catch (error: Exception) {
                problem = error
            }
            host.onDisconnected(problem)
            delay(reconnectDelay(failures++))
        }
    }

    private suspend fun handle(text: String) {
        when (val event = parseNtfyEvent(text)) {
            NtfyEvent.Opened -> host.onConnected()
            NtfyEvent.KeepAlive -> {
                failures = 0
                host.onAlive()
            }
            is NtfyEvent.Message -> {
                host.onMessage(event.body)
                host.saveLastMessageId(event.id)
                failures = 0
                host.onAlive()
            }
            null -> Unit
        }
    }

    private fun reconnectDelay(failures: Int): Long =
        (FIRST_DELAY_MS shl failures.coerceAtMost(MAX_DOUBLINGS)).coerceAtMost(MAX_DELAY_MS)

    private companion object {
        const val FIRST_DELAY_MS = 2_000L
        const val MAX_DOUBLINGS = 8
        const val MAX_DELAY_MS = 5L * 60 * 1000
    }
}
