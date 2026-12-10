package com.example.autocare.data.repository

import androidx.annotation.StringRes
import com.example.autocare.R

sealed class RepositoryException(@StringRes val messageRes: Int) : IllegalArgumentException() {
    data object InvalidRegistrationNumber : RepositoryException(R.string.repository_error_invalid_registration_number)
    data object VehicleNotFound : RepositoryException(R.string.repository_error_vehicle_not_found)
    data object RecordNotFound : RepositoryException(R.string.repository_error_record_not_found)
    data object InvalidMileage : RepositoryException(R.string.repository_error_invalid_mileage)
    data object InvalidAmount : RepositoryException(R.string.repository_error_invalid_amount)
    data object InvalidFuelVolume : RepositoryException(R.string.repository_error_invalid_fuel_volume)
    data object InvalidFuelDate : RepositoryException(R.string.repository_error_invalid_fuel_date)
    data object InvalidFuelType : RepositoryException(R.string.repository_error_invalid_fuel_type)
    data object InvalidReminder : RepositoryException(R.string.repository_error_invalid_reminder)
    data object ServiceReminderNotPending : RepositoryException(R.string.repository_error_service_reminder_not_pending)
    data object InvalidServiceRecord : RepositoryException(R.string.repository_error_invalid_service_record)
    data object InvalidServiceType : RepositoryException(R.string.repository_error_invalid_service_type)
    data object InvalidServiceDate : RepositoryException(R.string.repository_error_invalid_service_date)
    data object InvalidServicePart : RepositoryException(R.string.repository_error_invalid_service_part)
    data object MileageSequenceMismatch : RepositoryException(R.string.repository_error_mileage_sequence_mismatch)
    data object MileageDecreaseNeedsConfirmation : RepositoryException(R.string.repository_error_mileage_decrease_needs_confirmation)

    data object FuelExpenseMustBeFuelRecord : RepositoryException(R.string.repository_error_fuel_expense_must_be_fuel_record)
}
