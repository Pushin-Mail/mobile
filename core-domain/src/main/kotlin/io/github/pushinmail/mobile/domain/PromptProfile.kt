package io.github.pushinmail.mobile.domain

import kotlin.math.floor
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

public val VALID_NOTIFY_POLICIES: Set<String> = setOf("always", "if_urgent", "never")

public val PLAIN_BOX_IDS: Set<String> = setOf("notify_me", "critical", "important", "normal", "dont_notify")

@Serializable
public data class PromptCategory(
    val id: String,
    val label: String,
    val priority: Int,
    val notify: String,
    val enabled: Boolean = true,
    val quietHoursOverride: Boolean = false,
    val promptGuidance: String = "",
    val targetFilter: JsonObject? = null,
    val locked: Boolean = false
)

@Serializable
public data class PromptProfile(
    val id: String,
    val name: String,
    val categories: List<PromptCategory>,
    val mode: String? = null,
    val priorityMode: Boolean = false
)

public data class ActiveBoxCategories(
    val inclusions: List<PromptCategory>,
    val exclusions: List<PromptCategory>,
    val lockedExclusions: List<PromptCategory>,
    val userExclusions: List<PromptCategory>,
    val exclusion: PromptCategory?,
    val usingDefaultInclusions: Boolean,
    val priorityMode: Boolean
)

public data class DecisionModelProjection(
    val labels: List<String>,
    val priorities: Map<String, Int>,
    val exclusions: List<String>,
    val categories: List<PromptCategory>
)

public val DEFAULT_PROMPT_PROFILE: PromptProfile = PromptProfile(
    id = "default",
    name = "Default Triage Profile",
    categories = listOf(
        PromptCategory(
            id = "critical_security",
            label = "Critical Security & Outages",
            priority = 3,
            notify = "always",
            enabled = true,
            quietHoursOverride = true,
            promptGuidance = "Security alerts, account lockouts, production outages, or severe failures needing immediate action."
        ),
        PromptCategory(
            id = "work_blocker",
            label = "Work Blockers & Decisions",
            priority = 2,
            notify = "if_urgent",
            enabled = true,
            quietHoursOverride = false,
            promptGuidance = "Someone explicitly blocked on your approval, review, contract, offer, or timely response."
        ),
        PromptCategory(
            id = "personal_reply",
            label = "Direct Personal Replies",
            priority = 2,
            notify = "if_urgent",
            enabled = true,
            quietHoursOverride = false,
            promptGuidance = "Direct human messages, replies to threads you started, or time-sensitive personal requests."
        ),
        PromptCategory(
            id = "newsletter_noise",
            label = "Newsletters, Promos & Routine Noise",
            priority = 0,
            notify = "never",
            enabled = true,
            quietHoursOverride = false,
            promptGuidance = "Promotions, newsletters, receipts, shipping alerts, social media pings, and routine automated digests."
        )
    )
)

public val DEFAULT_URGENT_BOX_CATEGORIES: List<PromptCategory> =
    DEFAULT_PROMPT_PROFILE.categories.filter { it.priority > 0 && it.notify != "never" }

public fun isBoxProfile(profile: PromptProfile?): Boolean = profile?.mode == "boxes"

public fun normalizePromptProfile(profile: JsonElement?): PromptProfile {
    return when (profile) {
        is JsonArray -> {
            val categories = profile.mapIndexedNotNull { index, item -> normalizeCategoryJson(item, index, false) }
            PromptProfile(
                id = "custom",
                name = "Custom Triage Profile",
                categories = categories.ifEmpty { DEFAULT_PROMPT_PROFILE.categories }
            )
        }
        is JsonObject -> {
            val boxMode = (profile["mode"] as? JsonPrimitive)?.let { it.isString && it.content == "boxes" } == true
            val rawCategories = profile["categories"]
            val categories = if (rawCategories is JsonArray) {
                rawCategories.mapIndexedNotNull { index, item -> normalizeCategoryJson(item, index, boxMode) }
            } else {
                DEFAULT_PROMPT_PROFILE.categories
            }
            PromptProfile(
                id = jsOrFallbackString(profile["id"], "custom").jsTrim(),
                name = jsOrFallbackString(profile["name"], "Custom Triage Profile").jsTrim(),
                categories = categories,
                mode = if (boxMode) "boxes" else null,
                priorityMode = if (boxMode) jsTruthy(profile["priorityMode"]) else false
            )
        }
        else -> DEFAULT_PROMPT_PROFILE
    }
}

public fun normalizePromptProfile(profile: PromptProfile?): PromptProfile {
    if (profile == null) return DEFAULT_PROMPT_PROFILE
    val boxMode = isBoxProfile(profile)
    val categories = profile.categories.mapIndexed { index, cat ->
        val id = cat.id.ifEmpty { "category_${index + 1}" }.jsTrim()
        val priority = clampPriority(cat.priority.toDouble())
        val rawNotify = cat.notify.lowercase()
        val notify = if (rawNotify in VALID_NOTIFY_POLICIES) rawNotify else defaultNotifyForPriority(priority)
        PromptCategory(
            id = id,
            label = cat.label.ifEmpty { id }.jsTrim(),
            priority = priority,
            notify = notify,
            enabled = cat.enabled,
            quietHoursOverride = cat.quietHoursOverride,
            promptGuidance = if (boxMode) cat.promptGuidance else cat.promptGuidance.jsTrim(),
            targetFilter = cat.targetFilter?.let { JsonObject(it.toMap()) },
            locked = cat.locked
        )
    }
    return PromptProfile(
        id = profile.id.ifEmpty { "custom" }.jsTrim(),
        name = profile.name.ifEmpty { "Custom Triage Profile" }.jsTrim(),
        categories = categories,
        mode = if (boxMode) "boxes" else null,
        priorityMode = if (boxMode) profile.priorityMode else false
    )
}

public fun activeBoxCategories(profile: PromptProfile?): ActiveBoxCategories {
    val normalized = normalizePromptProfile(profile)
    val enabled = normalized.categories.filter { it.enabled }
    val rawInclusions = enabled
        .filter { it.priority > 0 && it.notify != "never" && it.promptGuidance.jsTrim().isNotEmpty() }
        .sortedByDescending { it.priority }
    val usingDefaultInclusions = rawInclusions.isEmpty()
    val inclusions = if (usingDefaultInclusions) DEFAULT_URGENT_BOX_CATEGORIES else rawInclusions
    val exclusions = enabled.filter {
        (it.priority == 0 || it.notify == "never") && (it.locked || it.promptGuidance.jsTrim().isNotEmpty())
    }
    val lockedExclusions = exclusions.filter { it.locked }
    val userExclusions = exclusions.filter { !it.locked }
    return ActiveBoxCategories(
        inclusions = inclusions,
        exclusions = exclusions,
        lockedExclusions = lockedExclusions,
        userExclusions = userExclusions,
        exclusion = exclusions.firstOrNull(),
        usingDefaultInclusions = usingDefaultInclusions,
        priorityMode = normalized.priorityMode
    )
}

public fun projectForDecisionModel(profile: PromptProfile?): DecisionModelProjection {
    val enabled = normalizePromptProfile(profile).categories.filter { it.enabled }
    val priorities = LinkedHashMap<String, Int>()
    val exclusions = mutableListOf<String>()
    for (category in enabled) {
        priorities[category.id] = category.priority
        if (category.priority == 0 || category.notify == "never") {
            exclusions.add(category.id)
        }
    }
    return DecisionModelProjection(
        labels = enabled.map { it.id },
        priorities = priorities,
        exclusions = exclusions,
        categories = enabled
    )
}

internal fun jsRound(value: Double): Int {
    val rounded = floor(value + 0.5)
    return when {
        rounded <= Int.MIN_VALUE.toDouble() -> Int.MIN_VALUE
        rounded >= Int.MAX_VALUE.toDouble() -> Int.MAX_VALUE
        else -> rounded.toInt()
    }
}

private fun clampPriority(value: Double?): Int =
    if (value != null && value.isFinite()) jsRound(value).coerceIn(0, 3) else 1

private fun defaultNotifyForPriority(priority: Int): String = if (priority == 0) "never" else "if_urgent"

private fun normalizeCategoryJson(raw: JsonElement, index: Int, preserveGuidance: Boolean): PromptCategory? {
    val obj = raw as? JsonObject ?: return null
    val id = jsOrFallbackString(obj["id"], "category_${index + 1}").jsTrim()
    val priority = clampPriority(jsToNumber(obj["priority"]))
    val rawNotify = jsOrFallbackString(obj["notify"], "").lowercase()
    val notify = if (rawNotify in VALID_NOTIFY_POLICIES) rawNotify else defaultNotifyForPriority(priority)
    val enabledPrimitive = obj["enabled"] as? JsonPrimitive
    val enabled = !(enabledPrimitive != null && !enabledPrimitive.isString && enabledPrimitive.booleanOrNull == false)
    val guidance = if (preserveGuidance) {
        jsNullishString(obj["promptGuidance"])
    } else {
        jsOrFallbackString(obj["promptGuidance"], "").jsTrim()
    }
    val lockedPrimitive = obj["locked"] as? JsonPrimitive
    val locked = lockedPrimitive != null && !lockedPrimitive.isString && lockedPrimitive.booleanOrNull == true
    val targetFilter = (obj["targetFilter"] as? JsonObject)?.let { JsonObject(it.toMap()) }
    return PromptCategory(
        id = id,
        label = jsOrFallbackString(obj["label"], id).jsTrim(),
        priority = priority,
        notify = notify,
        enabled = enabled,
        quietHoursOverride = jsTruthy(obj["quietHoursOverride"]),
        promptGuidance = guidance,
        targetFilter = targetFilter,
        locked = locked
    )
}

private fun jsToNumber(element: JsonElement?): Double? = when (element) {
    null -> null
    is JsonNull -> 0.0
    is JsonPrimitive -> when {
        element.isString -> {
            val trimmed = element.content.jsTrim()
            if (trimmed.isEmpty()) 0.0 else trimmed.toDoubleOrNull()
        }
        element.booleanOrNull != null -> if (element.booleanOrNull == true) 1.0 else 0.0
        else -> element.doubleOrNull
    }
    is JsonArray -> if (element.isEmpty()) 0.0 else null
    is JsonObject -> null
}

private fun jsTruthy(element: JsonElement?): Boolean = when (element) {
    null, is JsonNull -> false
    is JsonPrimitive -> when {
        element.isString -> element.content.isNotEmpty()
        element.booleanOrNull != null -> element.booleanOrNull == true
        else -> {
            val num = element.doubleOrNull
            num != null && num != 0.0 && !num.isNaN()
        }
    }
    is JsonArray, is JsonObject -> true
}

private fun jsOrFallbackString(element: JsonElement?, fallback: String): String =
    if (jsTruthy(element)) jsElementToString(element) else fallback

private fun jsNullishString(element: JsonElement?): String = when (element) {
    null, is JsonNull -> ""
    else -> jsElementToString(element)
}

private fun jsElementToString(element: JsonElement?): String = when (element) {
    null -> "undefined"
    is JsonNull -> "null"
    is JsonPrimitive -> element.content
    is JsonArray -> element.joinToString(",") { item ->
        if (item is JsonNull) "" else jsElementToString(item)
    }
    is JsonObject -> "[object Object]"
}
