package com.steadfast.core

/**
 * Shared Wear OS Data Layer paths & payload keys used by :wear (Galaxy Watch 7) and :app (Phone Hub).
 */
object WearSyncContract {
    const val PATH_WATCH_SIGNAL = "/steadfast/watch_signal"
    const val PATH_WATCH_DAILY_STATS = "/steadfast/watch_daily_stats"
    const val PATH_WORKOUT_COMPLETED = "/steadfast/workout_completed"
    const val PATH_CRAVING_TAP = "/steadfast/craving_tap"
    const val PATH_RISK_STATE = "/steadfast/risk_state"
    const val PATH_REQUEST_SYNC = "/steadfast/request_sync"
    const val PATH_PING_ACK = "/steadfast/ping_ack"

    const val KEY_TIMESTAMP_MS = "ts"
    const val KEY_HEART_RATE = "hr"
    const val KEY_HRV_RMSSD = "hrv"
    const val KEY_SKIN_TEMP = "temp"
    const val KEY_IS_MOVING = "moving"
    const val KEY_CRAVING_CATEGORY = "cat"
    const val KEY_RISK_TIER = "risk_tier"

    const val KEY_DATE_ISO = "date_iso"
    const val KEY_STEPS_DAILY = "steps_daily"
    const val KEY_CALORIES_DAILY = "calories_daily"
    const val KEY_DISTANCE_DAILY = "distance_daily"
    const val KEY_FLOORS_DAILY = "floors_daily"
    const val KEY_ACTIVE_MINUTES = "active_minutes"
    const val KEY_ZONE_FAT_BURN_MIN = "zone_fat_burn_min"
    const val KEY_ZONE_CARDIO_MIN = "zone_cardio_min"
    const val KEY_ZONE_PEAK_MIN = "zone_peak_min"
    const val KEY_SLEEP_MINUTES_WATCH = "sleep_minutes_watch"
    const val KEY_USER_ACTIVITY_STATE = "activity_state"
    const val KEY_AVG_HR_BPM = "avg_hr_bpm"
    const val KEY_RESTING_HR_BPM = "resting_hr_bpm"
    const val KEY_MIN_HR_BPM = "min_hr_bpm"
    const val KEY_MAX_HR_BPM = "max_hr_bpm"
    const val KEY_DAYLIGHT_MIN = "daylight_min"
    const val KEY_LATE_NIGHT_LIGHT_MIN = "late_night_light_min"
    const val KEY_LATEST_LUX = "latest_lux"
    const val KEY_BARO_PRESSURE_HPA = "baro_pressure_hpa"

    const val KEY_WORKOUT_TYPE = "workout_type"
    const val KEY_WORKOUT_START_MS = "workout_start_ms"
    const val KEY_WORKOUT_END_MS = "workout_end_ms"
    const val KEY_WORKOUT_DURATION_SEC = "workout_duration_sec"
    const val KEY_WORKOUT_CALORIES = "workout_calories"
    const val KEY_WORKOUT_DISTANCE = "workout_distance"
    const val KEY_WORKOUT_AVG_HR = "workout_avg_hr"
    const val KEY_WORKOUT_STEPS = "workout_steps"
    const val KEY_WORKOUT_REPS = "workout_reps"
    const val KEY_WORKOUT_GPS = "workout_gps"
}
