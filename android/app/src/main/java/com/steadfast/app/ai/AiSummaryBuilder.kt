package com.steadfast.app.ai

import com.steadfast.core.CravingCategory
import com.steadfast.core.CravingEntry
import com.steadfast.core.HealthSnapshot
import com.steadfast.core.MealCheckIn
import com.steadfast.core.RiskAssessment
import com.steadfast.core.StreakInfo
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
        health: HealthSnapshot?,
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

        val sleepStr = health?.sleepMinutes?.let { "${it / 60}h ${it % 60}m" } ?: "unavailable"
        val avgSleepStr = avgSleep7dMin?.let { "${it / 60}h ${it % 60}m" } ?: "unavailable"
        val balancedMeals24h = meals24h.count { it.balancedMeal }

        return """
You are a practical, encouraging fitness and habit coach inside the Steadfast app.
The user is breaking porn and added-sugar/junk-food habits while eating steady, balanced meals (not extreme restriction). Notice that days 7-14 of a streak are typically their hardest craving wave.

Current snapshot (aggregated, anonymized):
- Streaks: ${streak.pornFreeDays} days porn-free, ${streak.sugarFreeDays} days added-sugar-free
- Current risk score: ${risk.score}/100 (${risk.tier}) — factors: ${risk.factors.joinToString("; ").ifEmpty { "none" }}
- Last night sleep: $sleepStr (7-day avg: $avgSleepStr)
- Today steps: ${health?.steps ?: 0}, resting HR: ${health?.restingHeartRateBpm?.toInt() ?: "?"} bpm, workout HR avg: ${health?.workoutHeartRateAvgBpm?.toInt() ?: "?"} bpm
- Last 7 days cravings: total=${cravings7d.size} (porn=$pornCount, sugar=$sugarCount, delivery=$foodCount), resisted=$resistedCount/${cravings7d.size}, peak hours: $peakHours
- Balanced meals logged in last 24h: $balancedMeals24h

Give 3 concise, concrete suggestions for today covering:
1. Sleep / energy / workout recovery based on their numbers.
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
        health: HealthSnapshot?,
        cravings7d: List<CravingEntry>,
        meals24h: List<MealCheckIn>
    ): String {
        val sb = StringBuilder()
        sb.appendLine("Help me spot patterns in my fitness, sleep, and craving triggers this week.")
        sb.appendLine("Streaks: ${streak.pornFreeDays}d porn-free, ${streak.sugarFreeDays}d sugar-free. Current risk: ${risk.score}/100 (${risk.tier}).")
        sb.appendLine()

        if (options.includeHealthSummary) {
            sb.appendLine("[Fitness & Sleep]")
            sb.appendLine("- Sleep last night: ${health?.sleepMinutes?.let { "${it / 60}h ${it % 60}m" } ?: "N/A"}")
            sb.appendLine("- Steps today: ${health?.steps ?: 0}")
            sb.appendLine("- Resting HR: ${health?.restingHeartRateBpm?.toInt() ?: "N/A"} bpm | Workout HR avg: ${health?.workoutHeartRateAvgBpm?.toInt() ?: "N/A"} bpm")
            sb.appendLine("- HRV (RMSSD): ${health?.hrvRmssdMs?.toInt() ?: "Not synced"}")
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

        sb.appendLine("What patterns connect my sleep, workouts, meals, and craving spikes, and what should I adjust tomorrow?")
        return sb.toString()
    }
}
