package com.example.autocare.ui

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import com.example.autocare.data.VehicleCatalogApi
import android.widget.ImageView
import android.widget.Toast
import android.text.Editable
import android.text.TextWatcher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.example.autocare.R
import com.example.autocare.ThemeMode
import com.example.autocare.ThemeModeViewModel
import com.example.autocare.data.local.entity.VehicleEntity
import com.example.autocare.data.model.VehicleFuelType
import com.example.autocare.data.model.VehicleRegistrationNumber
import com.example.autocare.data.repository.RepositoryException
import com.example.autocare.data.viewmodel.VehicleViewModel
import com.example.autocare.databinding.DialogVehicleBinding
import com.example.autocare.databinding.FragmentGarageBinding
import com.example.autocare.databinding.ItemVehicleBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.util.Locale

class GarageFragment : Fragment() {
    private var _binding: FragmentGarageBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val themeViewModel: ThemeModeViewModel by activityViewModels()
    private val vehicleViewModel: VehicleViewModel by activityViewModels()
    private var pendingPhotoPath: String? = null
    private var photoPreview: ImageView? = null
    private var photoButton: android.widget.Button? = null
    private val photoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                try {
                    val importedPath = vehicleViewModel.importVehiclePhoto(uri)
                    if (photoPreview == null) {
                        vehicleViewModel.discardStagedVehiclePhoto(importedPath)
                        return@launch
                    }
                    val previousPath = pendingPhotoPath
                    pendingPhotoPath = importedPath
                    val previewFile = java.io.File(requireContext().filesDir, importedPath)
                    photoPreview?.apply { setImageURI(Uri.fromFile(previewFile)); visibility = View.VISIBLE }
                    photoButton?.setText(R.string.photo_selected)
                    if (previousPath != null) vehicleViewModel.discardStagedVehiclePhoto(previousPath)
                } catch (error: Throwable) {
                    Toast.makeText(requireContext(), error.localizedMessage ?: getString(R.string.photo_import_error), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentGarageBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.vehiclesEmptyState.setContent(R.string.no_vehicle_title, R.string.garage_empty_message, R.drawable.ic_garage)
        binding.vehiclesEmptyState.emptyAction.visibility = View.GONE
        binding.settingsButton.setOnClickListener { findNavController().navigate(R.id.settingsFragment) }
        binding.documentsCard.setOnClickListener { findNavController().navigate(R.id.documentsFragment) }
        binding.addVehicleButton.setOnClickListener { showVehicleForm(null) }
        if (savedInstanceState == null && arguments?.getBoolean("addVehicleOnOpen") == true) {
            arguments?.remove("addVehicleOnOpen")
            showVehicleForm(null)
        }

        binding.themeRadioGroup.setOnCheckedChangeListener { _, checkedId ->
            val selected = when (checkedId) {
                R.id.theme_system -> ThemeMode.SYSTEM
                R.id.theme_light -> ThemeMode.LIGHT
                R.id.theme_dark -> ThemeMode.DARK
                else -> null
            }
            if (selected != null && selected != themeViewModel.mode.value) themeViewModel.select(selected)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    themeViewModel.mode.collect { mode ->
                        val selectedId = when (mode) {
                            ThemeMode.SYSTEM -> R.id.theme_system
                            ThemeMode.LIGHT -> R.id.theme_light
                            ThemeMode.DARK -> R.id.theme_dark
                        }
                        if (binding.themeRadioGroup.checkedRadioButtonId != selectedId) binding.themeRadioGroup.check(selectedId)
                    }
                }
                launch {
                    vehicleViewModel.vehicles.collect { vehicles -> renderVehicles(vehicles, vehicleViewModel.selectedVehicleId.value) }
                }
                launch {
                    vehicleViewModel.selectedVehicleId.collect { selectedId -> renderVehicles(vehicleViewModel.vehicles.value, selectedId) }
                }
            }
        }
    }

    private fun renderVehicles(vehicles: List<VehicleEntity>, selectedId: Long?) {
        if (_binding == null) return
        binding.vehiclesEmptyState.root.visibility = if (vehicles.isEmpty()) View.VISIBLE else View.GONE
        binding.vehiclesContainer.removeAllViews()
        vehicles.forEach { vehicle ->
            val row = ItemVehicleBinding.inflate(layoutInflater, binding.vehiclesContainer, false)
            row.vehicleTitle.text = listOf(vehicle.brand, vehicle.model).joinToString(" ")
            val details = listOfNotNull(vehicle.year?.toString(), vehicle.registrationNumber?.takeIf(String::isNotBlank))
            row.vehicleDetails.text = details.joinToString(" · ").ifBlank { getString(R.string.vehicle_details_missing) }
            row.vehicleMileage.text = getString(R.string.mileage_value, vehicle.currentMileageKm)
            vehicle.imagePath?.let { path ->
                val image = java.io.File(requireContext().filesDir, path)
                if (image.exists()) row.vehicleImage.setImageURI(Uri.fromFile(image))
            }
            row.root.setOnClickListener { vehicleViewModel.selectVehicle(vehicle.id) }
            val isActive = vehicle.id == selectedId
            row.chooseVehicle.setText(if (isActive) R.string.active_vehicle else R.string.vehicle_select_action)
            row.chooseVehicle.setOnClickListener(
                if (isActive) null else View.OnClickListener { vehicleViewModel.selectVehicle(vehicle.id) },
            )
            row.chooseVehicle.isClickable = !isActive
            row.chooseVehicle.isSelected = isActive
            row.vehicleImage.setOnClickListener { showVehicleDetails(vehicle) }
            row.vehicleTitle.setOnClickListener { showVehicleDetails(vehicle) }
            row.editVehicle.setOnClickListener { showVehicleForm(vehicle) }
            row.deleteVehicle.setOnClickListener { confirmDelete(vehicle) }
            binding.vehiclesContainer.addView(row.root)
        }
    }

    private fun showVehicleDetails(vehicle: VehicleEntity) {
        val form = com.example.autocare.databinding.DialogVehicleDetailsBinding.inflate(layoutInflater)
        val context = requireContext()
        form.detailsTitle.text = listOf(vehicle.brand, vehicle.model).joinToString(" ")
        form.detailsInformation.text = listOfNotNull(vehicle.year?.toString(), vehicle.registrationNumber,
            vehicle.fuelType, getString(R.string.mileage_value, vehicle.currentMileageKm)).joinToString(" · ")
        val photo = vehicle.imagePath?.let { Uri.fromFile(java.io.File(context.filesDir, it)) }
        form.detailsPhoto.visibility = if (photo == null) View.GONE else View.VISIBLE
        form.detailsPhoto.setImageURI(photo)
        form.detailsPhoto.setOnClickListener { photo?.let { showStoredImage(it, R.string.vehicle_open_photo) } }
        form.removeVehiclePhoto.visibility = if (photo == null) View.GONE else View.VISIBLE
        val dialog = MaterialAlertDialogBuilder(context).setTitle(R.string.vehicle_details_title)
            .setView(form.root).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.vehicle_edit_action) { _, _ -> showVehicleForm(vehicle) }
            .show()
        form.removeVehiclePhoto.setOnClickListener {
            MaterialAlertDialogBuilder(context).setMessage(R.string.vehicle_remove_photo_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.vehicle_remove_photo) { _, _ ->
                    viewLifecycleOwner.lifecycleScope.launch {
                        try {
                            vehicleViewModel.updateVehicle(vehicle.copy(imagePath = null))
                            dialog.dismiss()
                            showVehicleDetails(vehicle.copy(imagePath = null))
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            android.widget.Toast.makeText(context, R.string.document_generic_error, android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }.show()
        }
    }

    private fun showVehicleForm(vehicle: VehicleEntity?) {
        val form = DialogVehicleBinding.inflate(layoutInflater)
        val fuelOptions = listOf(
            VehicleFuelType.GASOLINE to getString(R.string.fuel_petrol),
            VehicleFuelType.DIESEL to getString(R.string.fuel_diesel),
            VehicleFuelType.GAS to getString(R.string.fuel_gas),
            VehicleFuelType.ELECTRIC to getString(R.string.fuel_electric),
            VehicleFuelType.HYBRID_GASOLINE to getString(R.string.fuel_hybrid),
            VehicleFuelType.HYBRID_DIESEL to getString(R.string.fuel_hybrid_diesel),
        )
        form.fuelInput.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, fuelOptions.map { it.second }))
        form.fuelInput.setOnClickListener { form.fuelInput.showDropDown() }
        form.fuelInput.setOnFocusChangeListener { _, focused -> if (focused) form.fuelInput.showDropDown() }

        var updatingRegistration = false
        var initializingRegistration = true
        form.registrationInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(editable: Editable?) {
                if (updatingRegistration || initializingRegistration || editable == null) return
                val original = editable.toString()
                val cursor = form.registrationInput.selectionStart.coerceAtLeast(0).coerceAtMost(original.length)
                val formatted = VehicleRegistrationNumber.formatInput(original)
                if (formatted != original) {
                    val charsBeforeCursor = VehicleRegistrationNumber.formatInput(original.substring(0, cursor)).count { !it.isWhitespace() }
                    val newCursor = charsBeforeCursor + if (charsBeforeCursor > 6) 1 else 0
                    updatingRegistration = true
                    editable.replace(0, editable.length, formatted)
                    form.registrationInput.setSelection(newCursor.coerceAtMost(formatted.length))
                    updatingRegistration = false
                }
            }
        })
        vehicle?.let {
            form.brandInput.setText(it.brand)
            form.modelInput.setText(it.model)
            form.yearInput.setText(it.year?.let { year -> String.format(Locale.getDefault(), "%d", year) }.orEmpty())
            form.registrationInput.setText(it.registrationNumber.orEmpty())
            val legacyFuel = VehicleFuelType.fromStoredValue(it.fuelType)
            form.fuelInput.setText(fuelOptions.firstOrNull { option -> option.first == legacyFuel }?.second.orEmpty(), false)
            form.engineInput.setText(it.engineVolumeCc?.let { cc -> String.format(Locale.getDefault(), "%.1f", cc / 1000f) }.orEmpty())
            form.mileageInput.setText(String.format(Locale.getDefault(), "%d", it.currentMileageKm))
            it.imagePath?.let { path ->
                val file = java.io.File(requireContext().filesDir, path)
                if (file.exists()) form.photoPreview.apply { setImageURI(Uri.fromFile(file)); visibility = View.VISIBLE }
            }
        }
        fun suggestions(values: List<String>) =
            ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, values)

        val brandInput = form.brandInput
        val modelInput = form.modelInput
        val catalogApi = VehicleCatalogApi(requireContext())
        var remoteMakes = catalogApi.cachedMakes()
        var brands = VehicleCatalog.brands
        val attemptedModels = mutableSetOf<Int>()

        fun makeId(brand: String): Int? {
            fun normalize(name: String) = name.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
            return remoteMakes.entries.firstOrNull { normalize(it.key) == normalize(brand) }?.value
        }

        fun resolveBrand(input: String): String? =
            brands.firstOrNull { it.equals(input.trim(), ignoreCase = true) }

        fun modelsFor(brand: String): List<String> =
            (VehicleCatalog.models(brand) + makeId(brand)?.let(catalogApi::cachedModels).orEmpty())
                .distinctBy { it.lowercase(Locale.ROOT) }
                .sortedWith(String.CASE_INSENSITIVE_ORDER)

        fun updateBrands() {
            brands = (VehicleCatalog.brands + remoteMakes.keys.map { name ->
                if (name == name.uppercase(Locale.ROOT) && name.length > 3 && ' ' !in name) {
                    name.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
                } else name
            }).distinctBy { it.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit) }
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
            brandInput.setAdapter(suggestions(brands))
        }

        updateBrands()
        brandInput.setOnClickListener { if (brandInput.text.isNullOrEmpty()) brandInput.showDropDown() }

        var activeBrand = resolveBrand(brandInput.text.toString())
        var models = modelsFor(activeBrand.orEmpty())
        modelInput.setAdapter(suggestions(models))
        modelInput.setOnClickListener {
            if (activeBrand != null && modelInput.text.isNullOrEmpty()) modelInput.showDropDown()
        }

        fun updateModels(brand: String?) {
            models = modelsFor(brand.orEmpty())
            modelInput.setAdapter(suggestions(models))
        }

        fun loadModels() {
            val id = activeBrand?.let(::makeId) ?: return
            if (!attemptedModels.add(id)) return
            viewLifecycleOwner.lifecycleScope.launch {
                catalogApi.loadModels(id)
                if (modelInput.isAttachedToWindow && activeBrand?.let(::makeId) == id) {
                    updateModels(activeBrand)
                    if (modelInput.hasFocus() && modelInput.text.isNullOrEmpty()) modelInput.showDropDown()
                }
            }
        }

        brandInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(editable: Editable?) {
                form.brandLayout.error = null
                val nextBrand = resolveBrand(editable.toString())
                if (activeBrand == nextBrand) return
                activeBrand = nextBrand
                modelInput.setText("", false)
                updateModels(nextBrand)
                loadModels()
                form.modelLayout.error = null
            }
        })
        brandInput.setOnItemClickListener { _, _, _, _ ->
            modelInput.requestFocus()
            modelInput.showDropDown()
        }
        modelInput.setOnItemClickListener { _, _, _, _ -> form.modelLayout.error = null }

        initializingRegistration = false
        pendingPhotoPath = null
        photoPreview = form.photoPreview
        photoButton = form.photoButton
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (vehicle == null) R.string.add_vehicle else R.string.edit_vehicle)
            .setView(form.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(if (vehicle == null) R.string.add_vehicle else R.string.save, null)
            .create()
        form.photoButton.setOnClickListener { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val values = readForm(form, vehicle, activeBrand, models)
                if (values == null) return@setOnClickListener
                val confirmDecrease = vehicle != null && values.currentMileageKm < vehicle.currentMileageKm
                if (confirmDecrease) {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.mileage_decrease_title)
                        .setMessage(R.string.mileage_decrease_message)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.continue_action) { _, _ -> saveVehicle(vehicle, values, dialog, true) }
                        .show()
                } else saveVehicle(vehicle, values, dialog, false)
            }
        }
        dialog.setOnDismissListener {
            val uncommittedPath = pendingPhotoPath
            pendingPhotoPath = null
            photoPreview = null
            photoButton = null
            if (uncommittedPath != null) lifecycleScope.launch {
                runCatching { vehicleViewModel.discardStagedVehiclePhoto(uncommittedPath) }
            }
        }
        dialog.show()
        loadModels()
        viewLifecycleOwner.lifecycleScope.launch {
            val makes = catalogApi.loadMakes()
            if (dialog.isShowing) {
                remoteMakes = makes
                updateBrands()
                activeBrand = resolveBrand(brandInput.text.toString())
                updateModels(activeBrand)
                loadModels()
            }
        }
    }

    private data class FormValues(val brand: String, val model: String, val year: Int?, val registration: String?, val fuel: String, val engineCc: Int?, val currentMileageKm: Long)

    private fun readForm(
        form: DialogVehicleBinding,
        vehicle: VehicleEntity?,
        catalogBrand: String?,
        models: List<String>,
    ): FormValues? {
        val brand = form.brandInput.text?.toString()?.trim().orEmpty()
        val model = form.modelInput.text?.toString()?.trim().orEmpty()
        val catalogModel = models.firstOrNull { it.equals(model, ignoreCase = true) }
        val savedPair = vehicle != null && vehicle.brand == brand && vehicle.model == model
        val fuelLabel = form.fuelInput.text?.toString()?.trim().orEmpty()
        val fuelType = listOf(
            VehicleFuelType.GASOLINE to getString(R.string.fuel_petrol),
            VehicleFuelType.DIESEL to getString(R.string.fuel_diesel),
            VehicleFuelType.GAS to getString(R.string.fuel_gas),
            VehicleFuelType.ELECTRIC to getString(R.string.fuel_electric),
            VehicleFuelType.HYBRID_GASOLINE to getString(R.string.fuel_hybrid),
            VehicleFuelType.HYBRID_DIESEL to getString(R.string.fuel_hybrid_diesel),
        ).firstOrNull { it.second == fuelLabel }?.first
        val registrationRaw = form.registrationInput.text?.toString()?.trim().orEmpty()
        val yearText = form.yearInput.text?.toString()?.trim().orEmpty()
        val engineText = form.engineInput.text?.toString()?.trim()?.replace(',', '.').orEmpty()
        val mileageText = form.mileageInput.text?.toString()?.trim().orEmpty()
        form.brandLayout.error = when {
            brand.isBlank() -> getString(R.string.error_required)
            !savedPair && catalogBrand == null -> getString(R.string.vehicle_catalog_brand_error)
            else -> null
        }
        form.modelLayout.error = when {
            model.isBlank() -> getString(R.string.error_required)
            !savedPair && catalogModel == null -> getString(R.string.vehicle_catalog_model_error)
            else -> null
        }
        form.fuelLayout.error = if (fuelType == null) getString(R.string.error_required) else null
        val registration = if (registrationRaw.isBlank()) {
            form.registrationLayout.error = null
            null
        } else if (registrationRaw == vehicle?.registrationNumber && !VehicleRegistrationNumber.isValidRussian(registrationRaw)) {
            form.registrationLayout.error = null
            registrationRaw
        } else {
            VehicleRegistrationNumber.formatRussian(registrationRaw).also {
                form.registrationLayout.error = if (it == null) getString(R.string.registration_invalid_russia) else null
            }
        }
        if (registrationRaw.isNotBlank() && registration == null) return null
        val year = yearText.toIntOrNull()
        form.yearLayout.error = if (yearText.isNotEmpty() && (year == null || year !in 1886..java.time.Year.now().value + 1)) getString(R.string.error_invalid_year) else null
        val engineLiters = engineText.toFloatOrNull()
        form.engineLayout.error = if (engineText.isNotEmpty() && (engineLiters == null || engineLiters <= 0f || engineLiters > 30f)) getString(R.string.error_invalid_engine) else null
        val mileage = mileageText.toLongOrNull()
        form.mileageLayout.error = if (mileage == null || mileage < 0) getString(R.string.error_invalid_mileage) else null
        if (listOf(form.brandLayout, form.modelLayout, form.fuelLayout, form.yearLayout, form.engineLayout, form.mileageLayout).any { it.error != null }) return null
        return FormValues(catalogBrand ?: brand, catalogModel ?: model, year, registration, requireNotNull(fuelType).storageValue, engineLiters?.let { (it * 1000).toInt() }, mileage!!)
    }

    private fun saveVehicle(old: VehicleEntity?, values: FormValues, dialog: AlertDialog, confirmDecrease: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val newPath = pendingPhotoPath
                val entity = VehicleEntity(
                    id = old?.id ?: 0,
                    brand = values.brand,
                    model = values.model,
                    year = values.year,
                    registrationNumber = values.registration,
                    fuelType = values.fuel,
                    engineVolumeCc = values.engineCc,
                    currentMileageKm = values.currentMileageKm,
                    imagePath = newPath ?: old?.imagePath,
                    createdAt = old?.createdAt ?: System.currentTimeMillis(),
                )
                if (old == null) vehicleViewModel.addVehicle(entity, listOfNotNull(newPath))
                else vehicleViewModel.updateVehicle(entity, confirmDecrease, listOfNotNull(newPath))
                pendingPhotoPath = null
                dialog.dismiss()
            } catch (error: Throwable) {
                val message = when (error) {
                    RepositoryException.MileageSequenceMismatch -> getString(R.string.mileage_sequence_error)
                    RepositoryException.MileageDecreaseNeedsConfirmation -> getString(R.string.mileage_decrease_message)
                    else -> if (pendingPhotoPath != null && error !is IllegalArgumentException) getString(R.string.photo_import_error)
                    else error.localizedMessage ?: getString(R.string.vehicle_save_error)
                }
                pendingPhotoPath?.let { stagedPath ->
                    pendingPhotoPath = null
                    runCatching { vehicleViewModel.discardStagedVehiclePhoto(stagedPath) }
                }
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmDelete(vehicle: VehicleEntity) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delete_vehicle_title)
            .setMessage(R.string.delete_vehicle_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    runCatching { vehicleViewModel.deleteVehicle(vehicle.id) }
                        .onFailure { Toast.makeText(requireContext(), it.localizedMessage ?: getString(R.string.vehicle_save_error), Toast.LENGTH_LONG).show() }
                }
            }.show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
