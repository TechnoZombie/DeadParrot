package tz.deadparrot.control

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Repository.init(this)
        setContent { Root() }
    }

    @Composable
    private fun Root() {
        val state by Repository.state.collectAsState()
        val lifecycleOwner = LocalLifecycleOwner.current

        // Only poll at the faster UI rate while visible; the service keeps going when not.
        androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
            var visible = false
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> if (!visible) { visible = true; Repository.uiVisible(true) }
                    Lifecycle.Event.ON_STOP -> if (visible) { visible = false; Repository.uiVisible(false) }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                if (visible) Repository.uiVisible(false)
            }
        }

        val notificationPermission = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { }
        LaunchedEffect(Unit) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        var ignoringBattery by remember { mutableStateOf(isIgnoringBatteryOptimizations()) }
        val resumeObserverOwner = LocalLifecycleOwner.current
        androidx.compose.runtime.DisposableEffect(resumeObserverOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) ignoringBattery = isIgnoringBatteryOptimizations()
            }
            resumeObserverOwner.lifecycle.addObserver(observer)
            onDispose { resumeObserverOwner.lifecycle.removeObserver(observer) }
        }

        ControlApp(
            state = state,
            keepAlive = Repository.keepAlive.collectAsState().value,
            remoteAudio = Repository.remoteAudio.collectAsState().value,
            remoteVolume = Repository.remoteVolume.collectAsState().value,
            serverUrl = Repository.serverUrl,
            token = Repository.token,
            batteryUnrestricted = ignoringBattery,
            onRequestBatteryExemption = { requestBatteryExemption() },
        )
    }

    private fun isIgnoringBatteryOptimizations(): Boolean =
        (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    private fun requestBatteryExemption() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:$packageName"))
        try {
            startActivity(intent)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}
