package com.example.autocare.ui

import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val russian = Locale.forLanguageTag("ru-RU")
private val displayDate = DateTimeFormatter.ofPattern("dd.MM.uuuu", russian)
    .withResolverStyle(java.time.format.ResolverStyle.STRICT)

internal fun LocalDate.displayDate(): String = format(displayDate)

internal fun parseDisplayedDate(text: String): LocalDate? {
    val value = text.trim()
    return runCatching { LocalDate.parse(value, displayDate) }
        .recoverCatching { LocalDate.parse(value) }.getOrNull()
}

internal fun rubles(kopecks: Long): String =
    NumberFormat.getNumberInstance(russian).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }.format(BigDecimal.valueOf(kopecks, 2)) + "\u00A0₽"

internal fun androidx.fragment.app.Fragment.operationError(failure: Throwable, fallback: Int): String =
    getString((failure as? com.example.autocare.data.repository.RepositoryException)?.messageRes ?: fallback)

internal fun wholeNumber(value: Long): String = NumberFormat.getIntegerInstance(russian).format(value)
