package io.github.pushinmail.mobile

import android.content.Context
import android.util.Log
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
import io.github.pushinmail.mobile.data.storage.PushinMailDatabase
import io.github.pushinmail.mobile.data.storage.Retention
import io.github.pushinmail.mobile.data.storage.openEncryptedDatabase
import io.github.pushinmail.mobile.notifications.AlertDelivery
import io.github.pushinmail.mobile.notifications.AlertNotifier
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val LOG_TAG = "PushinMail"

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
    val now: () -> Long = System::currentTimeMillis
) {
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, error -> Log.e(LOG_TAG, "Background work failed: ${describeSafely(error)}") }
    )
    val notifier = AlertNotifier(context)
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
