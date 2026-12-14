package app.endscom.radar.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hacia dónde apunta la parte de arriba del reloj, en grados respecto al norte magnético.
 * Usa el vector de rotación y lo suaviza para que el radar no tiemble.
 */
class HeadingSensor(context: Context) {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    val isAvailable: Boolean get() = sensor != null

    fun updates(): Flow<Double> = callbackFlow {
        val rotation = FloatArray(9)
        val orientation = FloatArray(3)
        // Suavizado sobre el círculo (seno/coseno) para no saltar entre 359° y 0°
        var sx = 0.0
        var cx = 1.0
        var first = true
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rotation, event.values)
                SensorManager.getOrientation(rotation, orientation)
                val az = orientation[0].toDouble()
                if (first) {
                    sx = sin(az); cx = cos(az); first = false
                } else {
                    sx += ALPHA * (sin(az) - sx)
                    cx += ALPHA * (cos(az) - cx)
                }
                trySend((Math.toDegrees(atan2(sx, cx)) + 360) % 360)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (sensor != null) {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        }
        awaitClose { manager.unregisterListener(listener) }
    }

    private companion object {
        const val ALPHA = 0.15
    }
}
