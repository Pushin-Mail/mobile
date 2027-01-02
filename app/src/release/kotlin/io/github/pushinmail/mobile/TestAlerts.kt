package io.github.pushinmail.mobile

import android.content.Context
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.notifications.AlertDelivery

val testAlerts: (suspend (Context, PushinMailDatabase, AlertDelivery) -> Unit)? = null
val testAlertsLabel: Int = R.string.app_name
