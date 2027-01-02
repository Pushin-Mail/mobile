package io.github.pushinmail.mobile.domain

private const val MS_PER_MINUTE = 60_000L
private const val MINUTES_PER_DAY = 24L * 60L
private val timeOfDayRegex = Regex("^([0-9]{1,2}):([0-9]{2})$")

public fun isWithinQuietHours(quietHours: QuietHours?, nowMs: Long): Boolean {
    if (quietHours == null || !quietHours.enabled) return false
    val start = parseMinutes(quietHours.start) ?: return false
    val end = parseMinutes(quietHours.end) ?: return false
    if (start == end) return false

    val totalMinutes = nowMs.floorDiv(MS_PER_MINUTE) + quietHours.timezoneOffsetMinutes.toLong()
    val current = totalMinutes.mod(MINUTES_PER_DAY).toInt()
    return if (start < end) {
        current in start until end
    } else {
        current >= start || current < end
    }
}

public fun shouldSuppressForQuietHours(
    isUrgent: Boolean,
    fromRule: Boolean,
    quietHoursOverride: Boolean,
    rules: RuleSet,
    nowMs: Long
): Boolean {
    if (!isUrgent) return false
    val quietHours = rules.quietHours ?: return false
    if (!isWithinQuietHours(quietHours, nowMs)) return false
    if (quietHours.allowPriorityRules && fromRule) return false
    if (quietHoursOverride) return false
    return true
}

private fun parseMinutes(hhmm: String): Int? {
    val match = timeOfDayRegex.matchEntire(hhmm.jsTrim()) ?: return null
    val hours = match.groupValues[1].toIntOrNull() ?: return null
    val minutes = match.groupValues[2].toIntOrNull() ?: return null
    if (hours !in 0..23 || minutes !in 0..59) return null
    return hours * 60 + minutes
}
