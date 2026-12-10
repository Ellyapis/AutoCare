package com.example.autocare.data.work

import android.content.Context
import android.util.Log
import androidx.room.InvalidationTracker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.autocare.data.backup.LocalBackupManager
import com.example.autocare.data.local.AutoCareDatabase
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class LocalBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val manager = LocalBackupManager(applicationContext)
        if (!manager.isDatabasePresent()) return Result.success()
        val kind = if (inputData.getBoolean(DAILY, false)) LocalBackupManager.Kind.DAILY
        else LocalBackupManager.Kind.CHANGE
        return try {
            manager.createBackup(kind)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "Local snapshot failed", failure)
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "AutoCareBackup"
        private const val DAILY = "daily"
        private const val CHANGE_WORK = "local_backup_on_change"
        private const val DAILY_WORK = "local_backup_daily"

        internal fun observeChanges(context: Context, database: AutoCareDatabase) {
            // Register before Room opens so that the first successful write is observed as well.
            database.invalidationTracker.addObserver(
                object : InvalidationTracker.Observer(
                    "vehicles", "fuel_records", "expenses", "service_records", "service_parts",
                    "service_photos", "reminders", "vehicle_documents", "document_reminders",
                ) {
                    override fun onInvalidated(tables: Set<String>) {
                        val request = OneTimeWorkRequestBuilder<LocalBackupWorker>().build()
                        // Keep a follow-up when a write commits while a snapshot is already running.
                        WorkManager.getInstance(context).enqueueUniqueWork(
                            CHANGE_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request,
                        )
                    }
                },
            )
        }

        fun scheduleDaily(context: Context) {
            val request = PeriodicWorkRequestBuilder<LocalBackupWorker>(1, TimeUnit.DAYS)
                .setInputData(workDataOf(DAILY to true))
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                DAILY_WORK, ExistingPeriodicWorkPolicy.KEEP, request,
            )
        }
    }
}
