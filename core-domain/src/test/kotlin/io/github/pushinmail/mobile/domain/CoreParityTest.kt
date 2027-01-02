package io.github.pushinmail.mobile.domain

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MAX_DIFFERENCES_SHOWN = 5

private val envelopeJson = Json { encodeDefaults = true }

class CoreParityTest {
    @Test
    fun `generated cases give the same result as Core`() {
        val seen = sortedMapOf<String, Int>()
        val differences = sortedMapOf<String, MutableList<String>>()
        File(checkNotNull(System.getProperty("parityCases"))).forEachLine { line ->
            val case = Json.parseToJsonElement(line).jsonObject
            val name = case.getValue("name").jsonPrimitive.content
            val expected = comparable(case.getValue("expected"))
            val actual = runCatching { comparable(kotlinResult(name, case.getValue("input").jsonObject)) }
                .getOrElse { JsonPrimitive("threw $it") }
            seen.merge(name, 1, Int::plus)
            if (actual != expected) {
                differences.getOrPut(name) { mutableListOf() } += "input ${case["input"]}\n" + difference(expected, actual)
            }
        }
        println("Compared ${seen.values.sum()} cases: $seen")
        assertTrue("No cases to compare", seen.isNotEmpty())
        assertTrue(report(differences), differences.isEmpty())
    }
}

private fun report(differences: Map<String, List<String>>): String = differences.entries.joinToString("\n\n") { (name, found) ->
    val shortest = found.sortedBy { it.length }.take(MAX_DIFFERENCES_SHOWN)
    "$name: ${found.size} differences\n" + shortest.joinToString("\n")
}

private fun difference(expected: JsonElement, actual: JsonElement): String {
    if (expected !is JsonObject || actual !is JsonObject) return "  Core   $expected\n  Kotlin $actual"
    val keys = (expected.keys + actual.keys).filter { expected[it] != actual[it] }
    return keys.joinToString("\n") { "  Core   $it ${expected[it]}\n  Kotlin $it ${actual[it]}" }
}

private fun kotlinResult(name: String, input: JsonObject): JsonElement = when (name) {
    "keyword" -> JsonPrimitive(matchesKeyword(input.text("text"), input.strings("keywords")))
    "senderPattern" -> JsonPrimitive(
        when (val sender = input.getValue("sender")) {
            is JsonObject -> matchesSenderPattern(decodeSenderObject(sender), input.strings("patterns"))
            else -> matchesSenderPattern(sender.jsonPrimitive.content, input.strings("patterns"))
        }
    )
    "conversationPattern" ->
        JsonPrimitive(matchesConversationPattern(decodeConversation(input["conversation"]), input.strings("patterns")))
    "preRules" -> verdictJson(evaluatePreRules(input.envelope(), decodeRuleSet(input.getValue("rules").jsonObject)))
    "preRulesBatch" -> verdictJson(
        evaluatePreRules(decodeBatch(input, input.number("maxBodyLength")), decodeRuleSet(input.getValue("rules").jsonObject))
    )
    "quietHours" -> JsonPrimitive(
        isWithinQuietHours(decodeRuleSet(input).quietHours, input.getValue("nowMs").jsonPrimitive.long)
    )
    "envelope" -> envelopeJson.encodeToJsonElement(MessageEnvelope.serializer(), input.envelope())
    "stripHtml" -> JsonPrimitive(stripHtml(input.text("html")))
    "truncateText" -> JsonPrimitive(truncateText(input.text("text"), input.number("max")))
    "truncateUtf8Bytes" -> JsonPrimitive(truncateUtf8Bytes(input.text("text"), input.number("max")))
    "escapeMarkupBounded" -> JsonPrimitive(escapeMarkupBounded(input.text("text"), input.number("max")))
    "shortSender" -> JsonPrimitive(formatShortSender(input.text("sender")))
    "emailTitle" -> JsonPrimitive(
        buildEmailTitle(
            EmailTitlePayload(sender = input.text("sender"), subject = input.text("subject"), title = input.text("title")),
            input.number("max")
        )
    )
    "boundedMessage" -> JsonPrimitive(
        composeBoundedMessage(
            header = input.text("header"),
            body = input.text("body"),
            footer = input.text("footer"),
            maxLength = input["maxLength"]?.jsonPrimitive?.int,
            maxBytes = input["maxBytes"]?.jsonPrimitive?.int
        )
    )
    "prompt" -> JsonPrimitive(
        composePrompt(input.profile(), PromptInput.Single(input.envelope()), input.promptSettings())
    )
    "promptBatch" -> JsonPrimitive(
        composePrompt(
            input.profile(),
            PromptInput.Batch(decodeBatch(input, 2000).copy(source = parseTestSource(input.getValue("source").jsonObject))),
            input.promptSettings()
        )
    )
    "legacyPrompt" -> JsonPrimitive(
        renderLegacyPrompt(input.text("template"), PromptInput.Single(input.envelope()), input.promptSettings())
    )
    else -> error("Unknown comparison $name")
}

private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

private fun JsonObject.number(key: String): Int = getValue(key).jsonPrimitive.int

private fun JsonObject.strings(key: String): List<String> = getValue(key).jsonArray.map { it.jsonPrimitive.content }

private fun JsonObject.envelope(): MessageEnvelope =
    normalizeEnvelope(getValue("message").jsonObject, this["maxBodyLength"]?.jsonPrimitive?.int ?: 2000) { "fallback" }

private fun JsonObject.profile(): PromptProfile? =
    get("profile")?.takeUnless { it is JsonNull }?.let(::normalizePromptProfile)

private fun JsonObject.promptSettings(): PromptSettings = parseTestPromptSettings(getValue("settings").jsonObject)

private fun verdictJson(verdict: RuleVerdict?): JsonElement = if (verdict == null) {
    JsonNull
} else {
    buildJsonObject {
        put("is_urgent", verdict.isUrgent)
        put("account_type", verdict.accountType)
        put("priority", verdict.priority)
        put("reason", verdict.reason)
        put("summary", verdict.summary)
        put("matchedRule", verdict.rule)
        put("matchedPattern", verdict.pattern)
    }
}

private fun comparable(element: JsonElement): JsonElement = when (element) {
    is JsonObject -> JsonObject(element.filterValues { it !is JsonNull }.mapValues { comparable(it.value) })
    is JsonArray -> JsonArray(element.map(::comparable))
    is JsonPrimitive -> when {
        element.isString || element is JsonNull || element.booleanOrNull != null -> element
        else -> JsonPrimitive(element.content.toDouble())
    }
}
