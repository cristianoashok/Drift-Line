package com.steadfast.app.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.steadfast.core.ExerciseSessionSummary
import com.steadfast.core.HealthSnapshot
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class HealthLoadResult(
    val sdkStatus: Int,
    val hasPermissions: Boolean,
    val todaySnapshot: HealthSnapshot?,
    val baselineRestingHr: Double?,
    val baselineHrvMs: Double?,
    val avgSleepMinutes7d: Int?,
    val statusNote: String
)

class HealthConnectRepository(private val context: Context) {

    val requiredPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class)
    )

    fun getSdkStatus(): Int = HealthConnectClient.getSdkStatus(context)

    suspend fun loadRecentHealth(): HealthLoadResult {
        val sdkStatus = getSdkStatus()
        if (sdkStatus != HealthConnectClient.SDK_AVAILABLE) {
            return HealthLoadResult(
                sdkStatus = sdkStatus,
                hasPermissions = false,
                todaySnapshot = null,
                baselineRestingHr = null,
                baselineHrvMs = null,
                avgSleepMinutes7d = null,
                statusNote = "Health Connect is not available on this device (status=$sdkStatus)."
            )
        }

        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        val coreGranted = granted.contains(HealthPermission.getReadPermission(SleepSessionRecord::class)) ||
            granted.contains(HealthPermission.getReadPermission(StepsRecord::class)) ||
            granted.contains(HealthPermission.getReadPermission(HeartRateRecord::class))

        if (!coreGranted) {
            return HealthLoadResult(
                sdkStatus = sdkStatus,
                hasPermissions = false,
                todaySnapshot = null,
                baselineRestingHr = null,
                baselineHrvMs = null,
                avgSleepMinutes7d = null,
                statusNote = "Grant Health Connect permissions to read sleep, workouts, steps, and heart rate."
            )
        }

        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val startOfToday = LocalDate.now(zone).atStartOfDay(zone).toInstant()
        val sleepLookbackStart = startOfToday.minus(Duration.ofHours(16))
        val sevenDaysAgo = now.minus(Duration.ofDays(7))

        // 1. Sleep (last night + 7-day average)
        val sleepLastNightMin = readSleepMinutes(client, sleepLookbackStart, now)
        val sleep7dMin = readSleepMinutes(client, sevenDaysAgo, now)?.let { it / 7 }

        // 2. Steps today
        val stepsToday = readStepsTotal(client, startOfToday, now)

        // 3. Exercise sessions (7 days) — used to split workout HR vs normal/resting HR automatically
        val exercises7d = readExercises(client, sevenDaysAgo, now)
        val exercisesToday = exercises7d.filter { it.endTime.isAfter(startOfToday) }

        // 4. Heart rate (7 days) split into resting vs workout using exercise windows
        val hrRecords7d = readHeartRateRecords(client, sevenDaysAgo, now)
        val allSamples7d = hrRecords7d.flatMap { it.samples }
        val todaySamples = allSamples7d.filter { !it.time.isBefore(startOfToday) }

        val restingSamplesToday = todaySamples.filter { s ->
            exercisesToday.none { ex -> !s.time.isBefore(ex.startTime) && !s.time.isAfter(ex.endTime) }
        }
        val workoutSamplesToday = todaySamples.filter { s ->
            exercisesToday.any { ex -> !s.time.isBefore(ex.startTime) && !s.time.isAfter(ex.endTime) }
        }

        val restingSamples7d = allSamples7d.filter { s ->
            exercises7d.none { ex -> !s.time.isBefore(ex.startTime) && !s.time.isAfter(ex.endTime) }
        }

        val todayRestingHr = restingSamplesToday.map { it.beatsPerMinute.toDouble() }.averageOrNull()
        val todayWorkoutHr = workoutSamplesToday.map { it.beatsPerMinute.toDouble() }.averageOrNull()
        val baselineRestingHr = restingSamples7d.map { it.beatsPerMinute.toDouble() }.averageOrNull()

        // 5. HRV (gracefully optional, as Samsung Health sync to Health Connect varies by version)
        val hrv7d = readHrvRecords(client, sevenDaysAgo, now)
        val hrvToday = hrv7d.filter { !it.time.isBefore(startOfToday) }
            .map { it.heartRateVariabilityMillis }
            .averageOrNull()
        val baselineHrv = hrv7d.map { it.heartRateVariabilityMillis }.averageOrNull()

        val exerciseSummaries = exercisesToday.map { ex ->
            val avgHr = todaySamples
                .filter { s -> !s.time.isBefore(ex.startTime) && !s.time.isAfter(ex.endTime) }
                .map { it.beatsPerMinute.toDouble() }
                .averageOrNull()
            ExerciseSessionSummary(
                startMs = ex.startTime.toEpochMilli(),
                endMs = ex.endTime.toEpochMilli(),
                title = ex.title ?: "Workout (${ex.exerciseType})",
                avgHeartRateBpm = avgHr
            )
        }

        val snapshot = HealthSnapshot(
            dateIso = LocalDate.now(zone).toString(),
            sleepMinutes = sleepLastNightMin,
            steps = stepsToday,
            restingHeartRateBpm = todayRestingHr,
            workoutHeartRateAvgBpm = todayWorkoutHr,
            hrvRmssdMs = hrvToday,
            exercises = exerciseSummaries,
            hrvSupported = hrv7d.isNotEmpty()
        )

        val hrvNote = if (hrv7d.isEmpty()) {
            "HRV not yet synced from Samsung Health (using HR + Sleep + Streak)."
        } else {
            "HRV synced (${hrv7d.size} samples in 7d)."
        }

        return HealthLoadResult(
            sdkStatus = sdkStatus,
            hasPermissions = true,
            todaySnapshot = snapshot,
            baselineRestingHr = baselineRestingHr,
            baselineHrvMs = baselineHrv,
            avgSleepMinutes7d = sleep7dMin,
            statusNote = hrvNote
        )
    }

    private suspend fun readSleepMinutes(
        client: HealthConnectClient,
        start: Instant,
        end: Instant
    ): Int? {
        return runCatching {
            val resp = client.readRecords(
                ReadRecordsRequest(
                    recordType = SleepSessionRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, end)
                )
            )
            if (resp.records.isEmpty()) null
            else resp.records.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }.toInt()
        }.getOrNull()
    }

    private suspend fun readStepsTotal(
        client: HealthConnectClient,
        start: Instant,
        end: Instant
    ): Long {
        return runCatching {
            val resp = client.readRecords(
                ReadRecordsRequest(
                    recordType = StepsRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, end)
                )
            )
            resp.records.sumOf { it.count }
        }.getOrDefault(0L)
    }

    private suspend fun readExercises(
        client: HealthConnectClient,
        start: Instant,
        end: Instant
    ): List<ExerciseSessionRecord> {
        return runCatching {
            client.readRecords(
                ReadRecordsRequest(
                    recordType = ExerciseSessionRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, end)
                )
            ).records
        }.getOrDefault(emptyList())
    }

    private suspend fun readHeartRateRecords(
        client: HealthConnectClient,
        start: Instant,
        end: Instant
    ): List<HeartRateRecord> {
        return runCatching {
            client.readRecords(
                ReadRecordsRequest(
                    recordType = HeartRateRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, end)
                )
            ).records
        }.getOrDefault(emptyList())
    }

    private suspend fun readHrvRecords(
        client: HealthConnectClient,
        start: Instant,
        end: Instant
    ): List<HeartRateVariabilityRmssdRecord> {
        return runCatching {
            client.readRecords(
                ReadRecordsRequest(
                    recordType = HeartRateVariabilityRmssdRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, end)
                )
            ).records
        }.getOrDefault(emptyList())
    }

    private fun List<Double>.averageOrNull(): Double? =
        if (isEmpty()) null else sum() / size
}
