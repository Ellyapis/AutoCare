package com.example.autocare.data.repository

import androidx.room.withTransaction
import com.example.autocare.data.files.MediaFileStore
import com.example.autocare.data.local.AutoCareDatabase
import com.example.autocare.data.local.entity.VehicleDocumentEntity
import com.example.autocare.data.local.entity.DocumentReminderEntity
import kotlinx.coroutines.flow.Flow

class VehicleDocumentRepository(private val database: AutoCareDatabase, mediaFileStore: MediaFileStore) {
    private val dao = database.vehicleDocumentDao()
    private val cleanup = MediaFileCleanup(mediaFileStore, database.mediaPathDao())
    private val reminderRepository = ReminderRepository(database)

    fun observeForVehicle(vehicleId: Long): Flow<List<VehicleDocumentEntity>> = dao.observeForVehicle(vehicleId)

    fun observeOwnerDocuments(): Flow<List<VehicleDocumentEntity>> = dao.observeOwnerDocuments()

    suspend fun add(
        document: VehicleDocumentEntity,
        stagedFiles: Collection<String> = emptyList(),
        reminders: DocumentReminderEntity? = null,
    ): Long {
        validateScope(document)
        return database.withStagedFiles(cleanup, stagedFiles) {
            document.vehicleId?.let { if (!database.vehicleDao().exists(it)) throw RepositoryException.VehicleNotFound }
            val id = dao.insert(document.copy(id = 0))
            if (document.expirationDate != null && reminders?.enabled == true) {
                reminderRepository.saveDocumentReminder(reminders.copy(documentId = id))
            }
            id
        }
    }

    suspend fun update(
        document: VehicleDocumentEntity,
        stagedFiles: Collection<String> = emptyList(),
        reminders: DocumentReminderEntity? = null,
    ) {
        validateScope(document)
        var oldFilePath: String? = null
        database.withStagedFiles(cleanup, stagedFiles) {
            val existing = dao.getById(document.id) ?: throw RepositoryException.RecordNotFound
            require(existing.vehicleId == document.vehicleId) { "Document scope cannot be changed" }
            oldFilePath = existing.filePath.takeIf { it != document.filePath }
            check(dao.update(document.copy(updatedAt = System.currentTimeMillis())) == 1)
            if (document.expirationDate == null || reminders?.enabled != true) {
                reminderRepository.removeDocumentReminder(document.id)
            } else {
                val updated = reminders.copy(documentId = document.id, updatedAt = System.currentTimeMillis())
                reminderRepository.saveDocumentReminder(updated)
            }
        }
        oldFilePath?.let { cleanup.afterCommit(listOf(it)) }
    }

    suspend fun replacePhoto(id: Long, expectedPath: String?, croppedPath: String): VehicleDocumentEntity {
        val updated = database.withStagedFiles(cleanup, listOf(croppedPath)) {
            val current = dao.getById(id) ?: throw RepositoryException.RecordNotFound
            check(current.filePath == expectedPath)
            val replacement = current.copy(filePath = croppedPath, mimeType = "image/jpeg",
                updatedAt = System.currentTimeMillis())
            check(dao.update(replacement) == 1)
            replacement
        }
        expectedPath?.let { cleanup.afterCommit(listOf(it)) }
        return updated
    }

    suspend fun delete(vehicleId: Long?, documentId: Long): Boolean {
        var oldFilePath: String? = null
        val deleted = database.withTransaction {
            val existing = dao.getById(documentId)?.takeIf { it.vehicleId == vehicleId } ?: return@withTransaction false
            oldFilePath = existing.filePath
            if (vehicleId == null) dao.deleteById(documentId) == 1 else dao.deleteById(vehicleId, documentId) == 1
        }
        if (deleted) oldFilePath?.let { cleanup.afterCommit(listOf(it)) }
        return deleted
    }

    suspend fun get(documentId: Long): VehicleDocumentEntity? = dao.getById(documentId)

    private fun validateScope(document: VehicleDocumentEntity) {
        require((document.documentType == TYPE_DRIVER_LICENSE) == (document.vehicleId == null)) {
            "Driver license is an owner document; vehicle documents must reference a vehicle"
        }
        require(document.title.isNotBlank())
        require(document.mimeType.startsWith("image/") || document.mimeType == "application/pdf")
    }

    companion object {
        const val TYPE_DRIVER_LICENSE = "DRIVER_LICENSE"
    }
}
