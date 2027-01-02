package io.github.pushinmail.mobile

import io.github.pushinmail.mobile.connectors.push.AesGcmCipher
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.storage.NewPairing
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.domain.CompanionFrameCodec
import io.github.pushinmail.mobile.domain.CompanionPayload
import io.github.pushinmail.mobile.domain.CompanionSealResult
import java.time.Instant
import java.util.Base64

const val TEST_TOPIC = "https://ntfy.example.com/upAAAAAAAAAAAA"

internal val testKey: ByteArray = Base64.getDecoder().decode(TEST_KEY_BASE64)

suspend fun PairedServers.connectForPush(
    host: String = "core.example.com",
    device: String = TEST_DEVICE_ID,
    key: ByteArray = testKey
): String = connect(
    NewPairing(
        "https://$host",
        device,
        host,
        mapOf(
            ServerSecret.API_TOKEN to SecretValue.ofText(PHONE_TOKEN),
            ServerSecret.E2EE_KEY to SecretValue(key),
            ServerSecret.TOPIC_URL to SecretValue.ofText(TEST_TOPIC),
            ServerSecret.REGISTERED_ENDPOINT to SecretValue.ofText(TEST_TOPIC),
            ServerSecret.REPORTED_CONNECTION to SecretValue.ofText("mobile-e2ee")
        )
    )
)

fun sealedPush(payload: CompanionPayload): ByteArray {
    val sealed = CompanionFrameCodec(AesGcmCipher).sealPayload(payload, TEST_DEVICE_ID, testKey, ByteArray(12) { it.toByte() })
    return (sealed as CompanionSealResult.Sealed).frameJson.encodeToByteArray()
}

fun alertPayload(id: String, sentAt: Long = TEST_NOW) = CompanionPayload.Alert(
    alertId = id,
    sentAt = Instant.ofEpochMilli(sentAt).toString(),
    sourceKind = "email",
    title = "Title $id",
    subtitle = "Ann Example <ann@example.com>",
    body = "Synthetic body",
    priority = 2,
    isUrgent = true
)

fun wakeupPayload(id: String, sentAt: Long = TEST_NOW, priority: Int = 2, conversation: String = "") =
    CompanionPayload.Wakeup(id, Instant.ofEpochMilli(sentAt).toString(), priority, conversation, conversation)
