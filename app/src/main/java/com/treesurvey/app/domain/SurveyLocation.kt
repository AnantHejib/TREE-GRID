package com.treesurvey.app.domain

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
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
