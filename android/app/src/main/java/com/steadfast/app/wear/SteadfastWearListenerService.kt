package com.steadfast.app.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.steadfast.app.MainActivity
import com.steadfast.app.data.SteadfastDbHelper
import com.steadfast.app.data.SteadfastPrefs
import com.steadfast.app.logging.SteadfastLogger
import com.steadfast.core.CravingCategory
import com.steadfast.core.CravingEntry
import com.steadfast.core.RiskEngine
import com.steadfast.core.RiskTier
import com.steadfast.core.StreakInfo
import com.steadfast.core.WatchDailyStats
import com.steadfast.core.WatchSignal
import com.steadfast.core.WatchWorkoutRecord
import com.steadfast.core.WearSyncContract
import java.time.LocalDate
import java.time.LocalTime

/**
 * Receives live craving button taps and heart-rate/movement signals from the Galaxy Watch 7 (:wear)
 * over the Wear OS Data Layer and updates the phone's RiskEngine immediately.
 */
class SteadfastWearListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        SteadfastLogger.init(this)
        if (messageEvent.path == WearSyncContract.PATH_PING_ACK) {
            val text = String(messageEvent.data, Charsets.UTF_8)
            SteadfastLogger.i("WEAR_ACK", "Watch reported: $text")
            sendBroadcast(Intent(ACTION_WEAR_DATA_UPDATED).setPackage(packageName))
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        SteadfastLogger.init(this)
        val db = SteadfastDbHelper(this)
        val prefs = SteadfastPrefs(this)
        var updated = false

        for (event in dataEvents) {
            if (event.type != DataEvent.TYPE_CHANGED) continue
            val path = event.dataItem.uri.path ?: continue
            val map = DataMapItem.fromDataItem(event.dataItem).dataMap

            when (path) {
                WearSyncContract.PATH_CRAVING_TAP -> {
                    val ts = map.getLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                    val catName = map.getString(WearSyncContract.KEY_CRAVING_CATEGORY, CravingCategory.PORN.name)
                    val category = runCatching { CravingCategory.valueOf(catName) }.getOrDefault(CravingCategory.PORN)
                    SteadfastLogger.i("WEAR_RX", "Received CRAVING_TAP: category=$category")
                    db.insertCraving(
                        CravingEntry(
                            timestampMs = ts,
                            category = category,
                            intensity = 4,
                            triggerNote = "Logged from Galaxy Watch",
                            resisted = true
                        )
                    )
                    updated = true
                }

                WearSyncContract.PATH_WATCH_SIGNAL -> {
                    val ts = map.getLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                    val hr = map.getDouble(WearSyncContract.KEY_HEART_RATE, 0.0)
                    SteadfastLogger.i("WEAR_RX", "Received WATCH_SIGNAL: hr=${hr.toInt()} bpm, ts=$ts")
                    if (hr > 0.0) {
                        val hrv = if (map.containsKey(WearSyncContract.KEY_HRV_RMSSD)) {
                            map.getDouble(WearSyncContract.KEY_HRV_RMSSD)
                        } else null
                        val temp = if (map.containsKey(WearSyncContract.KEY_SKIN_TEMP)) {
                            map.getDouble(WearSyncContract.KEY_SKIN_TEMP)
                        } else null
                        val moving = map.getBoolean(WearSyncContract.KEY_IS_MOVING, false)

                        val signal = WatchSignal(
                            timestampMs = ts,
                            heartRateBpm = hr,
                            hrvRmssdMs = hrv,
                            skinTempCelsius = temp,
                            isMovingOrExercising = moving
                        )
                        db.insertWatchSignal(signal)
                        evaluateRiskAndNotify(db, prefs, signal)
                        updated = true
                    }
                }

                WearSyncContract.PATH_WATCH_DAILY_STATS -> {
                    val dateIso = map.getString(WearSyncContract.KEY_DATE_ISO, LocalDate.now().toString())
                    val ts = map.getLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                    val steps = map.getLong(WearSyncContract.KEY_STEPS_DAILY, 0L)
                    val kcal = map.getDouble(WearSyncContract.KEY_CALORIES_DAILY, 0.0)
                    val dist = map.getDouble(WearSyncContract.KEY_DISTANCE_DAILY, 0.0)
                    val sleepMin = map.getInt(WearSyncContract.KEY_SLEEP_MINUTES_WATCH, -1)
                    val state = map.getString(WearSyncContract.KEY_USER_ACTIVITY_STATE, "PASSIVE")

                    val stats = WatchDailyStats(
                        dateIso = dateIso,
                        timestampMs = ts,
                        stepsDaily = steps,
                        caloriesDaily = kcal,
                        distanceMetersDaily = dist,
                        sleepMinutesEstimated = if (sleepMin >= 0) sleepMin else null,
                        activityState = state,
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
                    prefs.saveWatchDailyStats(stats)
                    SteadfastLogger.i(
                        "WEAR_RX",
                        "Received WATCH_DAILY_STATS: steps=$steps, kcal=${kcal.toInt()}, floors=${stats.floorsDaily}, active=${stats.activeMinutes}m, sun=${stats.daylightMinutes}m, state=$state"
                    )
                    updated = true
                }

                WearSyncContract.PATH_WORKOUT_COMPLETED -> {
                    val workout = WatchWorkoutRecord(
                        workoutType = map.getString(WearSyncContract.KEY_WORKOUT_TYPE, "Workout"),
                        startMs = map.getLong(WearSyncContract.KEY_WORKOUT_START_MS, System.currentTimeMillis()),
                        endMs = map.getLong(WearSyncContract.KEY_WORKOUT_END_MS, System.currentTimeMillis()),
                        durationSec = map.getLong(WearSyncContract.KEY_WORKOUT_DURATION_SEC, 0L),
                        calories = map.getDouble(WearSyncContract.KEY_WORKOUT_CALORIES, 0.0),
                        distanceMeters = map.getDouble(WearSyncContract.KEY_WORKOUT_DISTANCE, 0.0),
                        avgHrBpm = if (map.containsKey(WearSyncContract.KEY_WORKOUT_AVG_HR)) map.getDouble(WearSyncContract.KEY_WORKOUT_AVG_HR) else null,
                        steps = map.getLong(WearSyncContract.KEY_WORKOUT_STEPS, 0L),
                        reps = map.getInt(WearSyncContract.KEY_WORKOUT_REPS, 0),
                        usedGps = map.getBoolean(WearSyncContract.KEY_WORKOUT_GPS, false)
                    )
                    db.insertWorkoutIfNew(workout)
                    val extra = buildString {
                        if (workout.reps > 0) append(", ${workout.reps} reps")
                        if (workout.usedGps) append(", GPS")
                    }
                    SteadfastLogger.i(
                        "WEAR_RX",
                        "Saved WATCH workout: ${workout.workoutType} (${workout.durationSec / 60}m, ${workout.calories.toInt()} kcal$extra)"
                    )
                    updated = true
                }

                WearSyncContract.PATH_WATCH_LOGS -> {
                    val ts = map.getLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                    val text = map.getString(WearSyncContract.KEY_WATCH_LOGS_TEXT, "")
                    if (ts >= prefs.watchLogsTs) {
                        prefs.watchLogsTs = ts
                        prefs.watchLogsText = text
                        SteadfastLogger.i("WEAR_RX", "Received WATCH_LOGS (${text.length} chars)")
                        updated = true
                    }
                }
            }
        }

        if (updated) {
            sendBroadcast(Intent(ACTION_WEAR_DATA_UPDATED).setPackage(packageName))
        }
    }

    private fun evaluateRiskAndNotify(
        db: SteadfastDbHelper,
        prefs: SteadfastPrefs,
        latestSignal: WatchSignal
    ) {
        val now = System.currentTimeMillis()
        val recentCravings = db.getRecentCravings(now - 7L * 24 * 3600_000L)
        val streak = StreakInfo(prefs.pornFreeDays(now), prefs.sugarFreeDays(now))
        val assessment = RiskEngine().evaluate(
            nowMs = now,
            localHour24 = LocalTime.now().hour,
            streak = streak,
            health = null,
            baselineRestingHr = prefs.loadWatchDailyStats()?.restingHrBpm ?: 65.0,
            baselineHrvMs = 45.0,
            latestWatchSignal = latestSignal,
            recentCravings = recentCravings,
            lastBalancedMealMs = db.getLastBalancedMealMs()
        )

        val highRisk = assessment.tier == RiskTier.HIGH || assessment.tier == RiskTier.CRITICAL
        prefs.currentRiskHigh = highRisk
        prefs.youtubeRestrictedActive = assessment.shouldForceYoutubeRestricted

        if (highRisk) {
            postHighRiskAlert(assessment.score, assessment.factors.firstOrNull() ?: "Elevated stress & risk window")
        }
    }

    private fun postHighRiskAlert(score: Int, reason: String) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                ALERT_CHANNEL_ID,
                "Steadfast Risk Alerts",
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = android.app.Notification.Builder(this, ALERT_CHANNEL_ID)
            .setContentTitle("High Craving Risk ($score/100)")
            .setContentText("Pause & breathe 90s — $reason")
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(ALERT_NOTIFICATION_ID, notification)
    }

    companion object {
        const val ACTION_WEAR_DATA_UPDATED = "com.steadfast.app.WEAR_DATA_UPDATED"
        private const val ALERT_CHANNEL_ID = "steadfast_risk_alerts"
        private const val ALERT_NOTIFICATION_ID = 2002
    }
}
