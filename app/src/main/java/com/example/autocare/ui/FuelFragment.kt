package com.example.autocare.ui

import android.app.DatePickerDialog
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.example.autocare.R
import com.example.autocare.data.local.entity.FuelRecordEntity
import com.example.autocare.data.local.entity.VehicleEntity
import com.example.autocare.data.model.VehicleFuelType
import com.example.autocare.data.repository.FuelConsumptionCalculator
import com.example.autocare.data.repository.FuelCostCalculator
import com.example.autocare.data.repository.FuelInputParser
import com.example.autocare.data.viewmodel.VehicleRecordsViewModel
import com.example.autocare.data.viewmodel.VehicleViewModel
import com.example.autocare.databinding.DialogFuelRecordBinding
import com.example.autocare.databinding.FragmentFuelBinding
import com.example.autocare.databinding.ItemFuelHistoryGroupBinding
import com.example.autocare.databinding.ItemFuelRecordBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class FuelFragment : Fragment() {
    private var _binding: FragmentFuelBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val recordsVm: VehicleRecordsViewModel by activityViewModels()
    private val vehicleVm: VehicleViewModel by activityViewModels()
    private val fuelLocale = Locale.forLanguageTag("ru-RU")
    private val monthFormat = DateTimeFormatter.ofPattern("LLLL", fuelLocale)
    private val recordDateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu", fuelLocale)
    private val collapsedGroups = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        collapsedGroups.addAll(savedInstanceState?.getStringArrayList(COLLAPSED_GROUPS).orEmpty())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(COLLAPSED_GROUPS, ArrayList(collapsedGroups))
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentFuelBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        childFragmentManager.setFragmentResultListener(FuelOdometerDialog.RESULT, viewLifecycleOwner) { _, update ->
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    recordsVm.confirmFuelOdometerUpdate(
                        update.getLong(FuelOdometerDialog.VEHICLE),
                        update.getLong(FuelOdometerDialog.RECORD),
                        update.getLong(FuelOdometerDialog.MILEAGE),
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    toast(getString(R.string.fuel_odometer_error))
                }
            }
        }
        binding.fuelAverageMetric.metricTitle.setText(R.string.metric_fuel_average)
        binding.fuelAverageMetric.metricPeriod.setText(R.string.fuel_period_all_time)
        binding.fuelSpendMetric.metricTitle.setText(R.string.fuel_summary_spend_title)
        binding.fuelSpendMetric.metricPeriod.setText(R.string.fuel_period_month_to_date)
        binding.fuelCountMetric.metricTitle.setText(R.string.fuel_summary_count_title)
        findNavController().previousBackStackEntry?.savedStateHandle?.remove<LongArray>("fuelHomeAction")?.let { action ->
            val car = vehicleVm.selectedVehicle.value
            if (car?.id == action[0]) {
                if (action[1] == 0L) showEditor(car, null)
                else viewLifecycleOwner.lifecycleScope.launch {
                    recordsVm.getFuelRecord(car.id, action[1])?.let(::showRecordDetails)
                }
            }
        }
        binding.addFuelButton.setOnClickListener { openEditorForSelection() }
        binding.fuelPrimaryMetrics.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            adaptSummaryCards(right - left)
        }
        ViewCompat.setAccessibilityHeading(binding.fuelHistoryTitle, true)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val vehicleIds = vehicleVm.selectedVehicle.map { it?.id }.distinctUntilChanged()
                combine(vehicleIds, recordsVm.fuelRecords) { vehicleId, records ->
                    vehicleId to records.filter { it.vehicleId == vehicleId }
                }.collect { (vehicleId, records) ->
                    render(vehicleId, records)
                }
            }
        }
    }

    private fun adaptSummaryCards(width: Int) {
        val b = _binding ?: return
        val horizontal = width >= 320 * resources.displayMetrics.density && resources.configuration.fontScale < 1.3f
        val orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (b.fuelPrimaryMetrics.orientation == orientation) return

        b.fuelPrimaryMetrics.orientation = orientation
        val gap = resources.getDimensionPixelSize(R.dimen.space_small)
        listOf(b.fuelAverageMetric.root, b.fuelSpendMetric.root).forEachIndexed { index, card ->
            card.updateLayoutParams<LinearLayout.LayoutParams> {
                this.width = if (horizontal) 0 else ViewGroup.LayoutParams.MATCH_PARENT
                height = if (horizontal) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
                weight = if (horizontal) 1f else 0f
                marginStart = if (horizontal && index > 0) gap else 0
                topMargin = if (!horizontal && index > 0) gap else 0
            }
        }
    }

    private fun render(vehicleId: Long?, records: List<FuelRecordEntity>) {
        val b = _binding ?: return
        val hasVehicle = vehicleId != null
        b.fuelSummary.isVisible = hasVehicle
        b.addFuelButton.isVisible = hasVehicle && records.isNotEmpty()
        b.fuelHistoryTitle.isVisible = records.isNotEmpty()
        b.fuelEmptyState.root.isVisible = records.isEmpty()
        if (records.isEmpty()) renderEmptyState(hasVehicle)
        b.fuelRecordList.removeAllViews()
        if (vehicleId == null) return

        renderSummary(records)
        // The DAO orders the history newest first, including entries on the same day.
        records.groupBy { it.date.year }.forEach { (year, yearRecords) ->
            val yearEntries = addHistoryGroup(b.fuelRecordList, year.toString(), "$vehicleId/$year", isYear = true)
            yearRecords.groupBy { YearMonth.from(it.date) }.forEach { (month, entries) ->
                val monthEntries = addHistoryGroup(yearEntries, monthLabel(month), "$vehicleId/$year/$month")
                entries.forEach { addRecordCard(monthEntries, it) }
            }
        }
    }

    private fun renderSummary(records: List<FuelRecordEntity>) {
        val today = LocalDate.now()
        val currentMonth = today.withDayOfMonth(1)
        val monthly = records.filter { !it.date.isBefore(currentMonth) && !it.date.isAfter(today) }
            .sumOf { it.totalCostKopecks }
        val average = FuelConsumptionCalculator.averageLitresPer100Km(records)
        binding.fuelAverageMetric.metricValue.setTextAppearance(
            if (average == null) R.style.TextAppearance_AutoCare_Body else R.style.TextAppearance_AutoCare_FuelMetricValue,
        )
        binding.fuelAverageMetric.metricValue.text = average?.let {
            valueWithUnit(String.format(fuelLocale, "%.1f", it), getString(R.string.fuel_average_unit))
        } ?: getString(R.string.fuel_average_unavailable)
        binding.fuelSpendMetric.metricValue.text = valueWithUnit(moneyAmount(monthly), getString(R.string.fuel_spend_unit))
        binding.fuelCountMetric.metricValue.text = integer(records.size.toLong())
        binding.fuelCountMetric.metricPeriod.text = getString(
            R.string.fuel_summary_total_volume,
            litres(records.sumOf { it.fuelVolumeMl }),
        )
    }

    private fun valueWithUnit(value: String, unit: String): CharSequence =
        SpannableString("$value $unit").apply {
            setSpan(RelativeSizeSpan(0.65f), value.length + 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

    private fun renderEmptyState(hasVehicle: Boolean) {
        with(binding.fuelEmptyState) {
            if (hasVehicle) {
                setContent(R.string.fuel_empty_title, R.string.fuel_history_empty_hint, R.drawable.ic_fuel)
            } else {
                setContent(R.string.no_vehicle_title, R.string.no_vehicle_message, R.drawable.ic_car)
            }
            emptyAction.isVisible = true
            emptyAction.setText(if (hasVehicle) R.string.fuel_add_first_record else R.string.open_garage)
            emptyAction.setOnClickListener {
                if (hasVehicle) openEditorForSelection()
                else {
                    val nav = findNavController()
                    if (nav.currentDestination?.id == R.id.fuelFragment) nav.navigate(R.id.garageFragment)
                }
            }
        }
    }

    private fun addHistoryGroup(list: LinearLayout, title: String, key: String, isYear: Boolean = false): LinearLayout {
        val group = ItemFuelHistoryGroupBinding.inflate(layoutInflater, list, false)
        group.groupTitle.text = title
        if (isYear) group.groupTitle.setTextAppearance(R.style.TextAppearance_AutoCare_Section)
        group.groupToggle.contentDescription = title
        ViewCompat.setAccessibilityHeading(group.groupToggle, true)

        fun update() {
            val expanded = key !in collapsedGroups
            group.groupEntries.isVisible = expanded
            group.groupChevron.rotation = if (expanded) 180f else 0f
            ViewCompat.setStateDescription(group.groupToggle, getString(
                if (expanded) R.string.fuel_history_group_expanded else R.string.fuel_history_group_collapsed,
            ))
        }

        group.groupToggle.setOnClickListener {
            if (!collapsedGroups.remove(key)) collapsedGroups.add(key)
            update()
        }
        update()
        list.addView(group.root)
        return group.groupEntries
    }

    private fun addRecordCard(list: LinearLayout, record: FuelRecordEntity) {
        val card = ItemFuelRecordBinding.inflate(layoutInflater, list, false)
        card.recordDate.text = record.date.format(recordDateFormat)
        card.recordCost.text = money(record.totalCostKopecks)
        card.recordVolume.text = getString(R.string.fuel_history_litres, litres(record.fuelVolumeMl))
        card.recordMileage.text = getString(R.string.fuel_history_mileage, integer(record.mileageKm))
        card.fullTank.isVisible = record.isFullTank
        card.root.setOnClickListener { showRecordActions(record) }
        list.addView(card.root)
    }

    private fun openEditorForSelection() {
        vehicleVm.selectedVehicle.value?.let { showEditor(it, null) }
    }

    private fun monthLabel(month: YearMonth): String =
        month.format(monthFormat).replaceFirstChar { it.titlecase(fuelLocale) }

    private fun integer(value: Long): String = NumberFormat.getIntegerInstance(fuelLocale).format(value)

    private fun litres(millilitres: Long): String = NumberFormat.getNumberInstance(fuelLocale).apply {
        maximumFractionDigits = 3
    }.format(BigDecimal.valueOf(millilitres, 3))

    private fun moneyAmount(kopecks: Long): String =
        NumberFormat.getNumberInstance(fuelLocale).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }.format(BigDecimal.valueOf(kopecks, 2))

    private fun showRecordActions(record: FuelRecordEntity) {
        fuelDialog().setTitle(getString(R.string.fuel_record_dialog_title, record.date.format(recordDateFormat)))
            .setItems(arrayOf(getString(R.string.fuel_view_record), getString(R.string.edit), getString(R.string.delete))) { _, action ->
                when (action) {
                    0 -> showRecordDetails(record)
                    1 -> vehicleVm.selectedVehicle.value?.takeIf { it.id == record.vehicleId }?.let { showEditor(it, record) }
                    2 -> confirmDelete(record)
                }
            }.show()
    }

    private fun showRecordDetails(record: FuelRecordEntity) {
        val mileage = getString(R.string.fuel_history_mileage, integer(record.mileageKm))
        val volume = getString(R.string.fuel_history_litres, litres(record.fuelVolumeMl))
        val details = listOfNotNull(
            listOf(mileage, volume, record.fuelType).joinToString(" · "),
            money(record.totalCostKopecks),
            record.comment?.takeIf(String::isNotBlank),
        ).joinToString("\n")
        fuelDialog().setMessage(details).setPositiveButton(R.string.close, null).show()
    }

    private fun confirmDelete(record: FuelRecordEntity) {
        val dialog = fuelDialog()
            .setTitle(R.string.fuel_delete_title)
            .setMessage(R.string.fuel_delete_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    runCatching { recordsVm.deleteFuelRecord(record.vehicleId, record.id) }
                        .onFailure { toast(operationError(it, R.string.fuel_delete_error)) }
                }
            }.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(requireContext().getColor(R.color.ac_error))
        }
        dialog.show()
    }

    private fun fuelDialog() = MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_AutoCare_FuelDialog)


    private fun fuelOptions(value: String): List<String> = when (VehicleFuelType.fromStoredValue(value)) {
        VehicleFuelType.GASOLINE, VehicleFuelType.HYBRID_GASOLINE -> listOf(R.string.fuel_92, R.string.fuel_95, R.string.fuel_98, R.string.fuel_100, R.string.fuel_other_gasoline).map(::getString)
        VehicleFuelType.DIESEL, VehicleFuelType.HYBRID_DIESEL -> listOf(getString(R.string.fuel_diesel))
        VehicleFuelType.GAS -> listOf(getString(R.string.fuel_gas))
        else -> emptyList()
    }

    private fun showEditor(car: VehicleEntity, old: FuelRecordEntity?) {
        val options = fuelOptions(car.fuelType)
        if (options.isEmpty()) { toast(getString(R.string.fuel_electric_unsupported)); return }
        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_AutoCare_FuelEditor)
        val form = DialogFuelRecordBinding.inflate(layoutInflater.cloneInContext(builder.context))
        form.fuelType.adapter = ArrayAdapter(builder.context, android.R.layout.simple_spinner_dropdown_item, options)
        form.date.setText((old?.date ?: LocalDate.now()).displayDate())
        enableDatePicker(form)
        form.mileage.setText(old?.mileageKm?.toString() ?: car.currentMileageKm.toString())
        form.volume.setText(old?.fuelVolumeMl?.let { BigDecimal.valueOf(it, 3).stripTrailingZeros().toPlainString() }.orEmpty())
        form.price.setText(old?.pricePerLiterKopecks?.let { BigDecimal.valueOf(it, 2).stripTrailingZeros().toPlainString() }.orEmpty())
        form.comment.setText(old?.comment.orEmpty())
        form.fullTank.isChecked = old?.isFullTank ?: false
        old?.fuelType?.let { options.indexOf(it).takeIf { index -> index >= 0 }?.let { index -> form.fuelType.setSelection(index) } }
        fun updateTotal() {
            val ml = FuelInputParser.litresToMillilitres(form.volume.text.toString()) ?: 0L
            val cents = FuelInputParser.rublesToKopecks(form.price.text.toString()) ?: 0L
            val total = runCatching { FuelCostCalculator.totalCostKopecks(ml, cents) }.getOrDefault(0L)
            form.total.text = getString(R.string.fuel_form_total, money(total))
        }
        form.date.doAfterTextChanged { form.dateField.error = null }
        form.mileage.doAfterTextChanged { form.mileageField.error = null }
        form.volume.doAfterTextChanged {
            form.volumeField.error = null
            updateTotal()
        }
        form.price.doAfterTextChanged {
            form.priceField.error = null
            updateTotal()
        }
        updateTotal()
        val dialog = builder
            .setTitle(if (old == null) R.string.fuel_add_record else R.string.fuel_edit_record)
            .setView(form.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .create()
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN,
        )
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val date = parseDisplayedDate(form.date.text.toString())
                val mileage = form.mileage.text.toString().toLongOrNull()
                val volume = FuelInputParser.litresToMillilitres(form.volume.text.toString())
                val price = FuelInputParser.rublesToKopecks(form.price.text.toString())
                if (date == null || date.isAfter(LocalDate.now())) { showFieldError(form.dateField, getString(R.string.fuel_bad_date)); return@setOnClickListener }
                if (mileage == null || mileage < 0) { showFieldError(form.mileageField, getString(R.string.fuel_bad_mileage)); return@setOnClickListener }
                if (volume == null || volume <= 0) { showFieldError(form.volumeField, getString(R.string.fuel_bad_volume)); return@setOnClickListener }
                if (price == null) { showFieldError(form.priceField, getString(R.string.fuel_bad_price)); return@setOnClickListener }
                val record = FuelRecordEntity(id = old?.id ?: 0, vehicleId = car.id, date = date, mileageKm = mileage, fuelVolumeMl = volume, pricePerLiterKopecks = price, totalCostKopecks = 0, isFullTank = form.fullTank.isChecked, fuelType = options[form.fuelType.selectedItemPosition], comment = form.comment.text.toString().trim().ifBlank { null })
                val saveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                saveButton.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val savedId = try {
                        if (old == null) recordsVm.addFuelRecord(record) else {
                            recordsVm.updateFuelRecord(record)
                            old.id
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        saveButton.isEnabled = true
                        toast(operationError(failure, R.string.fuel_save_error))
                        return@launch
                    }
                    dialog.dismiss()
                    val shouldOffer = try {
                        recordsVm.shouldOfferFuelOdometerUpdate(car.id, mileage)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        toast(getString(R.string.fuel_odometer_check_error))
                        return@launch
                    }
                    if (shouldOffer && !childFragmentManager.isStateSaved) {
                        FuelOdometerDialog.newInstance(car.id, savedId, mileage)
                            .show(childFragmentManager, FuelOdometerDialog.RESULT)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun enableDatePicker(form: DialogFuelRecordBinding) {
        val detector = GestureDetector(form.date.context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTapEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val today = LocalDate.now()
                    val selected = (parseDisplayedDate(form.date.text.toString()) ?: today).coerceAtMost(today)
                    DatePickerDialog(form.date.context, { _, year, month, day ->
                        form.date.setText(LocalDate.of(year, month + 1, day).displayDate())
                    }, selected.year, selected.monthValue - 1, selected.dayOfMonth).apply {
                        datePicker.maxDate = System.currentTimeMillis()
                    }.show()
                }
                return true
            }
        })
        form.date.setOnTouchListener { _, event -> detector.onTouchEvent(event) }
    }

    private fun showFieldError(field: TextInputLayout, message: String) {
        field.error = message
        field.editText?.requestFocus()
    }

    private fun money(kopecks: Long): String = getString(R.string.fuel_history_cost, moneyAmount(kopecks))


    private fun toast(message: String) = Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()

    override fun onDestroyView() { super.onDestroyView(); _binding = null }

    private companion object {
        const val COLLAPSED_GROUPS = "fuel_history_collapsed_groups"
    }
}
