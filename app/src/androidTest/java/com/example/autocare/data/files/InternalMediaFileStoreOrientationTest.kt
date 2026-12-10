package com.example.autocare.data.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InternalMediaFileStoreOrientationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun copiesNormalImageWithoutReencoding() = runBlocking {
        val bytes = imageBytes()
        val store = InternalMediaFileStore(context)
        val path = store.copyImageFrom(ByteArrayInputStream(bytes), "orientation-test", "jpg")
        try {
            val copied = File(context.filesDir, path)
            assertEquals(bytes.toList(), copied.readBytes().toList())
            assertEquals(ExifInterface.ORIENTATION_NORMAL, ExifInterface(copied).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
            ))
        } finally {
            store.delete(path)
        }
    }

    @Test
    fun physicallyAppliesAllExifRotationsAndMirrorsAndResetsOrientation() = runBlocking {
        val store = InternalMediaFileStore(context)
        val orientations = listOf(
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
            ExifInterface.ORIENTATION_ROTATE_180,
            ExifInterface.ORIENTATION_FLIP_VERTICAL,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_TRANSVERSE,
            ExifInterface.ORIENTATION_ROTATE_270,
        )
        orientations.forEach { orientation ->
            val source = File(context.cacheDir, "orientation-$orientation.jpg")
            source.writeBytes(imageBytes())
            ExifInterface(source).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
            try {
                val originalOrientation = ExifInterface(source).getAttributeInt(ExifInterface.TAG_ORIENTATION, -1)
                val path = store.copyImageFrom(source.inputStream(), "orientation-test", "jpg")
                try {
                    val output = File(context.filesDir, path)
                    assertEquals("EXIF orientation $orientation", ExifInterface.ORIENTATION_NORMAL,
                        ExifInterface(output).getAttributeInt(ExifInterface.TAG_ORIENTATION, -1))
                    val decoded = BitmapFactory.decodeFile(output.absolutePath)
                    val swapsDimensions = orientation in setOf(
                        ExifInterface.ORIENTATION_TRANSPOSE,
                        ExifInterface.ORIENTATION_ROTATE_90,
                        ExifInterface.ORIENTATION_TRANSVERSE,
                        ExifInterface.ORIENTATION_ROTATE_270,
                    )
                    assertEquals(if (swapsDimensions) 30 else 40, decoded.width)
                    assertEquals(if (swapsDimensions) 40 else 30, decoded.height)
                    val expectedCorners = when (orientation) {
                        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> listOf("green", "red", "yellow", "blue")
                        ExifInterface.ORIENTATION_ROTATE_180 -> listOf("yellow", "blue", "green", "red")
                        ExifInterface.ORIENTATION_FLIP_VERTICAL -> listOf("blue", "yellow", "red", "green")
                        ExifInterface.ORIENTATION_TRANSPOSE -> listOf("red", "blue", "green", "yellow")
                        ExifInterface.ORIENTATION_ROTATE_90 -> listOf("blue", "red", "yellow", "green")
                        ExifInterface.ORIENTATION_TRANSVERSE -> listOf("yellow", "green", "blue", "red")
                        else -> listOf("green", "yellow", "red", "blue")
                    }
                    val samplePoints = listOf(
                        decoded.width / 4 to decoded.height / 4,
                        decoded.width * 3 / 4 to decoded.height / 4,
                        decoded.width / 4 to decoded.height * 3 / 4,
                        decoded.width * 3 / 4 to decoded.height * 3 / 4,
                    )
                    samplePoints.zip(expectedCorners).forEach { (point, expected) ->
                        assertEquals("orientation $orientation at $point", expected, colorName(decoded.getPixel(point.first, point.second)))
                    }
                    decoded.recycle()

                    // Re-importing an already normalized image must not rotate it a second time.
                    val secondPath = store.copyImageFrom(output.inputStream(), "orientation-test", "jpg")
                    try {
                        val reopened = BitmapFactory.decodeFile(File(context.filesDir, secondPath).absolutePath)
                        assertEquals(decodedWidth(swapsDimensions), reopened.width)
                        assertEquals(decodedHeight(swapsDimensions), reopened.height)
                        reopened.recycle()
                    } finally {
                        store.delete(secondPath)
                    }
                } finally {
                    store.delete(path)
                }
                assertEquals("Source EXIF must remain untouched", originalOrientation,
                    ExifInterface(source).getAttributeInt(ExifInterface.TAG_ORIENTATION, -1))
            } finally {
                source.delete()
            }
        }
    }

    private fun decodedWidth(swapped: Boolean) = if (swapped) 30 else 40
    private fun decodedHeight(swapped: Boolean) = if (swapped) 40 else 30

    private fun colorName(color: Int): String {
        val red = android.graphics.Color.red(color)
        val green = android.graphics.Color.green(color)
        val blue = android.graphics.Color.blue(color)
        return when {
            red > 150 && green > 150 && blue < 100 -> "yellow"
            red >= green && red >= blue -> "red"
            green >= red && green >= blue -> "green"
            else -> "blue"
        }
    }

    private fun imageBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888)
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            val color = when {
                x < 20 && y < 15 -> android.graphics.Color.RED
                x >= 20 && y < 15 -> android.graphics.Color.GREEN
                x < 20 -> android.graphics.Color.BLUE
                else -> android.graphics.Color.YELLOW
            }
            bitmap.setPixel(x, y, color)
        }
        return ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, output)
            bitmap.recycle()
            output.toByteArray()
        }
    }
}
