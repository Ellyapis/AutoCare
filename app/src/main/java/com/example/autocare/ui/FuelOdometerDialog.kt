package com.example.autocare.ui

import android.app.Dialog
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.example.autocare.R

class FuelOdometerDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val update = requireArguments()
        return AlertDialog.Builder(requireContext())
            .setTitle(R.string.fuel_odometer_title)
            .setMessage(getString(R.string.fuel_odometer_message, update.getLong(MILEAGE)))
            .setNegativeButton(R.string.fuel_odometer_keep, null)
            .setPositiveButton(R.string.fuel_odometer_confirm) { _, _ ->
                parentFragmentManager.setFragmentResult(RESULT, update)
            }
            .create()
    }

    companion object {
        internal const val RESULT = "fuel_odometer_result"
        internal const val VEHICLE = "vehicle"
        internal const val RECORD = "record"
        internal const val MILEAGE = "mileage"

        internal fun newInstance(vehicleId: Long, recordId: Long, mileageKm: Long) =
            FuelOdometerDialog().apply {
                arguments = Bundle().apply {
                    putLong(VEHICLE, vehicleId)
                    putLong(RECORD, recordId)
                    putLong(MILEAGE, mileageKm)
                }
            }
    }
}
