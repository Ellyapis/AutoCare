package com.example.autocare.ui

import android.Manifest
import android.app.DatePickerDialog
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.example.autocare.R
import com.example.autocare.data.local.entity.ReminderEntity
import com.example.autocare.data.local.entity.ServicePartEntity
import com.example.autocare.data.local.entity.ServiceRecordEntity
import com.example.autocare.data.repository.RepositoryException
import com.example.autocare.data.repository.ServicePartCostCalculator
import com.example.autocare.data.repository.ServiceRecordRepository
import com.example.autocare.data.viewmodel.VehicleRecordsViewModel
import com.example.autocare.data.viewmodel.VehicleViewModel
import com.example.autocare.databinding.FragmentServiceFormBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ServiceFormFragment : Fragment() {
    private var _binding: FragmentServiceFormBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val recordsVm: VehicleRecordsViewModel by activityViewModels()
    private val vehicleVm: VehicleViewModel by activityViewModels()
    private val types = ServiceRecordRepository.SERVICE_TYPES
    private val parts = mutableListOf<ServicePartEntity>()
    private val stagedPhotos = mutableListOf<String>()
    private var originalParts = emptyList<ServicePartEntity>()
    private var existing: ServiceRecordEntity? = null
    private var existingReminder: ReminderEntity? = null
    private var existingPhotoCount = 0
    private var activeVehicleId: Long? = null
    private var detailsExpanded = false
    private var committed = false
    private var importing = false
    private val recordId get() = requireArguments().getLong("serviceRecordId")
    private val completedReminderId get() = requireArguments().getLong("reminderId").takeIf { it > 0L }
    private val reminderTitle get() = requireArguments().getString("reminderTitle").orEmpty()
    private val photoPicker = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10), ::importPhotos)
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentServiceFormBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = binding
        val restored = savedInstanceState?.getBoolean(STATE_READY) == true
        if (restored) restoreDetails(requireNotNull(savedInstanceState))
        b.saveService.isEnabled = false
        b.addPhotos.isVisible = recordId != 0L
        b.addPhotos.isEnabled = false
        b.completionHint.isVisible = completedReminderId != null
        b.manualTotalField.helperText = getString(R.string.service_form_cost_help)
        b.serviceType.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, types))
        b.serviceType.setOnItemClickListener { _, _, _, _ ->
            b.serviceTypeField.error = null
            updateWorkField()
        }
        b.toggleDetails.setOnClickListener {
            detailsExpanded = !detailsExpanded
            renderDetailsVisibility()
        }
        b.formFields.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> adaptDateAndMileage() }
        if (Build.VERSION.SDK_INT >= 35) {
            ViewCompat.setOnApplyWindowInsetsListener(b.root) { root, insets ->
                val bottom = insets.getInsets(
                    WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.navigationBars(),
                ).bottom
                root.updatePadding(bottom = bottom)
                insets
            }
        }
        b.date.setShowSoftInputOnFocus(false)
        b.reminderDate.setShowSoftInputOnFocus(false)
        b.date.setOnClickListener { chooseDate(b.date) }
        b.reminderDate.setOnClickListener { chooseDate(b.reminderDate) }
        b.clearReminderDate.setOnClickListener { b.reminderDate.text?.clear() }
        b.createReminder.setOnCheckedChangeListener { _, checked -> b.reminderFields.isVisible = checked }
        b.createReminder.setOnClickListener {
            if (b.createReminder.isChecked && Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        b.manualTotal.doAfterTextChanged { b.manualTotalField.error = null; renderCost() }
        b.laborCost.doAfterTextChanged { b.laborCostField.error = null; renderCost() }
        b.workName.doAfterTextChanged { b.workNameField.error = null }
        b.mileage.doAfterTextChanged { b.mileageField.error = null }
        b.reminderMileage.doAfterTextChanged { b.reminderMileageField.error = null }
        b.addPart.setOnClickListener { showPartDialog() }
        b.addPhotos.setOnClickListener { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        b.saveService.setOnClickListener { save() }

        if (vehicleVm.selectedVehicle.value == null && !restored) {
            leaveWithMessage(R.string.service_form_vehicle_missing)
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val car = vehicleVm.selectedVehicle.value ?: vehicleVm.selectedVehicle.filterNotNull().first()
            val expectedVehicle = if (completedReminderId != null) requireArguments().getLong("reminderVehicleId")
            else savedInstanceState?.getLong(STATE_VEHICLE) ?: 0L
            if (expectedVehicle != 0L && expectedVehicle != car.id) {
                leaveWithMessage(R.string.service_form_vehicle_changed)
                return@launch
            }
            if (recordId != 0L) {
                val loaded = recordsVm.getServiceDetails(car.id, recordId)
                if (loaded == null || vehicleVm.selectedVehicle.value?.id != car.id) {
                    leaveWithMessage(R.string.service_form_record_missing)
                    return@launch
                }
                existing = loaded.serviceRecord
                originalParts = loaded.parts
                existingPhotoCount = loaded.photos.size
                existingReminder = recordsVm.getServiceReminder(car.id, recordId)
                if (!restored) {
                    parts.clear()
                    parts.addAll(originalParts)
                    populate(loaded.serviceRecord)
                }
            } else if (!restored) {
                b.date.setText(LocalDate.now().displayDate())
                b.mileage.setText(car.currentMileageKm.toString())
                if (reminderTitle.isEmpty()) b.serviceType.setText(types.first(), false)
                else {
                    val type = types.dropLast(1).firstOrNull { it.equals(reminderTitle.trim(), ignoreCase = true) }
                    b.serviceType.setText(type ?: types.last(), false)
                    b.workName.setText(reminderTitle)
                }
            }
            activeVehicleId = car.id
            updateWorkField()
            renderDetailsVisibility()
            renderParts()
            renderPhotos()
            b.addPhotos.isEnabled = true
            b.saveService.isEnabled = !importing
        }
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        updateWorkField()
        renderDetailsVisibility()
    }

    private fun adaptDateAndMileage() {
        val b = binding
        val available = b.formFields.width - b.formFields.paddingStart - b.formFields.paddingEnd
        val config = resources.configuration
        val sideBySide = available >= 344 * resources.displayMetrics.density && config.fontScale < 1.3f
        val orientation = if (sideBySide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (b.dateMileageRow.orientation == orientation && b.mileageField.marginApplied(sideBySide)) return

        b.dateMileageRow.orientation = orientation
        listOf(b.dateField, b.mileageField).forEachIndexed { index, field ->
            field.updateLayoutParams<LinearLayout.LayoutParams> {
                width = if (sideBySide) 0 else ViewGroup.LayoutParams.MATCH_PARENT
                weight = if (sideBySide) 1f else 0f
                marginStart = if (sideBySide && index == 1) gap() else 0
                topMargin = if (!sideBySide && index == 1) gap() else 0
            }
        }
    }

    private fun View.marginApplied(sideBySide: Boolean): Boolean {
        val params = layoutParams as LinearLayout.LayoutParams
        return if (sideBySide) params.marginStart == gap() else params.topMargin == gap()
    }

    private fun gap(): Int = resources.getDimensionPixelSize(R.dimen.space_small)

    private fun populate(record: ServiceRecordEntity) {
        val b = binding
        b.serviceType.setText(record.serviceType.takeIf { it in types } ?: types.last(), false)
        b.workName.setText(originalWorkName(record))
        b.date.setText(record.date.displayDate())
        b.mileage.setText(record.mileageKm?.toString().orEmpty())
        b.comment.setText(record.comment.orEmpty())
        b.laborCost.setText(record.laborCostKopecks?.let(::kopecksToRubles).orEmpty())
        b.manualTotal.setText(record.costKopecks.takeIf { record.totalCostManual }?.let(::kopecksToRubles).orEmpty())
        existingReminder?.let { reminder ->
            b.createReminder.isChecked = true
            b.reminderTitle.setText(reminder.title)
            b.reminderDate.setText(reminder.dueDate?.displayDate().orEmpty())
            b.reminderMileage.setText(reminder.dueMileageKm?.toString().orEmpty())
        }
        detailsExpanded = parts.isNotEmpty() || existingPhotoCount > 0 || !record.comment.isNullOrBlank() ||
            record.laborCostKopecks != null || existingReminder != null
    }

    private fun originalWorkName(record: ServiceRecordEntity): String =
        record.title.ifBlank { record.serviceType.takeIf { it !in types }.orEmpty() }

    private fun updateWorkField() {
        val type = binding.serviceType.text.toString()
        binding.workNameField.isVisible = type == types.last() ||
            (reminderTitle.isNotEmpty() && reminderTitle != type) ||
            existing?.let { it.title.isNotBlank() && it.title != it.serviceType } == true
    }

    private fun renderDetailsVisibility() {
        val b = binding
        b.details.isVisible = detailsExpanded
        b.reminderFields.isVisible = b.createReminder.isChecked
        b.toggleDetails.setText(if (detailsExpanded) R.string.service_form_hide_details else R.string.service_form_add_details)
    }

    private fun showPartDialog(editIndex: Int? = null) {
        val context = requireContext()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = resources.getDimensionPixelSize(R.dimen.screen_horizontal_margin)
            setPadding(padding, gap(), padding, 0)
        }
        val name = EditText(context).apply { setHint(R.string.service_form_part_name) }
        val quantity = EditText(context).apply {
            setHint(R.string.service_form_part_quantity)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val price = EditText(context).apply {
            setHint(R.string.service_form_part_price)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val old = editIndex?.let(parts::getOrNull)
        old?.let {
            name.setText(it.name)
            quantity.setText(it.quantity.toString())
            price.setText(kopecksToRubles(it.unitPriceKopecks))
        }
        listOf(name, quantity, price).forEach { container.addView(it) }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(if (editIndex == null) R.string.service_form_add_part else R.string.service_form_edit_part)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val partName = name.text.toString().trim()
                val count = quantity.text.toString().toLongOrNull()
                val amount = parseRubles(price.text.toString())
                if (partName.isEmpty()) { name.error = getString(R.string.service_form_name_error); return@setOnClickListener }
                if (count == null || count <= 0L) { quantity.error = getString(R.string.service_form_quantity_error); return@setOnClickListener }
                if (amount == null) { price.error = getString(R.string.service_form_amount_error); return@setOnClickListener }
                val part = old?.copy(name = partName, quantity = count, unitPriceKopecks = amount)
                    ?: ServicePartEntity(serviceRecordId = recordId, name = partName, quantity = count, unitPriceKopecks = amount)
                val updated = parts.toMutableList()
                if (editIndex == null) updated += part else updated[editIndex] = part
                try {
                    ServicePartCostCalculator.totalPartsCostKopecks(updated)
                } catch (_: ArithmeticException) {
                    price.error = getString(R.string.service_form_cost_overflow)
                    return@setOnClickListener
                }
                parts.clear()
                parts.addAll(updated)
                renderParts()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun renderParts() {
        val b = binding
        b.partsList.removeAllViews()
        parts.forEachIndexed { index, part ->
            val total = runCatching { ServicePartCostCalculator.lineCostKopecks(part.quantity, part.unitPriceKopecks) }.getOrNull()
            val row = TextView(requireContext()).apply {
                setTextAppearance(R.style.TextAppearance_AutoCare_Body)
                text = getString(
                    R.string.service_form_part_line, part.name, part.quantity, money(part.unitPriceKopecks),
                    total?.let(::money) ?: getString(R.string.service_form_cost_overflow),
                )
                setPadding(0, gap(), 0, gap())
                setOnClickListener {
                    MaterialAlertDialogBuilder(requireContext())
                        .setItems(arrayOf(getString(R.string.edit), getString(R.string.delete))) { _, action ->
                            if (action == 0) showPartDialog(index) else {
                                parts.removeAt(index)
                                renderParts()
                            }
                        }.show()
                }
            }
            b.partsList.addView(row)
        }
        renderCost()
    }

    private fun renderCost() {
        val b = _binding ?: return
        val manualText = b.manualTotal.text.toString()
        val laborText = b.laborCost.text.toString()
        val manual = parseRubles(manualText)
        val labor = parseRubles(laborText)
        val partTotal = partsCost()
        b.partsTotal.isVisible = parts.isNotEmpty()
        b.partsTotal.text = partTotal?.let { getString(R.string.service_form_parts_total, money(it)) }
            ?: getString(R.string.service_form_cost_overflow)
        if (manualText.isNotBlank() && manual == null || laborText.isNotBlank() && labor == null) {
            b.finalTotal.isVisible = false
            return
        }

        val old = existing
        val preserveCost = old != null && costUnchanged(old, manual, labor)
        val amount = if (preserveCost) old?.costKopecks else {
            partTotal?.let { runCatching { ServicePartCostCalculator.totalCostKopecks(labor, it, manual) }.getOrNull() }
        }
        b.finalTotal.isVisible = amount != null
        amount?.let {
            b.finalTotal.text = getString(
                if (manual != null || preserveCost) R.string.service_form_saved_total else R.string.service_form_calculated_total,
                money(it),
            )
        }
    }

    private fun partsCost(): Long? =
        runCatching { ServicePartCostCalculator.totalPartsCostKopecks(parts) }.getOrNull()

    private fun costUnchanged(record: ServiceRecordEntity, manual: Long?, labor: Long?): Boolean =
        manual == record.costKopecks.takeIf { record.totalCostManual } &&
            labor == record.laborCostKopecks && parts == originalParts

    private fun save() {
        val b = binding
        if (!b.saveService.isEnabled || importing || committed) return
        val carId = activeVehicleId ?: return
        if (vehicleVm.selectedVehicle.value?.id != carId) {
            toast(getString(R.string.service_form_vehicle_changed))
            return
        }
        val old = existing
        val type = b.serviceType.text.toString()
        if (type !in types) { fieldError(b.serviceTypeField, R.string.service_form_work_error); return }
        val name = b.workName.text.toString().trim()
        val keepsWork = old != null && type == (old.serviceType.takeIf { it in types } ?: types.last()) &&
            name == originalWorkName(old).trim()
        if (type == types.last() && name.isEmpty() && !keepsWork) {
            fieldError(b.workNameField, R.string.service_form_name_error)
            return
        }
        val serviceType = if (keepsWork) requireNotNull(old).serviceType else if (type == types.last()) name else type
        val title = if (keepsWork) requireNotNull(old).title else name.takeIf { b.workNameField.isVisible && it.isNotBlank() } ?: type
        val date = parseDate(b.date.text.toString())
        if (date == null || date.isAfter(LocalDate.now())) {
            fieldError(b.dateField, R.string.service_form_date_error)
            return
        }
        val mileageText = b.mileage.text.toString().trim()
        val mileage = mileageText.toLongOrNull()
        val keepMissingMileage = mileageText.isEmpty() && old != null && old.mileageKm == null
        if (mileage?.let { it < 0L } ?: !keepMissingMileage) {
            fieldError(b.mileageField, R.string.service_form_mileage_error)
            return
        }

        val manualText = b.manualTotal.text.toString()
        val manual = parseRubles(manualText)
        if (manualText.isNotBlank() && manual == null) {
            fieldError(b.manualTotalField, R.string.service_form_amount_error)
            return
        }
        val laborText = b.laborCost.text.toString()
        val labor = parseRubles(laborText)
        if (laborText.isNotBlank() && labor == null) {
            showDetailsError(b.laborCostField, R.string.service_form_amount_error)
            return
        }
        val preserveCost = old != null && costUnchanged(old, manual, labor)
        if (!preserveCost) {
            try {
                ServicePartCostCalculator.totalCostKopecks(
                    labor, ServicePartCostCalculator.totalPartsCostKopecks(parts), manual,
                )
            } catch (_: ArithmeticException) {
                fieldError(b.manualTotalField, R.string.service_form_cost_overflow)
                return
            }
        }

        val reminder = if (b.createReminder.isChecked) readReminder(carId, title.ifBlank { serviceType }, date, mileage) ?: return
        else null
        val record = ServiceRecordEntity(
            id = old?.id ?: 0L,
            vehicleId = carId,
            title = title,
            serviceType = serviceType,
            date = date,
            mileageKm = mileage,
            costKopecks = manual,
            totalCostManual = manual != null,
            laborCostKopecks = labor,
            serviceName = old?.serviceName,
            comment = b.comment.text.toString().takeIf(String::isNotBlank),
            createdAt = old?.createdAt ?: System.currentTimeMillis(),
        )
        val photos = stagedPhotos.toList()
        val savedParts = parts.toList()
        val reminderChanged = reminder != existingReminder
        b.saveService.isEnabled = false
        b.addPhotos.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (old == null) {
                    recordsVm.addServiceRecord(record, photos, savedParts, reminder, completedReminderId)
                } else {
                    recordsVm.updateServiceRecord(
                        record, savedParts.takeIf { it != originalParts }, reminder.takeIf { reminderChanged },
                        updateReminder = reminderChanged, photos = photos, preserveCost = preserveCost,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                stagedPhotos.clear()
                renderPhotos()
                b.addPhotos.isEnabled = true
                b.saveService.isEnabled = true
                showSaveError(failure)
                return@launch
            }
            committed = true
            stagedPhotos.clear()
            try {
                recordsVm.refreshReminderWorker(carId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.w("ServiceForm", "Could not reschedule maintenance reminders", failure)
            }
            if (_binding != null) findNavController().popBackStack()
        }
    }

    private fun readReminder(carId: Long, title: String, date: LocalDate, mileage: Long?): ReminderEntity? {
        val b = binding
        val dateText = b.reminderDate.text.toString()
        val dueDate = parseDate(dateText)
        val mileageText = b.reminderMileage.text.toString().trim()
        val dueMileage = mileageText.toLongOrNull()
        val old = existingReminder
        val titleText = b.reminderTitle.text.toString()
        if (old != null && old.title == titleText && (dateText.isBlank() || dueDate != null) && old.dueDate == dueDate &&
            old.dueMileageKm?.toString().orEmpty() == mileageText
        ) return old
        val reminderTitle = titleText.trim().ifBlank { getString(R.string.service_form_default_reminder, title) }

        if (dateText.isNotBlank() && (dueDate == null || dueDate.isBefore(date))) {
            showDetailsError(b.reminderDateField, R.string.service_form_reminder_date_error)
            return null
        }
        if (mileageText.isNotBlank() &&
            (dueMileage == null || dueMileage < 0L || mileage != null && dueMileage < mileage)
        ) {
            showDetailsError(b.reminderMileageField, R.string.service_form_reminder_mileage_error)
            return null
        }
        if (dueDate == null && dueMileage == null) {
            showDetailsError(b.reminderDateField, R.string.service_form_reminder_missing)
            return null
        }
        return old?.copy(title = reminderTitle, dueDate = dueDate, dueMileageKm = dueMileage)
            ?: ReminderEntity(vehicleId = carId, title = reminderTitle, dueDate = dueDate, dueMileageKm = dueMileage)
    }

    private fun showSaveError(failure: Exception) {
        val b = binding
        val message = operationError(failure, R.string.service_form_save_error)
        when (failure) {
            RepositoryException.InvalidMileage, RepositoryException.MileageSequenceMismatch -> fieldError(b.mileageField, message)
            RepositoryException.InvalidServiceDate -> fieldError(b.dateField, message)
            RepositoryException.InvalidAmount -> fieldError(b.manualTotalField, message)
            RepositoryException.InvalidReminder -> showDetailsError(b.reminderDateField, R.string.service_form_reminder_missing)
            else -> toast(message)
        }
    }

    private fun importPhotos(uris: List<Uri>) {
        val b = _binding ?: return
        if (uris.isEmpty() || activeVehicleId == null || importing || !b.saveService.isEnabled) return
        importing = true
        b.saveService.isEnabled = false
        b.addPhotos.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                for (uri in uris) {
                    try {
                        stagedPhotos += recordsVm.importServicePhoto(uri)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        toast(operationError(failure, R.string.service_form_photo_error))
                    }
                }
            } finally {
                importing = false
                _binding?.let {
                    renderPhotos()
                    it.addPhotos.isEnabled = true
                    it.saveService.isEnabled = true
                }
            }
        }
    }

    private fun renderPhotos() {
        binding.photosCount.text = if (existingPhotoCount == 0 && stagedPhotos.isEmpty()) {
            getString(R.string.service_form_no_photos)
        } else getString(R.string.service_form_photo_count, existingPhotoCount, stagedPhotos.size)
    }

    private fun chooseDate(field: EditText) {
        val date = parseDate(field.text.toString()) ?: LocalDate.now()
        DatePickerDialog(requireContext(), { _, year, month, day ->
            _binding?.let { b ->
                val layout = when (field) {
                    b.date -> b.dateField
                    b.reminderDate -> b.reminderDateField
                    else -> return@let
                }
                field.setText(LocalDate.of(year, month + 1, day).toString())
                layout.error = null
            }
        }, date.year, date.monthValue - 1, date.dayOfMonth).show()
    }

    private fun parseDate(text: String): LocalDate? = parseDisplayedDate(text)

    private fun showDetailsError(field: TextInputLayout, messageId: Int) {
        detailsExpanded = true
        renderDetailsVisibility()
        fieldError(field, messageId)
    }

    private fun fieldError(field: TextInputLayout, messageId: Int) = fieldError(field, getString(messageId))

    private fun fieldError(field: TextInputLayout, message: String) {
        field.error = message
        field.editText?.requestFocus()
    }

    private fun parseRubles(value: String): Long? = runCatching {
        val decimal = BigDecimal(value.trim().replace(',', '.'))
        if (decimal.signum() < 0 || decimal.scale().coerceAtLeast(0) > 2) return null
        decimal.movePointRight(2).longValueExact()
    }.getOrNull()

    private fun kopecksToRubles(value: Long) = BigDecimal.valueOf(value, 2).stripTrailingZeros().toPlainString()

    private fun money(value: Long) = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("ru-RU"))
        .format(BigDecimal.valueOf(value, 2))

    private fun toast(text: String) = Toast.makeText(requireContext(), text, Toast.LENGTH_LONG).show()

    private fun leaveWithMessage(message: Int) {
        toast(getString(message))
        findNavController().popBackStack()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        activeVehicleId?.let { id ->
            outState.putBoolean(STATE_READY, true)
            outState.putLong(STATE_VEHICLE, id)
            outState.putBoolean(STATE_DETAILS, detailsExpanded)
            outState.putStringArrayList(STATE_PHOTOS, ArrayList(stagedPhotos))
            outState.putParcelableArrayList(STATE_PARTS, ArrayList(parts.map { part ->
                Bundle().apply {
                    putLong("id", part.id)
                    putString("name", part.name)
                    putLong("quantity", part.quantity)
                    putLong("price", part.unitPriceKopecks)
                }
            }))
        }
    }

    @Suppress("DEPRECATION")
    private fun restoreDetails(state: Bundle) {
        detailsExpanded = state.getBoolean(STATE_DETAILS)
        stagedPhotos.clear()
        stagedPhotos.addAll(state.getStringArrayList(STATE_PHOTOS).orEmpty())
        parts.clear()
        state.getParcelableArrayList<Bundle>(STATE_PARTS).orEmpty().forEach { part ->
            parts += ServicePartEntity(
                id = part.getLong("id"), serviceRecordId = recordId, name = part.getString("name").orEmpty(),
                quantity = part.getLong("quantity"), unitPriceKopecks = part.getLong("price"),
            )
        }
    }

    override fun onDestroyView() {
        if (!committed && activity?.isChangingConfigurations != true && stagedPhotos.isNotEmpty()) {
            val abandonedPhotos = stagedPhotos.toList()
            stagedPhotos.clear()
            lifecycleScope.launch {
                abandonedPhotos.forEach { runCatching { recordsVm.discardStagedServicePhoto(it) } }
            }
        }
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        const val STATE_READY = "serviceFormReady"
        const val STATE_VEHICLE = "serviceFormVehicle"
        const val STATE_DETAILS = "serviceFormDetails"
        const val STATE_PHOTOS = "serviceFormPhotos"
        const val STATE_PARTS = "serviceFormParts"
    }
}
