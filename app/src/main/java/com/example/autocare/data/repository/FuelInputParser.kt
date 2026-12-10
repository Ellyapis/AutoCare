package com.example.autocare.data.repository

import java.math.BigDecimal
import java.math.RoundingMode

object FuelInputParser {
    fun litresToMillilitres(value: String): Long? = parse(value, 3)?.movePointRight(3)?.longValueExactOrNull()
    fun rublesToKopecks(value: String): Long? = parse(value, 2)?.movePointRight(2)?.longValueExactOrNull()
    private fun parse(raw: String, scale: Int): BigDecimal? = runCatching {
        val normalized = raw.trim().replace(',', '.')
        if (normalized.isEmpty()) return null
        val amount = BigDecimal(normalized)
        if (amount.scale().coerceAtLeast(0) > scale || amount.signum() < 0) return null
        amount.setScale(scale, RoundingMode.UNNECESSARY)
    }.getOrNull()
    private fun BigDecimal.longValueExactOrNull(): Long? = runCatching { longValueExact() }.getOrNull()
}
