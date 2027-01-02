package io.github.pushinmail.mobile.domain

import kotlinx.serialization.Serializable

@Serializable
public enum class AlertChannel(public val id: String) {
    CRITICAL("critical_alert"),
    URGENT("urgent_alert"),
    QUIET("quiet_alert"),
    BACKGROUND_SYNC("background_sync")
}

public data class PrioritySignal(
    val priority: Int,
    val categoryId: String? = null,
    val quietHoursOverride: Boolean = false,
    val isUrgent: Boolean
)

@Serializable
public data class PriorityMapping(
    val urgentByPriority: List<AlertChannel> =
        listOf(AlertChannel.QUIET, AlertChannel.URGENT, AlertChannel.URGENT, AlertChannel.CRITICAL),
    val urgentWithQuietHoursOverride: AlertChannel = AlertChannel.CRITICAL,
    val notUrgent: AlertChannel = AlertChannel.QUIET,
    val urgentByCategory: Map<String, AlertChannel> = emptyMap()
) {
    init {
        require(urgentByPriority.isNotEmpty()) { "A mapping needs at least one priority" }
    }
}

public class PriorityMapper(private val mapping: PriorityMapping = PriorityMapping()) {
    public fun channelFor(signal: PrioritySignal): AlertChannel = when {
        !signal.isUrgent -> mapping.notUrgent
        signal.quietHoursOverride -> mapping.urgentWithQuietHoursOverride
        else -> mapping.urgentByCategory[signal.categoryId]
            ?: mapping.urgentByPriority[signal.priority.coerceIn(mapping.urgentByPriority.indices)]
    }
}
