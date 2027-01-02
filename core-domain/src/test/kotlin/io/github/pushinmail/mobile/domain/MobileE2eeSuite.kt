package io.github.pushinmail.mobile.domain

import kotlin.io.encoding.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

private val mobileE2eeKnownSections = setOf(
    "schemaVersion",
    "protocol",
    "keyBase64",
    "vectors",
    "negativeCases"
)

internal fun runMobileE2eeSuite(fixture: JsonObject): Int {
    for (key in fixture.keys) {
        if (key !in mobileE2eeKnownSections) {
            fail("Unknown top-level section in mobile-e2ee.json: $key")
        }
    }
    val protocol = fixture.getValue("protocol").jsonObject
    assertEquals("protocol.version", COMPANION_FRAME_VERSION, protocol.getValue("version").jsonPrimitive.int)
    assertEquals("protocol.alg", COMPANION_FRAME_ALG, protocol.getValue("alg").jsonPrimitive.content)
    assertEquals("protocol.tagLengthBits", COMPANION_TAG_BYTES * 8, protocol.getValue("tagLengthBits").jsonPrimitive.int)
    assertEquals("protocol.aadTemplate", "v1:{deviceId}", protocol.getValue("aadTemplate").jsonPrimitive.content)
    assertEquals("protocol.maxEncryptedFrameBytes", COMPANION_MAX_FRAME_BYTES, protocol.getValue("maxEncryptedFrameBytes").jsonPrimitive.int)

    val cipher = JvmAesGcmCipher()
    val codec = CompanionFrameCodec(cipher)
    val payloadJson = Json { classDiscriminator = "type"; ignoreUnknownKeys = true }
    val key = Base64.Default.decode(fixture.getValue("keyBase64").jsonPrimitive.content)
    val vectors = fixture.getValue("vectors").jsonArray
    var count = 0

    for (entry in vectors) {
        val vec = entry.jsonObject
        val name = vec.getValue("name").jsonPrimitive.content
        val deviceId = vec.getValue("deviceId").jsonPrimitive.content
        val aad = vec.getValue("aad").jsonPrimitive.content
        val ivBase64 = vec.getValue("ivBase64").jsonPrimitive.content
        val iv = Base64.Default.decode(ivBase64)
        val plaintext = vec.getValue("plaintextJson").jsonPrimitive.content
        val ciphertextBase64 = vec.getValue("ciphertextBase64").jsonPrimitive.content
        val wireEnvelope = vec.getValue("wireEnvelope").jsonObject

        assertEquals("$name: aad", aad, buildCompanionAad(deviceId).decodeToString())
        val encrypted = cipher.seal(key, iv, aad.encodeToByteArray(), plaintext.encodeToByteArray())
        assertEquals("$name: ciphertext", ciphertextBase64, Base64.Default.encode(encrypted))

        val expectedWire = buildJsonObject {
            put("v", COMPANION_FRAME_VERSION)
            put("alg", COMPANION_FRAME_ALG)
            put("deviceId", deviceId)
            put("iv", ivBase64)
            put("data", ciphertextBase64)
        }
        assertEquals("$name: wireEnvelope", expectedWire, wireEnvelope)
        val frameJson = Json.encodeToString(JsonObject.serializer(), wireEnvelope)
        assertTrue("$name: frame size", frameJson.encodeToByteArray().size <= COMPANION_MAX_FRAME_BYTES)

        val expectedPayload = payloadJson.decodeFromString(CompanionPayload.serializer(), plaintext)
        val opened = codec.open(frameJson, deviceId, key)
        assertEquals("$name: open", CompanionFrameResult.Opened(deviceId, expectedPayload), opened)
        count++
    }

    val negative = fixture.getValue("negativeCases").jsonObject
    val sample = vectors[0].jsonObject
    val sampleDeviceId = sample.getValue("deviceId").jsonPrimitive.content
    val sampleWire = sample.getValue("wireEnvelope").jsonObject
    val sampleFrameJson = Json.encodeToString(JsonObject.serializer(), sampleWire)

    val wrongAadDeviceId = negative.getValue("wrongAadDeviceId").jsonPrimitive.content
    assertEquals(
        "negativeCases: wrongAadDeviceId",
        CompanionFrameResult.Rejected(CompanionRejectionReason.DEVICE_ID_MISMATCH),
        codec.open(sampleFrameJson, wrongAadDeviceId, key)
    )
    val swappedDeviceWire = JsonObject(sampleWire.toMutableMap().apply {
        put("deviceId", kotlinx.serialization.json.JsonPrimitive(wrongAadDeviceId))
    })
    assertEquals(
        "negativeCases: wrongAadCipher",
        CompanionFrameResult.Rejected(CompanionRejectionReason.DECRYPTION_FAILED),
        codec.open(Json.encodeToString(JsonObject.serializer(), swappedDeviceWire), wrongAadDeviceId, key)
    )
    count++

    val wrongKey = Base64.Default.decode(negative.getValue("wrongKeyBase64").jsonPrimitive.content)
    assertEquals(
        "negativeCases: wrongKeyBase64",
        CompanionFrameResult.Rejected(CompanionRejectionReason.DECRYPTION_FAILED),
        codec.open(sampleFrameJson, sampleDeviceId, wrongKey)
    )
    count++

    if (negative.getValue("tamperLastByte").jsonPrimitive.boolean) {
        val rawCt = Base64.Default.decode(sample.getValue("ciphertextBase64").jsonPrimitive.content)
        rawCt[rawCt.lastIndex] = (rawCt[rawCt.lastIndex].toInt() xor 1).toByte()
        val tamperedWire = JsonObject(sampleWire.toMutableMap().apply {
            put("data", kotlinx.serialization.json.JsonPrimitive(Base64.Default.encode(rawCt)))
        })
        assertEquals(
            "negativeCases: tamperLastByte",
            CompanionFrameResult.Rejected(CompanionRejectionReason.DECRYPTION_FAILED),
            codec.open(Json.encodeToString(JsonObject.serializer(), tamperedWire), sampleDeviceId, key)
        )
        count++
    }
    return count
}
