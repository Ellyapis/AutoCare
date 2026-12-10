package com.example.autocare.ui

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.example.autocare.R
import com.example.autocare.data.repository.ServicePartCostCalculator
import com.example.autocare.data.repository.displayStatus
import com.example.autocare.data.viewmodel.VehicleRecordsViewModel
import com.example.autocare.data.viewmodel.VehicleViewModel
import com.example.autocare.databinding.FragmentServiceDetailsBinding
import java.io.File
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.launch

class ServiceDetailsFragment : Fragment() {
    private var _binding: FragmentServiceDetailsBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val recordsVm: VehicleRecordsViewModel by activityViewModels()
    private val vehicleVm: VehicleViewModel by activityViewModels()
    private var loadedVehicleId: Long? = null
    private val recordId get() = requireArguments().getLong("serviceRecordId")

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentServiceDetailsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.editService.setOnClickListener {
            if (loadedVehicleId != vehicleVm.selectedVehicle.value?.id) return@setOnClickListener toast(getString(R.string.detail_vehicle_changed))
            findNavController().navigate(R.id.serviceFormFragment, Bundle().apply { putLong("serviceRecordId", recordId) })
        }
        binding.deleteService.setOnClickListener {
            val vehicleId = loadedVehicleId ?: return@setOnClickListener
            AlertDialog.Builder(requireContext()).setTitle(getString(R.string.detail_delete_service_question))
                .setMessage(getString(R.string.detail_delete_service_message))
                .setNegativeButton(getString(R.string.cancel), null).setPositiveButton(getString(R.string.detail_delete)) { _, _ ->
                    viewLifecycleOwner.lifecycleScope.launch {
                        runCatching { recordsVm.deleteServiceRecord(vehicleId, recordId) }
                            .onSuccess { recordsVm.refreshReminderWorker(vehicleId); findNavController().popBackStack() }
                            .onFailure { toast(operationError(it, R.string.detail_delete_error)) }
                    }
                }.show()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vehicleVm.selectedVehicle.collect { vehicle ->
                    if (vehicle == null) { toast(getString(R.string.stats_no_car)); findNavController().popBackStack(); return@collect }
                    loadedVehicleId = vehicle.id
                    load(vehicle.id)
                }
            }
        }
    }

    private suspend fun load(vehicleId: Long) {
        val details = recordsVm.getServiceDetails(vehicleId, recordId)
        if (details == null || _binding == null) { toast(getString(R.string.detail_record_missing)); findNavController().popBackStack(); return }
        val record = details.serviceRecord
        binding.detailTitle.text = record.serviceType
        binding.detailText.text = buildString {
            append(record.date.displayDate())
            append("\n")
            append(getString(R.string.detail_odometer, record.mileageKm?.let { getString(R.string.mileage_value, it) } ?: getString(R.string.no_value)))
            record.title.takeIf { it.isNotBlank() }?.let { append("\n\n").append(getString(R.string.detail_work, it)) }
            record.serviceName?.let { append("\n").append(getString(R.string.detail_service_name, it)) }
            record.laborCostKopecks?.let { append("\n").append(getString(R.string.detail_labor, money(it))) }
            val partsCost = ServicePartCostCalculator.totalPartsCostKopecks(details.parts)
            append("\n").append(getString(R.string.detail_parts_cost, money(partsCost)))
            append("\n").append(getString(R.string.detail_total, record.costKopecks?.let(::money) ?: getString(R.string.detail_cost_missing)))
            record.comment?.let { append("\n\n$it") }
        }
        binding.detailParts.text = if (details.parts.isEmpty()) getString(R.string.detail_parts_missing) else details.parts.joinToString("\n") {
            "${it.name}: ${it.quantity} × ${money(it.unitPriceKopecks)} = ${money(ServicePartCostCalculator.lineCostKopecks(it.quantity, it.unitPriceKopecks))}"
        }
        binding.photoList.removeAllViews()
        details.photos.forEach { photo ->
            val uri = Uri.fromFile(File(requireContext().filesDir, photo.filePath))
            val image = ImageView(requireContext()).apply {
                contentDescription = getString(R.string.detail_open_photo)
                adjustViewBounds = true
                maxHeight = (220 * resources.displayMetrics.density).toInt()
                setImageURI(uri)
                setPadding(0, 8, 0, 8)
                setOnClickListener {
                    AlertDialog.Builder(requireContext()).setItems(arrayOf(
                        getString(R.string.detail_open_photo),
                        getString(R.string.detail_remove_photo),
                    )) { _, action ->
                        if (action == 0) showStoredImage(uri, R.string.detail_open_photo)
                        else AlertDialog.Builder(requireContext()).setMessage(R.string.detail_delete_photo_question)
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.detail_delete) { _, _ ->
                                viewLifecycleOwner.lifecycleScope.launch {
                                    runCatching { recordsVm.removeServicePhoto(vehicleId, recordId, photo.id) }
                                        .onFailure { toast(operationError(it, R.string.detail_delete_photo_error)) }
                                        .onSuccess { load(vehicleId) }
                                }
                            }.show()
                    }.show()
                }
            }
            binding.photoList.addView(image)
        }
        val reminder = recordsVm.getServiceReminder(vehicleId, recordId)
        if (reminder != null) {
            val vehicle = vehicleVm.selectedVehicle.value
            val status = when (reminder.displayStatus(LocalDate.now(), vehicle?.currentMileageKm)) {
                com.example.autocare.data.repository.ReminderDisplayStatus.UPCOMING -> getString(R.string.detail_reminder_upcoming)
                com.example.autocare.data.repository.ReminderDisplayStatus.SOON -> getString(R.string.detail_reminder_soon)
                com.example.autocare.data.repository.ReminderDisplayStatus.OVERDUE -> getString(R.string.detail_reminder_overdue)
                com.example.autocare.data.repository.ReminderDisplayStatus.COMPLETED -> getString(R.string.detail_reminder_done)
            }
            binding.detailParts.append("\n\n" + getString(R.string.detail_reminder, reminder.title, status))
        }
    }

    private fun money(value: Long) = rubles(value)
    private fun toast(message: String) = Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
    override fun onDestroyView() { super.onDestroyView(); _binding = null }
}
