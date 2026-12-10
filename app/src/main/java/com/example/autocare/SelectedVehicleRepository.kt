package com.example.autocare

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import com.example.autocare.data.local.dao.VehicleDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SelectedVehicleRepository(context: Context, private val vehicleDao: VehicleDao) {
    private val dataStore = context.applicationContext.preferences
    private val selectedVehicleKey = longPreferencesKey("selected_vehicle_id")

    val selectedVehicleId: Flow<Long?> = dataStore.data.map { it[selectedVehicleKey] }

    suspend fun select(vehicleId: Long) {
        if (!vehicleDao.exists(vehicleId)) throw IllegalArgumentException("Автомобиль не найден")
        dataStore.edit { it[selectedVehicleKey] = vehicleId }
    }

    suspend fun clearIfSelected(vehicleId: Long) {
        dataStore.edit { preferences ->
            if (preferences[selectedVehicleKey] == vehicleId) preferences.remove(selectedVehicleKey)
        }
    }
}
