package io.github.pushinmail.mobile.push

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.pushinmail.mobile.PushinMailApplication
import io.github.pushinmail.mobile.servers.onlineOnly
import java.util.concurrent.TimeUnit

private const val SOURCE_ID = "source_id"
private const val ALERT_ID = "alert_id"
private const val BACKOFF_SECONDS = 15L
private const val FETCH_DELAY_SECONDS = 15L
private const val MAX_FETCHES = 10

fun enqueueAlertLoad(context: Context, sourceId: String, alertId: String) = enqueue(
    context,
    "alert-load:$sourceId:$alertId",
    ExistingWorkPolicy.KEEP,
    OneTimeWorkRequest.Builder(AlertLoadWorker::class.java)
        .setInputData(workDataOf(SOURCE_ID to sourceId, ALERT_ID to alertId))
        .setInitialDelay(FETCH_DELAY_SECONDS, TimeUnit.SECONDS)
)

fun enqueueEndpointSync(context: Context, sourceId: String) = enqueue(
    context,
    "push-address:$sourceId",
    ExistingWorkPolicy.REPLACE,
    OneTimeWorkRequest.Builder(EndpointSyncWorker::class.java).setInputData(workDataOf(SOURCE_ID to sourceId))
)

private fun enqueue(context: Context, name: String, policy: ExistingWorkPolicy, request: OneTimeWorkRequest.Builder) {
    val work = request.setConstraints(onlineOnly)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(name, policy, work)
}

class AlertLoadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val push = (applicationContext as PushinMailApplication).container.push
        val sourceId = inputData.getString(SOURCE_ID) ?: return Result.failure()
        val alertId = inputData.getString(ALERT_ID) ?: return Result.failure()
        return loadWorkResult(push.loadAlert(sourceId, alertId), runAttemptCount)
    }
}

class EndpointSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val push = (applicationContext as PushinMailApplication).container.push
        val sourceId = inputData.getString(SOURCE_ID) ?: return Result.failure()
        return when (push.syncEndpoint(sourceId)) {
            SyncResult.UNCHANGED, SyncResult.CHANGED -> Result.success()
            SyncResult.TRY_LATER -> Result.retry()
            SyncResult.REFUSED -> Result.failure()
        }
    }
}

internal fun loadWorkResult(result: LoadResult, attempts: Int): ListenableWorker.Result = when (result) {
    LoadResult.DONE -> ListenableWorker.Result.success()
    LoadResult.UNAVAILABLE -> ListenableWorker.Result.failure()
    LoadResult.TRY_LATER ->
        if (attempts < MAX_FETCHES) ListenableWorker.Result.retry() else ListenableWorker.Result.failure()
}
