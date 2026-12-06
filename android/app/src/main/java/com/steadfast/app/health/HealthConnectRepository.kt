package com.steadfast.app.health

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.steadfast.app.logging.SteadfastLogger
import com.steadfast.core.ExerciseSessionSummary
import com.steadfast.core.HealthMath
import com.steadfast.core.HealthSnapshot
import com.steadfast.core.HeartRateSamplePoint
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class HealthLoadResult(
    val sdkStatus: Int,
    val needsProviderUpdate: Boolean,
    val hasPermissions: Boolean,
    val grantedCount: Int,
    val totalPermissions: Int,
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
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class)
    )

    fun getSdkStatus(): Int = HealthConnectClient.getSdkStatus(context)

    fun buildOpenHealthConnectIntent(): Intent {
        return Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
    }

    fun buildInstallHealthConnectIntent(): Intent {
        return Intent(
            Intent.ACTION_VIEW,
            Uri.parse("market://details?id=com.google.android.apps.healthdata")
        ).setPackage("com.android.vending")
    }

    suspend fun loadRecentHealth(): HealthLoadResult {
        val sdkStatus = getSdkStatus()
        if (sdkStatus != HealthConnectClient.SDK_AVAILABLE) {
            val updateNeeded = sdkStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED
            val note = if (updateNeeded) {
                "Health Connect needs to be installed or updated from Google Play."
            } else {
                "Health Connect is unavailable on this device (status=$sdkStatus)."
            }
            SteadfastLogger.w("HC", "SDK unavailable: status=$sdkStatus, updateNeeded=$updateNeeded")

            return HealthLoadResult(
                sdkStatus = sdkStatus,
                needsProviderUpdate = updateNeeded,
                hasPermissions = false,
                grantedCount = 0,
                totalPermissions = requiredPermissions.size,
                todaySnapshot = null,
                baselineRestingHr = null,
                baselineHrvMs = null,
                avgSleepMinutes7d = null,
                statusNote = note
            )
        }

        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        val grantedOurs = granted.intersect(requiredPermissions)

        if (grantedOurs.isEmpty()) {
            SteadfastLogger.w("HC", "No Health Connect permissions granted yet (0/${requiredPermissions.size})")

            return HealthLoadResult(
                sdkStatus = sdkStatus,
                needsProviderUpdate = false,
                hasPermissions = false,
                grantedCount = 0,
                totalPermissions = requiredPermissions.size,
                todaySnapshot = null,
                baselineRestingHr = null,
                baselineHrvMs = null,
                avgSleepMinutes7d = null,
                statusNote = "Tap 'Grant Health Connect Permissions', and make sure Samsung Health → Settings → Health Connect is enabled."
            )
        }

        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val startOfToday = today.atStartOfDay(zone).toInstant()
        val sleepLastNightWindowStart = startOfToday.minus(Duration.ofHours(6)) // 6 PM yesterday
        val sevenDaysAgo = now.minus(Duration.ofDays(7))

        // 1. Sleep (deduplicated overlapping sessions minus awake stages; 7-day average by wake-up day)
        val sleepRecords7d = readSleepRecords(client, sevenDaysAgo, now)
        val lastNightSessions = sleepRecords7d.filter {
            !it.endTime.isBefore(startOfToday) && !it.startTime.isBefore(sleepLastNightWindowStart)
        }
        val sleepLastNightMin = computeNetSleepMinutes(lastNightSessions)
        val sleep7dAvgMin = sleepRecords7d
            .groupBy { it.endTime.atZone(zone).toLocalDate() }
            .values
            .mapNotNull { dayRecords -> computeNetSleepMinutes(dayRecords) }
            .takeIf { it.isNotEmpty() }
            ?.average()
            ?.toInt()

        // 2. Steps today (aggregated to deduplicate Phone + Galaxy Watch sources) + log origins for diagnostics
        val stepsToday = readAggregatedSteps(client, startOfToday, now)
        logStepOrigins(client, startOfToday, now, stepsToday)

        // 3. Exercise sessions (7d & today) — splits workout HR vs resting HR
        val exercises7d = readExercises(client, sevenDaysAgo, now)
        val exercisesToday = exercises7d.filter { it.endTime.isAfter(startOfToday) }
        val exerciseWindows7d = exercises7d.map { it.startTime.toEpochMilli() to it.endTime.toEpochMilli() }
        val exerciseWindowsToday = exercisesToday.map { it.startTime.toEpochMilli() to it.endTime.toEpochMilli() }

        // 4. Heart Rate (7d) + RestingHeartRateRecord fallback
        val hrRecords7d = readHeartRateRecords(client, sevenDaysAgo, now)
        val allPoints7d = hrRecords7d.flatMap { rec ->
            rec.samples.map { HeartRateSamplePoint(it.time.toEpochMilli(), it.beatsPerMinute.toDouble()) }
        }
        val todayStartMs = startOfToday.toEpochMilli()
        val todayPoints = allPoints7d.filter { it.timestampMs >= todayStartMs }

        val (restingTodayList, workoutTodayList) = HealthMath.splitHeartRateSamples(todayPoints, exerciseWindowsToday)
        val (resting7dList, _) = HealthMath.splitHeartRateSamples(allPoints7d, exerciseWindows7d)

        val explicitRestingRecords7d = readRestingHeartRate(client, sevenDaysAgo, now)
        val explicitRestingToday = explicitRestingRecords7d
            .filter { !it.time.isBefore(startOfToday) }
            .map { it.beatsPerMinute.toDouble() }
            .averageOrNull()
        val explicitRestingBaseline = explicitRestingRecords7d
            .map { it.beatsPerMinute.toDouble() }
            .averageOrNull()

        val todayRestingHr = explicitRestingToday ?: restingTodayList.averageOrNull()
        val todayWorkoutHr = workoutTodayList.averageOrNull()
        val baselineRestingHr = explicitRestingBaseline ?: resting7dList.averageOrNull()
        val latestPointToday = todayPoints.maxByOrNull { it.timestampMs }

        // 5. HRV (optional; Samsung Health sync varies by model/version)
        val hrv7d = readHrvRecords(client, sevenDaysAgo, now)
        val hrvToday = hrv7d.filter { !it.time.isBefore(startOfToday) }
            .map { it.heartRateVariabilityMillis }
            .averageOrNull()
        val baselineHrv = hrv7d.map { it.heartRateVariabilityMillis }.averageOrNull()

        val exerciseSummaries = exercisesToday.map { ex ->
            val exStart = ex.startTime.toEpochMilli()
            val exEnd = ex.endTime.toEpochMilli()
            val avgHr = todayPoints
                .filter { it.timestampMs in exStart..exEnd }
                .map { it.bpm }
                .averageOrNull()
            ExerciseSessionSummary(
                startMs = exStart,
                endMs = exEnd,
                title = ex.title?.takeIf { it.isNotBlank() } ?: exerciseTypeLabel(ex.exerciseType),
                avgHeartRateBpm = avgHr
            )
        }

        val snapshot = HealthSnapshot(
            dateIso = today.toString(),
            sleepMinutes = sleepLastNightMin,
            steps = stepsToday,
            restingHeartRateBpm = todayRestingHr,
            workoutHeartRateAvgBpm = todayWorkoutHr,
            hrvRmssdMs = hrvToday,
            exercises = exerciseSummaries,
            hrvSupported = hrv7d.isNotEmpty(),
            latestHeartRateBpm = latestPointToday?.bpm,
            latestHeartRateTimeMs = latestPointToday?.timestampMs
        )

        val notes = buildList {
            add("${grantedOurs.size}/${requiredPermissions.size} permissions")
            if (hrv7d.isEmpty()) add("HRV not synced yet (using HR + Sleep + Watch)")
            else add("HRV synced (${hrv7d.size} samples)")
            if (sleepLastNightMin == null && stepsToday == 0L && allPoints7d.isEmpty()) {
                add("No records yet — link Samsung Health in Health Connect")
            }
        }

        SteadfastLogger.i(
            "HC",
            "Sync ok: perms=${grantedOurs.size}/${requiredPermissions.size}, sleepMin=$sleepLastNightMin, " +
                "sleep7d=${sleepRecords7d.size}, steps=$stepsToday, hrSamplesToday=${todayPoints.size}, " +
                "latestHr=${latestPointToday?.bpm?.toInt()}, exercisesToday=${exercisesToday.size}, hrv7d=${hrv7d.size}"
        )

        return HealthLoadResult(
            sdkStatus = sdkStatus,
            needsProviderUpdate = false,
            hasPermissions = true,
            grantedCount = grantedOurs.size,
            totalPermissions = requiredPermissions.size,
            todaySnapshot = snapshot,
            baselineRestingHr = baselineRestingHr,
            baselineHrvMs = baselineHrv,
            avgSleepMinutes7d = sleep7dAvgMin,
            statusNote = notes.joinToString(" • ")
        )
    }

    private fun computeNetSleepMinutes(records: List<SleepSessionRecord>): Int? {
        if (records.isEmpty()) return null
        val sleepIntervals = records.map { it.startTime.toEpochMilli() to it.endTime.toEpochMilli() }
        val awakeIntervals = records.flatMap { rec ->
            rec.stages
                .filter { it.stage == SleepSessionRecord.STAGE_TYPE_AWAKE }
                .map { it.startTime.toEpochMilli() to it.endTime.toEpochMilli() }
        }
        return HealthMath.netSleepMinutes(sleepIntervals, awakeIntervals)
    }

    private suspend fun readSleepRecords(
        client: HealthConnectClient,
        start: Instant,
        end: Instant
    ): List<SleepSessionRecord> {
        return runCatching {
            client.readRecords(
                ReadRecordsRequest(
                    recordType = SleepSessionRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, end)
                )
            ).records
        }.getOrDefault(emptyList())
    }

    private suspend fun logStepOrigins(
        client: HealthConnectClient,
        start: Instant,
        end: Instant,
        aggregatedTotal: Long
    ) {
        runCatching {
            val records = client.readRecords(
                ReadRecordsRequest(
                    recordType = StepsRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(start, end)
                )
            ).records
            val byPkg = records.groupBy { it.metadata.dataOrigin.packageName }
                .entries
                .joinToString(", ") { (pkg, list) -> "$pkg=${list.sumOf { it.count }}" }
            SteadfastLogger.i("HC_STEPS", "Aggregated=$aggregatedTotal | rawByOrigin=[$byPkg]")
        }.onFailure { err ->
            SteadfastLogger.e("HC_STEPS", "Failed reading step origins", err)
        }
    }

    private suspend fun readAggregatedSteps(
        client: HealthConnectClient,
        start: Instant,
        end: Instant
    ): Long {
        return runCatching {
            val samsungAgg = client.aggregate(
                AggregateRequest(
                    metrics = setOf(StepsRecord.COUNT_TOTAL),
                    timeRangeFilter = TimeRangeFilter.between(start, end),
                    dataOriginFilter = setOf(DataOrigin("com.sec.android.app.shealth"))
                )
            )
            val samsungSteps = samsungAgg[StepsRecord.COUNT_TOTAL]
            if (samsungSteps != null && samsungSteps > 0L) {
                return@runCatching samsungSteps
            }

            val allAgg = client.aggregate(
                AggregateRequest(
                    metrics = setOf(StepsRecord.COUNT_TOTAL),
                    timeRangeFilter = TimeRangeFilter.between(start, end)
                )
            )
            allAgg[StepsRecord.COUNT_TOTAL] ?: 0L
        }.getOrElse {
            runCatching {
                client.readRecords(
                    ReadRecordsRequest(
                        recordType = StepsRecord::class,
                        timeRangeFilter = TimeRangeFilter.between(start, end)
                    )
                ).records.sumOf { it.count }
            }.getOrDefault(0L)
        }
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

    private suspend fun readRestingHeartRate(
        client: HealthConnectClient,
        start: Instant,
        end: Instant
    ): List<RestingHeartRateRecord> {
        return runCatching {
            client.readRecords(
                ReadRecordsRequest(
                    recordType = RestingHeartRateRecord::class,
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

    private fun exerciseTypeLabel(type: Int): String = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walking"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "Running"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "Cycling"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "Strength Training"
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "Weightlifting"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Swimming"
        else -> "Workout"
    }

    private fun List<Double>.averageOrNull(): Double? =
        if (isEmpty()) null else sum() / size
}
