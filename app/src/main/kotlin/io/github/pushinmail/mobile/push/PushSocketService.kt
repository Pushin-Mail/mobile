package io.github.pushinmail.mobile.push

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.PushinMailApplication
import io.github.pushinmail.mobile.StorageState
import io.github.pushinmail.mobile.data.secrets.describeSafely
import io.github.pushinmail.mobile.notifications.SYNC_NOTIFICATION_ID
import io.github.pushinmail.mobile.notifications.backgroundSyncNotification
import io.github.pushinmail.mobile.notifications.clearPushPaused
import io.github.pushinmail.mobile.notifications.showPushPaused
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

class PushSocketService : Service() {
    private val scope = MainScope()
    private val push by lazy { (application as PushinMailApplication).container.push }

    override fun onCreate() {
        super.onCreate()
        push.socket.isRunning = true
        scope.launch {
            (application as PushinMailApplication).container.storage.first { it is StorageState.Failed }
            stop()
        }
        scope.launch {
            combine(push.socket.sourceIds.filterNotNull(), defaultNetwork(this@PushSocketService), ::Pair)
                .collectLatest { (sourceIds, network) ->
                    if (sourceIds.isEmpty()) {
                        stop()
                    } else if (network != null) {
                        listenTo(sourceIds)
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, SYNC_NOTIFICATION_ID, backgroundSyncNotification(this), type)
            clearPushPaused(this)
        } catch (error: IllegalStateException) {
            Log.w(LOG_TAG, "Android refused the push connection: ${describeSafely(error)}")
            showPushPaused(this)
            stop()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        push.socket.isRunning = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun listenTo(sourceIds: Set<String>) = supervisorScope {
        sourceIds.forEach { sourceId ->
            launch(Dispatchers.Default) { push.listener.listen(sourceId) { work -> stayAwake().use { work() } } }
        }
    }

    private fun stop() {
        push.socket.isRunning = false
        stopSelf()
    }
}
