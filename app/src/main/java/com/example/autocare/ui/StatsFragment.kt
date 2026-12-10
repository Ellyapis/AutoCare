package com.example.autocare.ui

import android.app.DatePickerDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.LinearLayout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.autocare.data.local.entity.ExpenseEntity
import com.example.autocare.R
import com.example.autocare.data.local.entity.FuelRecordEntity
import com.example.autocare.data.local.entity.ServiceRecordEntity
import com.example.autocare.data.repository.FuelConsumptionCalculator
import com.example.autocare.data.repository.StatisticsRecords
import com.example.autocare.data.viewmodel.StatisticsPeriod
import com.example.autocare.data.viewmodel.StatisticsViewModel
import com.example.autocare.data.viewmodel.VehicleViewModel
import com.example.autocare.databinding.FragmentStatsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.launch

class StatsFragment : Fragment() {
    private var _binding: FragmentStatsBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val vm: StatisticsViewModel by activityViewModels()
    private val vehicleVm: VehicleViewModel by activityViewModels()
    private var currentPeriod = StatisticsPeriod.currentMonth()
    private var choosingPeriod = false
    private var trendMode = 0
    private val periodNames get() = listOf(getString(R.string.expense_current_month), getString(R.string.expense_last_month), getString(R.string.stats_period_3), getString(R.string.stats_period_6), getString(R.string.expense_current_year), getString(R.string.stats_period_last_year), getString(R.string.expense_all_time), getString(R.string.stats_period_custom))

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentStatsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.periodSpinner.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, periodNames)
        binding.periodSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, v: View?, position: Int, id: Long) {
                if (choosingPeriod) { choosingPeriod = false; return }
                if (position == 7) chooseRange() else { currentPeriod = StatisticsPeriod.named(position); vm.setPeriod(currentPeriod); renderState() }
            }
        }
        binding.totalCard.setOnClickListener { showDetails(getString(R.string.stats_all_spend), rows()) }
        binding.fuelCard.setOnClickListener { showDetails(getString(R.string.nav_fuel), vm.state.value.records?.fuel.orEmpty().filter { currentPeriod.contains(it.date) }.map { getString(R.string.stats_fuel_detail, it.date.displayDate(), decimal(it.fuelVolumeMl / 1000.0, 1), money(it.totalCostKopecks)) }) }
        binding.categoriesCard.setOnClickListener { showDetails(getString(R.string.stats_other_spend), vm.state.value.records?.expenses.orEmpty().filter { currentPeriod.contains(it.date) }.map { "${it.date.displayDate()} · ${it.title} · ${money(it.amountKopecks)}" }) }
        binding.trendCard.setOnClickListener { trendMode = (trendMode + 1) % 3; renderState() }
        binding.statsEmptyState.root.isVisible = false
        binding.statsEmptyState.emptyTitle.setText(R.string.stats_no_vehicles_title)
        binding.statsEmptyState.emptyMessage.setText(R.string.stats_no_vehicles_message)
        binding.statsEmptyState.emptyAction.setText(R.string.add_vehicle)
        binding.statsEmptyState.emptyAction.isVisible = true
        binding.statsEmptyState.emptyAction.setOnClickListener { findNavController().navigate(com.example.autocare.R.id.garageFragment) }
        binding.vehicleName.setOnClickListener { compareVehicles() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.state.collect { renderState() } }
                launch { vm.period.collect { currentPeriod = it; renderState() } }
                launch { vehicleVm.selectedVehicle.collect { car -> binding.vehicleName.text = car?.let { "${it.brand} ${it.model}" } ?: getString(R.string.stats_no_car); renderState() } }
            }
        }
    }

    private fun renderState() {
        val b = _binding ?: return
        val state = vm.state.value
        val car = vehicleVm.selectedVehicle.value
        val noVehicle = car == null
        b.vehicleName.isVisible = !noVehicle
        b.periodSpinner.isVisible = !noVehicle
        b.loading.isVisible = !noVehicle && (state.loading || state.error)
        b.loading.setText(if (state.error) R.string.stats_load_failed else R.string.stats_loading_label)
        b.statsEmptyState.root.isVisible = noVehicle
        b.statsContent.isVisible = !noVehicle && !state.loading && !state.error && state.records != null
        if (noVehicle) return
        if (state.error || state.loading || state.vehicleId != car?.id) {
            b.statsContent.isVisible = false
            return
        }
        val data = state.records ?: return
        val periodData = data.during(currentPeriod.start, currentPeriod.end)
        val fuel = periodData.fuel
        val services = periodData.service
        val expenses = periodData.expenses
        val fuelSum = periodData.fuelCost
        val serviceSum = periodData.serviceCost
        val otherSum = periodData.expenseCost
        val total = periodData.totalCost
        val prior = previousPeriod()
        val prevTotal = prior?.let { data.during(it.start, it.end).totalCost } ?: 0L
        val delta = total - prevTotal
        val percent = if (prevTotal == 0L) getString(R.string.stats_no_comparison) else getString(R.string.stats_change_percent, (if (delta > 0) "+" else "") + percent(delta, prevTotal))
        b.totalCard.text = money(total)
        b.totalBreakdown.text = getString(R.string.stats_breakdown_line, money(fuelSum), money(serviceSum), money(otherSum))
        b.periodChange.text = if (prevTotal == 0L) {
            percent
        } else {
            getString(
                if (delta >= 0) R.string.stats_change_increase else R.string.stats_change_decrease,
                money(kotlin.math.abs(delta)),
                percent,
            )
        }

        val intervals = FuelConsumptionCalculator.completedIntervals(data.fuel).filter { currentPeriod.contains(it.endDate) }
        val intervalLitres = intervals.sumOf { it.litresMl }
        val intervalDistance = intervals.sumOf { it.distanceKm }
        val avg = if (intervalDistance > 0) intervalLitres.toDouble() / intervalDistance / 1_000.0 * 100 else null
        val min = intervals.minOfOrNull { it.litresPer100Km }
        val max = intervals.maxOfOrNull { it.litresPer100Km }
        val completeIds = intervals.size // interval details are validated by the shared calculator
        val liters = fuel.sumOf { it.fuelVolumeMl }
        val price = if (liters > 0) BigDecimal.valueOf(fuelSum).multiply(BigDecimal.valueOf(1000)).divide(BigDecimal.valueOf(liters), 0, java.math.RoundingMode.HALF_UP).toLong() else null
        val coveredKm = intervals.sumOf { it.distanceKm }
        setRows(b.fuelRows, listOf(
            getString(R.string.expense_fuel_count) to fuel.size.toString(),
            getString(R.string.stats_fuel_spend_label) to money(fuelSum),
            getString(R.string.stats_fuel_volume) to getString(R.string.stats_litres, decimal(liters / 1000.0, 1)),
            getString(R.string.stats_fuel_price) to (price?.let { getString(R.string.stats_price_per_litre, money(it)) } ?: "—"),
            getString(R.string.stats_avg_consumption) to (avg?.let { getString(R.string.stats_consume_unit, decimal(it, 1)) } ?: getString(R.string.stats_insufficient)),
            getString(R.string.stats_min_consumption) to (min?.let { getString(R.string.stats_consume_unit, decimal(it, 1)) } ?: "—"),
            getString(R.string.stats_max_consumption) to (max?.let { getString(R.string.stats_consume_unit, decimal(it, 1)) } ?: "—"),
        ))

        val repairs = services.filter { it.serviceType.contains("ремонт", true) }.sumOf { it.costKopecks ?: 0L }
        val maintenance = serviceSum - repairs
        val categories = listOf(getString(R.string.stats_category_fuel) to fuelSum, getString(R.string.stats_category_service) to maintenance, getString(R.string.stats_category_repair) to repairs) + expenses.groupBy { expenseCategory(it.category) }.map { (label, records) -> label to records.sumOf { it.amountKopecks } }
        val chartItems = categories.filter { it.second > 0 }.map { ChartAmount(it.first, it.second) }
        b.expenseChart.amounts = chartItems
        b.categoriesCard.text = if (chartItems.isEmpty()) getString(R.string.stats_no_expenses) else expenseLegend(chartItems, total)

        val chartMonths = monthlyChartData(data.fuel, data.service, data.expenses)
        b.monthlyChart.months = chartMonths
        b.fuelTrendChart.months = fuelTrend(periodData.fuel)
        b.fuelTrendChart.onMonthSelected = { month ->
            val to = month.date.plusMonths(1)
            showDetails(getString(R.string.nav_fuel), periodData.fuel
                .filter { it.date >= month.date && it.date < to }
                .map { "${it.date.displayDate()} · ${money(it.totalCostKopecks)}" })
        }
        b.monthlyChart.onMonthSelected = { month ->
            val monthEnd = month.date.plusMonths(1).minusDays(1)
            val monthRows = data.fuel.filter { !it.date.isBefore(month.date) && !it.date.isAfter(monthEnd) }
                .map { getString(R.string.stats_fuel_payment, it.date.displayDate(), money(it.totalCostKopecks)) } +
                data.service.filter { !it.date.isBefore(month.date) && !it.date.isAfter(monthEnd) }
                    .map { "${it.date.displayDate()} · ${it.title} · ${money(it.costKopecks ?: 0L)}" } +
                data.expenses.filter { it.category != "FUEL" && !it.date.isBefore(month.date) && !it.date.isAfter(monthEnd) }
                    .map { "${it.date.displayDate()} · ${it.title} · ${money(it.amountKopecks)}" }
            showDetails(getString(R.string.stats_month_detail, month.date.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.forLanguageTag("ru-RU")), month.date.year), monthRows)
        }
        b.trendTitle.text = getString(R.string.stats_trend_title, listOf(getString(R.string.stats_trend_six), getString(R.string.stats_trend_twelve), getString(R.string.stats_trend_year, currentPeriod.start.year))[trendMode])
        b.trendCard.text = listOf(getString(R.string.stats_show_twelve), getString(R.string.stats_show_year), getString(R.string.stats_show_six))[trendMode]
        val mileage = mileageFor(data.fuel, data.service, currentPeriod)
        val months = monthCount(currentPeriod)
        b.metricFuel.metricLabel.text = getString(R.string.stats_consumption)
        b.metricFuel.metricValue.text = avg?.let { getString(R.string.stats_consume_unit, decimal(it, 1)) } ?: getString(R.string.stats_no_data)
        b.metricPerKm.metricLabel.text = getString(R.string.stats_cost_km)
        b.metricPerKm.metricValue.text = mileage?.takeIf { it > 0 }?.let { money(total / it) } ?: getString(R.string.stats_no_data)
        b.metricMileage.metricLabel.text = getString(R.string.stats_period_mileage)
        b.metricMileage.metricValue.text = mileage?.let { getString(R.string.stats_kilometres, wholeNumber(it)) } ?: getString(R.string.stats_no_data)
        b.metricMonthly.metricLabel.text = getString(R.string.stats_month_cost)
        b.metricMonthly.metricValue.text = money(if (months > 0) total / months else total)
        val mileageUnavailable = mileageExplanation(data.fuel, data.service, currentPeriod)
        setRows(b.operationRows, listOf(
            getString(R.string.stats_total_cost) to money(total),
            getString(R.string.stats_period_mileage) to (mileage?.let { getString(R.string.stats_kilometres, wholeNumber(it)) } ?: mileageUnavailable),
            getString(R.string.stats_cost_km) to (mileage?.takeIf { it > 0 }?.let { money(total / it) } ?: mileageUnavailable),
            getString(R.string.stats_cost_thousand) to (mileage?.takeIf { it > 0 }?.let { money(total * 1000 / it) } ?: mileageUnavailable),
            getString(R.string.stats_average_month) to money(if (months > 0) total / months else total),
        ))
        b.customRange.isVisible = currentPeriod.titleRes == R.string.stats_period_custom
        b.customRange.text = getString(R.string.stats_edit_dates, currentPeriod.start.displayDate(), currentPeriod.end.displayDate())
        b.customRange.setOnClickListener { chooseRange() }
    }

    private fun fuelTrend(fuel: List<FuelRecordEntity>): List<MonthAmount> {
        val first = (if (currentPeriod.allTime) fuel.minOfOrNull { it.date } ?: currentPeriod.end else currentPeriod.start)
            .withDayOfMonth(1)
        val last = currentPeriod.end.withDayOfMonth(1)
        val monthly = fuel.groupBy { it.date.withDayOfMonth(1) }
        return generateSequence(first) { date -> date.plusMonths(1).takeIf { it <= last } }.map { month ->
            MonthAmount(month.format(java.time.format.DateTimeFormatter.ofPattern("MM.yy")), 
                monthly[month].orEmpty().sumOf { it.totalCostKopecks }, month)
        }.toList()
    }

    private fun monthlyChartData(fuel: List<FuelRecordEntity>, service: List<ServiceRecordEntity>, expenses: List<ExpenseEntity>): List<MonthAmount> {
        val today = LocalDate.now(); val count = if (trendMode == 0) 6 else 12
        return (0 until count).map { offset ->
            val month = if (trendMode == 2) LocalDate.of(currentPeriod.start.year, offset + 1, 1)
                else today.withDayOfMonth(1).minusMonths((count - 1 - offset).toLong())
            val end = month.plusMonths(1).minusDays(1)
            val spending = StatisticsRecords(fuel, service, expenses).during(month, end)
            MonthAmount(month.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale.forLanguageTag("ru-RU")).take(3), spending.totalCost, month)
        }
    }

    private fun setRows(container: LinearLayout, rows: List<Pair<String, String>>) {
        container.removeAllViews()
        val density = resources.displayMetrics.density
        rows.forEachIndexed { index, (label, value) ->
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = (42 * density).toInt()
                setPadding(0, (7 * density).toInt(), 0, (7 * density).toInt())
            }
            val name = TextView(requireContext()).apply {
                text = label; textSize = 13f; setTextColor(requireContext().getColor(R.color.ac_text_secondary))
                maxLines = 2; gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val result = TextView(requireContext()).apply {
                text = value; textSize = 13f; setTextColor(requireContext().getColor(R.color.ac_text_primary))
                gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.END
                maxLines = 3
            }
            row.addView(name, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.05f))
            row.addView(result, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, .95f))
            container.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            if (index < rows.lastIndex) {
                val divider = View(requireContext()).apply { setBackgroundColor(requireContext().getColor(R.color.ac_divider)) }
                container.addView(divider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxOf(1, (resources.displayMetrics.density * .6f).toInt())))
            }
        }
    }

    private fun expenseLegend(items: List<ChartAmount>, total: Long): CharSequence {
        val legend = SpannableStringBuilder()
        items.forEachIndexed { index, item ->
            if (index > 0) legend.append('\n')
            val markerStart = legend.length
            legend.append("●")
            legend.setSpan(
                ForegroundColorSpan(ContextCompat.getColor(requireContext(), chartPalette[index % chartPalette.size])),
                markerStart,
                legend.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            legend.append("  ${item.label} · ${money(item.amount)} · ${percent(item.amount, total)}%")
        }
        legend.append("\n\n").append(getString(R.string.stats_open_details))
        return legend
    }

    private fun rows(): List<String> {
        val r = vm.state.value.records ?: return emptyList()
        return r.fuel.filter { currentPeriod.contains(it.date) }.map { getString(R.string.stats_fuel_payment, it.date.displayDate(), money(it.totalCostKopecks)) } +
            r.service.filter { currentPeriod.contains(it.date) }.map { "${it.date.displayDate()} · ${it.title} · ${money(it.costKopecks ?: 0)}" } +
            r.expenses.filter { currentPeriod.contains(it.date) }.map { "${it.date.displayDate()} · ${it.title} · ${money(it.amountKopecks)}" }
    }

    private fun previousPeriod(): StatisticsPeriod? = if (currentPeriod.allTime) null else {
        val days = ChronoUnit.DAYS.between(currentPeriod.start, currentPeriod.end) + 1
        val end = currentPeriod.start.minusDays(1)
        StatisticsPeriod(end.minusDays(days - 1), end, R.string.stats_previous_period)
    }
    private fun mileageExplanation(fuel: List<FuelRecordEntity>, service: List<ServiceRecordEntity>, p: StatisticsPeriod): String {
        val dates = fuel.map { it.date }.toSet() + service.filter { it.mileageKm != null }.map { it.date }
        val missing = listOf(p.start, p.end).distinct().filterNot { it in dates }
        return if (missing.isEmpty()) getString(R.string.stats_mileage_no_distance)
        else getString(R.string.stats_mileage_missing, missing.joinToString { it.displayDate() })
    }

    private fun mileageFor(fuel: List<FuelRecordEntity>, service: List<ServiceRecordEntity>, p: StatisticsPeriod): Long? {
        val readings = (fuel.map { it.date to it.mileageKm } + service.mapNotNull { row -> row.mileageKm?.let { row.date to it } })
            .groupBy { it.first }.mapValues { (_, values) -> values.maxOf { it.second } }
        val start = readings[p.start] ?: return null
        val end = readings[p.end] ?: return null
        return (end - start).takeIf { it > 0 }
    }
    private fun monthCount(p: StatisticsPeriod): Long = if (p.allTime) {
        val dates = vm.state.value.records?.let { d -> d.fuel.map { it.date } + d.service.map { it.date } + d.expenses.map { it.date } }.orEmpty()
        dates.map { it.yearMonthKey() }.distinct().size.toLong().coerceAtLeast(1)
    } else ChronoUnit.MONTHS.between(p.start.withDayOfMonth(1), p.end.withDayOfMonth(1)) + 1
    private fun expenseCategory(category: String): String = expenseCategories[category]?.let { getString(it) } ?: when (category.uppercase(Locale.ROOT)) {
        "REPAIR", "РЕМОНТ" -> getString(R.string.stats_category_repair)
        "PARTS", "SPARE_PARTS", "ЗАПЧАСТИ" -> getString(R.string.stats_category_parts)
        "SERVICE", "MAINTENANCE", "ТО" -> getString(R.string.stats_category_service)
        else -> getString(R.string.stats_other_spend)
    }
    private fun chooseRange() {
        fun pick(start: LocalDate, done: (LocalDate) -> Unit) = DatePickerDialog(requireContext(), { _, y, m, d -> done(LocalDate.of(y, m + 1, d)) }, start.year, start.monthValue - 1, start.dayOfMonth).show()
        pick(currentPeriod.start) { from -> pick(currentPeriod.end) { to -> if (!to.isBefore(from)) { currentPeriod = StatisticsPeriod(from, to, R.string.stats_period_custom); vm.setPeriod(currentPeriod); renderState() } } }
    }
    private fun showDetails(title: String, rows: List<String>) = MaterialAlertDialogBuilder(requireContext()).setTitle(title).setMessage(rows.takeIf { it.isNotEmpty() }?.joinToString("\n\n") ?: getString(R.string.stats_no_records)).setPositiveButton(getString(R.string.stats_close), null).show()
    private fun compareVehicles() {
        viewLifecycleOwner.lifecycleScope.launch {
            val cars = vehicleVm.vehicles.value
            if (cars.size < 2) { showDetails(getString(R.string.stats_vehicle_compare), listOf(getString(R.string.stats_need_second_vehicle))); return@launch }
            val reports = cars.map { car ->
                val data = vm.recordsFor(car.id)
                val spending = data.during(currentPeriod.start, currentPeriod.end)
                val fuelCost = spending.fuelCost
                val serviceCost = spending.serviceCost
                val dist = mileageFor(data.fuel, data.service, currentPeriod)
                val consumption = FuelConsumptionCalculator.averageLitresPer100Km(data.fuel)
                getString(R.string.stats_compare_line, car.brand, car.model, money(spending.totalCost), money(fuelCost),
                    money(serviceCost), consumption?.let { getString(R.string.stats_consume_unit, decimal(it, 1)) }
                        ?: getString(R.string.stats_insufficient),
                    dist?.let { money(spending.totalCost / it) } ?: getString(R.string.stats_insufficient))
            }
            showDetails(getString(R.string.stats_compare_title, getString(currentPeriod.titleRes)), reports)
        }
    }
    private fun percent(value: Long, base: Long): String = BigDecimal.valueOf(value).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(base), 1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    private fun money(value: Long) = rubles(value)
    private fun decimal(value: Double, digits: Int) = String.format(Locale.forLanguageTag("ru-RU"), "%1$.${digits}f", value)
    private fun StatisticsPeriod.contains(date: LocalDate) = !date.isBefore(start) && !date.isAfter(end)
    private fun LocalDate.yearMonthKey() = "$year-$monthValue"
    override fun onDestroyView() { super.onDestroyView(); _binding = null }
}
