package io.github.pushinmail.mobile.domain

import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConformancePinTest {
    private val version = Json.parseToJsonElement(readFixture("conformance-version.json").decodeToString()).jsonObject
    private val pins = version.getValue("files").jsonObject.mapValues { it.value.jsonPrimitive.content }

    @Test
    fun `every pinned file matches its digest`() {
        pins.forEach { (name, expected) -> assertEquals(name, expected, sha256(readFixture(name))) }
    }

    @Test
    fun `every manifest suite is pinned to one merged commit`() {
        val suites = Json.parseToJsonElement(readFixture("manifest.json").decodeToString()).jsonObject
            .getValue("suites").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(suites.toSet() + "manifest.json", pins.keys)
        assertTrue(Regex("[0-9a-f]{40}").matches(version.getValue("coreCommit").jsonPrimitive.content))
        assertTrue("status" !in version)
    }

    private fun readFixture(name: String): ByteArray =
        checkNotNull(javaClass.classLoader.getResourceAsStream(name)) { "Missing fixture $name" }.use { it.readBytes() }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
