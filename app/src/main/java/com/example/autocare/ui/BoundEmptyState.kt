package com.example.autocare.ui

import com.example.autocare.R
import com.example.autocare.databinding.ViewEmptyStateBinding
import com.example.autocare.databinding.ViewMetricCardBinding

internal fun ViewEmptyStateBinding.setContent(title: Int, message: Int, icon: Int = R.drawable.ic_car) {
    emptyTitle.setText(title)
    emptyMessage.setText(message)
    emptyIcon.setImageResource(icon)
}

internal fun ViewMetricCardBinding.setContent(title: Int) {
    metricTitle.setText(title)
    metricValue.setText(R.string.no_value)
}
