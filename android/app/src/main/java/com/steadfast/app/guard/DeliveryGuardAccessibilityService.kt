package com.steadfast.app.guard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.steadfast.app.MainActivity
import com.steadfast.app.data.SteadfastPrefs

/**
 * Optional Accessibility Guard:
 * 1) Pauses food-delivery apps when RiskEngine hits HIGH / CRITICAL and user enables delivery guard.
 * 2) Deters disabling Device Admin / VPN in Settings while 48-hour lock is active.
 */
class DeliveryGuardAccessibilityService : AccessibilityService() {

    private lateinit var prefs: SteadfastPrefs

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = SteadfastPrefs(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: ""

        if (prefs.pauseDeliveryOnHighRisk && prefs.currentRiskHigh && pkg in DELIVERY_PACKAGES) {
            redirectToSteadfast("Delivery apps are paused during High Craving Risk.")
            return
        }

        if (pkg == "com.android.settings" &&
            (cls.contains("DeviceAdminAdd", ignoreCase = true) || cls.contains("VpnSettings", ignoreCase = true))
        ) {
            val sm = prefs.loadUnlockStateMachine()
            val allowed = sm.canLoosen(prefs.currentClockSample(), prefs.currentRiskHigh)
            prefs.saveUnlockStateMachine(sm)
            if (!allowed) {
                redirectToSteadfast("48-hour unlock delay is active.")
            }
        }
    }

    override fun onInterrupt() = Unit

    private fun redirectToSteadfast(reason: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_GUARD_REASON, reason)
        }
        startActivity(intent)
    }

    companion object {
        const val EXTRA_GUARD_REASON = "guard_reason"

        val DELIVERY_PACKAGES = setOf(
            "com.dd.doordash",
            "com.ubercab.eats",
            "com.grubhub.android",
            "com.postmates.android",
            "com.instacart.client"
        )
    }
}
