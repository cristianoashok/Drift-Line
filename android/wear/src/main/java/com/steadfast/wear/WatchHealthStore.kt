package com.steadfast.wear

import android.content.Context
import android.hardware.SensorManager
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.steadfast.core.HealthMath
import com.steadfast.core.HrZone
import com.steadfast.core.WatchDailyStats
import com.steadfast.core.WatchWorkoutRecord
import com.steadfast.core.WearSyncContract
import java.time.LocalDate
import java.time.LocalTime

/**
 * Watch-local health engine on Galaxy Watch 7:
 * - Calculates today's Avg HR, Resting HR, Min/Max HR, and HR Zone minutes
 * - Tracks instant hardware steps (TYPE_STEP_COUNTER) + Wear Health Services daily stats
 * - Fuses Barometer (TYPE_PRESSURE) climb altitude with movement for verified floors
 * - Tracks Ambient Light (TYPE_LIGHT) daytime sun vs. late-night exposure
 * - Tracks overnight sleep duration from USER_ACTIVITY_ASLEEP transitions
 * - Publishes daily stats and completed workouts to the Phone Hub over Wear Data Layer
 */
class WatchHealthStore(context: Context) {

    private val prefs = context.getSharedPreferences("steadfast_watch_health", Context.MODE_PRIVATE)

    private fun ensureCurrentDay(): String {
        val today = LocalDate.now().toString()
        val savedDate = prefs.getString(KEY_DATE, null)
        if (savedDate != today) {
            val lastBoot = prefs.getLong(KEY_LAST_BOOT_STEPS, -1L)
            prefs.edit().apply {
                putString(KEY_DATE, today)
                putLong(KEY_STEPS, 0L)
                putLong(KEY_PASSIVE_STEPS, 0L)
                putFloat(KEY_CALORIES, 0f)
                putFloat(KEY_DISTANCE, 0f)
                putFloat(KEY_FLOORS, 0f)
                putFloat(KEY_CLIMB_METERS, 0f)
                putInt(KEY_ACTIVE_MIN, 0)
                putInt(KEY_ZONE_FAT_BURN_SEC, 0)
                putInt(KEY_ZONE_CARDIO_SEC, 0)
                putInt(KEY_ZONE_PEAK_SEC, 0)
                putInt(KEY_DAYLIGHT_SEC, 0)
                putInt(KEY_LATE_NIGHT_LIGHT_SEC, 0)
                putInt(KEY_SLEEP_MIN, 0)
                putFloat(KEY_HR_SUM, 0f)
                putInt(KEY_HR_COUNT, 0)
                putFloat(KEY_REST_HR_SUM, 0f)
                putInt(KEY_REST_HR_COUNT, 0)
                remove(KEY_MIN_HR)
                remove(KEY_MAX_HR)
                remove(KEY_HRV_RMSSD)
                remove(KEY_SKIN_TEMP)
                remove(KEY_SPO2_PCT)
                remove(KEY_LAST_HR_SAMPLE_MS)
                remove(KEY_LAST_LIGHT_SAMPLE_MS)
                if (lastBoot >= 0L) putLong(KEY_DAY_START_BOOT_STEPS, lastBoot) else remove(KEY_DAY_START_BOOT_STEPS)
                apply()
            }
        }
        return today
    }

    fun recordHeartRateSample(bpm: Double, isMoving: Boolean) {
        if (bpm <= 25.0 || bpm >= 240.0) return
        ensureCurrentDay()
        val now = System.currentTimeMillis()
        val sum = prefs.getFloat(KEY_HR_SUM, 0f) + bpm.toFloat()
        val count = prefs.getInt(KEY_HR_COUNT, 0) + 1
        val prevMin = if (prefs.contains(KEY_MIN_HR)) prefs.getFloat(KEY_MIN_HR, 999f).toDouble() else bpm
        val prevMax = if (prefs.contains(KEY_MAX_HR)) prefs.getFloat(KEY_MAX_HR, 0f).toDouble() else bpm

        val prevSampleMs = prefs.getLong(KEY_LAST_HR_SAMPLE_MS, 0L)
        val elapsedSec = if (prevSampleMs in 1 until now) {
            ((now - prevSampleMs) / 1000L).coerceIn(1L, 60L).toInt()
        } else 0

        var fatBurnSec = prefs.getInt(KEY_ZONE_FAT_BURN_SEC, 0)
        var cardioSec = prefs.getInt(KEY_ZONE_CARDIO_SEC, 0)
        var peakSec = prefs.getInt(KEY_ZONE_PEAK_SEC, 0)

        when (HealthMath.classifyHrZone(bpm)) {
            HrZone.FAT_BURN -> fatBurnSec += elapsedSec
            HrZone.CARDIO -> cardioSec += elapsedSec
            HrZone.PEAK -> peakSec += elapsedSec
            HrZone.REST, HrZone.WARM_UP -> Unit
        }
        val zoneActiveMin = (fatBurnSec + cardioSec + peakSec) / 60

        prefs.edit().apply {
            putFloat(KEY_HR_SUM, sum)
            putInt(KEY_HR_COUNT, count)
            putFloat(KEY_MIN_HR, minOf(prevMin, bpm).toFloat())
            putFloat(KEY_MAX_HR, maxOf(prevMax, bpm).toFloat())
            putLong(KEY_LAST_HR_SAMPLE_MS, now)
            putInt(KEY_ZONE_FAT_BURN_SEC, fatBurnSec)
            putInt(KEY_ZONE_CARDIO_SEC, cardioSec)
            putInt(KEY_ZONE_PEAK_SEC, peakSec)
            putInt(KEY_ACTIVE_MIN, maxOf(prefs.getInt(KEY_ACTIVE_MIN, 0), zoneActiveMin))
            if (!isMoving) {
                val rSum = prefs.getFloat(KEY_REST_HR_SUM, 0f) + bpm.toFloat()
                val rCount = prefs.getInt(KEY_REST_HR_COUNT, 0) + 1
                putFloat(KEY_REST_HR_SUM, rSum)
                putInt(KEY_REST_HR_COUNT, rCount)
            }
            putLong(KEY_UPDATED_MS, now)
            apply()
        }
    }

    fun recordLightSample(lux: Double, localHour24: Int = LocalTime.now().hour) {
        if (lux < 0.0) return
        ensureCurrentDay()
        val now = System.currentTimeMillis()
        val prevMs = prefs.getLong(KEY_LAST_LIGHT_SAMPLE_MS, 0L)
        val elapsedSec = if (prevMs in 1 until now) {
            ((now - prevMs) / 1000L).coerceIn(1L, 60L).toInt()
        } else 0

        var daylightSec = prefs.getInt(KEY_DAYLIGHT_SEC, 0)
        var lateNightSec = prefs.getInt(KEY_LATE_NIGHT_LIGHT_SEC, 0)

        if (localHour24 in 6..18 && lux >= 500.0) {
            daylightSec += elapsedSec
        } else if ((localHour24 >= 22 || localHour24 < 5) && lux >= 30.0) {
            lateNightSec += elapsedSec
        }

        prefs.edit()
            .putFloat(KEY_LATEST_LUX, lux.toFloat())
            .putLong(KEY_LAST_LIGHT_SAMPLE_MS, now)
            .putInt(KEY_DAYLIGHT_SEC, daylightSec)
            .putInt(KEY_LATE_NIGHT_LIGHT_SEC, lateNightSec)
            .putLong(KEY_UPDATED_MS, now)
            .apply()
    }

    fun recordBarometerSample(pressureHpa: Double, isMoving: Boolean) {
        if (pressureHpa !in 300.0..1100.0) return
        ensureCurrentDay()
        val currAlt = SensorManager.getAltitude(
            SensorManager.PRESSURE_STANDARD_ATMOSPHERE,
            pressureHpa.toFloat()
        ).toDouble()
        val prevAlt = if (prefs.contains(KEY_LAST_BARO_ALT)) prefs.getFloat(KEY_LAST_BARO_ALT, 0f).toDouble() else currAlt
        val gain = HealthMath.deltaClimbMeters(prevAlt, currAlt, isMoving)
        val totalClimb = prefs.getFloat(KEY_CLIMB_METERS, 0f).toDouble() + gain
        val prevFloors = prefs.getFloat(KEY_FLOORS, 0f).toDouble()
        val bestFloors = maxOf(prevFloors, totalClimb / 3.0)

        prefs.edit()
            .putFloat(KEY_LAST_BARO_ALT, currAlt.toFloat())
            .putFloat(KEY_BARO_PRESSURE_HPA, pressureHpa.toFloat())
            .putFloat(KEY_CLIMB_METERS, totalClimb.toFloat())
            .putFloat(KEY_FLOORS, bestFloors.toFloat())
            .putLong(KEY_UPDATED_MS, System.currentTimeMillis())
            .apply()
    }

    fun recordHrvRmssd(rmssdMs: Double) {
        if (rmssdMs !in 5.0..200.0) return
        ensureCurrentDay()
        prefs.edit()
            .putFloat(KEY_HRV_RMSSD, rmssdMs.toFloat())
            .putLong(KEY_UPDATED_MS, System.currentTimeMillis())
            .apply()
    }

    fun recordSkinTemperature(tempCelsius: Double) {
        if (tempCelsius !in 20.0..45.0) return
        ensureCurrentDay()
        prefs.edit()
            .putFloat(KEY_SKIN_TEMP, tempCelsius.toFloat())
            .putLong(KEY_UPDATED_MS, System.currentTimeMillis())
            .apply()
    }

    fun recordSpo2(percent: Int) {
        if (percent !in 70..100) return
        ensureCurrentDay()
        prefs.edit()
            .putInt(KEY_SPO2_PCT, percent)
            .putLong(KEY_UPDATED_MS, System.currentTimeMillis())
            .apply()
    }

    fun recordBiaBodyComposition(
        bodyFatPct: Double?,
        skeletalMuscleKg: Double?,
        bodyWaterKg: Double?,
        bmrKcal: Int?
    ) {
        ensureCurrentDay()
        prefs.edit().apply {
            if (bodyFatPct != null && bodyFatPct in 2.0..65.0) putFloat(KEY_BODY_FAT_PCT, bodyFatPct.toFloat())
            if (skeletalMuscleKg != null && skeletalMuscleKg in 10.0..90.0) putFloat(KEY_SKELETAL_MUSCLE_KG, skeletalMuscleKg.toFloat())
            if (bodyWaterKg != null && bodyWaterKg in 15.0..90.0) putFloat(KEY_BODY_WATER_KG, bodyWaterKg.toFloat())
            if (bmrKcal != null && bmrKcal in 800..5000) putInt(KEY_BMR_KCAL, bmrKcal)
            putLong(KEY_UPDATED_MS, System.currentTimeMillis())
            apply()
        }
    }

    fun saveUserProfile(heightCm: Float, weightKg: Float, ageYears: Int, isMale: Boolean) {
        prefs.edit()
            .putFloat(KEY_PROFILE_HEIGHT_CM, heightCm.coerceIn(120f, 230f))
            .putFloat(KEY_PROFILE_WEIGHT_KG, weightKg.coerceIn(30f, 250f))
            .putInt(KEY_PROFILE_AGE, ageYears.coerceIn(13, 100))
            .putBoolean(KEY_PROFILE_IS_MALE, isMale)
            .apply()
    }

    fun loadUserProfile(): BiaUserProfile = BiaUserProfile(
        heightCm = prefs.getFloat(KEY_PROFILE_HEIGHT_CM, 175f),
        weightKg = prefs.getFloat(KEY_PROFILE_WEIGHT_KG, 70f),
        ageYears = prefs.getInt(KEY_PROFILE_AGE, 30),
        isMale = prefs.getBoolean(KEY_PROFILE_IS_MALE, true)
    )

    fun addWorkoutActiveMinutes(extraMinutes: Int) {
        if (extraMinutes <= 0) return
        ensureCurrentDay()
        val prev = prefs.getInt(KEY_ACTIVE_MIN, 0)
        prefs.edit().putInt(KEY_ACTIVE_MIN, prev + extraMinutes).apply()
    }

    fun updateMetrics(
        steps: Long?,
        calories: Double?,
        distanceMeters: Double?,
        floors: Double? = null
    ) {
        ensureCurrentDay()
        val currentSteps = prefs.getLong(KEY_STEPS, 0L)
        prefs.edit().apply {
            if (steps != null && steps >= 0L) {
                putLong(KEY_PASSIVE_STEPS, steps)
                putLong(KEY_STEPS, maxOf(currentSteps, steps))
            }
            if (calories != null && calories >= 0.0) {
                val prevCal = prefs.getFloat(KEY_CALORIES, 0f).toDouble()
                putFloat(KEY_CALORIES, maxOf(prevCal, calories).toFloat())
            }
            if (distanceMeters != null && distanceMeters >= 0.0) {
                val prevDist = prefs.getFloat(KEY_DISTANCE, 0f).toDouble()
                putFloat(KEY_DISTANCE, maxOf(prevDist, distanceMeters).toFloat())
            }
            if (floors != null && floors >= 0.0) {
                val prevFloors = prefs.getFloat(KEY_FLOORS, 0f).toDouble()
                putFloat(KEY_FLOORS, maxOf(prevFloors, floors).toFloat())
            }
            putLong(KEY_UPDATED_MS, System.currentTimeMillis())
            apply()
        }
    }

    fun recordHardwareBootSteps(bootSteps: Long) {
        if (bootSteps < 0L) return
        ensureCurrentDay()
        var dayStart = prefs.getLong(KEY_DAY_START_BOOT_STEPS, -1L)
        if (dayStart < 0L || bootSteps < dayStart) {
            dayStart = bootSteps
        }
        val hwDelta = (bootSteps - dayStart).coerceAtLeast(0L)
        val passive = prefs.getLong(KEY_PASSIVE_STEPS, 0L)
        val bestSteps = maxOf(passive, hwDelta)
        val prevCal = prefs.getFloat(KEY_CALORIES, 0f).toDouble()
        val prevDist = prefs.getFloat(KEY_DISTANCE, 0f).toDouble()

        prefs.edit()
            .putLong(KEY_LAST_BOOT_STEPS, bootSteps)
            .putLong(KEY_DAY_START_BOOT_STEPS, dayStart)
            .putLong(KEY_STEPS, bestSteps)
            .putFloat(KEY_CALORIES, maxOf(prevCal, bestSteps * 0.04).toFloat())
            .putFloat(KEY_DISTANCE, maxOf(prevDist, bestSteps * 0.75).toFloat())
            .putLong(KEY_UPDATED_MS, System.currentTimeMillis())
            .apply()
    }

    fun recordActivityState(stateName: String, changeTimeMs: Long) {
        ensureCurrentDay()
        val prevState = prefs.getString(KEY_ACTIVITY_STATE, "UNKNOWN")
        val sleepStart = prefs.getLong(KEY_SLEEP_START_MS, 0L)

        val editor = prefs.edit().putString(KEY_ACTIVITY_STATE, stateName)
        if (stateName == "ASLEEP") {
            if (sleepStart <= 0L) {
                editor.putLong(KEY_SLEEP_START_MS, changeTimeMs)
            }
        } else if (prevState == "ASLEEP" && sleepStart > 0L && changeTimeMs > sleepStart) {
            val mins = ((changeTimeMs - sleepStart) / 60_000L).toInt()
            if (mins >= 20) {
                val existing = prefs.getInt(KEY_SLEEP_MIN, 0)
                editor.putInt(KEY_SLEEP_MIN, existing + mins)
            }
            editor.remove(KEY_SLEEP_START_MS)
        }
        editor.putLong(KEY_UPDATED_MS, System.currentTimeMillis()).apply()
    }

    fun currentStats(): WatchDailyStats {
        val today = ensureCurrentDay()
        val sleepMin = prefs.getInt(KEY_SLEEP_MIN, 0)
        val hrCount = prefs.getInt(KEY_HR_COUNT, 0)
        val restCount = prefs.getInt(KEY_REST_HR_COUNT, 0)
        val avgHr = if (hrCount > 0) (prefs.getFloat(KEY_HR_SUM, 0f) / hrCount).toDouble() else null
        val restHr = if (restCount > 0) (prefs.getFloat(KEY_REST_HR_SUM, 0f) / restCount).toDouble() else null
        val minHr = if (prefs.contains(KEY_MIN_HR)) prefs.getFloat(KEY_MIN_HR, 0f).toDouble() else null
        val maxHr = if (prefs.contains(KEY_MAX_HR)) prefs.getFloat(KEY_MAX_HR, 0f).toDouble() else null
        val latestLux = if (prefs.contains(KEY_LATEST_LUX)) prefs.getFloat(KEY_LATEST_LUX, 0f).toDouble() else null
        val baroHpa = if (prefs.contains(KEY_BARO_PRESSURE_HPA)) prefs.getFloat(KEY_BARO_PRESSURE_HPA, 0f).toDouble() else null

        return WatchDailyStats(
            dateIso = today,
            timestampMs = prefs.getLong(KEY_UPDATED_MS, System.currentTimeMillis()),
            stepsDaily = prefs.getLong(KEY_STEPS, 0L),
            caloriesDaily = prefs.getFloat(KEY_CALORIES, 0f).toDouble(),
            distanceMetersDaily = prefs.getFloat(KEY_DISTANCE, 0f).toDouble(),
            sleepMinutesEstimated = if (sleepMin > 0) sleepMin else null,
            activityState = prefs.getString(KEY_ACTIVITY_STATE, "PASSIVE") ?: "PASSIVE",
            avgHrBpm = avgHr,
            restingHrBpm = restHr,
            minHrBpm = minHr,
            maxHrBpm = maxHr,
            floorsDaily = prefs.getFloat(KEY_FLOORS, 0f).toDouble(),
            activeMinutes = prefs.getInt(KEY_ACTIVE_MIN, 0),
            zoneFatBurnMin = prefs.getInt(KEY_ZONE_FAT_BURN_SEC, 0) / 60,
            zoneCardioMin = prefs.getInt(KEY_ZONE_CARDIO_SEC, 0) / 60,
            zonePeakMin = prefs.getInt(KEY_ZONE_PEAK_SEC, 0) / 60,
            daylightMinutes = prefs.getInt(KEY_DAYLIGHT_SEC, 0) / 60,
            lateNightLightMinutes = prefs.getInt(KEY_LATE_NIGHT_LIGHT_SEC, 0) / 60,
            latestLux = latestLux,
            baroPressureHpa = baroHpa,
            hrvRmssdMs = if (prefs.contains(KEY_HRV_RMSSD)) prefs.getFloat(KEY_HRV_RMSSD, 0f).toDouble() else null,
            skinTempCelsius = if (prefs.contains(KEY_SKIN_TEMP)) prefs.getFloat(KEY_SKIN_TEMP, 0f).toDouble() else null,
            spo2Percent = if (prefs.contains(KEY_SPO2_PCT)) prefs.getInt(KEY_SPO2_PCT, 0) else null,
            bodyFatPct = if (prefs.contains(KEY_BODY_FAT_PCT)) prefs.getFloat(KEY_BODY_FAT_PCT, 0f).toDouble() else null,
            skeletalMuscleMassKg = if (prefs.contains(KEY_SKELETAL_MUSCLE_KG)) prefs.getFloat(KEY_SKELETAL_MUSCLE_KG, 0f).toDouble() else null,
            bodyWaterKg = if (prefs.contains(KEY_BODY_WATER_KG)) prefs.getFloat(KEY_BODY_WATER_KG, 0f).toDouble() else null,
            bmrKcal = if (prefs.contains(KEY_BMR_KCAL)) prefs.getInt(KEY_BMR_KCAL, 0) else null
        )
    }

    fun publishToPhone(context: Context) {
        val stats = currentStats()
        val req = PutDataMapRequest.create(WearSyncContract.PATH_WATCH_DAILY_STATS).apply {
            dataMap.putString(WearSyncContract.KEY_DATE_ISO, stats.dateIso)
            dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
            dataMap.putLong(WearSyncContract.KEY_STEPS_DAILY, stats.stepsDaily)
            dataMap.putDouble(WearSyncContract.KEY_CALORIES_DAILY, stats.caloriesDaily)
            dataMap.putDouble(WearSyncContract.KEY_DISTANCE_DAILY, stats.distanceMetersDaily)
            dataMap.putDouble(WearSyncContract.KEY_FLOORS_DAILY, stats.floorsDaily)
            dataMap.putInt(WearSyncContract.KEY_ACTIVE_MINUTES, stats.activeMinutes)
            dataMap.putInt(WearSyncContract.KEY_ZONE_FAT_BURN_MIN, stats.zoneFatBurnMin)
            dataMap.putInt(WearSyncContract.KEY_ZONE_CARDIO_MIN, stats.zoneCardioMin)
            dataMap.putInt(WearSyncContract.KEY_ZONE_PEAK_MIN, stats.zonePeakMin)
            dataMap.putInt(WearSyncContract.KEY_DAYLIGHT_MIN, stats.daylightMinutes)
            dataMap.putInt(WearSyncContract.KEY_LATE_NIGHT_LIGHT_MIN, stats.lateNightLightMinutes)
            stats.latestLux?.let { dataMap.putDouble(WearSyncContract.KEY_LATEST_LUX, it) }
            stats.baroPressureHpa?.let { dataMap.putDouble(WearSyncContract.KEY_BARO_PRESSURE_HPA, it) }
            stats.hrvRmssdMs?.let { dataMap.putDouble(WearSyncContract.KEY_HRV_RMSSD, it) }
            stats.skinTempCelsius?.let { dataMap.putDouble(WearSyncContract.KEY_SKIN_TEMP, it) }
            stats.spo2Percent?.let { dataMap.putInt(WearSyncContract.KEY_SPO2_PCT, it) }
            stats.bodyFatPct?.let { dataMap.putDouble(WearSyncContract.KEY_BODY_FAT_PCT, it) }
            stats.skeletalMuscleMassKg?.let { dataMap.putDouble(WearSyncContract.KEY_SKELETAL_MUSCLE_KG, it) }
            stats.bodyWaterKg?.let { dataMap.putDouble(WearSyncContract.KEY_BODY_WATER_KG, it) }
            stats.bmrKcal?.let { dataMap.putInt(WearSyncContract.KEY_BMR_KCAL, it) }
            dataMap.putInt(WearSyncContract.KEY_SLEEP_MINUTES_WATCH, stats.sleepMinutesEstimated ?: -1)
            dataMap.putString(WearSyncContract.KEY_USER_ACTIVITY_STATE, stats.activityState)
            stats.avgHrBpm?.let { dataMap.putDouble(WearSyncContract.KEY_AVG_HR_BPM, it) }
            stats.restingHrBpm?.let { dataMap.putDouble(WearSyncContract.KEY_RESTING_HR_BPM, it) }
            stats.minHrBpm?.let { dataMap.putDouble(WearSyncContract.KEY_MIN_HR_BPM, it) }
            stats.maxHrBpm?.let { dataMap.putDouble(WearSyncContract.KEY_MAX_HR_BPM, it) }
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context.applicationContext).putDataItem(req)
    }

    fun publishWorkoutToPhone(context: Context, workout: WatchWorkoutRecord) {
        val req = PutDataMapRequest.create(WearSyncContract.PATH_WORKOUT_COMPLETED).apply {
            dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
            dataMap.putString(WearSyncContract.KEY_WORKOUT_TYPE, workout.workoutType)
            dataMap.putLong(WearSyncContract.KEY_WORKOUT_START_MS, workout.startMs)
            dataMap.putLong(WearSyncContract.KEY_WORKOUT_END_MS, workout.endMs)
            dataMap.putLong(WearSyncContract.KEY_WORKOUT_DURATION_SEC, workout.durationSec)
            dataMap.putDouble(WearSyncContract.KEY_WORKOUT_CALORIES, workout.calories)
            dataMap.putDouble(WearSyncContract.KEY_WORKOUT_DISTANCE, workout.distanceMeters)
            workout.avgHrBpm?.let { dataMap.putDouble(WearSyncContract.KEY_WORKOUT_AVG_HR, it) }
            dataMap.putLong(WearSyncContract.KEY_WORKOUT_STEPS, workout.steps)
            dataMap.putInt(WearSyncContract.KEY_WORKOUT_REPS, workout.reps)
            dataMap.putBoolean(WearSyncContract.KEY_WORKOUT_GPS, workout.usedGps)
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context.applicationContext).putDataItem(req)
    }

    companion object {
        private const val KEY_DATE = "date_iso"
        private const val KEY_STEPS = "steps_daily"
        private const val KEY_PASSIVE_STEPS = "passive_steps_daily"
        private const val KEY_DAY_START_BOOT_STEPS = "day_start_boot_steps"
        private const val KEY_LAST_BOOT_STEPS = "last_boot_steps"
        private const val KEY_CALORIES = "calories_daily"
        private const val KEY_DISTANCE = "distance_daily"
        private const val KEY_FLOORS = "floors_daily"
        private const val KEY_CLIMB_METERS = "climb_meters"
        private const val KEY_LAST_BARO_ALT = "last_baro_alt"
        private const val KEY_BARO_PRESSURE_HPA = "baro_pressure_hpa"
        private const val KEY_ACTIVE_MIN = "active_minutes"
        private const val KEY_ZONE_FAT_BURN_SEC = "zone_fat_burn_sec"
        private const val KEY_ZONE_CARDIO_SEC = "zone_cardio_sec"
        private const val KEY_ZONE_PEAK_SEC = "zone_peak_sec"
        private const val KEY_LAST_HR_SAMPLE_MS = "last_hr_sample_ms"
        private const val KEY_DAYLIGHT_SEC = "daylight_sec"
        private const val KEY_LATE_NIGHT_LIGHT_SEC = "late_night_light_sec"
        private const val KEY_LATEST_LUX = "latest_lux"
        private const val KEY_LAST_LIGHT_SAMPLE_MS = "last_light_sample_ms"
        private const val KEY_SLEEP_MIN = "sleep_min"
        private const val KEY_SLEEP_START_MS = "sleep_start_ms"
        private const val KEY_ACTIVITY_STATE = "activity_state"
        private const val KEY_UPDATED_MS = "updated_ms"
        private const val KEY_HR_SUM = "hr_sum"
        private const val KEY_HR_COUNT = "hr_count"
        private const val KEY_REST_HR_SUM = "rest_hr_sum"
        private const val KEY_REST_HR_COUNT = "rest_hr_count"
        private const val KEY_MIN_HR = "min_hr"
        private const val KEY_MAX_HR = "max_hr"
        private const val KEY_HRV_RMSSD = "hrv_rmssd"
        private const val KEY_SKIN_TEMP = "skin_temp_c"
        private const val KEY_SPO2_PCT = "spo2_pct"
        private const val KEY_BODY_FAT_PCT = "body_fat_pct"
        private const val KEY_SKELETAL_MUSCLE_KG = "skeletal_muscle_kg"
        private const val KEY_BODY_WATER_KG = "body_water_kg"
        private const val KEY_BMR_KCAL = "bmr_kcal"
        private const val KEY_PROFILE_HEIGHT_CM = "profile_height_cm"
        private const val KEY_PROFILE_WEIGHT_KG = "profile_weight_kg"
        private const val KEY_PROFILE_AGE = "profile_age"
        private const val KEY_PROFILE_IS_MALE = "profile_is_male"
    }
}

data class BiaUserProfile(
    val heightCm: Float,
    val weightKg: Float,
    val ageYears: Int,
    val isMale: Boolean
)
