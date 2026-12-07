package com.steadfast.app

import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.health.connect.client.PermissionController
import com.steadfast.app.guard.DeliveryGuardAccessibilityService
import com.steadfast.app.guard.SteadfastDeviceAdminReceiver
import com.steadfast.app.ui.AiCoachTab
import com.steadfast.app.ui.CravingsAndMealsTab
import com.steadfast.app.ui.DashboardTab
import com.steadfast.app.ui.LogsTab
import com.steadfast.app.ui.ShieldTab
import com.steadfast.app.ui.SteadfastViewModel
import com.steadfast.app.vpn.SteadfastVpnService

private val SteadfastDarkColors = darkColorScheme(
    primary = Color(0xFFFFFFFF),
    onPrimary = Color(0xFF0B0C0F),
    primaryContainer = Color(0xFF232732),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFFA78BFA),
    onSecondary = Color(0xFF0B0C0F),
    secondaryContainer = Color(0xFF1F232C),
    onSecondaryContainer = Color(0xFFF3F4F6),
    background = Color(0xFF0B0C0F),
    onBackground = Color(0xFFF3F4F6),
    surface = Color(0xFF14161B),
    onSurface = Color(0xFFF3F4F6),
    surfaceVariant = Color(0xFF1C1F26),
    onSurfaceVariant = Color(0xFF9CA3AF),
    outline = Color(0xFF282C36),
    error = Color(0xFFF87171),
    errorContainer = Color(0xFF45161B),
    onErrorContainer = Color(0xFFFECACA)
)

class MainActivity : ComponentActivity() {

    private val viewModel: SteadfastViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleGuardIntent(intent)

        setContent {
            MaterialTheme(colorScheme = SteadfastDarkColors) {
                val state by viewModel.uiState.collectAsState()

                val healthPermLauncher = rememberLauncherForActivityResult(
                    contract = PermissionController.createRequestPermissionResultContract()
                ) {
                    viewModel.refreshAll()
                }

                val vpnPrepLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    if (result.resultCode == RESULT_OK) {
                        startVpnService()
                    }
                }

                Scaffold(
                    containerColor = Color(0xFF0B0C0F),
                    bottomBar = {
                        val navColors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Color(0xFF0B0C0F),
                            selectedTextColor = Color(0xFFFFFFFF),
                            indicatorColor = Color(0xFFFFFFFF),
                            unselectedIconColor = Color(0xFF71717A),
                            unselectedTextColor = Color(0xFF71717A)
                        )
                        NavigationBar(containerColor = Color(0xFF0F1115)) {
                            NavigationBarItem(
                                selected = state.selectedTab == 0,
                                onClick = { viewModel.selectTab(0) },
                                icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                                label = { Text("Hub") },
                                colors = navColors
                            )
                            NavigationBarItem(
                                selected = state.selectedTab == 1,
                                onClick = { viewModel.selectTab(1) },
                                icon = { Icon(Icons.Default.List, contentDescription = "Health") },
                                label = { Text("Health") },
                                colors = navColors
                            )
                            NavigationBarItem(
                                selected = state.selectedTab == 2,
                                onClick = { viewModel.selectTab(2) },
                                icon = { Icon(Icons.Default.AutoAwesome, contentDescription = "AI") },
                                label = { Text("Coach") },
                                colors = navColors
                            )
                            NavigationBarItem(
                                selected = state.selectedTab == 3,
                                onClick = { viewModel.selectTab(3) },
                                icon = { Icon(Icons.Default.Security, contentDescription = "Shield") },
                                label = { Text("Shield") },
                                colors = navColors
                            )
                            NavigationBarItem(
                                selected = state.selectedTab == 4,
                                onClick = { viewModel.selectTab(4) },
                                icon = { Icon(Icons.Default.BugReport, contentDescription = "Logs") },
                                label = { Text("Logs") },
                                colors = navColors
                            )
                        }
                    }
                ) { innerPadding ->
                    Box(Modifier.padding(innerPadding)) {
                        when (state.selectedTab) {
                            0 -> DashboardTab(
                                state = state,
                                onRequestHealthPermissions = {
                                    healthPermLauncher.launch(viewModel.healthRepo.requiredPermissions)
                                },
                                onOpenHealthConnect = {
                                    runCatching { startActivity(viewModel.healthRepo.buildOpenHealthConnectIntent()) }
                                },
                                onInstallHealthConnect = {
                                    runCatching { startActivity(viewModel.healthRepo.buildInstallHealthConnectIntent()) }
                                },
                                onRefreshHealth = { viewModel.refreshAll() },
                                onAddWater = viewModel::addWater,
                                onLogCraving = viewModel::logCraving,
                                onStartUrgeSurf = viewModel::startUrgeSurfing,
                                onStopUrgeSurf = viewModel::stopUrgeSurfing
                            )
                            1 -> CravingsAndMealsTab(
                                state = state,
                                onAddWater = viewModel::addWater,
                                onLogWeight = viewModel::logWeight,
                                onUpdateBiaProfile = viewModel::updateBiaProfile,
                                onLogMeal = viewModel::logMeal,
                                onLogCraving = viewModel::logCraving
                            )
                            2 -> AiCoachTab(
                                state = state,
                                onUpdateApiKey = viewModel::updateGeminiApiKey,
                                onAskGemini = viewModel::askGeminiCoach,
                                onUpdateExportOptions = viewModel::updateExportOptions,
                                onShareToExternalAi = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, viewModel.buildSharePrompt())
                                    }
                                    startActivity(Intent.createChooser(shareIntent, "Send Summary to AI"))
                                }
                            )
                            3 -> ShieldTab(
                                state = state,
                                onToggleVpn = { enable ->
                                    if (enable) {
                                        val prep = VpnService.prepare(this@MainActivity)
                                        if (prep != null) {
                                            vpnPrepLauncher.launch(prep)
                                        } else {
                                            startVpnService()
                                        }
                                    } else {
                                        stopVpnService()
                                    }
                                },
                                onRequestUnlock = viewModel::requestUnlock,
                                onCancelUnlock = viewModel::cancelUnlock,
                                onAddDomain = viewModel::addBlockedDomain,
                                onRemoveDomain = viewModel::removeBlockedDomain,
                                onToggleDeliveryGuard = viewModel::setPauseDeliveryOnHighRisk,
                                onOpenDeviceAdminSettings = {
                                    val comp = ComponentName(this@MainActivity, SteadfastDeviceAdminReceiver::class.java)
                                    val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                                        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, comp)
                                        putExtra(
                                            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                                            "Protects Steadfast from impulsive uninstall during craving waves."
                                        )
                                    }
                                    startActivity(intent)
                                },
                                onOpenAccessibilitySettings = {
                                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }
                            )
                            4 -> LogsTab(
                                state = state,
                                onRefreshLogs = viewModel::refreshLogs,
                                onRunWatchDiagnostics = viewModel::runWatchDiagnostics,
                                onPullWatchLogs = viewModel::pullWatchLogs,
                                onClearWatchLogs = viewModel::clearWatchLogs,
                                onCopyWatchLogs = {
                                    val cm = getSystemService(ClipboardManager::class.java)
                                    cm.setPrimaryClip(ClipData.newPlainText("Steadfast Watch Logs", viewModel.getWatchLogsText()))
                                    Toast.makeText(this@MainActivity, "Watch logs copied", Toast.LENGTH_SHORT).show()
                                },
                                onCopyLogs = {
                                    val cm = getSystemService(ClipboardManager::class.java)
                                    cm.setPrimaryClip(ClipData.newPlainText("Steadfast Logs", viewModel.getFullLogsText()))
                                    Toast.makeText(this@MainActivity, "Logs copied", Toast.LENGTH_SHORT).show()
                                },
                                onShareLogs = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, viewModel.getFullLogsText())
                                    }
                                    startActivity(Intent.createChooser(shareIntent, "Share Steadfast Logs"))
                                },
                                onClearLogs = viewModel::clearLogs
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleGuardIntent(intent)
    }

    private fun handleGuardIntent(intent: Intent?) {
        val reason = intent?.getStringExtra(DeliveryGuardAccessibilityService.EXTRA_GUARD_REASON)
        if (!reason.isNullOrBlank()) {
            viewModel.showGuardBanner(reason)
        }
    }

    private fun startVpnService() {
        viewModel.setVpnActiveFlag(true)
        startForegroundService(
            Intent(this, SteadfastVpnService::class.java).apply {
                action = SteadfastVpnService.ACTION_START
            }
        )
    }

    private fun stopVpnService() {
        viewModel.setVpnActiveFlag(false)
        startService(
            Intent(this, SteadfastVpnService::class.java).apply {
                action = SteadfastVpnService.ACTION_STOP
            }
        )
    }
}
