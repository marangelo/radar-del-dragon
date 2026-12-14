package app.endscom.radar

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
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
import android.view.WindowManager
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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import app.endscom.radar.ui.RadarScreen
import app.endscom.radar.ui.RadarViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Mientras buscas esferas la pantalla no se apaga
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MaterialTheme { App() }
        }
    }

    @Composable
    private fun App(vm: RadarViewModel = viewModel()) {
        var granted by remember { mutableStateOf(hasLocationPermission()) }
        val launcher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { result -> granted = result.values.any { it } }

        LaunchedEffect(granted) {
            if (granted) vm.start()
            else launcher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }

        // La ubicación del sistema puede estar apagada aunque haya permiso: se revisa al volver a la app
        var locationOn by remember { mutableStateOf(isLocationEnabled()) }
        LifecycleResumeEffect(Unit) {
            locationOn = isLocationEnabled()
            onPauseOrDispose { }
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
