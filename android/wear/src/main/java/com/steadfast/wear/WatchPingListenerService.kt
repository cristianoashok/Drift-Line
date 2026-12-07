package com.steadfast.wear

import android.content.Intent
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.steadfast.core.WearSyncContract

/**
 * Receives /steadfast/request_sync pings from the phone and launches WatchHrSampleService
 * as a Foreground Health Service, plus updates the local BIA user profile when synced from the phone.
 */
class WatchPingListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        WatchLogger.init(this)
        when (messageEvent.path) {
            WearSyncContract.PATH_REQUEST_SYNC -> {
                val intent = Intent(this, WatchHrSampleService::class.java).apply {
                    putExtra(WatchHrSampleService.EXTRA_NODE_ID, messageEvent.sourceNodeId)
                }
                startForegroundService(intent)
            }
            WearSyncContract.PATH_WATCH_LOGS_REQUEST -> {
                WatchLogger.i("LOGS", "Phone requested watch logs")
                WatchLogger.pushToPhone(this)
            }
            WearSyncContract.PATH_WATCH_LOGS_CLEAR -> {
                WatchLogger.clear(this)
                WatchLogger.i("LOGS", "Watch logs cleared by phone")
                WatchLogger.pushToPhone(this)
            }
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        val store = WatchHealthStore(this)
        for (event in dataEvents) {
            if (event.type != DataEvent.TYPE_CHANGED) continue
            if (event.dataItem.uri.path == WearSyncContract.PATH_USER_PROFILE) {
                val map = DataMapItem.fromDataItem(event.dataItem).dataMap
                store.saveUserProfile(
                    heightCm = map.getFloat(WearSyncContract.KEY_PROFILE_HEIGHT_CM, 175f),
                    weightKg = map.getFloat(WearSyncContract.KEY_PROFILE_WEIGHT_KG, 70f),
                    ageYears = map.getInt(WearSyncContract.KEY_PROFILE_AGE, 30),
                    isMale = map.getBoolean(WearSyncContract.KEY_PROFILE_IS_MALE, true)
                )
            }
        }
    }
}
