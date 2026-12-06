package com.steadfast.wear

import android.content.Context
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.steadfast.core.WatchDailyStats
import com.steadfast.core.WearSyncContract
import java.time.LocalDate

/**
 * Watch-local health engine on Galaxy Watch 7:
 * - Calculates today's Avg HR, Resting HR (while sedentary), and Min/Max HR
 * - Tracks instant hardware steps (TYPE_STEP_COUNTER) + Wear Health Services daily stats
 * - Tracks overnight sleep duration from USER_ACTIVITY_ASLEEP transitions
 * - Publishes the full summary to the Phone Hub over Wear Data Layer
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
                putInt(KEY_SLEEP_MIN, 0)
                putFloat(KEY_HR_SUM, 0f)
                putInt(KEY_HR_COUNT, 0)
                putFloat(KEY_REST_HR_SUM, 0f)
                putInt(KEY_REST_HR_COUNT, 0)
                remove(KEY_MIN_HR)
                remove(KEY_MAX_HR)
                if (lastBoot >= 0L) putLong(KEY_DAY_START_BOOT_STEPS, lastBoot) else remove(KEY_DAY_START_BOOT_STEPS)
                apply()
            }
        }
        return today
    }

    fun recordHeartRateSample(bpm: Double, isMoving: Boolean) {
        if (bpm <= 25.0 || bpm >= 240.0) return
        ensureCurrentDay()
        val sum = prefs.getFloat(KEY_HR_SUM, 0f) + bpm.toFloat()
        val count = prefs.getInt(KEY_HR_COUNT, 0) + 1
        val prevMin = if (prefs.contains(KEY_MIN_HR)) prefs.getFloat(KEY_MIN_HR, 999f).toDouble() else bpm
        val prevMax = if (prefs.contains(KEY_MAX_HR)) prefs.getFloat(KEY_MAX_HR, 0f).toDouble() else bpm

        prefs.edit().apply {
            putFloat(KEY_HR_SUM, sum)
            putInt(KEY_HR_COUNT, count)
            putFloat(KEY_MIN_HR, minOf(prevMin, bpm).toFloat())
            putFloat(KEY_MAX_HR, maxOf(prevMax, bpm).toFloat())
            if (!isMoving) {
                val rSum = prefs.getFloat(KEY_REST_HR_SUM, 0f) + bpm.toFloat()
                val rCount = prefs.getInt(KEY_REST_HR_COUNT, 0) + 1
                putFloat(KEY_REST_HR_SUM, rSum)
                putInt(KEY_REST_HR_COUNT, rCount)
            }
            putLong(KEY_UPDATED_MS, System.currentTimeMillis())
            apply()
        }
    }

    fun updateMetrics(steps: Long?, calories: Double?, distanceMeters: Double?) {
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
            maxHrBpm = maxHr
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
            dataMap.putInt(WearSyncContract.KEY_SLEEP_MINUTES_WATCH, stats.sleepMinutesEstimated ?: -1)
            dataMap.putString(WearSyncContract.KEY_USER_ACTIVITY_STATE, stats.activityState)
            stats.avgHrBpm?.let { dataMap.putDouble(WearSyncContract.KEY_AVG_HR_BPM, it) }
            stats.restingHrBpm?.let { dataMap.putDouble(WearSyncContract.KEY_RESTING_HR_BPM, it) }
            stats.minHrBpm?.let { dataMap.putDouble(WearSyncContract.KEY_MIN_HR_BPM, it) }
            stats.maxHrBpm?.let { dataMap.putDouble(WearSyncContract.KEY_MAX_HR_BPM, it) }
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
    }
}
