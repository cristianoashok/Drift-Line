package com.steadfast.app.guard

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import com.steadfast.app.data.SteadfastPrefs

class SteadfastDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        val prefs = SteadfastPrefs(context)
        val sm = prefs.loadUnlockStateMachine()
        val allowed = sm.canLoosen(prefs.currentClockSample(), prefs.currentRiskHigh)
        prefs.saveUnlockStateMachine(sm)

        return if (allowed) {
            "Unlock window is open. You may disable Steadfast Device Admin."
        } else {
            "Steadfast is LOCKED (48h unlock delay). Request an unlock inside Steadfast and wait out the countdown before disabling."
        }
    }
}
