package io.github.pushinmail.mobile.notifications

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.data.secrets.describeSafely

class AlertHandoffActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handoffRequestFrom(intent)?.let { request ->
            AlertNotifier(this).dismiss(request.placement)
            openMessage(this, request)
        }
        finish()
    }
}

private const val EMAIL_KIND = "email"
private const val CHAT_KIND = "chat"

private val appPackages: Map<String, List<String>> = mapOf(
    "gmail" to listOf("com.google.android.gm"),
    "outlook" to listOf("com.microsoft.office.outlook"),
    "ms_graph" to listOf("com.microsoft.office.outlook"),
    "fastmail" to listOf("com.fastmail.app"),
    "yahoo" to listOf("com.yahoo.mobile.client.android.mail"),
    "zoho" to listOf("com.zoho.mail"),
    "matrix" to listOf("io.element.android.x", "im.vector.app")
)

enum class MessageApp { MAIL, CHAT, UNKNOWN_CHAT, NONE }

internal fun messageAppFor(context: Context, provider: String, sourceKind: String): MessageApp = when (sourceKind) {
    EMAIL_KIND -> MessageApp.MAIL
    CHAT_KIND -> if (launchersFor(context, provider).isEmpty()) MessageApp.UNKNOWN_CHAT else MessageApp.CHAT
    else -> MessageApp.NONE
}

internal fun openMessage(context: Context, request: HandoffRequest) {
    if (!openMessageApp(context, request.provider, request.sourceKind)) {
        context.startActivity(showAlertIntent(context, request.key))
    }
}

internal fun openMessageApp(context: Context, provider: String, sourceKind: String): Boolean {
    val mailApp = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
        .takeIf { sourceKind == EMAIL_KIND }
    return (launchersFor(context, provider) + listOfNotNull(mailApp)).any { open(context, it) }
}

private fun launchersFor(context: Context, provider: String): List<Intent> =
    appPackages[provider].orEmpty().mapNotNull(context.packageManager::getLaunchIntentForPackage)

private fun open(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (error: ActivityNotFoundException) {
    Log.i(LOG_TAG, "No app for this alert: ${describeSafely(error)}")
    false
} catch (error: SecurityException) {
    Log.w(LOG_TAG, "An app refused this alert: ${describeSafely(error)}")
    false
}
