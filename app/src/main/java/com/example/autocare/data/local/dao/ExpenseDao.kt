package com.example.autocare.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.autocare.data.local.entity.ExpenseEntity
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

@Dao
interface ExpenseDao {
    @Query("SELECT * FROM expenses WHERE vehicleId = :vehicleId ORDER BY date DESC, id DESC")
    fun observeForVehicle(vehicleId: Long): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses WHERE id = :expenseId AND vehicleId = :vehicleId")
    suspend fun getById(vehicleId: Long, expenseId: Long): ExpenseEntity?

    @Query(
        "SELECT * FROM expenses WHERE vehicleId = :vehicleId AND category = :category " +
            "AND date >= :fromDate AND date <= :throughDate ORDER BY date DESC, id DESC",
    )
    fun observeForCategory(
        vehicleId: Long,
        category: String,
        fromDate: LocalDate,
        throughDate: LocalDate,
    ): Flow<List<ExpenseEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(expense: ExpenseEntity): Long

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(expense: ExpenseEntity): Int

    @Query("DELETE FROM expenses WHERE id = :expenseId AND vehicleId = :vehicleId")
    suspend fun deleteById(vehicleId: Long, expenseId: Long): Int

    @Query(
        "SELECT COALESCE(SUM(amountKopecks), 0) FROM expenses " +
            "WHERE vehicleId = :vehicleId AND category != 'FUEL' " +
            "AND date >= :fromDate AND date <= :throughDate",
    )
    fun observeOrdinaryExpenseTotal(
        vehicleId: Long,
        fromDate: LocalDate,
        throughDate: LocalDate,
    ): Flow<Long>

    @Query(
        "SELECT COALESCE(SUM(amountKopecks), 0) FROM expenses " +
            "WHERE vehicleId = :vehicleId AND category != 'FUEL' " +
            "AND date >= :fromDate AND date <= :throughDate",
    )
    suspend fun getOrdinaryExpenseTotal(
        vehicleId: Long,
        fromDate: LocalDate,
        throughDate: LocalDate,
    ): Long

    @Query(
        "SELECT " +
            "COALESCE((SELECT SUM(totalCostKopecks) FROM fuel_records " +
            "WHERE vehicleId = :vehicleId AND date >= :fromDate AND date <= :throughDate), 0) + " +
            "COALESCE((SELECT SUM(amountKopecks) FROM expenses " +
            "WHERE vehicleId = :vehicleId AND category != 'FUEL' " +
            "AND date >= :fromDate AND date <= :throughDate), 0)",
    )
    fun observeTotalSpending(
        vehicleId: Long,
        fromDate: LocalDate,
        throughDate: LocalDate,
    ): Flow<Long>

    @Query(
        "SELECT " +
            "COALESCE((SELECT SUM(totalCostKopecks) FROM fuel_records " +
            "WHERE vehicleId = :vehicleId AND date >= :fromDate AND date <= :throughDate), 0) + " +
            "COALESCE((SELECT SUM(amountKopecks) FROM expenses " +
            "WHERE vehicleId = :vehicleId AND category != 'FUEL' " +
            "AND date >= :fromDate AND date <= :throughDate), 0)",
    )
    suspend fun getTotalSpending(
        vehicleId: Long,
        fromDate: LocalDate,
        throughDate: LocalDate,
    ): Long
}
