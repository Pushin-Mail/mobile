package io.github.pushinmail.mobile.push

import android.content.Context
import android.util.Log
import io.github.pushinmail.mobile.AppContainer
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.StorageState
import io.github.pushinmail.mobile.data.secrets.describeSafely
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.SettingsRepository
import io.github.pushinmail.mobile.servers.enqueueServerCheck
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class PushSystem(private val context: Context, private val container: AppContainer) {
    private val distributor = UnifiedPushTransport(context)
    val socket = WebSocketTransport(context)
    private val coordinator = PushCoordinator(::parts, distributor, socket) { enqueueEndpointSync(context, it) }
    val listener = SocketListener(container, ::receive)
    val servedByDistributor = coordinator.servedByDistributor

    fun start() {
        container.scope.launch {
            container.storage.collectLatest { state ->
                if (state is StorageState.Ready) watch(state.database)
            }
        }
    }

    suspend fun reconcile() = coordinator.reconcile()

    suspend fun forget(sourceId: String) = coordinator.forget(sourceId)

    fun restore() = handle { coordinator.reconcile() }

    fun installedApps(): List<PushApp> = distributor.installed().map { PushApp(it, labelOf(context, it)) }

    fun onEndpoint(sourceId: String, endpoint: String) = handle { coordinator.onEndpoint(sourceId, endpoint) }

    fun onDistributorLost(sourceId: String) = handle { coordinator.onDistributorLost(sourceId) }

    fun onDistributorMessage(sourceId: String, message: ByteArray) {
        val awake = context.stayAwake()
        handle {
            try {
                receive(sourceId, message)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                enqueueServerCheck(context, sourceId)
                throw error
            } finally {
                awake.close()
            }
        }
    }

    suspend fun receive(sourceId: String, message: ByteArray) {
        val database = checkNotNull(container.open()) { "Storage is not open" }
        PushReceiver(
            servers = container.servers(database),
            delivery = container.delivery(database),
            wakeups = wakeups(database),
            retentionMs = { TimeUnit.DAYS.toMillis(SettingsRepository(database).load().retentionDays.toLong()) },
            now = container.now
        ).receive(sourceId, message)
    }

    suspend fun loadAlert(sourceId: String, alertId: String): LoadResult =
        container.open()?.let { wakeups(it).load(sourceId, alertId) } ?: LoadResult.TRY_LATER

    suspend fun syncEndpoint(sourceId: String): SyncResult {
        val database = container.open() ?: return SyncResult.TRY_LATER
        val result = endpoints(database).sync(sourceId)
        if (result == SyncResult.CHANGED) enqueueServerCheck(context, sourceId)
        coordinator.afterSync(sourceId, result)
        return result
    }

    private suspend fun watch(database: PushinMailDatabase) {
        val servers = container.servers(database).observeAll().map { all -> all.map { Triple(it.sourceId, it.deviceId, it.status) } }
        val choice = SettingsRepository(database).observe().map { it.pushDistributor }
        combine(servers, choice, ::Pair).distinctUntilChanged().collect { handle { coordinator.reconcile() } }
    }

    private fun handle(work: suspend () -> Unit) {
        container.scope.launch {
            try {
                work()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(LOG_TAG, "Push work failed: ${describeSafely(error)}")
            }
        }
    }

    private fun wakeups(database: PushinMailDatabase) = WakeupAlerts(
        AlertRepository(database),
        container.serverFeed(database),
        container.delivery(database),
        container.now
    ) { sourceId, alertId -> enqueueAlertLoad(context, sourceId, alertId) }

    private fun endpoints(database: PushinMailDatabase) =
        PushEndpoints(container.servers(database), container.serverFeed(database), container.companion)

    private suspend fun parts(): PushParts? = container.open()?.let { database ->
        PushParts(container.servers(database), endpoints(database)) { SettingsRepository(database).load().pushDistributor }
    }
}
