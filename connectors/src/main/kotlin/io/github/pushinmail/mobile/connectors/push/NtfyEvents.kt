package io.github.pushinmail.mobile.connectors.push

import io.github.pushinmail.mobile.connectors.companion.parseJsonObject
import io.github.pushinmail.mobile.connectors.companion.string
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.appendPathSegments
import java.util.Base64

sealed interface NtfyEvent {
    data object Opened : NtfyEvent
    data object KeepAlive : NtfyEvent
    class Message(val id: String, val body: ByteArray) : NtfyEvent {
        override fun toString(): String = "Message(${body.size} bytes)"
    }
}

fun parseNtfyEvent(text: String): NtfyEvent? {
    if (text.length > MAX_EVENT_LENGTH) return null
    val fields = parseJsonObject(text) ?: return null
    return when (fields.string("event")) {
        "open" -> NtfyEvent.Opened
        "keepalive" -> NtfyEvent.KeepAlive
        "message" -> {
            val id = fields.string("id")?.takeIf(messageIdPattern::matches) ?: return null
            NtfyEvent.Message(id, bodyOf(fields.string("message").orEmpty(), fields.string("encoding")))
        }
        else -> null
    }
}

fun ntfySocketUrl(topicUrl: String, lastMessageId: String?): String = URLBuilder(topicUrl).apply {
    protocol = URLProtocol.WSS
    appendPathSegments("ws")
    parameters["since"] = lastMessageId ?: "all"
}.buildString()

private fun bodyOf(message: String, encoding: String?): ByteArray = try {
    if (encoding == "base64") Base64.getDecoder().decode(message) else message.encodeToByteArray()
} catch (_: IllegalArgumentException) {
    ByteArray(0)
}

private const val MAX_EVENT_LENGTH = 64 * 1024
private val messageIdPattern = Regex("[A-Za-z0-9_-]{1,64}")
