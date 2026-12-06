package com.steadfast.wear

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.steadfast.core.CravingCategory
import com.steadfast.core.WearSyncContract
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Galaxy Watch 7 (Wear OS) companion:
 * - Reads live Heart Rate (BODY_SENSORS) + accelerometer movement state
 * - Streams WatchSignal updates to Phone Hub every 15s via Wear Data Layer
 * - One-tap Craving SOS / Sugar Urge buttons + 90-second Urge Surfing timer
 */
class WearMainActivity : ComponentActivity(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private var hrSensor: Sensor? = null
    private var accelSensor: Sensor? = null

    private var liveHrBpm by mutableDoubleStateOf(0.0)
    private var isMoving by mutableStateOf(false)
    private var sensorGranted by mutableStateOf(false)
    private var bgSensorGranted by mutableStateOf(false)
    private var syncStatus by mutableStateOf("Phone: checking...")
    private var lastSentSignalMs = 0L

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        sensorGranted = granted
        if (granted) {
            registerSensors()
            checkAndRequestBgSensor()
        }
    }

    private val bgPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        bgSensorGranted = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sensorManager = getSystemService(SensorManager::class.java)
        hrSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        val dataClient = Wearable.getDataClient(this)
        Wearable.getNodeClient(this).connectedNodes
            .addOnSuccessListener { nodes ->
                syncStatus = if (nodes.isEmpty()) "Phone: 0 nodes" else "Phone: ${nodes.size} connected"
            }
            .addOnFailureListener { err ->
                syncStatus = "Node err: ${err.javaClass.simpleName}"
            }

        sensorGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.BODY_SENSORS
        ) == PackageManager.PERMISSION_GRANTED
        bgSensorGranted = hasBgSensorPermission()

        if (!sensorGranted) {
            permissionLauncher.launch(Manifest.permission.BODY_SENSORS)
        }

        setContent {
            MaterialTheme {
                WearCravingScreen(
                    liveHrBpm = liveHrBpm,
                    isMoving = isMoving,
                    sensorGranted = sensorGranted,
                    bgSensorGranted = bgSensorGranted,
                    syncStatus = syncStatus,
                    onRequestSensorPermission = {
                        permissionLauncher.launch(Manifest.permission.BODY_SENSORS)
                    },
                    onRequestBgSensorPermission = {
                        checkAndRequestBgSensor()
                    },
                    onCravingTap = { category ->
                        val req = PutDataMapRequest.create(WearSyncContract.PATH_CRAVING_TAP).apply {
                            dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                            dataMap.putString(WearSyncContract.KEY_CRAVING_CATEGORY, category.name)
                        }.asPutDataRequest().setUrgent()
                        dataClient.putDataItem(req)
                            .addOnSuccessListener { syncStatus = "Craving sent" }
                            .addOnFailureListener { err -> syncStatus = "Send err: ${err.message}" }
                    }
                )
            }
        }
    }

    private fun hasBgSensorPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.BODY_SENSORS_BACKGROUND
            ) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    private fun checkAndRequestBgSensor() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasBgSensorPermission()) {
            bgPermissionLauncher.launch(Manifest.permission.BODY_SENSORS_BACKGROUND)
        }
    }

    override fun onResume() {
        super.onResume()
        if (sensorGranted) registerSensors()
    }

    override fun onPause() {
        sensorManager.unregisterListener(this)
        super.onPause()
    }

    private fun registerSensors() {
        hrSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        accelSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        when (event.sensor.type) {
            Sensor.TYPE_HEART_RATE -> {
                val bpm = event.values.firstOrNull()?.toDouble() ?: 0.0
                if (bpm > 25.0) {
                    liveHrBpm = bpm
                    maybeSendWatchSignal(bpm, isMoving)
                }
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val mag = sqrt(x * x + y * y + z * z)
                // Gravity is ~9.81 m/s^2; sustained deviation > 1.2 indicates active movement
                isMoving = abs(mag - 9.81f) > 1.2f
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun maybeSendWatchSignal(bpm: Double, moving: Boolean) {
        val now = System.currentTimeMillis()
        if (now - lastSentSignalMs < 15_000L) return
        lastSentSignalMs = now

        val req = PutDataMapRequest.create(WearSyncContract.PATH_WATCH_SIGNAL).apply {
            dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, now)
            dataMap.putDouble(WearSyncContract.KEY_HEART_RATE, bpm)
            dataMap.putBoolean(WearSyncContract.KEY_IS_MOVING, moving)
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(this).putDataItem(req)
            .addOnSuccessListener { syncStatus = "Synced HR ${bpm.toInt()}" }
            .addOnFailureListener { err -> syncStatus = "HR err: ${err.javaClass.simpleName}" }
    }
}

@Composable
private fun WearCravingScreen(
    liveHrBpm: Double,
    isMoving: Boolean,
    sensorGranted: Boolean,
    bgSensorGranted: Boolean,
    syncStatus: String,
    onRequestSensorPermission: () -> Unit,
    onRequestBgSensorPermission: () -> Unit,
    onCravingTap: (CravingCategory) -> Unit
) {
    var surfRemainingSec by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Tap if an urge hits") }

    LaunchedEffect(surfRemainingSec) {
        if (surfRemainingSec > 0) {
            delay(1_000L)
            surfRemainingSec -= 1
            if (surfRemainingSec == 0) {
                statusText = "Wave passed. Well done."
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val hrLabel = when {
            !sensorGranted -> "Tap to allow HR sensor"
            liveHrBpm > 0.0 -> "${liveHrBpm.toInt()} bpm • ${if (isMoving) "Moving" else "Resting"}"
            else -> "Reading HR..."
        }
        Text(
            text = if (surfRemainingSec > 0) "Breathe: ${surfRemainingSec}s" else statusText,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.title3
        )
        Text(
            text = "$hrLabel | $syncStatus",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.caption2,
            modifier = Modifier.padding(top = 2.dp)
        )
        if (!sensorGranted) {
            Button(
                onClick = onRequestSensorPermission,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                colors = ButtonDefaults.secondaryButtonColors()
            ) {
                Text("Allow HR Sensor")
            }
        } else if (!bgSensorGranted) {
            Button(
                onClick = onRequestBgSensorPermission,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                colors = ButtonDefaults.secondaryButtonColors()
            ) {
                Text("Allow BG HR")
            }
        }
        Button(
            onClick = {
                onCravingTap(CravingCategory.PORN)
                surfRemainingSec = 90
                statusText = "Pause & step away"
            },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            colors = ButtonDefaults.primaryButtonColors()
        ) {
            Text("Craving SOS (90s)")
        }
        Button(
            onClick = {
                onCravingTap(CravingCategory.SUGAR)
                surfRemainingSec = 90
                statusText = "Drink water, wait 90s"
            },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            colors = ButtonDefaults.secondaryButtonColors()
        ) {
            Text("Sugar Urge (90s)")
        }
    }
}
