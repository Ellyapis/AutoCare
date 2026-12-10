package com.example.autocare

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.autocare.data.documents.DocumentRecognitionService
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentOcrInstrumentedTest {
    @Test
    fun recognizesSyntheticRussianLicenseTextAndSuggestsDates() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val image = Bitmap.createBitmap(1600, 900, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image).apply { drawColor(Color.WHITE) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 76f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        }
        canvas.drawText("РОССИЙСКАЯ ФЕДЕРАЦИЯ", 80f, 160f, paint)
        canvas.drawText("ВОДИТЕЛЬСКОЕ УДОСТОВЕРЕНИЕ", 80f, 290f, paint)
        canvas.drawText("Дата выдачи 12.03.2020", 80f, 450f, paint)
        canvas.drawText("Действительно до 12.03.2030", 80f, 600f, paint)
        val file = File(context.cacheDir, "synthetic_russian_license.png")
        try {
            FileOutputStream(file).use { output -> assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output)) }
            val service = DocumentRecognitionService(context)
            try {
                val result = service.recognize(file, "image/png")
                assertEquals("DRIVER_LICENSE", result.suggestedType)
                assertTrue(result.suggestedDates.map { it.toString() }.containsAll(listOf("2020-03-12", "2030-03-12")))
            } finally {
                service.close()
            }
        } finally {
            image.recycle()
            file.delete()
        }
    }
}
