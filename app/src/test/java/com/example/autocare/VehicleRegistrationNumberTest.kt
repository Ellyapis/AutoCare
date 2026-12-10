package com.example.autocare

import com.example.autocare.data.model.VehicleRegistrationNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleRegistrationNumberTest {
    @Test
    fun acceptsEveryAllowedLetterInLetterPositions() {
        VehicleRegistrationNumber.ALLOWED_LETTERS.forEach { letter ->
            assertTrue("first letter $letter", VehicleRegistrationNumber.isValidRussian("${letter}123АВ 77"))
            assertTrue("middle letters $letter", VehicleRegistrationNumber.isValidRussian("А123${letter}В 777"))
        }
    }

    @Test
    fun acceptsTwoAndThreeDigitRegionCodes() {
        assertEquals("А123ВС 77", VehicleRegistrationNumber.formatRussian("а123вс77"))
        assertEquals("М777ОР 777", VehicleRegistrationNumber.formatRussian("М777ОР 777"))
        assertEquals("Х001КТ 99", VehicleRegistrationNumber.formatRussian("Х001КТ 99"))
    }

    @Test
    fun rejectsDisallowedLettersAndIncompletePatterns() {
        listOf("Z123ВС 777", "А123ФС 777", "А12ВС 777", "А123ВС 7", "А123ВС 7777").forEach {
            assertFalse(it, VehicleRegistrationNumber.isValidRussian(it))
        }
    }

    @Test
    fun emptyIsOptionalAndFormattingInputEnforcesPositionsAndLength() {
        assertTrue(VehicleRegistrationNumber.isValidRussian(""))
        assertNull(VehicleRegistrationNumber.formatRussian(""))
        assertEquals("А123ВС 777", VehicleRegistrationNumber.formatInput("а123вс777999"))
        assertEquals("А123ВС 77", VehicleRegistrationNumber.formatInput("А12Ф3ВС 77"))
        assertEquals("", VehicleRegistrationNumber.formatInput("ZФ"))
    }

    @Test
    fun editingAStoredFormattedNumberKeepsCanonicalValue() {
        assertEquals("А123ВС 777", VehicleRegistrationNumber.formatInput("А123ВС 777"))
        assertEquals("А123ВС 778", VehicleRegistrationNumber.formatRussian(VehicleRegistrationNumber.formatInput("А123ВС 778")))
    }
}
