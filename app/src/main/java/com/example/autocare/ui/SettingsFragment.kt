package com.example.autocare.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.example.autocare.R
import com.example.autocare.data.viewmodel.VehicleViewModel
import com.example.autocare.data.work.DocumentExpirationWorker
import com.example.autocare.data.work.ReminderNotificationSettings
import com.example.autocare.data.work.ReminderNotificationWorker
import com.example.autocare.data.work.notificationChannelAvailable
import com.example.autocare.databinding.FragmentSettingsBinding

class SettingsFragment : Fragment(R.layout.fragment_settings) {
    private val vehicles by activityViewModels<VehicleViewModel>()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentSettingsBinding.bind(view)
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vehicles.vehicles.collect { }
            }
        }
        b.serviceNotifications.isChecked = ReminderNotificationSettings.serviceEnabled(context)
        b.documentNotifications.isChecked = ReminderNotificationSettings.documentsEnabled(context)
        b.serviceNotifications.setOnCheckedChangeListener { _, enabled ->
            ReminderNotificationSettings.setService(context, enabled)
            if (enabled) vehicles.vehicles.value.forEach { ReminderNotificationWorker.checkNow(context, it.id) }
        }
        b.documentNotifications.setOnCheckedChangeListener { _, enabled ->
            ReminderNotificationSettings.setDocuments(context, enabled)
            if (enabled) DocumentExpirationWorker.checkNow(context)
        }
        b.systemNotificationSettings.setOnClickListener {
            startActivity(if (android.os.Build.VERSION.SDK_INT >= 26) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
            })
        }
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        b.appVersion.text = getString(R.string.settings_version, version)
    }

    override fun onResume() {
        super.onResume()
        val b = FragmentSettingsBinding.bind(requireView())
        val context = requireContext()
        val blocked = !notificationChannelAvailable(context, "service_reminders") ||
            !notificationChannelAvailable(context, "document_expiration")
        b.notificationStatus.isVisible = blocked
        b.systemNotificationSettings.isVisible = blocked
    }
}
