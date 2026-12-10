package com.example.autocare.data.repository

import com.example.autocare.data.local.entity.ServicePartEntity
import java.math.BigInteger

object ServicePartCostCalculator {
    fun lineCostKopecks(quantity: Long, unitPriceKopecks: Long): Long {
        require(quantity > 0) { "Количество должно быть больше нуля" }
        require(unitPriceKopecks >= 0) { "Цена не может быть отрицательной" }
        return BigInteger.valueOf(quantity).multiply(BigInteger.valueOf(unitPriceKopecks)).longValueExact()
    }

    fun totalPartsCostKopecks(parts: List<ServicePartEntity>): Long =
        parts.fold(0L) { sum, part -> Math.addExact(sum, lineCostKopecks(part.quantity, part.unitPriceKopecks)) }

    fun totalCostKopecks(laborKopecks: Long?, partsKopecks: Long, manuallyEnteredTotalKopecks: Long?): Long? {
        if (manuallyEnteredTotalKopecks != null) return manuallyEnteredTotalKopecks.also { require(it >= 0) }
        if (laborKopecks == null && partsKopecks == 0L) return null
        require(laborKopecks == null || laborKopecks >= 0)
        require(partsKopecks >= 0)
        return Math.addExact(laborKopecks ?: 0L, partsKopecks)
    }
}
