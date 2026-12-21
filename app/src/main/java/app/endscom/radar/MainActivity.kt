package app.endscom.radar

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.provider.Settings
import androidx.activity.result.IntentSenderRequest
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.endscom.radar.sensors.LocationTracker
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import android.view.WindowManager
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import app.endscom.radar.ui.RadarScreen
import app.endscom.radar.ui.RadarViewModel

class MainActivity : ComponentActivity() {
    private val vm: RadarViewModel by viewModels()

    /** true mientras se ve el radar (no las pantallas de permiso o ubicación apagada). */
    private var radarShown = false

    /**
     * Botón inferior (Atrás) del reloj: cambia la escala; deslizar a la derecha cierra la app.
     * Wear OS entrega los dos como "atrás"; se distinguen por el borde: el deslizamiento empieza en el
     * borde izquierdo o derecho y el botón físico llega sin borde (EDGE_NONE).
     */
    private val backCallback = object : OnBackPressedCallback(true) {
        private var swiping = false

        override fun handleOnBackStarted(backEvent: BackEventCompat) {
            swiping = backEvent.swipeEdge == BackEventCompat.EDGE_LEFT ||
                backEvent.swipeEdge == BackEventCompat.EDGE_RIGHT
        }

        override fun handleOnBackCancelled() {
            swiping = false
        }

        override fun handleOnBackPressed() {
            val wasSwipe = swiping
            swiping = false
            if (radarShown && !wasSwipe) {
                vm.cycleScale()
            } else {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Mientras buscas esferas la pantalla no se apaga
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onBackPressedDispatcher.addCallback(this, backCallback)
        setContent {
            MaterialTheme { App() }
        }
    }

    @Composable
    private fun App() {
        var granted by remember { mutableStateOf(hasLocationPermission()) }
        val launcher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { result -> granted = result.values.any { it } }

        LaunchedEffect(granted) {
            if (!granted) launcher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
        // GPS y brújula solo mientras la app está a la vista: al salir (botón Inicio) se apagan y no gastan batería
        LifecycleStartEffect(granted) {
            if (granted) vm.start()
            onStopOrDispose { vm.stop() }
        }

        // La ubicación del sistema puede estar apagada aunque haya permiso: se revisa al volver a la app
        var locationOn by remember { mutableStateOf(isLocationEnabled()) }
        LifecycleResumeEffect(Unit) {
            locationOn = isLocationEnabled()
            onPauseOrDispose { }
        }
        // …y también al instante si se apaga o enciende con la app abierta (si no, el radar se congela sin avisar)
        DisposableEffect(Unit) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    locationOn = isLocationEnabled()
                }
            }
            ContextCompat.registerReceiver(
                this@MainActivity, receiver,
                IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            onDispose { unregisterReceiver(receiver) }
        }
        val settingsLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult(),
        ) { locationOn = isLocationEnabled() }

        if (granted && !locationOn) {
            MessageScreen(
                text = "La ubicación del reloj está apagada. Actívala para usar el radar.",
                action = "Activar",
            ) {
                requestEnableLocation(
                    onResolvable = { settingsLauncher.launch(IntentSenderRequest.Builder(it).build()) },
                    onEnabled = { locationOn = true },
                )
            }
        } else if (granted) {
            DisposableEffect(Unit) {
                radarShown = true
                onDispose { radarShown = false }
            }
            val state by vm.state.collectAsStateWithLifecycle()
            RadarScreen(
                state = state,
                onCycleScale = vm::cycleScale,
                onStepScale = vm::stepScale,
                onSelect = vm::select,
                onRestart = vm::restart,
            )
        } else {
            MessageScreen(
                text = "El radar necesita tu ubicación para encontrar las esferas.",
                action = "Permitir",
            ) {
                launcher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            }
        }
    }

    private fun isLocationEnabled() =
        LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java))

    /** Muestra el diálogo del sistema para encender la ubicación, o abre Ajustes si no se puede. */
    private fun requestEnableLocation(onResolvable: (PendingIntent) -> Unit, onEnabled: () -> Unit) {
        val request = LocationSettingsRequest.Builder().addLocationRequest(LocationTracker.REQUEST).build()
        LocationServices.getSettingsClient(this).checkLocationSettings(request)
            .addOnSuccessListener { onEnabled() }
            .addOnFailureListener { e ->
                // En Wear OS esta API no existe ("Not implemented"): se abren los Ajustes de ubicación
                if (e is ResolvableApiException) onResolvable(e.resolution)
                else startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
}

@Composable
private fun MessageScreen(text: String, action: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF2B9A3C)).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text,
            textAlign = TextAlign.Center,
            color = Color.White,
        )
        Chip(
            onClick = onClick,
            label = { Text(action, color = Color.White) },
            colors = ChipDefaults.primaryChipColors(backgroundColor = Color(0xFF062410)),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}
