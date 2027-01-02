package io.github.pushinmail.mobile.push

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import io.github.pushinmail.mobile.LOG_TAG
import io.github.pushinmail.mobile.data.secrets.describeSafely
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

private const val MAX_AWAKE_MS = 60_000L

data class PushApp(val packageName: String, val label: String)

internal fun labelOf(context: Context, packageName: String): String = try {
    val manager = context.packageManager
    manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
} catch (_: PackageManager.NameNotFoundException) {
    packageName
}

internal fun defaultNetwork(context: Context): Flow<Network?> = callbackFlow {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    var current: Network? = null
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            current = network
            trySend(network)
        }

        override fun onLost(network: Network) {
            if (network == current) trySend(null)
        }
    }
    trySend(null)
    manager.registerDefaultNetworkCallback(callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()

internal fun Context.stayAwake(): AutoCloseable {
    val lock = getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PushinMail:push")
    lock.acquire(MAX_AWAKE_MS)
    return AutoCloseable { if (lock.isHeld) lock.release() }
}

fun isBatteryRestricted(context: Context): Boolean =
    !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

fun openBatterySettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    } catch (error: ActivityNotFoundException) {
        Log.i(LOG_TAG, "No battery settings on this phone: ${describeSafely(error)}")
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}
