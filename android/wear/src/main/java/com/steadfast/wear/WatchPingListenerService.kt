package com.steadfast.wear

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.steadfast.core.WearSyncContract
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Responds to /steadfast/request_sync pings from the phone's "Refresh Health & Watch" button
 * by sampling a fresh heart rate reading (up to 10s) and pushing it over the Data Layer.
 */
class WatchPingListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WearSyncContract.PATH_REQUEST_SYNC) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
            return
        }

        val sensorManager = getSystemService(SensorManager::class.java) ?: return
        val hrSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE) ?: return
        val finished = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val bpm = event?.values?.firstOrNull()?.toDouble() ?: 0.0
                if (bpm > 25.0 && finished.compareAndSet(false, true)) {
                    sensorManager.unregisterListener(this)
                    val req = PutDataMapRequest.create(WearSyncContract.PATH_WATCH_SIGNAL).apply {
                        dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                        dataMap.putDouble(WearSyncContract.KEY_HEART_RATE, bpm)
                        dataMap.putBoolean(WearSyncContract.KEY_IS_MOVING, false)
                    }.asPutDataRequest().setUrgent()
                    Wearable.getDataClient(applicationContext).putDataItem(req)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        mainHandler.post {
            runCatching {
                sensorManager.registerListener(listener, hrSensor, SensorManager.SENSOR_DELAY_NORMAL)
                mainHandler.postDelayed({
                    if (finished.compareAndSet(false, true)) {
                        sensorManager.unregisterListener(listener)
                    }
                }, 10_000L)
            }
        }
    }
}
