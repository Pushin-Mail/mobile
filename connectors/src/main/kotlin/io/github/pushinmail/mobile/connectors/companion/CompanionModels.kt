package io.github.pushinmail.mobile.connectors.companion

import io.github.pushinmail.mobile.domain.CompanionPayload
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class CompanionFailure {
    UNAUTHORIZED,
    NOT_FOUND,
    REJECTED,
    SERVER_NOT_READY,
    SERVER_ERROR,
    INVALID_REPLY,
    NOT_REACHED,
    CONNECTION_LOST
}

sealed interface CompanionResult<out T> {
    data class Success<T>(val value: T) : CompanionResult<T>
    data class Failure(val reason: CompanionFailure) : CompanionResult<Nothing>
}

data class ServerAlert(val alert: CompanionPayload.Alert, val suppressedReason: String?)

data class AlertPage(val alerts: List<ServerAlert>, val nextCursor: String?)

class ServerAccess(val serverUrl: String, val apiToken: String) {
    override fun toString(): String = "ServerAccess($serverUrl)"
}

private val companionJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

internal fun parseJsonObject(text: String): JsonObject? = try {
    companionJson.parseToJsonElement(text) as? JsonObject
} catch (_: SerializationException) {
    null
}

internal fun parseAlertPage(reply: JsonObject): AlertPage? {
    val entries = reply["alerts"] as? JsonArray ?: return null
    return AlertPage(entries.mapNotNull(::parseServerAlert), reply.string("nextCursor")?.ifEmpty { null })
}

internal fun parseServerAlert(element: JsonElement): ServerAlert? {
    val fields = element as? JsonObject ?: return null
    val alert = try {
        companionJson.decodeFromJsonElement(CompanionPayload.Alert.serializer(), fields)
    } catch (_: IllegalArgumentException) {
        return null
    }
    val suppressed = (fields["suppressed"] as? JsonPrimitive)?.content == "true"
    return ServerAlert(alert, if (suppressed) fields.string("suppressedReason").orEmpty() else null)
        .takeIf { isUsableAlertId(alert.alertId) }
}

fun isUsableAlertId(id: String): Boolean = alertIdPattern.matches(id)

private val alertIdPattern = Regex("[A-Za-z0-9_-]{1,128}")
