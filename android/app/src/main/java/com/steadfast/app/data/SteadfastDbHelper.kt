package com.steadfast.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.steadfast.core.CravingCategory
import com.steadfast.core.CravingEntry
import com.steadfast.core.MealCheckIn
import com.steadfast.core.WatchSignal

class SteadfastDbHelper(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE cravings (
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
            CREATE TABLE meals (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                description TEXT NOT NULL,
                balanced_meal INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE watch_signals (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                heart_rate_bpm REAL NOT NULL,
                hrv_rmssd_ms REAL,
                skin_temp_c REAL,
                is_moving INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS cravings")
        db.execSQL("DROP TABLE IF EXISTS meals")
        db.execSQL("DROP TABLE IF EXISTS watch_signals")
        onCreate(db)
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

    companion object {
        private const val DB_NAME = "steadfast.db"
        private const val DB_VERSION = 1
    }
}
