package com.steadfast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskEngineTest {

    private val engine = RiskEngine()

    @Test
    fun week2DangerZonePlusShortSleepAndLateNightTriggersHighRisk() {
        val now = 1_700_000_000_000L
        val assessment = engine.evaluate(
            nowMs = now,
            localHour24 = 23,
            streak = StreakInfo(pornFreeDays = 10, sugarFreeDays = 10),
            health = HealthSnapshot(
                dateIso = "2026-12-06",
                sleepMinutes = 320,
                steps = 4000,
                restingHeartRateBpm = 62.0,
                workoutHeartRateAvgBpm = null,
                hrvRmssdMs = 45.0
            ),
            baselineRestingHr = 62.0,
            baselineHrvMs = 50.0,
            latestWatchSignal = WatchSignal(
                timestampMs = now - 60_000L,
                heartRateBpm = 78.0,
                hrvRmssdMs = 34.0,
                skinTempCelsius = 34.1,
                isMovingOrExercising = false
            ),
            recentCravings = emptyList(),
            lastBalancedMealMs = now - 2 * 3600_000L
        )

        assertTrue(assessment.score >= 75)
        assertEquals(RiskTier.CRITICAL, assessment.tier)
        assertTrue(assessment.shouldPauseDeliveryApps)
        assertTrue(assessment.shouldPromptUrgeSurfing)
    }

    @Test
    fun activeExerciseHrSpikeDoesNotTriggerSedentaryStressFactor() {
        val now = 1_700_000_000_000L
        val assessment = engine.evaluate(
            nowMs = now,
            localHour24 = 15,
            streak = StreakInfo(pornFreeDays = 3, sugarFreeDays = 3),
            health = HealthSnapshot(
                dateIso = "2026-12-06",
                sleepMinutes = 460,
                steps = 9000,
                restingHeartRateBpm = 60.0,
                workoutHeartRateAvgBpm = 148.0,
                hrvRmssdMs = 55.0
            ),
            baselineRestingHr = 60.0,
            baselineHrvMs = 55.0,
            latestWatchSignal = WatchSignal(
                timestampMs = now - 30_000L,
                heartRateBpm = 152.0,
                hrvRmssdMs = 20.0,
                skinTempCelsius = 35.5,
                isMovingOrExercising = true
            ),
            recentCravings = emptyList(),
            lastBalancedMealMs = now - 3600_000L
        )

        assertEquals(0, assessment.score)
        assertEquals(RiskTier.LOW, assessment.tier)
        assertFalse(assessment.shouldPauseDeliveryApps)
    }
}
