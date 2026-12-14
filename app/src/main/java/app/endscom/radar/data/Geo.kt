package app.endscom.radar.data

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

object Geo {
    private const val EARTH_RADIUS_M = 6_371_000.0

    /** Punto a [distanceM] metros de (lat, lon) en el rumbo [bearingDeg] (0 = norte). */
    fun destination(lat: Double, lon: Double, bearingDeg: Double, distanceM: Double): Pair<Double, Double> {
        val d = distanceM / EARTH_RADIUS_M
        val b = Math.toRadians(bearingDeg)
        val lat1 = Math.toRadians(lat)
        val lon1 = Math.toRadians(lon)
        val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(b))
        val lon2 = lon1 + atan2(sin(b) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
        return Math.toDegrees(lat2) to ((Math.toDegrees(lon2) + 540) % 360 - 180)
    }

    /** Normaliza un ángulo a [0, 360). */
    fun norm360(deg: Double): Double = ((deg % 360) + 360) % 360

    private val DIRS = listOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")

    /** Punto cardinal en español para un rumbo absoluto. */
    fun cardinal(bearingDeg: Double): String = DIRS[(Math.round(norm360(bearingDeg) / 45.0) % 8).toInt()]

    fun formatDistance(m: Double): String =
        if (m >= 1000) String.format("%.1f km", m / 1000).replace('.', ',')
        else "${m.toInt()} m"
}
