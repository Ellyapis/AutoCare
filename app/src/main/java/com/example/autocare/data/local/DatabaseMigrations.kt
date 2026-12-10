package com.example.autocare.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE service_records ADD COLUMN serviceType TEXT NOT NULL DEFAULT 'Другое'")
        db.execSQL("ALTER TABLE service_records ADD COLUMN laborCostKopecks INTEGER")
        db.execSQL("ALTER TABLE service_records ADD COLUMN totalCostManual INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE reminders ADD COLUMN sourceServiceRecordId INTEGER")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_reminders_sourceServiceRecordId ON reminders(sourceServiceRecordId)")
        db.execSQL("CREATE TABLE IF NOT EXISTS service_parts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, serviceRecordId INTEGER NOT NULL, name TEXT NOT NULL, quantity INTEGER NOT NULL, unitPriceKopecks INTEGER NOT NULL, FOREIGN KEY(serviceRecordId) REFERENCES service_records(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_service_parts_serviceRecordId ON service_parts(serviceRecordId)")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS vehicle_documents_new (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, vehicleId INTEGER, title TEXT NOT NULL, documentType TEXT NOT NULL, issueDate TEXT, expirationDate TEXT, documentNumber TEXT, filePath TEXT, mimeType TEXT NOT NULL DEFAULT 'image/*', comment TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, FOREIGN KEY(vehicleId) REFERENCES vehicles(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.execSQL("INSERT INTO vehicle_documents_new (id, vehicleId, title, documentType, issueDate, expirationDate, documentNumber, filePath, mimeType, comment, createdAt, updatedAt) SELECT id, vehicleId, title, documentType, issueDate, expirationDate, documentNumber, filePath, 'image/*', comment, createdAt, updatedAt FROM vehicle_documents")
        db.execSQL("DROP TABLE vehicle_documents")
        db.execSQL("ALTER TABLE vehicle_documents_new RENAME TO vehicle_documents")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_vehicle_documents_vehicleId_expirationDate ON vehicle_documents(vehicleId, expirationDate)")
        db.execSQL("CREATE TABLE IF NOT EXISTS document_reminders (documentId INTEGER NOT NULL PRIMARY KEY, notifyDaysBefore TEXT NOT NULL, enabled INTEGER NOT NULL, updatedAt INTEGER NOT NULL, FOREIGN KEY(documentId) REFERENCES vehicle_documents(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_document_reminders_documentId ON document_reminders(documentId)")
    }
}
