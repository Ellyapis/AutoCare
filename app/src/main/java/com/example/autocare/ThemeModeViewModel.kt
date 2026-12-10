package com.example.autocare

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ThemeModeViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ThemeModeRepository(application)

    val mode: StateFlow<ThemeMode> = repository.mode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeMode.SYSTEM)

    fun select(mode: ThemeMode) {
        viewModelScope.launch { repository.select(mode) }
    }
}
