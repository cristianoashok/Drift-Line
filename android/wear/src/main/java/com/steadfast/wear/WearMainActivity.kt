package com.steadfast.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.steadfast.core.CravingCategory
import com.steadfast.core.WearSyncContract
import kotlinx.coroutines.delay

/**
 * Galaxy Watch 7 (Wear OS) companion scaffold:
 * - One-tap Craving Button (logs & notifies Phone Hub via Wear Data Layer)
 * - 90-second Urge Surfing breathing countdown on wrist
 *
 * Next phase: attach Samsung Health Sensor SDK AAR (HeartRate + IBI/HRV + SkinTemp + Accel)
 * in Health Platform Developer Mode and publish WatchSignal samples to WearSyncContract.PATH_WATCH_SIGNAL.
 */
class WearMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dataClient = Wearable.getDataClient(this)

        setContent {
            MaterialTheme {
                WearCravingScreen(
                    onCravingTap = { category ->
                        val req = PutDataMapRequest.create(WearSyncContract.PATH_CRAVING_TAP).apply {
                            dataMap.putLong(WearSyncContract.KEY_TIMESTAMP_MS, System.currentTimeMillis())
                            dataMap.putString(WearSyncContract.KEY_CRAVING_CATEGORY, category.name)
                        }.asPutDataRequest().setUrgent()
                        dataClient.putDataItem(req)
                    }
                )
            }
        }
    }
}

@Composable
private fun WearCravingScreen(onCravingTap: (CravingCategory) -> Unit) {
    var surfRemainingSec by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Tap if an urge hits") }

    LaunchedEffect(surfRemainingSec) {
        if (surfRemainingSec > 0) {
            delay(1_000L)
            surfRemainingSec -= 1
            if (surfRemainingSec == 0) {
                statusText = "Wave passed. Well done."
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = if (surfRemainingSec > 0) "Breathe: ${surfRemainingSec}s" else statusText,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.title3
        )
        Button(
            onClick = {
                onCravingTap(CravingCategory.PORN)
                surfRemainingSec = 90
                statusText = "Pause & step away"
            },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            colors = ButtonDefaults.primaryButtonColors()
        ) {
            Text("Craving SOS (90s)")
        }
        Button(
            onClick = {
                onCravingTap(CravingCategory.SUGAR)
                surfRemainingSec = 90
                statusText = "Drink water, wait 90s"
            },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            colors = ButtonDefaults.secondaryButtonColors()
        ) {
            Text("Sugar Urge (90s)")
        }
    }
}
