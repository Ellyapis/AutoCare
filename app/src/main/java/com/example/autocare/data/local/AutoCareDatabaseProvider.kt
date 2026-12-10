package com.example.autocare.data.local

import android.content.Context
import androidx.room.Room
import com.example.autocare.data.backup.LocalBackupManager
import com.example.autocare.data.work.LocalBackupWorker

object AutoCareDatabaseProvider {
    const val DATABASE_NAME = "autocare.db"

    private var instance: AutoCareDatabase? = null

    @Synchronized
    fun get(context: Context): AutoCareDatabase {
        instance?.let { return it }
        val app = context.applicationContext
        prepareStorage(app)
        return build(app, DATABASE_NAME).also {
            LocalBackupWorker.observeChanges(app, it)
            instance = it
        }
    }

    @Synchronized
    internal fun prepareStorage(context: Context) {
        if (instance == null) LocalBackupManager(context).recoverBeforeOpen()
    }

    internal fun build(context: Context, name: String): AutoCareDatabase =
        Room.databaseBuilder(context, AutoCareDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()

    @Synchronized
    fun close() {
        instance?.close()
        instance = null
    }
}
