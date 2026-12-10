package com.example.autocare

import com.example.autocare.data.documents.DocumentRecognitionService
import com.example.autocare.data.documents.RecognitionConfidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DocumentRecognitionTest {
    @Test fun osagoRequiresMultipleInsuranceClues() {
        val result = DocumentRecognitionService.classify("Полис ОСАГО. Обязательное страхование автогражданской ответственности. Страхователь.")
        assertEquals("OSAGO", result.suggestedType)
        assertEquals(RecognitionConfidence.HIGH, result.confidence)
    }

    @Test fun driverLicenseCanBeSuggestedWithSeveralClues() {
        val result = DocumentRecognitionService.classify("Водительское удостоверение Категории B Дата выдачи Действительно до")
        assertEquals("DRIVER_LICENSE", result.suggestedType)
        assertEquals(RecognitionConfidence.HIGH, result.confidence)
    }

    @Test fun randomPhotoTextDoesNotBecomeDocumentType() {
        val result = DocumentRecognitionService.classify("Солнечный пляж, море, горы и автомобиль")
        assertNull(result.suggestedType)
        assertEquals(RecognitionConfidence.LOW, result.confidence)
    }

    @Test fun expirationDatesAreOnlySuggested() {
        val result = DocumentRecognitionService.classify("Полис ОСАГО обязательного страхования 28.04.2027 водитель")
        assertNotNull(result.suggestedDates.firstOrNull())
        assertEquals("2027-04-28", result.suggestedDates.first().toString())
    }
}
