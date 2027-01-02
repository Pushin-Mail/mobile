package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail

private val knownRulesSections = setOf(
    "schemaVersion",
    "senderPatterns",
    "conversationPatterns",
    "keywords",
    "preRules",
    "quietHours"
)

private val knownQuietHoursSections = setOf("windows", "suppression")

internal fun runRulesSuite(fixture: JsonObject): Int {
    for (section in fixture.keys) {
        if (section !in knownRulesSections) {
            fail("Unknown rules fixture section: $section")
        }
    }
    var count = 0
    count += runSenderPatternVectors(fixture.getValue("senderPatterns").jsonArray)
    count += runConversationPatternVectors(fixture.getValue("conversationPatterns").jsonArray)
    count += runKeywordVectors(fixture.getValue("keywords").jsonArray)
    count += runPreRuleVectors(fixture.getValue("preRules").jsonArray)
    count += runQuietHoursVectors(fixture.getValue("quietHours").jsonObject)
    return count
}

private fun runSenderPatternVectors(vectors: JsonArray): Int {
    for (element in vectors) {
        val vector = element.jsonObject
        val name = vector.getValue("name").jsonPrimitive.content
        val patterns = decodeStringList(vector["patterns"])
        val expected = vector["expected"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
        val rawSender = vector.getValue("sender")
        val actual = if (rawSender is JsonObject) {
            matchesSenderPattern(decodeSenderObject(rawSender), patterns)
        } else {
            matchesSenderPattern(rawSender.jsonPrimitive.content, patterns)
        }
        assertEquals(name, expected, actual)
    }
    return vectors.size
}

private fun runConversationPatternVectors(vectors: JsonArray): Int {
    for (element in vectors) {
        val vector = element.jsonObject
        val name = vector.getValue("name").jsonPrimitive.content
        val conversation = decodeConversation(vector["conversation"])
        val patterns = decodeStringList(vector["patterns"])
        val expected = vector["expected"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
        assertEquals(name, expected, matchesConversationPattern(conversation, patterns))
    }
    return vectors.size
}

private fun runKeywordVectors(vectors: JsonArray): Int {
    for (element in vectors) {
        val vector = element.jsonObject
        val name = vector.getValue("name").jsonPrimitive.content
        val text = vector.getValue("text").jsonPrimitive.content
        val keywords = decodeStringList(vector["keywords"])
        val expected = vector["expected"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
        assertEquals(name, expected, matchesKeyword(text, keywords))
    }
    return vectors.size
}

private fun runPreRuleVectors(vectors: JsonArray): Int {
    for (element in vectors) {
        val vector = element.jsonObject
        val name = vector.getValue("name").jsonPrimitive.content
        val input = vector.getValue("input").jsonObject
        val settings = decodeSettings(vector["settings"] as? JsonObject)
        val actual = if (input["kind"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content == "batch") {
            evaluatePreRules(decodeBatch(input, settings.maxBodyLength), settings.rules)
        } else {
            evaluatePreRules(normalizeEnvelope(input, settings.maxBodyLength) { "fallback-id" }, settings.rules)
        }
        val expectedEl = vector["expected"]
        if (expectedEl == null || expectedEl is JsonNull) {
            assertNull(name, actual)
        } else {
            val expected = expectedEl.jsonObject
            assertNotNull(name, actual)
            assertEquals("$name: is_urgent", expected.getValue("is_urgent").jsonPrimitive.boolean, actual!!.isUrgent)
            assertEquals("$name: account_type", expected.getValue("account_type").jsonPrimitive.content, actual.accountType)
            assertEquals("$name: priority", expected.getValue("priority").jsonPrimitive.int, actual.priority)
            assertEquals("$name: matchedRule", expected.getValue("matchedRule").jsonPrimitive.content, actual.rule)
            assertEquals("$name: matchedPattern", expected.getValue("matchedPattern").jsonPrimitive.content, actual.pattern)
        }
    }
    return vectors.size
}

private fun runQuietHoursVectors(section: JsonObject): Int {
    for (sub in section.keys) {
        if (sub !in knownQuietHoursSections) {
            fail("Unknown quietHours fixture section: $sub")
        }
    }
    val windows = section.getValue("windows").jsonArray
    for (element in windows) {
        val vector = element.jsonObject
        val name = vector.getValue("name").jsonPrimitive.content
        val qhObj = vector.getValue("quietHours").jsonObject
        val quietHours = QuietHours(
            enabled = qhObj.getValue("enabled").jsonPrimitive.boolean,
            start = qhObj.getValue("start").jsonPrimitive.content,
            end = qhObj.getValue("end").jsonPrimitive.content,
            timezoneOffsetMinutes = qhObj.getValue("timezoneOffsetMinutes").jsonPrimitive.int
        )
        val nowMs = parseIsoToEpochMs(vector.getValue("nowIso").jsonPrimitive.content)
        val expected = vector.getValue("expected").jsonPrimitive.boolean
        assertEquals(name, expected, isWithinQuietHours(quietHours, nowMs))
    }

    val suppression = section.getValue("suppression").jsonArray
    for (element in suppression) {
        val vector = element.jsonObject
        val name = vector.getValue("name").jsonPrimitive.content
        val triage = vector.getValue("triageResult").jsonObject
        val meta = triage["_meta"] as? JsonObject
        val isUrgent = triage.getValue("is_urgent").jsonPrimitive.boolean
        val fromRule = (meta?.get("source") as? JsonPrimitive)?.content == "rule"
        val override = (meta?.get("quietHoursOverride") as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
        val settings = decodeSettings(vector["settings"] as? JsonObject)
        val nowMs = parseIsoToEpochMs(vector.getValue("nowIso").jsonPrimitive.content)
        val expected = vector.getValue("expected").jsonPrimitive.boolean
        assertEquals(name, expected, shouldSuppressForQuietHours(isUrgent, fromRule, override, settings.rules, nowMs))
    }
    return windows.size + suppression.size
}

internal fun decodeSenderObject(obj: JsonObject): SenderIdentity = SenderIdentity(
    id = (obj["id"] as? JsonPrimitive)?.content.orEmpty(),
    handle = (obj["handle"] as? JsonPrimitive)?.content.orEmpty(),
    displayName = (obj["displayName"] as? JsonPrimitive)?.content.orEmpty(),
    address = (obj["address"] as? JsonPrimitive)?.content.orEmpty()
)

internal fun decodeBatch(obj: JsonObject, maxBodyLength: Int): EnvelopeBatch {
    val messages = (obj["messages"] as? JsonArray).orEmpty().mapIndexed { idx, el ->
        normalizeEnvelope(el.jsonObject, maxBodyLength) { "msg-$idx" }
    }
    val contextMessages = (obj["contextMessages"] as? JsonArray).orEmpty().mapIndexed { idx, el ->
        normalizeEnvelope(el.jsonObject, maxBodyLength) { "ctx-$idx" }
    }
    return EnvelopeBatch(
        conversation = decodeConversation(obj["conversation"]) ?: Conversation(),
        messages = messages,
        contextMessages = contextMessages
    )
}
