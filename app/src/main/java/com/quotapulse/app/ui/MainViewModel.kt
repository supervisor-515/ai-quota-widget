package com.quotapulse.app.ui

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DataSourceMode
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.WidgetTheme
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.data.network.CodexOAuthManager
import com.quotapulse.app.data.network.DiscoveredBridge
import com.quotapulse.app.data.network.LanBridgeScanner
import com.quotapulse.app.data.network.OAuthFlowSession
import com.quotapulse.app.data.parser.QuotaParsers
import com.quotapulse.app.data.storage.SecurePrefs
import com.quotapulse.app.service.ViveCodingService
import com.quotapulse.app.service.ViveCodingTileService
import com.quotapulse.app.widget.AllQuotaWidgetProvider
import com.quotapulse.app.widget.CompactThreeWidgetProvider
import com.quotapulse.app.widget.SingleProviderWidgetProvider
import com.quotapulse.app.widget.WidgetUpdater
import com.quotapulse.app.worker.QuotaRefreshWorker
import com.quotapulse.app.worker.ResetAlarmWorker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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
    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

    val snapshot: StateFlow<QuotaSnapshot> = store.snapshotFlow
    val settings: StateFlow<AppSettings> = store.settingsFlow
    val history: StateFlow<Map<String, List<QuotaHistoryPoint>>> = store.historyFlow
    val viveEndsAtMs: StateFlow<Long> = ViveCodingService.endsAtEpochMs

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

    @Volatile
    private var manualOAuthOverride = false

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
        _statusMessage.value = "샘플 데이터를 적용했습니다. 홈 화면 위젯과 추이 그래프를 바로 미리볼 수 있습니다."
    }

    fun startCodexBrowserOAuth(openUrlInBrowser: (String) -> Unit) {
        manualOAuthOverride = false
        val session = codexOAuth.createSession()
        pendingOAuthSession = session
        _codexOAuthPending.value = true

        viewModelScope.launch {
            val res = codexOAuth.awaitCallbackAndExchange(session)
            if (manualOAuthOverride) {
                // Manual URL flow took over; suppress stale cancel message
                return@launch
            }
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
        manualOAuthOverride = true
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

    /**
     * Parses `quotapulse://bridge?url=http://...&token=...` (from PC bridge QR code or clipboard)
     * or raw JSON `{"url":"...","token":"..."}`, saves credentials, and tests + refreshes immediately.
     */
    fun applyBridgePairingUri(rawInput: String): Boolean {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) {
            _statusMessage.value = "페어링 링크 또는 JSON을 입력해 주세요"
            return false
        }

        var url: String? = null
        var token: String? = null

        if (trimmed.startsWith("quotapulse://", ignoreCase = true)) {
            val uri = Uri.parse(trimmed)
            url = uri.getQueryParameter("url")?.trim()
            token = uri.getQueryParameter("token")?.trim()
        } else if (trimmed.startsWith("{")) {
            try {
                val obj = lenientJson.parseToJsonElement(trimmed).jsonObject
                url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim()
                token = obj["token"]?.jsonPrimitive?.contentOrNull?.trim()
            } catch (_: Exception) {
            }
        }

        if (url.isNullOrBlank()) {
            _statusMessage.value = "올바른 페어링 링크(quotapulse://bridge?url=...) 형식이 아닙니다"
            return false
        }

        updateSettings {
            it.copy(
                bridgeBaseUrl = url,
                sourceMode = if (it.sourceMode == DataSourceMode.DIRECT_ONLY) DataSourceMode.AUTO else it.sourceMode
            )
        }
        if (!token.isNullOrBlank()) {
            store.secure.putSecret(SecurePrefs.KEY_BRIDGE_TOKEN, token)
        }
        reloadCredentialStatus()
        _statusMessage.value = "PC 브릿지 페어링 완료! 연결을 확인하고 동기화합니다."
        testBridge(url, token.orEmpty())
        refreshNow()
        return true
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

    // --- General & Widget Settings ---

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

    fun updateWidgetTheme(theme: WidgetTheme) {
        updateSettings { it.copy(widgetTheme = theme) }
        WidgetUpdater.updateAllWidgets(app)
    }

    fun updateWidgetOpacity(percent: Int) {
        updateSettings { it.copy(widgetOpacityPercent = percent.coerceIn(0, 100)) }
        WidgetUpdater.updateAllWidgets(app)
    }

    fun updateCompactThreeSlot(slotIndex: Int, target: SingleWidgetTarget) {
        if (slotIndex !in 0..2) return
        updateSettings { cur ->
            val updated = cur.normalizedCompactSlots().toMutableList()
            updated[slotIndex] = target
            cur.copy(compactThreeSlots = updated)
        }
        WidgetUpdater.updateAllWidgets(app)
    }

    fun updateCompactThreeShowReset(enabled: Boolean) {
        updateSettings { it.copy(compactThreeShowReset = enabled) }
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

    // --- Vibe Coding Settings ---

    fun updateVibeDuration(minutes: Int) {
        updateSettings { it.copy(vibeDurationMinutes = minutes.coerceIn(30, 240)) }
        ViveCodingService.notifyTileChanged(app)
    }

    fun updateVibeInterval(minutes: Int) {
        updateSettings { it.copy(vibeIntervalMinutes = minutes.coerceIn(1, 5)) }
        ViveCodingService.notifyTileChanged(app)
    }

    fun updateVibePauseWhenScreenOff(enabled: Boolean) {
        updateSettings { it.copy(vibePauseWhenScreenOff = enabled) }
    }

    fun toggleViveCoding() {
        val wasRunning = ViveCodingService.isRunningNow()
        val curSettings = store.loadSettings()
        ViveCodingService.toggle(app)
        _statusMessage.value = if (wasRunning) {
            "Vibe 코딩 모드를 중지했습니다"
        } else {
            val durLabel = ViveCodingService.formatRemainingMinutes(curSettings.vibeDurationMinutes.toLong())
            "Vibe 코딩 시작! $durLabel 동안 ${curSettings.vibeIntervalMinutes}분마다 한도를 갱신합니다."
        }
    }

    fun extendVibeCoding() {
        ViveCodingService.extendOneHour(app)
        _statusMessage.value = "Vibe 코딩 모드를 1시간 연장했습니다"
    }

    // --- Granular Notification Settings ---

    fun updateNotifyOnReset(enabled: Boolean) {
        updateSettings { it.copy(notifyOnReset = enabled) }
        ResetAlarmWorker.scheduleForSnapshot(app, store.loadSnapshot(), store.loadSettings())
    }

    fun updateNotifyOnThreshold(enabled: Boolean) {
        updateSettings { it.copy(notifyOnThreshold = enabled) }
    }

    fun updateThresholdPercent(percent: Int) {
        val safe = percent.coerceIn(50, 90)
        updateSettings { cur ->
            val adjustedCritical = cur.criticalThresholdUsedPercent.coerceAtLeast(safe + 5).coerceAtMost(99)
            cur.copy(thresholdUsedPercent = safe, criticalThresholdUsedPercent = adjustedCritical)
        }
    }

    fun updateNotifyOnCritical(enabled: Boolean) {
        updateSettings { it.copy(notifyOnCritical = enabled) }
    }

    fun updateCriticalThresholdPercent(percent: Int) {
        updateSettings { cur ->
            val minCritical = (cur.thresholdUsedPercent + 5).coerceAtMost(99)
            cur.copy(criticalThresholdUsedPercent = percent.coerceIn(minCritical, 99))
        }
    }

    fun toggleNotifyProvider(provider: ProviderId) {
        updateSettings { cur ->
            val next = cur.notifyProviders.toMutableSet()
            if (provider in next) next.remove(provider) else next.add(provider)
            cur.copy(notifyProviders = next)
        }
        ResetAlarmWorker.scheduleForSnapshot(app, store.loadSnapshot(), store.loadSettings())
    }

    fun updateNotifyFiveHour(enabled: Boolean) {
        updateSettings { it.copy(notifyFiveHour = enabled) }
        ResetAlarmWorker.scheduleForSnapshot(app, store.loadSnapshot(), store.loadSettings())
    }

    fun updateNotifyWeekly(enabled: Boolean) {
        updateSettings { it.copy(notifyWeekly = enabled) }
        ResetAlarmWorker.scheduleForSnapshot(app, store.loadSnapshot(), store.loadSettings())
    }

    fun updateQuietHoursEnabled(enabled: Boolean) {
        updateSettings { it.copy(quietHoursEnabled = enabled) }
    }

    fun updateQuietHoursRange(startHour: Int, endHour: Int) {
        updateSettings {
            it.copy(
                quietStartHour = startHour.coerceIn(0, 23),
                quietEndHour = endHour.coerceIn(0, 23)
            )
        }
    }

    // --- Bridge & Provider Credentials ---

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
        expireDomainCookies("https://chatgpt.com")
        repo.clearProviderState(ProviderId.CODEX)
        reloadCredentialStatus()
        _statusMessage.value = "Codex 연동 정보와 캐시를 삭제했습니다"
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
        expireDomainCookies("https://claude.ai")
        repo.clearProviderState(ProviderId.CLAUDE)
        reloadCredentialStatus()
        _statusMessage.value = "Claude 연동 정보와 캐시를 삭제했습니다"
    }

    fun clearAntigravityWeb() {
        store.secure.putSecret(SecurePrefs.KEY_AGY_WEB_CONNECTED, null)
        expireDomainCookies("https://antigravity.google.com")
        repo.clearProviderState(ProviderId.ANTIGRAVITY)
        reloadCredentialStatus()
        _statusMessage.value = "Antigravity 웹 연동을 해제하고 캐시를 정리했습니다"
    }

    private fun expireDomainCookies(url: String) {
        try {
            val cm = CookieManager.getInstance()
            val raw = cm.getCookie(url).orEmpty()
            raw.split(";").forEach { pair ->
                val name = pair.substringBefore("=").trim()
                if (name.isNotBlank()) {
                    cm.setCookie(url, "$name=; Max-Age=0; Path=/")
                }
            }
            cm.flush()
        } catch (_: Exception) {
        }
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
        pinWidgetComponent(CompactThreeWidgetProvider::class.java)
    }

    fun requestAddViveQuickTile() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val statusBarManager = app.getSystemService(android.app.StatusBarManager::class.java)
                val component = ComponentName(app, ViveCodingTileService::class.java)
                val icon = android.graphics.drawable.Icon.createWithResource(app, com.quotapulse.app.R.drawable.ic_tile_vive)
                statusBarManager?.requestAddTileService(
                    component,
                    "Vibe 코딩",
                    icon,
                    app.mainExecutor
                ) { resultCode ->
                    _statusMessage.value = when (resultCode) {
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                            "빠른 설정창에 'Vibe 코딩' 버튼이 추가되었습니다!"
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                            "빠른 설정창에 이미 'Vibe 코딩' 버튼이 추가되어 있습니다."
                        else ->
                            "상단바를 두 번 내려 빠른 설정 편집에서 'Vibe 코딩'을 추가해 주세요."
                    }
                }
            } catch (_: Exception) {
                _statusMessage.value = "상단바를 두 번 내려 빠른 설정 편집에서 'Vibe 코딩' 버튼을 추가해 주세요."
            }
        } else {
            _statusMessage.value = "상단바를 두 번 내려 빠른 설정 편집(연필 아이콘)에서 'Vibe 코딩' 버튼을 끌어다 놓으세요."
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
