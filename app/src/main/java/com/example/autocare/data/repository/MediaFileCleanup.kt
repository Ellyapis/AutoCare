package com.example.autocare.data.repository

import android.util.Log
import com.example.autocare.data.files.MediaFileStore
import com.example.autocare.data.local.dao.MediaPathDao

internal class MediaFileCleanup(
    private val mediaFileStore: MediaFileStore,
    private val mediaPathDao: MediaPathDao,
) {
    suspend fun rollbackStaged(paths: Collection<String>) {
        paths.distinct().forEach { path -> deleteIfUnreferenced(path) }
    }

    suspend fun afterCommit(paths: Collection<String>) {
        paths.distinct().forEach { path -> deleteIfUnreferenced(path) }
    }

    private suspend fun deleteIfUnreferenced(path: String) {
        if (mediaPathDao.isReferenced(path)) return
        runCatching { mediaFileStore.delete(path) }
            .onFailure { Log.w(TAG, "Media cleanup deferred for an orphaned file", it) }
    }

    private companion object {
        const val TAG = "AutoCareMedia"
    }
}
