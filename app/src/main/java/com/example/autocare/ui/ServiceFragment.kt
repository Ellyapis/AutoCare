package com.example.autocare.ui

import android.app.DatePickerDialog
import android.os.Bundle
import android.widget.Toast
import java.time.LocalDate
import com.example.autocare.databinding.DialogServicePlanBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.example.autocare.R
import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.local.entity.ServiceRecordWithPhotos
import com.example.autocare.data.repository.ReminderWithState
import com.example.autocare.data.repository.ServiceRecordRepository
import com.example.autocare.data.viewmodel.VehicleRecordsViewModel
import com.example.autocare.data.viewmodel.VehicleViewModel
import com.example.autocare.databinding.FragmentServiceBinding
import com.example.autocare.databinding.ItemServiceHistoryBinding
import com.example.autocare.databinding.ItemServiceReminderBinding
import java.text.NumberFormat
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ServiceFragment : Fragment() {
    private var _binding: FragmentServiceBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val recordsVm: VehicleRecordsViewModel by activityViewModels()
    private val vehicleVm: VehicleViewModel by activityViewModels()
    private var records: List<ServiceRecordWithPhotos> = emptyList()
    private var selectedType: String? = null
    private var sortMode = 0
    private var showOtherReminders = false
    private var permissionVehicleId: Long? = null
    private val requestNotifications = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) permissionVehicleId?.let {
            com.example.autocare.data.work.ReminderNotificationWorker.checkNow(requireContext(), it)
        }
        permissionVehicleId = null
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentServiceBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        records = emptyList()
        binding.historyEmptyState.setContent(
            R.string.no_service_history_title, R.string.service_first_work_hint, R.drawable.ic_service,
        )
        binding.historyEmptyState.emptyAction.apply {
            setText(R.string.service_add_first_work)
            isVisible = true
            setOnClickListener { openForm() }
        }
        binding.addServiceButton.setOnClickListener { openForm() }
        binding.otherRemindersButton.setOnClickListener {
            showOtherReminders = !showOtherReminders
            renderOtherRemindersVisibility()
        }
        binding.planService.setOnClickListener { showPlanEditor(null) }
        val sortLabels = listOf(R.string.service_sort_newest, R.string.service_sort_oldest, R.string.service_sort_mileage)
        binding.sortButton.setText(sortLabels[sortMode])
        binding.sortButton.setOnClickListener {
            sortMode = (sortMode + 1) % sortLabels.size
            binding.sortButton.setText(sortLabels[sortMode])
            renderHistory()
        }

        val types = ServiceRecordRepository.SERVICE_TYPES
        binding.typeFilter.adapter = ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_dropdown_item, listOf(getString(R.string.service_filter_all)) + types,
        )
        binding.typeFilter.setSelection(selectedType?.let { types.indexOf(it) + 1 } ?: 0)
        binding.typeFilter.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit

            override fun onItemSelected(parent: AdapterView<*>?, row: View?, position: Int, id: Long) {
                selectedType = types.getOrNull(position - 1)
                renderHistory()
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val vehicleIds = vehicleVm.selectedVehicle.map { it?.id }.distinctUntilChanged()
                launch {
                    vehicleIds.collect { id ->
                        binding.planService.isEnabled = id != null
                        id?.let { recordsVm.refreshReminderWorker(it) }
                    }
                }
                launch {
                    combine(vehicleIds, recordsVm.remindersWithState) { id, reminders ->
                        reminders.filter { it.reminder.vehicleId == id && it.reminder.status == ReminderEntity.PENDING }
                    }.collect { renderReminders(it) }
                }
                launch {
                    combine(vehicleIds, recordsVm.serviceRecords) { id, history ->
                        history.filter { it.serviceRecord.vehicleId == id }
                    }.collect { history ->
                        records = history
                        renderHistory()
                    }
                }
            }
        }
    }

    private fun renderReminders(reminders: List<ReminderWithState>) {
        val b = binding
        val ordered = reminders.sortedWith(maintenanceReminderOrder)
        b.nextReminder.root.isVisible = ordered.isNotEmpty()
        b.noReminders.isVisible = ordered.isEmpty()
        ordered.firstOrNull()?.let { renderReminder(b.nextReminder, it, nearest = true) }
        b.otherRemindersButton.isVisible = ordered.size > 1
        renderOtherRemindersVisibility()
        b.remindersList.removeAllViews()
        ordered.drop(1).forEach { state ->
            val card = ItemServiceReminderBinding.inflate(layoutInflater, b.remindersList, false)
            renderReminder(card, state, nearest = false)
            b.remindersList.addView(card.root)
            addCardSpacing(card.root)
        }
    }

    private fun renderOtherRemindersVisibility() {
        binding.remindersList.isVisible = binding.otherRemindersButton.isVisible && showOtherReminders
        binding.otherRemindersButton.setText(
            if (showOtherReminders) R.string.service_hide_other_reminders else R.string.service_other_reminders,
        )
    }

    private fun renderReminder(card: ItemServiceReminderBinding, state: ReminderWithState, nearest: Boolean) {
        val reminder = state.reminder
        card.heading.isVisible = nearest
        card.workTitle.text = reminder.title
        card.deadline.text = listOfNotNull(
            requireContext().maintenanceDate(state),
            reminder.dueMileageKm?.let { getString(R.string.service_deadline_mileage, number(it)) },
        ).joinToString(" · ")
        card.remaining.text = requireContext().maintenanceRemaining(state).joinToString(" · ")
        card.remaining.isVisible = card.remaining.text.isNotEmpty()
        card.reschedule.setOnClickListener { showPlanEditor(reminder) }
        card.recordCompletion.setOnClickListener { openForm(reminder) }
        card.reminderMenu.setOnClickListener { anchor ->
            PopupMenu(requireContext(), anchor).apply {
                menu.add(R.string.service_cancel_plan)
                setOnMenuItemClickListener {
                    confirmCancelPlan(reminder)
                    true
                }
                show()
            }
        }
    }

    private fun confirmCancelPlan(reminder: ReminderEntity) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.service_cancel_plan)
            .setMessage(getString(R.string.service_cancel_plan_confirm, reminder.title))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        recordsVm.deleteReminder(reminder.vehicleId, reminder.id)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        Toast.makeText(requireContext(), R.string.service_cancel_plan_error, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun renderHistory() {
        val b = _binding ?: return
        val type = selectedType
        val knownTypes = ServiceRecordRepository.SERVICE_TYPES
        val visible = records.filter { item ->
            val actual = item.serviceRecord.serviceType
            type == null || actual == type || type == knownTypes.last() && actual !in knownTypes
        }.let { records ->
            when (sortMode) {
                1 -> records.asReversed()
                2 -> records.sortedByDescending { it.serviceRecord.mileageKm }
                else -> records
            }
        }
        b.historyEmptyState.root.isVisible = records.isEmpty()
        b.addServiceButton.isVisible = records.isNotEmpty()
        b.historyControls.isVisible = records.isNotEmpty()
        b.historyFilterEmpty.isVisible = records.isNotEmpty() && visible.isEmpty()
        b.serviceList.removeAllViews()
        visible.forEach { item ->
            val record = item.serviceRecord
            val card = ItemServiceHistoryBinding.inflate(layoutInflater, b.serviceList, false)
            card.workTitle.text = record.title.ifBlank { record.serviceType }
            card.workCost.text = record.costKopecks?.let(::money) ?: getString(R.string.service_history_no_cost)
            card.workDate.text = record.date.displayDate()
            card.workMileage.text = record.mileageKm?.let {
                getString(R.string.service_history_mileage, number(it))
            } ?: getString(R.string.service_history_no_mileage)
            card.root.setOnClickListener {
                val nav = findNavController()
                if (nav.currentDestination?.id == R.id.serviceFragment) {
                    nav.navigate(R.id.serviceDetailsFragment, Bundle().apply {
                        putLong("serviceRecordId", record.id)
                    })
                }
            }
            b.serviceList.addView(card.root)
            addCardSpacing(card.root)
        }
    }

    private fun showPlanEditor(old: ReminderEntity?) {
        val vehicleId = vehicleVm.selectedVehicle.value?.id ?: return
        if (old != null && old.vehicleId != vehicleId) return
        val form = DialogServicePlanBinding.inflate(layoutInflater)
        var date = old?.dueDate
        fun showDate() {
            form.planDate.text = date?.displayDate() ?: getString(R.string.reminders_pick_date)
            form.clearPlanDate.isVisible = date != null
        }
        showDate()
        form.planTitle.setText(old?.title, false)
        form.planTitle.setAdapter(
            ArrayAdapter(
                requireContext(),
                android.R.layout.simple_dropdown_item_1line,
                ServiceRecordRepository.SERVICE_TYPES.dropLast(1),
            ),
        )
        form.planTitle.setOnItemClickListener { _, _, _, _ -> form.planTitle.error = null }
        form.planDescription.setText(old?.description)
        form.planMileage.setText(old?.dueMileageKm?.toString())
        form.clearPlanDate.setOnClickListener { date = null; showDate() }
        form.planDate.setOnClickListener {
            val current = date ?: LocalDate.now()
            DatePickerDialog(requireContext(), { _, year, month, day ->
                date = LocalDate.of(year, month + 1, day)
                showDate()
            }, current.year, current.monthValue - 1, current.dayOfMonth).show()
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (old == null) R.string.reminders_plan else R.string.reminders_reschedule)
            .setView(form.root).setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null).show()
        val save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
        save.setOnClickListener {
            val title = form.planTitle.text.toString().trim()
            val mileageText = form.planMileage.text.toString().trim()
            val mileage = mileageText.toLongOrNull()
            if (title.isBlank()) {
                form.planTitle.error = getString(R.string.expense_required)
                return@setOnClickListener
            }
            if (mileageText.isNotEmpty() && (mileage == null || mileage < 0)) {
                form.planMileage.error = getString(R.string.reminders_invalid_mileage)
                return@setOnClickListener
            }
            if (mileage == null && date == null) {
                form.planMileage.error = getString(R.string.reminders_missing_deadline)
                return@setOnClickListener
            }
            val reminder = (old ?: ReminderEntity(vehicleId = vehicleId, title = title)).copy(
                title = title,
                description = form.planDescription.text.toString().trim().ifEmpty { null },
                dueDate = date,
                dueMileageKm = mileage,
            )
            save.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    recordsVm.saveReminder(reminder)
                    dialog.dismiss()
                    if (android.os.Build.VERSION.SDK_INT >= 33 && reminder.notificationEnabled &&
                        com.example.autocare.data.work.ReminderNotificationSettings.serviceEnabled(requireContext()) &&
                        requireContext().checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        permissionVehicleId = vehicleId
                        requestNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    save.isEnabled = true
                    Toast.makeText(requireContext(), R.string.reminders_save_error, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun openForm(reminder: ReminderEntity? = null) {
        val nav = findNavController()
        if (nav.currentDestination?.id != R.id.serviceFragment) return
        if (reminder == null) {
            nav.navigate(R.id.serviceFormFragment)
        } else {
            if (vehicleVm.selectedVehicle.value?.id != reminder.vehicleId) return
            nav.navigate(R.id.serviceFormFragment, Bundle().apply {
                putLong("reminderId", reminder.id)
                putLong("reminderVehicleId", reminder.vehicleId)
                putString("reminderTitle", reminder.title)
            })
        }
    }

    private fun addCardSpacing(view: View) {
        view.updateLayoutParams<LinearLayout.LayoutParams> {
            topMargin = resources.getDimensionPixelSize(R.dimen.space_small)
        }
    }

    private fun number(value: Long) = NumberFormat.getIntegerInstance().format(value)

    private fun money(kopecks: Long): String = rubles(kopecks)

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
