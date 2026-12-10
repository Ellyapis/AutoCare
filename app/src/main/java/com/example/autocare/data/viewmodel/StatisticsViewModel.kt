package com.example.autocare.data.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.autocare.SelectedVehicleRepository
import com.example.autocare.R
import androidx.annotation.StringRes
import com.example.autocare.data.local.AutoCareDatabaseProvider
import com.example.autocare.data.repository.StatisticsRepository
import com.example.autocare.data.repository.StatisticsRecords
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn

data class StatisticsState(val records: StatisticsRecords? = null, val loading: Boolean = true, val error: Boolean = false, val vehicleId: Long? = null)

@OptIn(ExperimentalCoroutinesApi::class)
class StatisticsViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AutoCareDatabaseProvider.get(application)
    private val selection = SelectedVehicleRepository(application, database.vehicleDao())
    private val repository = StatisticsRepository(database)
    private val _period = MutableStateFlow(StatisticsPeriod.currentMonth())
    val period: StateFlow<StatisticsPeriod> = _period
    val state: StateFlow<StatisticsState> = selection.selectedVehicleId.flatMapLatest { id ->
        if (id == null) flowOf(StatisticsState(StatisticsRecords(emptyList(), emptyList(), emptyList()), loading = false))
        else repository.observe(id).combine(flowOf(Unit)) { records, _ -> StatisticsState(records, loading = false, vehicleId = id) }.onStart { emit(StatisticsState(vehicleId = id)) }
    }.catch { emit(StatisticsState(loading = false, error = true)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatisticsState())

    fun setPeriod(period: StatisticsPeriod) { _period.value = period }

    suspend fun recordsFor(vehicleId: Long): StatisticsRecords = repository.observe(vehicleId).first()
}

data class StatisticsPeriod(val start: LocalDate, val end: LocalDate, @StringRes val titleRes: Int, val allTime: Boolean = false) {
    init { require(!end.isBefore(start)) }
    companion object {
        fun currentMonth(today: LocalDate = LocalDate.now()) = StatisticsPeriod(today.withDayOfMonth(1), today, R.string.expense_current_month)
        fun named(kind: Int, today: LocalDate = LocalDate.now()): StatisticsPeriod {
            val month = today.withDayOfMonth(1)
            return when (kind) {
                0 -> currentMonth(today)
                1 -> { val end = month.minusDays(1); StatisticsPeriod(end.withDayOfMonth(1), end, R.string.expense_last_month) }
                2, 3 -> { val count = if (kind == 2) 3L else 6L; StatisticsPeriod(month.minusMonths(count - 1), today, if (kind == 2) R.string.stats_period_3 else R.string.stats_period_6) }
                4 -> StatisticsPeriod(today.withDayOfYear(1), today, R.string.expense_current_year)
                5 -> { val year = today.year - 1; StatisticsPeriod(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31), R.string.stats_period_last_year) }
                else -> StatisticsPeriod(LocalDate.of(1970, 1, 1), today, R.string.expense_all_time, true)
            }
        }
    }
}
