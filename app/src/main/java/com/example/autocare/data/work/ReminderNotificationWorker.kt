package com.example.autocare.data.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.autocare.R
import com.example.autocare.data.local.AutoCareDatabaseProvider
import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.repository.SERVICE_SOON_DAYS
import com.example.autocare.data.repository.SERVICE_SOON_KM
import com.example.autocare.ui.displayDate
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ReminderNotificationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = notificationMutex.withLock { checkReminders() }

    private suspend fun checkReminders(): Result {
        val vehicleId = inputData.getLong(KEY_VEHICLE_ID, -1L)
        if (vehicleId < 0) return Result.failure()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()
        if (!ReminderNotificationSettings.serviceEnabled(applicationContext) ||
            !notificationChannelAvailable(applicationContext, CHANNEL_ID)) return Result.success()
        val database = AutoCareDatabaseProvider.get(applicationContext)
        val vehicle = database.vehicleDao().getById(vehicleId) ?: return Result.success()
        val preferences = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now()
        val notificationManager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) notificationManager.createNotificationChannel(NotificationChannel(CHANNEL_ID, applicationContext.getString(R.string.reminders_service_channel), NotificationManager.IMPORTANCE_DEFAULT))
        database.reminderDao().observeForVehicle(vehicleId).first().forEach { reminder ->
            if (!reminder.notificationEnabled || reminder.status != ReminderEntity.PENDING) return@forEach
            val days = reminder.dueDate?.let { java.time.temporal.ChronoUnit.DAYS.between(today, it) }
            val mileage = reminder.dueMileageKm?.minus(vehicle.currentMileageKm)
            val due = days?.let { it <= 0 } == true || mileage?.let { it <= 0 } == true
            val near = days?.let { it <= SERVICE_SOON_DAYS } == true ||
                mileage?.let { it <= SERVICE_SOON_KM } == true
            if (!near) return@forEach
            val key = "${vehicleId}_${reminder.id}_${reminder.dueDate}_${reminder.dueMileageKm}"
            val stage = if (due) 2 else 1
            if (preferences.getInt(key, 0) >= stage) return@forEach
            val deadline = listOfNotNull(reminder.dueDate?.displayDate(), reminder.dueMileageKm?.let {
                applicationContext.getString(R.string.mileage_value, it)
            }).joinToString(" · ")
            val title = applicationContext.getString(
                if (due) R.string.reminders_service_due else R.string.reminders_service_soon,
            )
            val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_service)
                .setContentTitle(title)
                .setContentText("${reminder.title}${if (deadline.isNotEmpty()) " · $deadline" else ""}")
                .setStyle(NotificationCompat.BigTextStyle().bigText("${reminder.title}${if (deadline.isNotEmpty()) "\n$deadline" else ""}"))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .build()
            runCatching { NotificationManagerCompat.from(applicationContext).notify("service", reminder.id.hashCode(), notification) }
                .onSuccess { preferences.edit().putInt(key, stage).commit() }
        }
        return Result.success()
    }

    companion object {
        private const val KEY_VEHICLE_ID = "vehicleId"
        private const val PREFS = "service_reminder_notifications"
        private const val CHANNEL_ID = "service_reminders"
        private val notificationMutex = Mutex()

        fun checkNow(context: Context, vehicleId: Long) {
            val request = OneTimeWorkRequestBuilder<ReminderNotificationWorker>()
                .setInputData(Data.Builder().putLong(KEY_VEHICLE_ID, vehicleId).build())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "service_reminders_now_$vehicleId", ExistingWorkPolicy.APPEND_OR_REPLACE, request,
            )
        }

        fun schedule(context: Context, vehicleId: Long, enabled: Boolean) {
            val manager = WorkManager.getInstance(context.applicationContext)
            val name = "service_reminders_$vehicleId"
            if (!enabled) {
                manager.cancelUniqueWork(name)
                return
            }
            val request = PeriodicWorkRequestBuilder<ReminderNotificationWorker>(1, TimeUnit.DAYS)
                .setInputData(Data.Builder().putLong(KEY_VEHICLE_ID, vehicleId).build())
                .build()
            manager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
