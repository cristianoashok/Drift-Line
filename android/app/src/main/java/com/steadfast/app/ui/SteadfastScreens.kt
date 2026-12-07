package com.steadfast.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
    val pulseTransition = rememberInfiniteTransition(label = "orbPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (state.isRefreshingHealth) 650 else 1800),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orbAlpha"
    )
    val cardBorder = BorderStroke(1.dp, Color(0xFF262A34))
    val darkTileBg = Color(0xFF15171C)
    val watchSig = state.latestWatchSignal
    val wStats = state.watchDailyStats
    val watchOnline = watchSig != null || wStats != null

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0C0F))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (state.guardBanner != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF45161B)),
                    border = BorderStroke(1.dp, Color(0xFF991B1B)),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = state.guardBanner,
                        modifier = Modifier.padding(14.dp),
                        color = Color(0xFFFECACA),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Top minimal status bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = darkTileBg,
                    shape = RoundedCornerShape(50),
                    border = cardBorder
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (watchOnline) Color(0xFF10B981) else Color(0xFFF59E0B))
                        )
                        Text(
                            text = if (watchOnline) "Watch 7 • Live" else "Watch 7 • Standby",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Surface(
                    onClick = { if (!state.isRefreshingHealth) onRefreshHealth() },
                    color = Color(0xFF1C1F26),
                    shape = RoundedCornerShape(50),
                    border = cardBorder
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (state.isRefreshingHealth) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Text("Syncing", style = MaterialTheme.typography.labelLarge, color = Color.White)
                        } else {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(15.dp), tint = Color.White)
                            Text("Sync", style = MaterialTheme.typography.labelLarge, color = Color.White)
                        }
                    }
                }
            }
        }

        // Glowing Hero Orb (Readiness + Live Pulse + Tap to Sync)
        item {
            val riskTint = when (state.risk.tier) {
                RiskTier.LOW -> Color(0xFF10B981)
                RiskTier.ELEVATED -> Color(0xFFF59E0B)
                RiskTier.HIGH -> Color(0xFFF97316)
                RiskTier.CRITICAL -> Color(0xFFEF4444)
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(214.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    Color(0xFF232836).copy(alpha = pulseAlpha),
                                    Color(0xFF111318),
                                    Color(0xFF0B0C0F)
                                )
                            )
                        )
                        .border(
                            width = 1.5.dp,
                            brush = Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.28f),
                                    Color(0xFF282C36)
                                )
                            ),
                            shape = CircleShape
                        )
                        .clickable(enabled = !state.isRefreshingHealth) { onRefreshHealth() }
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(20.dp)
                    ) {
                        Text(
                            text = "Readiness ${state.readiness.score}/100 • ${state.readiness.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF9CA3AF)
                        )
                        if (state.isRefreshingHealth) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                                color = Color.White
                            )
                            Text(
                                text = "Syncing Watch...",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        } else {
                            Text(
                                text = if (watchSig != null) "${watchSig.heartRateBpm.toInt()} bpm" else "Tap to sync",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                            val sub = if (watchSig != null) {
                                val zone = HealthMath.classifyHrZone(watchSig.heartRateBpm).label
                                val mov = if (watchSig.isMovingOrExercising) "Active" else "Resting"
                                "$zone • $mov"
                            } else {
                                "Pull live Watch 7 sensors"
                            }
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFD1D5DB)
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(8.dp, 16.dp, 12.dp, 18.dp, 9.dp).forEachIndexed { idx, h ->
                                val barScale = if (state.isRefreshingHealth || watchSig != null) {
                                    if (idx % 2 == 0) pulseAlpha else 1.05f - pulseAlpha * 0.4f
                                } else 0.45f
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(h * barScale.coerceIn(0.4f, 1.1f))
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color.White.copy(alpha = 0.85f))
                                )
                            }
                        }
                    }
                }
                Surface(
                    color = riskTint.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, riskTint.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = "Risk: ${state.risk.tier} (${state.risk.score}/100)" +
                            if (state.risk.factors.isNotEmpty()) " • ${state.risk.factors.first()}" else " • Balanced",
                        style = MaterialTheme.typography.labelMedium,
                        color = riskTint,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Running Urge Surfing Banner (when active)
        if (state.urgeSurfRemainingSec > 0) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1D1A2B)),
                    border = BorderStroke(1.dp, Color(0xFF7C3AED)),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Urge Surfing • ${state.urgeSurfRemainingSec}s", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("4s in • 6s out", style = MaterialTheme.typography.bodySmall, color = Color(0xFFC4B5FD))
                        }
                        LinearProgressIndicator(
                            progress = { ((90 - state.urgeSurfRemainingSec) / 90f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            color = Color(0xFFA78BFA),
                            trackColor = Color(0xFF2E2942)
                        )
                        OutlinedButton(onClick = onStopUrgeSurf, modifier = Modifier.fillMaxWidth()) {
                            Text("End Timer Early")
                        }
                    }
                }
            }
        }

        // Section Header: Explore
        item {
            Text(
                text = "Explore",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }

        // Row 1: Heart & HRV | Activity & Baro
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val hrHead = watchSig?.let { "${it.heartRateBpm.toInt()} bpm" }
                    ?: wStats?.avgHrBpm?.let { "${it.toInt()} avg" } ?: "—"
                val hrvTxt = wStats?.hrvRmssdMs?.let { "${it.toInt()} ms HRV" } ?: "HRV syncing"
                val restTxt = wStats?.restingHrBpm?.let { "Rest ${it.toInt()}" } ?: "Rest —"
                DarkMetricTile(
                    title = "Heart & HRV",
                    headline = hrHead,
                    subtitle = "$restTxt • $hrvTxt\nZones ${wStats?.zoneFatBurnMin ?: 0}/${wStats?.zoneCardioMin ?: 0}/${wStats?.zonePeakMin ?: 0}m",
                    badgeColor = Color(0xFFE11D48),
                    icon = Icons.Default.Favorite,
                    modifier = Modifier.weight(1f)
                )

                val totalSteps = if (wStats != null) state.day1SeedSteps + wStats.stepsDaily else 0L
                val distKm = "%.2f".format((wStats?.distanceMetersDaily ?: 0.0) / 1000.0)
                val baroTxt = wStats?.baroPressureHpa?.let { "${it.toInt()} hPa" } ?: "—"
                DarkMetricTile(
                    title = "Activity & Baro",
                    headline = if (wStats != null) "$totalSteps" else "—",
                    subtitle = "${wStats?.caloriesDaily?.toInt() ?: 0} kcal • $distKm km\n${"%.1f".format(wStats?.floorsDaily ?: 0.0)} flr • $baroTxt",
                    badgeColor = Color(0xFF10B981),
                    icon = Icons.Default.DirectionsWalk,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Row 2: Sleep & Light | BioActive & BIA
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val sleepMin = wStats?.sleepMinutesEstimated ?: state.healthResult?.todaySnapshot?.sleepMinutes
                val sleepHead = sleepMin?.let { "${it / 60}h ${it % 60}m" } ?: "Overnight"
                val luxNow = wStats?.latestLux?.let { "${it.toInt()} lx" } ?: "—"
                DarkMetricTile(
                    title = "Sleep & Light",
                    headline = sleepHead,
                    subtitle = "Sun ${wStats?.daylightMinutes ?: 0}m • Night ${wStats?.lateNightLightMinutes ?: 0}m\nAmbient: $luxNow",
                    badgeColor = Color(0xFF6366F1),
                    icon = Icons.Default.Nightlight,
                    modifier = Modifier.weight(1f)
                )

                val tempTxt = wStats?.skinTempCelsius?.let { "${"%.1f".format(it)}°C" } ?: "—"
                val spo2Txt = wStats?.spo2Percent?.let { "$it%" } ?: "—"
                val bfTxt = wStats?.bodyFatPct?.let { "${"%.1f".format(it)}% BF" } ?: "Scan BIA"
                DarkMetricTile(
                    title = "BioActive & BIA",
                    headline = if (wStats?.bodyFatPct != null) bfTxt else tempTxt,
                    subtitle = "Skin $tempTxt • SpO₂ $spo2Txt\nMuscle ${wStats?.skeletalMuscleMassKg?.let { "${"%.1f".format(it)}kg" } ?: "—"}",
                    badgeColor = Color(0xFF0EA5E9),
                    icon = Icons.Default.MonitorHeart,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Row 3: Streaks | Hydration (tap +250ml)
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DarkMetricTile(
                    title = "Streaks",
                    headline = "${state.streak.pornFreeDays}d / ${state.streak.sugarFreeDays}d",
                    subtitle = if (state.streak.pornFreeDays in 7..14 || state.streak.sugarFreeDays in 7..14) {
                        "Porn-free / Sugar-free\nWeek-2 peak window"
                    } else {
                        "Porn-free / Sugar-free\nSteady momentum"
                    },
                    badgeColor = Color(0xFFF59E0B),
                    icon = Icons.Default.LocalFireDepartment,
                    modifier = Modifier.weight(1f)
                )

                DarkMetricTile(
                    title = "Hydration",
                    headline = "${state.waterMlToday} ml",
                    subtitle = "Goal 2500 ml\nTap tile for +250 ml",
                    badgeColor = Color(0xFF8B5CF6),
                    icon = Icons.Default.WaterDrop,
                    onClick = { onAddWater(250) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Quick Actions Row
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = darkTileBg),
                border = cardBorder,
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF7C3AED)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Bolt, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        }
                        Text("Quick Actions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { showCravingDialog = true }, modifier = Modifier.weight(1f)) {
                            Text("Log Craving", maxLines = 1)
                        }
                        OutlinedButton(onClick = onStartUrgeSurf, modifier = Modifier.weight(1f), enabled = state.urgeSurfRemainingSec == 0) {
                            Text("90s Surf", maxLines = 1)
                        }
                        OutlinedButton(onClick = onOpenHealthConnect) {
                            Text("HC", maxLines = 1)
                        }
                    }
                }
            }
        }

        // Workouts & Optional Health Connect Status
        item {
            val hr = state.healthResult
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = darkTileBg),
                border = cardBorder,
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Workouts & Recovery", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
                    state.readiness.highlights.take(3).forEach { h ->
                        Text("• $h", style = MaterialTheme.typography.bodySmall, color = Color(0xFFD1D5DB))
                    }
                    if (state.workouts7d.isNotEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = Color(0xFF262A34))
                        state.workouts7d.take(3).forEach { w ->
                            val mins = (w.durationSec / 60L).coerceAtLeast(1L)
                            val hrText = w.avgHrBpm?.let { " • ${it.toInt()} bpm" } ?: ""
                            val repsText = if (w.reps > 0) " • ${w.reps} reps" else ""
                            val gpsText = if (w.usedGps) " • GPS" else ""
                            Text(
                                "• ${w.workoutType} (${mins}m • ${w.calories.toInt()} kcal$hrText$repsText$gpsText)",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White
                            )
                        }
                    } else {
                        Text(
                            "No watch workouts recorded yet. Start Walk, Run, Strength, or Bike on your Watch 7.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF9CA3AF)
                        )
                    }
                    if (hr == null || !hr.hasPermissions) {
                        if (hr?.needsProviderUpdate == true) {
                            OutlinedButton(onClick = onInstallHealthConnect) {
                                Text("Install / Update Health Connect")
                            }
                        } else {
                            OutlinedButton(onClick = onRequestHealthPermissions) {
                                Text("Optional: Link Health Connect")
                            }
                        }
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
    onPullWatchLogs: () -> Unit,
    onClearWatchLogs: () -> Unit,
    onCopyWatchLogs: () -> Unit,
    onCopyLogs: () -> Unit,
    onShareLogs: () -> Unit,
    onClearLogs: () -> Unit
) {
    var showWatchLogs by remember { mutableStateOf(true) }
    val activeLines = if (showWatchLogs) state.watchLogLines else state.logLines

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF15171C)),
                border = BorderStroke(1.dp, Color(0xFF262A34)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Watch 7 Logs (BioActive / BIA)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(
                        "Tap Clear Watch before testing BIA on your watch, then Pull Watch Logs and Copy Watch to paste here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9CA3AF)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                showWatchLogs = true
                                onPullWatchLogs()
                            },
                            enabled = !state.isPullingWatchLogs,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (state.isPullingWatchLogs) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.Black
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Pulling...")
                            } else {
                                Text("Pull Watch Logs")
                            }
                        }
                        OutlinedButton(onClick = onCopyWatchLogs) {
                            Text("Copy Watch")
                        }
                        TextButton(onClick = onClearWatchLogs) {
                            Text("Clear")
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF15171C)),
                border = BorderStroke(1.dp, Color(0xFF262A34)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Phone Logger & Diagnostics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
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
                            Text("Copy All")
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

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = showWatchLogs,
                    onClick = { showWatchLogs = true },
                    label = { Text("Watch 7 (${state.watchLogLines.size})") }
                )
                FilterChip(
                    selected = !showWatchLogs,
                    onClick = { showWatchLogs = false },
                    label = { Text("Phone (${state.logLines.size})") }
                )
            }
        }

        if (activeLines.isEmpty()) {
            item {
                Text(
                    if (showWatchLogs) {
                        "No Watch 7 logs pulled yet. Tap Pull Watch Logs above."
                    } else {
                        "No phone logs recorded yet. Tap Test Watch Link."
                    },
                    color = Color(0xFF9CA3AF)
                )
            }
        } else {
            items(activeLines) { line ->
                val textColor = when {
                    "[E/" in line -> MaterialTheme.colorScheme.error
                    "[W/" in line -> Color(0xFFFBBF24)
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

@Composable
private fun DarkMetricTile(
    title: String,
    headline: String,
    subtitle: String,
    badgeColor: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Card(
        modifier = modifier.then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF15171C)),
        border = BorderStroke(1.dp, Color(0xFF262A34)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(badgeColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = Color.White,
                    modifier = Modifier.size(17.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
            Text(
                text = headline,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF9CA3AF),
                lineHeight = 16.sp
            )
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
