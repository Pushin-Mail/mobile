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
        data class Case(val name: String, val pattern: String, val flags: String, val text: String, val expected: Boolean)

        val cases = listOf(
            Case("dollar without m rejects trailing newline", "^foo$", "", "foo\n", false),
            Case("dollar without m matches exact end", "^foo$", "", "foo", true),
            Case("dollar with m matches before newline", "^foo$", "m", "bar\nfoo\nbaz", true),
            Case("caret with m matches after cr", "^foo$", "m", "bar\rfoo", true),
            Case("dot without s excludes newline", "a.b", "", "a\nb", false),
            Case("dot without s matches u0085", "a.b", "", "a\u0085b", true),
            Case("dot with s matches newline", "a.b", "s", "a\nb", true),
            Case("literal bracket in class without v", "[a[b]", "", "[", true),
            Case("literal ampersands in class without v", "[a&&b]", "", "&", true),
            Case("unicode space matches nbsp", "\\s", "", "\u00A0", true),
            Case("unicode space matches ideographic space", "\\s", "", "\u3000", true),
            Case("unicode non-space excludes nbsp", "\\S", "", "\u00A0", false),
            Case("mixed negated space class matches space", "[^a\\S]", "", "\u00A0", true),
            Case("mixed negated space class excludes a", "[^a\\S]", "", "a", false),
            Case("mixed positive space class matches a", "[a\\S]", "", "a", true),
            Case("mixed positive space class excludes nbsp", "[a\\S]", "", "\u00A0", false),
            Case("dotall idiom matches newline", "[\\s\\S]", "", "\n", true),
            Case("negated dotall idiom matches nothing", "[^\\s\\S]", "", "a", false),
            Case("empty negated class matches newline", "[^]", "", "\n", true),
            Case("empty class matches nothing", "[]", "", "a", false),
            Case("ascii digit rejects arabic-indic digit with u flag", "^\\d+$", "u", "\u0661\u0662", false),
            Case("ascii word rejects accented letter with u flag", "^\\w+$", "u", "caf\u00E9", false),
            Case("unicode ignore case matches accented letter with iu", "caf\u00E9", "iu", "CAF\u00C9", true),
            Case("ascii boundary treats accented letter as non-word", "\\bfoo\\b", "u", "\u00E9foo\u00E9", true),
            Case("named group with underscore and backref", "(?<_tag>ab)-\\k<_tag>", "", "ab-ab", true),
            Case("named group mismatch", "(?<_tag>ab)-\\k<_tag>", "", "ab-cd", false),
            Case("sticky flag matches at index 0", "foo", "y", "foobar", true),
            Case("sticky flag rejects later index", "bar", "y", "foobar", false),
            Case("global flag finds match", "bar", "g", "foobar", true),
            Case("d flag accepted", "foo", "d", "foo", true),
            Case("backspace escape inside class", "[\\b]", "", "\u0008", true),
            Case("unicode code point escape", "\\u{1F600}", "u", "\uD83D\uDE00", true),
            Case("v mode intersection class", "[[a-z]&&[d-f]]", "v", "e", true),
            Case("v mode intersection excludes outside", "[[a-z]&&[d-f]]", "v", "a", false),
            Case("lazy quantifier matches", "a+?", "", "aaa", true),
            Case("lazy optional quantifier matches", "a??b", "", "b", true)
        )

        for (case in cases) {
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
            "(?i)abc" to "",
            "(?i:abc)" to "",
            "(?>abc)" to "",
            "\\Qabc\\E" to "",
            "\\Aabc" to "",
            "abc\\Z" to "",
            "\\h" to "",
            "abc" to "ii",
            "abc" to "uv",
            "abc" to "x",
            "[unclosed" to ""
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
