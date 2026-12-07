package com.steadfast.core

enum class UnlockState {
    LOCKED,
    COUNTDOWN,
    UNLOCK_WINDOW_OPEN
}

data class ClockSample(
    val wallMs: Long,
    val monoMs: Long,
    val netMs: Long? = null
)

/**
 * Tamper-resistant delayed unlock state machine matching shared/SPEC.md.
 * Stricter rules apply immediately; loosening is only permitted while UNLOCK_WINDOW_OPEN.
 */
class UnlockStateMachine(
    delayMs: Long = DEFAULT_DELAY_MS,
    val windowMs: Long = DEFAULT_WINDOW_MS,
    val pauseCountdownOnHighRisk: Boolean = true
) {
    var state: UnlockState = UnlockState.LOCKED
        private set

    var delayMs: Long = delayMs
        private set

    var remainingMs: Long = 0L
        private set

    var lastSample: ClockSample? = null
        private set

    private fun computeTrustedDelta(sample: ClockSample): Long {
        val prev = lastSample ?: return 0L
        if (sample.monoMs >= prev.monoMs) {
            return sample.monoMs - prev.monoMs
        }
        val prevNet = prev.netMs
        val currNet = sample.netMs
        if (prevNet != null && currNet != null && currNet > prevNet) {
            return currNet - prevNet
        }
        return 0L
    }

    fun tick(sample: ClockSample, highRiskActive: Boolean = false) {
        val delta = computeTrustedDelta(sample)
        lastSample = sample
        if (delta <= 0L) return

        when (state) {
            UnlockState.LOCKED -> Unit
            UnlockState.COUNTDOWN -> {
                if (highRiskActive && pauseCountdownOnHighRisk) return
                if (delta < remainingMs) {
                    remainingMs -= delta
                } else {
                    // Countdown finished. Open a FRESH window from the moment we observe it.
                    // Time beyond the countdown is dropped: the user may not have opened the
                    // app at the exact minute the 48h ended, and must not be locked out for that.
                    state = UnlockState.UNLOCK_WINDOW_OPEN
                    remainingMs = windowMs
                }
            }
            UnlockState.UNLOCK_WINDOW_OPEN -> {
                if (delta >= remainingMs) {
                    state = UnlockState.LOCKED
                    remainingMs = 0L
                } else {
                    remainingMs -= delta
                }
            }
        }
    }

    fun requestUnlock(sample: ClockSample, highRiskActive: Boolean = false) {
        tick(sample, highRiskActive)
        if (state == UnlockState.LOCKED) {
            state = UnlockState.COUNTDOWN
            remainingMs = delayMs
            lastSample = sample
        }
    }

    fun cancelUnlock(sample: ClockSample) {
        lastSample = sample
        if (state == UnlockState.COUNTDOWN || state == UnlockState.UNLOCK_WINDOW_OPEN) {
            state = UnlockState.LOCKED
            remainingMs = 0L
        }
    }

    fun canLoosen(sample: ClockSample, highRiskActive: Boolean = false): Boolean {
        tick(sample, highRiskActive)
        return state == UnlockState.UNLOCK_WINDOW_OPEN
    }

    fun applyStrictDelay(newDelayMs: Long): Boolean {
        if (newDelayMs >= delayMs) {
            delayMs = newDelayMs
            return true
        }
        return false
    }

    fun reduceDelay(sample: ClockSample, newDelayMs: Long, highRiskActive: Boolean = false): Boolean {
        if (newDelayMs >= delayMs) {
            delayMs = newDelayMs
            return true
        }
        if (!canLoosen(sample, highRiskActive)) {
            return false
        }
        delayMs = maxOf(1000L, newDelayMs)
        return true
    }

    fun restoreSnapshot(
        savedState: UnlockState,
        savedDelayMs: Long,
        savedRemainingMs: Long,
        savedLastSample: ClockSample?
    ) {
        state = savedState
        delayMs = savedDelayMs
        remainingMs = savedRemainingMs
        lastSample = savedLastSample
    }

    companion object {
        const val DEFAULT_DELAY_MS: Long = 48L * 3600L * 1000L
        const val DEFAULT_WINDOW_MS: Long = 15L * 60L * 1000L
    }
}
