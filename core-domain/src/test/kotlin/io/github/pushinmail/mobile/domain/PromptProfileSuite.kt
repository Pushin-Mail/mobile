package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

private val promptProfileKnownSections = setOf(
    "schemaVersion",
    "normalize",
    "decisionProjection",
    "composePrompt",
    "legacyPrompt"
)

internal fun runPromptProfileSuite(fixture: JsonObject): Int {
    for (key in fixture.keys) {
        if (key !in promptProfileKnownSections) {
            fail("Unknown top-level section in prompt-profile.json: $key")
        }
    }
    var count = 0
    for (entry in fixture.getValue("normalize").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        val input = c["input"]
        val expected = c.getValue("expected").jsonObject
        val actual = normalizePromptProfile(input)
        assertEquals(name, expected.getValue("id").jsonPrimitive.content, actual.id)
        assertEquals(name, expected.getValue("name").jsonPrimitive.content, actual.name)
        expected["categoryIds"]?.let { ids ->
            assertEquals(name, ids.jsonArray.map { it.jsonPrimitive.content }, actual.categories.map { it.id })
        }
        expected["categories"]?.let { cats ->
            val expectedCats = cats.jsonArray.map { it.jsonObject }
            assertEquals(name, expectedCats.size, actual.categories.size)
            for (i in expectedCats.indices) {
                val exp = expectedCats[i]
                val act = actual.categories[i]
                assertEquals(name, exp.getValue("id").jsonPrimitive.content, act.id)
                assertEquals(name, exp.getValue("priority").jsonPrimitive.int, act.priority)
                assertEquals(name, exp.getValue("notify").jsonPrimitive.content, act.notify)
                assertEquals(name, exp.getValue("enabled").jsonPrimitive.boolean, act.enabled)
            }
        }
        count++
    }
    for (entry in fixture.getValue("decisionProjection").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        val profile = normalizePromptProfile(c["profile"])
        val expected = c.getValue("expected").jsonObject
        val actual = projectForDecisionModel(profile)
        assertEquals(name, expected.getValue("labels").jsonArray.map { it.jsonPrimitive.content }, actual.labels)
        val expectedPriorities = expected.getValue("priorities").jsonObject.mapValues { it.value.jsonPrimitive.int }
        assertEquals(name, expectedPriorities, actual.priorities)
        assertEquals(name, expected.getValue("exclusions").jsonArray.map { it.jsonPrimitive.content }, actual.exclusions)
        count++
    }
    for (entry in fixture.getValue("composePrompt").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        val profileEl = c["profile"]
        val profile = if (profileEl == null || profileEl is JsonNull) null else normalizePromptProfile(profileEl)
        val input = parseTestPromptInput(c.getValue("input").jsonObject)
        val settings = parseTestPromptSettings(c["settings"]?.jsonObject)
        val actual = composePrompt(profile, input, settings)
        for (part in c.getValue("includes").jsonArray) {
            val substr = part.jsonPrimitive.content
            assertTrue("$name: missing $substr", substr in actual)
        }
        for (part in c.getValue("excludes").jsonArray) {
            val substr = part.jsonPrimitive.content
            assertFalse("$name: unexpected $substr", substr in actual)
        }
        c["orderedSubstrings"]?.jsonArray?.let { ordered ->
            var lastIndex = -1
            for (part in ordered) {
                val substr = part.jsonPrimitive.content
                val idx = actual.indexOf(substr)
                assertTrue("$name: ordering failed for $substr", idx > lastIndex)
                lastIndex = idx
            }
        }
        count++
    }
    for (entry in fixture.getValue("legacyPrompt").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        val template = c.getValue("template").jsonPrimitive.content
        val input = parseTestPromptInput(c.getValue("input").jsonObject)
        val settings = parseTestPromptSettings(c["settings"]?.jsonObject)
        val expected = c.getValue("expected").jsonPrimitive.content
        assertEquals(name, expected, renderLegacyPrompt(template, input, settings))
        count++
    }
    return count
}

internal fun parseTestPromptSettings(obj: JsonObject?): PromptSettings {
    if (obj == null) return PromptSettings()
    return PromptSettings(
        sensitivity = obj["sensitivity"]?.jsonPrimitive?.content,
        summarize = obj["summarize"]?.jsonPrimitive?.booleanOrNull ?: true,
        defaultPriority = obj["defaultPriority"]?.jsonPrimitive?.content?.toIntOrNull()
    )
}

private fun parseTestPromptInput(obj: JsonObject): PromptInput {
    val isBatch = obj["kind"]?.jsonPrimitive?.content == "batch" || obj["messages"] is JsonArray
    return if (isBatch) {
        PromptInput.Batch(
            EnvelopeBatch(
                source = parseTestSource(obj["source"]?.jsonObject),
                conversation = parseTestConversation(obj["conversation"]?.jsonObject),
                contextMessages = obj["contextMessages"]?.jsonArray?.map { parseTestEnvelope(it.jsonObject) } ?: emptyList(),
                messages = obj["messages"]?.jsonArray?.map { parseTestEnvelope(it.jsonObject) } ?: emptyList()
            )
        )
    } else {
        PromptInput.Single(parseTestEnvelope(obj))
    }
}

private fun parseTestEnvelope(obj: JsonObject): MessageEnvelope {
    val senderElement = obj["sender"] ?: obj["from"]
    val sender = when (senderElement) {
        is JsonObject -> SenderIdentity(
            id = senderElement.stringOrEmpty("id"),
            handle = senderElement.stringOrEmpty("handle"),
            displayName = senderElement.stringOrEmpty("displayName"),
            address = senderElement.stringOrEmpty("address")
        )
        null, is JsonNull -> SenderIdentity()
        else -> parseSenderIdentity(senderElement.jsonPrimitive.content)
    }
    val quotedObj = obj["quotedMessage"] as? JsonObject
    val quoted = quotedObj?.let {
        QuotedMessage(
            sender = it.stringOrEmpty("sender"),
            text = it.stringOrEmpty("text"),
            messageId = it.stringOrEmpty("messageId")
        )
    }
    val signalsObj = obj["signals"] as? JsonObject
    val signals = if (signalsObj != null) {
        MessageSignals(
            isDirectMessage = signalsObj["isDirectMessage"]?.jsonPrimitive?.booleanOrNull == true,
            mentionsMe = signalsObj["mentionsMe"]?.jsonPrimitive?.booleanOrNull == true,
            isReplyToMe = signalsObj["isReplyToMe"]?.jsonPrimitive?.booleanOrNull == true,
            isSystemEvent = signalsObj["isSystemEvent"]?.jsonPrimitive?.booleanOrNull == true
        )
    } else {
        MessageSignals()
    }
    val attachments = obj["attachmentsMeta"]?.jsonArray?.map { el ->
        val a = el.jsonObject
        AttachmentMeta(
            name = a.stringOrEmpty("name"),
            mimeType = a.stringOrEmpty("mimeType"),
            durationSec = a["durationSec"]?.jsonPrimitive?.content?.toDoubleOrNull(),
            sizeBytes = a["sizeBytes"]?.jsonPrimitive?.content?.toDoubleOrNull()
        )
    } ?: emptyList()
    return MessageEnvelope(
        source = parseTestSource(obj["source"]?.jsonObject),
        conversation = parseTestConversation(obj["conversation"]?.jsonObject),
        sender = sender,
        to = obj.stringOrEmpty("to"),
        subject = obj.stringOrEmpty("subject"),
        date = obj.stringOrEmpty("date"),
        labels = obj["labels"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList(),
        bodyText = obj.stringOrEmpty("bodyText").ifEmpty { obj.stringOrEmpty("body") },
        quotedMessage = quoted,
        attachmentsMeta = attachments,
        signals = signals
    )
}

internal fun parseTestSource(obj: JsonObject?): MessageSource =
    if (obj == null) MessageSource() else MessageSource(
        kind = obj.stringOrEmpty("kind").ifEmpty { "email" },
        provider = obj.stringOrEmpty("provider").ifEmpty { "email" }
    )

private fun parseTestConversation(obj: JsonObject?): Conversation =
    if (obj == null) Conversation() else Conversation(
        id = obj.stringOrEmpty("id"),
        type = obj.stringOrEmpty("type"),
        name = obj.stringOrEmpty("name")
    )

private fun JsonObject.stringOrEmpty(key: String): String {
    val element: JsonElement? = this[key]
    return if (element == null || element is JsonNull) "" else element.jsonPrimitive.content
}
