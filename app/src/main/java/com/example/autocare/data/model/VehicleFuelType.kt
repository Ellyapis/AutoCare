package com.example.autocare.data.model

/** Общий тип топлива автомобиля. Марка топлива заправки хранится отдельно в FuelRecordEntity.fuelType. */
enum class VehicleFuelType(val storageValue: String) {
    GASOLINE("Бензин"),
    DIESEL("Дизель"),
    GAS("Газ"),
    ELECTRIC("Электричество"),
    HYBRID_GASOLINE("Гибрид (бензин)"),
    HYBRID_DIESEL("Гибрид (дизель)");

    companion object {
        fun fromStoredValue(value: String): VehicleFuelType? {
            val normalized = value.trim().lowercase()
            return when (normalized) {
                "бензин", "petrol", "gasoline", "gasoline_92", "gasoline_95", "gasoline_98", "gasoline_100" -> GASOLINE
                "дизель", "diesel", "diesel_fuel" -> DIESEL
                "газ", "gas", "lpg" -> GAS
                "электро", "электричество", "electric", "electricity", "ev" -> ELECTRIC
                "гибрид", "гибрид (бензин)", "бензиновый гибрид", "hybrid", "hybrid_gasoline", "hybrid petrol", "hybrid (gasoline)" -> HYBRID_GASOLINE
                "гибрид (дизель)", "дизельный гибрид", "hybrid_diesel", "hybrid diesel" -> HYBRID_DIESEL
                else -> null
            }
        }
    }
}
