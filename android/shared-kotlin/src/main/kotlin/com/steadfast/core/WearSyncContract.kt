package com.steadfast.core

/**
 * Shared Wear OS Data Layer paths & payload keys used by :wear (Galaxy Watch 7) and :app (Phone Hub).
 */
object WearSyncContract {
    const val PATH_WATCH_SIGNAL = "/steadfast/watch_signal"
    const val PATH_CRAVING_TAP = "/steadfast/craving_tap"
    const val PATH_RISK_STATE = "/steadfast/risk_state"
    const val PATH_REQUEST_SYNC = "/steadfast/request_sync"
    const val PATH_PING_ACK = "/steadfast/ping_ack"

    const val KEY_TIMESTAMP_MS = "ts"
    const val KEY_HEART_RATE = "hr"
    const val KEY_HRV_RMSSD = "hrv"
    const val KEY_SKIN_TEMP = "temp"
    const val KEY_IS_MOVING = "moving"
    const val KEY_CRAVING_CATEGORY = "cat"
    const val KEY_RISK_TIER = "risk_tier"
}
