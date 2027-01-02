package io.github.pushinmail.mobile.servers

import androidx.room.withTransaction
import io.github.pushinmail.mobile.connectors.companion.AlertPage
import io.github.pushinmail.mobile.connectors.companion.CompanionClient
import io.github.pushinmail.mobile.connectors.companion.CompanionFailure
import io.github.pushinmail.mobile.connectors.companion.CompanionResult
import io.github.pushinmail.mobile.connectors.companion.ServerAccess
import io.github.pushinmail.mobile.connectors.companion.ServerAlert
import io.github.pushinmail.mobile.data.storage.AlertEntity
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PairedServerEntity
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.data.storage.ServerStatus
import io.github.pushinmail.mobile.data.storage.SettingsRepository
import io.github.pushinmail.mobile.data.storage.SyncCursorEntity
import io.github.pushinmail.mobile.notifications.AlertDelivery

enum class FeedResult { UPDATED, NOT_CONFIRMED, NEEDS_PAIRING, UNAVAILABLE }

class ServerFeed(
    private val database: PushinMailDatabase,
    private val servers: PairedServers,
    private val companion: CompanionClient,
    private val delivery: AlertDelivery,
    private val now: () -> Long,
    private val scheduleCheck: (String) -> Unit
) {
    private val alerts = AlertRepository(database)

    suspend fun refresh(sourceId: String): FeedResult {
        val server = servers.find(sourceId)?.takeIf { it.status == ServerStatus.CONNECTED } ?: return FeedResult.NEEDS_PAIRING
        val reached = database.sources().cursor(sourceId, ALERT_STREAM)
        val collected = mutableListOf<ServerAlert>()
        var cursor: String? = null
        for (page in 1..MAX_PAGES) {
            val result = call(server) { companion.listAlerts(it, cursor) }
            if (result !is CompanionResult.Success) return feedResult(server, (result as CompanionResult.Failure).reason)
            collected += result.value.alerts
            cursor = result.value.nextCursor
            if (cursor == null || result.value.reaches(reached)) break
        }
        save(server, collected)
        collected.filter { it.suppressedReason == null }.forEach { delivery.fillPlaceholder(it.toListRecord(sourceId, now())) }
        delivery.deliverPending()
        return FeedResult.UPDATED
    }

    suspend fun loadFullText(alert: AlertEntity) {
        if (alert.bodyText != null) return
        fetch(alert.sourceId, alert.alertId)
    }

    suspend fun fetch(sourceId: String, alertId: String): CompanionResult<ServerAlert>? {
        val server = servers.find(sourceId)?.takeIf { it.status == ServerStatus.CONNECTED } ?: return null
        val result = call(server) { companion.getAlert(it, alertId) }
        if (result is CompanionResult.Success) saveFullText(sourceId, alertId, result.value)
        return result
    }

    private suspend fun saveFullText(sourceId: String, alertId: String, reply: ServerAlert) {
        if (delivery.fillPlaceholder(reply.alert.toRecord(sourceId, now()))) return
        val saved = alerts.find(sourceId, alertId) ?: return
        alerts.saveFullBody(saved, reply.alert.body, SettingsRepository(database).load().triage.maxBodyLength)
    }

    suspend fun <T> call(
        server: PairedServerEntity,
        request: suspend (ServerAccess) -> CompanionResult<T>
    ): CompanionResult<T> {
        val token = servers.whilePaired(server) {
            servers.readSecret(server.sourceId, ServerSecret.API_TOKEN)?.revealText().orEmpty()
        } ?: return CompanionResult.Failure(CompanionFailure.NOT_REACHED)
        val result = if (token.isEmpty()) {
            CompanionResult.Failure(CompanionFailure.UNAUTHORIZED)
        } else {
            request(ServerAccess(server.serverUrl, token))
        }
        when {
            result is CompanionResult.Success -> servers.recordAuthorized(server)
            result == CompanionResult.Failure(CompanionFailure.UNAUTHORIZED) ->
                if (!servers.recordUnauthorized(server)) scheduleCheck(server.sourceId)
        }
        return result
    }

    private suspend fun feedResult(server: PairedServerEntity, reason: CompanionFailure): FeedResult = when {
        reason != CompanionFailure.UNAUTHORIZED -> FeedResult.UNAVAILABLE
        servers.find(server.sourceId)?.status == ServerStatus.CONNECTED -> FeedResult.NOT_CONFIRMED
        else -> FeedResult.NEEDS_PAIRING
    }

    private fun AlertPage.reaches(alertId: String?): Boolean = alertId != null && alerts.any { it.alert.alertId >= alertId }

    private suspend fun save(server: PairedServerEntity, collected: List<ServerAlert>) = database.withTransaction {
        val sourceId = server.sourceId
        val current = servers.find(sourceId)
        if (current?.deviceId != server.deviceId || current.status != ServerStatus.CONNECTED) return@withTransaction
        val source = database.sources().find(sourceId) ?: return@withTransaction
        val at = now()
        val retentionCutoff = at - SettingsRepository(database).load().retentionDays * DAY_MS
        val notifyAfter = maxOf(source.createdAt, at - AlertDelivery.MAX_LATE_DELIVERY_MS)
        collected.asReversed().forEach { entry ->
            val record = entry.toListRecord(sourceId, at)
            val suppressedReason = entry.suppressedReason
            when {
                record.receivedAt < retentionCutoff -> Unit
                suppressedReason != null -> alerts.recordSuppressed(record, serverSuppressionCode(suppressedReason))
                record.receivedAt < notifyAfter -> delivery.saveWithoutNotifying(record)
                else -> delivery.saveForLater(record)
            }
        }
        val reached = database.sources().cursor(sourceId, ALERT_STREAM)
        collected.minOfOrNull { it.alert.alertId }?.takeIf { reached == null || it < reached }?.let { newest ->
            database.sources().saveCursor(SyncCursorEntity(sourceId, ALERT_STREAM, newest, at))
        }
    }

    private companion object {
        const val ALERT_STREAM = "alerts"
        const val MAX_PAGES = 4
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
