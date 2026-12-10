package com.example.autocare.data.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Copies picked content into app-private storage and returns a stable relative path. */
interface MediaFileStore {
    suspend fun copyFrom(input: InputStream, directory: String, extension: String): String
    suspend fun delete(relativePath: String)
}

class InternalMediaFileStore(context: Context) : MediaFileStore {
    private val filesRoot = context.applicationContext.filesDir.canonicalFile
    private val mediaRoot = File(filesRoot, MEDIA_DIRECTORY).canonicalFile

    override suspend fun copyFrom(input: InputStream, directory: String, extension: String): String =
        copyIntoStorage(input, directory, extension, normalizeOrientation = false)

    /** Copies a picked photo and physically applies its EXIF orientation when needed. */
    suspend fun copyImageFrom(input: InputStream, directory: String, extension: String): String =
        copyIntoStorage(input, directory, extension, normalizeOrientation = true)

    suspend fun copyDocumentFrom(input: InputStream, directory: String, extension: String, maxBytes: Long): String {
        require(maxBytes > 0)
        return copyIntoStorage(input, directory, extension, normalizeOrientation = extension.lowercase() in IMAGE_EXTENSIONS, maxBytes = maxBytes)
    }

    private suspend fun copyIntoStorage(
        input: InputStream,
        directory: String,
        extension: String,
        normalizeOrientation: Boolean,
        maxBytes: Long? = null,
    ): String =
        withContext(Dispatchers.IO) {
            require(directory.matches(Regex("[a-zA-Z0-9_-]+"))) { "Invalid media directory" }
            val safeExtension = extension.removePrefix(".").takeIf { it.matches(Regex("[a-zA-Z0-9]{1,10}")) }
                ?: "bin"
            val targetDirectory = File(mediaRoot, directory).canonicalFile
            require(targetDirectory.path.startsWith(mediaRoot.path + File.separator)) {
                "Media directory escapes app storage"
            }
            check(targetDirectory.mkdirs() || targetDirectory.isDirectory) {
                "Could not create app media directory"
            }

            var destinationExtension = safeExtension
            val fileName = "${UUID.randomUUID()}.$safeExtension"
            val destination = File(targetDirectory, fileName)
            val temporary = File(targetDirectory, "$fileName.part")
            val orientedTemporary = File(targetDirectory, "$fileName.oriented.part")
            var completedDestination: File? = null
            try {
                input.use { source -> FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var copied = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        copied += read
                        require(maxBytes == null || copied <= maxBytes) { "File exceeds the allowed size" }
                        output.write(buffer, 0, read)
                    }
                } }
                val orientation = if (normalizeOrientation) {
                    ExifInterface(temporary.absolutePath).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                } else ExifInterface.ORIENTATION_NORMAL

                if (normalizeOrientation && orientation != ExifInterface.ORIENTATION_NORMAL &&
                    orientation != ExifInterface.ORIENTATION_UNDEFINED
                ) {
                    val bitmap = BitmapFactory.decodeFile(temporary.absolutePath)
                        ?: error("Could not decode oriented image")
                    try {
                        val matrix = orientationMatrix(orientation)
                        val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                        try {
                            val format = compressionFormat(safeExtension)
                            if (safeExtension !in setOf("jpg", "jpeg", "png", "webp")) destinationExtension = "jpg"
                            FileOutputStream(orientedTemporary).use { output ->
                                check(oriented.compress(format, 100, output)) { "Could not encode oriented image" }
                            }
                            ExifInterface(orientedTemporary.absolutePath).apply {
                                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                                saveAttributes()
                            }
                        } finally {
                            if (oriented !== bitmap) oriented.recycle()
                        }
                    } finally {
                        bitmap.recycle()
                    }
                    val finalDestination = if (destinationExtension == safeExtension) destination
                    else File(targetDirectory, "${UUID.randomUUID()}.$destinationExtension")
                    check(orientedTemporary.renameTo(finalDestination)) { "Could not finalize oriented image" }
                    completedDestination = finalDestination
                    check(temporary.delete()) { "Could not remove un-oriented staged image" }
                    finalDestination.relativeTo(filesRoot).path.replace(File.separatorChar, '/')
                } else {
                    check(temporary.renameTo(destination)) { "Could not finalize copied media file" }
                    destination.relativeTo(filesRoot).path.replace(File.separatorChar, '/')
                }
            } catch (failure: Throwable) {
                temporary.delete()
                orientedTemporary.delete()
                destination.delete()
                completedDestination?.delete()
                throw failure
            }
        }

    private fun orientationMatrix(orientation: Int): Matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                setRotate(90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                setRotate(-90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            else -> error("Unsupported EXIF orientation: $orientation")
        }
    }

    private fun compressionFormat(extension: String): Bitmap.CompressFormat = when (extension) {
        "png" -> Bitmap.CompressFormat.PNG
        "webp" -> Bitmap.CompressFormat.WEBP
        else -> Bitmap.CompressFormat.JPEG
    }

    override suspend fun delete(relativePath: String) = withContext(Dispatchers.IO) {
        val file = resolveMediaFile(relativePath)
        if (file.exists()) check(file.delete()) { "Could not delete media file" }
        Unit
    }

    private fun resolveMediaFile(relativePath: String): File {
        require(relativePath.isNotBlank() && !File(relativePath).isAbsolute) { "Invalid media path" }
        val file = File(filesRoot, relativePath.replace('/', File.separatorChar)).canonicalFile
        require(file.path.startsWith(mediaRoot.path + File.separator)) { "Media path escapes app storage" }
        return file
    }

    private companion object {
        const val MEDIA_DIRECTORY = "media"
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")
    }
}
