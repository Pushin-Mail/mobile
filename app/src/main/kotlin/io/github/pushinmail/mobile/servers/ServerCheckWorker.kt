package io.github.pushinmail.mobile.servers

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.pushinmail.mobile.PushinMailApplication
import io.github.pushinmail.mobile.data.storage.PairedServers
import java.util.concurrent.TimeUnit

private const val SOURCE_ID = "source_id"
private const val MAX_CHECKS = 6

internal val onlineOnly = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

fun enqueueServerCheck(context: Context, sourceId: String) {
    val request = OneTimeWorkRequest.Builder(ServerCheckWorker::class.java)
        .setInputData(workDataOf(SOURCE_ID to sourceId))
        .setConstraints(onlineOnly)
        .setInitialDelay(PairedServers.STALE_TOKEN_WINDOW_MS + 5_000, TimeUnit.MILLISECONDS)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork("server-check:$sourceId", ExistingWorkPolicy.KEEP, request)
}

class ServerCheckWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as PushinMailApplication).container
        val sourceId = inputData.getString(SOURCE_ID) ?: return Result.failure()
        val database = container.open() ?: return retryOrStop()
        return when (container.serverFeed(database).refresh(sourceId)) {
            FeedResult.UPDATED, FeedResult.NEEDS_PAIRING -> Result.success()
            FeedResult.NOT_CONFIRMED, FeedResult.UNAVAILABLE -> retryOrStop()
        }
    }

    private fun retryOrStop(): Result = if (runAttemptCount < MAX_CHECKS) Result.retry() else Result.failure()
}
