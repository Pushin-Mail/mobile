package io.github.pushinmail.mobile

import android.app.Application
import android.content.res.Configuration
import io.github.pushinmail.mobile.notifications.createAlertChannels
import kotlinx.coroutines.launch

class PushinMailApplication : Application() {
    val container: AppContainer by lazy { createAppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        createAlertChannels(this)
        container.scope.launch { container.resumeWork() }
        container.push.start()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        createAlertChannels(this)
    }
}
