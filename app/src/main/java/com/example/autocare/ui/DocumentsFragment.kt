package com.example.autocare.ui

import android.Manifest
import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.autocare.R
import com.example.autocare.data.documents.DocumentRecognitionResult
import com.example.autocare.data.documents.RecognitionConfidence
import com.example.autocare.data.documents.RecognitionFailure
import com.example.autocare.data.local.entity.DocumentReminderEntity
import com.example.autocare.data.local.entity.VehicleDocumentEntity
import com.example.autocare.data.repository.VehicleDocumentRepository
import com.example.autocare.data.viewmodel.DocumentViewModel
import com.example.autocare.data.viewmodel.VehicleViewModel
import com.example.autocare.databinding.DialogDocumentFormBinding
import com.example.autocare.databinding.FragmentDocumentsBinding
import com.example.autocare.databinding.ItemVehicleDocumentBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

class DocumentsFragment : Fragment() {
    private var _binding: FragmentDocumentsBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val documentsVm: DocumentViewModel by activityViewModels()
    private val vehicleVm: VehicleViewModel by activityViewModels()
    private var ownerScope = false
    private var cameraFile: File? = null
    private var stagedPath: String? = null
    private var stagedMime: String? = null
    private var editingDocument: VehicleDocumentEntity? = null
    private var editForm: DialogDocumentFormBinding? = null
    private var editDialog: androidx.appcompat.app.AlertDialog? = null
    private var applyRecognition: ((DocumentRecognitionResult) -> Unit)? = null
    private var cropDialog: androidx.appcompat.app.AlertDialog? = null
    private var editSaved = false

    private val photoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(::handlePickedUri) }
    private val pdfPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::handlePickedUri) }
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = cameraFile
        cameraFile = null
        if (success && file?.isFile == true) {
            val uri = FileProvider.getUriForFile(requireContext(), "${requireContext().packageName}.documents", file)
            handlePickedUri(uri, file)
        } else file?.delete()
    }
    private val notificationsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentDocumentsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding.documentsEmptyState.emptyIcon.setImageResource(R.drawable.ic_document)
        binding.documentsEmptyState.emptyAction.isVisible = false
        binding.vehicleScope.isChecked = true
        binding.documentScopeToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                ownerScope = checkedId == R.id.ownerScope
                renderList()
            }
        }
        binding.addDocument.setOnClickListener { chooseNewFileSource() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { documentsVm.vehicleDocuments.collect { renderList() } }
                launch { documentsVm.ownerDocuments.collect { renderList() } }
                launch { documentsVm.reminders.collect { } }
                launch { documentsVm.vehicleId.collect { renderList() } }
                launch { vehicleVm.selectedVehicle.collect { car ->
                    binding.scopeSubtitle.text = if (ownerScope) getString(R.string.document_owner_subtitle)
                    else car?.let { "${it.brand} ${it.model}" } ?: getString(R.string.document_no_vehicle)
                    renderList()
                } }
            }
        }
    }

    private fun renderList() {
        val b = _binding ?: return
        val car = vehicleVm.selectedVehicle.value
        b.scopeSubtitle.text = if (ownerScope) getString(R.string.document_owner_subtitle)
        else car?.let { "${it.brand} ${it.model}" } ?: getString(R.string.document_no_vehicle)
        b.addDocument.isVisible = ownerScope || car != null
        val rows = if (ownerScope) documentsVm.ownerDocuments.value else documentsVm.vehicleDocuments.value.filter { it.vehicleId == car?.id }
        b.documentList.removeAllViews()
        rows.forEach { document ->
            val row = ItemVehicleDocumentBinding.inflate(layoutInflater, b.documentList, false)
            row.documentTitle.text = document.title
            row.documentDetails.text = buildList {
                add(typeLabel(document.documentType))
                document.documentNumber?.takeIf(String::isNotBlank)?.let(::add)
                if (document.filePath == null) add(getString(R.string.document_status_no_file))
            }.joinToString(" · ")
            val expiry = document.expirationDate
            row.documentExpiry.text = when {
                expiry == null -> getString(R.string.document_status_unspecified)
                expiry.isBefore(LocalDate.now()) -> getString(R.string.document_status_expired, expiry.format(DATE_FORMAT))
                !expiry.isAfter(LocalDate.now().plusDays(30)) -> getString(R.string.document_status_soon, expiry.format(DATE_FORMAT))
                else -> getString(R.string.document_status_active, expiry.format(DATE_FORMAT))
            }
            row.documentExpiry.setTextColor(requireContext().getColor(when {
                expiry?.isBefore(LocalDate.now()) == true -> R.color.ac_error
                expiry != null && !expiry.isAfter(LocalDate.now().plusDays(30)) -> R.color.ac_warning
                else -> R.color.ac_success
            }))
            row.documentThumbnail.contentDescription = if (document.mimeType == "application/pdf") "PDF" else getString(R.string.document_preview)
            row.documentThumbnail.setImageDrawable(null)
            if (document.mimeType == "application/pdf") row.documentThumbnail.setImageResource(R.drawable.ic_document)
            else viewLifecycleOwner.lifecycleScope.launch {
                val image = documentsVm.file(document)?.let { file -> withContext(Dispatchers.IO) { decodeThumbnail(file) } }
                if (_binding != null && row.root.parent != null) {
                    if (image != null) row.documentThumbnail.setImageBitmap(image) else row.documentThumbnail.setImageResource(R.drawable.ic_document)
                }
            }
            row.root.setOnClickListener { openDocument(document) }
            row.documentEdit.setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch {
                    openEditor(document, null, null, null, manualRecognition = false,
                        existingReminder = documentsVm.getReminder(document.id))
                }
            }
            row.documentDelete.setOnClickListener { confirmDelete(document) }
            b.documentList.addView(row.root)
        }
        b.documentsEmptyState.root.isVisible = rows.isEmpty()
        b.documentsEmptyState.emptyTitle.setText(if (ownerScope) R.string.no_documents_title else R.string.no_documents_title)
        b.documentsEmptyState.emptyMessage.setText(when {
            ownerScope -> R.string.document_owner_empty
            car == null -> R.string.document_no_vehicle
            else -> R.string.no_documents_message
        })
    }

    private fun chooseNewFileSource() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.document_add)
            .setItems(arrayOf(getString(R.string.document_camera), getString(R.string.document_pick_image), getString(R.string.document_pick_pdf), getString(R.string.document_manual_entry))) { _, which ->
                when (which) {
                    0 -> takePhoto()
                    1 -> photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    2 -> pdfPicker.launch(arrayOf("application/pdf"))
                    3 -> openEditor(null, null, null, null, manualRecognition = false)
                }
            }.show()
    }

    private fun takePhoto() {
        runCatching {
            val folder = File(requireContext().cacheDir, "document-camera")
            check(folder.mkdirs() || folder.isDirectory)
            val file = File.createTempFile("capture_", ".jpg", folder)
            cameraFile = file
            val uri = FileProvider.getUriForFile(requireContext(), "${requireContext().packageName}.documents", file)
            camera.launch(uri)
        }.onFailure { showError() }
    }

    private fun handlePickedUri(uri: Uri, cameraSource: File? = null) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (newPath, mime) = documentsVm.importFile(uri)
                stagedPath?.let { runCatching { documentsVm.discard(it) } }
                stagedPath = newPath
                stagedMime = mime
                val recognition = runCatching { documentsVm.recognize(newPath, mime, ownerScope) }
                    .onFailure { failure ->
                        val message = when ((failure as? RecognitionFailure)?.reason) {
                            RecognitionFailure.Reason.MODEL_STORAGE,
                            RecognitionFailure.Reason.MODEL_MISSING,
                            RecognitionFailure.Reason.TESSERACT_INIT -> R.string.document_ocr_model_error
                            RecognitionFailure.Reason.IMAGE_DECODE,
                            RecognitionFailure.Reason.IMAGE_PREPARATION -> R.string.document_ocr_image_error
                            else -> R.string.document_ocr_processing_error
                        }
                        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
                    }
                    .getOrNull()
                if (editForm != null) {
                    editForm?.removeDocumentFile?.isVisible = true
                    editForm?.cropPhoto?.isVisible = mime.startsWith("image/")
                    recognition?.suggestedType?.let { setTypeSelection(editForm!!, it, ownerScope) }
                    recognition?.let { showRecognitionNotice(it, updateEditor = true) }
                    return@launch
                }
                if (recognition == null) {
                    openEditor(null, stagedPath, stagedMime, null, manualRecognition = true)
                } else {
                    promptRecognition(recognition)
                }
            } catch (_: Throwable) {
                stagedPath?.let { runCatching { documentsVm.discard(it) } }; stagedPath = null; stagedMime = null
                showError()
            } finally {
                cameraSource?.delete()
            }
        }
    }

    private fun cropAttachment(path: String, form: DialogDocumentFormBinding) {
        viewLifecycleOwner.lifecycleScope.launch {
            val photo = runCatching { documentsVm.cropPreview(path) }.getOrElse { showError(); return@launch }
            if (editForm !== form || (stagedPath ?: editingDocument?.filePath) != path || !form.cropPhoto.isVisible) return@launch
            if (cropDialog?.isShowing == true) return@launch
            val preview = DocumentCropView(requireContext(), photo).apply {
                minimumHeight = (resources.displayMetrics.heightPixels * .32f).toInt()
            }
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.document_crop)
                .setMessage(R.string.document_crop_hint)
                .setView(preview)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(if (editingDocument == null) R.string.document_crop_apply else R.string.document_save_photo, null)
                .show()
            cropDialog = dialog
            dialog.setOnDismissListener { if (cropDialog === dialog) cropDialog = null }
            dialog.window?.setLayout((resources.displayMetrics.widthPixels * .94f).toInt(),
                (resources.displayMetrics.heightPixels * .78f).toInt())
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val corners = preview.selection()
                it.isEnabled = false
                dialog.setCancelable(false)
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val cropped = documentsVm.cropImage(photo, corners)
                        if (editForm !== form) {
                            documentsVm.discard(cropped)
                            return@launch
                        }
                        val previous = stagedPath
                        val existing = editingDocument
                        if (existing == null) {
                            stagedPath = cropped
                            stagedMime = "image/jpeg"
                        } else {
                            editingDocument = documentsVm.replacePhoto(existing, cropped)
                            stagedPath = null
                            stagedMime = null
                        }
                        Toast.makeText(requireContext(), if (existing == null) R.string.document_crop_staged
                            else R.string.document_crop_saved, Toast.LENGTH_SHORT).show()
                        previous?.let { runCatching { documentsVm.discard(it) } }
                        val result = runCatching { documentsVm.recognize(cropped, "image/jpeg", ownerScope) }.getOrNull()
                        if (result != null && editForm === form) applyRecognition?.invoke(result)
                        form.replaceDocumentFile.setText(R.string.document_replace_file)
                    } catch (_: Exception) {
                        if (isAdded) showError()
                    } finally {
                        dialog.dismiss()
                    }
                }
            }
        }
    }

    private fun promptRecognition(result: DocumentRecognitionResult) {
        val suggested = result.suggestedType
        if (suggested == null || result.confidence == RecognitionConfidence.LOW) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.document_recognition_low_title)
                .setMessage(R.string.document_recognition_low)
                .setNegativeButton(R.string.cancel) { _, _ -> discardStaged() }
                .setPositiveButton(R.string.document_choose_type) { _, _ -> openEditor(null, stagedPath, stagedMime, result, manualRecognition = true) }
                .show()
            return
        }
        val message = getString(
            if (result.confidence == RecognitionConfidence.HIGH) R.string.document_recognition_high else R.string.document_recognition_medium,
            typeLabel(suggested),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.document_recognition_title)
            .setMessage(message)
            .setNegativeButton(R.string.cancel) { _, _ -> discardStaged() }
            .setNeutralButton(R.string.document_choose_type) { _, _ -> selectSuggestedScope(suggested); openEditor(null, stagedPath, stagedMime, result, manualRecognition = false) }
            .setPositiveButton(R.string.continue_action) { _, _ -> selectSuggestedScope(suggested); openEditor(null, stagedPath, stagedMime, result, manualRecognition = false) }
            .show()
    }

    private fun showRecognitionNotice(result: DocumentRecognitionResult, updateEditor: Boolean) {
        val message = result.suggestedType?.let {
            getString(if (result.confidence == RecognitionConfidence.HIGH) R.string.document_recognition_high else R.string.document_recognition_medium, typeLabel(it))
        } ?: getString(R.string.document_recognition_low)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.document_recognition_title)
            .setMessage(message)
            .setPositiveButton(R.string.continue_action) { _, _ ->
                if (updateEditor) applyRecognition?.invoke(result)
                if (!updateEditor && editForm != null && result.suggestedType == null) {
                    editForm?.documentDisclaimer?.setText(R.string.document_manual_warning)
                    setTypeSelection(editForm!!, null, ownerScope)
                }
            }
            .show()
    }

    private fun openEditor(
        existing: VehicleDocumentEntity?,
        path: String?,
        mime: String?,
        recognition: DocumentRecognitionResult?,
        manualRecognition: Boolean,
        existingReminder: DocumentReminderEntity? = null,
    ) {
        editingDocument = existing
        editSaved = false
        val form = DialogDocumentFormBinding.inflate(layoutInflater)
        editForm = form
        val types = typeOptions(ownerScope)
        val selectedType = existing?.documentType ?: recognition?.suggestedType
        var driverLicenseForm = ownerScope || selectedType == VehicleDocumentRepository.TYPE_DRIVER_LICENSE
        form.documentTypeContainer.isVisible = !driverLicenseForm
        form.documentNameContainer.isVisible = !driverLicenseForm
        form.documentNumberContainer.isVisible = true
        form.documentCommentContainer.isVisible = !driverLicenseForm
        if (!driverLicenseForm) {
            val typeLabels = if (manualRecognition) listOf(getString(R.string.document_choose_type)) + types.map(::typeLabel) else types.map(::typeLabel)
            form.documentType.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, typeLabels)
            form.documentType.setSelection(if (manualRecognition) selectedType?.let { types.indexOf(it) + 1 }?.takeIf { it > 0 } ?: 0 else types.indexOf(selectedType).coerceAtLeast(0))
        }
        form.documentName.setText(existing?.title ?: selectedType?.let(::typeLabel).orEmpty())
        form.documentNumber.setText(existing?.documentNumber ?: recognition?.licenseNumber.orEmpty())
        form.documentComment.setText(existing?.comment.orEmpty())
        var issueDate = existing?.issueDate ?: recognition?.issueDate
        var expiryDate = existing?.expirationDate ?: recognition?.expiryDate
        fun updateDateButtons() {
            form.issueDate.text = issueDate?.format(DATE_FORMAT) ?: getString(R.string.document_select_date)
            form.expiryDate.text = expiryDate?.format(DATE_FORMAT) ?: getString(R.string.document_select_date)
        }
        updateDateButtons()
        applyRecognition = { result ->
            if (result.suggestedType == VehicleDocumentRepository.TYPE_DRIVER_LICENSE && (driverLicenseForm || existing == null)) {
                driverLicenseForm = true
                selectSuggestedScope(VehicleDocumentRepository.TYPE_DRIVER_LICENSE)
                form.documentTypeContainer.isVisible = false
                form.documentNameContainer.isVisible = false
                form.documentCommentContainer.isVisible = false
                form.dateSuggestion.isVisible = false
                result.licenseNumber?.let { form.documentNumber.setText(it) }
                if (issueDate == null) issueDate = result.issueDate
                if (expiryDate == null) expiryDate = result.expiryDate
                updateDateButtons()
            }
        }
        form.issueDate.setOnClickListener { pickDate(issueDate) { issueDate = it; updateDateButtons() } }
        form.expiryDate.setOnClickListener { pickDate(expiryDate) { expiryDate = it; updateDateButtons() } }
        form.clearDates.setOnClickListener { issueDate = null; expiryDate = null; updateDateButtons() }
        recognition?.suggestedDates?.takeUnless { driverLicenseForm }?.let { dates ->
            val suggestedExpiry = dates.getOrNull(1) ?: dates.firstOrNull() ?: return@let
            form.dateSuggestion.isVisible = true
            form.dateSuggestion.text = getString(R.string.document_date_suggestion, suggestedExpiry.format(DATE_FORMAT))
            form.dateSuggestion.setOnClickListener {
                expiryDate = suggestedExpiry
                updateDateButtons()
                form.dateSuggestion.isVisible = false
            }
        }
        if (manualRecognition) form.documentDisclaimer.setText(R.string.document_manual_warning)
        val selectedOffsets = existingReminder?.notifyDaysBefore?.split(',')?.mapNotNull(String::toIntOrNull)
            ?: DEFAULT_REMINDER_OFFSETS
        form.documentReminderEnabled.isChecked = existingReminder?.enabled ?: (existing == null)
        setReminderOffsetChecks(form, selectedOffsets)
        form.documentReminderEnabled.setOnCheckedChangeListener { _, enabled ->
            listOf(form.remind30, form.remind14, form.remind7, form.remind1, form.remind0).forEach { it.isVisible = enabled }
        }
        listOf(form.remind30, form.remind14, form.remind7, form.remind1, form.remind0).forEach { it.isVisible = form.documentReminderEnabled.isChecked }
        form.replaceDocumentFile.text = getString(if (existing == null) R.string.document_choose_file else R.string.document_replace_file)
        form.replaceDocumentFile.setOnClickListener { chooseReplacementSource() }
        var removedPath: String? = null
        form.removeDocumentFile.isVisible = existing?.filePath != null || path != null
        form.cropPhoto.isVisible = form.removeDocumentFile.isVisible && (mime ?: existing?.mimeType)?.startsWith("image/") == true
        form.cropPhoto.setOnClickListener {
            (stagedPath ?: editingDocument?.filePath)?.let { cropAttachment(it, form) }
        }
        form.removeDocumentFile.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext()).setMessage(R.string.document_remove_attachment_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.document_remove_attachment) { _, _ ->
                    discardStaged()
                    removedPath = editingDocument?.filePath
                    form.removeDocumentFile.isVisible = false
                    form.cropPhoto.isVisible = false
                    form.replaceDocumentFile.setText(R.string.document_choose_file)
                }.show()
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (existing == null) R.string.document_add else R.string.document_edit_title)
            .setView(form.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.document_save, null)
            .create()
        editDialog = dialog
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val type = if (driverLicenseForm) VehicleDocumentRepository.TYPE_DRIVER_LICENSE else types.getOrNull(form.documentType.selectedItemPosition - if (manualRecognition) 1 else 0)
                val title = if (driverLicenseForm) getString(R.string.document_type_license) else form.documentName.text?.toString()?.trim().orEmpty()
                val filePath = stagedPath ?: editingDocument?.filePath?.takeUnless { it == removedPath }
                val fileMime = stagedMime ?: editingDocument?.mimeType?.takeIf { filePath != null } ?: "image/*"
                if (type == null || title.isBlank()) {
                    Toast.makeText(requireContext(), R.string.document_form_required, Toast.LENGTH_SHORT).show(); return@setOnClickListener
                }
                if (expiryDate != null && form.documentReminderEnabled.isChecked && !listOf(form.remind30, form.remind14, form.remind7, form.remind1, form.remind0).any { it.isChecked }) {
                    Toast.makeText(requireContext(), R.string.document_choose_reminder_day, Toast.LENGTH_SHORT).show(); return@setOnClickListener
                }
                val owner = type == VehicleDocumentRepository.TYPE_DRIVER_LICENSE
                val carId = if (owner) null else existing?.vehicleId ?: documentsVm.vehicleId.value
                if (!owner && carId == null) {
                    Toast.makeText(requireContext(), R.string.document_no_vehicle, Toast.LENGTH_SHORT).show(); return@setOnClickListener
                }
                val document = VehicleDocumentEntity(
                    id = existing?.id ?: 0,
                    vehicleId = carId,
                    title = title,
                    documentType = type,
                    issueDate = issueDate,
                    expirationDate = expiryDate,
                    documentNumber = form.documentNumber.text?.toString()?.trim()?.takeIf(String::isNotEmpty),
                    filePath = filePath,
                    mimeType = fileMime,
                    comment = if (driverLicenseForm) existing?.comment else form.documentComment.text?.toString()?.trim()?.takeIf(String::isNotEmpty),
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                )
                val offsets = listOf(form.remind30 to 30, form.remind14 to 14, form.remind7 to 7, form.remind1 to 1, form.remind0 to 0)
                    .filter { it.first.isChecked }.joinToString(",") { it.second.toString() }
                val reminder = if (expiryDate != null && form.documentReminderEnabled.isChecked)
                    DocumentReminderEntity(existing?.id ?: 0, offsets, true) else null
                saveDocument(document, stagedPath, reminder, dialog)
            }
        }
        dialog.setOnDismissListener {
            if (!editSaved) discardStaged()
            editDialog = null; editForm = null; editingDocument = null; applyRecognition = null
        }
        dialog.show()
        dialog.window?.let { window ->
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val density = resources.displayMetrics.density
            val width = (resources.displayMetrics.widthPixels - 32 * density).toInt()
            val height = (resources.displayMetrics.heightPixels * 0.78f).toInt()
            window.setLayout(width, height)
        }
    }

    private fun saveDocument(document: VehicleDocumentEntity, staged: String?, reminder: DocumentReminderEntity?, dialog: androidx.appcompat.app.AlertDialog) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                documentsVm.save(document, staged, reminder)
                editSaved = true
                if (Build.VERSION.SDK_INT >= 33 && reminder?.enabled == true && requireContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    notificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                stagedPath = null; stagedMime = null
                dialog.dismiss()
            } catch (_: Throwable) {
                if (staged != null) { stagedPath = null; stagedMime = null }
                showError()
            }
        }
    }

    private fun chooseReplacementSource() {
        MaterialAlertDialogBuilder(requireContext()).setItems(
            arrayOf(getString(R.string.document_camera), getString(R.string.document_pick_image), getString(R.string.document_pick_pdf)),
        ) { _, which -> when (which) {
            0 -> takePhoto()
            1 -> photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            2 -> pdfPicker.launch(arrayOf("application/pdf"))
        } }.show()
    }

    private fun openDocument(document: VehicleDocumentEntity) {
        if (document.filePath == null) {
            MaterialAlertDialogBuilder(requireContext()).setTitle(document.title)
                .setMessage(listOfNotNull(document.expirationDate?.displayDate(), document.comment).joinToString("\n")
                    .ifBlank { getString(R.string.document_status_no_file) })
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val file = documentsVm.file(document) ?: error("missing")
                if (document.mimeType == "application/pdf") {
                    showPdfPreview(file, document.title)
                    return@launch
                }
                val uri = FileProvider.getUriForFile(requireContext(), "${requireContext().packageName}.documents", file)
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, document.mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(intent, document.title))
            } catch (_: Throwable) { showError() }
        }
    }

    private fun showPdfPreview(file: File, title: String) {
        val density = resources.displayMetrics.density
        val content = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), 0) }
        val preview = ImageView(requireContext()).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = title }
        val pageLabel = TextView(requireContext()).apply { gravity = android.view.Gravity.CENTER; textSize = 13f }
        val controls = LinearLayout(requireContext()).apply { gravity = android.view.Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        val previous = com.google.android.material.button.MaterialButton(requireContext()).apply { text = "‹"; contentDescription = getString(R.string.document_previous_page) }
        val next = com.google.android.material.button.MaterialButton(requireContext()).apply { text = "›"; contentDescription = getString(R.string.document_next_page) }
        controls.addView(previous); controls.addView(pageLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)); controls.addView(next)
        content.addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (440 * density).toInt()))
        content.addView(controls)
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle(title).setView(content).setPositiveButton(R.string.close, null).create()
        var pageIndex = 0
        var pageCount = 0
        var renderJob: kotlinx.coroutines.Job? = null
        fun renderPage() {
            renderJob?.cancel()
            renderJob = viewLifecycleOwner.lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                        PdfRenderer(descriptor).use { renderer ->
                            pageCount = renderer.pageCount
                            renderer.openPage(pageIndex).use { page ->
                                val scale = minOf(1f, 1400f / maxOf(page.width, page.height))
                                val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                bitmap
                            }
                        }
                    }
                }
                (preview.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.recycle()
                preview.setImageBitmap(result)
                pageLabel.text = getString(R.string.document_page_count, pageIndex + 1, pageCount)
                previous.isEnabled = pageIndex > 0
                next.isEnabled = pageIndex + 1 < pageCount
            }
        }
        previous.setOnClickListener { if (pageIndex > 0) { pageIndex--; renderPage() } }
        next.setOnClickListener { if (pageIndex + 1 < pageCount) { pageIndex++; renderPage() } }
        dialog.setOnDismissListener { renderJob?.cancel(); (preview.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.recycle() }
        dialog.show()
        renderPage()
    }

    private fun confirmDelete(document: VehicleDocumentEntity) {
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.delete)
            .setMessage(R.string.document_delete_confirm)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> viewLifecycleOwner.lifecycleScope.launch {
                runCatching { documentsVm.delete(document) }.onFailure { showError() }
            } }.show()
    }

    private fun pickDate(current: LocalDate?, result: (LocalDate) -> Unit) {
        val date = current ?: LocalDate.now()
        DatePickerDialog(requireContext(), { _, year, month, day -> result(LocalDate.of(year, month + 1, day)) }, date.year, date.monthValue - 1, date.dayOfMonth).show()
    }

    private fun setTypeSelection(form: DialogDocumentFormBinding, type: String?, owner: Boolean) {
        val types = typeOptions(owner)
        val index = types.indexOf(type)
        if (form.documentTypeContainer.isVisible && form.documentType.adapter != null) form.documentType.setSelection(index.coerceAtLeast(0))
    }

    private fun selectSuggestedScope(type: String) {
        val shouldBeOwner = type == VehicleDocumentRepository.TYPE_DRIVER_LICENSE
        if (ownerScope != shouldBeOwner) {
            ownerScope = shouldBeOwner
            binding.documentScopeToggle.check(if (ownerScope) R.id.ownerScope else R.id.vehicleScope)
        }
    }

    private fun setReminderOffsetChecks(form: DialogDocumentFormBinding, selected: List<Int>) {
        form.remind30.isChecked = 30 in selected; form.remind14.isChecked = 14 in selected
        form.remind7.isChecked = 7 in selected; form.remind1.isChecked = 1 in selected; form.remind0.isChecked = 0 in selected
    }

    private fun typeOptions(owner: Boolean) = if (owner) listOf(VehicleDocumentRepository.TYPE_DRIVER_LICENSE) else listOf(
        "STS", "PTS", "EPTS", "OSAGO", "CASCO", "DIAGNOSTIC_CARD", "PURCHASE_AGREEMENT", "OTHER",
    )

    private fun typeLabel(type: String): String = getString(when (type) {
        "STS" -> R.string.document_type_sts
        "PTS" -> R.string.document_type_pts
        "EPTS" -> R.string.document_type_epts
        "OSAGO" -> R.string.document_type_osago
        "CASCO" -> R.string.document_type_casco
        "DIAGNOSTIC_CARD" -> R.string.document_type_diagnostic
        "PURCHASE_AGREEMENT" -> R.string.document_type_purchase
        VehicleDocumentRepository.TYPE_DRIVER_LICENSE -> R.string.document_type_license
        else -> R.string.document_type_other
    })

    private suspend fun decodeThumbnail(file: File) = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (bounds.outWidth / (sample * 2) > 160 || bounds.outHeight / (sample * 2) > 220) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    private fun discardStaged() {
        val path = stagedPath ?: return
        stagedPath = null; stagedMime = null
        viewLifecycleOwner.lifecycleScope.launch { runCatching { documentsVm.discard(path) } }
    }

    private fun showError() = Toast.makeText(requireContext(), R.string.document_generic_error, Toast.LENGTH_LONG).show()

    override fun onDestroyView() {
        cropDialog?.dismiss()
        super.onDestroyView()
        _binding = null
    }

    private companion object {
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("ru-RU"))
        val DEFAULT_REMINDER_OFFSETS = listOf(30, 14, 7, 1, 0)
    }
}
