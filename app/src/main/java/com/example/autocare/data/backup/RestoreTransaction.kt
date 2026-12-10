package com.example.autocare.data.backup

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.util.Properties

/** Publishes a verified staging directory and keeps the original files until commit. */
internal class RestoreTransaction(context: Context, backupRoot: File, database: File) {
    val directory = File(backupRoot, ".pending-restore")
    val incoming = File(directory, "incoming")
    private val originals = File(directory, "originals")
    private val journal = File(directory, "changes.properties")
    private val roots = mapOf(
        "database" to checkNotNull(database.parentFile),
        "files/app-files" to context.filesDir,
        "files/shared-prefs" to File(context.applicationInfo.dataDir, "shared_prefs"),
    )

    fun publish(paths: List<String>) {
        val changes = Properties().apply {
            paths.forEach { path -> setProperty(path, File(incoming, path).isFile.toString()) }
        }
        val manifest = File(directory, "changes.tmp")
        FileOutputStream(manifest).use {
            changes.store(it, null)
            it.fd.sync()
        }
        check(manifest.renameTo(journal)) { "Could not publish restore journal" }

        paths.forEach { path ->
            val target = destination(path)
            if (target.exists()) {
                check(target.isFile) { "Restore destination is not a file: $path" }
                val old = File(originals, path)
                ensureDirectory(checkNotNull(old.parentFile))
                check(target.renameTo(old)) { "Could not retain original: $path" }
            }
            if (changes.getProperty(path).toBoolean()) {
                ensureDirectory(checkNotNull(target.parentFile))
                check(File(incoming, path).renameTo(target)) { "Could not install restored file: $path" }
            }
        }
        retire()
    }

    /** Undo an interrupted publication. Each step can be repeated until the journal is retired. */
    fun rollback() {
        if (!directory.exists()) return
        if (journal.isFile) {
            val changes = Properties().apply { journal.inputStream().use(::load) }
            var failure: Exception? = null
            changes.stringPropertyNames().forEach { path ->
                try {
                    undoChange(path, changes.getProperty(path).toBoolean())
                } catch (error: Exception) {
                    val previousFailure = failure
                    if (previousFailure == null) failure = error else previousFailure.addSuppressed(error)
                }
            }
            failure?.let { throw it }
        }
        retire()
    }

    private fun undoChange(path: String, hasReplacement: Boolean) {
        val old = File(originals, path)
        val target = destination(path)
        if (old.isFile) {
            val temporary = File.createTempFile(".rollback-", ".tmp", directory)
            try {
                old.copyTo(temporary, overwrite = true)
                check(temporary.renameTo(target)) { "Could not restore original: $path" }
            } finally {
                temporary.delete()
            }
        } else if (hasReplacement && !File(incoming, path).exists()) {
            check(!target.exists() || target.isFile && target.delete()) {
                "Could not remove newly installed file: $path"
            }
        }
    }

    private fun destination(path: String): File {
        val (prefix, root) = roots.entries.first { path.startsWith("${it.key}/") }
        val target = File(root, path.removePrefix("$prefix/")).canonicalFile
        check(target.path.startsWith(root.canonicalPath + File.separator))
        return target
    }

    private fun retire() {
        // Removing the journal atomically leaves rollback either fully pending or finished.
        val retired = File(directory.parentFile, ".finished-restore-${System.nanoTime()}")
        check(directory.renameTo(retired)) { "Could not finish restore transaction" }
        retired.deleteRecursively()
    }

    private fun ensureDirectory(directory: File) {
        check(directory.mkdirs() || directory.isDirectory) { "Could not create restore directory" }
    }
}
