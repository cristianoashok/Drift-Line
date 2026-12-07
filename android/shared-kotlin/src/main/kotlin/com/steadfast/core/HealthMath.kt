package com.steadfast.core

data class HeartRateSamplePoint(
    val timestampMs: Long,
    val bpm: Double
)

/**
 * Pure interval, heart-rate zone, and Readiness/Energy math shared across modules & unit tests.
 */
object HealthMath {

    fun mergedDurationMs(intervals: List<Pair<Long, Long>>): Long {
        val valid = intervals
            .filter { it.second > it.first }
            .sortedBy { it.first }
        if (valid.isEmpty()) return 0L

        var total = 0L
        var curStart = valid[0].first
        var curEnd = valid[0].second

        for (i in 1 until valid.size) {
            val (s, e) = valid[i]
            if (s <= curEnd) {
                if (e > curEnd) curEnd = e
            } else {
                total += (curEnd - curStart)
                curStart = s
                curEnd = e
            }
        }
        total += (curEnd - curStart)
        return total
    }

    fun netSleepMinutes(
        sleepIntervals: List<Pair<Long, Long>>,
        awakeIntervals: List<Pair<Long, Long>>
    ): Int? {
        val sleepMs = mergedDurationMs(sleepIntervals)
        if (sleepMs <= 0L) return null
        val awakeMs = mergedDurationMs(awakeIntervals).coerceAtMost(sleepMs)
        return ((sleepMs - awakeMs) / 60_000L).toInt()
    }

    fun splitHeartRateSamples(
        samples: List<HeartRateSamplePoint>,
        exerciseWindows: List<Pair<Long, Long>>
    ): Pair<List<Double>, List<Double>> {
        val resting = mutableListOf<Double>()
        val workout = mutableListOf<Double>()
        for (sample in samples) {
            val inExercise = exerciseWindows.any { (start, end) ->
                sample.timestampMs in start..end
            }
            if (inExercise) workout += sample.bpm else resting += sample.bpm
        }
        return resting to workout
    }

    fun classifyHrZone(bpm: Double, ageYears: Int = 30): HrZone {
        val maxHr = (220 - ageYears.coerceIn(15, 90)).toDouble()
        val pct = bpm / maxHr
        return when {
            pct >= 0.85 -> HrZone.PEAK
            pct >= 0.70 -> HrZone.CARDIO
            pct >= 0.55 -> HrZone.FAT_BURN
            pct >= 0.45 -> HrZone.WARM_UP
            else -> HrZone.REST
        }
    }

    /**
     * Fuses accelerometer linear deviation (m/s^2 from 9.81) and gyroscope angular speed (rad/s)
     * to distinguish active movement from stationary wrist resting.
     */
    fun isWristActivelyMoving(accelDeviationFromG: Double, gyroMagRadPerSec: Double): Boolean {
        return accelDeviationFromG > 1.1 || gyroMagRadPerSec > 0.85
    }

    /**
     * Computes RMSSD (ms) from filtered inter-beat intervals (300..2000 ms).
     * Requires at least 5 valid intervals for a stable short-window HRV estimate.
     */
    fun computeRmssdMs(ibiMillis: List<Int>): Double? {
        val valid = ibiMillis.filter { it in 300..2000 }
        if (valid.size < 5) return null
        var sumSq = 0.0
        for (i in 1 until valid.size) {
            val diff = (valid[i] - valid[i - 1]).toDouble()
            sumSq += diff * diff
        }
        val rmssd = kotlin.math.sqrt(sumSq / (valid.size - 1))
        return rmssd.coerceIn(5.0, 200.0)
    }

    /**
     * Estimates climb floors from positive barometric altitude gain (~3.0m per floor)
     * while ignoring tiny sensor jitter (< 0.4m) and negative descent.
     */
    fun deltaClimbMeters(prevAltMeters: Double, currAltMeters: Double, isMoving: Boolean): Double {
        if (!isMoving) return 0.0
        val diff = currAltMeters - prevAltMeters
        return if (diff in 0.4..8.0) diff else 0.0
    }

    /**
     * Daily Readiness / Energy Score (0..100) combining Sleep, Resting HR, Activity,
     * Hydration, and Sugar-free Streak.
     */
    fun computeReadinessScore(
        sleepMinutes: Int?,
        restingHrBpm: Double?,
        stepsToday: Long,
        activeMinutes: Int,
        waterMlToday: Int,
        waterGoalMl: Int = 2500,
        sugarFreeDays: Int
    ): ReadinessScore {
        var points = 0
        val highlights = mutableListOf<String>()

        // 1. Sleep (up to 35 pts)
        when {
            sleepMinutes == null -> {
                points += 20
                highlights += "Sleep: awaiting overnight watch sync"
            }
            sleepMinutes >= 420 -> {
                points += 35
                highlights += "Sleep: ${sleepMinutes / 60}h ${sleepMinutes % 60}m (optimal)"
            }
            sleepMinutes >= 360 -> {
                points += 24
                highlights += "Sleep: ${sleepMinutes / 60}h ${sleepMinutes % 60}m (fair)"
            }
            else -> {
                points += 12
                highlights += "Sleep: ${sleepMinutes / 60}h ${sleepMinutes % 60}m (low)"
            }
        }

        // 2. Resting HR recovery (up to 20 pts)
        when {
            restingHrBpm == null -> points += 12
            restingHrBpm <= 65.0 -> {
                points += 20
                highlights += "Resting HR: ${restingHrBpm.toInt()} bpm (well recovered)"
            }
            restingHrBpm <= 78.0 -> {
                points += 15
                highlights += "Resting HR: ${restingHrBpm.toInt()} bpm (steady)"
            }
            else -> {
                points += 8
                highlights += "Resting HR: ${restingHrBpm.toInt()} bpm (elevated)"
            }
        }

        // 3. Movement & Active Minutes (up to 25 pts)
        val stepPts = ((stepsToday.coerceAtMost(8000L) / 8000.0) * 15.0).toInt()
        val activePts = ((activeMinutes.coerceAtMost(30) / 30.0) * 10.0).toInt()
        points += stepPts + activePts
        if (stepsToday >= 6000 || activeMinutes >= 20) {
            highlights += "Movement: $stepsToday steps, ${activeMinutes}m active"
        }

        // 4. Hydration (up to 10 pts)
        val hydroPts = ((waterMlToday.coerceAtMost(waterGoalMl).toDouble() / waterGoalMl.coerceAtLeast(1)) * 10.0).toInt()
        points += hydroPts
        if (waterMlToday >= waterGoalMl) {
            highlights += "Hydration goal reached (${waterMlToday} ml)"
        }

        // 5. Sugar-free momentum (up to 10 pts)
        val streakPts = (sugarFreeDays.coerceAtMost(10))
        points += streakPts

        val score = points.coerceIn(0, 100)
        val label = when {
            score >= 80 -> "Peak"
            score >= 60 -> "Good"
            score >= 40 -> "Moderate"
            else -> "Recover"
        }
        return ReadinessScore(score = score, label = label, highlights = highlights)
    }
}
