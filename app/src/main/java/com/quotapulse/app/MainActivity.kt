package com.quotapulse.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.service.ViveCodingService
import com.quotapulse.app.ui.ConnectionsScreen
import com.quotapulse.app.ui.DashboardScreen
import com.quotapulse.app.ui.MainViewModel
import com.quotapulse.app.ui.PreferencesScreen
import com.quotapulse.app.ui.WebLoginActivity
import com.quotapulse.app.ui.theme.CardSurface
import com.quotapulse.app.ui.theme.DarkBg
import com.quotapulse.app.ui.theme.QuotaPulseTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Snackbar
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.standby.ViveStandbyActivity
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.Ink
import com.quotapulse.app.ui.theme.MonoFont
import com.quotapulse.app.ui.theme.Paper
import com.quotapulse.app.ui.theme.PaperText

class MainActivity : ComponentActivity() {

    private var pendingPairingUri by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        extractPairingDeepLink(intent)

        setContent {
            QuotaPulseTheme {
                val vm: MainViewModel = viewModel()
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current

                val snapshot by vm.snapshot.collectAsState()
                val settings by vm.settings.collectAsState()
                val history by vm.history.collectAsState()
                val isRefreshing by vm.isRefreshing.collectAsState()
                val statusMessage by vm.statusMessage.collectAsState()
                val bridgeTestResult by vm.bridgeTestResult.collectAsState()
                val credentials by vm.credentials.collectAsState()
                val codexOAuthPending by vm.codexOAuthPending.collectAsState()
                val isScanningLan by vm.isScanningLan.collectAsState()
                val discoveredBridges by vm.discoveredBridges.collectAsState()
                val viveEndsAtMs by vm.viveEndsAtMs.collectAsState()

                var selectedTab by rememberSaveable { mutableIntStateOf(0) }
                var hasNotifPerm by remember { mutableStateOf(vm.hasNotificationPermission()) }
                val snackbarHostState = remember { SnackbarHostState() }

                // Refresh notification permission & Vibe Coding state whenever returning to the app
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            hasNotifPerm = vm.hasNotificationPermission()
                            ViveCodingService.restorePersistedState(context)
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                // Handle quotapulse://bridge?url=...&token=... QR deep link
                LaunchedEffect(pendingPairingUri) {
                    val uri = pendingPairingUri ?: return@LaunchedEffect
                    pendingPairingUri = null
                    selectedTab = 1
                    vm.applyBridgePairingUri(uri)
                }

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

                val openStandby = { context.startActivity(ViveStandbyActivity.createIntent(context)) }

                Scaffold(
                    containerColor = Ink,
                    snackbarHost = {
                        SnackbarHost(snackbarHostState) { data ->
                            Snackbar(containerColor = Paper, contentColor = PaperText) {
                                Text(data.visuals.message, fontFamily = MonoFont, fontSize = 12.sp)
                            }
                        }
                    },
                    bottomBar = {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .height(60.dp)
                        ) {
                            listOf(
                                stringResource(R.string.tab_quota),
                                stringResource(R.string.tab_connect),
                                stringResource(R.string.tab_settings)
                            ).forEachIndexed { index, label ->
                                val on = selectedTab == index
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clickable(role = Role.Tab) { selectedTab = index },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Mono(
                                        text = if (on) "● $label" else label,
                                        color = if (on) Fg else FgMuted,
                                        bold = on,
                                        size = 11.sp
                                    )
                                }
                            }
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
                                history = history,
                                viveEndsAtMs = viveEndsAtMs,
                                isRefreshing = isRefreshing,
                                onRefresh = { vm.refreshNow() },
                                onLoadDemo = { vm.loadDemoPreview() },
                                onNavigateConnections = { selectedTab = 1 },
                                onViveCta = {
                                    if (!ViveCodingService.isRunningNow()) vm.toggleViveCoding()
                                    openStandby()
                                },
                                onExtendVive = { vm.extendVibeCoding() }
                            )
                            1 -> ConnectionsScreen(
                                snapshot = snapshot,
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
                                onApplyBridgePairingUri = { vm.applyBridgePairingUri(it) },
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
                                onExtendViveCoding = { vm.extendVibeCoding() },
                                onOpenStandby = openStandby,
                                onVibeDurationChange = { vm.updateVibeDuration(it) },
                                onVibeIntervalChange = { vm.updateVibeInterval(it) },
                                onVibePauseScreenOffChange = { vm.updateVibePauseWhenScreenOff(it) },
                                onAddViveQuickTile = { vm.requestAddViveQuickTile() },
                                onDisplayMetricChange = { vm.updateDisplayMetricMode(it) },
                                onSplitAntigravityChange = { vm.updateSplitAntigravity(it) },
                                onWidgetThemeChange = { vm.updateWidgetTheme(it) },
                                onWidgetOpacityChange = { vm.updateWidgetOpacity(it) },
                                onCompactSlotChange = { idx, target -> vm.updateCompactThreeSlot(idx, target) },
                                onCompactShowResetChange = { vm.updateCompactThreeShowReset(it) },
                                onRefreshIntervalChange = { vm.updateRefreshInterval(it) },
                                onNotifyResetChange = { vm.updateNotifyOnReset(it) },
                                onNotifyThresholdChange = { vm.updateNotifyOnThreshold(it) },
                                onThresholdPercentChange = { vm.updateThresholdPercent(it) },
                                onNotifyCriticalChange = { vm.updateNotifyOnCritical(it) },
                                onCriticalThresholdPercentChange = { vm.updateCriticalThresholdPercent(it) },
                                onToggleNotifyProvider = { vm.toggleNotifyProvider(it) },
                                onNotifyFiveHourChange = { vm.updateNotifyFiveHour(it) },
                                onNotifyWeeklyChange = { vm.updateNotifyWeekly(it) },
                                onQuietHoursEnabledChange = { vm.updateQuietHoursEnabled(it) },
                                onQuietHoursRangeChange = { s, e -> vm.updateQuietHoursRange(s, e) },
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractPairingDeepLink(intent)
    }

    private fun extractPairingDeepLink(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme.equals("quotapulse", ignoreCase = true) &&
            data.host.equals("bridge", ignoreCase = true)
        ) {
            pendingPairingUri = data.toString()
        }
    }
}
