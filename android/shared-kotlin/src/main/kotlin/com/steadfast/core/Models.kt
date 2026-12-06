package com.steadfast.core

enum class CravingCategory(val label: String) {
    PORN("Porn urge"),
    SUGAR("Sugar urge"),
    FOOD_DELIVERY("Food / Delivery urge")
}

enum class RiskTier(val minScore: Int) {
    LOW(0),
    ELEVATED(25),
    HIGH(50),
    CRITICAL(75)
}

data class CravingEntry(
    val id: Long = 0L,
    val timestampMs: Long,
    val category: CravingCategory,
    val intensity: Int, // 1..5
    val triggerNote: String,
    val resisted: Boolean
)

data class MealCheckIn(
    val id: Long = 0L,
    val timestampMs: Long,
    val description: String,
    val balancedMeal: Boolean
)

data class ExerciseSessionSummary(
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val avgHeartRateBpm: Double?
)

data class HealthSnapshot(
    val dateIso: String,
    val sleepMinutes: Int?,
    val steps: Long,
    val restingHeartRateBpm: Double?,
    val workoutHeartRateAvgBpm: Double?,
    val hrvRmssdMs: Double?,
    val exercises: List<ExerciseSessionSummary> = emptyList(),
    val hrvSupported: Boolean = false,
    val latestHeartRateBpm: Double? = null,
    val latestHeartRateTimeMs: Long? = null
)

data class WatchSignal(
    val timestampMs: Long,
    val heartRateBpm: Double,
    val hrvRmssdMs: Double?,
    val skinTempCelsius: Double?,
    val isMovingOrExercising: Boolean
)

data class WatchDailyStats(
    val dateIso: String,
    val timestampMs: Long,
    val stepsDaily: Long,
    val caloriesDaily: Double,
    val distanceMetersDaily: Double,
    val sleepMinutesEstimated: Int?,
    val activityState: String,
    val avgHrBpm: Double? = null,
    val restingHrBpm: Double? = null,
    val minHrBpm: Double? = null,
    val maxHrBpm: Double? = null
)

data class StreakInfo(
    val pornFreeDays: Int,
    val sugarFreeDays: Int
)

data class RiskAssessment(
    val score: Int,
    val tier: RiskTier,
    val factors: List<String>,
    val shouldPauseDeliveryApps: Boolean,
    val shouldForceYoutubeRestricted: Boolean,
    val shouldPromptUrgeSurfing: Boolean
)
