package io.github.pushinmail.mobile

import android.content.Context
import android.util.Log
import io.github.pushinmail.mobile.connectors.companion.CompanionClient
import io.github.pushinmail.mobile.connectors.companion.createCompanionHttp
import io.github.pushinmail.mobile.data.secrets.AndroidKeystoreBridge
import io.github.pushinmail.mobile.data.secrets.BackgroundKeys
import io.github.pushinmail.mobile.data.secrets.DatabaseKeySource
import io.github.pushinmail.mobile.data.secrets.FileSecretBlobStore
import io.github.pushinmail.mobile.data.secrets.KeyProtection
import io.github.pushinmail.mobile.data.secrets.KeystoreSecretVault
import io.github.pushinmail.mobile.data.secrets.SecretFailure
import io.github.pushinmail.mobile.data.secrets.SecretVault
import io.github.pushinmail.mobile.data.secrets.SecretVaultException
import io.github.pushinmail.mobile.data.secrets.describeSafely
import io.github.pushinmail.mobile.data.storage.AlertRepository
import io.github.pushinmail.mobile.data.storage.PairedServers
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.Retention
import io.github.pushinmail.mobile.data.storage.SourceRepository
import io.github.pushinmail.mobile.data.storage.openEncryptedDatabase
import io.github.pushinmail.mobile.notifications.AlertDelivery
import io.github.pushinmail.mobile.notifications.AlertKey
import io.github.pushinmail.mobile.notifications.AlertNotifier
import io.github.pushinmail.mobile.push.PushSystem
import io.github.pushinmail.mobile.servers.FeedResult
import io.github.pushinmail.mobile.servers.ServerFeed
import io.github.pushinmail.mobile.servers.ServerPairing
import io.github.pushinmail.mobile.servers.enqueueServerCheck
import io.ktor.client.HttpClient
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val LOG_TAG = "PushinMail"
private const val AUTO_REFRESH_INTERVAL_MS = 5L * 60 * 1000

sealed interface StorageState {
    data object Opening : StorageState
    data class Ready(val database: PushinMailDatabase) : StorageState
    data class Failed(val failure: SecretFailure?) : StorageState
}

class AppContainer(
    context: Context,
    private val vault: SecretVault,
    private val keyProtection: () -> KeyProtection,
    private val openDatabase: () -> PushinMailDatabase,
    private val deleteDatabase: () -> Unit,
    val now: () -> Long = System::currentTimeMillis,
    newHttpClient: () -> HttpClient = ::createCompanionHttp,
    private val scheduleServerCheck: (String) -> Unit = { enqueueServerCheck(context, it) }
) {
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, error -> Log.e(LOG_TAG, "Background work failed: ${describeSafely(error)}") }
    )
    val notifier = AlertNotifier(context)
    internal val companion by lazy { CompanionClient(newHttpClient()) }
    private val pairingCalls = Mutex()
    private val opening = Mutex()
    private val state = MutableStateFlow<StorageState>(StorageState.Opening)
    val storage: StateFlow<StorageState> = state.asStateFlow()

    suspend fun open(): PushinMailDatabase? = withContext(Dispatchers.IO) { opening.withLock { openLocked() } }

    suspend fun eraseUnreadableData() {
        withContext(Dispatchers.IO) {
            opening.withLock {
                val failure = (state.value as? StorageState.Failed)?.failure
                if (failure?.needsReconnect != true) return@withLock
                deleteDatabase()
                vault.deleteEverything()
                openLocked()
            }
        }
    }

    suspend fun resumeWork() {
        val database = open() ?: return
        Retention(database, now).prune()
        delivery(database).deliverPending()
    }

    fun delivery(database: PushinMailDatabase) = AlertDelivery(database, notifier, now)

    fun servers(database: PushinMailDatabase) = PairedServers(database, vault, now)

    fun sources(database: PushinMailDatabase) = SourceRepository(database, vault)

    fun pairing(database: PushinMailDatabase) = ServerPairing(servers(database), companion, pairingCalls)

    fun serverFeed(database: PushinMailDatabase) =
        ServerFeed(database, servers(database), companion, delivery(database), now, scheduleServerCheck)

    suspend fun loadFullText(key: AlertKey): Boolean = scope.async {
        try {
            val database = open() ?: return@async false
            val alerts = AlertRepository(database)
            alerts.find(key.sourceId, key.alertId)
                ?.takeIf { it.suppressionCode == null }
                ?.let { serverFeed(database).loadFullText(it) }
            alerts.find(key.sourceId, key.alertId)?.bodyText != null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(LOG_TAG, "Could not load an alert: ${describeSafely(error)}")
            false
        }
    }.await()

    private val refreshed = MutableStateFlow<Map<String, FeedResult>>(emptyMap())
    val feedResults: StateFlow<Map<String, FeedResult>> = refreshed.asStateFlow()
    private val lastAutoRefresh = AtomicLong(-AUTO_REFRESH_INTERVAL_MS)

    suspend fun refreshServer(sourceId: String) {
        val database = open() ?: return
        val result = serverFeed(database).refresh(sourceId)
        refreshed.update { it + (sourceId to result) }
    }

    suspend fun refreshServersOnOpen() {
        val database = open() ?: return
        val last = lastAutoRefresh.get()
        if (now() - last in 0 until AUTO_REFRESH_INTERVAL_MS) return
        if (!lastAutoRefresh.compareAndSet(last, now())) return
        servers(database).all().forEach { refreshServer(it.sourceId) }
    }

    val push by lazy { PushSystem(context, this) }

    suspend fun unpair(sourceId: String) {
        val database = open() ?: return
        push.forget(sourceId)
        AlertDelivery.withoutNotifying {
            servers(database).remove(sourceId)
            notifier.dismissSource(sourceId)
        }
    }

    suspend fun hasSoftwareKeystore(): Boolean = withContext(Dispatchers.IO) {
        try {
            keyProtection() == KeyProtection.SOFTWARE
        } catch (error: SecretVaultException) {
            Log.w(LOG_TAG, "Key protection is unknown: ${describeSafely(error)}")
            false
        }
    }

    private suspend fun openLocked(): PushinMailDatabase? {
        (state.value as? StorageState.Ready)?.let { return it.database }
        var database: PushinMailDatabase? = null
        try {
            database = openDatabase()
            database.settings().load()
            state.value = StorageState.Ready(database)
            return database
        } catch (error: CancellationException) {
            database?.close()
            throw error
        } catch (error: Exception) {
            database?.close()
            Log.e(LOG_TAG, "Could not open storage: ${describeSafely(error)}")
            state.value = StorageState.Failed((error as? SecretVaultException)?.failure)
            return null
        }
    }
}

fun createAppContainer(context: Context): AppContainer {
    val keystore = AndroidKeystoreBridge()
    val vault = KeystoreSecretVault(keystore, FileSecretBlobStore(context.noBackupFilesDir.resolve("secrets")))
    val databaseFile = context.getDatabasePath(PushinMailDatabase.FILE_NAME)
    val keys = DatabaseKeySource(vault, databaseFile::exists)
    return AppContainer(
        context = context,
        vault = vault,
        keyProtection = { keystore.protectionOf(BackgroundKeys.secrets) },
        openDatabase = { openEncryptedDatabase(context, keys.openKey()) },
        deleteDatabase = {
            check(context.deleteDatabase(databaseFile.name) || !databaseFile.exists()) { "Could not delete the database" }
        }
    )
}
