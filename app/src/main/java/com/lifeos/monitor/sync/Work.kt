package com.lifeos.monitor.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.*
import com.lifeos.monitor.data.Prefs
import java.util.concurrent.TimeUnit

class CollectWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result { SyncEngine.collectAndUpload(applicationContext); return Result.success() }
}
class UploadWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result =
        if (SyncEngine.upload(applicationContext)) Result.success() else if (runAttemptCount < 10) Result.retry() else Result.failure()
}

object Scheduler {
    /** Android decides the exact time (min interval 15 min, Doze/battery limits apply). We ask for every 20 min. */
    fun ensure(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<CollectWorker>(20, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("collect", ExistingPeriodicWorkPolicy.KEEP, req)
    }
    fun collectNow(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniqueWork("collect-now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<CollectWorker>().build())
    }
    /** Runs automatically as soon as a network connection exists (covers reconnection after offline periods). */
    fun uploadWhenOnline(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("upload", ExistingWorkPolicy.KEEP, req)
    }
}

class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        when (i.action) {
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_DATE_CHANGED -> Prefs(ctx).recompute = true   // rebuild day buckets
        }
        Scheduler.ensure(ctx); Scheduler.collectNow(ctx)
    }
}
