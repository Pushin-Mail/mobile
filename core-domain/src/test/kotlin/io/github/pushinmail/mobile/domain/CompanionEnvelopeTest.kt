package io.github.pushinmail.mobile.domain

import kotlin.io.encoding.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionEnvelopeTest {
    private val key = ByteArray(COMPANION_KEY_BYTES) { it.toByte() }
    private val iv = ByteArray(COMPANION_IV_BYTES) { (it + 16).toByte() }
    private val deviceId = "dev-synthetic-01"
    private val validCiphertext = Base64.Default.encode(ByteArray(COMPANION_TAG_BYTES) { 1 })
    private val validIv = Base64.Default.encode(iv)

    @Test
    fun `mobile e2ee conformance suite passes`() {
        val count = runMobileE2eeSuite(loadConformanceJson("mobile-e2ee.json"))
        assertEquals(5, count)
    }

    @Test(expected = AssertionError::class)
    fun `mobile e2ee suite fails on unknown section`() {
        val fixture = loadConformanceJson("mobile-e2ee.json")
        runMobileE2eeSuite(JsonObject(fixture + ("extra" to JsonPrimitive("bad"))))
    }

    @Test
    fun `every pre-decrypt rejection stops before calling cipher`() {
        val cases = listOf(
            "x".repeat(COMPANION_MAX_FRAME_BYTES + 1) to CompanionRejectionReason.FRAME_TOO_LARGE,
            "{not-json" to CompanionRejectionReason.MALFORMED_JSON,
            "[]" to CompanionRejectionReason.NOT_AN_OBJECT,
            "\"str\"" to CompanionRejectionReason.NOT_AN_OBJECT,
            frameJson(v = null) to CompanionRejectionReason.UNSUPPORTED_VERSION,
            frameJson(v = JsonPrimitive(2)) to CompanionRejectionReason.UNSUPPORTED_VERSION,
            frameJson(v = JsonPrimitive(1.0)) to CompanionRejectionReason.UNSUPPORTED_VERSION,
            frameJson(v = JsonPrimitive("1")) to CompanionRejectionReason.UNSUPPORTED_VERSION,
            frameJson(v = JsonPrimitive(true)) to CompanionRejectionReason.UNSUPPORTED_VERSION,
            frameJson(alg = JsonPrimitive("AES-128-GCM")) to CompanionRejectionReason.UNSUPPORTED_ALGORITHM,
            frameJson(alg = null) to CompanionRejectionReason.UNSUPPORTED_ALGORITHM,
            frameJson(device = null) to CompanionRejectionReason.INVALID_DEVICE_ID,
            frameJson(device = JsonPrimitive("")) to CompanionRejectionReason.INVALID_DEVICE_ID,
            frameJson(device = JsonPrimitive("other-device")) to CompanionRejectionReason.DEVICE_ID_MISMATCH,
            frameJson(ivVal = null) to CompanionRejectionReason.INVALID_IV,
            frameJson(ivVal = JsonPrimitive("!!!")) to CompanionRejectionReason.INVALID_IV,
            frameJson(ivVal = JsonPrimitive(Base64.Default.encode(ByteArray(11)))) to CompanionRejectionReason.INVALID_IV,
            frameJson(ivVal = JsonPrimitive(Base64.Default.encode(ByteArray(13)))) to CompanionRejectionReason.INVALID_IV,
            frameJson(dataVal = null) to CompanionRejectionReason.INVALID_CIPHERTEXT,
            frameJson(dataVal = JsonPrimitive("not valid base64")) to CompanionRejectionReason.INVALID_CIPHERTEXT,
            frameJson(dataVal = JsonPrimitive("AAAA")) to CompanionRejectionReason.INVALID_CIPHERTEXT,
            frameJson(dataVal = JsonPrimitive(Base64.Default.encode(ByteArray(15)))) to CompanionRejectionReason.INVALID_CIPHERTEXT
        )
        for ((frame, expectedReason) in cases) {
            val recording = RecordingAeadCipher(JvmAesGcmCipher())
            val result = CompanionFrameCodec(recording).open(frame, deviceId, key)
            assertEquals("frame=$frame", CompanionFrameResult.Rejected(expectedReason), result)
            assertEquals("cipher must not be called for $expectedReason", 0, recording.openCalls)
        }

        val badKeys = listOf(ByteArray(0), ByteArray(16), ByteArray(31), ByteArray(33))
        val validFrame = frameJson()
        for (badKey in badKeys) {
            val recording = RecordingAeadCipher(JvmAesGcmCipher())
            val result = CompanionFrameCodec(recording).open(validFrame, deviceId, badKey)
            assertEquals(CompanionFrameResult.Rejected(CompanionRejectionReason.INVALID_KEY_LENGTH), result)
            assertEquals(0, recording.openCalls)
        }
    }

    @Test
    fun `unpadded base64 ciphertext is rejected before cipher`() {
        val unpadded = Base64.Default.encode(ByteArray(17)).trimEnd('=')
        val recording = RecordingAeadCipher(JvmAesGcmCipher())
        val result = CompanionFrameCodec(recording).open(frameJson(dataVal = JsonPrimitive(unpadded)), deviceId, key)
        assertEquals(CompanionFrameResult.Rejected(CompanionRejectionReason.INVALID_CIPHERTEXT), result)
        assertEquals(0, recording.openCalls)
    }

    @Test
    fun `malformed decrypted payloads return typed rejection and unknown fields are ignored`() {
        val cipher = JvmAesGcmCipher()
        val codec = CompanionFrameCodec(cipher)
        val badPayloads = listOf(
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()),
            "{not json".encodeToByteArray(),
            "[]".encodeToByteArray(),
            """{"alertId":"a1","sentAt":"2026-01-01T00:00:00Z"}""".encodeToByteArray(),
            """{"type":"other","alertId":"a1","sentAt":"2026-01-01T00:00:00Z"}""".encodeToByteArray(),
            """{"type":"alert","sentAt":"2026-01-01T00:00:00Z"}""".encodeToByteArray(),
            """{"type":"alert","alertId":"a1","sentAt":"2026-01-01T00:00:00Z","priority":"high"}""".encodeToByteArray()
        )
        for (raw in badPayloads) {
            val ct = cipher.seal(key, iv, buildCompanionAad(deviceId), raw)
            val frame = frameJson(dataVal = JsonPrimitive(Base64.Default.encode(ct)))
            assertEquals(
                CompanionFrameResult.Rejected(CompanionRejectionReason.MALFORMED_PAYLOAD),
                codec.open(frame, deviceId, key)
            )
        }

        val withUnknown = """{"type":"alert","alertId":"a1","sentAt":"2026-01-01T00:00:00Z","title":"Hi","accountType":null,"futureField":{"nested":true}}"""
        val ct = cipher.seal(key, iv, buildCompanionAad(deviceId), withUnknown.encodeToByteArray())
        val opened = codec.open(frameJson(dataVal = JsonPrimitive(Base64.Default.encode(ct))), deviceId, key)
        assertTrue(opened is CompanionFrameResult.Opened)
        val alert = (opened as CompanionFrameResult.Opened).payload as CompanionPayload.Alert
        assertEquals("Hi", alert.title)
    }

    @Test
    fun `seal sends direct alert when within limit and falls back to wakeup when oversized`() {
        val codec = CompanionFrameCodec(JvmAesGcmCipher())
        val smallAlert = CompanionPayload.Alert(
            alertId = "alert-1",
            sentAt = "2026-01-15T12:00:00.000Z",
            sourceKind = "email",
            title = "Sensitive Subject",
            body = "Sensitive body text",
            reason = "Matched urgent rule",
            priority = 3,
            isUrgent = true,
            groupKey = "g1",
            conversationId = "c1"
        )
        val sealedSmall = codec.seal(smallAlert, deviceId, key, iv) as CompanionSealResult.Sealed
        assertFalse(sealedSmall.usedWakeup)
        val openedSmall = codec.open(sealedSmall.frameJson, deviceId, key) as CompanionFrameResult.Opened
        assertEquals(smallAlert, openedSmall.payload)

        val oversizedAlert = smallAlert.copy(body = "x".repeat(COMPANION_MAX_FRAME_BYTES))
        val sealedLarge = codec.seal(oversizedAlert, deviceId, key, iv) as CompanionSealResult.Sealed
        assertTrue(sealedLarge.usedWakeup)
        assertTrue(sealedLarge.frameJson.encodeToByteArray().size <= COMPANION_MAX_FRAME_BYTES)
        val openedLarge = codec.open(sealedLarge.frameJson, deviceId, key) as CompanionFrameResult.Opened
        val wakeup = openedLarge.payload as CompanionPayload.Wakeup
        assertEquals("alert-1", wakeup.alertId)
        assertEquals(COMPANION_WAKEUP_REASON, wakeup.reason)
        assertEquals(3, wakeup.priority)

        val keyHexMarker = Base64.Default.encode(key)
        assertFalse(openedSmall.toString().contains("Sensitive"))
        assertFalse(openedSmall.toString().contains(keyHexMarker))
        assertFalse(openedLarge.toString().contains(COMPANION_WAKEUP_REASON))
        assertFalse(sealedSmall.toString().contains("Sensitive"))
        assertFalse(sealedSmall.toString().contains(keyHexMarker))
    }

    private fun frameJson(
        v: JsonPrimitive? = JsonPrimitive(COMPANION_FRAME_VERSION),
        alg: JsonPrimitive? = JsonPrimitive(COMPANION_FRAME_ALG),
        device: JsonPrimitive? = JsonPrimitive(deviceId),
        ivVal: JsonPrimitive? = JsonPrimitive(validIv),
        dataVal: JsonPrimitive? = JsonPrimitive(validCiphertext)
    ): String = Json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            v?.let { put("v", it) }
            alg?.let { put("alg", it) }
            device?.let { put("deviceId", it) }
            ivVal?.let { put("iv", it) }
            dataVal?.let { put("data", it) }
        }
    )
}
