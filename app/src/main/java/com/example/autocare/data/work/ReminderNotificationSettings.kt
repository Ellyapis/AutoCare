package com.example.autocare.data.work

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat

internal object ReminderNotificationSettings {
    private const val PREFS = "reminder_notification_settings"
    private const val SERVICE = "service"
    private const val DOCUMENTS = "documents"

    fun serviceEnabled(context: Context): Boolean = preferences(context).getBoolean(SERVICE, true)

    fun documentsEnabled(context: Context): Boolean = preferences(context).getBoolean(DOCUMENTS, true)

    fun setService(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(SERVICE, enabled).apply()
    }

    fun setDocuments(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(DOCUMENTS, enabled).apply()
    }

    private fun preferences(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

internal fun notificationChannelAvailable(context: Context, channelId: String): Boolean {
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
    if (android.os.Build.VERSION.SDK_INT < 26) return true
    val manager = context.getSystemService(NotificationManager::class.java)
    return manager.getNotificationChannel(channelId)?.importance != NotificationManager.IMPORTANCE_NONE
}
