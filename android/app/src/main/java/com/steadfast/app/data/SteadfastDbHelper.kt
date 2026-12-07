package com.steadfast.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.steadfast.core.BodyWeightEntry
import com.steadfast.core.CravingCategory
import com.steadfast.core.CravingEntry
import com.steadfast.core.MealCheckIn
import com.steadfast.core.WatchSignal
import com.steadfast.core.WatchWorkoutRecord

class SteadfastDbHelper(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cravings (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                category TEXT NOT NULL,
                intensity INTEGER NOT NULL,
                trigger_note TEXT NOT NULL,
                resisted INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS meals (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                description TEXT NOT NULL,
                balanced_meal INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS watch_signals (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                heart_rate_bpm REAL NOT NULL,
                hrv_rmssd_ms REAL,
                skin_temp_c REAL,
                is_moving INTEGER NOT NULL
            )
            """.trimIndent()
        )
        createHealthTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createHealthTables(db)
        }
        if (oldVersion < 3) {
            runCatching { db.execSQL("ALTER TABLE workouts ADD COLUMN reps INTEGER NOT NULL DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE workouts ADD COLUMN used_gps INTEGER NOT NULL DEFAULT 0") }
        }
    }

    private fun createHealthTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS workouts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                workout_type TEXT NOT NULL,
                start_ms INTEGER NOT NULL UNIQUE,
                end_ms INTEGER NOT NULL,
                duration_sec INTEGER NOT NULL,
                calories REAL NOT NULL,
                distance_meters REAL NOT NULL,
                avg_hr_bpm REAL,
                steps INTEGER NOT NULL,
                reps INTEGER NOT NULL DEFAULT 0,
                used_gps INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS water_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                amount_ml INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS weight_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                weight_kg REAL NOT NULL,
                body_fat_pct REAL,
                note TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    fun insertCraving(entry: CravingEntry): Long {
        val values = ContentValues().apply {
            put("timestamp_ms", entry.timestampMs)
            put("category", entry.category.name)
            put("intensity", entry.intensity.coerceIn(1, 5))
            put("trigger_note", entry.triggerNote)
            put("resisted", if (entry.resisted) 1 else 0)
        }
        return writableDatabase.insert("cravings", null, values)
    }

    fun getRecentCravings(sinceMs: Long, limit: Int = 100): List<CravingEntry> {
        val result = mutableListOf<CravingEntry>()
        readableDatabase.rawQuery(
            "SELECT id, timestamp_ms, category, intensity, trigger_note, resisted FROM cravings WHERE timestamp_ms >= ? ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(sinceMs.toString(), limit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val category = runCatching {
                    CravingCategory.valueOf(cursor.getString(2))
                }.getOrDefault(CravingCategory.PORN)
                result += CravingEntry(
                    id = cursor.getLong(0),
                    timestampMs = cursor.getLong(1),
                    category = category,
                    intensity = cursor.getInt(3),
                    triggerNote = cursor.getString(4),
                    resisted = cursor.getInt(5) == 1
                )
            }
        }
        return result
    }

    fun insertMeal(meal: MealCheckIn): Long {
        val values = ContentValues().apply {
            put("timestamp_ms", meal.timestampMs)
            put("description", meal.description)
            put("balanced_meal", if (meal.balancedMeal) 1 else 0)
        }
        return writableDatabase.insert("meals", null, values)
    }

    fun getRecentMeals(sinceMs: Long, limit: Int = 50): List<MealCheckIn> {
        val result = mutableListOf<MealCheckIn>()
        readableDatabase.rawQuery(
            "SELECT id, timestamp_ms, description, balanced_meal FROM meals WHERE timestamp_ms >= ? ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(sinceMs.toString(), limit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += MealCheckIn(
                    id = cursor.getLong(0),
                    timestampMs = cursor.getLong(1),
                    description = cursor.getString(2),
                    balancedMeal = cursor.getInt(3) == 1
                )
            }
        }
        return result
    }

    fun getLastBalancedMealMs(): Long? {
        readableDatabase.rawQuery(
            "SELECT timestamp_ms FROM meals WHERE balanced_meal = 1 ORDER BY timestamp_ms DESC LIMIT 1",
            emptyArray()
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    fun insertWatchSignal(signal: WatchSignal): Long {
        val values = ContentValues().apply {
            put("timestamp_ms", signal.timestampMs)
            put("heart_rate_bpm", signal.heartRateBpm)
            val hrv = signal.hrvRmssdMs
            if (hrv != null) put("hrv_rmssd_ms", hrv) else putNull("hrv_rmssd_ms")
            val skinTemp = signal.skinTempCelsius
            if (skinTemp != null) put("skin_temp_c", skinTemp) else putNull("skin_temp_c")
            put("is_moving", if (signal.isMovingOrExercising) 1 else 0)
        }
        return writableDatabase.insert("watch_signals", null, values)
    }

    fun getLatestWatchSignal(): WatchSignal? {
        readableDatabase.rawQuery(
            "SELECT timestamp_ms, heart_rate_bpm, hrv_rmssd_ms, skin_temp_c, is_moving FROM watch_signals ORDER BY timestamp_ms DESC LIMIT 1",
            emptyArray()
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return WatchSignal(
                timestampMs = cursor.getLong(0),
                heartRateBpm = cursor.getDouble(1),
                hrvRmssdMs = if (cursor.isNull(2)) null else cursor.getDouble(2),
                skinTempCelsius = if (cursor.isNull(3)) null else cursor.getDouble(3),
                isMovingOrExercising = cursor.getInt(4) == 1
            )
        }
    }

    fun insertWorkoutIfNew(workout: WatchWorkoutRecord): Long {
        val values = ContentValues().apply {
            put("workout_type", workout.workoutType)
            put("start_ms", workout.startMs)
            put("end_ms", workout.endMs)
            put("duration_sec", workout.durationSec)
            put("calories", workout.calories)
            put("distance_meters", workout.distanceMeters)
            val avgHr = workout.avgHrBpm
            if (avgHr != null) put("avg_hr_bpm", avgHr) else putNull("avg_hr_bpm")
            put("steps", workout.steps)
            put("reps", workout.reps)
            put("used_gps", if (workout.usedGps) 1 else 0)
        }
        return writableDatabase.insertWithOnConflict("workouts", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun getRecentWorkouts(sinceMs: Long, limit: Int = 30): List<WatchWorkoutRecord> {
        val result = mutableListOf<WatchWorkoutRecord>()
        readableDatabase.rawQuery(
            "SELECT id, workout_type, start_ms, end_ms, duration_sec, calories, distance_meters, avg_hr_bpm, steps, reps, used_gps FROM workouts WHERE start_ms >= ? ORDER BY start_ms DESC LIMIT ?",
            arrayOf(sinceMs.toString(), limit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += WatchWorkoutRecord(
                    id = cursor.getLong(0),
                    workoutType = cursor.getString(1),
                    startMs = cursor.getLong(2),
                    endMs = cursor.getLong(3),
                    durationSec = cursor.getLong(4),
                    calories = cursor.getDouble(5),
                    distanceMeters = cursor.getDouble(6),
                    avgHrBpm = if (cursor.isNull(7)) null else cursor.getDouble(7),
                    steps = cursor.getLong(8),
                    reps = cursor.getInt(9),
                    usedGps = cursor.getInt(10) != 0
                )
            }
        }
        return result
    }

    fun insertWater(amountMl: Int, timestampMs: Long = System.currentTimeMillis()): Long {
        val values = ContentValues().apply {
            put("timestamp_ms", timestampMs)
            put("amount_ml", amountMl)
        }
        return writableDatabase.insert("water_logs", null, values)
    }

    fun getWaterTotalSince(sinceMs: Long): Int {
        readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(amount_ml), 0) FROM water_logs WHERE timestamp_ms >= ?",
            arrayOf(sinceMs.toString())
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun insertWeight(entry: BodyWeightEntry): Long {
        val values = ContentValues().apply {
            put("timestamp_ms", entry.timestampMs)
            put("weight_kg", entry.weightKg)
            val bf = entry.bodyFatPct
            if (bf != null) put("body_fat_pct", bf) else putNull("body_fat_pct")
            put("note", entry.note)
        }
        return writableDatabase.insert("weight_logs", null, values)
    }

    fun getRecentWeights(limit: Int = 20): List<BodyWeightEntry> {
        val result = mutableListOf<BodyWeightEntry>()
        readableDatabase.rawQuery(
            "SELECT id, timestamp_ms, weight_kg, body_fat_pct, note FROM weight_logs ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += BodyWeightEntry(
                    id = cursor.getLong(0),
                    timestampMs = cursor.getLong(1),
                    weightKg = cursor.getDouble(2),
                    bodyFatPct = if (cursor.isNull(3)) null else cursor.getDouble(3),
                    note = cursor.getString(4)
                )
            }
        }
        return result
    }

    companion object {
        private const val DB_NAME = "steadfast.db"
        private const val DB_VERSION = 3
    }
}
