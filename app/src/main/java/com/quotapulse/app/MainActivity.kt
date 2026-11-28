package com.quotapulse.app

import android.Manifest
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
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quotapulse.app.ui.ConnectionsScreen
import com.quotapulse.app.ui.DashboardScreen
import com.quotapulse.app.ui.MainViewModel
import com.quotapulse.app.ui.PreferencesScreen
import com.quotapulse.app.ui.WebLoginActivity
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

                var selectedTab by rememberSaveable { mutableIntStateOf(0) }
                var hasNotifPerm by remember { mutableStateOf(vm.hasNotificationPermission()) }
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

                Scaffold(
                    containerColor = DarkBg,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        NavigationBar(containerColor = CardSurface) {
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Default.Dashboard, contentDescription = null) },
                                label = { Text("대시보드") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Default.Link, contentDescription = null) },
                                label = { Text("연동") }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                                label = { Text("위젯·알림") }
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
                                onNavigateConnections = { selectedTab = 1 }
                            )
                            1 -> ConnectionsScreen(
                                settings = settings,
                                credentials = credentials,
                                bridgeTestResult = bridgeTestResult,
                                onSelectSourceMode = { vm.updateSourceMode(it) },
                                onSaveBridge = { url, token -> vm.saveBridgeConfig(url, token) },
                                onTestBridge = { url, token -> vm.testBridge(url, token) },
                                onClearBridge = { vm.clearBridgeConfig() },
                                onLaunchWebLogin = { provider ->
                                    webLoginLauncher.launch(WebLoginActivity.createIntent(context, provider))
                                },
                                onSaveCodexTokens = { a, r, id -> vm.saveCodexTokens(a, r, id) },
                                onClearCodex = { vm.clearCodexCredentials() },
                                onSaveClaudeTokens = { sk, oa -> vm.saveClaudeCredentials(sk, oa) },
                                onClearClaude = { vm.clearClaudeCredentials() }
                            )
                            2 -> PreferencesScreen(
                                settings = settings,
                                hasNotificationPermission = hasNotifPerm,
                                onRequestNotificationPermission = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                                onDisplayMetricChange = { vm.updateDisplayMetricMode(it) },
                                onSplitAntigravityChange = { vm.updateSplitAntigravity(it) },
                                onRefreshIntervalChange = { vm.updateRefreshInterval(it) },
                                onNotifyResetChange = { vm.updateNotifyOnReset(it) },
                                onNotifyThresholdChange = { vm.updateNotifyOnThreshold(it) },
                                onThresholdPercentChange = { vm.updateThresholdPercent(it) },
                                onSendTestNotification = { vm.sendTestNotification() },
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
