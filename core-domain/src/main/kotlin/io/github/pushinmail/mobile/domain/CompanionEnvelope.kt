package io.github.pushinmail.mobile.domain

import kotlin.io.encoding.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

public const val COMPANION_FRAME_VERSION: Int = 1
public const val COMPANION_FRAME_ALG: String = "AES-256-GCM"
public const val COMPANION_MAX_FRAME_BYTES: Int = 3800
public const val COMPANION_KEY_BYTES: Int = 32
public const val COMPANION_IV_BYTES: Int = 12
public const val COMPANION_TAG_BYTES: Int = 16
public const val COMPANION_WAKEUP_REASON: String = "payload_exceeds_limit"

public interface AeadCipher {
    public fun seal(key: ByteArray, iv: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray

    public fun open(key: ByteArray, iv: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray?
}

public enum class CompanionRejectionReason {
    FRAME_TOO_LARGE,
    MALFORMED_JSON,
    NOT_AN_OBJECT,
    UNSUPPORTED_VERSION,
    UNSUPPORTED_ALGORITHM,
    INVALID_DEVICE_ID,
    DEVICE_ID_MISMATCH,
    INVALID_KEY_LENGTH,
    INVALID_IV,
    INVALID_CIPHERTEXT,
    DECRYPTION_FAILED,
    MALFORMED_PAYLOAD
}

@Serializable
public sealed interface CompanionPayload {
    public val alertId: String
    public val sentAt: String
    public val priority: Int
    public val groupKey: String
    public val conversationId: String
    public val reason: String

    @Serializable
    @SerialName("alert")
    public data class Alert(
        override val alertId: String,
        override val sentAt: String,
        val sourceKind: String = "",
        val title: String = "",
        val subtitle: String = "",
        val body: String = "",
        val summary: String = "",
        override val reason: String = "",
        val accountType: String = "",
        override val priority: Int = 0,
        val categoryId: String? = null,
        val quietHoursOverride: Boolean = false,
        val isUrgent: Boolean = false,
        val summarized: Boolean = false,
        override val groupKey: String = "",
        override val conversationId: String = "",
        val collapseId: String = ""
    ) : CompanionPayload {
        override fun toString(): String =
            "Alert(alertId=$alertId, priority=$priority, isUrgent=$isUrgent)"
    }

    @Serializable
    @SerialName("wakeup")
    public data class Wakeup(
        override val alertId: String,
        override val sentAt: String,
        override val priority: Int = 0,
        override val groupKey: String = "",
        override val conversationId: String = "",
        override val reason: String = COMPANION_WAKEUP_REASON
    ) : CompanionPayload {
        override fun toString(): String =
            "Wakeup(alertId=$alertId, priority=$priority)"
    }
}

public sealed interface CompanionFrameResult {
    public data class Opened(
        val deviceId: String,
        val payload: CompanionPayload
    ) : CompanionFrameResult {
        override fun toString(): String = "Opened(deviceId=$deviceId, payload=$payload)"
    }

    public data class Rejected(
        val reason: CompanionRejectionReason
    ) : CompanionFrameResult
}

public sealed interface CompanionSealResult {
    public data class Sealed(
        val frameJson: String,
        val usedWakeup: Boolean
    ) : CompanionSealResult {
        override fun toString(): String =
            "Sealed(bytes=${frameJson.encodeToByteArray().size}, usedWakeup=$usedWakeup)"
    }

    public data class Rejected(
        val reason: CompanionRejectionReason
    ) : CompanionSealResult
}

public class CompanionFrameCodec(private val cipher: AeadCipher) {
    private val payloadJson = Json {
        classDiscriminator = "type"
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    public fun open(
        frameJson: String,
        expectedDeviceId: String,
        key: ByteArray
    ): CompanionFrameResult {
        if (frameJson.encodeToByteArray().size > COMPANION_MAX_FRAME_BYTES) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.FRAME_TOO_LARGE)
        }
        val parsedRoot = try {
            Json.parseToJsonElement(frameJson)
        } catch (_: SerializationException) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.MALFORMED_JSON)
        } catch (_: IllegalArgumentException) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.MALFORMED_JSON)
        }
        val envelope = parsedRoot as? JsonObject
            ?: return CompanionFrameResult.Rejected(CompanionRejectionReason.NOT_AN_OBJECT)

        val version = envelope["v"] as? JsonPrimitive
        if (version == null || version.isString || version.content != COMPANION_FRAME_VERSION.toString()) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.UNSUPPORTED_VERSION)
        }

        val alg = envelope["alg"] as? JsonPrimitive
        if (alg == null || !alg.isString || alg.content != COMPANION_FRAME_ALG) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.UNSUPPORTED_ALGORITHM)
        }

        val deviceIdPrimitive = envelope["deviceId"] as? JsonPrimitive
        if (deviceIdPrimitive == null || !deviceIdPrimitive.isString || deviceIdPrimitive.content.isEmpty()) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.INVALID_DEVICE_ID)
        }
        val deviceId = deviceIdPrimitive.content
        if (expectedDeviceId.isEmpty() || deviceId != expectedDeviceId) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.DEVICE_ID_MISMATCH)
        }

        val ivEncoded = (envelope["iv"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return CompanionFrameResult.Rejected(CompanionRejectionReason.INVALID_IV)
        val iv = decodeStrictBase64(ivEncoded)
            ?.takeIf { it.size == COMPANION_IV_BYTES }
            ?: return CompanionFrameResult.Rejected(CompanionRejectionReason.INVALID_IV)

        val dataEncoded = (envelope["data"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return CompanionFrameResult.Rejected(CompanionRejectionReason.INVALID_CIPHERTEXT)
        val ciphertext = decodeStrictBase64(dataEncoded)
            ?.takeIf { it.size >= COMPANION_TAG_BYTES }
            ?: return CompanionFrameResult.Rejected(CompanionRejectionReason.INVALID_CIPHERTEXT)

        if (key.size != COMPANION_KEY_BYTES) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.INVALID_KEY_LENGTH)
        }

        val aad = buildCompanionAad(deviceId)
        val plaintextBytes = cipher.open(key, iv, aad, ciphertext)
            ?: return CompanionFrameResult.Rejected(CompanionRejectionReason.DECRYPTION_FAILED)

        val plaintext = try {
            plaintextBytes.decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.MALFORMED_PAYLOAD)
        }

        val payload = try {
            payloadJson.decodeFromString(CompanionPayload.serializer(), plaintext)
        } catch (_: SerializationException) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.MALFORMED_PAYLOAD)
        } catch (_: IllegalArgumentException) {
            return CompanionFrameResult.Rejected(CompanionRejectionReason.MALFORMED_PAYLOAD)
        }
        return CompanionFrameResult.Opened(deviceId = deviceId, payload = payload)
    }

    public fun seal(
        alert: CompanionPayload.Alert,
        deviceId: String,
        key: ByteArray,
        iv: ByteArray
    ): CompanionSealResult {
        val fullAttempt = sealPayload(alert, deviceId, key, iv)
        if (fullAttempt is CompanionSealResult.Sealed) return fullAttempt
        if (fullAttempt is CompanionSealResult.Rejected && fullAttempt.reason != CompanionRejectionReason.FRAME_TOO_LARGE) {
            return fullAttempt
        }
        val wakeup = CompanionPayload.Wakeup(
            alertId = alert.alertId,
            sentAt = alert.sentAt,
            priority = alert.priority,
            groupKey = alert.groupKey,
            conversationId = alert.conversationId,
            reason = COMPANION_WAKEUP_REASON
        )
        return when (val wakeupAttempt = sealPayload(wakeup, deviceId, key, iv)) {
            is CompanionSealResult.Sealed -> wakeupAttempt.copy(usedWakeup = true)
            is CompanionSealResult.Rejected -> wakeupAttempt
        }
    }

    public fun sealPayload(
        payload: CompanionPayload,
        deviceId: String,
        key: ByteArray,
        iv: ByteArray
    ): CompanionSealResult {
        if (deviceId.isEmpty()) return CompanionSealResult.Rejected(CompanionRejectionReason.INVALID_DEVICE_ID)
        if (key.size != COMPANION_KEY_BYTES) return CompanionSealResult.Rejected(CompanionRejectionReason.INVALID_KEY_LENGTH)
        if (iv.size != COMPANION_IV_BYTES) return CompanionSealResult.Rejected(CompanionRejectionReason.INVALID_IV)
        val plaintext = payloadJson.encodeToString(CompanionPayload.serializer(), payload)
        val sealed = cipher.seal(key, iv, buildCompanionAad(deviceId), plaintext.encodeToByteArray())
        if (sealed.size < COMPANION_TAG_BYTES) {
            return CompanionSealResult.Rejected(CompanionRejectionReason.INVALID_CIPHERTEXT)
        }
        val frameObject = buildJsonObject {
            put("v", COMPANION_FRAME_VERSION)
            put("alg", COMPANION_FRAME_ALG)
            put("deviceId", deviceId)
            put("iv", Base64.Default.encode(iv))
            put("data", Base64.Default.encode(sealed))
        }
        val frameJson = Json.encodeToString(JsonObject.serializer(), frameObject)
        if (frameJson.encodeToByteArray().size > COMPANION_MAX_FRAME_BYTES) {
            return CompanionSealResult.Rejected(CompanionRejectionReason.FRAME_TOO_LARGE)
        }
        return CompanionSealResult.Sealed(frameJson = frameJson, usedWakeup = payload is CompanionPayload.Wakeup)
    }

    private fun decodeStrictBase64(encoded: String): ByteArray? {
        if (encoded.isEmpty()) return null
        return try {
            Base64.Default.decode(encoded)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

public fun buildCompanionAad(deviceId: String): ByteArray = "v1:$deviceId".encodeToByteArray()
