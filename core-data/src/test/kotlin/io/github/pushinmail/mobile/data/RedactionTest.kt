package io.github.pushinmail.mobile.data

import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.secrets.describeSafely
import io.github.pushinmail.mobile.data.secrets.redactSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RedactionTest {
    private val secret = "synthetic-S3cret_value"

    @Test
    fun `removes secrets from every shape that reaches logs`() {
        listOf(
            "Authorization: Bearer $secret",
            "authorization=$secret",
            "{\"refresh_token\": \"$secret\", \"e2eeKey\":\"$secret\"}",
            "{\"appPassword\":\"with \\\" quote $secret\"}",
            "https://example.com/cb?code=$secret&state=1",
            "https://example.com/v1?key=$secret",
            "https://user:$secret@example.com/",
            "A1 LOGIN \"user@example.com\" \"$secret\"",
            "A1 AUTHENTICATE XOAUTH2 $secret",
            "client_secret=$secret",
            "password: $secret",
            "password='$secret'",
            "token=\"$secret\"",
            "secret = 'with \\' quote $secret'",
            "Zoho-oauthtoken $secret",
            "invalid key sk-$secret",
            "refused pmd_$secret",
            "https://ntfy.example.com/topic?auth=$secret"
        ).forEach { text -> assertFalse(text, redactSecrets(text).contains(secret)) }
    }

    @Test
    fun `hides push topics but keeps their host`() {
        assertEquals("https://ntfy.sh/[redacted]/ws", redactSecrets("https://ntfy.sh/upSynthetic000/ws"))
    }

    @Test
    fun `keeps useful text and bounds causes`() {
        assertEquals("HTTP 401 from imap.example.com", redactSecrets("HTTP 401 from imap.example.com"))
        val error = IllegalStateException("sync failed", RuntimeException("token=$secret"))
        assertEquals("IllegalStateException: sync failed <- RuntimeException: token=[redacted]", describeSafely(error))
        assertEquals("SecretValue([redacted])", SecretValue.ofText(secret).toString())
    }
}
