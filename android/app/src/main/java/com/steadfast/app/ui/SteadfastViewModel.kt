package com.steadfast.app.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.steadfast.app.ai.AiSummaryBuilder
import com.steadfast.app.ai.GeminiCoachClient
import com.steadfast.app.ai.ShareExportOptions
import com.steadfast.app.data.SteadfastDbHelper
import com.steadfast.app.data.SteadfastPrefs
import com.steadfast.app.health.HealthConnectRepository
import com.steadfast.app.health.HealthLoadResult
import com.steadfast.app.logging.SteadfastLogger
import com.steadfast.app.vpn.SteadfastVpnService
import com.steadfast.app.wear.SteadfastWearListenerService
import com.steadfast.core.BodyWeightEntry
import com.steadfast.core.CravingCategory
import com.steadfast.core.CravingEntry
import com.steadfast.core.HealthMath
import com.steadfast.core.MealCheckIn
import com.steadfast.core.ReadinessScore
import com.steadfast.core.RiskAssessment
import com.steadfast.core.RiskEngine
import com.steadfast.core.RiskTier
import com.steadfast.core.StreakInfo
import com.steadfast.core.UnlockState
import com.steadfast.core.WatchDailyStats
import com.steadfast.core.WatchSignal
import com.steadfast.core.WatchWorkoutRecord
import com.steadfast.core.WearSyncContract
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class SteadfastUiState(
    val selectedTab: Int = 0,
    val guardBanner: String? = null,
    val streak: StreakInfo = StreakInfo(0, 0),
    val healthResult: HealthLoadResult? = null,
    val risk: RiskAssessment = RiskAssessment(0, RiskTier.LOW, emptyList(), false, false, false),
    val cravings7d: List<CravingEntry> = emptyList(),
    val meals24h: List<MealCheckIn> = emptyList(),
    val unlockState: UnlockState = UnlockState.LOCKED,
    val unlockRemainingMs: Long = 0L,
    val vpnActive: Boolean = false,
    val customDomains: Set<String> = emptySet(),
    val pauseDeliveryOnHighRisk: Boolean = true,
    val geminiApiKey: String = "",
    val geminiResponse: String = "",
    val geminiLoading: Boolean = false,
    val exportOptions: ShareExportOptions = ShareExportOptions(),
    val urgeSurfRemainingSec: Int = 0,
    val latestWatchSignal: WatchSignal? = null,
    val watchDailyStats: WatchDailyStats? = null,
    val day1SeedSteps: Long = 0L,
    val readiness: ReadinessScore = ReadinessScore(60, "Good", emptyList()),
    val workouts7d: List<WatchWorkoutRecord> = emptyList(),
    val waterMlToday: Int = 0,
    val weights: List<BodyWeightEntry> = emptyList(),
    val biaHeightCm: Float = 175f,
    val biaWeightKg: Float = 70f,
    val biaAgeYears: Int = 30,
    val biaIsMale: Boolean = true,
    val logLines: List<String> = emptyList(),
    val watchLogLines: List<String> = emptyList(),
    val isPullingWatchLogs: Boolean = false,
    val isRefreshingHealth: Boolean = false
)

class SteadfastViewModel(application: Application) : AndroidViewModel(application) {

    val prefs = SteadfastPrefs(application)
    private val db = SteadfastDbHelper(application)
    val healthRepo = HealthConnectRepository(application)
    private val riskEngine = RiskEngine()
    private val geminiClient = GeminiCoachClient()

    private val _uiState = MutableStateFlow(SteadfastUiState())
    val uiState: StateFlow<SteadfastUiState> = _uiState.asStateFlow()

    @Volatile
    private var lastPingSentMs = 0L

    private val wearReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            recomputeState()
        }
    }

    init {
        SteadfastLogger.init(application)
        SteadfastLogger.i("APP", "SteadfastViewModel initialized")
        val filter = IntentFilter(SteadfastWearListenerService.ACTION_WEAR_DATA_UPDATED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            application.registerReceiver(wearReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            application.registerReceiver(wearReceiver, filter)
        }
        refreshAll()
        startTicker()
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().unregisterReceiver(wearReceiver) }
        super.onCleared()
    }

    private fun startTicker() {
        viewModelScope.launch {
            while (true) {
                delay(1_000L)
                tickUnlockAndUrgeSurf()
            }
        }
    }

    private fun tickUnlockAndUrgeSurf() {
        val sm = prefs.loadUnlockStateMachine()
        sm.tick(prefs.currentClockSample(), prefs.currentRiskHigh)
        prefs.saveUnlockStateMachine(sm)

        _uiState.update { cur ->
            val nextSurf = if (cur.urgeSurfRemainingSec > 0) cur.urgeSurfRemainingSec - 1 else 0
            cur.copy(
                unlockState = sm.state,
                unlockRemainingMs = sm.remainingMs,
                urgeSurfRemainingSec = nextSurf
            )
        }
    }

    fun selectTab(tab: Int) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == 4) refreshLogs()
    }

    fun refreshLogs() {
        val lines = SteadfastLogger.readLines(getApplication())
        val wLines = prefs.watchLogsText.lines().filter { it.isNotBlank() }.asReversed()
        _uiState.update { it.copy(logLines = lines, watchLogLines = wLines) }
    }

    fun clearLogs() {
        SteadfastLogger.clear(getApplication())
        SteadfastLogger.i("LOGS", "Logs cleared by user")
        refreshLogs()
    }

    fun getFullLogsText(): String {
        val phone = SteadfastLogger.readFullText(getApplication())
        val watch = prefs.watchLogsText
        return if (watch.isBlank()) phone else "$phone\n\n=== WATCH 7 LOGS ===\n$watch"
    }

    fun getWatchLogsText(): String =
        prefs.watchLogsText.ifBlank { "No Watch 7 logs pulled yet." }

    fun pullWatchLogs() {
        val app = getApplication<Application>()
        _uiState.update { it.copy(isPullingWatchLogs = true) }
        SteadfastLogger.i("WEAR_LOG", "Requesting Watch 7 logs...")
        runCatching {
            Wearable.getNodeClient(app).connectedNodes
                .addOnSuccessListener { nodes ->
                    for (node in nodes) {
                        Wearable.getMessageClient(app)
                            .sendMessage(node.id, WearSyncContract.PATH_WATCH_LOGS_REQUEST, ByteArray(0))
                    }
                    if (nodes.isEmpty()) {
                        SteadfastLogger.w("WEAR_LOG", "No connected watch node; reading cached DataClient items")
                    }
                }
        }
        viewModelScope.launch {
            delay(1_200L)
            pullLatestWatchDataItem()
            _uiState.update { it.copy(isPullingWatchLogs = false) }
        }
    }

    fun clearWatchLogs() {
        val app = getApplication<Application>()
        prefs.watchLogsTs = System.currentTimeMillis()
        prefs.watchLogsText = ""
        refreshLogs()
        SteadfastLogger.i("WEAR_LOG", "Clearing Watch 7 logs...")
        runCatching {
            Wearable.getNodeClient(app).connectedNodes
                .addOnSuccessListener { nodes ->
                    for (node in nodes) {
                        Wearable.getMessageClient(app)
                            .sendMessage(node.id, WearSyncContract.PATH_WATCH_LOGS_CLEAR, ByteArray(0))
                    }
                }
        }
    }

    fun runWatchDiagnostics() {
        val app = getApplication<Application>()
        SteadfastLogger.i("WEAR_DIAG", "Checking connected Wear nodes...")
        runCatching {
            Wearable.getNodeClient(app).connectedNodes
                .addOnSuccessListener { nodes ->
                    val desc = nodes.joinToString(", ") { "${it.displayName}(${it.id}, nearby=${it.isNearby})" }
                    SteadfastLogger.i("WEAR_DIAG", "Connected nodes (${nodes.size}): [$desc]")
                    refreshLogs()
                }
                .addOnFailureListener { err ->
                    SteadfastLogger.e("WEAR_DIAG", "connectedNodes failed", err)
                    refreshLogs()
                }
        }.onFailure { err ->
            SteadfastLogger.e("WEAR_DIAG", "Wearable NodeClient unavailable", err)
        }
        pullLatestWatchDataItem()
        refreshLogs()
    }

    fun showGuardBanner(reason: String?) {
        _uiState.update { it.copy(guardBanner = reason) }
    }

    fun refreshAll() {
        pullLatestWatchDataItem()
        pingWatchForFreshSignal()
        _uiState.update { it.copy(isRefreshingHealth = true) }
        viewModelScope.launch {
            try {
                val health = healthRepo.loadRecentHealth()
                recomputeState(health)
            } finally {
                _uiState.update { it.copy(isRefreshingHealth = false) }
            }
        }
    }

    private fun pingWatchForFreshSignal() {
        val now = System.currentTimeMillis()
        if (now - lastPingSentMs < 5_000L) return
        lastPingSentMs = now

        val app = getApplication<Application>()
        runCatching {
            Wearable.getNodeClient(app).connectedNodes
                .addOnSuccessListener { nodes ->
                    for (node in nodes) {
                        Wearable.getMessageClient(app)
                            .sendMessage(node.id, WearSyncContract.PATH_REQUEST_SYNC, ByteArray(0))
                            .addOnSuccessListener {
                                SteadfastLogger.i("WEAR_PING", "Requested live HR from ${node.displayName}")
                            }
                            .addOnFailureListener { err ->
                                SteadfastLogger.w("WEAR_PING", "Ping failed for ${node.displayName}: ${err.message}")
                            }
                    }
                }
        }
    }

    private fun pullLatestWatchDataItem() {
        val app = getApplication<Application>()
        runCatching {
            Wearable.getDataClient(app).dataItems
                .addOnSuccessListener { buffer ->
                    try {
                        var imported = false
                        var totalItems = 0
                        for (item in buffer) {
                            totalItems++
                            if (item.uri.path == WearSyncContract.PATH_WATCH_SIGNAL) {
                                val map = DataMapItem.fromDataItem(item).dataMap
                                val ts = map.getLong(WearSyncContract.KEY_TIMESTAMP_MS, 0L)
                                val hr = map.getDouble(WearSyncContract.KEY_HEART_RATE, 0.0)
                                val existingTs = db.getLatestWatchSignal()?.timestampMs ?: 0L
                                if (hr > 0.0 && ts > existingTs) {
                                    db.insertWatchSignal(
                                        WatchSignal(
                                            timestampMs = ts,
                                            heartRateBpm = hr,
                                            hrvRmssdMs = if (map.containsKey(WearSyncContract.KEY_HRV_RMSSD)) map.getDouble(WearSyncContract.KEY_HRV_RMSSD) else null,
                                            skinTempCelsius = if (map.containsKey(WearSyncContract.KEY_SKIN_TEMP)) map.getDouble(WearSyncContract.KEY_SKIN_TEMP) else null,
                                            isMovingOrExercising = map.getBoolean(WearSyncContract.KEY_IS_MOVING, false)
                                        )
                                    )
                                    imported = true
                                }
                            } else if (item.uri.path == WearSyncContract.PATH_WATCH_DAILY_STATS) {
                                val map = DataMapItem.fromDataItem(item).dataMap
                                val dateIso = map.getString(WearSyncContract.KEY_DATE_ISO, LocalDate.now().toString())
                                val ts = map.getLong(WearSyncContract.KEY_TIMESTAMP_MS, 0L)
                                val existingTs = prefs.loadWatchDailyStats()?.timestampMs ?: 0L
                                if (dateIso == LocalDate.now().toString() && ts > existingTs) {
                                    val sleepMin = map.getInt(WearSyncContract.KEY_SLEEP_MINUTES_WATCH, -1)
                                    prefs.saveWatchDailyStats(
                                        WatchDailyStats(
                                            dateIso = dateIso,
                                            timestampMs = ts,
                                            stepsDaily = map.getLong(WearSyncContract.KEY_STEPS_DAILY, 0L),
                                            caloriesDaily = map.getDouble(WearSyncContract.KEY_CALORIES_DAILY, 0.0),
                                            distanceMetersDaily = map.getDouble(WearSyncContract.KEY_DISTANCE_DAILY, 0.0),
                                            sleepMinutesEstimated = if (sleepMin >= 0) sleepMin else null,
                                            activityState = map.getString(WearSyncContract.KEY_USER_ACTIVITY_STATE, "PASSIVE"),
                                            avgHrBpm = if (map.containsKey(WearSyncContract.KEY_AVG_HR_BPM)) map.getDouble(WearSyncContract.KEY_AVG_HR_BPM) else null,
                                            restingHrBpm = if (map.containsKey(WearSyncContract.KEY_RESTING_HR_BPM)) map.getDouble(WearSyncContract.KEY_RESTING_HR_BPM) else null,
                                            minHrBpm = if (map.containsKey(WearSyncContract.KEY_MIN_HR_BPM)) map.getDouble(WearSyncContract.KEY_MIN_HR_BPM) else null,
                                            maxHrBpm = if (map.containsKey(WearSyncContract.KEY_MAX_HR_BPM)) map.getDouble(WearSyncContract.KEY_MAX_HR_BPM) else null,
                                            floorsDaily = map.getDouble(WearSyncContract.KEY_FLOORS_DAILY, 0.0),
                                            activeMinutes = map.getInt(WearSyncContract.KEY_ACTIVE_MINUTES, 0),
                                            zoneFatBurnMin = map.getInt(WearSyncContract.KEY_ZONE_FAT_BURN_MIN, 0),
                                            zoneCardioMin = map.getInt(WearSyncContract.KEY_ZONE_CARDIO_MIN, 0),
                                            zonePeakMin = map.getInt(WearSyncContract.KEY_ZONE_PEAK_MIN, 0),
                                            daylightMinutes = map.getInt(WearSyncContract.KEY_DAYLIGHT_MIN, 0),
                                            lateNightLightMinutes = map.getInt(WearSyncContract.KEY_LATE_NIGHT_LIGHT_MIN, 0),
                                            latestLux = if (map.containsKey(WearSyncContract.KEY_LATEST_LUX)) map.getDouble(WearSyncContract.KEY_LATEST_LUX) else null,
                                            baroPressureHpa = if (map.containsKey(WearSyncContract.KEY_BARO_PRESSURE_HPA)) map.getDouble(WearSyncContract.KEY_BARO_PRESSURE_HPA) else null,
                                            hrvRmssdMs = if (map.containsKey(WearSyncContract.KEY_HRV_RMSSD)) map.getDouble(WearSyncContract.KEY_HRV_RMSSD) else null,
                                            skinTempCelsius = if (map.containsKey(WearSyncContract.KEY_SKIN_TEMP)) map.getDouble(WearSyncContract.KEY_SKIN_TEMP) else null,
                                            spo2Percent = if (map.containsKey(WearSyncContract.KEY_SPO2_PCT)) map.getInt(WearSyncContract.KEY_SPO2_PCT) else null,
                                            bodyFatPct = if (map.containsKey(WearSyncContract.KEY_BODY_FAT_PCT)) map.getDouble(WearSyncContract.KEY_BODY_FAT_PCT) else null,
                                            skeletalMuscleMassKg = if (map.containsKey(WearSyncContract.KEY_SKELETAL_MUSCLE_KG)) map.getDouble(WearSyncContract.KEY_SKELETAL_MUSCLE_KG) else null,
                                            bodyWaterKg = if (map.containsKey(WearSyncContract.KEY_BODY_WATER_KG)) map.getDouble(WearSyncContract.KEY_BODY_WATER_KG) else null,
                                            bmrKcal = if (map.containsKey(WearSyncContract.KEY_BMR_KCAL)) map.getInt(WearSyncContract.KEY_BMR_KCAL) else null
                                        )
                                    )
                                    imported = true
                                }
                            } else if (item.uri.path == WearSyncContract.PATH_WORKOUT_COMPLETED) {
                                val map = DataMapItem.fromDataItem(item).dataMap
                                val rowId = db.insertWorkoutIfNew(
                                    WatchWorkoutRecord(
                                        workoutType = map.getString(WearSyncContract.KEY_WORKOUT_TYPE, "Workout"),
                                        startMs = map.getLong(WearSyncContract.KEY_WORKOUT_START_MS, 0L),
                                        endMs = map.getLong(WearSyncContract.KEY_WORKOUT_END_MS, 0L),
                                        durationSec = map.getLong(WearSyncContract.KEY_WORKOUT_DURATION_SEC, 0L),
                                        calories = map.getDouble(WearSyncContract.KEY_WORKOUT_CALORIES, 0.0),
                                        distanceMeters = map.getDouble(WearSyncContract.KEY_WORKOUT_DISTANCE, 0.0),
                                        avgHrBpm = if (map.containsKey(WearSyncContract.KEY_WORKOUT_AVG_HR)) map.getDouble(WearSyncContract.KEY_WORKOUT_AVG_HR) else null,
                                        steps = map.getLong(WearSyncContract.KEY_WORKOUT_STEPS, 0L),
                                        reps = map.getInt(WearSyncContract.KEY_WORKOUT_REPS, 0),
                                        usedGps = map.getBoolean(WearSyncContract.KEY_WORKOUT_GPS, false)
                                    )
                                )
                                if (rowId > 0L) imported = true
                            } else if (item.uri.path == WearSyncContract.PATH_WATCH_LOGS) {
                                val map = DataMapItem.fromDataItem(item).dataMap
                                val ts = map.getLong(WearSyncContract.KEY_TIMESTAMP_MS, 0L)
                                val text = map.getString(WearSyncContract.KEY_WATCH_LOGS_TEXT, "")
                                if (ts >= prefs.watchLogsTs) {
                                    prefs.watchLogsTs = ts
                                    prefs.watchLogsText = text
                                    imported = true
                                }
                            }
                        }
                        SteadfastLogger.i("WEAR_PULL", "DataClient items=$totalItems, importedNew=$imported")
                        if (imported) recomputeState() else refreshLogs()
                    } finally {
                        buffer.release()
                    }
                }
                .addOnFailureListener { err ->
                    SteadfastLogger.e("WEAR_PULL", "DataClient getDataItems failed", err)
                    refreshLogs()
                }
        }.onFailure { err ->
            SteadfastLogger.e("WEAR_PULL", "Wearable DataClient exception", err)
        }
    }

    private fun recomputeState(healthResult: HealthLoadResult? = _uiState.value.healthResult) {
        val now = System.currentTimeMillis()
        val sevenDaysAgo = now - 7L * 24 * 3600_000L
        val oneDayAgo = now - 24L * 3600_000L
        val startOfTodayMs = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

        val cravings = db.getRecentCravings(sevenDaysAgo)
        val meals = db.getRecentMeals(oneDayAgo)
        val workouts7d = db.getRecentWorkouts(sevenDaysAgo)
        val waterToday = db.getWaterTotalSince(startOfTodayMs)
        val weights = db.getRecentWeights()
        val lastBalancedMealMs = db.getLastBalancedMealMs()
        val watchSignal = db.getLatestWatchSignal()
        val watchStats = prefs.loadWatchDailyStats()
        val streak = StreakInfo(prefs.pornFreeDays(now), prefs.sugarFreeDays(now))

        val hcSnap = healthResult?.todaySnapshot
        val watchSleepMin = watchStats?.sleepMinutesEstimated
        val seedSteps = if (watchStats != null) {
            prefs.getDay1SeedSteps(watchStats.dateIso, hcSnap?.steps ?: 0L, watchStats.stepsDaily)
        } else 0L
        val totalWatchSteps = if (watchStats != null) seedSteps + watchStats.stepsDaily else 0L

        val effectiveHealth = when {
            hcSnap != null -> hcSnap.copy(
                sleepMinutes = watchSleepMin ?: hcSnap.sleepMinutes,
                steps = if (watchStats != null && totalWatchSteps > 0L) totalWatchSteps else hcSnap.steps
            )
            watchStats != null -> com.steadfast.core.HealthSnapshot(
                dateIso = watchStats.dateIso,
                sleepMinutes = watchSleepMin,
                steps = totalWatchSteps,
                restingHeartRateBpm = watchSignal?.heartRateBpm,
                workoutHeartRateAvgBpm = null,
                hrvRmssdMs = watchSignal?.hrvRmssdMs ?: watchStats?.hrvRmssdMs
            )
            else -> null
        }

        val sm = prefs.loadUnlockStateMachine()
        val risk = riskEngine.evaluate(
            nowMs = now,
            localHour24 = LocalTime.now().hour,
            streak = streak,
            health = effectiveHealth,
            baselineRestingHr = watchStats?.restingHrBpm ?: healthResult?.baselineRestingHr ?: 68.0,
            baselineHrvMs = healthResult?.baselineHrvMs ?: 45.0,
            latestWatchSignal = watchSignal,
            recentCravings = cravings,
            lastBalancedMealMs = lastBalancedMealMs
        )

        val readiness = HealthMath.computeReadinessScore(
            sleepMinutes = effectiveHealth?.sleepMinutes,
            restingHrBpm = watchStats?.restingHrBpm ?: healthResult?.baselineRestingHr,
            stepsToday = totalWatchSteps.takeIf { it > 0L } ?: (effectiveHealth?.steps ?: 0L),
            activeMinutes = watchStats?.activeMinutes ?: 0,
            waterMlToday = waterToday,
            sugarFreeDays = streak.sugarFreeDays
        )

        val highRisk = risk.tier == RiskTier.HIGH || risk.tier == RiskTier.CRITICAL
        prefs.currentRiskHigh = highRisk
        prefs.youtubeRestrictedActive = risk.shouldForceYoutubeRestricted
        sm.tick(prefs.currentClockSample(), highRisk)
        prefs.saveUnlockStateMachine(sm)

        _uiState.update {
            it.copy(
                streak = streak,
                healthResult = healthResult,
                risk = risk,
                readiness = readiness,
                cravings7d = cravings,
                meals24h = meals,
                workouts7d = workouts7d,
                waterMlToday = waterToday,
                weights = weights,
                biaHeightCm = prefs.biaHeightCm,
                biaWeightKg = prefs.biaWeightKg,
                biaAgeYears = prefs.biaAgeYears,
                biaIsMale = prefs.biaIsMale,
                unlockState = sm.state,
                unlockRemainingMs = sm.remainingMs,
                vpnActive = prefs.vpnEnabledDesired,
                customDomains = prefs.getCustomBlockedDomains(),
                pauseDeliveryOnHighRisk = prefs.pauseDeliveryOnHighRisk,
                geminiApiKey = prefs.geminiApiKey,
                latestWatchSignal = watchSignal,
                watchDailyStats = watchStats,
                day1SeedSteps = seedSteps,
                logLines = SteadfastLogger.readLines(getApplication())
            )
        }
    }

    fun addWater(amountMl: Int) {
        db.insertWater(amountMl)
        recomputeState()
    }

    fun logWeight(weightKg: Double, bodyFatPct: Double?, note: String) {
        if (weightKg <= 0.0) return
        db.insertWeight(
            BodyWeightEntry(
                timestampMs = System.currentTimeMillis(),
                weightKg = weightKg,
                bodyFatPct = bodyFatPct,
                note = note.trim()
            )
        )
        prefs.biaWeightKg = weightKg.toFloat()
        pushBiaProfileToWatch()
        recomputeState()
    }

    fun updateBiaProfile(heightCm: Float, weightKg: Float, ageYears: Int, isMale: Boolean) {
        prefs.biaHeightCm = heightCm
        prefs.biaWeightKg = weightKg
        prefs.biaAgeYears = ageYears
        prefs.biaIsMale = isMale
        pushBiaProfileToWatch()
        recomputeState()
    }

    private fun pushBiaProfileToWatch() {
        val app = getApplication<Application>()
        runCatching {
            val req = PutDataMapRequest.create(WearSyncContract.PATH_USER_PROFILE).apply {
                dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                dataMap.putFloat(WearSyncContract.KEY_PROFILE_HEIGHT_CM, prefs.biaHeightCm)
                dataMap.putFloat(WearSyncContract.KEY_PROFILE_WEIGHT_KG, prefs.biaWeightKg)
                dataMap.putInt(WearSyncContract.KEY_PROFILE_AGE, prefs.biaAgeYears)
                dataMap.putBoolean(WearSyncContract.KEY_PROFILE_IS_MALE, prefs.biaIsMale)
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(app).putDataItem(req)
            SteadfastLogger.i("WEAR_TX", "Synced BIA profile (${prefs.biaHeightCm.toInt()}cm, ${prefs.biaWeightKg.toInt()}kg) to Watch")
        }
    }

    fun logCraving(category: CravingCategory, intensity: Int, note: String, resisted: Boolean) {
        val now = System.currentTimeMillis()
        db.insertCraving(
            CravingEntry(
                timestampMs = now,
                category = category,
                intensity = intensity,
                triggerNote = note.trim(),
                resisted = resisted
            )
        )
        if (!resisted) {
            when (category) {
                CravingCategory.PORN -> prefs.pornStreakStartMs = now
                CravingCategory.SUGAR, CravingCategory.FOOD_DELIVERY -> prefs.sugarStreakStartMs = now
            }
        }
        recomputeState()
    }

    fun logMeal(description: String, balanced: Boolean) {
        if (description.isBlank()) return
        db.insertMeal(
            MealCheckIn(
                timestampMs = System.currentTimeMillis(),
                description = description.trim(),
                balancedMeal = balanced
            )
        )
        recomputeState()
    }

    fun startUrgeSurfing() {
        _uiState.update { it.copy(urgeSurfRemainingSec = 90) }
    }

    fun stopUrgeSurfing() {
        _uiState.update { it.copy(urgeSurfRemainingSec = 0) }
    }

    fun requestUnlock() {
        val sm = prefs.loadUnlockStateMachine()
        sm.requestUnlock(prefs.currentClockSample(), prefs.currentRiskHigh)
        prefs.saveUnlockStateMachine(sm)
        recomputeState()
    }

    fun cancelUnlock() {
        val sm = prefs.loadUnlockStateMachine()
        sm.cancelUnlock(prefs.currentClockSample())
        prefs.saveUnlockStateMachine(sm)
        recomputeState()
    }

    fun addBlockedDomain(domain: String) {
        prefs.addCustomBlockedDomain(domain)
        getApplication<Application>().startService(
            Intent(getApplication(), SteadfastVpnService::class.java).apply {
                action = SteadfastVpnService.ACTION_RELOAD_RULES
            }
        )
        recomputeState()
    }

    fun removeBlockedDomain(domain: String): Boolean {
        val sm = prefs.loadUnlockStateMachine()
        val allowed = sm.canLoosen(prefs.currentClockSample(), prefs.currentRiskHigh)
        prefs.saveUnlockStateMachine(sm)
        if (!allowed) return false

        prefs.removeCustomBlockedDomain(domain)
        getApplication<Application>().startService(
            Intent(getApplication(), SteadfastVpnService::class.java).apply {
                action = SteadfastVpnService.ACTION_RELOAD_RULES
            }
        )
        recomputeState()
        return true
    }

    fun setPauseDeliveryOnHighRisk(enabled: Boolean) {
        if (!enabled) {
            val sm = prefs.loadUnlockStateMachine()
            val allowed = sm.canLoosen(prefs.currentClockSample(), prefs.currentRiskHigh)
            prefs.saveUnlockStateMachine(sm)
            if (!allowed) return
        }
        prefs.pauseDeliveryOnHighRisk = enabled
        recomputeState()
    }

    fun setVpnActiveFlag(active: Boolean) {
        prefs.vpnEnabledDesired = active
        recomputeState()
    }

    fun updateGeminiApiKey(key: String) {
        prefs.geminiApiKey = key
        _uiState.update { it.copy(geminiApiKey = key) }
    }

    fun updateExportOptions(options: ShareExportOptions) {
        _uiState.update { it.copy(exportOptions = options) }
    }

    fun askGeminiCoach() {
        val s = _uiState.value
        val prompt = AiSummaryBuilder.buildGeminiCoachingPrompt(
            streak = s.streak,
            risk = s.risk,
            readiness = s.readiness,
            health = s.healthResult?.todaySnapshot,
            watchStats = s.watchDailyStats,
            workouts7d = s.workouts7d,
            waterMlToday = s.waterMlToday,
            latestWeight = s.weights.firstOrNull(),
            avgSleep7dMin = s.healthResult?.avgSleepMinutes7d,
            cravings7d = s.cravings7d,
            meals24h = s.meals24h
        )
        _uiState.update { it.copy(geminiLoading = true, geminiResponse = "") }
        viewModelScope.launch {
            val res = geminiClient.generateCoaching(s.geminiApiKey, prompt)
            _uiState.update {
                it.copy(
                    geminiLoading = false,
                    geminiResponse = res.getOrElse { err -> "Error: ${err.message}" }
                )
            }
        }
    }

    fun buildSharePrompt(): String {
        val s = _uiState.value
        return AiSummaryBuilder.buildShareSheetPrompt(
            options = s.exportOptions,
            streak = s.streak,
            risk = s.risk,
            readiness = s.readiness,
            health = s.healthResult?.todaySnapshot,
            watchStats = s.watchDailyStats,
            workouts7d = s.workouts7d,
            waterMlToday = s.waterMlToday,
            latestWeight = s.weights.firstOrNull(),
            cravings7d = s.cravings7d,
            meals24h = s.meals24h
        )
    }
}
