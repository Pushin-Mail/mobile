package io.github.pushinmail.mobile.push

import android.content.Context
import android.util.Log
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.PushinMailApplication
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

class UnifiedPushTransport(private val context: Context) : DistributorTransport {
    override val code = "unifiedpush"
    private var chosen: String? = null
    private var served = emptySet<String>()

    override fun installed(): List<String> = UnifiedPush.getDistributors(context).filter { it != context.packageName }

    override fun use(distributor: String?): Boolean {
        val previous = UnifiedPush.getSavedDistributor(context)
        chosen = distributor
        when (distributor) {
            null -> UnifiedPush.removeDistributor(context)
            previous -> Unit
            else -> UnifiedPush.saveDistributor(context, distributor)
        }
        return distributor != previous
    }

    override suspend fun serve(sourceIds: Set<String>) {
        (served - sourceIds).forEach(::drop)
        served = sourceIds
        val distributor = chosen ?: return
        if (sourceIds.isNotEmpty()) UnifiedPush.saveDistributor(context, distributor)
        sourceIds.forEach { UnifiedPush.register(context, instance = it) }
    }

    override fun drop(sourceId: String) = UnifiedPush.unregister(context, sourceId)
}

class UnifiedPushEvents : PushService() {
    private val push get() = (application as PushinMailApplication).container.push

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) = push.onEndpoint(instance, endpoint.url)

    override fun onMessage(message: PushMessage, instance: String) = push.onDistributorMessage(instance, message.content)

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        Log.w(LOG_TAG, "The push app refused the registration: $reason")
        push.onDistributorLost(instance)
    }

    override fun onUnregistered(instance: String) = push.onDistributorLost(instance)

    override fun onTempUnavailable(instance: String) = push.onDistributorLost(instance)
}
