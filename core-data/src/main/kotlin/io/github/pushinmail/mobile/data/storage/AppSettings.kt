package io.github.pushinmail.mobile.data.storage

import androidx.room.withTransaction
import io.github.pushinmail.mobile.domain.AlertChannel
import io.github.pushinmail.mobile.domain.PriorityMapping
import io.github.pushinmail.mobile.domain.PromptProfile
import io.github.pushinmail.mobile.domain.TriageSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class AppSettings(
    val triage: TriageSettings = TriageSettings(),
    val promptProfile: PromptProfile? = null,
    val customPriorityMapping: PriorityMapping? = null,
    val retentionDays: Int = DEFAULT_RETENTION_DAYS,
    val uiLockEnabled: Boolean = false,
    val softwareKeystoreWarningSeen: Boolean = false,
    val pushDistributor: String? = null
) {
    val priorityMapping: PriorityMapping get() = customPriorityMapping ?: PriorityMapping()

    init {
        require(retentionDays in 1..MAX_RETENTION_DAYS) { "Retention must be between 1 and $MAX_RETENTION_DAYS days" }
    }

    companion object {
        const val BUILT_IN_PUSH = ""
        const val DEFAULT_RETENTION_DAYS = 30
        const val MAX_RETENTION_DAYS = 365
    }
}

internal val storageJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
private class EarlierSettings(val priorityMapping: PriorityMapping? = null)

private val earlierDefaultMapping = PriorityMapping(
    urgentByPriority = listOf(AlertChannel.QUIET, AlertChannel.QUIET, AlertChannel.URGENT, AlertChannel.CRITICAL)
)

class SettingsRepository(private val database: PushinMailDatabase) {
    suspend fun load(): AppSettings = decode(database.settings().load())

    fun observe(): Flow<AppSettings> = database.settings().observe().map(::decode)

    suspend fun update(change: (AppSettings) -> AppSettings): AppSettings = database.withTransaction {
        change(load()).also { database.settings().save(SettingsEntity(SETTINGS_ROW, storageJson.encodeToString(it))) }
    }

    suspend fun export(): String = storageJson.encodeToString(load())

    private fun decode(json: String?): AppSettings {
        if (json == null) return AppSettings()
        val settings = storageJson.decodeFromString<AppSettings>(json)
        val earlier = storageJson.decodeFromString<EarlierSettings>(json).priorityMapping
        val isCustom = earlier != null && earlier != earlierDefaultMapping && settings.customPriorityMapping == null
        return if (isCustom) settings.copy(customPriorityMapping = earlier) else settings
    }

    private companion object {
        const val SETTINGS_ROW = 1
    }
}
