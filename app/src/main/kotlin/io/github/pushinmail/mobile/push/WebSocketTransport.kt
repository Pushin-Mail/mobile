package io.github.pushinmail.mobile.push

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.connectors.PushTransport
import io.github.pushinmail.mobile.data.secrets.describeSafely
import io.github.pushinmail.mobile.notifications.showPushPaused
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class WebSocketTransport(
    private val context: Context,
    private val startService: (Intent) -> Unit = { ContextCompat.startForegroundService(context, it) }
) : PushTransport {
    override val code = "websocket"
    private val wanted = MutableStateFlow<Set<String>?>(null)
    val sourceIds: StateFlow<Set<String>?> = wanted.asStateFlow()
    var isRunning = false

    override suspend fun serve(sourceIds: Set<String>) = withContext(Dispatchers.Main.immediate) {
        wanted.value = sourceIds
        if (sourceIds.isNotEmpty() && !isRunning) {
            try {
                startService(Intent(context, PushSocketService::class.java))
                isRunning = true
            } catch (error: IllegalStateException) {
                Log.w(LOG_TAG, "Android refused the push connection: ${describeSafely(error)}")
                showPushPaused(context)
            }
        }
    }
}
