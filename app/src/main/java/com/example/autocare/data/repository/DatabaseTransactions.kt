package com.example.autocare.data.repository

import androidx.room.withTransaction
import com.example.autocare.data.local.AutoCareDatabase

internal suspend fun <T> AutoCareDatabase.withStagedFiles(
    cleanup: MediaFileCleanup,
    stagedPaths: Collection<String> = emptyList(),
    block: suspend () -> T,
): T = try {
    withTransaction(block)
} catch (failure: Throwable) {
    cleanup.rollbackStaged(stagedPaths)
    throw failure
}
