package com.example.autocare.data.backup

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.AutoCareDatabaseProvider.DATABASE_NAME
import com.example.autocare.data.local.DATABASE_VERSION
import java.io.File
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalBackupManagerTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var context: Context
    private lateinit var manager: LocalBackupManager
    private lateinit var liveDb: File
    private lateinit var backupRoot: File

    @Before
    fun setUp() {
        root = File(app.cacheDir, "backup-test-${System.nanoTime()}").apply { check(mkdirs()) }
        context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
            override fun getDatabasePath(name: String): File = File(root, "databases/$name")
            override fun getApplicationInfo(): ApplicationInfo =
                ApplicationInfo(super.getApplicationInfo()).apply { dataDir = root.path }
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("${root.name}-$name", mode)
        }
        liveDb = context.getDatabasePath(DATABASE_NAME)
        backupRoot = File(context.noBackupFilesDir, "autocare-backups").apply { mkdirs() }
        manager = LocalBackupManager(context)
    }

    @After
    fun tearDown() {
        context.deleteSharedPreferences("${root.name}-${LocalBackupManager.STATE_PREFS}")
        root.deleteRecursively()
    }

    @Test
    fun restoresCommittedWalAndReferencedAttachmentWhenPrimaryIsMissing() {
        val source = File(root, "source.db")
        seedVehicle(source, 1000)
        val filePath = "media/documents/policy.png"
        val payload = "attachment fixture".toByteArray()
        val archive = File(backupRoot, "change-fixture.zip")
        SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
            assertTrue(sqlite.enableWriteAheadLogging())
            sqlite.execSQL("UPDATE vehicles SET currentMileageKm=1450 WHERE id=1")
            sqlite.execSQL(
                """INSERT INTO vehicle_documents(id,vehicleId,title,documentType,filePath,mimeType,createdAt,updatedAt)
                    VALUES(7,1,'Policy','OSAGO',?,'image/png',2,2)""",
                arrayOf(filePath),
            )
            val wal = File(source.path + "-wal")
            assertTrue(wal.length() > 0)
            val databaseWithoutWal = source.copyTo(File(root, "without-wal.db"))
            assertEquals(1000L, mileage(databaseWithoutWal))
            writeArchive(
                archive,
                mapOf(
                    "database/$DATABASE_NAME" to source.readBytes(),
                    "database/$DATABASE_NAME-wal" to wal.readBytes(),
                    "database/$DATABASE_NAME-shm" to File(source.path + "-shm").readBytes(),
                    "files/app-files/$filePath" to payload,
                ),
            )
        }

        val corrupt = File(backupRoot, "change-newer.zip").apply { writeText("not a ZIP") }
        assertTrue(corrupt.setLastModified(archive.lastModified() + 1000))
        assertTrue(manager.needsRecovery())
        manager.recoverBeforeOpen()

        assertFalse(manager.needsRecovery())
        assertEquals(1450L, mileage(liveDb))
        assertEquals(7L, queryLong(liveDb, "SELECT id FROM vehicle_documents"))
        assertTrue(File(context.filesDir, filePath).readBytes().contentEquals(payload))
    }

    @Test
    fun failureAfterFilePublicationRollsBackDatabaseAndAttachments() {
        seedVehicle(liveDb, 1000)
        val source = File(root, "source.db")
        seedVehicle(source, 1500)
        val media = File(context.filesDir, "media").apply { mkdirs() }
        val original = File(media, "a-original.png").apply { writeText("original") }
        val added = File(media, "b-added.png")
        val blocked = File(media, "c-blocked.png").apply { mkdir() }
        val archive = File(backupRoot, "change-fixture.zip")
        writeArchive(
            archive,
            mapOf(
                "database/$DATABASE_NAME" to source.readBytes(),
                "files/app-files/media/a-original.png" to "replacement".toByteArray(),
                "files/app-files/media/b-added.png" to "new file".toByteArray(),
                "files/app-files/media/c-blocked.png" to "blocked".toByteArray(),
            ),
        )

        assertTrue(manager.validateArchive(archive))
        assertFalse(manager.restore(archive))

        assertEquals(1000L, mileage(liveDb))
        assertEquals("original", original.readText())
        assertFalse(added.exists())
        assertTrue(blocked.isDirectory)
        assertFalse(manager.needsRecovery())
    }

    @Test
    fun corruptArchiveDoesNotTouchTheActiveDatabaseOrFiles() {
        seedVehicle(liveDb, 1000)
        val attachment = File(context.filesDir, "policy.png").apply { writeText("original") }
        val archive = File(backupRoot, "change-corrupt.zip")
        val expectedBytes = mapOf(
            "database/$DATABASE_NAME" to liveDb.readBytes(),
            "files/app-files/policy.png" to "unmodified".toByteArray(),
        )
        writeArchive(archive, expectedBytes, "files/app-files/policy.png")

        assertFalse(manager.validateArchive(archive))
        assertFalse(manager.restore(archive))

        assertTrue(liveDb.readBytes().contentEquals(expectedBytes.getValue("database/$DATABASE_NAME")))
        assertEquals("original", attachment.readText())
    }

    @Test
    fun startupRollsBackAnInterruptedPublicationBeforeOpeningRoom() {
        seedVehicle(liveDb, 1500)
        val previousDb = File(root, "previous.db")
        seedVehicle(previousDb, 1000)
        val attachment = File(context.filesDir, "original.png").apply { writeText("replacement") }
        val added = File(context.filesDir, "new.png").apply { writeText("new") }
        val pending = File(backupRoot, ".pending-restore")
        val paths = listOf("database/$DATABASE_NAME", "files/app-files/original.png", "files/app-files/new.png")
        val originals = File(pending, "originals")
        val oldDb = File(originals, paths[0]).apply { parentFile?.mkdirs() }
        previousDb.copyTo(oldDb)
        File(originals, paths[1]).apply { parentFile?.mkdirs(); writeText("original") }
        File(pending, "changes.properties").outputStream().use { output ->
            Properties().apply { paths.forEach { setProperty(it, "true") } }.store(output, null)
        }

        assertTrue(manager.needsRecovery())
        manager.recoverBeforeOpen()

        assertEquals(1000L, mileage(liveDb))
        assertEquals("original", attachment.readText())
        assertFalse(added.exists())
        assertFalse(manager.needsRecovery())
    }

    private fun seedVehicle(file: File, mileage: Long) {
        file.parentFile?.mkdirs()
        val database = Room.databaseBuilder(app, AutoCareDatabase::class.java, file.absolutePath).build()
        try {
            database.openHelper.writableDatabase.execSQL(
                """INSERT INTO vehicles(id,brand,model,fuelType,currentMileageKm,createdAt,updatedAt)
                    VALUES(1,'Lada','Vesta','GASOLINE',?,1,1)""",
                arrayOf(mileage),
            )
        } finally {
            database.close()
        }
    }

    private fun mileage(file: File): Long = queryLong(file, "SELECT currentMileageKm FROM vehicles WHERE id=1")

    private fun queryLong(file: File, sql: String): Long =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { sqlite ->
            sqlite.rawQuery(sql, null).use { result -> check(result.moveToFirst()); result.getLong(0) }
        }

    private fun writeArchive(archive: File, files: Map<String, ByteArray>, corruptPath: String? = null) {
        ZipOutputStream(archive.outputStream()).use { zip ->
            val manifest = Properties()
            manifest.setProperty("format", "1")
            manifest.setProperty("schema", DATABASE_VERSION.toString())
            files.forEach { (path, bytes) ->
                val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                manifest.setProperty("sha256.$path", hash)
                zip.putNextEntry(ZipEntry(path))
                zip.write(if (path == corruptPath) "corrupted".toByteArray() else bytes)
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("backup.properties"))
            manifest.store(zip, null)
            zip.closeEntry()
        }
    }
}
