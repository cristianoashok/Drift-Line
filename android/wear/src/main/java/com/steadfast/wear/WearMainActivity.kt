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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.PassiveListenerConfig
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.steadfast.core.CravingCategory
import com.steadfast.core.WearSyncContract
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Galaxy Watch 7 (Wear OS) standalone health & urge-protection hub:
 * - Registers Wear Health Services PassiveListenerService for live STEPS_DAILY,
 *   CALORIES_DAILY, DISTANCE_DAILY, HEART_RATE_BPM, and overnight ASLEEP state.
 * - Reads live Heart Rate + accelerometer movement while open and streams to Phone Hub.
 * - One-tap Craving SOS / Sugar Urge buttons + 90-second Urge Surfing timer.
 */
class WearMainActivity : ComponentActivity(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private lateinit var healthStore: WatchHealthStore
    private var hrSensor: Sensor? = null
    private var accelSensor: Sensor? = null
    private var stepCounterSensor: Sensor? = null

    private var liveHrBpm by mutableDoubleStateOf(0.0)
    private var watchStepsToday by mutableLongStateOf(0L)
    private var isMoving by mutableStateOf(false)
    private var sensorGranted by mutableStateOf(false)
    private var activityGranted by mutableStateOf(false)
    private var bgSensorGranted by mutableStateOf(false)
    private var syncStatus by mutableStateOf("Phone: checking...")
    private var lastSentSignalMs = 0L

    private val fgPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        sensorGranted = results[Manifest.permission.BODY_SENSORS] == true || hasBodySensors()
        activityGranted = results[Manifest.permission.ACTIVITY_RECOGNITION] == true || hasActivityRecognition()
        if (sensorGranted) registerSensors()
        if (activityGranted) registerPassiveHealthServices()
        if (sensorGranted && !hasBgSensorPermission()) {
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
        healthStore = WatchHealthStore(this)
        watchStepsToday = healthStore.currentStats().stepsDaily

        sensorManager = getSystemService(SensorManager::class.java)
        hrSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        stepCounterSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)

        val dataClient = Wearable.getDataClient(this)
        Wearable.getNodeClient(this).connectedNodes
            .addOnSuccessListener { nodes ->
                syncStatus = if (nodes.isEmpty()) "Phone: 0 nodes" else "Phone: ${nodes.size} connected"
            }
            .addOnFailureListener { err ->
                syncStatus = "Node err: ${err.javaClass.simpleName}"
            }

        sensorGranted = hasBodySensors()
        activityGranted = hasActivityRecognition()
        bgSensorGranted = hasBgSensorPermission()

        val missingFg = buildList {
            if (!sensorGranted) add(Manifest.permission.BODY_SENSORS)
            if (!activityGranted) add(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        if (missingFg.isNotEmpty()) {
            fgPermissionsLauncher.launch(missingFg.toTypedArray())
        } else {
            registerPassiveHealthServices()
        }

        setContent {
            MaterialTheme {
                WearCravingScreen(
                    liveHrBpm = liveHrBpm,
                    watchStepsToday = watchStepsToday,
                    isMoving = isMoving,
                    sensorGranted = sensorGranted,
                    activityGranted = activityGranted,
                    bgSensorGranted = bgSensorGranted,
                    syncStatus = syncStatus,
                    onRequestFgPermissions = {
                        fgPermissionsLauncher.launch(
                            arrayOf(
                                Manifest.permission.BODY_SENSORS,
                                Manifest.permission.ACTIVITY_RECOGNITION
                            )
                        )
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

    private fun hasBodySensors(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED

    private fun hasActivityRecognition(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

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

    private fun registerPassiveHealthServices() {
        val passiveClient = HealthServices.getClient(this).passiveMonitoringClient
        lifecycleScope.launch {
            runCatching {
                val capabilities = passiveClient.getCapabilitiesAsync().await()
                val supported = capabilities.supportedDataTypesPassiveMonitoring
                val desired = setOf(
                    DataType.STEPS_DAILY,
                    DataType.CALORIES_DAILY,
                    DataType.DISTANCE_DAILY,
                    DataType.HEART_RATE_BPM
                ).filter { it in supported }.toSet()

                if (desired.isEmpty()) return@runCatching

                val config = PassiveListenerConfig.builder()
                    .setDataTypes(desired)
                    .setShouldUserActivityInfoBeRequested(true)
                    .build()

                passiveClient.setPassiveListenerServiceAsync(
                    WatchPassiveDataService::class.java,
                    config
                ).await()
                healthStore.publishToPhone(this@WearMainActivity)
            }.onFailure { err ->
                syncStatus = "Passive err: ${err.javaClass.simpleName}"
            }
        }
    }

    override fun onResume() {
        super.onResume()
        watchStepsToday = healthStore.currentStats().stepsDaily
        if (sensorGranted) registerSensors()
        if (activityGranted) registerPassiveHealthServices()
    }

    override fun onPause() {
        sensorManager.unregisterListener(this)
        super.onPause()
    }

    private fun registerSensors() {
        hrSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        accelSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        if (activityGranted) {
            stepCounterSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        when (event.sensor.type) {
            Sensor.TYPE_STEP_COUNTER -> {
                val bootSteps = event.values.firstOrNull()?.toLong() ?: -1L
                if (bootSteps >= 0L) {
                    healthStore.recordHardwareBootSteps(bootSteps)
                    watchStepsToday = healthStore.currentStats().stepsDaily
                }
            }
            Sensor.TYPE_HEART_RATE -> {
                val bpm = event.values.firstOrNull()?.toDouble() ?: 0.0
                if (bpm > 25.0) {
                    liveHrBpm = bpm
                    watchStepsToday = healthStore.currentStats().stepsDaily
                    maybeSendWatchSignal(bpm, isMoving)
                }
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val mag = sqrt(x * x + y * y + z * z)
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
        healthStore.publishToPhone(this)
    }
}

@Composable
private fun WearCravingScreen(
    liveHrBpm: Double,
    watchStepsToday: Long,
    isMoving: Boolean,
    sensorGranted: Boolean,
    activityGranted: Boolean,
    bgSensorGranted: Boolean,
    syncStatus: String,
    onRequestFgPermissions: () -> Unit,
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
            !sensorGranted -> "Allow HR & Steps"
            liveHrBpm > 0.0 -> "${liveHrBpm.toInt()} bpm • $watchStepsToday steps"
            else -> "Reading HR • $watchStepsToday steps"
        }
        Text(
            text = if (surfRemainingSec > 0) "Breathe: ${surfRemainingSec}s" else statusText,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.title3
        )
        Text(
            text = "$hrLabel | ${if (isMoving) "Moving" else "Resting"}",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.caption2,
            modifier = Modifier.padding(top = 2.dp)
        )
        Text(
            text = syncStatus,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.caption2
        )
        if (!sensorGranted || !activityGranted) {
            Button(
                onClick = onRequestFgPermissions,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                colors = ButtonDefaults.secondaryButtonColors()
            ) {
                Text("Allow Watch Sensors")
            }
        } else if (!bgSensorGranted) {
            Button(
                onClick = onRequestBgSensorPermission,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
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
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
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
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            colors = ButtonDefaults.secondaryButtonColors()
        ) {
            Text("Sugar Urge (90s)")
        }
    }
}
