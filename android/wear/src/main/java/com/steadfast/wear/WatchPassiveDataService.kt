package com.steadfast.wear

import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.UserActivityInfo
import androidx.health.services.client.data.UserActivityState
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.steadfast.core.WearSyncContract

/**
 * Receives background STEPS_DAILY, CALORIES_DAILY, DISTANCE_DAILY, FLOORS_DAILY,
 * HEART_RATE_BPM, and sleep/activity state directly from the Galaxy Watch 7's core Health Services.
 */
class WatchPassiveDataService : PassiveListenerService() {

    override fun onNewDataPointsReceived(dataPoints: DataPointContainer) {
        val store = WatchHealthStore(this)

        val steps = dataPoints.getData(DataType.STEPS_DAILY).maxByOrNull { it.value }?.value
        val calories = dataPoints.getData(DataType.CALORIES_DAILY).maxByOrNull { it.value }?.value
        val distance = dataPoints.getData(DataType.DISTANCE_DAILY).maxByOrNull { it.value }?.value
        val floors = dataPoints.getData(DataType.FLOORS_DAILY).maxByOrNull { it.value }?.value

        if (steps != null || calories != null || distance != null || floors != null) {
            store.updateMetrics(steps, calories, distance, floors)
            store.publishToPhone(this)
        }

        val latestHr = dataPoints.getData(DataType.HEART_RATE_BPM).lastOrNull()?.value
        if (latestHr != null && latestHr > 25.0) {
            val moving = store.currentStats().activityState == "EXERCISE"
            store.recordHeartRateSample(latestHr, moving)
            store.publishToPhone(this)
            val req = PutDataMapRequest.create(WearSyncContract.PATH_WATCH_SIGNAL).apply {
                dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                dataMap.putDouble(WearSyncContract.KEY_HEART_RATE, latestHr)
                dataMap.putBoolean(WearSyncContract.KEY_IS_MOVING, moving)
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(applicationContext).putDataItem(req)
        }
    }

    override fun onUserActivityInfoReceived(info: UserActivityInfo) {
        val stateName = when (info.userActivityState) {
            UserActivityState.USER_ACTIVITY_ASLEEP -> "ASLEEP"
            UserActivityState.USER_ACTIVITY_EXERCISE -> "EXERCISE"
            UserActivityState.USER_ACTIVITY_PASSIVE -> "PASSIVE"
            else -> "UNKNOWN"
        }
        val store = WatchHealthStore(this)
        store.recordActivityState(stateName, info.stateChangeTime.toEpochMilli())
        store.publishToPhone(this)
    }
}
