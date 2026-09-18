package com.treesurvey.app.domain

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow

data class SurveyLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Float?,
    val timestampMs: Long,
    val source: String,
    val elapsedRealtimeNanos: Long = 0L
) {
    companion object {
        fun validCoordinates(latitude: Double, longitude: Double) =
            latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0

        fun isFresh(ageNanos: Long, accuracyM: Float) =
            ageNanos in 0..120_000_000_000L && accuracyM.isFinite() && accuracyM in 0f..100f
    }
}

/**
 * Singleton Location Tracker that maintains the user's live coordinates
 * across all survey modes and guarantees immediate retrieval upon capture.
 */
object SurveyLocationTracker {
    private val _currentLocation = MutableStateFlow<SurveyLocation?>(null)
    val currentLocation: StateFlow<SurveyLocation?> = _currentLocation.asStateFlow()

    private var isTracking = false
    private var activeListener: LocationListener? = null

    fun isGpsEnabled(context: Context): Boolean {
        val manager = context.getSystemService(LocationManager::class.java) ?: return false
        return LocationManagerCompat.isLocationEnabled(manager)
    }

    fun hasPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun openLocationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    fun start(context: Context) {
        val appContext = context.applicationContext
        if (!hasPermission(appContext)) return

        val manager = appContext.getSystemService(LocationManager::class.java) ?: return

        // Immediately read last known location as fallback
        getLastKnown(manager)?.let { loc ->
            if (_currentLocation.value == null) {
                _currentLocation.value = loc
            }
        }

        if (isTracking) return
        val precise = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (SurveyLocation.validCoordinates(location.latitude, location.longitude)) {
                    val acc = if (location.hasAccuracy()) location.accuracy else 8f
                    _currentLocation.value = SurveyLocation(
                        latitude = location.latitude,
                        longitude = location.longitude,
                        accuracyM = acc,
                        timestampMs = if (location.time > 0) location.time else System.currentTimeMillis(),
                        source = location.provider ?: "device_gps",
                        elapsedRealtimeNanos = location.elapsedRealtimeNanos
                    )
                }
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        activeListener = listener

        try {
            val providers = listOfNotNull(if (precise) LocationManager.GPS_PROVIDER else null, LocationManager.NETWORK_PROVIDER)
            providers.filter { manager.isProviderEnabled(it) }.forEach { provider ->
                manager.getLastKnownLocation(provider)?.let { loc ->
                    if (SurveyLocation.validCoordinates(loc.latitude, loc.longitude)) {
                        _currentLocation.value = SurveyLocation(
                            loc.latitude, loc.longitude,
                            if (loc.hasAccuracy()) loc.accuracy else 10f,
                            if (loc.time > 0) loc.time else System.currentTimeMillis(),
                            loc.provider ?: "last_known", loc.elapsedRealtimeNanos
                        )
                    }
                }
                manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
            }
            isTracking = true
        } catch (_: SecurityException) { }
    }

    private fun getLastKnown(manager: LocationManager): SurveyLocation? {
        try {
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            for (p in providers) {
                if (manager.isProviderEnabled(p)) {
                    manager.getLastKnownLocation(p)?.let { loc ->
                        if (SurveyLocation.validCoordinates(loc.latitude, loc.longitude)) {
                            return SurveyLocation(
                                latitude = loc.latitude,
                                longitude = loc.longitude,
                                accuracyM = if (loc.hasAccuracy()) loc.accuracy else 15f,
                                timestampMs = if (loc.time > 0) loc.time else System.currentTimeMillis(),
                                source = loc.provider ?: "last_known",
                                elapsedRealtimeNanos = loc.elapsedRealtimeNanos
                            )
                        }
                    }
                }
            }
        } catch (_: SecurityException) { }
        return null
    }

    fun getCurrentOrLastKnown(context: Context): SurveyLocation? {
        val current = _currentLocation.value
        if (current != null) return current

        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val last = getLastKnown(manager)
        if (last != null) {
            _currentLocation.value = last
        }
        return last
    }
}

/** Foreground-only observation; camera screen disposal removes every location listener. */
class SurveyLocationProvider(private val context: Context) {
    fun observe() = callbackFlow<SurveyLocation> {
        val manager = context.getSystemService(LocationManager::class.java)
        val precise = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!precise && !coarse) { close(); return@callbackFlow }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (location.hasAccuracy() && SurveyLocation.validCoordinates(location.latitude, location.longitude) &&
                    SurveyLocation.isFresh(SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos, location.accuracy)) {
                    trySend(SurveyLocation(location.latitude, location.longitude, location.accuracy, location.time,
                        "phone_gps", location.elapsedRealtimeNanos))
                }
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("Legacy location callback")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        try {
            val providers = listOfNotNull(if (precise) LocationManager.GPS_PROVIDER else null, LocationManager.NETWORK_PROVIDER)
            providers.filter { manager.isProviderEnabled(it) }.forEach { provider ->
                manager.getLastKnownLocation(provider)?.let(listener::onLocationChanged)
                manager.requestLocationUpdates(provider, 2000L, 0f, listener, Looper.getMainLooper())
            }
        } catch (_: SecurityException) { close() }
        awaitClose { manager.removeUpdates(listener) }
    }
}
