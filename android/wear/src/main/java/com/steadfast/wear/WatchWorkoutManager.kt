package com.steadfast.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.health.services.client.ExerciseClient
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseState
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import com.steadfast.core.WatchWorkoutRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ActiveWorkoutUi(
    val isActive: Boolean = false,
    val isPaused: Boolean = false,
    val title: String = "",
    val elapsedSec: Long = 0L,
    val hrBpm: Double = 0.0,
    val calories: Double = 0.0,
    val distanceMeters: Double = 0.0,
    val steps: Long = 0L,
    val reps: Int = 0,
    val usedGps: Boolean = false,
    val statusNote: String = ""
)

/**
 * Manages live workouts (Walking, Running, Cycling, Strength) directly on the Galaxy Watch 7
 * via Wear Health Services ExerciseClient with optional GPS and IMU rep counting.
 */
class WatchWorkoutManager(private val context: Context) {

    private val exerciseClient: ExerciseClient = HealthServices.getClient(context).exerciseClient
    private val healthStore = WatchHealthStore(context)

    private val _uiState = MutableStateFlow(ActiveWorkoutUi())
    val uiState: StateFlow<ActiveWorkoutUi> = _uiState.asStateFlow()

    private var workoutStartMs = 0L
    private var currentTitle = ""
    private var usedGps = false
    private var hrSum = 0.0
    private var hrCount = 0
    private var repsCount = 0
    private var repArmed = true
    private var lastRepMs = 0L
    private var callbackRegistered = false

    private val callback = object : ExerciseUpdateCallback {
        override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
            val state = update.exerciseStateInfo.state
            val metrics = update.latestMetrics

            val hr = metrics.getData(DataType.HEART_RATE_BPM).lastOrNull()?.value
            if (hr != null && hr > 25.0) {
                hrSum += hr
                hrCount += 1
                healthStore.recordHeartRateSample(hr, isMoving = true)
            }

            val calories = metrics.getData(DataType.CALORIES_TOTAL)?.total ?: _uiState.value.calories
            val distance = metrics.getData(DataType.DISTANCE_TOTAL)?.total ?: _uiState.value.distanceMeters
            val steps = metrics.getData(DataType.STEPS_TOTAL)?.total ?: _uiState.value.steps

            val elapsedSec = update.activeDurationCheckpoint?.let { cp ->
                val baseMs = cp.activeDuration.toMillis()
                val extraMs = if (state == ExerciseState.ACTIVE) {
                    (System.currentTimeMillis() - cp.time.toEpochMilli()).coerceAtLeast(0L)
                } else 0L
                (baseMs + extraMs) / 1000L
            } ?: _uiState.value.elapsedSec

            if (state.isEnded) {
                val endMs = System.currentTimeMillis()
                val avgHr = if (hrCount > 0) hrSum / hrCount else null
                if (workoutStartMs > 0L && elapsedSec >= 5L) {
                    val record = WatchWorkoutRecord(
                        workoutType = currentTitle,
                        startMs = workoutStartMs,
                        endMs = endMs,
                        durationSec = elapsedSec,
                        calories = calories,
                        distanceMeters = distance,
                        avgHrBpm = avgHr,
                        steps = steps,
                        reps = repsCount,
                        usedGps = usedGps
                    )
                    healthStore.addWorkoutActiveMinutes((elapsedSec / 60L).toInt())
                    healthStore.publishToPhone(context)
                    healthStore.publishWorkoutToPhone(context, record)
                }
                workoutStartMs = 0L
                hrSum = 0.0
                hrCount = 0
                repsCount = 0
                usedGps = false
                _uiState.value = ActiveWorkoutUi(statusNote = "Saved $currentTitle workout")
                return
            }

            _uiState.value = ActiveWorkoutUi(
                isActive = state == ExerciseState.ACTIVE || state == ExerciseState.USER_PAUSED || state == ExerciseState.AUTO_PAUSED,
                isPaused = state == ExerciseState.USER_PAUSED || state == ExerciseState.AUTO_PAUSED,
                title = currentTitle,
                elapsedSec = elapsedSec,
                hrBpm = hr ?: _uiState.value.hrBpm,
                calories = calories,
                distanceMeters = distance,
                steps = steps,
                reps = repsCount,
                usedGps = usedGps,
                statusNote = state.name
            )
        }

        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit
        override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) = Unit
        override fun onRegistered() = Unit
        override fun onRegistrationFailed(throwable: Throwable) {
            _uiState.value = _uiState.value.copy(statusNote = "Reg err: ${throwable.message}")
        }
    }

    fun ensureCallback() {
        if (!callbackRegistered) {
            callbackRegistered = true
            exerciseClient.setUpdateCallback(callback)
        }
    }

    /**
     * Hysteresis peak detector on wrist Accel + Gyro magnitude to count repetitive exercises
     * during active Strength/mixed workouts.
     */
    fun onImuSample(accelDevFromG: Double, gyroMag: Double) {
        val current = _uiState.value
        if (!current.isActive || current.isPaused) return

        val intensity = maxOf(accelDevFromG, gyroMag)
        val now = System.currentTimeMillis()
        if (repArmed && intensity >= 2.2 && (now - lastRepMs) >= 800L) {
            repsCount += 1
            lastRepMs = now
            repArmed = false
            _uiState.value = current.copy(reps = repsCount)
        } else if (!repArmed && intensity <= 1.2) {
            repArmed = true
        }
    }

    suspend fun startWorkout(exerciseType: ExerciseType, label: String, requestGps: Boolean) {
        ensureCallback()
        runCatching {
            val caps = exerciseClient.getCapabilitiesAsync().await()
            val typeCaps = caps.getExerciseTypeCapabilities(exerciseType)
            val supported = typeCaps.supportedDataTypes
            val requested = setOf(
                DataType.HEART_RATE_BPM,
                DataType.CALORIES_TOTAL,
                DataType.DISTANCE_TOTAL,
                DataType.STEPS_TOTAL
            ).filter { it in supported }.toSet()

            val hasFineLoc = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val enableGps = requestGps &&
                hasFineLoc &&
                exerciseType != ExerciseType.STRENGTH_TRAINING

            currentTitle = label
            usedGps = enableGps
            workoutStartMs = System.currentTimeMillis()
            hrSum = 0.0
            hrCount = 0
            repsCount = 0
            repArmed = true

            val config = ExerciseConfig.builder(exerciseType)
                .setDataTypes(requested)
                .setIsGpsEnabled(enableGps)
                .setIsAutoPauseAndResumeEnabled(typeCaps.supportsAutoPauseAndResume)
                .build()

            exerciseClient.startExerciseAsync(config).await()
            _uiState.value = ActiveWorkoutUi(
                isActive = true,
                title = label,
                usedGps = enableGps,
                statusNote = if (enableGps) "Active (GPS)" else "Active"
            )
        }.onFailure { err ->
            _uiState.value = _uiState.value.copy(statusNote = "Start err: ${err.javaClass.simpleName}")
        }
    }

    suspend fun togglePause() {
        runCatching {
            if (_uiState.value.isPaused) {
                exerciseClient.resumeExerciseAsync().await()
            } else {
                exerciseClient.pauseExerciseAsync().await()
            }
        }
    }

    suspend fun endWorkout() {
        runCatching {
            exerciseClient.endExerciseAsync().await()
        }.onFailure { err ->
            _uiState.value = ActiveWorkoutUi(statusNote = "End err: ${err.javaClass.simpleName}")
        }
    }
}
