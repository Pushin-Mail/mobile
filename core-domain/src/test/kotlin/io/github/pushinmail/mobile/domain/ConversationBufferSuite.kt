package io.github.pushinmail.mobile.domain

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail

private val knownBufferSections = setOf(
    "schemaVersion",
    "batchModes",
    "structuralFilters",
    "lifecycleScenarios"
)

internal fun runConversationBufferSuite(fixture: JsonObject): Int {
    for (section in fixture.keys) {
        if (section !in knownBufferSections) {
            fail("Unknown conversation-buffer fixture section: $section")
        }
    }
    var count = 0
    count += runBatchModeVectors(fixture.getValue("batchModes").jsonArray)
    count += runStructuralFilterVectors(fixture.getValue("structuralFilters").jsonArray)
    count += runLifecycleScenarios(fixture.getValue("lifecycleScenarios").jsonArray)
    return count
}

private fun runBatchModeVectors(vectors: JsonArray): Int {
    for (element in vectors) {
        val vector = element.jsonObject
        val name = vector.getValue("name").jsonPrimitive.content
        val envelope = normalizeEnvelope(vector.getValue("envelope").jsonObject) { "env-id" }
        val config = decodeBufferConfig(vector["config"] as? JsonObject)
        val expected = when (vector.getValue("expected").jsonPrimitive.content) {
            "immediate" -> BatchMode.IMMEDIATE
            "buffered" -> BatchMode.BUFFERED
            else -> error("Unexpected batch mode in $name")
        }
        assertEquals(name, expected, resolveBatchMode(envelope, config))
    }
    return vectors.size
}

private fun runStructuralFilterVectors(vectors: JsonArray): Int {
    for (element in vectors) {
        val vector = element.jsonObject
        val name = vector.getValue("name").jsonPrimitive.content
        val envelope = normalizeEnvelope(vector.getValue("envelope").jsonObject) { "env-id" }
        val config = decodeBufferConfig(vector["config"] as? JsonObject)
        val settings = decodeSettings(vector["settings"] as? JsonObject)
        val stateObj = vector["state"] as? JsonObject
        val arrivals = (stateObj?.get("recentArrivalTimes") as? JsonArray)
            .orEmpty()
            .map { it.jsonPrimitive.long }
        val nowMs = vector.getValue("nowMs").jsonPrimitive.long
        val expected = vector.getValue("expected").jsonObject
        val actual = evaluateStructuralFilter(envelope, config, settings.rules, arrivals, nowMs)
        assertEquals("$name: drop", expected.getValue("drop").jsonPrimitive.boolean, actual.drop)
        assertEquals(
            "$name: reason",
            expected["reason"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content,
            actual.reason
        )
        assertEquals(
            "$name: directTrigger",
            expected.getValue("directTrigger").jsonPrimitive.boolean,
            actual.directTrigger
        )
    }
    return vectors.size
}

private fun runLifecycleScenarios(scenarios: JsonArray): Int = runBlocking {
    for (element in scenarios) {
        val scenario = element.jsonObject
        val name = scenario.getValue("name").jsonPrimitive.content
        val configObj = scenario["config"] as? JsonObject
        val config = decodeBufferConfig(configObj)
        val settings = decodeSettings(configObj?.get("settings") as? JsonObject)
        var clock = 0L
        var claimCounter = 0
        val storage = FakeConversationBufferStorage()
        val buffer = ConversationBuffer(
            storage = storage,
            config = config,
            now = { clock },
            newClaimId = { "claim-${++claimCounter}" },
            onFlush = {}
        )
        val keyAliases = mutableMapOf<String, String>()
        var msgCounter = 0

        for (stepElement in scenario.getValue("steps").jsonArray) {
            val step = stepElement.jsonObject
            clock = step.getValue("atMs").jsonPrimitive.long
            when (val op = step.getValue("op").jsonPrimitive.content) {
                "ingest" -> {
                    val envelope = normalizeEnvelope(step.getValue("envelope").jsonObject) { "id-${++msgCounter}" }
                    val jsKey = "default:default:conv:${envelope.accountId}:${envelope.conversation.id}"
                    keyAliases[jsKey] = conversationKey(envelope.accountId, envelope.conversation.id)
                    val expect = step.getValue("expect").jsonObject
                    val result = buffer.ingest(envelope, settings)
                    assertIngestResult(name, result, expect)
                }
                "flushDue" -> {
                    val expect = step.getValue("expect").jsonObject
                    val flushed = buffer.flushDue()
                    assertEquals("$name: batchCount", expect.getValue("batchCount").jsonPrimitive.int, flushed.size)
                    expect["messageIds"]?.jsonArray?.let { ids ->
                        assertEquals(
                            "$name: messageIds",
                            ids.map { it.jsonPrimitive.content },
                            flushed.first().messages.map { it.messageId }
                        )
                    }
                    expect["contextMessageIds"]?.jsonArray?.let { ids ->
                        assertEquals(
                            "$name: contextMessageIds",
                            ids.map { it.jsonPrimitive.content },
                            flushed.first().contextMessages.map { it.messageId }
                        )
                    }
                }
                "recordAlert" -> {
                    val rawKey = step.getValue("key").jsonPrimitive.content
                    val resolvedKey = keyAliases[rawKey] ?: rawKey
                    buffer.recordAlert(resolvedKey, step.getValue("priority").jsonPrimitive.int)
                }
                "shouldSuppressAlert" -> {
                    val rawKey = step.getValue("key").jsonPrimitive.content
                    val resolvedKey = keyAliases[rawKey] ?: rawKey
                    val expect = step.getValue("expect").jsonObject
                    val decision = buffer.alertCooldown(resolvedKey, step.getValue("priority").jsonPrimitive.int)
                    assertEquals("$name: suppressed", expect.getValue("suppressed").jsonPrimitive.boolean, decision.suppressed)
                    assertEquals("$name: escalated", expect.getValue("escalated").jsonPrimitive.boolean, decision.escalated)
                }
                else -> fail("Unknown lifecycle op in $name: $op")
            }
        }
    }
    scenarios.size
}

private fun assertIngestResult(scenarioName: String, result: IngestResult, expect: JsonObject) {
    when (val action = expect.getValue("action").jsonPrimitive.content) {
        "bypass" -> assertEquals("$scenarioName: action", IngestResult.Bypassed, result)
        "dropped" -> {
            val dropped = result as? IngestResult.Dropped
            assertNotNull("$scenarioName: expected Dropped but got $result", dropped)
            expect["reason"]?.jsonPrimitive?.content?.let {
                assertEquals("$scenarioName: reason", it, dropped!!.reason)
            }
        }
        "buffered" -> {
            val buffered = result as? IngestResult.Buffered
            assertNotNull("$scenarioName: expected Buffered but got $result", buffered)
            expect["pendingCount"]?.jsonPrimitive?.int?.let {
                assertEquals("$scenarioName: pendingCount", it, buffered!!.pendingCount)
            }
            expect["nextFlushAt"]?.jsonPrimitive?.long?.let {
                assertEquals("$scenarioName: nextFlushAt", it, buffered!!.nextFlushAt)
            }
        }
        "flushed" -> {
            val flushed = result as? IngestResult.Flushed
            assertNotNull("$scenarioName: expected Flushed but got $result", flushed)
            expect["reason"]?.jsonPrimitive?.content?.let {
                assertEquals("$scenarioName: reason", it, flushed!!.reason)
            }
            expect["messageIds"]?.jsonArray?.let { ids ->
                assertNotNull("$scenarioName: batch", flushed!!.batch)
                assertEquals(
                    "$scenarioName: messageIds",
                    ids.map { it.jsonPrimitive.content },
                    flushed.batch!!.messages.map { it.messageId }
                )
            }
        }
        else -> fail("Unknown expected action in $scenarioName: $action")
    }
}
