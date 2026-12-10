package com.example.autocare.data.repository

import java.math.BigInteger

/** Computes cents from millilitres and cents per litre, rounding half up to one kopeck. */
object FuelCostCalculator {
    fun totalCostKopecks(fuelVolumeMl: Long, pricePerLiterKopecks: Long): Long {
        require(fuelVolumeMl > 0) { "Fuel volume must be positive" }
        require(pricePerLiterKopecks >= 0) { "Price per litre cannot be negative" }
        val rounded = BigInteger.valueOf(fuelVolumeMl)
            .multiply(BigInteger.valueOf(pricePerLiterKopecks))
            .add(BigInteger.valueOf(500L))
            .divide(BigInteger.valueOf(1_000L))
        return rounded.longValueExact()
    }
}
