package io.github.pushinmail.mobile.connectors.companion

import io.github.pushinmail.mobile.domain.COMPANION_KEY_BYTES
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import kotlin.io.encoding.Base64
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class PairingCode internal constructor(
    val serverUrl: String,
    val deviceId: String,
    val apiToken: String,
    val e2eeKey: ByteArray,
    val pushServer: PushServer
) {
    val serverHost: String get() = serverUrl.removePrefix("https://")

    override fun toString(): String = "PairingCode([redacted])"
}

enum class PairingCodeProblem {
    NOT_A_PAIRING_CODE,
    WRONG_TYPE,
    UNSUPPORTED_VERSION,
    INSECURE_SERVER,
    INVALID_SERVER,
    INVALID_CREDENTIALS,
    INVALID_PUSH_SERVER
}

sealed interface PairingCodeResult {
    data class Valid(val code: PairingCode) : PairingCodeResult
    data class Invalid(val problem: PairingCodeProblem) : PairingCodeResult
}

private class InvalidPairingCode(val problem: PairingCodeProblem) : Exception()

fun parsePairingCode(text: String): PairingCodeResult = try {
    PairingCodeResult.Valid(readPairingCode(text))
} catch (error: InvalidPairingCode) {
    PairingCodeResult.Invalid(error.problem)
}

private fun readPairingCode(text: String): PairingCode {
    val fields = parseObject(text)
    requireCode(fields.string("type") == PAIRING_TYPE, if ("type" in fields) PairingCodeProblem.WRONG_TYPE else PairingCodeProblem.NOT_A_PAIRING_CODE)
    val version = fields["v"] as? JsonPrimitive
    requireCode(version?.isString == false && version.content == SUPPORTED_VERSION, PairingCodeProblem.UNSUPPORTED_VERSION)
    val deviceId = fields.string("deviceId").orEmpty()
    val apiToken = fields.string("apiToken").orEmpty()
    val key = fields.string("e2eeKey")?.let(::decodeKey)
    requireCode(deviceIdPattern.matches(deviceId) && tokenPattern.matches(apiToken), PairingCodeProblem.INVALID_CREDENTIALS)
    return PairingCode(
        serverUrl = parseServerOrigin(fields.string("serverUrl").orEmpty()),
        deviceId = deviceId,
        apiToken = apiToken,
        e2eeKey = key ?: throw InvalidPairingCode(PairingCodeProblem.INVALID_CREDENTIALS),
        pushServer = if ("pushEndpointHint" in fields) {
            PushServer.fromHint(fields.string("pushEndpointHint").orEmpty())
                ?: throw InvalidPairingCode(PairingCodeProblem.INVALID_PUSH_SERVER)
        } else {
            PushServer.default
        }
    )
}

private fun parseObject(text: String): JsonObject {
    requireCode(text.length <= MAX_CODE_LENGTH, PairingCodeProblem.NOT_A_PAIRING_CODE)
    val parsed = try {
        Json.parseToJsonElement(text.trim())
    } catch (_: SerializationException) {
        null
    }
    return parsed as? JsonObject ?: throw InvalidPairingCode(PairingCodeProblem.NOT_A_PAIRING_CODE)
}

private fun parseServerOrigin(text: String): String {
    val uri = parseUri(text) ?: throw InvalidPairingCode(PairingCodeProblem.INVALID_SERVER)
    requireCode(uri.scheme.equals("https", ignoreCase = true), PairingCodeProblem.INSECURE_SERVER)
    val isOrigin = uri.rawPath in listOf("", "/") && uri.rawQuery == null && uri.rawFragment == null
    val origin = httpsOrigin(uri)
    requireCode(isOrigin && origin != null, PairingCodeProblem.INVALID_SERVER)
    return checkNotNull(origin)
}

internal fun parseUri(text: String): URI? = try {
    URI(text.trim()).takeIf { it.scheme != null }
} catch (_: URISyntaxException) {
    null
}

internal fun httpsOrigin(uri: URI): String? {
    val host = uri.host?.lowercase(Locale.ROOT)
    val isHttps = uri.scheme.equals("https", ignoreCase = true)
    if (!isHttps || host.isNullOrEmpty() || uri.rawUserInfo != null || uri.port == 0 || uri.port > MAX_PORT) return null
    return if (uri.port == -1 || uri.port == HTTPS_PORT) "https://$host" else "https://$host:${uri.port}"
}

private fun decodeKey(text: String): ByteArray? = try {
    Base64.Default.decode(text).takeIf { it.size == COMPANION_KEY_BYTES }
} catch (_: IllegalArgumentException) {
    null
}

private fun requireCode(isValid: Boolean, problem: PairingCodeProblem) {
    if (!isValid) throw InvalidPairingCode(problem)
}

internal fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

private val deviceIdPattern = Regex("[A-Za-z0-9_-]{1,128}")
internal val tokenPattern = Regex("[A-Za-z0-9._~+/=-]{16,512}")
private const val PAIRING_TYPE = "pairing"
private const val SUPPORTED_VERSION = "1"
private const val MAX_CODE_LENGTH = 4096
private const val MAX_PORT = 65535
private const val HTTPS_PORT = 443
