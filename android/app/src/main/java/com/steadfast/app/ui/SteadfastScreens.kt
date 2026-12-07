package com.steadfast.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steadfast.core.CravingCategory
import com.steadfast.core.HealthMath
import com.steadfast.core.RiskTier
import com.steadfast.core.UnlockState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

private val shortTimeFmt = DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault())

@Composable
fun DashboardTab(
    state: SteadfastUiState,
    onRequestHealthPermissions: () -> Unit,
    onOpenHealthConnect: () -> Unit,
    onInstallHealthConnect: () -> Unit,
    onRefreshHealth: () -> Unit,
    onAddWater: (Int) -> Unit,
    onLogCraving: (CravingCategory, Int, String, Boolean) -> Unit,
    onStartUrgeSurf: () -> Unit,
    onStopUrgeSurf: () -> Unit
) {
    var showCravingDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.guardBanner != null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(
                        text = state.guardBanner,
                        modifier = Modifier.padding(12.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Risk Score Card
        item {
            val containerColor = when (state.risk.tier) {
                RiskTier.LOW -> Color(0xFFE8F5E9)
                RiskTier.ELEVATED -> Color(0xFFFFF8E1)
                RiskTier.HIGH -> Color(0xFFFFEBEE)
                RiskTier.CRITICAL -> Color(0xFFFFCDD2)
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = containerColor)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Risk Level: ${state.risk.tier} (${state.risk.score}/100)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (state.risk.factors.isEmpty()) {
                        Text("No elevated risk factors right now. Keep eating steady meals.")
                    } else {
                        state.risk.factors.forEach { f -> Text("• $f") }
                    }
                    if (state.risk.shouldPauseDeliveryApps) {
                        Text("Delivery-app guard active at this risk tier.", fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // Daily Readiness / Energy Score Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFE3F2FD))
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Daily Readiness: ${state.readiness.score}/100 (${state.readiness.label})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    state.readiness.highlights.take(3).forEach { h ->
                        Text("• $h", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Streaks Card (highlighting Week 2 danger zone)
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Current Streaks", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("${state.streak.pornFreeDays} days", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("Porn-free")
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${state.streak.sugarFreeDays} days", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("Added-sugar-free")
                        }
                    }
                    if (state.streak.pornFreeDays in 7..14 || state.streak.sugarFreeDays in 7..14) {
                        Text(
                            text = "Week-2 Danger Zone (Days 7–14): cravings peak now and then fade. Use Urge Surfing when a wave hits.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Quick Action Row: Log Craving + 90s Urge Surfing
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Right-Now Tools", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (state.urgeSurfRemainingSec > 0) {
                        Text(
                            text = "Urge Surfing Timer: ${state.urgeSurfRemainingSec}s — breathe slow (4s in, 6s out). Cravings crest and fall.",
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        OutlinedButton(onClick = onStopUrgeSurf, modifier = Modifier.fillMaxWidth()) {
                            Text("End Timer Early")
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { showCravingDialog = true }, modifier = Modifier.weight(1f)) {
                                Text("Log Craving")
                            }
                            OutlinedButton(onClick = onStartUrgeSurf, modifier = Modifier.weight(1f)) {
                                Text("90s Urge Surf")
                            }
                        }
                    }
                }
            }
        }

        // Health Connect Card
        item {
            val hr = state.healthResult
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Galaxy Watch Core (Live)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onRefreshHealth,
                            enabled = !state.isRefreshingHealth,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (state.isRefreshingHealth) "Syncing..." else "Refresh Sync", maxLines = 1)
                        }
                        OutlinedButton(onClick = onOpenHealthConnect) {
                            Text("HC Backup", maxLines = 1)
                        }
                    }
                    val watchSig = state.latestWatchSignal
                    if (watchSig != null) {
                        val stateStr = if (watchSig.isMovingOrExercising) "Moving" else "Sedentary"
                        val zoneStr = HealthMath.classifyHrZone(watchSig.heartRateBpm).label
                        Text(
                            "Live Watch HR: ${watchSig.heartRateBpm.toInt()} bpm ($zoneStr • $stateStr) at ${shortTimeFmt.format(Instant.ofEpochMilli(watchSig.timestampMs))}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            "Live Watch HR: waiting for watch sample...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val wStats = state.watchDailyStats
                    if (wStats != null) {
                        val totalSteps = state.day1SeedSteps + wStats.stepsDaily
                        val stepsLabel = if (state.day1SeedSteps > 0L) {
                            "Steps Today (Watch Core): $totalSteps (+${wStats.stepsDaily} live)"
                        } else {
                            "Steps Today (Watch Core): $totalSteps"
                        }
                        Text(
                            stepsLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        val distKm = "%.2f".format(wStats.distanceMetersDaily / 1000.0)
                        val floorsStr = "%.1f".format(wStats.floorsDaily)
                        val baroVal = wStats.baroPressureHpa
                        val baroStr = if (baroVal != null) " • ${"%.1f".format(baroVal)} hPa" else ""
                        Text("Activity: ${wStats.caloriesDaily.toInt()} kcal • $distKm km • $floorsStr floors • ${wStats.activeMinutes}m active$baroStr")
                        val luxVal = wStats.latestLux
                        val luxStr = if (luxVal != null) " (${luxVal.toInt()} lx now)" else ""
                        Text(
                            "Circadian Light: ${wStats.daylightMinutes}m sun • ${wStats.lateNightLightMinutes}m night light$luxStr",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text("Watch State: ${wStats.activityState}")
                        val watchAvgHr = wStats.avgHrBpm
                        val watchRestHr = wStats.restingHrBpm
                        val watchMinHr = wStats.minHrBpm
                        val watchMaxHr = wStats.maxHrBpm
                        if (watchAvgHr != null || watchRestHr != null) {
                            val avgStr = watchAvgHr?.toInt()?.toString() ?: "?"
                            val restStr = watchRestHr?.toInt()?.toString() ?: "?"
                            val rangeStr = if (watchMinHr != null && watchMaxHr != null) {
                                " (${watchMinHr.toInt()}–${watchMaxHr.toInt()})"
                            } else ""
                            Text("Watch HR Summary: Avg $avgStr • Rest $restStr bpm$rangeStr")
                        }
                        Text(
                            "HR Zones: Fat Burn ${wStats.zoneFatBurnMin}m • Cardio ${wStats.zoneCardioMin}m • Peak ${wStats.zonePeakMin}m",
                            style = MaterialTheme.typography.bodySmall
                        )
                        val watchSleep = wStats.sleepMinutesEstimated
                        if (watchSleep != null) {
                            Text("Sleep (Watch Core): ${watchSleep / 60}h ${watchSleep % 60}m")
                        }
                        val hrvVal = wStats.hrvRmssdMs
                        val skinVal = wStats.skinTempCelsius
                        val spo2Val = wStats.spo2Percent
                        if (hrvVal != null || skinVal != null || spo2Val != null) {
                            val hrvText = hrvVal?.let { "HRV ${it.toInt()} ms" } ?: "HRV —"
                            val tempText = skinVal?.let { "Skin ${"%.1f".format(it)}°C" } ?: "Skin —"
                            val spo2Text = spo2Val?.let { "SpO₂ $it%" } ?: "SpO₂ —"
                            Text(
                                "BioActive: $hrvText • $tempText • $spo2Text",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        val biaBf = wStats.bodyFatPct
                        val biaMuscle = wStats.skeletalMuscleMassKg
                        val biaWater = wStats.bodyWaterKg
                        val biaBmr = wStats.bmrKcal
                        if (biaBf != null || biaMuscle != null) {
                            val bfStr = biaBf?.let { "${"%.1f".format(it)}% BF" } ?: "—"
                            val mStr = biaMuscle?.let { "${"%.1f".format(it)}kg muscle" } ?: "—"
                            val wStr = biaWater?.let { "${"%.1f".format(it)}kg water" } ?: "—"
                            val bmrStr = biaBmr?.let { "$it kcal BMR" } ?: "—"
                            Text(
                                "Watch BIA: $bfStr • $mStr • $wStr • $bmrStr",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else {
                        Text(
                            "Steps & Calories (Watch Core): waiting for Watch Passive sync...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (state.workouts7d.isNotEmpty()) {
                        Text("Recent Watch Workouts:", fontWeight = FontWeight.Medium)
                        state.workouts7d.take(3).forEach { w ->
                            val mins = (w.durationSec / 60L).coerceAtLeast(1L)
                            val hrText = w.avgHrBpm?.let { " • avg ${it.toInt()} bpm" } ?: ""
                            val repsText = if (w.reps > 0) " • ${w.reps} reps" else ""
                            val gpsText = if (w.usedGps) " • GPS" else ""
                            Text(
                                "• ${w.workoutType} (${mins}m • ${w.calories.toInt()} kcal$hrText$repsText$gpsText)",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (hr == null || !hr.hasPermissions) {
                        Text(
                            "Optional Health Connect backup not connected yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (hr?.needsProviderUpdate == true) {
                            OutlinedButton(onClick = onInstallHealthConnect) {
                                Text("Install / Update Health Connect")
                            }
                        } else {
                            OutlinedButton(onClick = onRequestHealthPermissions) {
                                Text("Optional: Link Health Connect")
                            }
                        }
                    } else {
                        val snap = hr.todaySnapshot
                        val hcSleep = snap?.sleepMinutes
                        if (wStats?.sleepMinutesEstimated == null) {
                            val sleepText = hcSleep?.let { "${it / 60}h ${it % 60}m" } ?: "Tracking overnight via watch"
                            val avgSleepText = hr.avgSleepMinutes7d?.let { " (7d avg: ${it / 60}h ${it % 60}m)" } ?: ""
                            Text("Sleep last night: $sleepText$avgSleepText")
                        }
                        val exercises = snap?.exercises.orEmpty()
                        if (exercises.isNotEmpty()) {
                            Text("Today's auto-detected workouts:", fontWeight = FontWeight.Medium)
                            exercises.forEach { ex ->
                                val mins = ((ex.endMs - ex.startMs) / 60_000L).coerceAtLeast(1L)
                                val hrPart = ex.avgHeartRateBpm?.let { " • avg ${it.toInt()} bpm" } ?: ""
                                Text("• ${ex.title} (${mins}m$hrPart)", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Text(
                            "HC Backup — Steps: ${snap?.steps ?: 0} • Resting avg: ${snap?.restingHeartRateBpm?.toInt() ?: "?"} bpm",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Hydration & Body Quick Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Hydration & Body", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Water today: ${state.waterMlToday} / 2500 ml")
                    LinearProgressIndicator(
                        progress = { (state.waterMlToday / 2500f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onAddWater(250) }, modifier = Modifier.weight(1f)) {
                            Text("+250 ml")
                        }
                        OutlinedButton(onClick = { onAddWater(500) }, modifier = Modifier.weight(1f)) {
                            Text("+500 ml")
                        }
                    }
                    val latestWeight = state.weights.firstOrNull()
                    if (latestWeight != null) {
                        val bfStr = latestWeight.bodyFatPct?.let { " • ${"%.1f".format(it)}% body fat" } ?: ""
                        Text(
                            "Latest Weight: ${"%.1f".format(latestWeight.weightKg)} kg$bfStr",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        Text(
                            "Log your weight & body fat in the Health tab.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (showCravingDialog) {
        LogCravingDialog(
            onDismiss = { showCravingDialog = false },
            onSave = { cat, intensity, note, resisted ->
                onLogCraving(cat, intensity, note, resisted)
                showCravingDialog = false
            }
        )
    }
}

@Composable
fun CravingsAndMealsTab(
    state: SteadfastUiState,
    onAddWater: (Int) -> Unit,
    onLogWeight: (Double, Double?, String) -> Unit,
    onUpdateBiaProfile: (Float, Float, Int, Boolean) -> Unit,
    onLogMeal: (String, Boolean) -> Unit,
    onLogCraving: (CravingCategory, Int, String, Boolean) -> Unit
) {
    var mealDesc by remember { mutableStateOf("") }
    var balanced by remember { mutableStateOf(true) }
    var weightInput by remember { mutableStateOf("") }
    var bodyFatInput by remember { mutableStateOf("") }
    var useLbs by remember { mutableStateOf(false) }
    var heightInput by remember(state.biaHeightCm) { mutableStateOf(state.biaHeightCm.toInt().toString()) }
    var ageInput by remember(state.biaAgeYears) { mutableStateOf(state.biaAgeYears.toString()) }
    var isMale by remember(state.biaIsMale) { mutableStateOf(state.biaIsMale) }
    var showCravingDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Hydration Tracker Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Hydration Tracker", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Today: ${state.waterMlToday} / 2500 ml")
                    LinearProgressIndicator(
                        progress = { (state.waterMlToday / 2500f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onAddWater(250) }, modifier = Modifier.weight(1f)) {
                            Text("+250 ml (Cup)")
                        }
                        OutlinedButton(onClick = { onAddWater(500) }, modifier = Modifier.weight(1f)) {
                            Text("+500 ml (Bottle)")
                        }
                    }
                }
            }
        }

        // Body & Weight Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Body & Weight", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = !useLbs, onClick = { useLbs = false }, label = { Text("kg") })
                            FilterChip(selected = useLbs, onClick = { useLbs = true }, label = { Text("lbs") })
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = weightInput,
                            onValueChange = { weightInput = it },
                            label = { Text(if (useLbs) "Weight (lbs)" else "Weight (kg)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = bodyFatInput,
                            onValueChange = { bodyFatInput = it },
                            label = { Text("Body Fat % (opt)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Button(
                        onClick = {
                            val rawVal = weightInput.toDoubleOrNull()
                            if (rawVal != null && rawVal > 0.0) {
                                val kg = if (useLbs) rawVal * 0.45359237 else rawVal
                                val bf = bodyFatInput.toDoubleOrNull()
                                onLogWeight(kg, bf, "")
                                weightInput = ""
                                bodyFatInput = ""
                            }
                        },
                        enabled = weightInput.toDoubleOrNull()?.let { it > 0.0 } == true
                    ) {
                        Text("Save Weight")
                    }
                    val biaStats = state.watchDailyStats
                    val biaBfVal = biaStats?.bodyFatPct
                    if (biaBfVal != null) {
                        val mStr = biaStats.skeletalMuscleMassKg?.let { "${"%.1f".format(it)}kg muscle" } ?: "—"
                        val wStr = biaStats.bodyWaterKg?.let { "${"%.1f".format(it)}kg water" } ?: "—"
                        val bmrStr = biaStats.bmrKcal?.let { "$it kcal BMR" } ?: "—"
                        Text(
                            "Latest Watch BIA: ${"%.1f".format(biaBfVal)}% BF • $mStr • $wStr • $bmrStr",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    HorizontalDivider()
                    Text("Watch BIA Profile (used for body-comp scan)", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = heightInput,
                            onValueChange = { heightInput = it },
                            label = { Text("Height cm") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = ageInput,
                            onValueChange = { ageInput = it },
                            label = { Text("Age") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = isMale,
                            onClick = { isMale = !isMale },
                            label = { Text(if (isMale) "Male" else "Female") }
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val h = heightInput.toFloatOrNull() ?: state.biaHeightCm
                            val a = ageInput.toIntOrNull() ?: state.biaAgeYears
                            onUpdateBiaProfile(h, state.biaWeightKg, a, isMale)
                        }
                    ) {
                        Text("Sync BIA Profile to Watch")
                    }
                    state.weights.take(3).forEach { w ->
                        val displayVal = if (useLbs) "%.1f lbs".format(w.weightKg / 0.45359237) else "%.1f kg".format(w.weightKg)
                        val bfStr = w.bodyFatPct?.let { " • ${"%.1f".format(it)}% BF" } ?: ""
                        Text(
                            "${shortTimeFmt.format(Instant.ofEpochMilli(w.timestampMs))}: $displayVal$bfStr",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Balanced Meal Check-In", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Steady protein + fiber meals blunt afternoon/late-night sugar cravings.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = mealDesc,
                        onValueChange = { mealDesc = it },
                        label = { Text("What did you eat? (e.g., Chicken, rice & veggies)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = balanced, onCheckedChange = { balanced = it })
                        Text("Balanced whole-food meal (no added sugar)")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                onLogMeal(mealDesc, balanced)
                                mealDesc = ""
                            },
                            enabled = mealDesc.isNotBlank()
                        ) { Text("Save Meal") }
                        OutlinedButton(onClick = { showCravingDialog = true }) {
                            Text("Log Craving")
                        }
                    }
                }
            }
        }

        item {
            Text("Recent Cravings (7d)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (state.cravings7d.isEmpty()) {
            item { Text("No cravings logged yet in the last 7 days.") }
        } else {
            items(state.cravings7d) { c ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "${c.category.label} • Intensity ${c.intensity}/5 • ${if (c.resisted) "Resisted" else "Slipped"}",
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(shortTimeFmt.format(Instant.ofEpochMilli(c.timestampMs)), style = MaterialTheme.typography.bodySmall)
                        if (c.triggerNote.isNotBlank()) Text("Trigger: ${c.triggerNote}")
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(4.dp))
            Text("Watch Workouts (7d)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (state.workouts7d.isEmpty()) {
            item { Text("No workouts recorded on the watch yet. Start Walk/Run/Strength on your Galaxy Watch 7.") }
        } else {
            items(state.workouts7d) { w ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        val mins = (w.durationSec / 60L).coerceAtLeast(1L)
                        val hrStr = w.avgHrBpm?.let { " • avg ${it.toInt()} bpm" } ?: ""
                        val repsStr = if (w.reps > 0) " • ${w.reps} reps" else ""
                        val gpsStr = if (w.usedGps) " • GPS" else ""
                        Text("${w.workoutType} • ${mins}m • ${w.calories.toInt()} kcal$hrStr$repsStr$gpsStr", fontWeight = FontWeight.SemiBold)
                        Text(
                            "${shortTimeFmt.format(Instant.ofEpochMilli(w.startMs))} • ${w.steps} steps • ${"%.2f".format(w.distanceMeters / 1000.0)} km",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(4.dp))
            Text("Meals (24h)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        items(state.meals24h) { m ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(m.description, fontWeight = FontWeight.Medium)
                    Text(
                        "${shortTimeFmt.format(Instant.ofEpochMilli(m.timestampMs))} • ${if (m.balancedMeal) "Balanced" else "Snack/Other"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }

    if (showCravingDialog) {
        LogCravingDialog(
            onDismiss = { showCravingDialog = false },
            onSave = { cat, intensity, note, resisted ->
                onLogCraving(cat, intensity, note, resisted)
                showCravingDialog = false
            }
        )
    }
}

@Composable
fun AiCoachTab(
    state: SteadfastUiState,
    onUpdateApiKey: (String) -> Unit,
    onAskGemini: () -> Unit,
    onUpdateExportOptions: (com.steadfast.app.ai.ShareExportOptions) -> Unit,
    onShareToExternalAi: () -> Unit
) {
    var apiKeyDraft by remember(state.geminiApiKey) { mutableStateOf(state.geminiApiKey) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Gemini AI Coach (Free Tier)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Sends only aggregated sleep, activity, meal steadiness, and craving-hour summaries (no raw notes).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = apiKeyDraft,
                        onValueChange = {
                            apiKeyDraft = it
                            onUpdateApiKey(it)
                        },
                        label = { Text("Gemini API Key (saved locally)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = onAskGemini,
                        enabled = !state.geminiLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.geminiLoading) "Analyzing Patterns..." else "Get Today's Gemini Coaching")
                    }
                    if (state.geminiLoading) {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                    }
                    if (state.geminiResponse.isNotBlank()) {
                        Text(state.geminiResponse, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Send to Free ChatGPT / Claude App", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Choose exactly what goes into each export:", style = MaterialTheme.typography.bodySmall)
                    ExportCheckbox("Include Sleep, Steps & HR summary", state.exportOptions.includeHealthSummary) {
                        onUpdateExportOptions(state.exportOptions.copy(includeHealthSummary = it))
                    }
                    ExportCheckbox("Include Craving timing & counts", state.exportOptions.includeCravingPatterns) {
                        onUpdateExportOptions(state.exportOptions.copy(includeCravingPatterns = it))
                    }
                    ExportCheckbox("Include Meal steadiness (24h)", state.exportOptions.includeMealSteadiness) {
                        onUpdateExportOptions(state.exportOptions.copy(includeMealSteadiness = it))
                    }
                    ExportCheckbox("Include raw trigger notes", state.exportOptions.includeRawTriggerNotes) {
                        onUpdateExportOptions(state.exportOptions.copy(includeRawTriggerNotes = it))
                    }
                    OutlinedButton(onClick = onShareToExternalAi, modifier = Modifier.fillMaxWidth()) {
                        Text("Share Summary to AI App")
                    }
                }
            }
        }
    }
}

@Composable
fun ShieldTab(
    state: SteadfastUiState,
    onToggleVpn: (Boolean) -> Unit,
    onRequestUnlock: () -> Unit,
    onCancelUnlock: () -> Unit,
    onAddDomain: (String) -> Unit,
    onRemoveDomain: (String) -> Boolean,
    onToggleDeliveryGuard: (Boolean) -> Unit,
    onOpenDeviceAdminSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    var domainInput by remember { mutableStateOf("") }
    var lockFeedback by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (lockFeedback != null) {
            item {
                Text(lockFeedback!!, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("DNS Content Shield", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Local VPN DNS filter + Cloudflare Family (1.1.1.3) + SafeSearch + DoH bypass block.")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (state.vpnActive) "VPN Shield Enabled" else "VPN Shield Off")
                        Switch(
                            checked = state.vpnActive,
                            onCheckedChange = { wantEnable ->
                                if (!wantEnable && state.unlockState != UnlockState.UNLOCK_WINDOW_OPEN) {
                                    lockFeedback = "Cannot turn off DNS Shield while LOCKED. Start the 48h unlock countdown first."
                                } else {
                                    lockFeedback = null
                                    onToggleVpn(wantEnable)
                                }
                            }
                        )
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("48-Hour Delayed Unlock", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("State: ${state.unlockState}", fontWeight = FontWeight.SemiBold)
                    if (state.unlockState != UnlockState.LOCKED) {
                        Text("Remaining: ${formatDurationMs(state.unlockRemainingMs)}")
                    }
                    if (state.risk.tier == RiskTier.HIGH || state.risk.tier == RiskTier.CRITICAL) {
                        Text(
                            "High Risk active: unlock countdown is paused until risk drops.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    when (state.unlockState) {
                        UnlockState.LOCKED -> {
                            OutlinedButton(onClick = onRequestUnlock, modifier = Modifier.fillMaxWidth()) {
                                Text("Request Unlock (Starts 48h Countdown)")
                            }
                        }
                        UnlockState.COUNTDOWN, UnlockState.UNLOCK_WINDOW_OPEN -> {
                            Button(
                                onClick = onCancelUnlock,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Cancel Unlock & Re-Lock Immediately")
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Custom Extra-Blocklist", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Additions apply immediately. Removals require the 15-min unlock window.", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = domainInput,
                            onValueChange = { domainInput = it },
                            label = { Text("e.g. reddit.com or ubereats.com") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                onAddDomain(domainInput)
                                domainInput = ""
                                lockFeedback = null
                            },
                            enabled = domainInput.isNotBlank()
                        ) { Text("Block") }
                    }
                    state.customDomains.sorted().forEach { d ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(d)
                            TextButton(onClick = {
                                if (!onRemoveDomain(d)) {
                                    lockFeedback = "Cannot remove $d while LOCKED."
                                } else {
                                    lockFeedback = null
                                }
                            }) { Text("Remove") }
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Hardening & Delivery App Guard", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Pause delivery apps at High Risk", modifier = Modifier.weight(1f))
                        Switch(checked = state.pauseDeliveryOnHighRisk, onCheckedChange = onToggleDeliveryGuard)
                    }
                    OutlinedButton(onClick = onOpenDeviceAdminSettings, modifier = Modifier.fillMaxWidth()) {
                        Text("Enable Device Admin (Uninstall Deterrence)")
                    }
                    OutlinedButton(onClick = onOpenAccessibilitySettings, modifier = Modifier.fillMaxWidth()) {
                        Text("Enable Accessibility Delivery & Settings Guard")
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportCheckbox(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label)
    }
}

@Composable
private fun LogCravingDialog(
    onDismiss: () -> Unit,
    onSave: (CravingCategory, Int, String, Boolean) -> Unit
) {
    var category by remember { mutableStateOf(CravingCategory.SUGAR) }
    var intensity by remember { mutableFloatStateOf(3f) }
    var note by remember { mutableStateOf("") }
    var resisted by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Craving") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CravingCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.name.replace("_", " ")) }
                        )
                    }
                }
                Text("Intensity: ${intensity.toInt()}/5")
                Slider(value = intensity, onValueChange = { intensity = it }, valueRange = 1f..5f, steps = 3)
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("What triggered it? (stress, bored, tired...)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = resisted, onCheckedChange = { resisted = it })
                    Text("I resisted it (keep streak)")
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(category, intensity.toInt(), note, resisted) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun LogsTab(
    state: SteadfastUiState,
    onRefreshLogs: () -> Unit,
    onRunWatchDiagnostics: () -> Unit,
    onCopyLogs: () -> Unit,
    onShareLogs: () -> Unit,
    onClearLogs: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Bug & Sync Logger", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Captures Health Connect step sources, HR sync timing, Wear OS watch connections, VPN rules, and crash stack traces.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onRunWatchDiagnostics, modifier = Modifier.weight(1f)) {
                            Text("Test Watch Link")
                        }
                        OutlinedButton(onClick = onRefreshLogs) {
                            Text("Refresh")
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onCopyLogs, modifier = Modifier.weight(1f)) {
                            Text("Copy")
                        }
                        OutlinedButton(onClick = onShareLogs, modifier = Modifier.weight(1f)) {
                            Text("Share")
                        }
                        TextButton(onClick = onClearLogs) {
                            Text("Clear")
                        }
                    }
                }
            }
        }

        if (state.logLines.isEmpty()) {
            item {
                Text("No logs recorded yet. Tap Refresh Health & Watch or Test Watch Link.")
            }
        } else {
            items(state.logLines) { line ->
                val textColor = when {
                    "[E/" in line -> MaterialTheme.colorScheme.error
                    "[W/" in line -> Color(0xFFB26A00)
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Text(
                    text = line,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = textColor
                )
            }
        }
    }
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = TimeUnit.SECONDS.toHours(totalSec)
    val m = TimeUnit.SECONDS.toMinutes(totalSec) % 60
    val s = totalSec % 60
    return "%02dh %02dm %02ds".format(h, m, s)
}
