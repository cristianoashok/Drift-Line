package com.steadfast.app.data

import android.content.Context
import android.os.SystemClock
import com.steadfast.core.ClockSample
import com.steadfast.core.UnlockState
import com.steadfast.core.UnlockStateMachine
import java.util.concurrent.TimeUnit

class SteadfastPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("steadfast_prefs", Context.MODE_PRIVATE)

    fun loadUnlockStateMachine(): UnlockStateMachine {
        val delayMs = prefs.getLong(KEY_DELAY_MS, UnlockStateMachine.DEFAULT_DELAY_MS)
        val windowMs = prefs.getLong(KEY_WINDOW_MS, UnlockStateMachine.DEFAULT_WINDOW_MS)
        val pauseOnHighRisk = prefs.getBoolean(KEY_PAUSE_ON_HIGH_RISK, true)
        val sm = UnlockStateMachine(delayMs, windowMs, pauseOnHighRisk)

        val stateName = prefs.getString(KEY_UNLOCK_STATE, UnlockState.LOCKED.name) ?: UnlockState.LOCKED.name
        val savedState = runCatching { UnlockState.valueOf(stateName) }.getOrDefault(UnlockState.LOCKED)
        val remainingMs = prefs.getLong(KEY_REMAINING_MS, 0L)
        val lastWall = prefs.getLong(KEY_LAST_WALL_MS, -1L)
        val lastMono = prefs.getLong(KEY_LAST_MONO_MS, -1L)
        val lastNet = if (prefs.contains(KEY_LAST_NET_MS)) prefs.getLong(KEY_LAST_NET_MS, 0L) else null

        val lastSample = if (lastWall >= 0L && lastMono >= 0L) {
            ClockSample(lastWall, lastMono, lastNet)
        } else null

        sm.restoreSnapshot(savedState, delayMs, remainingMs, lastSample)
        return sm
    }

    fun saveUnlockStateMachine(sm: UnlockStateMachine) {
        prefs.edit().apply {
            putString(KEY_UNLOCK_STATE, sm.state.name)
            putLong(KEY_DELAY_MS, sm.delayMs)
            putLong(KEY_WINDOW_MS, sm.windowMs)
            putLong(KEY_REMAINING_MS, sm.remainingMs)
            putBoolean(KEY_PAUSE_ON_HIGH_RISK, sm.pauseCountdownOnHighRisk)
            val sample = sm.lastSample
            if (sample != null) {
                putLong(KEY_LAST_WALL_MS, sample.wallMs)
                putLong(KEY_LAST_MONO_MS, sample.monoMs)
                val netMs = sample.netMs
                if (netMs != null) {
                    putLong(KEY_LAST_NET_MS, netMs)
                } else {
                    remove(KEY_LAST_NET_MS)
                }
            }
            apply()
        }
    }

    fun currentClockSample(networkTimeMs: Long? = null): ClockSample {
        return ClockSample(
            wallMs = System.currentTimeMillis(),
            monoMs = SystemClock.elapsedRealtime(),
            netMs = networkTimeMs
        )
    }

    var pornStreakStartMs: Long
        get() {
            val saved = prefs.getLong(KEY_PORN_STREAK_START, 0L)
            if (saved > 0L) return saved
            val now = System.currentTimeMillis()
            prefs.edit().putLong(KEY_PORN_STREAK_START, now).apply()
            return now
        }
        set(value) = prefs.edit().putLong(KEY_PORN_STREAK_START, value).apply()

    var sugarStreakStartMs: Long
        get() {
            val saved = prefs.getLong(KEY_SUGAR_STREAK_START, 0L)
            if (saved > 0L) return saved
            val now = System.currentTimeMillis()
            prefs.edit().putLong(KEY_SUGAR_STREAK_START, now).apply()
            return now
        }
        set(value) = prefs.edit().putLong(KEY_SUGAR_STREAK_START, value).apply()

    fun pornFreeDays(nowMs: Long = System.currentTimeMillis()): Int =
        TimeUnit.MILLISECONDS.toDays((nowMs - pornStreakStartMs).coerceAtLeast(0L)).toInt()

    fun sugarFreeDays(nowMs: Long = System.currentTimeMillis()): Int =
        TimeUnit.MILLISECONDS.toDays((nowMs - sugarStreakStartMs).coerceAtLeast(0L)).toInt()

    var geminiApiKey: String
        get() = prefs.getString(KEY_GEMINI_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GEMINI_API_KEY, value.trim()).apply()

    var accountabilityEmail: String
        get() = prefs.getString(KEY_ACCOUNTABILITY_EMAIL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ACCOUNTABILITY_EMAIL, value.trim()).apply()

    var pauseDeliveryOnHighRisk: Boolean
        get() = prefs.getBoolean(KEY_PAUSE_DELIVERY_HIGH_RISK, true)
        set(value) = prefs.edit().putBoolean(KEY_PAUSE_DELIVERY_HIGH_RISK, value).apply()

    var vpnEnabledDesired: Boolean
        get() = prefs.getBoolean(KEY_VPN_DESIRED, false)
        set(value) = prefs.edit().putBoolean(KEY_VPN_DESIRED, value).apply()

    var currentRiskHigh: Boolean
        get() = prefs.getBoolean(KEY_CURRENT_RISK_HIGH, false)
        set(value) = prefs.edit().putBoolean(KEY_CURRENT_RISK_HIGH, value).apply()

    var youtubeRestrictedActive: Boolean
        get() = prefs.getBoolean(KEY_YT_RESTRICTED, false)
        set(value) = prefs.edit().putBoolean(KEY_YT_RESTRICTED, value).apply()

    fun getCustomBlockedDomains(): Set<String> =
        prefs.getStringSet(KEY_CUSTOM_DOMAINS, emptySet())?.toSet() ?: emptySet()

    fun addCustomBlockedDomain(domain: String) {
        val norm = domain.trim().lowercase().trimEnd('.')
        if (norm.isEmpty()) return
        val updated = getCustomBlockedDomains().toMutableSet()
        updated.add(norm)
        prefs.edit().putStringSet(KEY_CUSTOM_DOMAINS, updated).apply()
    }

    fun removeCustomBlockedDomain(domain: String) {
        val norm = domain.trim().lowercase().trimEnd('.')
        val updated = getCustomBlockedDomains().toMutableSet()
        updated.remove(norm)
        prefs.edit().putStringSet(KEY_CUSTOM_DOMAINS, updated).apply()
    }

    companion object {
        private const val KEY_UNLOCK_STATE = "unlock_state"
        private const val KEY_DELAY_MS = "unlock_delay_ms"
        private const val KEY_WINDOW_MS = "unlock_window_ms"
        private const val KEY_REMAINING_MS = "unlock_remaining_ms"
        private const val KEY_PAUSE_ON_HIGH_RISK = "pause_on_high_risk"
        private const val KEY_LAST_WALL_MS = "last_wall_ms"
        private const val KEY_LAST_MONO_MS = "last_mono_ms"
        private const val KEY_LAST_NET_MS = "last_net_ms"
        private const val KEY_PORN_STREAK_START = "porn_streak_start_ms"
        private const val KEY_SUGAR_STREAK_START = "sugar_streak_start_ms"
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_ACCOUNTABILITY_EMAIL = "accountability_email"
        private const val KEY_PAUSE_DELIVERY_HIGH_RISK = "pause_delivery_high_risk"
        private const val KEY_VPN_DESIRED = "vpn_desired"
        private const val KEY_CURRENT_RISK_HIGH = "current_risk_high"
        private const val KEY_YT_RESTRICTED = "yt_restricted"
        private const val KEY_CUSTOM_DOMAINS = "custom_blocked_domains"
    }
}
