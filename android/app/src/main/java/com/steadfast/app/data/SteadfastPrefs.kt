package com.steadfast.app.data

import android.content.Context
import android.os.SystemClock
import com.steadfast.core.ClockSample
import com.steadfast.core.UnlockState
import com.steadfast.core.UnlockStateMachine
import com.steadfast.core.WatchDailyStats
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class SteadfastPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("steadfast_prefs", Context.MODE_PRIVATE)

    fun loadUnlockStateMachine(): UnlockStateMachine {
        val delayMs = prefs.getLong(KEY_DELAY_MS, UnlockStateMachine.DEFAULT_DELAY_MS)
        val windowMs = prefs.getLong(KEY_WINDOW_MS, UnlockStateMachine.DEFAULT_WINDOW_MS)
        val pauseOnHighRisk = prefs.getBoolean(KEY_PAUSE_ON_HIGH_RISK, true)
        val sm = UnlockStateMachine(delayMs, windowMs, pauseOnHighRisk)

        val stateName = prefs.getString(KEY_UNLOCK_STATE, UnlockState.LOCKED.name) ?: UnlockState.LOCKED.name
        val savedState = runCatching { UnlockState.valueOf(stateName) }.getOrDefault(UnlockState.LOCKED)
        val remainingMs = prefs.getLong(KEY_REMAINING_MS, 0L)
        val lastWall = prefs.getLong(KEY_LAST_WALL_MS, -1L)
        val lastMono = prefs.getLong(KEY_LAST_MONO_MS, -1L)
        val lastNet = if (prefs.contains(KEY_LAST_NET_MS)) prefs.getLong(KEY_LAST_NET_MS, 0L) else null

        val lastSample = if (lastWall >= 0L && lastMono >= 0L) {
            ClockSample(lastWall, lastMono, lastNet)
        } else null

        sm.restoreSnapshot(savedState, delayMs, remainingMs, lastSample)
        return sm
    }

    fun saveUnlockStateMachine(sm: UnlockStateMachine) {
        prefs.edit().apply {
            putString(KEY_UNLOCK_STATE, sm.state.name)
            putLong(KEY_DELAY_MS, sm.delayMs)
            putLong(KEY_WINDOW_MS, sm.windowMs)
            putLong(KEY_REMAINING_MS, sm.remainingMs)
            putBoolean(KEY_PAUSE_ON_HIGH_RISK, sm.pauseCountdownOnHighRisk)
            val sample = sm.lastSample
            if (sample != null) {
                putLong(KEY_LAST_WALL_MS, sample.wallMs)
                putLong(KEY_LAST_MONO_MS, sample.monoMs)
                val netMs = sample.netMs
                if (netMs != null) {
                    putLong(KEY_LAST_NET_MS, netMs)
                } else {
                    remove(KEY_LAST_NET_MS)
                }
            }
            apply()
        }
    }

    fun currentClockSample(networkTimeMs: Long? = null): ClockSample {
        return ClockSample(
            wallMs = System.currentTimeMillis(),
            monoMs = SystemClock.elapsedRealtime(),
            netMs = networkTimeMs
        )
    }

    var pornStreakStartMs: Long
        get() {
            val saved = prefs.getLong(KEY_PORN_STREAK_START, 0L)
            if (saved > 0L) return saved
            val now = System.currentTimeMillis()
            prefs.edit().putLong(KEY_PORN_STREAK_START, now).apply()
            return now
        }
        set(value) = prefs.edit().putLong(KEY_PORN_STREAK_START, value).apply()

    var sugarStreakStartMs: Long
        get() {
            val saved = prefs.getLong(KEY_SUGAR_STREAK_START, 0L)
            if (saved > 0L) return saved
            val now = System.currentTimeMillis()
            prefs.edit().putLong(KEY_SUGAR_STREAK_START, now).apply()
            return now
        }
        set(value) = prefs.edit().putLong(KEY_SUGAR_STREAK_START, value).apply()

    fun pornFreeDays(nowMs: Long = System.currentTimeMillis()): Int =
        TimeUnit.MILLISECONDS.toDays((nowMs - pornStreakStartMs).coerceAtLeast(0L)).toInt()

    fun sugarFreeDays(nowMs: Long = System.currentTimeMillis()): Int =
        TimeUnit.MILLISECONDS.toDays((nowMs - sugarStreakStartMs).coerceAtLeast(0L)).toInt()

    var geminiApiKey: String
        get() = prefs.getString(KEY_GEMINI_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GEMINI_API_KEY, value.trim()).apply()

    var accountabilityEmail: String
        get() = prefs.getString(KEY_ACCOUNTABILITY_EMAIL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ACCOUNTABILITY_EMAIL, value.trim()).apply()

    var pauseDeliveryOnHighRisk: Boolean
        get() = prefs.getBoolean(KEY_PAUSE_DELIVERY_HIGH_RISK, true)
        set(value) = prefs.edit().putBoolean(KEY_PAUSE_DELIVERY_HIGH_RISK, value).apply()

    var vpnEnabledDesired: Boolean
        get() = prefs.getBoolean(KEY_VPN_DESIRED, false)
        set(value) = prefs.edit().putBoolean(KEY_VPN_DESIRED, value).apply()

    var currentRiskHigh: Boolean
        get() = prefs.getBoolean(KEY_CURRENT_RISK_HIGH, false)
        set(value) = prefs.edit().putBoolean(KEY_CURRENT_RISK_HIGH, value).apply()

    var youtubeRestrictedActive: Boolean
        get() = prefs.getBoolean(KEY_YT_RESTRICTED, false)
        set(value) = prefs.edit().putBoolean(KEY_YT_RESTRICTED, value).apply()

    fun getCustomBlockedDomains(): Set<String> =
        prefs.getStringSet(KEY_CUSTOM_DOMAINS, emptySet())?.toSet() ?: emptySet()

    fun addCustomBlockedDomain(domain: String) {
        val norm = domain.trim().lowercase().trimEnd('.')
        if (norm.isEmpty()) return
        val updated = getCustomBlockedDomains().toMutableSet()
        updated.add(norm)
        prefs.edit().putStringSet(KEY_CUSTOM_DOMAINS, updated).apply()
    }

    fun removeCustomBlockedDomain(domain: String) {
        val norm = domain.trim().lowercase().trimEnd('.')
        val updated = getCustomBlockedDomains().toMutableSet()
        updated.remove(norm)
        prefs.edit().putStringSet(KEY_CUSTOM_DOMAINS, updated).apply()
    }

    fun saveWatchDailyStats(stats: WatchDailyStats) {
        prefs.edit().apply {
            putString(KEY_WATCH_DATE, stats.dateIso)
            putLong(KEY_WATCH_TS, stats.timestampMs)
            putLong(KEY_WATCH_STEPS, stats.stepsDaily)
            putFloat(KEY_WATCH_CALORIES, stats.caloriesDaily.toFloat())
            putFloat(KEY_WATCH_DISTANCE, stats.distanceMetersDaily.toFloat())
            putFloat(KEY_WATCH_FLOORS, stats.floorsDaily.toFloat())
            putInt(KEY_WATCH_ACTIVE_MIN, stats.activeMinutes)
            putInt(KEY_WATCH_ZONE_FB, stats.zoneFatBurnMin)
            putInt(KEY_WATCH_ZONE_CARDIO, stats.zoneCardioMin)
            putInt(KEY_WATCH_ZONE_PEAK, stats.zonePeakMin)
            putInt(KEY_WATCH_DAYLIGHT_MIN, stats.daylightMinutes)
            putInt(KEY_WATCH_LATE_NIGHT_LIGHT_MIN, stats.lateNightLightMinutes)
            val lux = stats.latestLux
            if (lux != null) putFloat(KEY_WATCH_LATEST_LUX, lux.toFloat()) else remove(KEY_WATCH_LATEST_LUX)
            val baro = stats.baroPressureHpa
            if (baro != null) putFloat(KEY_WATCH_BARO_HPA, baro.toFloat()) else remove(KEY_WATCH_BARO_HPA)
            val hrv = stats.hrvRmssdMs
            if (hrv != null) putFloat(KEY_WATCH_HRV_RMSSD, hrv.toFloat()) else remove(KEY_WATCH_HRV_RMSSD)
            val skinTemp = stats.skinTempCelsius
            if (skinTemp != null) putFloat(KEY_WATCH_SKIN_TEMP, skinTemp.toFloat()) else remove(KEY_WATCH_SKIN_TEMP)
            val spo2 = stats.spo2Percent
            if (spo2 != null) putInt(KEY_WATCH_SPO2_PCT, spo2) else remove(KEY_WATCH_SPO2_PCT)
            val bf = stats.bodyFatPct
            if (bf != null) putFloat(KEY_WATCH_BODY_FAT_PCT, bf.toFloat()) else remove(KEY_WATCH_BODY_FAT_PCT)
            val muscle = stats.skeletalMuscleMassKg
            if (muscle != null) putFloat(KEY_WATCH_MUSCLE_KG, muscle.toFloat()) else remove(KEY_WATCH_MUSCLE_KG)
            val water = stats.bodyWaterKg
            if (water != null) putFloat(KEY_WATCH_WATER_KG, water.toFloat()) else remove(KEY_WATCH_WATER_KG)
            val bmr = stats.bmrKcal
            if (bmr != null) putInt(KEY_WATCH_BMR_KCAL, bmr) else remove(KEY_WATCH_BMR_KCAL)
            putInt(KEY_WATCH_SLEEP_MIN, stats.sleepMinutesEstimated ?: -1)
            putString(KEY_WATCH_ACTIVITY_STATE, stats.activityState)
            val avg = stats.avgHrBpm
            val rest = stats.restingHrBpm
            val min = stats.minHrBpm
            val max = stats.maxHrBpm
            if (avg != null) putFloat(KEY_WATCH_AVG_HR, avg.toFloat()) else remove(KEY_WATCH_AVG_HR)
            if (rest != null) putFloat(KEY_WATCH_REST_HR, rest.toFloat()) else remove(KEY_WATCH_REST_HR)
            if (min != null) putFloat(KEY_WATCH_MIN_HR, min.toFloat()) else remove(KEY_WATCH_MIN_HR)
            if (max != null) putFloat(KEY_WATCH_MAX_HR, max.toFloat()) else remove(KEY_WATCH_MAX_HR)
            apply()
        }
    }

    fun loadWatchDailyStats(): WatchDailyStats? {
        val today = LocalDate.now().toString()
        val savedDate = prefs.getString(KEY_WATCH_DATE, null) ?: return null
        if (savedDate != today) return null
        val sleepMin = prefs.getInt(KEY_WATCH_SLEEP_MIN, -1)
        return WatchDailyStats(
            dateIso = savedDate,
            timestampMs = prefs.getLong(KEY_WATCH_TS, 0L),
            stepsDaily = prefs.getLong(KEY_WATCH_STEPS, 0L),
            caloriesDaily = prefs.getFloat(KEY_WATCH_CALORIES, 0f).toDouble(),
            distanceMetersDaily = prefs.getFloat(KEY_WATCH_DISTANCE, 0f).toDouble(),
            sleepMinutesEstimated = if (sleepMin >= 0) sleepMin else null,
            activityState = prefs.getString(KEY_WATCH_ACTIVITY_STATE, "PASSIVE") ?: "PASSIVE",
            avgHrBpm = if (prefs.contains(KEY_WATCH_AVG_HR)) prefs.getFloat(KEY_WATCH_AVG_HR, 0f).toDouble() else null,
            restingHrBpm = if (prefs.contains(KEY_WATCH_REST_HR)) prefs.getFloat(KEY_WATCH_REST_HR, 0f).toDouble() else null,
            minHrBpm = if (prefs.contains(KEY_WATCH_MIN_HR)) prefs.getFloat(KEY_WATCH_MIN_HR, 0f).toDouble() else null,
            maxHrBpm = if (prefs.contains(KEY_WATCH_MAX_HR)) prefs.getFloat(KEY_WATCH_MAX_HR, 0f).toDouble() else null,
            floorsDaily = prefs.getFloat(KEY_WATCH_FLOORS, 0f).toDouble(),
            activeMinutes = prefs.getInt(KEY_WATCH_ACTIVE_MIN, 0),
            zoneFatBurnMin = prefs.getInt(KEY_WATCH_ZONE_FB, 0),
            zoneCardioMin = prefs.getInt(KEY_WATCH_ZONE_CARDIO, 0),
            zonePeakMin = prefs.getInt(KEY_WATCH_ZONE_PEAK, 0),
            daylightMinutes = prefs.getInt(KEY_WATCH_DAYLIGHT_MIN, 0),
            lateNightLightMinutes = prefs.getInt(KEY_WATCH_LATE_NIGHT_LIGHT_MIN, 0),
            latestLux = if (prefs.contains(KEY_WATCH_LATEST_LUX)) prefs.getFloat(KEY_WATCH_LATEST_LUX, 0f).toDouble() else null,
            baroPressureHpa = if (prefs.contains(KEY_WATCH_BARO_HPA)) prefs.getFloat(KEY_WATCH_BARO_HPA, 0f).toDouble() else null,
            hrvRmssdMs = if (prefs.contains(KEY_WATCH_HRV_RMSSD)) prefs.getFloat(KEY_WATCH_HRV_RMSSD, 0f).toDouble() else null,
            skinTempCelsius = if (prefs.contains(KEY_WATCH_SKIN_TEMP)) prefs.getFloat(KEY_WATCH_SKIN_TEMP, 0f).toDouble() else null,
            spo2Percent = if (prefs.contains(KEY_WATCH_SPO2_PCT)) prefs.getInt(KEY_WATCH_SPO2_PCT, 0) else null,
            bodyFatPct = if (prefs.contains(KEY_WATCH_BODY_FAT_PCT)) prefs.getFloat(KEY_WATCH_BODY_FAT_PCT, 0f).toDouble() else null,
            skeletalMuscleMassKg = if (prefs.contains(KEY_WATCH_MUSCLE_KG)) prefs.getFloat(KEY_WATCH_MUSCLE_KG, 0f).toDouble() else null,
            bodyWaterKg = if (prefs.contains(KEY_WATCH_WATER_KG)) prefs.getFloat(KEY_WATCH_WATER_KG, 0f).toDouble() else null,
            bmrKcal = if (prefs.contains(KEY_WATCH_BMR_KCAL)) prefs.getInt(KEY_WATCH_BMR_KCAL, 0) else null
        )
    }

    var biaHeightCm: Float
        get() = prefs.getFloat(KEY_BIA_HEIGHT_CM, 175f)
        set(value) = prefs.edit().putFloat(KEY_BIA_HEIGHT_CM, value.coerceIn(120f, 230f)).apply()

    var biaWeightKg: Float
        get() = prefs.getFloat(KEY_BIA_WEIGHT_KG, 70f)
        set(value) = prefs.edit().putFloat(KEY_BIA_WEIGHT_KG, value.coerceIn(30f, 250f)).apply()

    var biaAgeYears: Int
        get() = prefs.getInt(KEY_BIA_AGE_YEARS, 30)
        set(value) = prefs.edit().putInt(KEY_BIA_AGE_YEARS, value.coerceIn(13, 100)).apply()

    var watchLogsText: String
        get() = prefs.getString(KEY_WATCH_LOGS_TEXT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_WATCH_LOGS_TEXT, value).apply()

    var watchLogsTs: Long
        get() = prefs.getLong(KEY_WATCH_LOGS_TS, 0L)
        set(value) = prefs.edit().putLong(KEY_WATCH_LOGS_TS, value).apply()

    var biaIsMale: Boolean
        get() = prefs.getBoolean(KEY_BIA_IS_MALE, true)
        set(value) = prefs.edit().putBoolean(KEY_BIA_IS_MALE, value).apply()

    /**
     * On the very first day Watch-Core is installed mid-day, seeds pre-install steps once
     * from Health Connect so today's total matches. Returns 0 on all subsequent days.
     */
    fun getDay1SeedSteps(todayIso: String, hcSteps: Long, watchSteps: Long): Long {
        val seedDate = prefs.getString(KEY_DAY1_SEED_DATE, null)
        if (seedDate == null) {
            if (hcSteps > watchSteps) {
                val seed = (hcSteps - watchSteps).coerceAtLeast(0L)
                prefs.edit()
                    .putString(KEY_DAY1_SEED_DATE, todayIso)
                    .putLong(KEY_DAY1_SEED_STEPS, seed)
                    .apply()
                return seed
            }
            return 0L
        }
        return if (seedDate == todayIso) prefs.getLong(KEY_DAY1_SEED_STEPS, 0L) else 0L
    }

    companion object {
        private const val KEY_UNLOCK_STATE = "unlock_state"
        private const val KEY_DELAY_MS = "unlock_delay_ms"
        private const val KEY_WINDOW_MS = "unlock_window_ms"
        private const val KEY_REMAINING_MS = "unlock_remaining_ms"
        private const val KEY_PAUSE_ON_HIGH_RISK = "pause_on_high_risk"
        private const val KEY_LAST_WALL_MS = "last_wall_ms"
        private const val KEY_LAST_MONO_MS = "last_mono_ms"
        private const val KEY_LAST_NET_MS = "last_net_ms"
        private const val KEY_PORN_STREAK_START = "porn_streak_start_ms"
        private const val KEY_SUGAR_STREAK_START = "sugar_streak_start_ms"
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_ACCOUNTABILITY_EMAIL = "accountability_email"
        private const val KEY_PAUSE_DELIVERY_HIGH_RISK = "pause_delivery_high_risk"
        private const val KEY_VPN_DESIRED = "vpn_desired"
        private const val KEY_CURRENT_RISK_HIGH = "current_risk_high"
        private const val KEY_YT_RESTRICTED = "yt_restricted"
        private const val KEY_CUSTOM_DOMAINS = "custom_blocked_domains"
        private const val KEY_WATCH_DATE = "watch_date_iso"
        private const val KEY_WATCH_TS = "watch_stats_ts"
        private const val KEY_WATCH_STEPS = "watch_steps_daily"
        private const val KEY_WATCH_CALORIES = "watch_calories_daily"
        private const val KEY_WATCH_DISTANCE = "watch_distance_daily"
        private const val KEY_WATCH_FLOORS = "watch_floors_daily"
        private const val KEY_WATCH_ACTIVE_MIN = "watch_active_min"
        private const val KEY_WATCH_ZONE_FB = "watch_zone_fb"
        private const val KEY_WATCH_ZONE_CARDIO = "watch_zone_cardio"
        private const val KEY_WATCH_ZONE_PEAK = "watch_zone_peak"
        private const val KEY_WATCH_SLEEP_MIN = "watch_sleep_min"
        private const val KEY_WATCH_ACTIVITY_STATE = "watch_activity_state"
        private const val KEY_WATCH_AVG_HR = "watch_avg_hr"
        private const val KEY_WATCH_REST_HR = "watch_rest_hr"
        private const val KEY_WATCH_MIN_HR = "watch_min_hr"
        private const val KEY_WATCH_MAX_HR = "watch_max_hr"
        private const val KEY_WATCH_DAYLIGHT_MIN = "watch_daylight_min"
        private const val KEY_WATCH_LATE_NIGHT_LIGHT_MIN = "watch_late_night_light_min"
        private const val KEY_WATCH_LATEST_LUX = "watch_latest_lux"
        private const val KEY_WATCH_BARO_HPA = "watch_baro_hpa"
        private const val KEY_WATCH_HRV_RMSSD = "watch_hrv_rmssd"
        private const val KEY_WATCH_SKIN_TEMP = "watch_skin_temp"
        private const val KEY_WATCH_SPO2_PCT = "watch_spo2_pct"
        private const val KEY_WATCH_BODY_FAT_PCT = "watch_body_fat_pct"
        private const val KEY_WATCH_MUSCLE_KG = "watch_muscle_kg"
        private const val KEY_WATCH_WATER_KG = "watch_water_kg"
        private const val KEY_WATCH_BMR_KCAL = "watch_bmr_kcal"
        private const val KEY_BIA_HEIGHT_CM = "bia_height_cm"
        private const val KEY_BIA_WEIGHT_KG = "bia_weight_kg"
        private const val KEY_BIA_AGE_YEARS = "bia_age_years"
        private const val KEY_BIA_IS_MALE = "bia_is_male"
        private const val KEY_DAY1_SEED_DATE = "day1_seed_date"
        private const val KEY_DAY1_SEED_STEPS = "day1_seed_steps"
        private const val KEY_WATCH_LOGS_TEXT = "watch_logs_text"
        private const val KEY_WATCH_LOGS_TS = "watch_logs_ts"
    }
}
