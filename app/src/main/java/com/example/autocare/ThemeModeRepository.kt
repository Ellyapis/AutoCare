package com.example.autocare

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal val Context.preferences by preferencesDataStore(name = "user_preferences")

class ThemeModeRepository(context: Context) {
    private val dataStore = context.applicationContext.preferences
    private val themeKey = stringPreferencesKey("theme_mode")

    val mode: Flow<ThemeMode> = dataStore.data.map { preferences ->
        preferences[themeKey]?.let { saved -> ThemeMode.entries.firstOrNull { it.name == saved } }
            ?: ThemeMode.SYSTEM
    }

    suspend fun select(mode: ThemeMode) {
        dataStore.edit { it[themeKey] = mode.name }
    }
}
