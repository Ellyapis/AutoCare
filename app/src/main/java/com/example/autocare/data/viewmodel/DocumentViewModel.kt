package com.example.autocare.data.viewmodel

import android.app.Application
import android.net.Uri
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.autocare.SelectedVehicleRepository
import com.example.autocare.data.documents.DocumentRecognitionResult
import com.example.autocare.data.documents.DocumentRecognitionService
import com.example.autocare.data.files.InternalMediaFileStore
import com.example.autocare.data.local.AutoCareDatabaseProvider
import com.example.autocare.data.local.entity.DocumentReminderEntity
import com.example.autocare.data.local.entity.VehicleDocumentEntity
import com.example.autocare.data.repository.VehicleDocumentRepository
import com.example.autocare.data.repository.ReminderRepository
import com.example.autocare.data.work.DocumentExpirationWorker
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

@OptIn(ExperimentalCoroutinesApi::class)
class DocumentViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AutoCareDatabaseProvider.get(application)
    private val store = InternalMediaFileStore(application)
    private val selection = SelectedVehicleRepository(application, database.vehicleDao())
    private val repository = VehicleDocumentRepository(database, store)
    private val reminderRepository = ReminderRepository(database)
    private val recognition = DocumentRecognitionService(application)
    private val resolver = application.contentResolver

    val vehicleId: StateFlow<Long?> = selection.selectedVehicleId.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val vehicleDocuments: StateFlow<List<VehicleDocumentEntity>> = vehicleId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else repository.observeForVehicle(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val ownerDocuments: StateFlow<List<VehicleDocumentEntity>> = repository.observeOwnerDocuments()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val reminders: StateFlow<List<DocumentReminderEntity>> = reminderRepository.observeDocumentReminders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun importFile(uri: Uri): Pair<String, String> = withContext(Dispatchers.IO) {
        val mime = resolver.getType(uri)?.lowercase()?.substringBefore(';')
            ?: throw IllegalArgumentException("Не удалось определить формат файла")
        require(mime == DocumentRecognitionService.MIME_PDF || mime in SUPPORTED_IMAGE_MIMES) { "Поддерживаются изображения и PDF" }
        val input = requireNotNull(resolver.openInputStream(uri)) { "Не удалось прочитать файл" }
        val extension = when (mime) {
            "application/pdf" -> "pdf"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic" -> "heic"
            "image/heif" -> "heif"
            else -> error("Unsupported image format")
        }
        val stored = store.copyDocumentFrom(input, "documents", extension, DocumentRecognitionService.MAX_FILE_BYTES)
        try {
            validateFile(safeFile(stored), mime)
            stored to mime
        } catch (failure: Throwable) {
            store.delete(stored)
            throw failure
        }
    }

    suspend fun cropPreview(path: String): android.graphics.Bitmap = withContext(Dispatchers.IO) {
        val file = safeFile(path)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / sample > 3000) sample *= 2
        requireNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }))
    }

    suspend fun replacePhoto(document: VehicleDocumentEntity, croppedPath: String) =
        repository.replacePhoto(document.id, document.filePath, croppedPath)

    suspend fun cropImage(photo: android.graphics.Bitmap, corners: FloatArray): String = withContext(Dispatchers.IO) {
        fun side(a: Int, b: Int) = kotlin.math.hypot(corners[a]-corners[b], corners[a+1]-corners[b+1])
        val width = maxOf(side(0, 2), side(4, 6)).toInt().coerceIn(1, 3000)
        val height = maxOf(side(2, 4), side(6, 0)).toInt().coerceIn(1, 3000)
        val right = width.toFloat()
        val bottom = height.toFloat()
        val destination = floatArrayOf(0f, 0f, right, 0f, right, bottom, 0f, bottom)
        val transform = android.graphics.Matrix()
        check(transform.setPolyToPoly(corners, 0, destination, 0, 4))
        val output = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
        val temporary = File.createTempFile("crop_", ".jpg", getApplication<Application>().cacheDir)
        try {
            android.graphics.Canvas(output).drawBitmap(photo, transform, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            temporary.outputStream().use { check(output.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it)) }
            store.copyDocumentFrom(temporary.inputStream(), "documents", "jpg", DocumentRecognitionService.MAX_FILE_BYTES)
        } finally {
            output.recycle()
            temporary.delete()
        }
    }

    suspend fun recognize(path: String, mime: String, knownLicense: Boolean = false): DocumentRecognitionResult = withContext(Dispatchers.IO) {
        recognition.recognize(safeFile(path), mime, knownLicense)
    }

    suspend fun getReminder(documentId: Long) = reminderRepository.getDocumentReminder(documentId)

    suspend fun get(documentId: Long): VehicleDocumentEntity? = repository.get(documentId)

    suspend fun save(document: VehicleDocumentEntity, stagedFile: String?, reminder: DocumentReminderEntity?) {
        val paths = listOfNotNull(stagedFile)
        if (document.id == 0L) repository.add(document.copy(filePath = stagedFile ?: document.filePath), paths, reminder)
        else repository.update(document.copy(filePath = stagedFile ?: document.filePath), paths, reminder)
        DocumentExpirationWorker.schedule(getApplication())
        DocumentExpirationWorker.checkNow(getApplication())
    }

    suspend fun delete(document: VehicleDocumentEntity) {
        repository.delete(document.vehicleId, document.id)
        DocumentExpirationWorker.schedule(getApplication())
        DocumentExpirationWorker.checkNow(getApplication())
    }

    suspend fun file(document: VehicleDocumentEntity): File? = withContext(Dispatchers.IO) {
        document.filePath?.let(::safeFile)?.takeIf(File::isFile)
    }

    suspend fun discard(path: String) = store.delete(path)

    private fun safeFile(path: String): File {
        require(path.startsWith("media/documents/")) { "Invalid document path" }
        val root = getApplication<Application>().filesDir.canonicalFile
        val media = File(root, "media/documents").canonicalFile
        val candidate = File(root, path).canonicalFile
        require(candidate.path.startsWith(media.path + File.separator)) { "Invalid document path" }
        return candidate
    }

    private fun validateFile(file: File, mime: String) {
        if (mime == DocumentRecognitionService.MIME_PDF) {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer -> require(renderer.pageCount > 0) { "PDF has no pages" } }
            }
        } else {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            require(options.outWidth > 0 && options.outHeight > 0 && options.outWidth.toLong() * options.outHeight <= MAX_IMAGE_PIXELS) {
                "Invalid or oversized image"
            }
        }
    }

    private companion object {
        const val MAX_IMAGE_PIXELS = 40_000_000L
        val SUPPORTED_IMAGE_MIMES = setOf("image/jpeg", "image/jpg", "image/png", "image/webp", "image/heic", "image/heif")
    }

    override fun onCleared() {
        recognition.close()
        super.onCleared()
    }
}
