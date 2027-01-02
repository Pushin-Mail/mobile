package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class JsTextTest {
    @Test
    fun `numbers print as javascript prints them`() {
        mapOf(
            0.0 to "0",
            -0.0 to "0",
            5.0 to "5",
            1.5 to "1.5",
            0.00001 to "0.00001",
            0.000001 to "0.000001",
            0.00000015 to "1.5e-7",
            12345678.5 to "12345678.5",
            10000000.0 to "10000000",
            1.5e21 to "1.5e+21",
            -2.5e-5 to "-0.000025"
        ).forEach { (value, expected) -> assertEquals(expected, formatJsNumber(value)) }
    }

    @Test
    fun `trim removes only javascript whitespace`() {
        assertEquals("a", "\uFEFF\u3000 a\n".jsTrim())
        assertEquals("\u0085a\u001F", "\u0085a\u001F".jsTrim())
    }

    @Test
    fun `quoted string senders keep their original text`() {
        listOf("<alice@example.com>", "Bob<b@example.com>").forEach { sender ->
            val raw = buildJsonObject {
                putJsonObject("quotedMessage") {
                    put("sender", " $sender ")
                    put("text", "hi")
                }
            }
            assertEquals(sender, normalizeEnvelope(raw) { "id" }.quotedMessage?.sender)
        }
    }

    @Test
    fun `quoted sender objects use only the normalized names`() {
        val raw = buildJsonObject {
            putJsonObject("quotedMessage") {
                putJsonObject("sender") {
                    put("handle", "@ann")
                    put("name", "Ann")
                    put("email", "ann@example.com")
                }
                put("text", "hi")
            }
        }
        assertEquals("@ann", normalizeEnvelope(raw) { "id" }.quotedMessage?.sender)
    }

    @Test
    fun `a zero in the last place for an id is kept`() {
        val raw = buildJsonObject { put("message_id", 0) }
        assertEquals("0", normalizeEnvelope(raw) { "fallback" }.id)
    }
}
