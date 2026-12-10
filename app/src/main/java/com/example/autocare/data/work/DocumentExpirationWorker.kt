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
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.autocare.R
import com.example.autocare.data.local.AutoCareDatabaseProvider
import com.example.autocare.data.repository.ReminderRepository
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.example.autocare.ui.displayDate

/** Daily, inexact local notifications for document expiry; document contents stay on device. */
class DocumentExpirationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = notificationMutex.withLock { checkDocuments() }

    private suspend fun checkDocuments(): Result {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()
        if (!ReminderNotificationSettings.documentsEnabled(applicationContext) ||
            !notificationChannelAvailable(applicationContext, CHANNEL)) return Result.success()
        val database = AutoCareDatabaseProvider.get(applicationContext)
        val today = LocalDate.now()
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(CHANNEL, applicationContext.getString(R.string.reminders_documents_channel), NotificationManager.IMPORTANCE_DEFAULT))
        ReminderRepository(database).observeDocumentReminders().first().forEach { reminder ->
            if (!reminder.enabled) return@forEach
            val document = database.vehicleDocumentDao().getById(reminder.documentId) ?: return@forEach
            val expiry = document.expirationDate ?: return@forEach
            val days = ChronoUnit.DAYS.between(today, expiry).toInt()
            val offset = if (days < 0) -1 else reminder.notifyDaysBefore.split(',')
                .mapNotNull(String::toIntOrNull).filter { it >= days }.minOrNull() ?: return@forEach
            val sentKey = "${document.id}_$expiry"
            if (prefs.getInt(sentKey, Int.MAX_VALUE) <= offset) return@forEach
            val ownerDocument = document.vehicleId == null
            val ownerCar = if (ownerDocument) null else database.vehicleDao().getById(requireNotNull(document.vehicleId))
            val carLabel = ownerCar?.let { " · ${it.brand} ${it.model}" }.orEmpty()
            val message = when {
                days == 0 -> applicationContext.getString(R.string.reminders_doc_today)
                days < 0 -> applicationContext.getString(R.string.reminders_doc_expired, -days)
                else -> applicationContext.getString(R.string.reminders_doc_soon, days)
            }
            val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
                .setSmallIcon(R.drawable.ic_document)
                .setContentTitle(document.title + carLabel)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText("$message · ${expiry.displayDate()}"))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            runCatching { NotificationManagerCompat.from(applicationContext).notify("document", document.id.hashCode(), notification) }
                .onSuccess { prefs.edit().putInt(sentKey, offset).commit() }
        }
        return Result.success()
    }

    companion object {
        private const val PREFS = "document_expiration_notifications"
        private const val CHANNEL = "document_expiration"
        private val notificationMutex = Mutex()

        fun checkNow(context: Context) {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "document_expiration_now", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<DocumentExpirationWorker>().build(),
            )
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DocumentExpirationWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                "document_expiration_reminders",
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }
    }
}
