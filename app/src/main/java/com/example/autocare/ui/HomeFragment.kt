@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.example.autocare.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.example.autocare.MainActivity
import com.example.autocare.R
import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.local.entity.VehicleEntity
import com.example.autocare.data.model.VehicleFuelType
import com.example.autocare.data.viewmodel.VehicleViewModel
import com.example.autocare.data.viewmodel.VehicleRecordsViewModel
import com.example.autocare.databinding.ItemHomeOperationBinding
import android.widget.Toast
import androidx.core.os.bundleOf
import com.example.autocare.data.viewmodel.DocumentViewModel
import com.example.autocare.data.repository.StatisticsRepository
import com.example.autocare.data.local.AutoCareDatabaseProvider
import com.example.autocare.data.repository.StatisticsRecords
import com.example.autocare.databinding.DialogMileageUpdateBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import com.example.autocare.data.repository.ReminderWithState
import com.example.autocare.databinding.FragmentHomeBinding
import com.example.autocare.databinding.ItemHomeMaintenanceBinding
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeFragment : Fragment() {
    private var _binding: FragmentHomeBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val vehicleViewModel: VehicleViewModel by activityViewModels()
    private val recordsViewModel: VehicleRecordsViewModel by activityViewModels()

    private val documentsViewModel: DocumentViewModel by activityViewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.vehicleEmptyState.emptyTitle.setText(R.string.no_vehicle_title)
        binding.vehicleEmptyState.emptyMessage.setText(R.string.no_vehicle_message)
        binding.vehicleEmptyState.emptyIcon.setImageResource(R.drawable.ic_vehicle_placeholder)
        binding.vehicleEmptyState.emptyAction.setOnClickListener { findNavController().navigate(R.id.garageFragment, Bundle().apply { putBoolean("addVehicleOnOpen", true) }) }
        binding.vehicleCard.root.visibility = View.GONE
        binding.homeNextService.setOnClickListener {
            val nav = findNavController()
            if (vehicleViewModel.selectedVehicle.value != null && nav.currentDestination?.id == R.id.homeFragment) {
                (requireActivity() as MainActivity).openServiceTab()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    vehicleViewModel.selectedVehicle.collectLatest { vehicle -> renderVehicle(vehicle) }
                }
                launch {
                    vehicleViewModel.selectedVehicle.map { it?.id }.distinctUntilChanged().collectLatest { vehicleId ->
                        renderMaintenance(vehicleId, reminders = null)
                        if (vehicleId != null) {
                            recordsViewModel.observeRemindersWithState(vehicleId).collect { reminders ->
                                renderMaintenance(vehicleId, reminders)
                            }
                        }
                    }
                }
            }
        }
        binding.vehicleEmptyState.emptyAction.setText(R.string.add_vehicle)
        val nav = findNavController()
        binding.homeDocument.setOnClickListener { nav.navigate(R.id.documentsFragment) }
        binding.homeAddFuel.setOnClickListener { openFuel(0L) }
        binding.homeAddExpense.setOnClickListener {
            vehicleViewModel.selectedVehicle.value?.let {
                nav.navigate(R.id.expenseFormFragment, expenseArguments(it.id))
            }
        }
        binding.homeAddService.setOnClickListener { nav.navigate(R.id.serviceFormFragment) }
        binding.homeUpdateMileage.setOnClickListener { showMileageEditor() }
        binding.homeExpenseHistory.setOnClickListener { nav.navigate(R.id.expenseHistoryFragment) }
        val statistics = StatisticsRepository(AutoCareDatabaseProvider.get(requireContext()))
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vehicleViewModel.selectedVehicle.map { it?.id }.distinctUntilChanged().collectLatest { id ->
                    binding.homeActions.isVisible = id != null
                    binding.homeFinances.isVisible = id != null
                    binding.homeActivityCard.isVisible = false
                    binding.homeActivity.removeAllViews()
                    binding.activityEmptyState.root.isVisible = true
                    binding.homeMonthSpend.setText(R.string.no_value)
                    binding.homeFuelCount.text = ""
                    binding.homeDocument.setText(R.string.home_no_deadline)
                    launch {
                        combine(documentsViewModel.vehicleDocuments, documentsViewModel.ownerDocuments) { car, owner ->
                            car.filter { id != null && it.vehicleId == id } + owner
                        }.collect { documents ->
                            val closest = documents.filter { it.expirationDate != null }.minByOrNull { it.expirationDate!! }
                            binding.homeDocument.text = closest?.let {
                                getString(R.string.home_document_deadline, it.title, it.expirationDate!!.displayDate())
                            } ?: getString(R.string.home_no_deadline)
                        }
                    }
                    if (id != null) {
                        statistics.observe(id).collect { renderFinances(it) }
                    }
                }
            }
        }
        with(binding.activityEmptyState) {
            emptyTitle.setText(R.string.no_activity_title)
            emptyMessage.setText(R.string.no_activity_message)
        }
    }

    private data class Operation(val date: LocalDate, val createdAt: Long, val title: String, val cost: Long?, val icon: Int, val open: () -> Unit)

    private fun renderFinances(records: StatisticsRecords) {
        val today = LocalDate.now()
        val monthly = records.during(today.withDayOfMonth(1), today)
        binding.homeMonthSpend.text = rubles(monthly.totalCost)
        binding.homeFuelCount.text = getString(R.string.home_month_fuel_count, monthly.fuel.size)
        val nav = findNavController()
        val recent = records.fuel.map { row ->
            Operation(row.date, row.createdAt, getString(R.string.nav_fuel), row.totalCostKopecks, R.drawable.ic_fuel) { openFuel(row.id) }
        } + records.service.map { row ->
            Operation(row.date, row.createdAt, row.title, row.costKopecks, R.drawable.ic_service) {
                nav.navigate(R.id.serviceDetailsFragment, bundleOf("serviceRecordId" to row.id))
            }
        } + records.expenses.map { row ->
            Operation(row.date, row.createdAt, row.title, row.amountKopecks, R.drawable.ic_currency) {
                nav.navigate(R.id.expenseFormFragment, expenseArguments(row.vehicleId, row.id))
            }
        }
        binding.homeActivity.removeAllViews()
        binding.homeActivityCard.isVisible = recent.isNotEmpty()
        binding.activityEmptyState.root.isVisible = recent.isEmpty()
        recent.sortedWith(compareByDescending<Operation> { it.date }.thenByDescending { it.createdAt })
            .take(5).forEach { operation ->
                val row = ItemHomeOperationBinding.inflate(layoutInflater, binding.homeActivity, false)
                row.operationTitle.text = operation.title
                row.operationDate.text = operation.date.displayDate()
                row.operationCost.text = operation.cost?.let(::rubles) ?: getString(R.string.no_value)
                row.operationIcon.setImageResource(operation.icon)
                row.root.setOnClickListener { operation.open() }
                binding.homeActivity.addView(row.root)
            }
    }

    private fun openFuel(recordId: Long) {
        val car = vehicleViewModel.selectedVehicle.value ?: return
        val nav = findNavController()
        nav.currentBackStackEntry?.savedStateHandle?.set("fuelHomeAction", longArrayOf(car.id, recordId))
        (requireActivity() as MainActivity).openFuelTab()
    }

    private fun showMileageEditor() {
        val car = vehicleViewModel.selectedVehicle.value ?: return
        val form = DialogMileageUpdateBinding.inflate(layoutInflater)
        form.root.setText(car.currentMileageKm.toString())
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.home_update_mileage)
            .setView(form.root).setNegativeButton(R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null).show()
        val save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
        save.setOnClickListener {
            val value = form.root.text.toString().toLongOrNull()
            if (value == null || value < car.currentMileageKm) {
                form.root.error = getString(R.string.home_mileage_invalid)
                return@setOnClickListener
            }
            save.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    vehicleViewModel.advanceMileage(car.id, value)
                    dialog.dismiss()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    save.isEnabled = true
                    Toast.makeText(requireContext(), R.string.home_mileage_error, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun renderMaintenance(vehicleId: Long?, reminders: List<ReminderWithState>?) {
        val b = binding
        b.homeNextService.isClickable = vehicleId != null
        b.homeNextService.isFocusable = vehicleId != null
        b.homeNextServiceAction.isVisible = vehicleId != null
        if (vehicleId == null || reminders == null) {
            b.homeNextServiceStatus.setText(
                if (vehicleId == null) R.string.home_next_service_select_vehicle else R.string.home_next_service_loading,
            )
            b.homeNextServiceStatus.isVisible = true
            renderMaintenanceRow(b.homeNextServiceFirst, null)
            renderMaintenanceRow(b.homeNextServiceSecond, null)
            b.homeNextServiceDivider.isVisible = false
            return
        }

        val ordered = reminders.filter {
            it.reminder.vehicleId == vehicleId && it.reminder.status == ReminderEntity.PENDING
        }.sortedWith(maintenanceReminderOrder)
        val byDate = ordered.filter { it.daysUntilDue != null }.minByOrNull { requireNotNull(it.daysUntilDue) }
        val byMileage = ordered.filter { it.remainingMileageKm != null }.minByOrNull { requireNotNull(it.remainingMileageKm) }
        val nearest = ordered.filter { it == byDate || it == byMileage }

        b.homeNextServiceStatus.setText(R.string.service_next_empty)
        b.homeNextServiceStatus.isVisible = nearest.isEmpty()
        renderMaintenanceRow(b.homeNextServiceFirst, nearest.firstOrNull())
        renderMaintenanceRow(b.homeNextServiceSecond, nearest.getOrNull(1))
        b.homeNextServiceDivider.isVisible = nearest.size > 1
    }

    private fun renderMaintenanceRow(row: ItemHomeMaintenanceBinding, state: ReminderWithState?) {
        row.root.isVisible = state != null
        if (state == null) return

        val context = requireContext()
        row.workTitle.text = state.reminder.title
        val remaining = context.maintenanceRemaining(state)
        row.workRemaining.isVisible = remaining.isNotEmpty()
        row.workRemaining.text = remaining.joinToString("\n")
        row.workRemaining.setTextColor(context.getColor(if (state.isOverdue) R.color.ac_error else R.color.ac_text_primary))
        val deadline = context.maintenanceDate(state)
        row.workDeadline.isVisible = deadline != null
        row.workDeadline.text = deadline
    }

    private suspend fun renderVehicle(vehicle: VehicleEntity?) {
        val currentBinding = _binding ?: return
        if (vehicle == null) {
            currentBinding.vehicleEmptyState.root.visibility = View.VISIBLE
            currentBinding.vehicleEmptyState.emptyAction.visibility = View.VISIBLE
            currentBinding.vehicleCard.root.visibility = View.GONE
            return
        }

        currentBinding.vehicleEmptyState.root.visibility = View.GONE
        currentBinding.vehicleCard.root.visibility = View.VISIBLE
        currentBinding.vehicleCard.vehicleTitle.text = listOf(vehicle.brand, vehicle.model)
            .filter(String::isNotBlank)
            .joinToString(" ")
        val details = listOfNotNull(vehicle.year?.toString(), vehicle.registrationNumber?.takeIf(String::isNotBlank))
        currentBinding.vehicleCard.vehicleDetails.text = details.joinToString(" · ")
        val fuelName = VehicleFuelType.fromStoredValue(vehicle.fuelType)?.storageValue
            ?: getString(R.string.fuel_unknown)
        currentBinding.vehicleCard.vehicleFuel.text = fuelName
        currentBinding.vehicleCard.vehicleMileage.text = getString(R.string.mileage_value, vehicle.currentMileageKm)
        currentBinding.vehicleCard.vehiclePhoto.setImageDrawable(null)
        currentBinding.vehicleCard.vehiclePhoto.visibility = View.GONE
        currentBinding.vehicleCard.vehiclePlaceholder.visibility = View.VISIBLE

        val image = vehicle.imagePath?.let { relativePath ->
            val photoFile = File(requireContext().filesDir, relativePath)
            if (photoFile.isFile) withContext(Dispatchers.IO) { decodeSampledBitmap(photoFile, 1200, 800) } else null
        }
        if (_binding !== currentBinding) return
        currentBinding.vehicleCard.vehiclePhoto.setImageBitmap(image)
        currentBinding.vehicleCard.vehiclePhoto.visibility = if (image == null) View.GONE else View.VISIBLE
        currentBinding.vehicleCard.vehiclePlaceholder.visibility = if (image == null) View.VISIBLE else View.GONE
    }

    private fun decodeSampledBitmap(file: File, maxWidth: Int, maxHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) > maxWidth || bounds.outHeight / (sampleSize * 2) > maxHeight) {
            sampleSize *= 2
        }
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sampleSize })
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
