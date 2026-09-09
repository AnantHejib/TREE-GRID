package com.treesurvey.app.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Non-secret device preferences. Authentication credentials are never stored here. */
object AppSettings {
    private const val FILE = "treegrid_settings"
    private var context: Context? = null

    var autoCalibration by mutableStateOf(true); private set
    var requireLocation by mutableStateOf(true); private set
    var showAdvancedOverlay by mutableStateOf(false); private set
    var profileName by mutableStateOf("Guest surveyor"); private set
    var profileEmail by mutableStateOf(""); private set
    var cloudServerUrl by mutableStateOf(""); private set

    fun initialize(appContext: Context) {
        context = appContext.applicationContext
        val prefs = context!!.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        autoCalibration = prefs.getBoolean("auto_calibration", true)
        requireLocation = prefs.getBoolean("require_location", true)
        showAdvancedOverlay = prefs.getBoolean("advanced_overlay", false)
        profileName = prefs.getString("profile_name", "Guest surveyor") ?: "Guest surveyor"
        profileEmail = prefs.getString("profile_email", "") ?: ""
        cloudServerUrl = prefs.getString("cloud_server_url", "") ?: ""
        ThemeState.setDarkMode(prefs.getBoolean("dark_mode", true), persist = false)
    }

    fun updateAutoCalibration(value: Boolean) { autoCalibration = value; save("auto_calibration", value) }
    fun updateRequireLocation(value: Boolean) { requireLocation = value; save("require_location", value) }
    fun updateShowAdvancedOverlay(value: Boolean) { showAdvancedOverlay = value; save("advanced_overlay", value) }
    fun setProfile(name: String, email: String) {
        profileName = name.ifBlank { "Guest surveyor" }
        profileEmail = email.trim()
        context?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.edit()
            ?.putString("profile_name", profileName)?.putString("profile_email", profileEmail)?.apply()
    }
    fun updateCloudServerUrl(value: String) {
        cloudServerUrl = value.trim().trimEnd('/')
        context?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.edit()
            ?.putString("cloud_server_url", cloudServerUrl)?.apply()
    }
    fun persistDarkMode(value: Boolean) { save("dark_mode", value) }
    private fun save(key: String, value: Boolean) {
        context?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.edit()?.putBoolean(key, value)?.apply()
    }
}
