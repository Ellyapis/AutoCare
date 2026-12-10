package com.example.autocare.data.repository

import androidx.room.withTransaction
import com.example.autocare.data.files.MediaFileStore
import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.entity.ExpenseEntity
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

class ExpenseRepository(private val database: AutoCareDatabase, mediaFileStore: MediaFileStore) {
    private val dao = database.expenseDao()
    private val cleanup = MediaFileCleanup(mediaFileStore, database.mediaPathDao())

    fun observeForVehicle(vehicleId: Long): Flow<List<ExpenseEntity>> = dao.observeForVehicle(vehicleId)

    fun observeTotalSpending(vehicleId: Long, from: LocalDate, through: LocalDate): Flow<Long> =
        dao.observeTotalSpending(vehicleId, from, through)

    suspend fun getTotalSpending(vehicleId: Long, from: LocalDate, through: LocalDate): Long =
        dao.getTotalSpending(vehicleId, from, through)

    suspend fun get(vehicleId: Long, id: Long): ExpenseEntity? = dao.getById(vehicleId, id)

    suspend fun add(expense: ExpenseEntity, stagedFiles: Collection<String> = emptyList()): Long {
        return database.withStagedFiles(cleanup, stagedFiles) {
            validate(expense)
            if (!database.vehicleDao().exists(expense.vehicleId)) throw RepositoryException.VehicleNotFound
            dao.insert(expense.copy(id = 0))
        }
    }

    suspend fun update(
        expense: ExpenseEntity,
        stagedFiles: Collection<String> = emptyList(),
    ) {
        var oldImagePath: String? = null
        database.withStagedFiles(cleanup, stagedFiles) {
            val existing = dao.getById(expense.vehicleId, expense.id) ?: throw RepositoryException.RecordNotFound
            validate(expense, allowLegacyFuel = existing.category == FUEL_CATEGORY)
            oldImagePath = existing.imagePath.takeIf { it != expense.imagePath }
            check(dao.update(expense.copy(updatedAt = System.currentTimeMillis())) == 1)
        }
        oldImagePath?.let { cleanup.afterCommit(listOf(it)) }
    }

    suspend fun delete(vehicleId: Long, expenseId: Long): Boolean {
        var oldImagePath: String? = null
        val deleted = database.withTransaction {
            val existing = dao.getById(vehicleId, expenseId) ?: return@withTransaction false
            oldImagePath = existing.imagePath
            dao.deleteById(vehicleId, expenseId) == 1
        }
        if (deleted) oldImagePath?.let { cleanup.afterCommit(listOf(it)) }
        return deleted
    }

    private fun validate(expense: ExpenseEntity, allowLegacyFuel: Boolean = false) {
        if (expense.amountKopecks < 0) throw RepositoryException.InvalidAmount
        if (!allowLegacyFuel && expense.category == FUEL_CATEGORY) throw RepositoryException.FuelExpenseMustBeFuelRecord
    }

    private companion object {
        const val FUEL_CATEGORY = "FUEL"
    }
}
