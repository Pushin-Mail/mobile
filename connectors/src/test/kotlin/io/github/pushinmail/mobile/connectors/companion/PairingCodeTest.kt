package io.github.pushinmail.mobile.connectors.companion

import kotlin.io.encoding.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal const val TEST_TOKEN = "pmd_synthetic-pairing-token"
internal const val TEST_DEVICE = "dev_00000000000000000000000000000001"
internal val testKey = ByteArray(32) { it.toByte() }

internal fun pairingJson(vararg changes: Pair<String, String?>): String {
    val fields = linkedMapOf<String, String?>(
        "v" to "1",
        "type" to "\"pairing\"",
        "serverUrl" to "\"https://core.example.com\"",
        "deviceId" to "\"$TEST_DEVICE\"",
        "apiToken" to "\"$TEST_TOKEN\"",
        "e2eeKey" to "\"${Base64.Default.encode(testKey)}\""
    )
    fields.putAll(changes)
    return fields.filterValues { it != null }.entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" }
}

internal fun validCode(vararg changes: Pair<String, String?>): PairingCode =
    (parsePairingCode(pairingJson(*changes)) as PairingCodeResult.Valid).code

class PairingCodeTest {
    private fun problem(text: String) = (parsePairingCode(text) as? PairingCodeResult.Invalid)?.problem

    private fun problem(vararg changes: Pair<String, String?>) = problem(pairingJson(*changes))

    @Test
    fun `reads a valid code without exposing its secrets`() {
        val code = validCode("futureField" to "true")
        assertEquals("https://core.example.com", code.serverUrl)
        assertEquals("core.example.com", code.serverHost)
        assertEquals(TEST_DEVICE, code.deviceId)
        assertEquals(TEST_TOKEN, code.apiToken)
        assertArrayEquals(testKey, code.e2eeKey)
        assertEquals("https://ntfy.sh", code.pushServer.origin)
        assertFalse(parsePairingCode(pairingJson()).toString().contains(TEST_TOKEN))
    }

    @Test
    fun `normalizes the server origin`() {
        assertEquals("https://core.example.com", validCode("serverUrl" to "\"HTTPS://Core.Example.com:443/\"").serverUrl)
        assertEquals("https://core.example.com:8443", validCode("serverUrl" to "\"https://core.example.com:8443\"").serverUrl)
        assertEquals("https://[::1]:8443", validCode("serverUrl" to "\"https://[::1]:8443\"").serverUrl)
    }

    @Test
    fun `rejects codes of another kind, type or version`() {
        listOf("", "hello", "[]", "\"text\"", "{", "https://example.com", "x".repeat(5000), pairingJson("type" to null)).forEach {
            assertEquals(it, PairingCodeProblem.NOT_A_PAIRING_CODE, problem(it))
        }
        listOf("\"config-bundle\"", "\"PAIRING\"", "1", "null").forEach {
            assertEquals(it, PairingCodeProblem.WRONG_TYPE, problem("type" to it))
        }
        listOf("2", "\"1\"", "1.0", "true", "null", null).forEach {
            assertEquals("$it", PairingCodeProblem.UNSUPPORTED_VERSION, problem("v" to it))
        }
    }

    @Test
    fun `accepts only an https origin`() {
        listOf("http://core.example.com", "ftp://core.example.com").forEach {
            assertEquals(it, PairingCodeProblem.INSECURE_SERVER, problem("serverUrl" to "\"$it\""))
        }
        listOf(
            "", "core.example.com", "https://", "https://core.example.com/path", "https://core.example.com?x=1",
            "https://core.example.com/#x", "https://user:pass@core.example.com", "https://trusted.example@evil.example",
            "https://core example.com", "https://core.example.com:99999", "https:core.example.com"
        ).forEach { assertEquals(it, PairingCodeProblem.INVALID_SERVER, problem("serverUrl" to "\"$it\"")) }
    }

    @Test
    fun `rejects bad keys, tokens and device ids`() {
        listOf(0, 16, 31, 33).forEach {
            val key = Base64.Default.encode(ByteArray(it))
            assertEquals("$it bytes", PairingCodeProblem.INVALID_CREDENTIALS, problem("e2eeKey" to "\"$key\""))
        }
        listOf("\"not base64!\"", "7", null).forEach {
            assertEquals(PairingCodeProblem.INVALID_CREDENTIALS, problem("e2eeKey" to it))
        }
        listOf("\"\"", "\"short\"", "\"synthetic-token\\r\\nX-Evil: 1\"", null).forEach {
            assertEquals(PairingCodeProblem.INVALID_CREDENTIALS, problem("apiToken" to it))
        }
        listOf("\"\"", "\"../settings\"", "5", null).forEach {
            assertEquals(PairingCodeProblem.INVALID_CREDENTIALS, problem("deviceId" to it))
        }
    }

    @Test
    fun `builds a random topic on the suggested push server`() {
        val server = validCode("pushEndpointHint" to "\"https://ntfy.example.com/ignored?auth=QmVhcmVy&x=1\"").pushServer
        val first = server.newTopicUrl()
        assertTrue(first, Regex("https://ntfy\\.example\\.com/up[A-Za-z0-9]{12}\\?auth=QmVhcmVy").matches(first))
        assertNotEquals(first, server.newTopicUrl())
        assertTrue(Regex("https://ntfy\\.sh/up[A-Za-z0-9]{12}").matches(PushServer.default.newTopicUrl()))
        listOf("\"http://ntfy.example.com\"", "\"https://user@ntfy.example.com\"", "\"https://ntfy.example.com?auth=a%0Ab\"", "5").forEach {
            assertEquals(it, PairingCodeProblem.INVALID_PUSH_SERVER, problem("pushEndpointHint" to it))
        }
    }
}
