package com.example.autocare.ui

import android.content.Context
import com.example.autocare.R
import com.example.autocare.data.repository.ReminderWithState
import com.example.autocare.data.repository.SERVICE_SOON_DAYS
import com.example.autocare.data.repository.SERVICE_SOON_KM

internal val maintenanceReminderOrder = compareBy<ReminderWithState> { !it.isOverdue }
    .thenBy { state ->
        minOf(
            state.daysUntilDue?.let { it.toDouble() / SERVICE_SOON_DAYS } ?: Double.POSITIVE_INFINITY,
            state.remainingMileageKm?.let { it.toDouble() / SERVICE_SOON_KM } ?: Double.POSITIVE_INFINITY,
        )
    }
    .thenBy { it.reminder.id }

internal fun Context.maintenanceDate(state: ReminderWithState): String? =
    state.reminder.dueDate?.let {
        getString(R.string.service_deadline_date, it.displayDate())
    }

internal fun Context.maintenanceRemaining(state: ReminderWithState): List<String> {
    return listOfNotNull(
        state.remainingMileageKm?.let { mileage ->
            if (mileage == 0L) getString(R.string.service_mileage_overdue)
            else getString(R.string.service_distance_left, wholeNumber(mileage))
        },
        state.daysUntilDue?.let { days ->
            when {
                days < 0 -> getString(R.string.service_date_overdue)
                days == 0L -> getString(R.string.service_due_today)
                else -> resources.getQuantityString(
                    R.plurals.service_days_left, days.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), wholeNumber(days),
                )
            }
        },
    )
}
