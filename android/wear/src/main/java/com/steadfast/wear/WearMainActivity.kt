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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.PassiveListenerConfig
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.TitleCard
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.steadfast.core.CravingCategory
import com.steadfast.core.HealthMath
import com.steadfast.core.WatchDailyStats
import com.steadfast.core.WearSyncContract
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Galaxy Watch 7 (Wear OS) full Health & Urge Shield app:
 * - Heart Rate (live, avg, resting, min-max, HR zones)
 * - IMU Fusion (Accelerometer + Gyroscope) for movement state & strength rep counting
 * - Barometer (TYPE_PRESSURE) verified stair climb + Passive FLOORS_DAILY
 * - Ambient Light (TYPE_LIGHT) daylight vs late-night circadian exposure
 * - Live Workouts via ExerciseClient (Walk, Run, Cycling, Strength) with optional GPS (L1+L5)
 * - Overnight Sleep detection & Craving SOS / Sugar Urge 90s breathing timer
 */
class WearMainActivity : ComponentActivity(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private lateinit var healthStore: WatchHealthStore
    private lateinit var workoutManager: WatchWorkoutManager
    private lateinit var bioActiveManager: SamsungBioActiveManager
    private var hrSensor: Sensor? = null
    private var accelSensor: Sensor? = null
    private var gyroSensor: Sensor? = null
    private var stepCounterSensor: Sensor? = null
    private var lightSensor: Sensor? = null
    private var pressureSensor: Sensor? = null

    private var liveHrBpm by mutableDoubleStateOf(0.0)
    private var watchStats by mutableStateOf<WatchDailyStats?>(null)
    private var isMoving by mutableStateOf(false)
    private var lastAccelDev = 0.0
    private var lastGyroMag = 0.0
    private var gpsEnabledForWorkouts by mutableStateOf(false)
    private var sensorGranted by mutableStateOf(false)
    private var activityGranted by mutableStateOf(false)
    private var bgSensorGranted by mutableStateOf(false)
    private var bioActiveGranted by mutableStateOf(false)
    private var syncStatus by mutableStateOf("Phone: checking...")
    private var lastSentSignalMs = 0L

    private val fgPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        sensorGranted = results[Manifest.permission.BODY_SENSORS] == true || hasBodySensors()
        activityGranted = results[Manifest.permission.ACTIVITY_RECOGNITION] == true || hasActivityRecognition()
        bioActiveGranted = hasBioActivePermissions()
        if (sensorGranted) registerSensors()
        if (activityGranted) registerPassiveHealthServices()
        if (bioActiveGranted) bioActiveManager.connect()
        if (sensorGranted && !hasBgSensorPermission()) {
            checkAndRequestBgSensor()
        }
    }

    private val bioActivePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        bioActiveGranted = hasBioActivePermissions()
        if (bioActiveGranted) {
            bioActiveManager.connect()
        }
    }

    private val bgPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        bgSensorGranted = granted
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        gpsEnabledForWorkouts = granted
        syncStatus = if (granted) "Outdoor GPS ready" else "GPS permission denied"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WatchLogger.init(this)
        healthStore = WatchHealthStore(this)
        workoutManager = WatchWorkoutManager(this)
        workoutManager.ensureCallback()
        bioActiveManager = SamsungBioActiveManager(this, healthStore) {
            runOnUiThread { watchStats = healthStore.currentStats() }
        }
        watchStats = healthStore.currentStats()
        WatchLogger.i(
            "WEAR_BOOT",
            "Watch UI started; body=${hasBodySensors()} act=${hasActivityRecognition()} bg=${hasBgSensorPermission()} bio=${hasBioActivePermissions()}"
        )

        sensorManager = getSystemService(SensorManager::class.java)
        hrSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        stepCounterSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)
        pressureSensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)

        val dataClient = Wearable.getDataClient(this)
        dataClient.dataItems.addOnSuccessListener { buffer ->
            try {
                for (item in buffer) {
                    if (item.uri.path == WearSyncContract.PATH_USER_PROFILE) {
                        val map = DataMapItem.fromDataItem(item).dataMap
                        healthStore.saveUserProfile(
                            heightCm = map.getFloat(WearSyncContract.KEY_PROFILE_HEIGHT_CM, 175f),
                            weightKg = map.getFloat(WearSyncContract.KEY_PROFILE_WEIGHT_KG, 70f),
                            ageYears = map.getInt(WearSyncContract.KEY_PROFILE_AGE, 30),
                            isMale = map.getBoolean(WearSyncContract.KEY_PROFILE_IS_MALE, true)
                        )
                    }
                }
            } finally {
                buffer.release()
            }
        }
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
        bioActiveGranted = hasBioActivePermissions()

        val missingFg = buildList {
            if (!sensorGranted) add(Manifest.permission.BODY_SENSORS)
            if (!activityGranted) add(Manifest.permission.ACTIVITY_RECOGNITION)
            if (!bioActiveGranted) addAll(requiredBioActivePermissions())
        }.distinct()
        if (missingFg.isNotEmpty()) {
            fgPermissionsLauncher.launch(missingFg.toTypedArray())
        } else {
            registerPassiveHealthServices()
        }
        if (bioActiveGranted) {
            bioActiveManager.connect()
        }

        setContent {
            val wearDarkColors = Colors(
                primary = Color(0xFFFFFFFF),
                primaryVariant = Color(0xFFD1D5DB),
                secondary = Color(0xFF232732),
                secondaryVariant = Color(0xFF1A1D25),
                background = Color(0xFF090A0D),
                surface = Color(0xFF15171C),
                error = Color(0xFFEF4444),
                onPrimary = Color(0xFF090A0D),
                onSecondary = Color(0xFFFFFFFF),
                onBackground = Color(0xFFF3F4F6),
                onSurface = Color(0xFFF3F4F6),
                onSurfaceVariant = Color(0xFF9CA3AF),
                onError = Color(0xFFFFFFFF)
            )
            MaterialTheme(colors = wearDarkColors) {
                val workoutUi by workoutManager.uiState.collectAsState()
                val bioUi by bioActiveManager.uiState.collectAsState()
                LaunchedEffect(bioUi.biaMeasuring, bioUi.spo2Measuring, bioUi.skinTempMeasuring) {
                    if (bioUi.biaMeasuring || bioUi.spo2Measuring || bioUi.skinTempMeasuring) {
                        hrSensor?.let { sensorManager.unregisterListener(this@WearMainActivity, it) }
                    } else if (sensorGranted) {
                        hrSensor?.let { sensorManager.registerListener(this@WearMainActivity, it, SensorManager.SENSOR_DELAY_NORMAL) }
                    }
                }
                WearDashboardScreen(
                    liveHrBpm = liveHrBpm,
                    stats = watchStats ?: healthStore.currentStats(),
                    workoutUi = workoutUi,
                    bioUi = bioUi,
                    gpsEnabled = gpsEnabledForWorkouts,
                    isMoving = isMoving,
                    sensorGranted = sensorGranted,
                    activityGranted = activityGranted,
                    bgSensorGranted = bgSensorGranted,
                    bioActiveGranted = bioActiveGranted,
                    syncStatus = syncStatus,
                    onRequestFgPermissions = {
                        fgPermissionsLauncher.launch(
                            (listOf(
                                Manifest.permission.BODY_SENSORS,
                                Manifest.permission.ACTIVITY_RECOGNITION
                            ) + requiredBioActivePermissions()).distinct().toTypedArray()
                        )
                    },
                    onRequestBgSensorPermission = {
                        checkAndRequestBgSensor()
                    },
                    onRequestBioActivePermission = {
                        bioActivePermissionLauncher.launch(requiredBioActivePermissions().toTypedArray())
                    },
                    onMeasureTemp = { bioActiveManager.measureSkinTempOnce() },
                    onMeasureSpo2 = { bioActiveManager.measureSpo2Once() },
                    onMeasureBia = { bioActiveManager.measureBiaOnce() },
                    onResolveBioActive = { bioActiveManager.resolveIfAvailable(this@WearMainActivity) },
                    onToggleGps = {
                        if (!gpsEnabledForWorkouts) {
                            if (hasFineLocation()) {
                                gpsEnabledForWorkouts = true
                            } else {
                                locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                            }
                        } else {
                            gpsEnabledForWorkouts = false
                        }
                    },
                    onStartWorkout = { type, label ->
                        lifecycleScope.launch {
                            workoutManager.startWorkout(type, label, gpsEnabledForWorkouts)
                        }
                    },
                    onTogglePauseWorkout = {
                        lifecycleScope.launch { workoutManager.togglePause() }
                    },
                    onEndWorkout = {
                        lifecycleScope.launch {
                            workoutManager.endWorkout()
                            watchStats = healthStore.currentStats()
                        }
                    },
                    onSyncNow = {
                        watchStats = healthStore.currentStats()
                        healthStore.publishToPhone(this@WearMainActivity)
                        WatchLogger.pushToPhone(this@WearMainActivity)
                        if (liveHrBpm > 25.0) {
                            sendSignalNow(liveHrBpm, isMoving)
                        } else {
                            syncStatus = "Stats pushed to phone"
                        }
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

    private fun hasFineLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requiredBioActivePermissions(): List<String> =
        if (Build.VERSION.SDK_INT >= 36) {
            listOf(PERM_READ_ADDITIONAL_HEALTH_DATA, PERM_HEALTH_READ_HR)
        } else {
            listOf(Manifest.permission.BODY_SENSORS)
        }

    private fun hasBioActivePermissions(): Boolean =
        requiredBioActivePermissions().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

    override fun onDestroy() {
        bioActiveManager.disconnect()
        super.onDestroy()
    }

    companion object {
        private const val PERM_READ_ADDITIONAL_HEALTH_DATA =
            "com.samsung.android.hardware.sensormanager.permission.READ_ADDITIONAL_HEALTH_DATA"
        private const val PERM_HEALTH_READ_HR = "android.permission.health.READ_HEART_RATE"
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
                    DataType.FLOORS_DAILY,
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
                watchStats = healthStore.currentStats()
                healthStore.publishToPhone(this@WearMainActivity)
            }.onFailure { err ->
                syncStatus = "Passive err: ${err.javaClass.simpleName}"
            }
        }
    }

    override fun onResume() {
        super.onResume()
        watchStats = healthStore.currentStats()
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
        gyroSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        lightSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        pressureSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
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
                    watchStats = healthStore.currentStats()
                }
            }
            Sensor.TYPE_HEART_RATE -> {
                val bpm = event.values.firstOrNull()?.toDouble() ?: 0.0
                if (bpm > 25.0) {
                    liveHrBpm = bpm
                    healthStore.recordHeartRateSample(bpm, isMoving)
                    watchStats = healthStore.currentStats()
                    maybeSendWatchSignal(bpm, isMoving)
                }
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val mag = sqrt((x * x + y * y + z * z).toDouble())
                lastAccelDev = abs(mag - 9.81)
                isMoving = HealthMath.isWristActivelyMoving(lastAccelDev, lastGyroMag)
                workoutManager.onImuSample(lastAccelDev, lastGyroMag)
            }
            Sensor.TYPE_GYROSCOPE -> {
                val gx = event.values[0]
                val gy = event.values[1]
                val gz = event.values[2]
                lastGyroMag = sqrt((gx * gx + gy * gy + gz * gz).toDouble())
                isMoving = HealthMath.isWristActivelyMoving(lastAccelDev, lastGyroMag)
                workoutManager.onImuSample(lastAccelDev, lastGyroMag)
            }
            Sensor.TYPE_LIGHT -> {
                val lux = event.values.firstOrNull()?.toDouble() ?: -1.0
                if (lux >= 0.0) {
                    healthStore.recordLightSample(lux)
                    watchStats = healthStore.currentStats()
                }
            }
            Sensor.TYPE_PRESSURE -> {
                val hpa = event.values.firstOrNull()?.toDouble() ?: 0.0
                if (hpa > 0.0) {
                    healthStore.recordBarometerSample(hpa, isMoving)
                    watchStats = healthStore.currentStats()
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun maybeSendWatchSignal(bpm: Double, moving: Boolean) {
        val now = System.currentTimeMillis()
        if (now - lastSentSignalMs < 15_000L) return
        lastSentSignalMs = now
        sendSignalNow(bpm, moving)
    }

    private fun sendSignalNow(bpm: Double, moving: Boolean) {
        val current = healthStore.currentStats()
        val req = PutDataMapRequest.create(WearSyncContract.PATH_WATCH_SIGNAL).apply {
            dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
            dataMap.putDouble(WearSyncContract.KEY_HEART_RATE, bpm)
            dataMap.putBoolean(WearSyncContract.KEY_IS_MOVING, moving)
            current.hrvRmssdMs?.let { dataMap.putDouble(WearSyncContract.KEY_HRV_RMSSD, it) }
            current.skinTempCelsius?.let { dataMap.putDouble(WearSyncContract.KEY_SKIN_TEMP, it) }
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(this).putDataItem(req)
            .addOnSuccessListener { syncStatus = "Synced HR ${bpm.toInt()}" }
            .addOnFailureListener { err -> syncStatus = "HR err: ${err.javaClass.simpleName}" }
        healthStore.publishToPhone(this)
    }
}

@Composable
private fun WearDashboardScreen(
    liveHrBpm: Double,
    stats: WatchDailyStats,
    workoutUi: ActiveWorkoutUi,
    bioUi: BioActiveUiState,
    gpsEnabled: Boolean,
    isMoving: Boolean,
    sensorGranted: Boolean,
    activityGranted: Boolean,
    bgSensorGranted: Boolean,
    bioActiveGranted: Boolean,
    syncStatus: String,
    onRequestFgPermissions: () -> Unit,
    onRequestBgSensorPermission: () -> Unit,
    onRequestBioActivePermission: () -> Unit,
    onMeasureTemp: () -> Unit,
    onMeasureSpo2: () -> Unit,
    onMeasureBia: () -> Unit,
    onResolveBioActive: () -> Unit,
    onToggleGps: () -> Unit,
    onStartWorkout: (ExerciseType, String) -> Unit,
    onTogglePauseWorkout: () -> Unit,
    onEndWorkout: () -> Unit,
    onSyncNow: () -> Unit,
    onCravingTap: (CravingCategory) -> Unit
) {
    var surfRemainingSec by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Steadfast Watch") }
    val listState = rememberScalingLazyListState()

    LaunchedEffect(surfRemainingSec) {
        if (surfRemainingSec > 0) {
            delay(1_000L)
            surfRemainingSec -= 1
            if (surfRemainingSec == 0) {
                statusText = "Wave passed. Well done."
            }
        }
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize().background(Color(0xFF090A0D)),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                val isAnyTaskRunning = bioUi.biaMeasuring || bioUi.spo2Measuring || bioUi.skinTempMeasuring ||
                    workoutUi.isActive || surfRemainingSec > 0
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isAnyTaskRunning) {
                            if (bioUi.biaMeasuring && bioUi.biaProgressPct > 0) {
                                CircularProgressIndicator(
                                    progress = (bioUi.biaProgressPct / 100f).coerceIn(0f, 1f),
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.5.dp,
                                    indicatorColor = Color(0xFF38BDF8),
                                    trackColor = Color(0xFF282C36)
                                )
                            } else {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.5.dp,
                                    indicatorColor = Color(0xFFA78BFA),
                                    trackColor = Color(0xFF282C36)
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (liveHrBpm > 0.0) Color(0xFF10B981) else Color(0xFFF59E0B))
                            )
                        }
                        Text(
                            text = if (surfRemainingSec > 0) "Breathe: ${surfRemainingSec}s" else statusText,
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.title3
                        )
                    }
                    Text(
                        text = syncStatus,
                        textAlign = TextAlign.Center,
                        color = Color(0xFF9CA3AF),
                        style = MaterialTheme.typography.caption2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (bioUi.biaMeasuring || bioUi.spo2Measuring || bioUi.skinTempMeasuring) {
                val scanTitle = when {
                    bioUi.biaMeasuring -> "BIA Scan • ${bioUi.biaProgressPct}%"
                    bioUi.spo2Measuring -> "SpO2 Scanning..."
                    else -> "Reading Temp..."
                }
                val cancelScan = when {
                    bioUi.biaMeasuring -> onMeasureBia
                    bioUi.spo2Measuring -> onMeasureSpo2
                    else -> onMeasureTemp
                }
                item {
                    TitleCard(
                        onClick = cancelScan,
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (bioUi.biaMeasuring && bioUi.biaProgressPct > 0) {
                                    CircularProgressIndicator(
                                        progress = (bioUi.biaProgressPct / 100f).coerceIn(0f, 1f),
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 3.dp,
                                        indicatorColor = Color(0xFF38BDF8),
                                        trackColor = Color(0xFF282C36)
                                    )
                                } else {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 3.dp,
                                        indicatorColor = Color(0xFF38BDF8),
                                        trackColor = Color(0xFF282C36)
                                    )
                                }
                                Text(scanTitle, fontWeight = FontWeight.Bold)
                            }
                        }
                    ) {
                        Text(bioUi.statusNote, style = MaterialTheme.typography.caption1)
                        Text("Tap card to cancel", style = MaterialTheme.typography.caption2, color = Color(0xFF9CA3AF))
                    }
                }
            }

            if (!sensorGranted || !activityGranted) {
                item {
                    Button(
                        onClick = onRequestFgPermissions,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.secondaryButtonColors()
                    ) {
                        Text("Allow Watch Sensors")
                    }
                }
            } else if (!bgSensorGranted) {
                item {
                    Button(
                        onClick = onRequestBgSensorPermission,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.secondaryButtonColors()
                    ) {
                        Text("Allow BG HR")
                    }
                }
            } else if (!bioActiveGranted) {
                item {
                    Button(
                        onClick = onRequestBioActivePermission,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.secondaryButtonColors()
                    ) {
                        Text("Allow BioActive")
                    }
                }
            }

            // Active Workout Banner
            if (workoutUi.isActive) {
                item {
                    TitleCard(
                        onClick = onTogglePauseWorkout,
                        title = {
                            val mins = workoutUi.elapsedSec / 60
                            val secs = workoutUi.elapsedSec % 60
                            val gpsTag = if (workoutUi.usedGps) " GPS" else ""
                            Text("${workoutUi.title}$gpsTag • %02d:%02d".format(mins, secs))
                        }
                    ) {
                        val hrText = if (workoutUi.hrBpm > 0.0) "${workoutUi.hrBpm.toInt()} bpm" else "..."
                        Text("HR: $hrText • ${workoutUi.calories.toInt()} kcal")
                        Text("${workoutUi.steps} steps • ${workoutUi.distanceMeters.toInt()} m • ${workoutUi.reps} reps")
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = onTogglePauseWorkout,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.secondaryButtonColors()
                        ) {
                            Text(if (workoutUi.isPaused) "Resume" else "Pause")
                        }
                        Button(
                            onClick = onEndWorkout,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.primaryButtonColors()
                        ) {
                            Text("End")
                        }
                    }
                }
            }

            // Heart Rate + IMU Movement + Zones Card
            item {
                TitleCard(
                    onClick = onSyncNow,
                    title = {
                        val liveStr = if (liveHrBpm > 0.0) "${liveHrBpm.toInt()} bpm" else "Measuring..."
                        Text("Heart Rate • $liveStr")
                    }
                ) {
                    val zoneLabel = if (liveHrBpm > 0.0) HealthMath.classifyHrZone(liveHrBpm).label else "—"
                    val avg = stats.avgHrBpm?.toInt()?.toString() ?: "?"
                    val rest = stats.restingHrBpm?.toInt()?.toString() ?: "?"
                    val min = stats.minHrBpm?.toInt()?.toString() ?: "?"
                    val max = stats.maxHrBpm?.toInt()?.toString() ?: "?"
                    Text("Zone: $zoneLabel • ${if (isMoving) "Moving" else "Resting"}")
                    Text("Avg $avg • Rest $rest • $min–$max bpm")
                    Text("Zones (m): Burn ${stats.zoneFatBurnMin} | Card ${stats.zoneCardioMin} | Peak ${stats.zonePeakMin}")
                }
            }

            // Steps, Barometer Floors, Calories, Distance Card
            item {
                TitleCard(
                    onClick = onSyncNow,
                    title = { Text("Steps • ${stats.stepsDaily}") }
                ) {
                    val distKm = "%.2f".format(stats.distanceMetersDaily / 1000.0)
                    val baroStr = stats.baroPressureHpa?.let { "${it.toInt()} hPa" } ?: "—"
                    Text("${stats.caloriesDaily.toInt()} kcal • $distKm km • Active ${stats.activeMinutes}m")
                    Text("Floors: ${"%.1f".format(stats.floorsDaily)} • Baro: $baroStr")
                    Text("State: ${stats.activityState}")
                }
            }

            // Circadian Light & Sleep Card
            item {
                TitleCard(
                    onClick = onSyncNow,
                    title = { Text("Sleep & Light") }
                ) {
                    val sleepMin = stats.sleepMinutesEstimated
                    val sleepStr = if (sleepMin != null) "${sleepMin / 60}h ${sleepMin % 60}m" else "Tracking overnight"
                    val luxStr = stats.latestLux?.let { "${it.toInt()} lx" } ?: "—"
                    Text("Sleep: $sleepStr")
                    Text("Sun: ${stats.daylightMinutes}m • Night light: ${stats.lateNightLightMinutes}m ($luxStr)")
                }
            }

            // Phase B: BioActive Sensors (HRV, Skin Temp, SpO2, BIA)
            item {
                TitleCard(
                    onClick = onResolveBioActive,
                    title = {
                        val hrvStr = stats.hrvRmssdMs?.let { "${it.toInt()}ms" } ?: "—"
                        val tempStr = stats.skinTempCelsius?.let { "${"%.1f".format(it)}°C" } ?: "—"
                        Text("BioActive • HRV $hrvStr • $tempStr")
                    }
                ) {
                    val spo2Str = stats.spo2Percent?.let { "$it%" } ?: "—"
                    val bfStr = stats.bodyFatPct?.let { "${"%.1f".format(it)}%" } ?: "—"
                    Text("SpO2: $spo2Str • Body Fat: $bfStr")
                    val muscle = stats.skeletalMuscleMassKg
                    val water = stats.bodyWaterKg
                    val bmr = stats.bmrKcal
                    if (muscle != null || bmr != null) {
                        val mStr = muscle?.let { "${"%.1f".format(it)}kg" } ?: "—"
                        val wStr = water?.let { "${"%.1f".format(it)}kg" } ?: "—"
                        val bmrStr = bmr?.let { "$it" } ?: "—"
                        Text("Muscle: $mStr • Water: $wStr • BMR: $bmrStr")
                    }
                    Text(bioUi.statusNote, style = MaterialTheme.typography.caption2)
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = onMeasureTemp,
                        modifier = Modifier.weight(1f),
                        colors = if (bioUi.skinTempMeasuring) ButtonDefaults.primaryButtonColors() else ButtonDefaults.secondaryButtonColors()
                    ) { Text(if (bioUi.skinTempMeasuring) "Stop" else "Temp") }
                    Button(
                        onClick = onMeasureSpo2,
                        modifier = Modifier.weight(1f),
                        colors = if (bioUi.spo2Measuring) ButtonDefaults.primaryButtonColors() else ButtonDefaults.secondaryButtonColors()
                    ) { Text(if (bioUi.spo2Measuring) "Stop SpO2" else "SpO2") }
                }
            }
            item {
                Button(
                    onClick = onMeasureBia,
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (bioUi.biaMeasuring) ButtonDefaults.primaryButtonColors() else ButtonDefaults.secondaryButtonColors()
                ) {
                    Text(if (bioUi.biaMeasuring) "Cancel BIA (${bioUi.biaProgressPct}%)" else "Measure BIA Body Comp")
                }
            }

            // Workout Launchers + GPS Toggle
            if (!workoutUi.isActive) {
                item {
                    if (workoutUi.statusNote.isNotBlank()) {
                        Text(
                            workoutUi.statusNote,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.caption2,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                item {
                    Button(
                        onClick = onToggleGps,
                        modifier = Modifier.fillMaxWidth(),
                        colors = if (gpsEnabled) ButtonDefaults.primaryButtonColors() else ButtonDefaults.secondaryButtonColors()
                    ) {
                        Text(if (gpsEnabled) "Outdoor GPS: ON" else "Outdoor GPS: OFF")
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { onStartWorkout(ExerciseType.WALKING, "Walk") },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.secondaryButtonColors()
                        ) { Text("Walk") }
                        Button(
                            onClick = { onStartWorkout(ExerciseType.RUNNING, "Run") },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.secondaryButtonColors()
                        ) { Text("Run") }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = { onStartWorkout(ExerciseType.STRENGTH_TRAINING, "Strength") },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.secondaryButtonColors()
                        ) { Text("Strength") }
                        Button(
                            onClick = { onStartWorkout(ExerciseType.BIKING, "Bike") },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.secondaryButtonColors()
                        ) { Text("Bike") }
                    }
                }
            }

            // Quick Urge Buttons + Manual Sync
            item {
                Button(
                    onClick = {
                        onCravingTap(CravingCategory.PORN)
                        surfRemainingSec = 90
                        statusText = "Pause & step away"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.primaryButtonColors()
                ) {
                    Text("Craving SOS (90s)")
                }
            }
            item {
                Button(
                    onClick = {
                        onCravingTap(CravingCategory.SUGAR)
                        surfRemainingSec = 90
                        statusText = "Drink water, wait 90s"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.secondaryButtonColors()
                ) {
                    Text("Sugar Urge (90s)")
                }
            }
            item {
                Button(
                    onClick = onSyncNow,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.secondaryButtonColors()
                ) {
                    Text("Sync to Phone Now")
                }
            }
        }
    }
}
