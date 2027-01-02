package io.github.pushinmail.mobile.domain

import kotlinx.serialization.Serializable

@Serializable
public data class TriageSettings(
    val rules: RuleSet = RuleSet(),
    val maxBodyLength: Int = 2000
)

@Serializable
public data class RuleSet(
    val neverUrgentSenders: List<String> = emptyList(),
    val ignoreConversations: List<String> = emptyList(),
    val ignoreKeywords: List<String> = emptyList(),
    val alwaysUrgentSenders: List<String> = emptyList(),
    val alwaysUrgentConversations: List<String> = emptyList(),
    val urgentKeywords: List<String> = emptyList(),
    val quietHours: QuietHours? = null
)

@Serializable
public data class QuietHours(
    val enabled: Boolean = false,
    val start: String = "",
    val end: String = "",
    val timezoneOffsetMinutes: Int = 0,
    val allowPriorityRules: Boolean = true
)

@Serializable
public data class RuleVerdict(
    val isUrgent: Boolean,
    val accountType: String,
    val priority: Int,
    val reason: String,
    val summary: String,
    val rule: String,
    val pattern: String
)
