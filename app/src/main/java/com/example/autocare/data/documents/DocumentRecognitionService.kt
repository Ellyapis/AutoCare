package com.example.autocare.data.documents

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class RecognitionConfidence { HIGH, MEDIUM, LOW }

data class DocumentRecognitionResult(
    val suggestedType: String?,
    val confidence: RecognitionConfidence,
    val suggestedDates: List<LocalDate> = emptyList(),
    val issueDate: LocalDate? = null,
    val expiryDate: LocalDate? = null,
    val licenseNumber: String? = null,
)

/** Offline OCR. OCR text is transient and is never stored or logged. */
class DocumentRecognitionService(context: Context) {
    private val appContext = context.applicationContext
    private val tess = TessBaseAPI()
    private val mutex = Mutex()
    private var initialized = false

    suspend fun recognize(file: File, mimeType: String): DocumentRecognitionResult = withContext(Dispatchers.IO) {
        if (!file.isFile || file.length() !in 1..MAX_FILE_BYTES) {
            throw RecognitionFailure(RecognitionFailure.Reason.INVALID_FILE)
        }
        Log.i(TAG, "recognition_start mime=${if (mimeType == MIME_PDF) "pdf" else "image"} bytes=${file.length()}")
        mutex.withLock {
            timed("initialization") { ensureInitialized() }
            val text = timed("recognition") {
                if (mimeType == MIME_PDF) recognizePdf(file) else recognizeImage(file)
            }
            val result = timed("result_processing") { classify(text) }
            Log.i(TAG, "recognition_complete has_text=${text.isNotBlank()} suggested=${result.suggestedType != null} date_count=${result.suggestedDates.size}")
            result
        }
    }

    private inline fun <T> timed(stage: String, block: () -> T): T {
        val startedAt = System.nanoTime()
        return try {
            block().also { Log.i(TAG, "stage=$stage status=ok duration_ms=${(System.nanoTime() - startedAt) / 1_000_000}") }
        } catch (failure: Throwable) {
            val code = (failure as? RecognitionFailure)?.reason?.name ?: "PROCESSING_ERROR"
            Log.w(TAG, "stage=$stage status=error code=$code duration_ms=${(System.nanoTime() - startedAt) / 1_000_000}")
            if (failure is RecognitionFailure) throw failure
            throw RecognitionFailure(RecognitionFailure.Reason.PROCESSING_ERROR, failure)
        }
    }

    private fun ensureInitialized() {
        if (initialized) return
        val root = File(appContext.filesDir, "ocr")
        val data = File(root, "tessdata")
        if (!(data.mkdirs() || data.isDirectory)) throw RecognitionFailure(RecognitionFailure.Reason.MODEL_STORAGE)
        val model = File(data, "rus.traineddata")
        if (!model.isFile || model.length() < MIN_MODEL_BYTES) {
            try {
                appContext.assets.open("tessdata/rus.traineddata").use { input -> model.outputStream().use(input::copyTo) }
            } catch (failure: Throwable) {
                throw RecognitionFailure(RecognitionFailure.Reason.MODEL_MISSING, failure)
            }
        }
        Log.i(TAG, "model_loaded language=rus bytes=${model.length()}")
        if (!tess.init(root.absolutePath, "rus", TessBaseAPI.OEM_LSTM_ONLY)) {
            throw RecognitionFailure(RecognitionFailure.Reason.TESSERACT_INIT)
        }
        tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
        initialized = true
    }

    private fun recognizeImage(file: File): String {
        val decoded = BitmapFactory.decodeFile(file.absolutePath)
            ?: throw RecognitionFailure(RecognitionFailure.Reason.IMAGE_DECODE)
        Log.i(TAG, "image_decoded width=${decoded.width} height=${decoded.height}")
        val oriented = try { normalizeOrientation(file, decoded) } catch (failure: Throwable) {
            if (failure is RecognitionFailure) throw failure
            decoded.recycle()
            throw RecognitionFailure(RecognitionFailure.Reason.IMAGE_PREPARATION, failure)
        }
        val bitmap = scaled(oriented)
        if (bitmap !== oriented) oriented.recycle()
        Log.i(TAG, "image_prepared width=${bitmap.width} height=${bitmap.height}")
        return try {
            val first = recognizeBitmap(bitmap)
            val result = classify(first)
            if (result.suggestedType == null || (result.suggestedType == "DRIVER_LICENSE" &&
                    (result.issueDate == null || result.expiryDate == null || result.licenseNumber == null))) {
                tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                first + "\n" + recognizeBitmap(bitmap)
            } else first
        } finally {
            tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            bitmap.recycle()
        }
    }

    private fun normalizeOrientation(file: File, source: Bitmap): Bitmap {
        val orientation = ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
        val matrix = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            }
        }
        if (orientation !in 2..8) return source
        val result = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (result !== source) source.recycle()
        Log.i(TAG, "image_orientation_normalized orientation=$orientation")
        return result
    }

    private fun recognizePdf(file: File): String {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                return buildString {
                    repeat(minOf(renderer.pageCount, MAX_PDF_PAGES)) { index ->
                        renderer.openPage(index).use { page ->
                            val scale = minOf(1f, MAX_RENDER_EDGE.toFloat() / maxOf(page.width, page.height))
                            val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                            try {
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                append(recognizeBitmap(bitmap)).append('\n')
                            } finally { bitmap.recycle() }
                        }
                    }
                }
            }
        }
    }

    private fun recognizeBitmap(bitmap: Bitmap): String {
        return try {
            tess.setImage(bitmap)
            tess.utF8Text.orEmpty()
        } catch (failure: Throwable) {
            throw RecognitionFailure(RecognitionFailure.Reason.OCR_EXECUTION, failure)
        } finally { tess.clear() }
    }

    private fun scaled(source: Bitmap): Bitmap {
        val edge = maxOf(source.width, source.height)
        if (edge <= MAX_RENDER_EDGE) return source
        val scale = MAX_RENDER_EDGE.toFloat() / edge
        return Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true)
    }

    fun close() = tess.recycle()

    companion object {
        const val MIME_PDF = "application/pdf"
        const val MAX_FILE_BYTES = 20L * 1024 * 1024
        const val MAX_PDF_PAGES = 3
        private const val MAX_RENDER_EDGE = 2200
        private const val MIN_MODEL_BYTES = 1_000_000L
        private const val TAG = "AutoCareOCR"

        private fun licenseResult(text: String): DocumentRecognitionResult? {
            fun fieldDate(label: String): LocalDate? {
                val pattern = Regex("""(?<![\p{L}\d])(?:$label)[\s.:№-]*(\d{2})[./-](\d{2})[./-](\d{4})(?!\d)""")
                val parts = pattern.find(text)?.groupValues ?: return null
                return runCatching { LocalDate.of(parts[3].toInt(), parts[2].toInt(), parts[1].toInt()) }.getOrNull()
            }
            val issue = fieldDate("""4\s*[аa]|дата\s+выдачи""")
            val expiry = fieldDate("""4\s*[bбв]|действительно\s+до""")
            val number = Regex("""(?<![\d\p{L}])5[.)\s:]+(\d{2}[ -]*\d{2}[ -]*\d{6})(?!\d)""")
                .find(text)?.groupValues?.get(1)?.filter(Char::isDigit)
            val title = Regex("""водительск\p{L}*\s+удостоверени\p{L}*|удостоверение\s+водителя|driving\s+licen[cs]e|permis\s+de\s+conduire""").containsMatchIn(text)
            val issuer = Regex("""гибдд|мвд""").containsMatchIn(text)
            if (!title && !(issue != null && expiry != null && (number != null || issuer))) return null
            val detailed = issue != null || expiry != null || number != null || issuer ||
                Regex("""категори|дата\s+выдачи|российская\s+федерация""").containsMatchIn(text)
            return DocumentRecognitionResult("DRIVER_LICENSE",
                if (detailed) RecognitionConfidence.HIGH else RecognitionConfidence.MEDIUM,
                listOfNotNull(issue, expiry), issue, expiry, number)
        }

        fun classify(text: String): DocumentRecognitionResult {
            val normalized = text.lowercase().replace("\u0451", "\u0435").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            if (normalized.isBlank()) return DocumentRecognitionResult(null, RecognitionConfidence.LOW)
            val dates = Regex("(?<!\\d)(\\d{2})[./-](\\d{2})[./-](\\d{4})(?!\\d)")
                .findAll(text).mapNotNull { m -> runCatching { LocalDate.of(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull() }
                .distinct().take(5).toList()
            licenseResult(text.lowercase())?.let { return it }
            val rules = listOf(
                "REGISTRATION_CERTIFICATE" to listOf("\u0441\u0432\u0438\u0434\u0435\u0442\u0435\u043b\u044c\u0441\u0442\u0432\u043e \u043e \u0440\u0435\u0433\u0438\u0441\u0442\u0440\u0430\u0446\u0438\u0438", "\u0440\u0435\u0433\u0438\u0441\u0442\u0440\u0430\u0446\u0438\u043e\u043d\u043d\u044b\u0439 \u0437\u043d\u0430\u043a", "\u0442\u0440\u0430\u043d\u0441\u043f\u043e\u0440\u0442\u043d\u043e\u0433\u043e \u0441\u0440\u0435\u0434\u0441\u0442\u0432\u0430"),
                "VEHICLE_PASSPORT" to listOf("\u043f\u0430\u0441\u043f\u043e\u0440\u0442 \u0442\u0440\u0430\u043d\u0441\u043f\u043e\u0440\u0442\u043d\u043e\u0433\u043e \u0441\u0440\u0435\u0434\u0441\u0442\u0432\u0430", "\u043f\u0430\u0441\u043f\u043e\u0440\u0442 \u0442\u0441", "\u0438\u0434\u0435\u043d\u0442\u0438\u0444\u0438\u043a\u0430\u0446\u0438\u043e\u043d\u043d\u044b\u0439 \u043d\u043e\u043c\u0435\u0440"),
                "ELECTRONIC_VEHICLE_PASSPORT" to listOf("\u044d\u043b\u0435\u043a\u0442\u0440\u043e\u043d\u043d\u044b\u0439 \u043f\u0430\u0441\u043f\u043e\u0440\u0442 \u0442\u0440\u0430\u043d\u0441\u043f\u043e\u0440\u0442\u043d\u043e\u0433\u043e \u0441\u0440\u0435\u0434\u0441\u0442\u0432\u0430", "\u044d\u043b\u0435\u043a\u0442\u0440\u043e\u043d\u043d\u044b\u0439 \u043f\u0430\u0441\u043f\u043e\u0440\u0442", "\u044d\u043f\u0442\u0441"),
                "OSAGO" to listOf("\u043e\u0441\u0430\u0433\u043e", "\u043e\u0431\u044f\u0437\u0430\u0442\u0435\u043b\u044c\u043d\u043e\u0433\u043e \u0441\u0442\u0440\u0430\u0445\u043e\u0432\u0430\u043d\u0438\u044f", "\u0430\u0432\u0442\u043e\u0433\u0440\u0430\u0436\u0434\u0430\u043d\u0441\u043a\u043e\u0439 \u043e\u0442\u0432\u0435\u0442\u0441\u0442\u0432\u0435\u043d\u043d\u043e\u0441\u0442\u0438", "\u0441\u0442\u0440\u0430\u0445\u043e\u0432\u0430\u0442\u0435\u043b\u044c", "\u0441\u0442\u0440\u0430\u0445\u043e\u0432\u043e\u0439 \u043f\u043e\u043b\u0438\u0441"),
                "CASCO" to listOf("\u043a\u0430\u0441\u043a\u043e", "\u0441\u0442\u0440\u0430\u0445\u043e\u0432\u0430\u043d\u0438\u0435 \u0430\u0432\u0442\u043e\u043c\u043e\u0431\u0438\u043b\u044f", "\u0441\u0442\u0440\u0430\u0445\u043e\u0432\u0430\u044f \u043f\u0440\u0435\u043c\u0438\u044f", "\u0441\u0442\u0440\u0430\u0445\u043e\u0432\u0430\u0442\u0435\u043b\u044c", "\u0441\u0442\u0440\u0430\u0445\u043e\u0432\u043e\u0439 \u043f\u043e\u043b\u0438\u0441"),
                "DIAGNOSTIC_CARD" to listOf("\u0434\u0438\u0430\u0433\u043d\u043e\u0441\u0442\u0438\u0447\u0435\u0441\u043a\u0430\u044f \u043a\u0430\u0440\u0442\u0430", "\u0442\u0435\u0445\u043d\u0438\u0447\u0435\u0441\u043a\u043e\u0433\u043e \u043e\u0441\u043c\u043e\u0442\u0440\u0430", "\u043e\u043f\u0435\u0440\u0430\u0442\u043e\u0440 \u0442\u0435\u0445\u043d\u0438\u0447\u0435\u0441\u043a\u043e\u0433\u043e \u043e\u0441\u043c\u043e\u0442\u0440\u0430", "\u043d\u043e\u043c\u0435\u0440 \u043a\u0430\u0440\u0442\u044b"),
                "PURCHASE_AGREEMENT" to listOf("\u0434\u043e\u0433\u043e\u0432\u043e\u0440 \u043a\u0443\u043f\u043b\u0438 \u043f\u0440\u043e\u0434\u0430\u0436\u0438", "\u0434\u043e\u0433\u043e\u0432\u043e\u0440 \u043a\u0443\u043f\u043b\u0438-\u043f\u0440\u043e\u0434\u0430\u0436\u0438", "\u043f\u0440\u043e\u0434\u0430\u0432\u0435\u0446", "\u043f\u043e\u043a\u0443\u043f\u0430\u0442\u0435\u043b\u044c", "\u043f\u0435\u0440\u0435\u0434\u0430\u0447\u0438 \u0442\u0440\u0430\u043d\u0441\u043f\u043e\u0440\u0442\u043d\u043e\u0433\u043e \u0441\u0440\u0435\u0434\u0441\u0442\u0432\u0430"),
            )
            val scored = rules.map { (type, clues) -> type to clues.count(normalized::contains) }.sortedByDescending { it.second }
            val best = scored.firstOrNull() ?: return DocumentRecognitionResult(null, RecognitionConfidence.LOW, dates)
            val second = scored.getOrNull(1)?.second ?: 0
            val confidence = when {
                best.second >= 3 && best.second - second >= 2 -> RecognitionConfidence.HIGH
                best.second >= 2 && best.second > second -> RecognitionConfidence.MEDIUM
                else -> RecognitionConfidence.LOW
            }
            return DocumentRecognitionResult(best.first.takeIf { confidence != RecognitionConfidence.LOW }, confidence, dates)
        }
    }
}

class RecognitionFailure(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason { INVALID_FILE, MODEL_STORAGE, MODEL_MISSING, TESSERACT_INIT, IMAGE_DECODE, IMAGE_PREPARATION, OCR_EXECUTION, PROCESSING_ERROR }
}
