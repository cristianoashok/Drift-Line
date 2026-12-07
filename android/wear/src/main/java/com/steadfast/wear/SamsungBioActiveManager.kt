package com.steadfast.wear

import android.app.Activity
import android.content.Context
import android.util.Log
import com.samsung.android.service.health.tracking.ConnectionListener
import com.samsung.android.service.health.tracking.HealthTracker
import com.samsung.android.service.health.tracking.HealthTrackerException
import com.samsung.android.service.health.tracking.HealthTrackingService
import com.samsung.android.service.health.tracking.data.DataPoint
import com.samsung.android.service.health.tracking.data.HealthTrackerType
import com.samsung.android.service.health.tracking.data.TrackerUserProfile
import com.samsung.android.service.health.tracking.data.ValueKey
import com.steadfast.core.HealthMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class BioActiveUiState(
    val connected: Boolean = false,
    val statusNote: String = "BioActive: connecting...",
    val ibiHrvSupported: Boolean = false,
    val skinTempSupported: Boolean = false,
    val spo2Supported: Boolean = false,
    val biaSupported: Boolean = false,
    val skinTempMeasuring: Boolean = false,
    val spo2Measuring: Boolean = false,
    val biaMeasuring: Boolean = false,
    val biaProgressPct: Int = 0,
    val lastError: String? = null
)

/**
 * Integrates Samsung Health Sensor SDK v1.4.1 on Galaxy Watch 7 for:
 * - Continuous Heart Rate IBI intervals -> real RMSSD HRV (ms)
 * - Continuous & On-Demand Infrared Skin Temperature (°C)
 * - On-Demand Blood Oxygen SpO2 (%)
 * - On-Demand BIA Body Composition (Body Fat %, Skeletal Muscle kg, Body Water kg, BMR kcal)
 */
class SamsungBioActiveManager(
    context: Context,
    private val healthStore: WatchHealthStore,
    private val onStatsChanged: () -> Unit
) {
    private val appContext = context.applicationContext
    private val _uiState = MutableStateFlow(BioActiveUiState())
    val uiState: StateFlow<BioActiveUiState> = _uiState.asStateFlow()

    private var service: HealthTrackingService? = null
    private var hrIbiTracker: HealthTracker? = null
    private var skinTempTracker: HealthTracker? = null
    private var skinTempDemandTracker: HealthTracker? = null
    private var spo2Tracker: HealthTracker? = null
    private var biaTracker: HealthTracker? = null

    private var supportedTypes: Set<HealthTrackerType> = emptySet()
    private val ibiWindow = ArrayDeque<Int>(32)
    private var lastPublishMs = 0L
    private var lastConnectionError: HealthTrackerException? = null
    private var biaSawFractionalProgress = false
    private var lastBiaLogKey: Pair<Int, Int>? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var biaPrepJob: Job? = null

    private val connectionListener = object : ConnectionListener {
        override fun onConnectionSuccess() {
            val svc = service ?: return
            lastConnectionError = null
            val caps = runCatching { svc.trackingCapability.supportHealthTrackerTypes.toSet() }
                .getOrDefault(emptySet())
            supportedTypes = caps
            WatchLogger.i("BIO", "Connected SDK 1.4.1. Types=${caps.joinToString { it.name }}")

            val ibiOk = HealthTrackerType.HEART_RATE_CONTINUOUS in caps ||
                HealthTrackerType.HEART_RATE in caps
            val skinOk = HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS in caps ||
                HealthTrackerType.SKIN_TEMPERATURE_ON_DEMAND in caps ||
                HealthTrackerType.SKIN_TEMPERATURE in caps
            val spo2Ok = HealthTrackerType.SPO2_ON_DEMAND in caps ||
                HealthTrackerType.SPO2 in caps
            val biaOk = HealthTrackerType.BIA_ON_DEMAND in caps ||
                HealthTrackerType.BIA in caps

            _uiState.value = _uiState.value.copy(
                connected = true,
                statusNote = "BioActive ready",
                ibiHrvSupported = ibiOk,
                skinTempSupported = skinOk,
                spo2Supported = spo2Ok,
                biaSupported = biaOk,
                lastError = null
            )
            startContinuousTrackers()
        }

        override fun onConnectionEnded() {
            _uiState.value = _uiState.value.copy(
                connected = false,
                statusNote = "BioActive disconnected"
            )
        }

        override fun onConnectionFailed(exception: HealthTrackerException) {
            lastConnectionError = exception
            val msg = when (exception.errorCode) {
                HealthTrackerException.OLD_PLATFORM_VERSION -> "Update Health Platform"
                HealthTrackerException.PACKAGE_NOT_INSTALLED -> "Install Health Platform"
                else -> exception.message ?: "Connect failed"
            }
            Log.w(TAG, "Connection failed: code=${exception.errorCode} msg=$msg")
            WatchLogger.e("BIO", "Connection failed code=${exception.errorCode}: $msg", exception)
            WatchLogger.pushToPhone(appContext)
            _uiState.value = _uiState.value.copy(
                connected = false,
                statusNote = msg,
                lastError = msg
            )
        }
    }

    private val hrIbiListener = object : HealthTracker.TrackerEventListener {
        override fun onDataReceived(list: List<DataPoint>) {
            var addedIbi = false
            for (dp in list) {
                val hr = dp.getValue(ValueKey.HeartRateSet.HEART_RATE)
                val hrStatus = dp.getValue(ValueKey.HeartRateSet.HEART_RATE_STATUS) ?: 0
                if (hr != null && hr > 25 && hrStatus >= 0) {
                    healthStore.recordHeartRateSample(hr.toDouble(), isMoving = false)
                }

                val ibiList = dp.getValue(ValueKey.HeartRateSet.IBI_LIST)
                val ibiStatus = dp.getValue(ValueKey.HeartRateSet.IBI_STATUS_LIST)
                if (ibiList != null && ibiStatus != null) {
                    val count = minOf(ibiList.size, ibiStatus.size)
                    for (i in 0 until count) {
                        val ibi = ibiList[i]
                        if (ibiStatus[i] == 0 && ibi in 300..2000) {
                            if (ibiWindow.size >= 30) ibiWindow.removeFirst()
                            ibiWindow.addLast(ibi)
                            addedIbi = true
                        }
                    }
                }
            }
            if (addedIbi) {
                val rmssd = HealthMath.computeRmssdMs(ibiWindow.toList())
                if (rmssd != null) {
                    healthStore.recordHrvRmssd(rmssd)
                    throttledPublish()
                }
            }
        }

        override fun onFlushCompleted() = Unit

        override fun onError(error: HealthTracker.TrackerError) {
            handleTrackerError("HR/IBI", error)
        }
    }

    private val skinTempListener = object : HealthTracker.TrackerEventListener {
        override fun onDataReceived(list: List<DataPoint>) {
            var updated = false
            for (dp in list) {
                val status = dp.getValue(ValueKey.SkinTemperatureSet.STATUS) ?: -1
                val temp = dp.getValue(ValueKey.SkinTemperatureSet.OBJECT_TEMPERATURE)
                if (status == 0 && temp != null && temp in 20.0f..45.0f) {
                    healthStore.recordSkinTemperature(temp.toDouble())
                    updated = true
                }
            }
            if (updated) {
                throttledPublish()
            }
        }

        override fun onFlushCompleted() = Unit

        override fun onError(error: HealthTracker.TrackerError) {
            handleTrackerError("SkinTemp", error)
        }
    }

    private val skinTempOnDemandListener = object : HealthTracker.TrackerEventListener {
        override fun onDataReceived(list: List<DataPoint>) {
            for (dp in list) {
                val status = dp.getValue(ValueKey.SkinTemperatureSet.STATUS) ?: -1
                val temp = dp.getValue(ValueKey.SkinTemperatureSet.OBJECT_TEMPERATURE)
                Log.d(TAG, "SkinTemp packet: status=$status temp=$temp")
                if (status == 0 && temp != null && temp in 20.0f..45.0f) {
                    healthStore.recordSkinTemperature(temp.toDouble())
                    healthStore.publishToPhone(appContext)
                    onStatsChanged()
                    stopSkinTempScan()
                    startContinuousTrackers()
                    _uiState.value = _uiState.value.copy(
                        skinTempMeasuring = false,
                        statusNote = "Temp: ${"%.1f".format(temp)}°C"
                    )
                    return
                }
            }
        }

        override fun onFlushCompleted() = Unit

        override fun onError(error: HealthTracker.TrackerError) {
            stopSkinTempScan()
            startContinuousTrackers()
            handleTrackerError("SkinTemp", error)
        }
    }

    private val spo2Listener = object : HealthTracker.TrackerEventListener {
        override fun onDataReceived(list: List<DataPoint>) {
            for (dp in list) {
                val status = dp.getValue(ValueKey.SpO2Set.STATUS) ?: 0
                val spo2 = dp.getValue(ValueKey.SpO2Set.SPO2) ?: 0
                Log.d(TAG, "SpO2 packet: status=$status spo2=$spo2")
                if (status == 2 && spo2 in 70..100) {
                    healthStore.recordSpo2(spo2)
                    healthStore.publishToPhone(appContext)
                    onStatsChanged()
                    stopSpo2Scan()
                    startContinuousTrackers()
                    _uiState.value = _uiState.value.copy(
                        spo2Measuring = false,
                        statusNote = "SpO2: $spo2%"
                    )
                    return
                } else if (status < 0) {
                    stopSpo2Scan()
                    startContinuousTrackers()
                    _uiState.value = _uiState.value.copy(
                        spo2Measuring = false,
                        statusNote = "SpO2 retry ($status): keep wrist still"
                    )
                    return
                }
            }
        }

        override fun onFlushCompleted() = Unit

        override fun onError(error: HealthTracker.TrackerError) {
            stopSpo2Scan()
            startContinuousTrackers()
            handleTrackerError("SpO2", error)
        }
    }

    private val biaListener = object : HealthTracker.TrackerEventListener {
        override fun onDataReceived(list: List<DataPoint>) {
            for (dp in list) {
                val rawProgress = dp.getValue(ValueKey.BiaSet.PROGRESS) ?: 0f
                val status = dp.getValue(ValueKey.BiaSet.STATUS) ?: -99
                val fatPct = dp.getValue(ValueKey.BiaSet.BODY_FAT_RATIO)?.toDouble()
                val muscleKg = dp.getValue(ValueKey.BiaSet.SKELETAL_MUSCLE_MASS)?.toDouble()
                val waterKg = dp.getValue(ValueKey.BiaSet.TOTAL_BODY_WATER)?.toDouble()
                val bmr = dp.getValue(ValueKey.BiaSet.BASAL_METABOLIC_RATE)?.toInt()

                if (rawProgress > 0f && rawProgress < 1.0f) {
                    biaSawFractionalProgress = true
                }
                val progressPct = when {
                    rawProgress > 1.0f -> rawProgress.toInt().coerceIn(0, 100)
                    rawProgress in 0.001f..1.0f && (biaSawFractionalProgress || (fatPct != null && fatPct > 0.0)) ->
                        (rawProgress * 100f).toInt().coerceIn(0, 100)
                    rawProgress == 1.0f -> 100
                    else -> _uiState.value.biaProgressPct
                }

                Log.d(TAG, "BIA packet: st=$status rawP=$rawProgress pct=$progressPct bf=$fatPct muscle=$muscleKg water=$waterKg bmr=$bmr")

                val hasResult = fatPct != null && fatPct in 2.0..65.0
                val logKey = status to progressPct
                if (lastBiaLogKey != logKey || hasResult) {
                    lastBiaLogKey = logKey
                    WatchLogger.i("BIA_PKT", "st=$status rawP=$rawProgress pct=$progressPct bf=$fatPct m=$muscleKg w=$waterKg bmr=$bmr")
                }
                if (hasResult) {
                    healthStore.recordBiaBodyComposition(fatPct, muscleKg, waterKg, bmr)
                    healthStore.publishToPhone(appContext)
                    onStatsChanged()
                }

                if (progressPct >= 100 || (status == 0 && hasResult)) {
                    stopBiaScan()
                    startContinuousTrackers()
                    WatchLogger.pushToPhone(appContext)
                    _uiState.value = _uiState.value.copy(
                        biaMeasuring = false,
                        biaProgressPct = 100,
                        statusNote = fatPct?.let { "BIA saved: ${"%.1f".format(it)}% BF" } ?: "BIA saved"
                    )
                    return
                }

                // Samsung Health Sensor SDK BiaSet.STATUS codes:
                // 0 = Done, 1/2 = Initializing, 23 = Measuring in progress
                // 4 = Wrist electrode detached, 7/8/9 = Finger off side key, 10 = Watch loose, 11 = Dry skin
                if (status !in setOf(0, 1, 2, 23)) {
                    val reason = when (status) {
                        4 -> "Wrist sensor loose (4): wear snug above wrist bone & retry"
                        7 -> "Finger off top button (7): touch top & bottom right keys"
                        8 -> "Finger off bottom button (8): touch top & bottom right keys"
                        9 -> "Touch BOTH right side buttons lightly (9) & retry"
                        10 -> "Watch too loose (10): tighten strap & retry"
                        11 -> "Dry skin (11): moisten fingertips slightly & retry"
                        else -> "BIA stopped (st=$status): check wrist fit & 2 buttons"
                    }
                    WatchLogger.w("BIA", "Terminal status st=$status -> $reason")
                    stopBiaScan()
                    startContinuousTrackers()
                    WatchLogger.pushToPhone(appContext)
                    _uiState.value = _uiState.value.copy(
                        biaMeasuring = false,
                        biaProgressPct = 0,
                        statusNote = reason
                    )
                    return
                }

                val hint = when (status) {
                    23 -> "Measuring ($progressPct%): hold 2 buttons, arms apart"
                    1, 2 -> "Connecting BIA ($progressPct%): stay worn snug on wrist"
                    else -> "BIA $progressPct%: keep 2 fingers on right buttons"
                }
                _uiState.value = _uiState.value.copy(
                    biaProgressPct = progressPct,
                    statusNote = hint
                )
            }
        }

        override fun onFlushCompleted() = Unit

        override fun onError(error: HealthTracker.TrackerError) {
            stopBiaScan()
            startContinuousTrackers()
            handleTrackerError("BIA", error)
        }
    }

    fun connect() {
        if (service == null) {
            service = HealthTrackingService(connectionListener, appContext)
        }
        runCatching { service?.connectService() }
            .onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    statusNote = "BioActive init err: ${err.javaClass.simpleName}"
                )
            }
    }

    fun startContinuousTrackers() {
        val svc = service ?: return
        if (!_uiState.value.connected) return
        if (_uiState.value.biaMeasuring || _uiState.value.spo2Measuring || _uiState.value.skinTempMeasuring) return

        val hrType = when {
            HealthTrackerType.HEART_RATE_CONTINUOUS in supportedTypes -> HealthTrackerType.HEART_RATE_CONTINUOUS
            HealthTrackerType.HEART_RATE in supportedTypes -> HealthTrackerType.HEART_RATE
            else -> null
        }
        if (hrType != null && hrIbiTracker == null) {
            runCatching {
                hrIbiTracker = svc.getHealthTracker(hrType).also {
                    it.setEventListener(hrIbiListener)
                }
            }
        }

        val skinType = when {
            HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS in supportedTypes -> HealthTrackerType.SKIN_TEMPERATURE_CONTINUOUS
            HealthTrackerType.SKIN_TEMPERATURE in supportedTypes -> HealthTrackerType.SKIN_TEMPERATURE
            else -> null
        }
        if (skinType != null && skinTempTracker == null) {
            runCatching {
                skinTempTracker = svc.getHealthTracker(skinType).also {
                    it.setEventListener(skinTempListener)
                }
            }
        }
    }

    private fun pauseContinuousTrackers() {
        runCatching { hrIbiTracker?.unsetEventListener() }
        runCatching { skinTempTracker?.unsetEventListener() }
        hrIbiTracker = null
        skinTempTracker = null
    }

    fun measureSkinTempOnce() {
        if (_uiState.value.skinTempMeasuring) {
            stopSkinTempScan()
            startContinuousTrackers()
            _uiState.value = _uiState.value.copy(skinTempMeasuring = false, statusNote = "Temp cancelled")
            return
        }
        val svc = service ?: return
        val type = when {
            HealthTrackerType.SKIN_TEMPERATURE_ON_DEMAND in supportedTypes -> HealthTrackerType.SKIN_TEMPERATURE_ON_DEMAND
            HealthTrackerType.SKIN_TEMPERATURE in supportedTypes -> HealthTrackerType.SKIN_TEMPERATURE
            else -> null
        }
        if (type == null) {
            _uiState.value = _uiState.value.copy(statusNote = "SkinTemp on-demand unsupported")
            return
        }
        stopAllOnDemandScans()
        pauseContinuousTrackers()
        runCatching {
            skinTempDemandTracker = svc.getHealthTracker(type).also {
                it.setEventListener(skinTempOnDemandListener)
            }
            _uiState.value = _uiState.value.copy(
                skinTempMeasuring = true,
                statusNote = "Reading skin temp..."
            )
        }.onFailure { err ->
            startContinuousTrackers()
            _uiState.value = _uiState.value.copy(
                skinTempMeasuring = false,
                statusNote = "Temp err: ${err.javaClass.simpleName}"
            )
        }
    }

    fun measureSpo2Once() {
        if (_uiState.value.spo2Measuring) {
            stopSpo2Scan()
            startContinuousTrackers()
            _uiState.value = _uiState.value.copy(spo2Measuring = false, statusNote = "SpO2 cancelled")
            return
        }
        val svc = service ?: return
        val type = when {
            HealthTrackerType.SPO2_ON_DEMAND in supportedTypes -> HealthTrackerType.SPO2_ON_DEMAND
            HealthTrackerType.SPO2 in supportedTypes -> HealthTrackerType.SPO2
            else -> null
        }
        if (type == null) {
            _uiState.value = _uiState.value.copy(statusNote = "SpO2 not supported")
            return
        }
        stopAllOnDemandScans()
        pauseContinuousTrackers()
        runCatching {
            spo2Tracker = svc.getHealthTracker(type).also {
                it.setEventListener(spo2Listener)
            }
            _uiState.value = _uiState.value.copy(
                spo2Measuring = true,
                statusNote = "SpO2 measuring (~30s, hold still)"
            )
        }.onFailure { err ->
            startContinuousTrackers()
            _uiState.value = _uiState.value.copy(
                spo2Measuring = false,
                statusNote = "SpO2 err: ${err.javaClass.simpleName}"
            )
        }
    }

    fun measureBiaOnce() {
        if (_uiState.value.biaMeasuring) {
            biaPrepJob?.cancel()
            biaPrepJob = null
            stopBiaScan()
            startContinuousTrackers()
            _uiState.value = _uiState.value.copy(biaMeasuring = false, statusNote = "BIA cancelled")
            return
        }
        val svc = service ?: return
        val type = when {
            HealthTrackerType.BIA_ON_DEMAND in supportedTypes -> HealthTrackerType.BIA_ON_DEMAND
            HealthTrackerType.BIA in supportedTypes -> HealthTrackerType.BIA
            else -> null
        }
        if (type == null) {
            WatchLogger.w("BIA", "BIA type unsupported. caps=$supportedTypes connected=${_uiState.value.connected}")
            _uiState.value = _uiState.value.copy(statusNote = "BIA not supported")
            return
        }
        stopAllOnDemandScans()
        pauseContinuousTrackers()
        biaSawFractionalProgress = false
        lastBiaLogKey = null

        val p = healthStore.loadUserProfile()
        val profile = TrackerUserProfile.Builder()
            .setHeight(p.heightCm)
            .setWeight(p.weightKg)
            .setGender(if (p.isMale) 1 else 0)
            .setAge(p.ageYears)
            .build()

        biaPrepJob?.cancel()
        biaPrepJob = scope.launch {
            for (sec in 3 downTo 1) {
                _uiState.value = _uiState.value.copy(
                    biaMeasuring = true,
                    biaProgressPct = 0,
                    statusNote = "Wear watch snug; 2 fingers on right buttons in ${sec}s..."
                )
                delay(1_000L)
            }
            WatchLogger.i("BIA", "Starting $type h=${p.heightCm} w=${p.weightKg} age=${p.ageYears} male=${p.isMale}")
            runCatching {
                biaTracker = svc.getHealthTracker(type, profile).also {
                    it.setEventListener(biaListener)
                }
                WatchLogger.i("BIA", "Listener registered cleanly")
                _uiState.value = _uiState.value.copy(
                    biaMeasuring = true,
                    biaProgressPct = 0,
                    statusNote = "BIA active: hold 2 right metal buttons (do not press)"
                )
            }.onFailure { err ->
                WatchLogger.e("BIA", "getHealthTracker/setEventListener failed", err)
                WatchLogger.pushToPhone(appContext)
                startContinuousTrackers()
                _uiState.value = _uiState.value.copy(
                    biaMeasuring = false,
                    statusNote = "BIA err: ${err.javaClass.simpleName}"
                )
            }
        }
    }

    fun resolveIfAvailable(activity: Activity) {
        val err = lastConnectionError ?: return
        if (err.hasResolution()) {
            runCatching { err.resolve(activity) }
        }
    }

    fun disconnect() {
        stopAllOnDemandScans()
        pauseContinuousTrackers()
        runCatching { service?.disconnectService() }
    }

    private fun stopAllOnDemandScans() {
        stopSkinTempScan()
        stopSpo2Scan()
        stopBiaScan()
        _uiState.value = _uiState.value.copy(
            skinTempMeasuring = false,
            spo2Measuring = false,
            biaMeasuring = false
        )
    }

    private fun stopSkinTempScan() {
        runCatching { skinTempDemandTracker?.unsetEventListener() }
        skinTempDemandTracker = null
    }

    private fun stopSpo2Scan() {
        runCatching { spo2Tracker?.unsetEventListener() }
        spo2Tracker = null
    }

    private fun stopBiaScan() {
        biaPrepJob?.cancel()
        biaPrepJob = null
        runCatching { biaTracker?.unsetEventListener() }
        biaTracker = null
    }

    private fun throttledPublish() {
        val now = System.currentTimeMillis()
        onStatsChanged()
        if (now - lastPublishMs >= 15_000L) {
            lastPublishMs = now
            healthStore.publishToPhone(appContext)
        }
    }

    private fun handleTrackerError(source: String, error: HealthTracker.TrackerError) {
        Log.e(TAG, "TrackerError ($source): $error")
        WatchLogger.e("BIO_ERR", "$source TrackerError=$error")
        WatchLogger.pushToPhone(appContext)
        val note = when (error) {
            HealthTracker.TrackerError.PERMISSION_ERROR -> "$source: grant BioActive permission"
            HealthTracker.TrackerError.SDK_POLICY_ERROR -> "$source: enable Health Platform Dev mode"
        }
        _uiState.value = _uiState.value.copy(
            skinTempMeasuring = false,
            spo2Measuring = false,
            biaMeasuring = false,
            statusNote = note,
            lastError = note
        )
    }

    companion object {
        private const val TAG = "SteadfastBioActive"
    }
}
