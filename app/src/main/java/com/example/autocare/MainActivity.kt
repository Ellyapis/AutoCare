package com.example.autocare

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.NavigationUI
import androidx.navigation.ui.setupActionBarWithNavController
import com.example.autocare.data.backup.LocalBackupManager
import com.example.autocare.data.local.AutoCareDatabaseProvider
import com.example.autocare.data.work.LocalBackupWorker
import com.example.autocare.databinding.ActivityMainBinding
import com.example.autocare.databinding.ActivityRecoveryBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var navController: NavController
    private lateinit var appBarConfiguration: AppBarConfiguration
    private lateinit var themeViewModel: ThemeModeViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        if (LocalBackupManager(this).needsRecovery()) {
            // Fragments must not be recreated until storage is ready.
            super.onCreate(null)
            showRecovery()
            return
        }
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        if (savedInstanceState == null) {
            binding.mainNavHost.alpha = 0f
            binding.mainNavHost.animate().alpha(1f).setDuration(230L).start()
        }
        setSupportActionBar(binding.topAppBar)
        binding.openAuthor.setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
        LocalBackupWorker.scheduleDaily(applicationContext)
        com.example.autocare.data.work.DocumentExpirationWorker.schedule(applicationContext)
        com.example.autocare.data.work.DocumentExpirationWorker.checkNow(applicationContext)
        lifecycleScope.launch {
            val database = AutoCareDatabaseProvider.get(applicationContext)
            database.vehicleDao().observeAll().first().forEach { vehicle ->
                com.example.autocare.data.work.ReminderNotificationWorker.checkNow(applicationContext, vehicle.id)
            }
        }
        themeViewModel = ViewModelProvider(this)[ThemeModeViewModel::class.java]

        val navHost = supportFragmentManager
            .findFragmentById(R.id.main_nav_host) as NavHostFragment
        navController = navHost.navController
        val topLevelDestinations = setOf(
            R.id.homeFragment,
            R.id.fuelFragment,
            R.id.serviceFragment,
            R.id.statsFragment,
            R.id.garageFragment,
        )
        appBarConfiguration = AppBarConfiguration(topLevelDestinations)
        setupActionBarWithNavController(navController, appBarConfiguration)
        NavigationUI.setupWithNavController(binding.bottomNavigation, navController)
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            if (item.itemId == R.id.homeFragment &&
                navController.currentDestination?.id != R.id.homeFragment &&
                navController.popBackStack(R.id.homeFragment, inclusive = false, saveState = true)
            ) {
                true
            } else {
                NavigationUI.onNavDestinationSelected(item, navController)
            }
        }
        navController.addOnDestinationChangedListener { _, destination, arguments ->
            binding.openAuthor.isVisible = destination.id == R.id.homeFragment
            binding.bottomNavigation.isVisible = destination.id in topLevelDestinations
            if (destination.id == R.id.serviceFormFragment) {
                binding.topAppBar.setTitle(when {
                    (arguments?.getLong("serviceRecordId") ?: 0L) > 0L -> R.string.service_form_edit_title
                    (arguments?.getLong("reminderId") ?: 0L) > 0L -> R.string.service_record_completion
                    else -> R.string.service_form_add_title
                })
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                themeViewModel.mode.collect { mode ->
                    val nightMode = when (mode) {
                        ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                        ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                        ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
                    }
                    if (AppCompatDelegate.getDefaultNightMode() != nightMode) {
                        AppCompatDelegate.setDefaultNightMode(nightMode)
                    }
                }
            }
        }
    }

    internal fun openFuelTab() {
        binding.bottomNavigation.selectedItemId = R.id.fuelFragment
    }

    internal fun openServiceTab() {
        binding.bottomNavigation.selectedItemId = R.id.serviceFragment
    }

    private fun showRecovery() {
        val recovery = ActivityRecoveryBinding.inflate(layoutInflater)
        setContentView(recovery.root)
        recovery.recoveryRetry.setOnClickListener { recreate() }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    AutoCareDatabaseProvider.prepareStorage(applicationContext)
                }
                recreate()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.e("AutoCareBackup", "Database recovery could not finish", failure)
                recovery.recoveryProgress.isVisible = false
                recovery.recoveryMessage.setText(R.string.recovery_failed)
                recovery.recoveryRetry.isVisible = true
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean =
        (::navController.isInitialized && NavigationUI.navigateUp(navController, appBarConfiguration)) ||
            super.onSupportNavigateUp()
}
