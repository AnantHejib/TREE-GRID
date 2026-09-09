package com.treesurvey.app.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Global reactive theme state manager for Kinetics TreeGrid.
 * Supports dynamic Dark Mode / Light Mode switching.
 */
object ThemeState {
    var isDarkMode by mutableStateOf(true)

    fun toggleTheme() {
        setDarkMode(!isDarkMode)
    }

    fun setDarkMode(value: Boolean, persist: Boolean = true) {
        isDarkMode = value
        if (persist) AppSettings.persistDarkMode(value)
    }
}
