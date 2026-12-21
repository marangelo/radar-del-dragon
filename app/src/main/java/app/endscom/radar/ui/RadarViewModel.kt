package app.endscom.radar.ui

import android.app.Application
import android.content.Context
import android.hardware.GeomagneticField
import android.location.Location
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.endscom.radar.data.Ball
import app.endscom.radar.data.BallRepository
import app.endscom.radar.data.Geo
import app.endscom.radar.sensors.HeadingSensor
import app.endscom.radar.sensors.LocationTracker
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Escalas del radar: radio visible en metros. */
enum class RadarScale(val meters: Double, val label: String) {
    FAR(5_000.0, "5 km"),
    MID(1_000.0, "1 km"),
    NEAR(150.0, "150 m"),
}

/** Una esfera tal como se dibuja: distancia y ángulo respecto a hacia dónde miras. */
data class Blip(
    val stars: Int,
    val distanceM: Double,
    val bearingDeg: Double,   // rumbo absoluto (0 = norte)
    val relativeDeg: Double,  // rumbo respecto a la parte de arriba del reloj
)

data class RadarUiState(
    val hasFix: Boolean = false,
    val scale: RadarScale = RadarScale.MID,
    val blips: List<Blip> = emptyList(),
    val remaining: Int = BallRepository.COUNT,
    val selected: Int? = null,
    val compassAvailable: Boolean = true,
    val satellitesSeen: Int = 0,
) {
    val visible: List<Blip> get() = blips.filter { it.distanceM <= scale.meters }
    val nearest: Blip? get() = blips.minByOrNull { it.distanceM }

    /** La más cercana cuando ninguna cabe en la escala actual: se señala con una flecha en el borde. */
    val offRadar: Blip? get() = if (visible.isEmpty()) nearest else null
    val target: Blip? get() = blips.firstOrNull { it.stars == selected } ?: nearest
    val isNear: Boolean get() = (nearest?.distanceM ?: Double.MAX_VALUE) < NEAR_ALERT_M
    val allFound: Boolean get() = hasFix && remaining == 0

    companion object {
        const val NEAR_ALERT_M = 50.0
        const val FOUND_M = 10.0
    }
}

class RadarViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = BallRepository(app)
    private val locationTracker = LocationTracker(app)
    private val headingSensor = HeadingSensor(app)

    private val _state = MutableStateFlow(RadarUiState(compassAvailable = headingSensor.isAvailable))
    val state: StateFlow<RadarUiState> = _state.asStateFlow()

    private var balls: List<Ball>? = repo.load()
    private var lastLocation: Location? = null
    private var magneticHeading = 0.0
    private var declination = 0.0
    private var alertedNear = mutableSetOf<Int>()
    private var jobs: List<Job> = emptyList()

    /** Empieza a escuchar GPS y brújula. Llamar cuando ya hay permiso de ubicación. */
    fun start() {
        if (jobs.isNotEmpty()) return
        jobs = listOf(
            viewModelScope.launch { locationTracker.updates().collect(::onLocation) },
            viewModelScope.launch {
                locationTracker.satellites().collect { (seen, _) ->
                    _state.update { it.copy(satellitesSeen = seen) }
                }
            },
            viewModelScope.launch {
                headingSensor.updates().collect {
                    // Solo redibuja si el reloj giró al menos 1°: evita recomponer por ruido del sensor
                    val diff = abs(((it - magneticHeading + 540) % 360) - 180)
                    if (diff >= 1.0) {
                        magneticHeading = it
                        recompute()
                    }
                }
            },
        )
    }

    /** Deja de escuchar GPS y brújula (app en segundo plano). */
    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
    }

    fun cycleScale() = _state.update {
        val next = RadarScale.entries[(it.scale.ordinal + 1) % RadarScale.entries.size]
        it.copy(scale = next, selected = null)
    }

    /** Bisel: +1 acerca (escala más pequeña), -1 aleja. */
    fun stepScale(direction: Int) = _state.update {
        val i = (it.scale.ordinal + direction).coerceIn(0, RadarScale.entries.lastIndex)
        it.copy(scale = RadarScale.entries[i])
    }

    fun select(stars: Int?) = _state.update { it.copy(selected = stars) }

    /** Nueva búsqueda: esconde 7 esferas nuevas alrededor de donde estás. */
    fun restart() {
        val loc = lastLocation?.takeIf(::isFreshAndAccurate) ?: return
        repo.clear()
        alertedNear.clear()
        balls = repo.generate(loc.latitude, loc.longitude)
        _state.update { it.copy(selected = null) }
        recompute()
    }

    private fun onLocation(loc: Location) {
        lastLocation = loc
        declination = GeomagneticField(
            loc.latitude.toFloat(), loc.longitude.toFloat(), loc.altitude.toFloat(), loc.time,
        ).declination.toDouble()
        // Las esferas se esconden una sola vez y quedan fijas: solo con una posición reciente y precisa,
        // nunca con la última guardada del reloj (puede tener horas o venir de otro lugar)
        if (balls == null && isFreshAndAccurate(loc)) balls = repo.generate(loc.latitude, loc.longitude)
        recompute()
    }

    private fun isFreshAndAccurate(loc: Location): Boolean {
        val ageMs = (SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos) / 1_000_000
        return ageMs <= MAX_FIX_AGE_MS && loc.hasAccuracy() && loc.accuracy <= MAX_FIX_ACCURACY_M
    }

    private companion object {
        const val MAX_FIX_AGE_MS = 2 * 60 * 1000L
        const val MAX_FIX_ACCURACY_M = 100f
    }

    private fun recompute() {
        val loc = lastLocation ?: return
        var current = balls ?: return
        val heading = Geo.norm360(magneticHeading + declination)
        val result = FloatArray(2)

        val blips = mutableListOf<Blip>()
        var changed = false
        current = current.map { ball ->
            if (ball.found) return@map ball
            Location.distanceBetween(loc.latitude, loc.longitude, ball.lat, ball.lon, result)
            val dist = result[0].toDouble()
            if (dist <= RadarUiState.FOUND_M) {
                changed = true
                vibrate(longArrayOf(0, 120, 80, 120, 80, 400))
                return@map ball.copy(found = true)
            }
            val bearing = Geo.norm360(result[1].toDouble())
            blips += Blip(ball.stars, dist, bearing, Geo.norm360(bearing - heading))
            ball
        }
        if (changed) {
            balls = current
            repo.save(current)
        }
        checkNearAlert(blips)

        _state.update { s ->
            s.copy(
                hasFix = true,
                blips = blips,
                remaining = blips.size,
                selected = s.selected?.takeIf { sel -> blips.any { it.stars == sel } },
            )
        }
    }

    /** Vibra una vez al entrar a menos de 50 m de una esfera; se rearma al alejarse de nuevo. */
    private fun checkNearAlert(blips: List<Blip>) {
        for (b in blips) {
            if (b.distanceM < RadarUiState.NEAR_ALERT_M && alertedNear.add(b.stars)) {
                vibrate(longArrayOf(0, 200, 120, 200))
            } else if (b.distanceM > RadarUiState.NEAR_ALERT_M + 20) {
                alertedNear.remove(b.stars)
            }
        }
    }

    private fun vibrate(pattern: LongArray) {
        val ctx = getApplication<Application>()
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }
}
