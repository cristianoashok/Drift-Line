package com.steadfast.app.ai

import com.steadfast.core.BodyWeightEntry
import com.steadfast.core.CravingCategory
import com.steadfast.core.CravingEntry
import com.steadfast.core.HealthSnapshot
import com.steadfast.core.MealCheckIn
import com.steadfast.core.ReadinessScore
import com.steadfast.core.RiskAssessment
import com.steadfast.core.StreakInfo
import com.steadfast.core.WatchDailyStats
import com.steadfast.core.WatchWorkoutRecord
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class ShareExportOptions(
    val includeHealthSummary: Boolean = true,
    val includeCravingPatterns: Boolean = true,
    val includeMealSteadiness: Boolean = true,
    val includeRawTriggerNotes: Boolean = false
)

object AiSummaryBuilder {

    private val timeFmt = DateTimeFormatter.ofPattern("EEE HH:mm").withZone(ZoneId.systemDefault())

    /**
     * Builds a privacy-safe summary for Gemini API coaching (keeps raw sensitive logs local
     * unless the user explicitly enables raw notes in Share Export).
     */
    fun buildGeminiCoachingPrompt(
        streak: StreakInfo,
        risk: RiskAssessment,
        readiness: ReadinessScore,
        health: HealthSnapshot?,
        watchStats: WatchDailyStats?,
        workouts7d: List<WatchWorkoutRecord>,
        waterMlToday: Int,
        latestWeight: BodyWeightEntry?,
        avgSleep7dMin: Int?,
        cravings7d: List<CravingEntry>,
        meals24h: List<MealCheckIn>
    ): String {
        val pornCount = cravings7d.count { it.category == CravingCategory.PORN }
        val sugarCount = cravings7d.count { it.category == CravingCategory.SUGAR }
        val foodCount = cravings7d.count { it.category == CravingCategory.FOOD_DELIVERY }
        val resistedCount = cravings7d.count { it.resisted }

        val peakHours = cravings7d
            .map { Instant.ofEpochMilli(it.timestampMs).atZone(ZoneId.systemDefault()).hour }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(3)
            .joinToString(", ") { "${"%02d".format(it.key)}:00 (${it.value}x)" }
            .ifEmpty { "none logged yet" }

        val sleepMin = watchStats?.sleepMinutesEstimated ?: health?.sleepMinutes
        val sleepStr = sleepMin?.let { "${it / 60}h ${it % 60}m" } ?: "unavailable"
        val avgSleepStr = avgSleep7dMin?.let { "${it / 60}h ${it % 60}m" } ?: "unavailable"
        val steps = watchStats?.stepsDaily ?: health?.steps ?: 0L
        val restHr = watchStats?.restingHrBpm?.toInt() ?: health?.restingHeartRateBpm?.toInt()
        val activeMin = watchStats?.activeMinutes ?: 0
        val calories = watchStats?.caloriesDaily?.toInt() ?: 0
        val balancedMeals24h = meals24h.count { it.balancedMeal }
        val weightStr = latestWeight?.let { "%.1f kg".format(it.weightKg) } ?: "not logged"

        return """
You are a practical, encouraging fitness and habit coach inside the Steadfast app.
The user is breaking porn and added-sugar/junk-food habits while eating steady, balanced meals (not extreme restriction). Days 7-14 of a streak are typically their hardest craving wave.

Current snapshot (aggregated, anonymized):
- Streaks: ${streak.pornFreeDays} days porn-free, ${streak.sugarFreeDays} days added-sugar-free
- Readiness / Energy: ${readiness.score}/100 (${readiness.label}) | Craving Risk: ${risk.score}/100 (${risk.tier}) — factors: ${risk.factors.joinToString("; ").ifEmpty { "none" }}
- Last night sleep: $sleepStr (7-day avg: $avgSleepStr) | Light exposure today: daylight ${watchStats?.daylightMinutes ?: 0}m, late-night ${watchStats?.lateNightLightMinutes ?: 0}m
- Watch Core Today: $steps steps, $calories kcal, ${"%.1f".format(watchStats?.floorsDaily ?: 0.0)} floors, ${activeMin}m active, resting HR ${restHr ?: "?"} bpm (HR zones FatBurn/Cardio/Peak: ${watchStats?.zoneFatBurnMin ?: 0}/${watchStats?.zoneCardioMin ?: 0}/${watchStats?.zonePeakMin ?: 0} min)
- Watch BioActive: HRV=${watchStats?.hrvRmssdMs?.let { "${it.toInt()}ms" } ?: "?"} | SkinTemp=${watchStats?.skinTempCelsius?.let { "${"%.1f".format(it)}C" } ?: "?"} | SpO2=${watchStats?.spo2Percent?.let { "$it%" } ?: "?"} | BIA=${watchStats?.bodyFatPct?.let { "${"%.1f".format(it)}% BF, ${watchStats.skeletalMuscleMassKg?.let { m -> "${"%.1f".format(m)}kg muscle" } ?: ""}" } ?: "N/A"}
- Watch workouts (7d): ${workouts7d.size} sessions (${workouts7d.take(3).joinToString { w -> val r = if (w.reps > 0) " ${w.reps}reps" else ""; val g = if (w.usedGps) " GPS" else ""; "${w.workoutType} ${w.durationSec / 60}m$r$g" }.ifEmpty { "none" }})
- Hydration today: $waterMlToday ml | Latest weight: $weightStr | Balanced meals (24h): $balancedMeals24h
- Cravings (7d): total=${cravings7d.size} (porn=$pornCount, sugar=$sugarCount, delivery=$foodCount), resisted=$resistedCount/${cravings7d.size}, peak hours: $peakHours

Give 3 concise, concrete suggestions for today covering:
1. Sleep, hydration & workout recovery based on their Readiness & Watch numbers.
2. Eating steadiness to prevent afternoon/evening sugar crashes.
3. One tactical move for their highest-risk window tonight.
Keep it under 180 words, warm, non-judgmental, and actionable.
        """.trimIndent()
    }

    /**
     * Builds a user-controlled Share Sheet prompt for free ChatGPT / Claude / Gemini apps.
     */
    fun buildShareSheetPrompt(
        options: ShareExportOptions,
        streak: StreakInfo,
        risk: RiskAssessment,
        readiness: ReadinessScore,
        health: HealthSnapshot?,
        watchStats: WatchDailyStats?,
        workouts7d: List<WatchWorkoutRecord>,
        waterMlToday: Int,
        latestWeight: BodyWeightEntry?,
        cravings7d: List<CravingEntry>,
        meals24h: List<MealCheckIn>
    ): String {
        val sb = StringBuilder()
        sb.appendLine("Help me spot patterns in my fitness, sleep, hydration, and craving triggers this week.")
        sb.appendLine("Streaks: ${streak.pornFreeDays}d porn-free, ${streak.sugarFreeDays}d sugar-free. Readiness: ${readiness.score}/100 (${readiness.label}). Risk: ${risk.score}/100 (${risk.tier}).")
        sb.appendLine()

        if (options.includeHealthSummary) {
            val sleepMin = watchStats?.sleepMinutesEstimated ?: health?.sleepMinutes
            val steps = watchStats?.stepsDaily ?: health?.steps ?: 0L
            val restHr = watchStats?.restingHrBpm?.toInt() ?: health?.restingHeartRateBpm?.toInt()
            sb.appendLine("[Watch Core & Fitness]")
            sb.appendLine("- Sleep last night: ${sleepMin?.let { "${it / 60}h ${it % 60}m" } ?: "N/A"}")
            sb.appendLine("- Circadian light: Daylight=${watchStats?.daylightMinutes ?: 0}m, Late-night=${watchStats?.lateNightLightMinutes ?: 0}m${watchStats?.latestLux?.let { " (${it.toInt()} lx now)" } ?: ""}")
            sb.appendLine("- Steps today: $steps | Calories: ${watchStats?.caloriesDaily?.toInt() ?: 0} kcal | Floors: ${"%.1f".format(watchStats?.floorsDaily ?: 0.0)}${watchStats?.baroPressureHpa?.let { " (${"%.1f".format(it)} hPa)" } ?: ""}")
            sb.appendLine("- Active minutes: ${watchStats?.activeMinutes ?: 0}m (Zones FatBurn=${watchStats?.zoneFatBurnMin ?: 0}m, Cardio=${watchStats?.zoneCardioMin ?: 0}m, Peak=${watchStats?.zonePeakMin ?: 0}m)")
            sb.appendLine("- Resting HR: ${restHr ?: "N/A"} bpm | Watch Avg HR: ${watchStats?.avgHrBpm?.toInt() ?: "N/A"} bpm | HRV (RMSSD): ${watchStats?.hrvRmssdMs?.let { "${it.toInt()} ms" } ?: "N/A"}")
            sb.appendLine("- BioActive Sensors: SkinTemp=${watchStats?.skinTempCelsius?.let { "${"%.1f".format(it)}°C" } ?: "N/A"} | SpO2=${watchStats?.spo2Percent?.let { "$it%" } ?: "N/A"}")
            val biaBf = watchStats?.bodyFatPct
            if (biaBf != null) {
                sb.appendLine("- BIA Body Composition: BF=${"%.1f".format(biaBf)}% | Muscle=${watchStats.skeletalMuscleMassKg?.let { "${"%.1f".format(it)}kg" } ?: "N/A"} | Water=${watchStats.bodyWaterKg?.let { "${"%.1f".format(it)}kg" } ?: "N/A"} | BMR=${watchStats.bmrKcal ?: 0} kcal")
            }
            sb.appendLine("- Hydration today: $waterMlToday ml | Latest weight: ${latestWeight?.let { "%.1f kg".format(it.weightKg) } ?: "N/A"}")
            sb.appendLine("- Workouts (7d): ${workouts7d.size} (${workouts7d.take(3).joinToString { w -> val r = if (w.reps > 0) " ${w.reps}reps" else ""; val g = if (w.usedGps) " GPS" else ""; "${w.workoutType} ${w.durationSec / 60}m$r$g" }.ifEmpty { "none" }})")
            sb.appendLine()
        }

        if (options.includeMealSteadiness) {
            sb.appendLine("[Meal Steadiness (last 24h)]")
            if (meals24h.isEmpty()) {
                sb.appendLine("- No meals logged in the last 24h.")
            } else {
                meals24h.forEach { meal ->
                    sb.appendLine("- ${timeFmt.format(Instant.ofEpochMilli(meal.timestampMs))}: ${if (meal.balancedMeal) "Balanced" else "Snack/Other"} (${meal.description})")
                }
            }
            sb.appendLine()
        }

        if (options.includeCravingPatterns) {
            sb.appendLine("[Craving Summary (last 7 days)]")
            if (cravings7d.isEmpty()) {
                sb.appendLine("- No cravings logged in last 7 days.")
            } else {
                cravings7d.forEach { c ->
                    val notePart = if (options.includeRawTriggerNotes && c.triggerNote.isNotBlank()) {
                        " | note: ${c.triggerNote}"
                    } else ""
                    sb.appendLine("- ${timeFmt.format(Instant.ofEpochMilli(c.timestampMs))}: ${c.category.label}, intensity ${c.intensity}/5, resisted=${c.resisted}$notePart")
                }
            }
            sb.appendLine()
        }

        sb.appendLine("What patterns connect my sleep, workouts, hydration, meals, and craving spikes, and what should I adjust tomorrow?")
        return sb.toString()
    }
}
