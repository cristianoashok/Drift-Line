package com.steadfast.core

data class HeartRateSamplePoint(
    val timestampMs: Long,
    val bpm: Double
)

/**
 * Pure interval and heart-rate math shared across Health Connect repository & unit tests.
 */
object HealthMath {

    /**
     * Merges overlapping [startMs, endMs] intervals and returns total covered duration in milliseconds.
     */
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

    /**
     * Computes net sleep minutes from merged sleep intervals minus merged awake-stage intervals.
     */
    fun netSleepMinutes(
        sleepIntervals: List<Pair<Long, Long>>,
        awakeIntervals: List<Pair<Long, Long>>
    ): Int? {
        val sleepMs = mergedDurationMs(sleepIntervals)
        if (sleepMs <= 0L) return null
        val awakeMs = mergedDurationMs(awakeIntervals).coerceAtMost(sleepMs)
        return ((sleepMs - awakeMs) / 60_000L).toInt()
    }

    /**
     * Splits heart rate samples into (restingOrNormal, duringWorkout) based on exercise windows.
     */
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
}
