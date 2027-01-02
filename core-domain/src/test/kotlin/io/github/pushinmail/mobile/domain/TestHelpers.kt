package io.github.pushinmail.mobile.domain

import java.time.Instant
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal fun loadConformanceFixture(name: String): JsonObject {
    val stream = checkNotNull(object {}.javaClass.classLoader.getResourceAsStream(name)) {
        "Missing fixture $name"
    }
    return stream.use { Json.parseToJsonElement(it.readBytes().decodeToString()).jsonObject }
}

internal fun parseIsoToEpochMs(iso: String): Long = Instant.parse(iso).toEpochMilli()

internal fun decodeStringList(element: JsonElement?): List<String> = when (element) {
    is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.takeUnless { p -> p is JsonNull }?.content }
    is JsonPrimitive -> {
        if (element is JsonNull) {
            emptyList()
        } else {
            element.content.split(Regex("[\\n,]+")).map { it.trim() }.filter { it.isNotEmpty() }
        }
    }
    else -> emptyList()
}

internal fun decodeRuleSet(obj: JsonObject?): RuleSet {
    if (obj == null) return RuleSet()
    val quietObj = obj["quietHours"] as? JsonObject
    val quietHours = quietObj?.let {
        QuietHours(
            enabled = (it["enabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
            start = (it["start"] as? JsonPrimitive)?.content.orEmpty(),
            end = (it["end"] as? JsonPrimitive)?.content.orEmpty(),
            timezoneOffsetMinutes = (it["timezoneOffsetMinutes"] as? JsonPrimitive)?.intOrNull ?: 0,
            allowPriorityRules = (it["allowPriorityRules"] as? JsonPrimitive)?.booleanOrNull ?: true
        )
    }
    return RuleSet(
        neverUrgentSenders = decodeStringList(obj["neverUrgentSenders"]),
        ignoreConversations = decodeStringList(obj["ignoreConversations"]),
        ignoreKeywords = decodeStringList(obj["ignoreKeywords"]),
        alwaysUrgentSenders = decodeStringList(obj["alwaysUrgentSenders"]),
        alwaysUrgentConversations = decodeStringList(obj["alwaysUrgentConversations"]),
        urgentKeywords = decodeStringList(obj["urgentKeywords"]),
        quietHours = quietHours
    )
}

internal fun decodeSettings(obj: JsonObject?): TriageSettings {
    if (obj == null) return TriageSettings()
    return TriageSettings(
        rules = decodeRuleSet(obj["rules"] as? JsonObject),
        maxBodyLength = (obj["maxBodyLength"] as? JsonPrimitive)?.intOrNull ?: 4000
    )
}

internal fun decodeConversation(element: JsonElement?): Conversation? {
    val obj = element as? JsonObject ?: return null
    return Conversation(
        id = (obj["id"] as? JsonPrimitive)?.content.orEmpty(),
        type = (obj["type"] as? JsonPrimitive)?.content.orEmpty(),
        name = (obj["name"] as? JsonPrimitive)?.content.orEmpty()
    )
}

internal fun decodeBufferConfig(obj: JsonObject?): BufferConfig {
    val defaults = BufferConfig()
    if (obj == null) return defaults
    return BufferConfig(
        debounceMs = (obj["debounceMs"] as? JsonPrimitive)?.longOrNull ?: defaults.debounceMs,
        maxWaitMs = (obj["maxWaitMs"] as? JsonPrimitive)?.longOrNull ?: defaults.maxWaitMs,
        maxBatchSize = (obj["maxBatchSize"] as? JsonPrimitive)?.intOrNull ?: defaults.maxBatchSize,
        maxContextMessages = (obj["maxContextMessages"] as? JsonPrimitive)?.intOrNull ?: defaults.maxContextMessages,
        contextTtlMs = (obj["contextTtlMs"] as? JsonPrimitive)?.longOrNull ?: defaults.contextTtlMs,
        alertCooldownMs = (obj["alertCooldownMs"] as? JsonPrimitive)?.longOrNull ?: defaults.alertCooldownMs,
        bufferedKinds = (obj["bufferedKinds"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: defaults.bufferedKinds,
        dropSystemEvents = (obj["dropSystemEvents"] as? JsonPrimitive)?.booleanOrNull ?: defaults.dropSystemEvents,
        dropEmptyMessages = (obj["dropEmptyMessages"] as? JsonPrimitive)?.booleanOrNull ?: defaults.dropEmptyMessages,
        ignoreUnmentionedGroupMessages = (obj["ignoreUnmentionedGroupMessages"] as? JsonPrimitive)?.booleanOrNull
            ?: defaults.ignoreUnmentionedGroupMessages,
        allowMentionsInMuted = (obj["allowMentionsInMuted"] as? JsonPrimitive)?.booleanOrNull
            ?: defaults.allowMentionsInMuted,
        burstThreshold = (obj["burstThreshold"] as? JsonPrimitive)?.intOrNull ?: defaults.burstThreshold,
        burstWindowMs = (obj["burstWindowMs"] as? JsonPrimitive)?.longOrNull ?: defaults.burstWindowMs,
        mutedConversationIds = decodeStringList(obj["mutedConversationIds"]),
        claimLeaseMs = (obj["claimLeaseMs"] as? JsonPrimitive)?.longOrNull ?: defaults.claimLeaseMs
    )
}

internal class FakeConversationBufferStorage(
    private val json: Json = Json { encodeDefaults = true }
) : ConversationBufferStorage {
    private val records = LinkedHashMap<String, String>()
    var updateHook: ((String, ConversationState?, ConversationState?) -> Unit)? = null
    var failUpdateWhen: ((String, Int) -> Throwable?)? = null
    var updateCalls: Int = 0
        private set

    override suspend fun keys(): List<String> = records.keys.toList()

    override suspend fun <T> update(key: String, change: (ConversationState?) -> StateChange<T>): T {
        updateCalls++
        val callIndex = updateCalls
        failUpdateWhen?.invoke(key, callIndex)?.let { throw it }
        val before = records[key]?.let { json.decodeFromString<ConversationState>(it) }
        val stateChange = change(before)
        val after = stateChange.state
        val roundTripped = after?.let { json.decodeFromString<ConversationState>(json.encodeToString(it)) }
        if (roundTripped == null) {
            records.remove(key)
        } else {
            records[key] = json.encodeToString(roundTripped)
        }
        updateHook?.invoke(key, before, roundTripped)
        return stateChange.result
    }

    fun snapshot(key: String): ConversationState? =
        records[key]?.let { json.decodeFromString<ConversationState>(it) }

    fun putRaw(key: String, state: ConversationState?) {
        if (state == null) {
            records.remove(key)
        } else {
            records[key] = json.encodeToString(state)
        }
    }
}
