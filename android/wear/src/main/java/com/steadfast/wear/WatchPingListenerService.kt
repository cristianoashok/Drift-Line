package com.steadfast.wear

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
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
 * Responds to /steadfast/request_sync pings from the phone's "Refresh Sync" button
 * by sampling a fresh heart rate reading (up to 12s) and reporting diagnostics back to the phone.
 */
class WatchPingListenerService : WearableListenerService() {

    companion object {
        private val isSampling = AtomicBoolean(false)
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != WearSyncContract.PATH_REQUEST_SYNC) return
        val sourceNodeId = messageEvent.sourceNodeId
        if (!isSampling.compareAndSet(false, true)) {
            return
        }

        val hasBody = ContextCompat.checkSelfPermission(
            this, Manifest.permission.BODY_SENSORS
        ) == PackageManager.PERMISSION_GRANTED
        val hasBg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.BODY_SENSORS_BACKGROUND
            ) == PackageManager.PERMISSION_GRANTED
        } else true

        sendAck(sourceNodeId, "ping_rx body=$hasBody bg=$hasBg")
        if (!hasBody) {
            isSampling.set(false)
            return
        }

        val sensorManager = getSystemService(SensorManager::class.java) ?: run {
            sendAck(sourceNodeId, "error: no SensorManager")
            isSampling.set(false)
            return
        }
        val hrSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE) ?: run {
            sendAck(sourceNodeId, "error: no TYPE_HEART_RATE sensor")
            isSampling.set(false)
            return
        }

        val finished = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val bpm = event?.values?.firstOrNull()?.toDouble() ?: 0.0
                if (bpm > 25.0 && finished.compareAndSet(false, true)) {
                    sensorManager.unregisterListener(this)
                    isSampling.set(false)
                    val req = PutDataMapRequest.create(WearSyncContract.PATH_WATCH_SIGNAL).apply {
                        dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                        dataMap.putDouble(WearSyncContract.KEY_HEART_RATE, bpm)
                        dataMap.putBoolean(WearSyncContract.KEY_IS_MOVING, false)
                    }.asPutDataRequest().setUrgent()
                    Wearable.getDataClient(applicationContext).putDataItem(req)
                    sendAck(sourceNodeId, "sampled_hr=${bpm.toInt()}")
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        mainHandler.post {
            val registered = runCatching {
                sensorManager.registerListener(listener, hrSensor, SensorManager.SENSOR_DELAY_NORMAL)
            }.onFailure { err ->
                isSampling.set(false)
                sendAck(sourceNodeId, "register_err=${err.javaClass.simpleName}:${err.message}")
            }.getOrDefault(false)

            if (!registered) {
                isSampling.set(false)
                sendAck(sourceNodeId, "register_returned_false bg=$hasBg")
                return@post
            }

            mainHandler.postDelayed({
                if (finished.compareAndSet(false, true)) {
                    sensorManager.unregisterListener(listener)
                    isSampling.set(false)
                    sendAck(sourceNodeId, "timeout_12s_no_hr bg=$hasBg")
                }
            }, 12_000L)
        }
    }

    private fun sendAck(nodeId: String, text: String) {
        Wearable.getMessageClient(applicationContext)
            .sendMessage(nodeId, WearSyncContract.PATH_PING_ACK, text.toByteArray(Charsets.UTF_8))
    }
}
