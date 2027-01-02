package io.github.pushinmail.mobile.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.pushinmail.mobile.PushinMailApplication
import kotlinx.coroutines.launch

private val handledActions =
    setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_PACKAGE_FULLY_REMOVED)

class PushSystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in handledActions) return
        val container = (context.applicationContext as PushinMailApplication).container
        val pending = goAsync()
        container.scope.launch {
            try {
                container.push.reconcile()
            } finally {
                pending.finish()
            }
        }
    }
}
