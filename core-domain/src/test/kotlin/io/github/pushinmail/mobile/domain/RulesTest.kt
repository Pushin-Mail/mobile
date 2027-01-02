package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    @Test
    fun `conformance rules fixture passes every vector`() {
        val count = runRulesSuite(loadConformanceFixture("rules.json"))
        assertTrue("Expected non-zero rules vectors", count > 0)
    }

    @Test(expected = AssertionError::class)
    fun `rules suite fails on unknown top-level section`() {
        val fixture = loadConformanceFixture("rules.json")
        val withExtra = JsonObject(fixture + ("unexpectedSection" to buildJsonArray {}))
        runRulesSuite(withExtra)
    }

    @Test
    fun `js regex translator matches table of js semantics`() {
        for (case in jsRegexCases) {
            val compiled = compileJsRegex(case.pattern, case.flags)
            assertNotNull("${case.name}: failed to compile /${case.pattern}/${case.flags}", compiled)
            assertEquals(case.name, case.expected, compiled!!.test(case.text))
        }
    }

    @Test
    fun `invalid js syntax and flags are rejected and fall through to literal substring`() {
        val rejectedPatterns = listOf(
            "a++" to "",
            "a*+" to "",
            "a?+" to "",
            "a{1,2}+" to "",
            "a+?+" to "",
            "a+?{2}" to "",
            "^{1,3}a" to "",
            "[a|b]" to "v",
            "[a-]" to "v",
            "[a..]" to "v",
            "a$+" to "",
            "\\b?a" to "",
            "(?<=a)?b" to "",
            "(?=b)?a" to "u",
            "a|{2}" to "",
            "({2}a)" to "",
            "(?i)abc" to "",
            "(?i:abc)" to "",
            "(?>abc)" to "",
            "abc" to "ii",
            "abc" to "uv",
            "abc" to "x",
            "[unclosed" to "",
            "\\h" to "u",
            "a}" to "u",
            "\\p{Nope}" to "u",
            "[\\w-z]" to "u",
            "[a--b]" to "v"
        )
        for ((body, flags) in rejectedPatterns) {
            assertNull("Expected rejection for /$body/$flags", compileJsRegex(body, flags))
        }
        assertEquals("/a++/", matchesKeyword("literal /a++/ here", listOf("/a++/", "other")))
        assertEquals("/[unclosed/", matchesKeyword("has /[unclosed/ token", listOf("/[unclosed/")))
        assertNull(matchesKeyword("no match here", listOf("/(?i)no/")))
    }

    @Test
    fun `catastrophic or oversized regex input does not crash`() {
        val longInput = "a".repeat(50_000) + "target"
        assertEquals(null, matchesKeyword(longInput, listOf("/target/")))
        val nested = compileJsRegex("(a+)+b", "")
        assertNotNull(nested)
        assertEquals(false, nested!!.test("a".repeat(25)))
    }

    @Test
    fun `sender string overload and quiet hours handle edge cases`() {
        assertEquals("boss@example.com", matchesSenderPattern("Boss <boss@example.com>", listOf("boss@example.com")))
        assertEquals("handle:ops_team", matchesSenderPattern("@ops_team", listOf("handle:ops_team")))
        assertEquals("alice", matchesSenderPattern("Alice", listOf("alice")))

        val overnight = QuietHours(enabled = true, start = "23:00", end = "01:00", timezoneOffsetMinutes = -300)
        assertTrue(isWithinQuietHours(overnight, parseIsoToEpochMs("2026-01-01T04:00:00Z")))
        assertEquals(false, isWithinQuietHours(overnight, parseIsoToEpochMs("2026-01-01T03:59:00Z")))
        assertEquals(false, isWithinQuietHours(overnight, -1L))
        assertTrue(isWithinQuietHours(overnight.copy(timezoneOffsetMinutes = 60), -1L))
        assertTrue(isWithinQuietHours(overnight.copy(start = "18:00", end = "20:00"), -1L))
        assertEquals(false, isWithinQuietHours(overnight.copy(start = "25:00"), 0L))
        assertEquals(false, isWithinQuietHours(overnight.copy(start = "10:60"), 0L))
        assertEquals(false, isWithinQuietHours(null, 0L))
    }

    @Test
    fun `normalizeEnvelope handles malformed json and strips html`() {
        val malformed = Json.parseToJsonElement(
            """
            {
              "source": "not-an-object",
              "conversation": 42,
              "headers": { "X-Str": "ok", "X-Num": 7, "X-Bool": true, "X-Null": null, "X-Obj": {}, "X-Arr": [] },
              "labels": [" alpha ", "", 5, {}],
              "attachmentsMeta": [null, "bad", { "name": "a.txt", "mimeType": "text/plain", "durationSec": "12.5", "sizeBytes": true }],
              "quotedMessage": { "sender": "Alice <alice@example.com>", "text": "Prev", "messageId": "q1" },
              "bodyHtml": "<style>.x{}</style><p>Hello&nbsp;<b>World</b>&#33;&#x21;</p>",
              "signals": { "mentionsMe": 1, "isReplyToMe": 0, "attachmentTypes": ["audio", null] }
            }
            """.trimIndent()
        ) as JsonObject

        val env = normalizeEnvelope(malformed, maxBodyLength = 50) { "gen-1" }
        assertEquals("gen-1", env.id)
        assertEquals("email", env.source.kind)
        assertEquals("(No Subject)", env.subject)
        assertEquals(mapOf("X-Str" to "ok", "X-Num" to "7", "X-Bool" to "true"), env.headers)
        assertEquals(listOf("alpha", "5"), env.labels)
        assertEquals(1, env.attachmentsMeta.size)
        assertEquals(12.5, env.attachmentsMeta[0].durationSec!!, 0.0)
        assertNull(env.attachmentsMeta[0].sizeBytes)
        assertEquals("Alice <alice@example.com>", env.quotedMessage?.sender)
        assertEquals("Hello World !!", env.bodyText)
        assertTrue(env.signals.mentionsMe)
        assertEquals(false, env.signals.isReplyToMe)
        assertEquals(listOf("audio"), env.signals.attachmentTypes)

        val emptyBody = buildJsonObject {
            put("bodyText", "")
            put("body", "ignored-by-nullish")
        }
        assertEquals("", normalizeEnvelope(emptyBody) { "gen-2" }.bodyText)
    }
}
