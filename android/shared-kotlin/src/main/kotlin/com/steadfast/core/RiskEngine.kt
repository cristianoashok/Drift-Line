package com.steadfast.core

/**
 * Combines Health Connect sleep/activity data, streak day (flagging days 7-14),
 * meal steadiness, time of day, and live Galaxy Watch 7 sedentary signals
 * into a unified risk score (0..100).
 */
class RiskEngine {

    fun evaluate(
        nowMs: Long,
        localHour24: Int,
        streak: StreakInfo,
        health: HealthSnapshot?,
        baselineRestingHr: Double?,
        baselineHrvMs: Double?,
        latestWatchSignal: WatchSignal?,
        recentCravings: List<CravingEntry>,
        lastBalancedMealMs: Long?
    ): RiskAssessment {
        var score = 0
        val factors = mutableListOf<String>()

        // 1. Sleep deficit (Health Connect)
        val sleepMin = health?.sleepMinutes
        if (sleepMin != null) {
            when {
                sleepMin < 360 -> {
                    score += 25
                    factors += "Short sleep (${sleepMin / 60}h ${sleepMin % 60}m < 6h)"
                }
                sleepMin < 420 -> {
                    score += 12
                    factors += "Mild sleep deficit (${sleepMin / 60}h ${sleepMin % 60}m)"
                }
            }
        }

        // 2. Streak danger zone (week 2: days 7..14)
        val maxStreak = maxOf(streak.pornFreeDays, streak.sugarFreeDays)
        when {
            maxStreak in 7..14 -> {
                score += 20
                factors += "Week-2 danger zone (day $maxStreak)"
            }
            maxStreak in 15..21 -> {
                score += 10
                factors += "Post-week-2 caution window (day $maxStreak)"
            }
        }

        // 3. Late-night window (22:00..02:00)
        if (localHour24 >= 22 || localHour24 < 2) {
            score += 15
            factors += "Late-night high-risk hours (${"%02d".format(localHour24)}:00)"
        }

        // 4. Sedentary physiological spike from Galaxy Watch 7 (ignored during workouts/movement)
        if (latestWatchSignal != null &&
            (nowMs - latestWatchSignal.timestampMs) <= 20 * 60_000L &&
            !latestWatchSignal.isMovingOrExercising
        ) {
            val hrElevated = baselineRestingHr != null &&
                baselineRestingHr > 0.0 &&
                latestWatchSignal.heartRateBpm >= baselineRestingHr * 1.15
            val hrvDepressed = baselineHrvMs != null &&
                baselineHrvMs > 0.0 &&
                latestWatchSignal.hrvRmssdMs != null &&
                latestWatchSignal.hrvRmssdMs <= baselineHrvMs * 0.80

            if (hrElevated && (hrvDepressed || baselineHrvMs == null)) {
                score += 25
                factors += "Sedentary HR spike (${latestWatchSignal.heartRateBpm.toInt()} bpm)"
            }
        }

        // 5. Recent craving logged within 3 hours
        val threeHoursAgo = nowMs - 3 * 3600_000L
        val recentCount = recentCravings.count { it.timestampMs in threeHoursAgo..nowMs }
        if (recentCount > 0) {
            score += 15
            factors += "$recentCount craving(s) logged in last 3h"
        }

        // 6. Meal steadiness check during waking hours (08:00..21:00) for sugar-craving prevention
        if (localHour24 in 8..21 && lastBalancedMealMs != null) {
            val minutesSinceMeal = (nowMs - lastBalancedMealMs) / 60_000L
            if (minutesSinceMeal > 330L) {
                score += 10
                factors += "Over 5.5h since last balanced meal (sugar-craving risk)"
            }
        }

        val clamped = score.coerceIn(0, 100)
        val tier = when {
            clamped >= RiskTier.CRITICAL.minScore -> RiskTier.CRITICAL
            clamped >= RiskTier.HIGH.minScore -> RiskTier.HIGH
            clamped >= RiskTier.ELEVATED.minScore -> RiskTier.ELEVATED
            else -> RiskTier.LOW
        }

        return RiskAssessment(
            score = clamped,
            tier = tier,
            factors = factors,
            shouldPauseDeliveryApps = tier == RiskTier.HIGH || tier == RiskTier.CRITICAL,
            shouldForceYoutubeRestricted = tier != RiskTier.LOW,
            shouldPromptUrgeSurfing = tier == RiskTier.HIGH || tier == RiskTier.CRITICAL
        )
    }
}
