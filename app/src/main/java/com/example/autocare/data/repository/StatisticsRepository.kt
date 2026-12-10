package com.example.autocare.data.repository

import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.entity.ExpenseEntity
import com.example.autocare.data.local.entity.FuelRecordEntity
import com.example.autocare.data.local.entity.ServiceRecordEntity
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

data class StatisticsRecords(
    val fuel: List<FuelRecordEntity>,
    val service: List<ServiceRecordEntity>,
    val expenses: List<ExpenseEntity>,
) {
    val fuelCost: Long get() = fuel.sumOf { it.totalCostKopecks }
    val serviceCost: Long get() = service.sumOf { it.costKopecks ?: 0L }
    val expenseCost: Long get() = expenses.sumOf { it.amountKopecks }
    val totalCost: Long get() = fuelCost + serviceCost + expenseCost

    fun during(start: LocalDate, end: LocalDate) = StatisticsRecords(
        fuel.filter { it.date in start..end },
        service.filter { it.date in start..end },
        expenses.filter { it.date in start..end },
    )
}

/** Observes the three canonical financial sources. ServiceRecord.costKopecks is the
 * repository-calculated final amount for both simple and detailed entry modes. */
class StatisticsRepository(database: AutoCareDatabase) {
    private val fuelDao = database.fuelRecordDao()
    private val serviceDao = database.serviceRecordDao()
    private val expenseDao = database.expenseDao()

    fun observe(vehicleId: Long): Flow<StatisticsRecords> = combine(
        fuelDao.observeForVehicle(vehicleId), serviceDao.observeForVehicle(vehicleId), expenseDao.observeForVehicle(vehicleId),
    ) { fuel, services, expenses ->
        // Fuel purchases are counted from fuel_records. Legacy FUEL rows remain in expense history.
        StatisticsRecords(fuel, services.map { it.serviceRecord }, expenses.filterNot { it.category == "FUEL" })
    }
}
