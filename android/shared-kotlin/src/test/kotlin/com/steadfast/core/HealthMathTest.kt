package com.steadfast.core

import org.junit.Assert.assertEquals
import org.junit.Test

class HealthMathTest {

    @Test
    fun mergedDurationDeduplicatesOverlappingSleepSessions() {
        val sleep = listOf(
            0L to 6 * 3600_000L,           // 6h from source A
            1 * 3600_000L to 7 * 3600_000L // overlapping +1h from source B
        )
        val awake = listOf(
            3 * 3600_000L to 3 * 3600_000L + 30 * 60_000L // 30m awake
        )
        // Merged sleep = 7h (420m), minus 30m awake = 390m
        assertEquals(390, HealthMath.netSleepMinutes(sleep, awake))
    }

    @Test
    fun splitHeartRateSeparatesWorkoutFromResting() {
        val samples = listOf(
            HeartRateSamplePoint(1000L, 62.0),
            HeartRateSamplePoint(2000L, 145.0),
            HeartRateSamplePoint(3000L, 150.0),
            HeartRateSamplePoint(4000L, 68.0)
        )
        val (resting, workout) = HealthMath.splitHeartRateSamples(
            samples = samples,
            exerciseWindows = listOf(1500L to 3500L)
        )
        assertEquals(listOf(62.0, 68.0), resting)
        assertEquals(listOf(145.0, 150.0), workout)
    }
}
