package io.github.pushinmail.mobile.push

import android.util.Log
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.connectors.companion.isUsableAlertId
import io.github.pushinmail.mobile.connectors.push.AesGcmCipher
import io.github.pushinmail.mobile.data.storage.PairedServerEntity
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.ServerSecret
import io.github.pushinmail.mobile.data.storage.ServerStatus
import io.github.pushinmail.mobile.domain.COMPANION_MAX_FRAME_BYTES
import io.github.pushinmail.mobile.domain.CompanionFrameCodec
import io.github.pushinmail.mobile.domain.CompanionFrameResult
import io.github.pushinmail.mobile.domain.CompanionPayload
import io.github.pushinmail.mobile.notifications.AlertDelivery
import io.github.pushinmail.mobile.servers.sentAtMillis
import io.github.pushinmail.mobile.servers.toRecord

class PushReceiver(
    private val servers: PairedServers,
    private val delivery: AlertDelivery,
    private val wakeups: WakeupAlerts,
    private val retentionMs: suspend () -> Long,
    private val now: () -> Long
) {
    private val codec = CompanionFrameCodec(AesGcmCipher)

    suspend fun receive(sourceId: String, message: ByteArray) {
        val server = servers.find(sourceId)?.takeIf { it.status == ServerStatus.CONNECTED } ?: return ignore("NOT_PAIRED")
        val key = servers.readSecret(sourceId, ServerSecret.E2EE_KEY)?.reveal() ?: return ignore("NO_KEY")
        if (message.size > COMPANION_MAX_FRAME_BYTES) return ignore("FRAME_TOO_LARGE")
        when (val result = codec.open(message.decodeToString(), server.deviceId, key)) {
            is CompanionFrameResult.Rejected -> ignore(result.reason.name)
            is CompanionFrameResult.Opened -> accept(server, result.payload)
        }
    }

    private suspend fun accept(server: PairedServerEntity, payload: CompanionPayload) {
        if (!isUsableAlertId(payload.alertId)) return ignore("INVALID_ALERT_ID")
        val age = now() - sentAtMillis(payload.sentAt, now())
        if (age > retentionMs()) return ignore("EXPIRED")
        val isLate = age > AlertDelivery.MAX_LATE_DELIVERY_MS
        when (payload) {
            is CompanionPayload.Alert -> {
                val record = payload.toRecord(server.sourceId, now())
                if (isLate) delivery.saveWithoutNotifying(record) else delivery.deliver(record)
            }
            is CompanionPayload.Wakeup -> wakeups.receive(server.sourceId, payload, isLate)
        }
    }

    private fun ignore(reason: String) {
        Log.w(LOG_TAG, "Ignored a push message: $reason")
    }
}
