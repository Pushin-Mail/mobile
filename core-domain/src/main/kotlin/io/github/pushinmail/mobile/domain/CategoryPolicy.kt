package io.github.pushinmail.mobile.domain

public data class ModelVerdictPayload(
    val isUrgent: Boolean,
    val accountType: String = "",
    val reason: String = "",
    val summary: String = "",
    val priority: Double? = null,
    val categoryId: String? = null,
    val confidence: Double? = null,
    val matchedBoxes: List<String>? = null,
    val conflictResolution: String? = null
)

public data class PolicyTriageResult(
    val isUrgent: Boolean,
    val accountType: String,
    val reason: String,
    val summary: String,
    val priority: Int,
    val categoryId: String?,
    val confidence: Double?
)

public data class CategoryPolicyResult(
    val matchedCategory: PromptCategory?,
    val triage: PolicyTriageResult,
    val unmatched: Boolean? = null
)

public fun isKnownBoxCategoryId(profile: PromptProfile?, categoryId: String?): Boolean {
    if (!isBoxProfile(profile) || categoryId.isNullOrEmpty()) return false
    val active = activeBoxCategories(profile)
    return active.inclusions.any { it.id == categoryId } ||
        active.exclusions.any { it.id == categoryId } ||
        categoryId == "dont_notify"
}

public fun applyCategoryPolicy(
    payload: ModelVerdictPayload,
    profile: PromptProfile?,
    settings: PromptSettings = PromptSettings()
): CategoryPolicyResult {
    val defaultPriority = if (payload.isUrgent) settings.defaultPriority ?: 1 else 0
    val categoryId = payload.categoryId?.jsTrim() ?: ""
    val confidence = payload.confidence?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
    if (isBoxProfile(profile)) {
        return applyBoxCategoryPolicy(payload, checkNotNull(profile), categoryId, confidence)
    }
    val matchedCategory = if (profile != null && categoryId.isNotEmpty()) {
        profile.categories.firstOrNull { it.enabled && it.id == categoryId }
    } else {
        null
    }
    val rawPriority = payload.priority?.takeIf { it.isFinite() }
    var isUrgent = payload.isUrgent
    var priority = if (rawPriority != null) {
        jsRound(rawPriority).coerceIn(0, 3)
    } else {
        matchedCategory?.priority ?: defaultPriority
    }
    if (matchedCategory?.notify == "never" || matchedCategory?.priority == 0) {
        isUrgent = false
        priority = 0
    } else if (matchedCategory?.notify == "always") {
        isUrgent = true
        if (priority == 0) {
            priority = matchedCategory.priority
        }
    }
    return CategoryPolicyResult(
        matchedCategory = matchedCategory,
        triage = PolicyTriageResult(
            isUrgent = isUrgent,
            accountType = payload.accountType,
            reason = payload.reason,
            summary = payload.summary,
            priority = priority,
            categoryId = categoryId.ifEmpty { null },
            confidence = confidence
        ),
        unmatched = null
    )
}

private fun applyBoxCategoryPolicy(
    payload: ModelVerdictPayload,
    profile: PromptProfile,
    categoryId: String,
    confidence: Double?
): CategoryPolicyResult {
    val active = activeBoxCategories(profile)
    val inclusionMap = active.inclusions.associateBy { it.id }
    val exclusionMap = active.exclusions.associateBy { it.id }
    val isKnownId = { id: String -> id in inclusionMap || id in exclusionMap || id == "dont_notify" }
    val rawMatchedBoxes = payload.matchedBoxes?.map { it.jsTrim() }?.filter { it.isNotEmpty() }
    val matchedBoxes = if (rawMatchedBoxes != null && (rawMatchedBoxes.isEmpty() || rawMatchedBoxes.any(isKnownId))) {
        rawMatchedBoxes
    } else {
        null
    }
    val resolution = payload.conflictResolution?.jsTrim()?.lowercase() ?: ""
    fun result(
        matchedCategory: PromptCategory?,
        isUrgent: Boolean,
        priority: Int,
        resolvedId: String?,
        unmatched: Boolean
    ): CategoryPolicyResult = CategoryPolicyResult(
        matchedCategory = matchedCategory,
        triage = PolicyTriageResult(
            isUrgent = isUrgent,
            accountType = payload.accountType,
            reason = payload.reason,
            summary = payload.summary,
            priority = priority,
            categoryId = resolvedId,
            confidence = confidence
        ),
        unmatched = unmatched
    )
    fun safeFallbackInclusion(): PromptCategory? {
        if (categoryId.isNotEmpty() && categoryId in inclusionMap) {
            return inclusionMap[categoryId]
        }
        return active.inclusions.lastOrNull()?.copy(quietHoursOverride = false)
    }
    val fallbackExclusion = active.exclusions.firstOrNull { !it.locked } ?: active.exclusions.firstOrNull()
    val lockedFromBoxes = matchedBoxes?.mapNotNull { exclusionMap[it] }?.firstOrNull { it.locked }
    val lockedFromCategory = if (categoryId.isNotEmpty()) exclusionMap[categoryId]?.takeIf { it.locked } else null
    val lockedExclusion = lockedFromBoxes ?: lockedFromCategory
    if (lockedExclusion != null) {
        return result(lockedExclusion, false, 0, lockedExclusion.id, false)
    }
    if (matchedBoxes != null) {
        if (matchedBoxes.isEmpty()) {
            val matched = if (categoryId.isNotEmpty()) inclusionMap[categoryId] else null
            if (payload.isUrgent && resolution != "exclusion_more_specific" && matched != null) {
                return result(matched, true, matched.priority, matched.id, false)
            }
            return result(fallbackExclusion, false, 0, "dont_notify", true)
        }
        val matchedInclusions = matchedBoxes.mapNotNull { inclusionMap[it] }.sortedByDescending { it.priority }
        val matchedUserExclusion = matchedBoxes.mapNotNull { exclusionMap[it] }.firstOrNull { !it.locked }
            ?: if ("dont_notify" in matchedBoxes) exclusionMap["dont_notify"] else null
        val hasExclusionMatch = matchedUserExclusion != null || "dont_notify" in matchedBoxes
        if (matchedInclusions.isNotEmpty() && hasExclusionMatch) {
            if (resolution == "exclusion_more_specific") {
                return result(matchedUserExclusion, false, 0, matchedUserExclusion?.id ?: "dont_notify", false)
            }
            val winner = matchedInclusions.first()
            return result(winner, true, winner.priority, winner.id, false)
        }
        if (matchedInclusions.isNotEmpty()) {
            val winner = matchedInclusions.first()
            return result(winner, true, winner.priority, winner.id, false)
        }
        if (hasExclusionMatch) {
            val shouldAlert = resolution == "inclusion_more_specific" ||
                resolution == "unclear" ||
                (payload.isUrgent && resolution != "exclusion_more_specific" && categoryId.isNotEmpty() && categoryId in inclusionMap)
            if (shouldAlert) {
                val winner = safeFallbackInclusion()
                return result(winner, true, winner?.priority ?: 1, winner?.id ?: "notify_me", false)
            }
            return result(matchedUserExclusion, false, 0, matchedUserExclusion?.id ?: "dont_notify", false)
        }
    }
    val directInclusion = if (categoryId.isNotEmpty()) inclusionMap[categoryId] else null
    if (directInclusion != null) {
        return result(directInclusion, true, directInclusion.priority, directInclusion.id, false)
    }
    val directExclusion = if (categoryId.isNotEmpty()) exclusionMap[categoryId] else null
    if (directExclusion != null || categoryId == "dont_notify") {
        val shouldAlert = resolution != "exclusion_more_specific" &&
            (payload.isUrgent || resolution == "inclusion_more_specific" || resolution == "unclear")
        if (shouldAlert) {
            val winner = safeFallbackInclusion()
            return result(winner, true, winner?.priority ?: 1, winner?.id ?: "notify_me", false)
        }
        return result(directExclusion, false, 0, directExclusion?.id ?: "dont_notify", false)
    }
    if (categoryId == "none" || categoryId == "unmatched") {
        return result(fallbackExclusion, false, 0, "dont_notify", true)
    }
    if (payload.isUrgent) {
        val winner = safeFallbackInclusion()
        return result(winner, true, winner?.priority ?: 1, winner?.id, false)
    }
    return result(fallbackExclusion, false, 0, "dont_notify", true)
}
