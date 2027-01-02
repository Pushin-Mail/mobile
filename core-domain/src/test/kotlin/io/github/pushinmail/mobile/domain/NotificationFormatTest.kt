package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFormatTest {
    @Test
    fun `notification format conformance suite passes`() {
        val count = runNotificationFormatSuite(loadConformanceJson("notification-format.json"))
        assertEquals(22, count)
    }

    @Test(expected = AssertionError::class)
    fun `notification format suite fails on unknown section`() {
        val fixture = loadConformanceJson("notification-format.json")
        runNotificationFormatSuite(JsonObject(fixture + ("extra" to JsonPrimitive(1))))
    }

    @Test
    fun `unpaired surrogates match JS UTF-16 length and TextEncoder UTF-8 bytes`() {
        val loneHigh = "\uD83D"
        val loneLow = "\uDE00"
        val reversed = "\uDE00\uD83D"
        val highThenAscii = "\uD83Da"
        val validPair = "\uD83D\uDE00"

        assertEquals(3, utf8ByteLength(loneHigh))
        assertEquals(3, utf8ByteLength(loneLow))
        assertEquals(6, utf8ByteLength(reversed))
        assertEquals(4, utf8ByteLength(highThenAscii))
        assertEquals(4, utf8ByteLength(validPair))

        assertEquals("a\u2026", truncateText("a\uD83D\uDE00b", 3))
        assertEquals("a\uD83Db", truncateText("a\uD83Db", 3))
        assertEquals("a\uD83D\u2026", truncateText("a\uD83Dbc", 3))
        assertEquals("a\uDE00b", truncateText("a\uDE00b", 3))
        assertEquals("a\uDE00\u2026", truncateText("a\uDE00bc", 3))

        assertEquals("a\uD83D", truncateUtf8Bytes("a\uD83D", 4))
        assertEquals("a\u2026", truncateUtf8Bytes("a\uD83Db", 4))
        assertEquals("\u2026", truncateUtf8Bytes("a\uD83D", 3))
        assertEquals("\uD83D", truncateUtf8Bytes("\uD83D", 3))
        assertEquals("a\uDE00", truncateUtf8Bytes("a\uDE00", 4))
        assertEquals("a\u2026", truncateUtf8Bytes("a\uDE00b", 4))
        assertEquals("a\uDE00b", truncateUtf8Bytes("a\uDE00b", 5))
        assertEquals("\uDE00\uD83D", truncateUtf8Bytes("\uDE00\uD83D", 6))
        assertEquals("\uDE00\u2026", truncateUtf8Bytes("\uDE00\uD83Da", 6))
    }

    @Test
    fun `escapeMarkupBounded metadata footer and composeBoundedMessage handle edge cases`() {
        assertEquals("a &amp; b &lt;c&gt;", escapeMarkup("a & b <c>"))
        assertEquals("a\u2026", escapeMarkupBounded("a<b", 5))
        assertEquals("a&lt;\u2026", escapeMarkupBounded("a<bc", 6))
        assertEquals("a&lt;b", escapeMarkupBounded("a<b", 6))
        assertEquals("a\u2026", escapeMarkupBounded("a\uD83D\uDE00b", 3))

        assertEquals(
            listOf("From: a@example.com", "To: b@example.com"),
            buildMetadataLines(NotificationMetadataPayload(sender = "a@example.com", to = "b@example.com"))
        )
        assertEquals(
            listOf("Reason: Urgent", "Type: WORK"),
            buildFooterLines(NotificationFooterPayload(reason = "Urgent", accountType = "WORK"))
        )
        assertEquals(
            emptyList<String>(),
            buildFooterLines(NotificationFooterPayload(reason = "Urgent", accountType = "WORK", includeReason = false, includeAccountType = false))
        )
        assertEquals(
            "H\n\n(No message body)\n\nF",
            composeBoundedMessage(header = "H", body = "   ", footer = "F")
        )
        assertEquals(
            "Fallback",
            buildEmailTitle(EmailTitlePayload(sender = "", title = "Fallback"))
        )
    }

    @Test
    fun `large inputs truncate efficiently`() {
        val large = "\uD83D\uDE00".repeat(25_000)
        val byChars = truncateText(large, 1000)
        assertTrue(byChars.length <= 1000)
        assertTrue(byChars.endsWith("\u2026"))
        val byBytes = truncateUtf8Bytes(large, 2000)
        assertTrue(utf8ByteLength(byBytes) <= 2000)
        assertTrue(byBytes.endsWith("\u2026"))
    }
}
