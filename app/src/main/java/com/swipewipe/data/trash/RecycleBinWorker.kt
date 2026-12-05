package com.swipewipe.data.trash

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.swipewipe.app.SwipeWipeApplication
import com.swipewipe.core.model.TrashState
import java.util.concurrent.TimeUnit

class RecycleBinWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        val container = (applicationContext as SwipeWipeApplication).container
        val repository = container.trashRepository
        repository.reconcileInterruptedOperations()
        val now = System.currentTimeMillis()
        val expiring = repository.binItems().filter { item ->
            val expiry = item.expiresAtMillis
            item.state == TrashState.IN_BIN && expiry != null && expiry > now && expiry - now <= TimeUnit.HOURS.toMillis(36)
        }
        if (expiring.isNotEmpty() && container.settingsRepository.current().expirationNotifications) {
            CleanupNotifications(applicationContext).showExpiringSoon(expiring.size, expiring.sumOf { it.sizeBytes })
        }
        repository.purgeExpired(now)
        Result.success()
    } catch (_: Exception) {
        if (runAttemptCount < 4) Result.retry() else Result.failure()
    }
}

object RecycleBinScheduler {
    private const val PERIODIC = "recoverable-media-expiry"
    private const val STARTUP = "recoverable-media-startup-reconcile"

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        val constraints = Constraints.Builder().setRequiresBatteryNotLow(true).build()
        manager.enqueueUniquePeriodicWork(
            PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<RecycleBinWorker>(12, TimeUnit.HOURS, 1, TimeUnit.HOURS)
                .setConstraints(constraints).build(),
        )
        manager.enqueueUniqueWork(
            STARTUP,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<RecycleBinWorker>().build(),
        )
    }
}
