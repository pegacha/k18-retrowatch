package io.github.pegacha.retrowatch.weather

import android.annotation.SuppressLint
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.util.Log
import io.github.pegacha.retrowatch.data.Permissions
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Finds the phone's approximate location and the town and country it is in.
 * Only works while the app is open: background location needs a permission we don't ask for.
 */
class PlaceFinder(private val context: Context) {

    private val locationManager = context.getSystemService(LocationManager::class.java)

    suspend fun currentPlace(): Place? {
        if (!Permissions.hasLocation(context)) return null
        val location = findLocation() ?: return null

        val latitude = roundToHundredths(location.latitude)
        val longitude = roundToHundredths(location.longitude)
        val address = findAddress(latitude, longitude)
        return Place(
            latitude = latitude,
            longitude = longitude,
            city = address?.locality ?: address?.subAdminArea ?: address?.adminArea ?: "",
            countryCode = address?.countryCode ?: "",
        )
    }

    @SuppressLint("MissingPermission") // checked in currentPlace()
    private suspend fun findLocation(): Location? {
        val providers = locationManager.getProviders(true)
        val preferredProvider = PROVIDER_PREFERENCE.firstOrNull { it in providers }

        if (preferredProvider != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val fresh = withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    val cancellation = CancellationSignal()
                    continuation.invokeOnCancellation { cancellation.cancel() }
                    locationManager.getCurrentLocation(preferredProvider, cancellation, context.mainExecutor) { location ->
                        continuation.resume(location)
                    }
                }
            }
            if (fresh != null) return fresh
        }

        // Older Android, or no fix in time: use the most recent location any provider remembers.
        return providers.mapNotNull { locationManager.getLastKnownLocation(it) }.maxByOrNull { it.time }
    }

    private suspend fun findAddress(latitude: Double, longitude: Double): Address? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())

        val address = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { continuation ->
                    geocoder.getFromLocation(latitude, longitude, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            continuation.resume(addresses.firstOrNull())
                        }

                        override fun onError(errorMessage: String?) {
                            continuation.resume(null)
                        }
                    })
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull()
                }
            }
        } catch (error: IOException) {
            Log.w(TAG, "Geocoder failed", error)
            null
        }

        return address
    }

    private fun roundToHundredths(value: Double): Double = (value * 100).roundToLong() / 100.0

    private companion object {
        const val TAG = "PlaceFinder"
        const val LOCATION_TIMEOUT_MS = 10_000L
        val PROVIDER_PREFERENCE = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
    }
}
