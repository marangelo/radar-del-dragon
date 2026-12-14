package app.endscom.radar.sensors

import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssStatus
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Posición real del reloj (GPS), actualizada cada ~2 s mientras la app está abierta. */
class LocationTracker(context: Context) {
    private val client = LocationServices.getFusedLocationProviderClient(context)

    @SuppressLint("MissingPermission") // Se llama solo después de conceder el permiso
    fun updates(): Flow<Location> = callbackFlow {
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { trySend(it) }
            }
        }
        // La última posición conocida pinta el radar al instante mientras llega el GPS fino
        client.lastLocation.addOnSuccessListener { it?.let { loc -> trySend(loc) } }
        client.requestLocationUpdates(REQUEST, callback, Looper.getMainLooper())
        awaitClose { client.removeLocationUpdates(callback) }
    }

    private val locationManager = context.getSystemService(LocationManager::class.java)

    /** Satélites que el reloj ve y cuántos usa: sirve para mostrar progreso mientras no hay posición. */
    @SuppressLint("MissingPermission")
    fun satellites(): Flow<Pair<Int, Int>> = callbackFlow {
        val callback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var used = 0
                for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
                trySend(status.satelliteCount to used)
            }
        }
        locationManager.registerGnssStatusCallback(callback, Handler(Looper.getMainLooper()))
        awaitClose { locationManager.unregisterGnssStatusCallback(callback) }
    }

    companion object {
        val REQUEST: LocationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2_000L)
            .setMinUpdateIntervalMillis(1_000L)
            .build()
    }
}
