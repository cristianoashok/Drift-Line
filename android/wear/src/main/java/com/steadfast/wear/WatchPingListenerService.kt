package com.steadfast.wear

import android.content.Intent
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.steadfast.core.WearSyncContract

/**
 * Receives /steadfast/request_sync pings from the phone and launches WatchHrSampleService
 * as a Foreground Health Service so Wear OS 5 keeps the sensor active until a reading arrives.
 */
class WatchPingListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WearSyncContract.PATH_REQUEST_SYNC) return
        val intent = Intent(this, WatchHrSampleService::class.java).apply {
            putExtra(WatchHrSampleService.EXTRA_NODE_ID, messageEvent.sourceNodeId)
        }
        startForegroundService(intent)
    }
}
