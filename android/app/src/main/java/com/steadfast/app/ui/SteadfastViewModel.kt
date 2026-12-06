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
import com.steadfast.core.CravingCategory
import com.steadfast.core.CravingEntry
import com.steadfast.core.MealCheckIn
import com.steadfast.core.RiskAssessment
import com.steadfast.core.RiskEngine
import com.steadfast.core.RiskTier
import com.steadfast.core.StreakInfo
import com.steadfast.core.UnlockState
import com.steadfast.core.WatchDailyStats
import com.steadfast.core.WatchSignal
import com.steadfast.core.WearSyncContract
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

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
    val logLines: List<String> = emptyList(),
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
        _uiState.update { it.copy(logLines = lines) }
    }

    fun clearLogs() {
        SteadfastLogger.clear(getApplication())
        SteadfastLogger.i("LOGS", "Logs cleared by user")
        refreshLogs()
    }

    fun getFullLogsText(): String = SteadfastLogger.readFullText(getApplication())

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
                                            maxHrBpm = if (map.containsKey(WearSyncContract.KEY_MAX_HR_BPM)) map.getDouble(WearSyncContract.KEY_MAX_HR_BPM) else null
                                        )
                                    )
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

        val cravings = db.getRecentCravings(sevenDaysAgo)
        val meals = db.getRecentMeals(oneDayAgo)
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
                hrvRmssdMs = watchSignal?.hrvRmssdMs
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
            baselineHrvMs = healthResult?.baselineHrvMs,
            latestWatchSignal = watchSignal,
            recentCravings = cravings,
            lastBalancedMealMs = lastBalancedMealMs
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
                cravings7d = cravings,
                meals24h = meals,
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
            health = s.healthResult?.todaySnapshot,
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
            health = s.healthResult?.todaySnapshot,
            cravings7d = s.cravings7d,
            meals24h = s.meals24h
        )
    }
}
