package com.quotapulse.app.ui

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DataSourceMode
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.data.network.CodexOAuthManager
import com.quotapulse.app.data.network.DiscoveredBridge
import com.quotapulse.app.data.network.LanBridgeScanner
import com.quotapulse.app.data.network.OAuthFlowSession
import com.quotapulse.app.data.parser.QuotaParsers
import com.quotapulse.app.data.storage.SecurePrefs
import com.quotapulse.app.widget.AllQuotaWidgetProvider
import com.quotapulse.app.widget.SingleProviderWidgetProvider
import com.quotapulse.app.widget.WidgetUpdater
import com.quotapulse.app.worker.QuotaRefreshWorker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CredentialStatus(
    val hasBridgeToken: Boolean = false,
    val hasCodexCookie: Boolean = false,
    val hasCodexOAuth: Boolean = false,
    val hasClaudeCookie: Boolean = false,
    val hasClaudeOAuth: Boolean = false,
    val hasAgyWeb: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as QuotaPulseApp
    private val store = app.store
    private val repo = app.repository
    private val codexOAuth = CodexOAuthManager(store.secure)

    val snapshot: StateFlow<QuotaSnapshot> = store.snapshotFlow
    val settings: StateFlow<AppSettings> = store.settingsFlow
    val viveEndsAtMs: StateFlow<Long> = com.quotapulse.app.service.ViveCodingService.endsAtEpochMs

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _bridgeTestResult = MutableStateFlow<String?>(null)
    val bridgeTestResult: StateFlow<String?> = _bridgeTestResult.asStateFlow()

    private val _credentials = MutableStateFlow(readCredentialStatus())
    val credentials: StateFlow<CredentialStatus> = _credentials.asStateFlow()

    private val _codexOAuthPending = MutableStateFlow(false)
    val codexOAuthPending: StateFlow<Boolean> = _codexOAuthPending.asStateFlow()
    private var pendingOAuthSession: OAuthFlowSession? = null

    private val _isScanningLan = MutableStateFlow(false)
    val isScanningLan: StateFlow<Boolean> = _isScanningLan.asStateFlow()

    private val _discoveredBridges = MutableStateFlow<List<DiscoveredBridge>>(emptyList())
    val discoveredBridges: StateFlow<List<DiscoveredBridge>> = _discoveredBridges.asStateFlow()

    override fun onCleared() {
        codexOAuth.cancelServer()
        super.onCleared()
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun reloadCredentialStatus() {
        _credentials.value = readCredentialStatus()
    }

    fun refreshNow() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                repo.refreshAll()
                _statusMessage.value = "최신 한도 정보를 동기화했습니다"
            } catch (e: Exception) {
                _statusMessage.value = "동기화 오류: ${e.message}"
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun loadDemoPreview() {
        store.loadSampleDemoSnapshot()
        WidgetUpdater.updateAllWidgets(app)
        _statusMessage.value = "샘플 데이터를 적용했습니다. 홈 화면 위젯에서도 바로 미리볼 수 있습니다."
    }

    fun startCodexBrowserOAuth(openUrlInBrowser: (String) -> Unit) {
        val session = codexOAuth.createSession()
        pendingOAuthSession = session
        _codexOAuthPending.value = true

        viewModelScope.launch {
            val res = codexOAuth.awaitCallbackAndExchange(session)
            _codexOAuthPending.value = false
            _statusMessage.value = res.message
            if (res.success) {
                pendingOAuthSession = null
                reloadCredentialStatus()
                refreshNow()
            }
        }

        openUrlInBrowser(session.authorizeUrl)
    }

    fun completeCodexOAuthManualUrl(callbackUrl: String) {
        val session = pendingOAuthSession ?: run {
            _statusMessage.value = "먼저 'ChatGPT 브라우저 로그인' 버튼을 눌러 주세요"
            return
        }
        codexOAuth.cancelServer()
        viewModelScope.launch {
            val res = codexOAuth.completeFromRedirectUrl(callbackUrl, session)
            _codexOAuthPending.value = false
            _statusMessage.value = res.message
            if (res.success) {
                pendingOAuthSession = null
                reloadCredentialStatus()
                refreshNow()
            }
        }
    }

    fun scanLanForBridges() {
        if (_isScanningLan.value) return
        viewModelScope.launch {
            _isScanningLan.value = true
            _discoveredBridges.value = emptyList()
            try {
                val found = LanBridgeScanner.scan()
                _discoveredBridges.value = found
                _statusMessage.value = if (found.isEmpty()) {
                    "같은 Wi-Fi에서 실행 중인 PC 브릿지를 찾지 못했습니다"
                } else {
                    "PC 브릿지 ${found.size}개를 찾았습니다! 탭하여 바로 연결하세요."
                }
            } finally {
                _isScanningLan.value = false
            }
        }
    }

    fun applyAntigravityPaste(rawText: String, isRemaining: Boolean): Boolean {
        val parsed = QuotaParsers.parseAntigravityTextPaste(rawText, inputIsRemaining = isRemaining)
        if (parsed == null) {
            _statusMessage.value = "텍스트에서 퍼센트(%)와 5h/주간 정보를 찾지 못했습니다. 예시 형식을 확인해 주세요."
            return false
        }
        repo.saveManualAntigravityQuota(parsed)
        _statusMessage.value = "Antigravity 한도(${parsed.windows.size}개 항목)를 저장하고 위젯을 갱신했습니다"
        return true
    }

    fun saveAntigravityManualValues(
        gemini5hRemaining: Int,
        gemini5hResetDuration: String,
        gemini7dRemaining: Int,
        gemini7dResetDuration: String,
        cg5hRemaining: Int,
        cg5hResetDuration: String,
        cg7dRemaining: Int,
        cg7dResetDuration: String
    ) {
        val now = System.currentTimeMillis()
        val g5Reset = QuotaParsers.parseDurationToMs(gemini5hResetDuration)?.let { now + it }
            ?: (now + 5L * 3600_000L)
        val g7Reset = QuotaParsers.parseDurationToMs(gemini7dResetDuration)?.let { now + it }
            ?: (now + 7L * 86400_000L)
        val c5Reset = QuotaParsers.parseDurationToMs(cg5hResetDuration)?.let { now + it }
            ?: (now + 5L * 3600_000L)
        val c7Reset = QuotaParsers.parseDurationToMs(cg7dResetDuration)?.let { now + it }
            ?: (now + 7L * 86400_000L)

        val quota = ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.OK,
            planLabel = "수동 추적",
            sourceUsed = "manual",
            windows = listOf(
                QuotaWindow(
                    id = "gemini_5h",
                    label = "Gemini 5h",
                    group = "Gemini",
                    kind = WindowKind.FIVE_HOUR,
                    usedPercent = (100 - gemini5hRemaining).coerceIn(0, 100).toDouble(),
                    resetsAtEpochMs = g5Reset
                ),
                QuotaWindow(
                    id = "gemini_weekly",
                    label = "Gemini 주간",
                    group = "Gemini",
                    kind = WindowKind.WEEKLY,
                    usedPercent = (100 - gemini7dRemaining).coerceIn(0, 100).toDouble(),
                    resetsAtEpochMs = g7Reset
                ),
                QuotaWindow(
                    id = "claude_gpt_5h",
                    label = "Claude/GPT 5h",
                    group = "Claude/GPT",
                    kind = WindowKind.FIVE_HOUR,
                    usedPercent = (100 - cg5hRemaining).coerceIn(0, 100).toDouble(),
                    resetsAtEpochMs = c5Reset
                ),
                QuotaWindow(
                    id = "claude_gpt_weekly",
                    label = "Claude/GPT 주간",
                    group = "Claude/GPT",
                    kind = WindowKind.WEEKLY,
                    usedPercent = (100 - cg7dRemaining).coerceIn(0, 100).toDouble(),
                    resetsAtEpochMs = c7Reset
                )
            ),
            updatedAtEpochMs = now
        )
        repo.saveManualAntigravityQuota(quota)
        _statusMessage.value = "Antigravity 한도를 저장했습니다 (리셋 시간 도달 시 자동 100% 복구)"
    }

    fun updateSourceMode(mode: DataSourceMode) {
        updateSettings { it.copy(sourceMode = mode) }
    }

    fun updateDisplayMetricMode(mode: DisplayMetricMode) {
        updateSettings { it.copy(displayMetricMode = mode) }
        WidgetUpdater.updateAllWidgets(app)
    }

    fun updateSplitAntigravity(enabled: Boolean) {
        updateSettings { it.copy(splitAntigravityGroups = enabled) }
        WidgetUpdater.updateAllWidgets(app)
    }

    fun updateRefreshInterval(minutes: Int) {
        updateSettings { it.copy(refreshIntervalMinutes = minutes) }
        QuotaRefreshWorker.schedulePeriodic(app, minutes)
        _statusMessage.value = if (minutes == 0) {
            "자동 갱신이 꺼졌습니다 (수동 새로고침 전용)"
        } else {
            "백그라운드 자동 갱신 주기가 ${minutes}분으로 설정되었습니다"
        }
    }

    fun updateNotifyOnReset(enabled: Boolean) {
        updateSettings { it.copy(notifyOnReset = enabled) }
    }

    fun updateNotifyOnThreshold(enabled: Boolean) {
        updateSettings { it.copy(notifyOnThreshold = enabled) }
    }

    fun updateThresholdPercent(percent: Int) {
        updateSettings { it.copy(thresholdUsedPercent = percent.coerceIn(50, 95)) }
    }

    fun saveBridgeConfig(url: String, bearerToken: String) {
        updateSettings { it.copy(bridgeBaseUrl = url.trim()) }
        if (bearerToken.isNotBlank()) {
            store.secure.putSecret(SecurePrefs.KEY_BRIDGE_TOKEN, bearerToken.trim())
        }
        reloadCredentialStatus()
        _statusMessage.value = "PC 브릿지 설정을 저장했습니다"
    }

    fun clearBridgeConfig() {
        updateSettings { it.copy(bridgeBaseUrl = "") }
        store.secure.putSecret(SecurePrefs.KEY_BRIDGE_TOKEN, null)
        reloadCredentialStatus()
        _bridgeTestResult.value = null
        _statusMessage.value = "PC 브릿지 설정을 초기화했습니다"
    }

    fun testBridge(url: String, tokenInput: String) {
        viewModelScope.launch {
            _bridgeTestResult.value = "연결 테스트 중..."
            val effectiveToken = tokenInput.ifBlank { store.secure.getSecret(SecurePrefs.KEY_BRIDGE_TOKEN) }
            val result = repo.testBridgeConnection(url, effectiveToken)
            _bridgeTestResult.value = if (result.isSuccess) {
                val found = result.providers.keys.joinToString(", ") { it.displayName }.ifBlank { "없음" }
                "연결 성공! (${result.detectedEndpoint})\n감지된 서비스: $found"
            } else {
                "연결 실패: ${result.errorMessage}"
            }
        }
    }

    fun saveCodexTokens(accessToken: String, refreshToken: String, accountId: String) {
        if (accessToken.isNotBlank()) store.secure.putSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN, accessToken.trim())
        if (refreshToken.isNotBlank()) store.secure.putSecret(SecurePrefs.KEY_CODEX_REFRESH_TOKEN, refreshToken.trim())
        if (accountId.isNotBlank()) store.secure.putSecret(SecurePrefs.KEY_CODEX_ACCOUNT_ID, accountId.trim())
        reloadCredentialStatus()
        _statusMessage.value = "Codex 토큰을 암호화하여 저장했습니다"
        refreshNow()
    }

    fun clearCodexCredentials() {
        store.secure.putSecret(SecurePrefs.KEY_CODEX_COOKIE, null)
        store.secure.putSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN, null)
        store.secure.putSecret(SecurePrefs.KEY_CODEX_REFRESH_TOKEN, null)
        store.secure.putSecret(SecurePrefs.KEY_CODEX_ACCOUNT_ID, null)
        reloadCredentialStatus()
        _statusMessage.value = "Codex 연동 정보를 삭제했습니다"
    }

    fun saveClaudeCredentials(sessionKey: String, oauthToken: String) {
        if (sessionKey.isNotBlank()) {
            store.secure.putSecret(SecurePrefs.KEY_CLAUDE_SESSION_KEY, sessionKey.trim())
        }
        if (oauthToken.isNotBlank()) {
            store.secure.putSecret(SecurePrefs.KEY_CLAUDE_OAUTH_TOKEN, oauthToken.trim())
        }
        reloadCredentialStatus()
        _statusMessage.value = "Claude 인증 정보를 암호화하여 저장했습니다"
        refreshNow()
    }

    fun clearClaudeCredentials() {
        store.secure.putSecret(SecurePrefs.KEY_CLAUDE_COOKIE, null)
        store.secure.putSecret(SecurePrefs.KEY_CLAUDE_SESSION_KEY, null)
        store.secure.putSecret(SecurePrefs.KEY_CLAUDE_OAUTH_TOKEN, null)
        reloadCredentialStatus()
        _statusMessage.value = "Claude 연동 정보를 삭제했습니다"
    }

    fun sendTestNotification() {
        val ok = repo.notificationManager.sendTestNotification()
        _statusMessage.value = if (ok) {
            "테스트 알림을 발송했습니다"
        } else {
            "알림 권한이 필요합니다. 먼저 알림 권한을 허용해 주세요."
        }
    }

    fun hasNotificationPermission(): Boolean = repo.notificationManager.hasNotificationPermission()

    fun pinWidget(isCombined: Boolean) {
        val targetClass = if (isCombined) {
            AllQuotaWidgetProvider::class.java
        } else {
            SingleProviderWidgetProvider::class.java
        }
        pinWidgetComponent(targetClass)
    }

    fun pinCompactThreeWidget() {
        pinWidgetComponent(com.quotapulse.app.widget.CompactThreeWidgetProvider::class.java)
    }

    fun toggleViveCoding() {
        val wasRunning = com.quotapulse.app.service.ViveCodingService.isRunningNow()
        com.quotapulse.app.service.ViveCodingService.toggle(app)
        _statusMessage.value = if (wasRunning) {
            "Vive 코딩 모드를 중지했습니다"
        } else {
            "Vive 코딩 모드 시작! 2시간 동안 1분마다 한도를 갱신합니다."
        }
    }

    fun requestAddViveQuickTile() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val statusBarManager = app.getSystemService(android.app.StatusBarManager::class.java)
                val component = ComponentName(app, com.quotapulse.app.service.ViveCodingTileService::class.java)
                val icon = android.graphics.drawable.Icon.createWithResource(app, com.quotapulse.app.R.drawable.ic_tile_vive)
                statusBarManager?.requestAddTileService(
                    component,
                    "Vive 코딩",
                    icon,
                    app.mainExecutor
                ) { resultCode ->
                    _statusMessage.value = when (resultCode) {
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                            "빠른 설정창에 'Vive 코딩' 버튼이 추가되었습니다!"
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                            "빠른 설정창에 이미 'Vive 코딩' 버튼이 추가되어 있습니다."
                        else ->
                            "상단바를 두 번 내려 빠른 설정 편집에서 'Vive 코딩'을 추가해 주세요."
                    }
                }
            } catch (_: Exception) {
                _statusMessage.value = "상단바를 두 번 내려 빠른 설정 편집에서 'Vive 코딩' 버튼을 추가해 주세요."
            }
        } else {
            _statusMessage.value = "상단바를 두 번 내려 빠른 설정 편집(연필 아이콘)에서 'Vive 코딩' 버튼을 끌어다 놓으세요."
        }
    }

    private fun pinWidgetComponent(widgetClass: Class<*>) {
        val manager = AppWidgetManager.getInstance(app)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.isRequestPinAppWidgetSupported) {
            val provider = ComponentName(app, widgetClass)
            manager.requestPinAppWidget(provider, null, null)
        } else {
            _statusMessage.value = "런처에서 직접 위젯 추가를 이용해 주세요 (홈 화면 길게 누르기 → 위젯 → QuotaPulse)"
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = transform(store.loadSettings())
        store.saveSettings(updated)
    }

    fun clearAntigravityWeb() {
        store.secure.putSecret(SecurePrefs.KEY_AGY_WEB_CONNECTED, null)
        reloadCredentialStatus()
        _statusMessage.value = "Antigravity 웹 연동을 해제했습니다"
    }

    private fun readCredentialStatus(): CredentialStatus = CredentialStatus(
        hasBridgeToken = store.secure.hasSecret(SecurePrefs.KEY_BRIDGE_TOKEN),
        hasCodexCookie = store.secure.hasSecret(SecurePrefs.KEY_CODEX_COOKIE),
        hasCodexOAuth = store.secure.hasSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN) ||
            store.secure.hasSecret(SecurePrefs.KEY_CODEX_REFRESH_TOKEN),
        hasClaudeCookie = store.secure.hasSecret(SecurePrefs.KEY_CLAUDE_COOKIE) ||
            store.secure.hasSecret(SecurePrefs.KEY_CLAUDE_SESSION_KEY),
        hasClaudeOAuth = store.secure.hasSecret(SecurePrefs.KEY_CLAUDE_OAUTH_TOKEN),
        hasAgyWeb = store.secure.hasSecret(SecurePrefs.KEY_AGY_WEB_CONNECTED)
    )
}
