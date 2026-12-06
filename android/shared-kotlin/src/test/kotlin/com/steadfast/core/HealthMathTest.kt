package com.steadfast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthMathTest {

    @Test
    fun mergedDurationDeduplicatesOverlappingSleepSessions() {
        val sleep = listOf(
            0L to 6 * 3600_000L,
            1 * 3600_000L to 7 * 3600_000L
        )
        val awake = listOf(
            3 * 3600_000L to 3 * 3600_000L + 30 * 60_000L
        )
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

    @Test
    fun classifiesHrZonesAndReadinessScore() {
        // Max HR for age 30 = 190
        assertEquals(HrZone.REST, HealthMath.classifyHrZone(65.0, ageYears = 30))
        assertEquals(HrZone.FAT_BURN, HealthMath.classifyHrZone(115.0, ageYears = 30))
        assertEquals(HrZone.CARDIO, HealthMath.classifyHrZone(145.0, ageYears = 30))
        assertEquals(HrZone.PEAK, HealthMath.classifyHrZone(170.0, ageYears = 30))

        val readiness = HealthMath.computeReadinessScore(
            sleepMinutes = 450,
            restingHrBpm = 60.0,
            stepsToday = 8000L,
            activeMinutes = 30,
            waterMlToday = 2500,
            sugarFreeDays = 10
        )
        assertEquals(100, readiness.score)
        assertEquals("Peak", readiness.label)
        assertTrue(readiness.highlights.isNotEmpty())
    }
}
