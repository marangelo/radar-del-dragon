package app.endscom.radar.data

import android.content.Context
import kotlin.random.Random

/** Una esfera escondida en el mundo real. */
data class Ball(
    val stars: Int,
    val lat: Double,
    val lon: Double,
    val found: Boolean = false,
)

/**
 * Guarda las 7 esferas en el reloj. Se generan una sola vez alrededor del primer
 * punto GPS y se quedan fijas: solo te acercas a ellas caminando de verdad.
 */
class BallRepository(context: Context) {
    private val prefs = context.getSharedPreferences("radar_balls", Context.MODE_PRIVATE)

    fun load(): List<Ball>? {
        val raw = prefs.getString(KEY, null) ?: return null
        return raw.split(";").mapNotNull { line ->
            val p = line.split(",")
            if (p.size != 4) null
            else Ball(p[0].toInt(), p[1].toDouble(), p[2].toDouble(), p[3] == "1")
        }.takeIf { it.size == COUNT }
    }

    fun save(balls: List<Ball>) {
        val raw = balls.joinToString(";") { "${it.stars},${it.lat},${it.lon},${if (it.found) 1 else 0}" }
        prefs.edit().putString(KEY, raw).apply()
    }

    /** Reparte 7 esferas entre [MIN_DIST_M] y [MAX_DIST_M] alrededor de (lat, lon). */
    fun generate(lat: Double, lon: Double, random: Random = Random.Default): List<Ball> {
        val baseAngle = random.nextDouble(0.0, 360.0)
        val (minD, maxD) = if (TEST_MODE) TEST_MIN_DIST_M to TEST_MAX_DIST_M else MIN_DIST_M to MAX_DIST_M
        // Cada esfera en su propio "anillo" de distancia y su propia dirección, para que nunca se amontonen.
        // Saltando de 3 en 3 anillos (3 y 7 no tienen divisores comunes), dos direcciones vecinas
        // siempre quedan separadas al menos 2 anillos.
        val band = (maxD - minD) / COUNT
        val offset = random.nextInt(COUNT)
        val bands = (0 until COUNT).map { (it * 3 + offset) % COUNT }
        val balls = (1..COUNT).map { stars ->
            val bearing = Geo.norm360(baseAngle + stars * (360.0 / COUNT) + random.nextDouble(-12.0, 12.0))
            val start = minD + bands[stars - 1] * band
            val dist = random.nextDouble(start + band * 0.15, start + band * 0.85)
            val (bLat, bLon) = Geo.destination(lat, lon, bearing, dist)
            Ball(stars, bLat, bLon)
        }
        save(balls)
        return balls
    }

    fun clear() = prefs.edit().remove(KEY).apply()

    companion object {
        const val COUNT = 7
        const val MIN_DIST_M = 300.0
        const val MAX_DIST_M = 4_500.0
        /** true = esferas cerca (100–950 m) para probar; false = búsqueda real (300 m – 4,5 km). */
        const val TEST_MODE = false
        const val TEST_MIN_DIST_M = 100.0
        const val TEST_MAX_DIST_M = 950.0
        private const val KEY = "balls_v6"
    }
}
