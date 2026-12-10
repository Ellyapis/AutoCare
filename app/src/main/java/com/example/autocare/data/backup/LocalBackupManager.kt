package com.example.autocare.data.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.room.withTransaction
import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.AutoCareDatabaseProvider
import com.example.autocare.data.local.AutoCareDatabaseProvider.DATABASE_NAME
import com.example.autocare.data.local.DATABASE_VERSION
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Creates verified, versioned snapshots without changing Room's live database. */
class LocalBackupManager(context: Context) {
    private val app = context.applicationContext
    private val backupRoot = File(app.noBackupFilesDir, BACKUP_DIRECTORY)
    private val databaseFile = app.getDatabasePath(DATABASE_NAME)

    suspend fun createBackup(kind: Kind, database: AutoCareDatabase = AutoCareDatabaseProvider.get(app)): File? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                backupRoot.mkdirs()
                val staging = File(backupRoot, ".${System.nanoTime()}.tmp")
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
                val target = File(backupRoot, "${kind.prefix}-$stamp.zip")
                try {
                    val snapshot = File(staging, "snapshot").apply { check(mkdirs()) }
                    database.withTransaction {
                        withContext(Dispatchers.IO) {
                            copyExistingDatabase(File(snapshot, "database"))
                            copyUserFiles(File(snapshot, "files"))
                        }
                    }
                    val entries = snapshot.walkTopDown().filter(File::isFile).toList()
                    val dbCopy = File(snapshot, "database/$DATABASE_NAME")
                    check(dbCopy.isFile)
                    val hasData = hasUserData(dbCopy)
                    val state = app.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                    if (!hasData && !state.getBoolean(KEY_EVER_HAD_DATA, false)) {
                        return@withLock null
                    }

                    val manifest = Properties().apply {
                        setProperty("format", FORMAT_VERSION.toString())
                        setProperty("schema", sqliteUserVersion(dbCopy).toString())
                        entries.forEach { file ->
                            val relative = file.relativeTo(snapshot).invariantSeparatorsPath
                            setProperty("sha256.$relative", sha256(file))
                        }
                    }
                    File(snapshot, MANIFEST).outputStream().use { manifest.store(it, null) }
                    ZipOutputStream(FileOutputStream(File(staging, "archive.zip"))).use { zip ->
                        (entries + File(snapshot, MANIFEST)).forEach { file ->
                            val relative = file.relativeTo(snapshot).invariantSeparatorsPath
                            zip.putNextEntry(ZipEntry(relative))
                            file.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                    val archive = File(staging, "archive.zip")
                    check(validateArchive(archive)) { "Backup verification failed" }
                    check(archive.renameTo(target)) { "Could not publish backup" }
                    rotate(kind)
                    app.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit()
                        .putBoolean(KEY_EVER_HAD_DATA, true).putLong(KEY_LAST_SUCCESS, System.currentTimeMillis()).apply()
                    target
                } finally {
                    staging.deleteRecursively()
                }
            }
        }

    private fun backupArchives(): List<File> = backupRoot.listFiles().orEmpty()
        .filter { it.isFile && it.extension == "zip" && !it.name.startsWith("pre-restore-") }
        .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })

    fun latestValidBackup(): File? = backupArchives().firstOrNull(::validateArchive)

    fun needsRecovery(): Boolean = restoreTransaction().directory.exists() ||
        (!isDatabasePresent() && (wasDataPreviouslyPresent() || backupArchives().isNotEmpty()))

    /** Called under the provider lock, before any Room instance can open the primary database. */
    internal fun recoverBeforeOpen() {
        restoreTransaction().rollback()
        if (!isDatabasePresent()) {
            val archives = backupArchives()
            if (archives.isEmpty() && !wasDataPreviouslyPresent()) return
            val archive = checkNotNull(archives.firstOrNull(::validateArchive)) {
                "No valid backup for missing AutoCare database"
            }
            check(restore(archive)) { "Could not recover missing AutoCare database" }
        }
    }

    /** Verifies every archived file, including the WAL used for integrity and media checks. */
    fun validateArchive(archive: File): Boolean = runCatching {
        val temp = File(backupRoot, ".verify-${System.nanoTime()}")
        try {
            unpackVerified(archive, temp)
            true
        } finally {
            temp.deleteRecursively()
        }
    }.getOrElse {
        Log.w(TAG, "Local backup validation failed", it)
        false
    }

    fun restore(archive: File): Boolean = synchronized(AutoCareDatabaseProvider) {
        val transaction = restoreTransaction()
        try {
            transaction.rollback()
            val paths = unpackVerified(archive, transaction.incoming)
            val incomingDb = File(transaction.incoming, "database/$DATABASE_NAME")
            // Validate Room compatibility against the staged file, including supported migrations.
            val database = AutoCareDatabaseProvider.build(app, incomingDb.absolutePath)
            try {
                database.openHelper.writableDatabase
            } finally {
                database.close()
            }
            checkpoint(incomingDb)

            AutoCareDatabaseProvider.close()
            if (databaseFile.isFile) retainPreRestoreCopy(transaction.directory)

            val userFiles = paths.filter {
                it.startsWith("files/") && it !in PROTECTION_STATE_FILES
            }.sorted()
            // Checkpointing makes the incoming main file self-contained. Retire all old sidecars.
            val databasePaths = SIDECARS.map { "database/$DATABASE_NAME$it" } + "database/$DATABASE_NAME"
            transaction.publish(databasePaths + userFiles)
        } catch (failure: Exception) {
            runCatching { transaction.rollback() }.onFailure(failure::addSuppressed)
            Log.e(TAG, "Local restore failed", failure)
            return@synchronized false
        }

        app.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_EVER_HAD_DATA, true).apply()
        true
    }

    private fun restoreTransaction() = RestoreTransaction(app, backupRoot, databaseFile)

    private fun unpackVerified(archive: File, directory: File): Set<String> {
        check(directory.mkdirs())
        val names = mutableSetOf<String>()
        val files = mutableSetOf<String>()
        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val path = safeArchivePath(if (entry.isDirectory) entry.name.removeSuffix("/") else entry.name)
                check(names.add(path)) { "Duplicate archive entry: $path" }
                if (!entry.isDirectory) {
                    check(path == MANIFEST || isBackupPath(path)) { "Unknown archive entry: $path" }
                    val out = File(directory, path)
                    out.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
                    files.add(path)
                }
            }
        }

        check(files.remove(MANIFEST)) { "Backup manifest missing" }
        val manifest = Properties().apply { File(directory, MANIFEST).inputStream().use(::load) }
        check(manifest.getProperty("format")?.toIntOrNull() == FORMAT_VERSION)
        val hashedPaths = manifest.stringPropertyNames().filter { it.startsWith("sha256.") }
            .map { it.removePrefix("sha256.") }.toSet()
        check(hashedPaths == files && "database/$DATABASE_NAME" in files) { "Incomplete backup manifest" }
        files.forEach { path ->
            check(sha256(File(directory, path)) == manifest.getProperty("sha256.$path")) {
                "Backup checksum mismatch: $path"
            }
        }

        val db = File(directory, "database/$DATABASE_NAME")
        // SQLite rebuilds its WAL index from the verified WAL instead of using an archived index.
        val shm = File(db.path + "-shm")
        check(!shm.exists() || shm.delete())
        val version = sqliteUserVersion(db)
        check(version in 1..DATABASE_VERSION && version == manifest.getProperty("schema")?.toIntOrNull())
        check(sqliteCheck(db, "PRAGMA integrity_check").singleOrNull() == "ok")
        check(sqliteCheck(db, "PRAGMA foreign_key_check").isEmpty())
        checkReferencedMediaExists(db, directory)
        return files
    }

    private fun isBackupPath(path: String): Boolean =
        path == "database/$DATABASE_NAME" || SIDECARS.any { path == "database/$DATABASE_NAME$it" } ||
            path.startsWith("files/app-files/") || path.startsWith("files/shared-prefs/")

    private fun checkpoint(db: File) {
        SQLiteDatabase.openDatabase(db.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
            sqlite.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { result ->
                check(result.moveToFirst() && result.getInt(0) == 0 && result.getInt(1) == result.getInt(2)) {
                    "Could not checkpoint the restored WAL"
                }
            }
        }
        check(File(db.path + "-wal").length() == 0L)
        check(sqliteCheck(db, "PRAGMA integrity_check").singleOrNull() == "ok")
        SIDECARS.forEach { suffix ->
            val sidecar = File(db.path + suffix)
            check(!sidecar.exists() || sidecar.delete())
        }
    }

    private fun retainPreRestoreCopy(staging: File) {
        val protected = File(staging, "protected")
        copyExistingDatabase(File(protected, "database"))
        copyUserFiles(File(protected, "files"))
        val archive = File(staging, "pre-restore.zip")
        zipDirectory(protected, archive)
        check(archive.renameTo(File(backupRoot, "pre-restore-${System.currentTimeMillis()}.zip")))
        protected.deleteRecursively()
    }

    private fun copyExistingDatabase(destination: File) {
        check(destination.mkdirs() || destination.isDirectory)
        check(databaseFile.isFile) { "Room database does not exist" }
        (listOf(databaseFile) + SIDECARS.filter { it != "-shm" }.map { File(databaseFile.path + it) })
            .filter(File::isFile).forEach { source -> source.copyTo(File(destination, source.name), overwrite = true) }
    }

    private fun copyUserFiles(destination: File) {
        check(destination.mkdirs() || destination.isDirectory)
        listOf(app.filesDir, File(app.applicationInfo.dataDir, "shared_prefs")).forEach { root ->
            if (!root.exists()) return@forEach
            root.walkTopDown().filter(File::isFile).forEach { source ->
                val prefix = if (root == app.filesDir) "app-files" else "shared-prefs"
                val out = File(destination, "$prefix/${source.relativeTo(root).path}")
                out.parentFile?.mkdirs()
                source.copyTo(out, overwrite = true)
            }
        }
    }

    private fun rotate(kind: Kind) {
        val files = backupRoot.listFiles().orEmpty().filter { it.extension == "zip" && it.name.startsWith(kind.prefix) }
            .sortedByDescending(File::lastModified)
        val keep = if (kind == Kind.DAILY) DAILY_COPIES else CHANGE_COPIES
        files.drop(keep).forEach { it.delete() }
    }

    private fun hasUserData(db: File): Boolean {
        check(db.isFile)
        openReadOnly(db).use { sqlite ->
            val query = """
                SELECT name FROM sqlite_master
                WHERE type = 'table' AND name NOT LIKE 'sqlite_%'
                AND name NOT IN ('room_master_table', 'android_metadata')
            """.trimIndent()
            sqlite.rawQuery(query, null).use { tables ->
                while (tables.moveToNext()) {
                    val table = quoteSqlIdentifier(tables.getString(0))
                    sqlite.rawQuery("SELECT EXISTS(SELECT 1 FROM $table LIMIT 1)", null).use { result ->
                        if (result.moveToFirst() && result.getInt(0) != 0) return true
                    }
                }
            }
        }
        return false
    }

    private fun sqliteUserVersion(db: File): Int = openReadOnly(db).use { it.version }

    private fun sqliteCheck(db: File, pragma: String): List<String> = openReadOnly(db).use { sqlite ->
        sqlite.rawQuery(pragma, null).use { cursor -> buildList { while (cursor.moveToNext()) add((0 until cursor.columnCount).joinToString("|") { cursor.getString(it).orEmpty() }) } }
    }

    private fun checkReferencedMediaExists(db: File, extracted: File) {
        openReadOnly(db).use { sqlite ->
            val tables = sqlite.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'", null)
            tables.use { tableCursor ->
                while (tableCursor.moveToNext()) {
                    val table = quoteSqlIdentifier(tableCursor.getString(0))
                    val columns = sqlite.rawQuery("PRAGMA table_info($table)", null)
                    columns.use { colCursor ->
                        while (colCursor.moveToNext()) {
                            val name = colCursor.getString(1)
                            if (!name.contains("path", true) && !name.contains("file", true)) continue
                            val column = quoteSqlIdentifier(name)
                            val query = "SELECT DISTINCT $column FROM $table WHERE $column IS NOT NULL"
                            sqlite.rawQuery(query, null).use { values ->
                                while (values.moveToNext()) {
                                    val value = values.getString(0) ?: continue
                                    if (value.startsWith("media/")) {
                                        check(File(extracted, "files/app-files/$value").isFile) {
                                            "A referenced media file is missing"
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun quoteSqlIdentifier(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

    private fun openReadOnly(db: File): SQLiteDatabase = SQLiteDatabase.openDatabase(db.absolutePath, null, SQLiteDatabase.OPEN_READONLY)

    private fun zipDirectory(directory: File, target: File) {
        ZipOutputStream(FileOutputStream(target)).use { zip ->
            directory.walkTopDown().filter(File::isFile).forEach { file ->
                zip.putNextEntry(ZipEntry(file.relativeTo(directory).invariantSeparatorsPath))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    private fun safeArchivePath(value: String): String {
        check(value.isNotBlank() && !value.startsWith('/') && '\\' !in value)
        check(value.split('/').none { it == ".." || it == "." || it.isBlank() })
        return value
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    enum class Kind(val prefix: String) { DAILY("daily"), CHANGE("change") }

    companion object {
        const val STATE_PREFS = "data_protection_state"
        const val KEY_EVER_HAD_DATA = "ever_had_user_data"
        const val KEY_LAST_SUCCESS = "last_backup_success"
        const val KEY_LAST_DATA_MUTATION = "last_data_mutation"
        private const val BACKUP_DIRECTORY = "autocare-backups"
        private const val FORMAT_VERSION = 1
        private const val MANIFEST = "backup.properties"
        private const val DAILY_COPIES = 7
        private const val CHANGE_COPIES = 10
        private const val MUTATION_GRACE_MS = 5 * 60 * 1_000L
        private val SIDECARS = listOf("-wal", "-shm", "-journal")
        private val PROTECTION_STATE_FILES = setOf(
            "files/shared-prefs/$STATE_PREFS.xml",
            "files/shared-prefs/$STATE_PREFS.xml.bak",
        )
        private const val TAG = "AutoCareBackup"
        private val mutex = Mutex()
    }

    fun currentDatabaseIsReadable(): Boolean = runCatching {
        check(databaseFile.isFile)
        check(sqliteCheck(databaseFile, "PRAGMA integrity_check").singleOrNull() == "ok")
        sqliteCheck(databaseFile, "PRAGMA foreign_key_check").isEmpty()
    }.getOrDefault(false)

    fun currentDatabaseHasData(): Boolean = hasUserData(databaseFile)

    fun archiveHasData(archive: File): Boolean = runCatching {
        val temp = File(backupRoot, ".data-check-${System.nanoTime()}")
        try {
            unpackVerified(archive, temp)
            hasUserData(File(temp, "database/$DATABASE_NAME"))
        } finally { temp.deleteRecursively() }
    }.getOrDefault(false)

    fun isDatabasePresent(): Boolean = databaseFile.isFile

    fun wasDataPreviouslyPresent(): Boolean = app.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_EVER_HAD_DATA, false)

    fun recentDatabaseMutation(): Boolean {
        val time = app.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_DATA_MUTATION, 0L)
        return time > 0 && System.currentTimeMillis() - time < MUTATION_GRACE_MS
    }
}
