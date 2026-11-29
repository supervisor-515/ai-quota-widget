package com.quotapulse.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quotapulse.app.ui.AntigravityQuickInputDialog
import com.quotapulse.app.ui.ConnectionsScreen
import com.quotapulse.app.ui.DashboardScreen
import com.quotapulse.app.ui.MainViewModel
import com.quotapulse.app.ui.PreferencesScreen
import com.quotapulse.app.ui.WebLoginActivity
import com.quotapulse.app.service.ViveCodingService
import com.quotapulse.app.ui.standby.ViveStandbyActivity
import com.quotapulse.app.ui.theme.GeminiColor
import com.quotapulse.app.ui.theme.TextMuted
import androidx.compose.material3.NavigationBarItemDefaults
import com.quotapulse.app.ui.theme.CardSurface
import com.quotapulse.app.ui.theme.DarkBg
import com.quotapulse.app.ui.theme.QuotaPulseTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            QuotaPulseTheme {
                val vm: MainViewModel = viewModel()
                val context = LocalContext.current

                val snapshot by vm.snapshot.collectAsState()
                val settings by vm.settings.collectAsState()
                val isRefreshing by vm.isRefreshing.collectAsState()
                val statusMessage by vm.statusMessage.collectAsState()
                val bridgeTestResult by vm.bridgeTestResult.collectAsState()
                val credentials by vm.credentials.collectAsState()
                val codexOAuthPending by vm.codexOAuthPending.collectAsState()
                val isScanningLan by vm.isScanningLan.collectAsState()
                val discoveredBridges by vm.discoveredBridges.collectAsState()
                val viveEndsAtMs by vm.viveEndsAtMs.collectAsState()

                val nowForVive = System.currentTimeMillis()
                val viveActive = viveEndsAtMs > nowForVive
                val viveRemainingLabel = if (viveActive) {
                    ViveCodingService.formatRemainingMinutes(
                        ((viveEndsAtMs - nowForVive + 59_999L) / 60_000L).coerceAtLeast(1L)
                    )
                } else {
                    null
                }

                var selectedTab by rememberSaveable { mutableIntStateOf(0) }
                var hasNotifPerm by remember { mutableStateOf(vm.hasNotificationPermission()) }
                var showAgyDialog by remember { mutableStateOf(false) }
                val snackbarHostState = remember { SnackbarHostState() }

                val notifPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    hasNotifPerm = granted || vm.hasNotificationPermission()
                }

                val webLoginLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { res ->
                    vm.reloadCredentialStatus()
                    if (res.resultCode == RESULT_OK) {
                        vm.refreshNow()
                    }
                }

                LaunchedEffect(statusMessage) {
                    val msg = statusMessage ?: return@LaunchedEffect
                    snackbarHostState.showSnackbar(msg)
                    vm.clearStatusMessage()
                }

                if (showAgyDialog) {
                    AntigravityQuickInputDialog(
                        onDismiss = { showAgyDialog = false },
                        onApplyPaste = { text, isRem -> vm.applyAntigravityPaste(text, isRem) },
                        onApplyManual = { g5, g5r, g7, g7r, c5, c5r, c7, c7r ->
                            vm.saveAntigravityManualValues(g5, g5r, g7, g7r, c5, c5r, c7, c7r)
                        }
                    )
                }

                Scaffold(
                    containerColor = DarkBg,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        val navColors = NavigationBarItemDefaults.colors(
                            selectedIconColor = GeminiColor,
                            selectedTextColor = GeminiColor,
                            indicatorColor = GeminiColor.copy(alpha = 0.14f),
                            unselectedIconColor = TextMuted,
                            unselectedTextColor = TextMuted
                        )
                        NavigationBar(containerColor = CardSurface, tonalElevation = 0.dp) {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Default.Dashboard, contentDescription = null) },
                                label = { Text("대시보드") },
                                colors = navColors
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Default.Link, contentDescription = null) },
                                label = { Text("연동") },
                                colors = navColors
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                                label = { Text("위젯·알림") },
                                colors = navColors
                            )
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (selectedTab) {
                            0 -> DashboardScreen(
                                snapshot = snapshot,
                                settings = settings,
                                isRefreshing = isRefreshing,
                                onRefresh = { vm.refreshNow() },
                                onLoadDemo = { vm.loadDemoPreview() },
                                onNavigateConnections = { selectedTab = 1 },
                                onQuickInputAntigravity = { showAgyDialog = true },
                                viveActive = viveActive,
                                viveRemainingLabel = viveRemainingLabel,
                                onOpenStandby = { context.startActivity(ViveStandbyActivity.createIntent(context)) }
                            )
                            1 -> ConnectionsScreen(
                                settings = settings,
                                credentials = credentials,
                                bridgeTestResult = bridgeTestResult,
                                codexOAuthPending = codexOAuthPending,
                                isScanningLan = isScanningLan,
                                discoveredBridges = discoveredBridges,
                                onSelectSourceMode = { vm.updateSourceMode(it) },
                                onSaveBridge = { url, token -> vm.saveBridgeConfig(url, token) },
                                onTestBridge = { url, token -> vm.testBridge(url, token) },
                                onClearBridge = { vm.clearBridgeConfig() },
                                onScanLanBridges = { vm.scanLanForBridges() },
                                onStartCodexBrowserOAuth = {
                                    vm.startCodexBrowserOAuth { authUrl ->
                                        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl))
                                        context.startActivity(browserIntent)
                                    }
                                },
                                onCompleteCodexOAuthManualUrl = { vm.completeCodexOAuthManualUrl(it) },
                                onLaunchWebLogin = { provider ->
                                    webLoginLauncher.launch(WebLoginActivity.createIntent(context, provider))
                                },
                                onSaveCodexTokens = { a, r, id -> vm.saveCodexTokens(a, r, id) },
                                onClearCodex = { vm.clearCodexCredentials() },
                                onSaveClaudeTokens = { sk, oa -> vm.saveClaudeCredentials(sk, oa) },
                                onClearClaude = { vm.clearClaudeCredentials() },
                                onOpenAntigravityQuickInput = { showAgyDialog = true },
                                onClearAntigravity = { vm.clearAntigravityWeb() }
                            )
                            2 -> PreferencesScreen(
                                settings = settings,
                                viveEndsAtMs = viveEndsAtMs,
                                hasNotificationPermission = hasNotifPerm,
                                onRequestNotificationPermission = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                                onToggleViveCoding = { vm.toggleViveCoding() },
                                onOpenStandby = { context.startActivity(ViveStandbyActivity.createIntent(context)) },
                                onAddViveQuickTile = { vm.requestAddViveQuickTile() },
                                onDisplayMetricChange = { vm.updateDisplayMetricMode(it) },
                                onSplitAntigravityChange = { vm.updateSplitAntigravity(it) },
                                onRefreshIntervalChange = { vm.updateRefreshInterval(it) },
                                onNotifyResetChange = { vm.updateNotifyOnReset(it) },
                                onNotifyThresholdChange = { vm.updateNotifyOnThreshold(it) },
                                onThresholdPercentChange = { vm.updateThresholdPercent(it) },
                                onSendTestNotification = { vm.sendTestNotification() },
                                onPinCompactThreeWidget = { vm.pinCompactThreeWidget() },
                                onPinCombinedWidget = { vm.pinWidget(isCombined = true) },
                                onPinSingleWidget = { vm.pinWidget(isCombined = false) },
                                onLoadDemo = { vm.loadDemoPreview() }
                            )
                        }
                    }
                }
            }
        }
    }
}
