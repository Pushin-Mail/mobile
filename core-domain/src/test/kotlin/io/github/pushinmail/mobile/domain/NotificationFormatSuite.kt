package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

private val notificationFormatKnownSections = setOf(
    "schemaVersion",
    "truncateText",
    "truncateUtf8Bytes",
    "formatShortSender",
    "buildEmailTitle",
    "composeBoundedMessage"
)

internal fun runNotificationFormatSuite(fixture: JsonObject): Int {
    for (key in fixture.keys) {
        if (key !in notificationFormatKnownSections) {
            fail("Unknown top-level section in notification-format.json: $key")
        }
    }
    var count = 0
    for (entry in fixture.getValue("truncateText").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        assertEquals(
            name,
            c.getValue("expected").jsonPrimitive.content,
            truncateText(c.getValue("text").jsonPrimitive.content, c.getValue("maxLength").jsonPrimitive.int)
        )
        count++
    }
    for (entry in fixture.getValue("truncateUtf8Bytes").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        val maxBytes = c.getValue("maxBytes").jsonPrimitive.int
        val actual = truncateUtf8Bytes(c.getValue("text").jsonPrimitive.content, maxBytes)
        assertEquals(name, c.getValue("expected").jsonPrimitive.content, actual)
        assertTrue("$name: byte budget", utf8ByteLength(actual) <= maxBytes)
        count++
    }
    for (entry in fixture.getValue("formatShortSender").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        assertEquals(
            name,
            c.getValue("expected").jsonPrimitive.content,
            formatShortSender(c.getValue("sender").jsonPrimitive.content)
        )
        count++
    }
    for (entry in fixture.getValue("buildEmailTitle").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        val payloadObj = c.getValue("payload").jsonObject
        val payload = EmailTitlePayload(
            sender = payloadObj["sender"]?.jsonPrimitive?.content ?: "",
            subject = payloadObj["subject"]?.jsonPrimitive?.content ?: "",
            title = payloadObj["title"]?.jsonPrimitive?.content ?: ""
        )
        val maxLength = c["maxLength"]?.jsonPrimitive?.int ?: 120
        assertEquals(name, c.getValue("expected").jsonPrimitive.content, buildEmailTitle(payload, maxLength))
        count++
    }
    for (entry in fixture.getValue("composeBoundedMessage").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        val input = c.getValue("input").jsonObject
        val actual = composeBoundedMessage(
            header = input["header"]?.jsonPrimitive?.content ?: "",
            body = input["body"]?.jsonPrimitive?.content ?: "",
            footer = input["footer"]?.jsonPrimitive?.content ?: "",
            maxLength = input["maxLength"]?.jsonPrimitive?.int,
            maxBytes = input["maxBytes"]?.jsonPrimitive?.int
        )
        assertEquals(name, c.getValue("expected").jsonPrimitive.content, actual)
        count++
    }
    return count
}
