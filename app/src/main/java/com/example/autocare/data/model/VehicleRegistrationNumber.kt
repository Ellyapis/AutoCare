package com.example.autocare.data.model

import java.util.Locale

/** Правила стандартного гражданского российского автомобильного номера. */
object VehicleRegistrationNumber {
    const val ALLOWED_LETTERS = "АВЕКМНОРСТУХ"
    private val russianPlate = Regex("[$ALLOWED_LETTERS]\\d{3}[$ALLOWED_LETTERS]{2}\\d{2,3}")
    private val russianLocale = Locale.forLanguageTag("ru-RU")

    fun uppercase(value: String): String = value.uppercase(russianLocale)

    fun normalizeRussian(value: String): String = uppercase(value).filterNot(Char::isWhitespace).replace("-", "")

    fun isValidRussian(value: String): Boolean = value.isBlank() || russianPlate.matches(normalizeRussian(value))

    fun formatRussian(value: String): String? {
        if (value.isBlank()) return null
        val normalized = normalizeRussian(value)
        if (!russianPlate.matches(normalized)) return null
        return "${normalized.substring(0, 6)} ${normalized.substring(6)}"
    }

    /** Drops invalid characters in place and returns the canonical display form. */
    fun formatInput(value: String): String {
        val normalized = uppercase(value)
        val compact = buildString {
            normalized.forEach { char ->
                if (char.isWhitespace() || char == '-') return@forEach
                val position = length
                if (position >= 9) return@forEach
                val valid = when (position) {
                    0, 4, 5 -> char in ALLOWED_LETTERS
                    in 1..3, in 6..8 -> char in '0'..'9'
                    else -> false
                }
                if (valid) append(char)
            }
        }
        return if (compact.length > 6) compact.substring(0, 6) + " " + compact.substring(6) else compact
    }
}
