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
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.UsageLog
import com.quotapulse.app.data.network.RefreshStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.WidgetTheme
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.data.network.CodexOAuthManager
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

    val usageLog: StateFlow<UsageLog> = store.usageLogFlow
    /** Shared with the Vibe service, widgets and standby: any refresh anywhere spins the same icon. */
    val refreshStatus: StateFlow<RefreshStatus> = repo.refreshStatus

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _credentials = MutableStateFlow(readCredentialStatus())
    val credentials: StateFlow<CredentialStatus> = _credentials.asStateFlow()

    private val _codexOAuthPending = MutableStateFlow(false)
    val codexOAuthPending: StateFlow<Boolean> = _codexOAuthPending.asStateFlow()
    private var pendingOAuthSession: OAuthFlowSession? = null

    private val oauthLock = Any()
    @Volatile
    private var isAppInForeground = true
    private var pendingCapturedCode: String? = null
    private var consumedOAuthCode: String? = null
    private var oauthExchangeInProgress = false
    @Volatile
    private var manualOAuthOverride = false

    override fun onCleared() {
        codexOAuth.cancelServer()
        super.onCleared()
    }

    private fun str(id: Int, vararg args: Any): String = app.getString(id, *args)

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun reloadCredentialStatus() {
        _credentials.value = readCredentialStatus()
    }

    fun refreshNow() {
        if (repo.refreshStatus.value.running) return
        viewModelScope.launch {
            try {
                repo.refreshAll()
            } catch (e: Exception) {
                _statusMessage.value = str(R.string.msg_sync_fail)
            }
        }
    }

    fun loadDemoPreview() {
        store.loadSampleDemoSnapshot()
        WidgetUpdater.updateAllWidgets(app)
        ViveCodingService.refreshNotificationIfRunning(app)
        _statusMessage.value = str(R.string.sample_badge)
    }

    fun setAppInForeground(inForeground: Boolean) {
        isAppInForeground = inForeground
        if (inForeground) {
            completePendingCodexOAuthIfReady()
        }
    }

    fun startCodexBrowserOAuth(openUrlInBrowser: (String) -> Unit) {
        synchronized(oauthLock) {
            manualOAuthOverride = false
            pendingCapturedCode = null
            consumedOAuthCode = null
            oauthExchangeInProgress = false
        }
        val session = codexOAuth.createSession()
        pendingOAuthSession = session
        _codexOAuthPending.value = true

        viewModelScope.launch {
            val capture = codexOAuth.awaitCallbackCode(session)
            if (manualOAuthOverride || capture.cancelled) {
                return@launch
            }
            if (!capture.code.isNullOrBlank()) {
                val shouldExchangeNow = synchronized(oauthLock) {
                    if (consumedOAuthCode == capture.code || oauthExchangeInProgress) {
                        false
                    } else if (isAppInForeground) {
                        true
                    } else {
                        pendingCapturedCode = capture.code
                        false
                    }
                }
                if (shouldExchangeNow) {
                    exchangeCapturedCodexCode(capture.code, session)
                }
            } else if (!capture.error.isNullOrBlank()) {
                _codexOAuthPending.value = false
                _statusMessage.value = capture.error
            }
        }

        openUrlInBrowser(session.authorizeUrl)
    }

    fun handleCodexOAuthDeepLink(uri: Uri?) {
        if (uri == null) return
        if (uri.scheme != CodexOAuthManager.DEEP_LINK_SCHEME || uri.host != CodexOAuthManager.DEEP_LINK_HOST) return

        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            _codexOAuthPending.value = false
            _statusMessage.value = "LOGIN ERROR · $error"
            return
        }
        val code = uri.getQueryParameter("code")
        if (code.isNullOrBlank()) return

        val session = pendingOAuthSession ?: codexOAuth.loadPersistedSession() ?: run {
            _statusMessage.value = str(R.string.msg_login_cancel)
            return
        }
        val returnedState = uri.getQueryParameter("state")
        if (!returnedState.isNullOrBlank() && returnedState != session.state) {
            _codexOAuthPending.value = false
            _statusMessage.value = "STATE MISMATCH ●"
            return
        }
        manualOAuthOverride = true
        codexOAuth.cancelServer()
        exchangeCapturedCodexCode(code, session)
    }

    fun completePendingCodexOAuthIfReady() {
        val code = synchronized(oauthLock) {
            if (oauthExchangeInProgress) return
            pendingCapturedCode
        } ?: return
        val session = pendingOAuthSession ?: codexOAuth.loadPersistedSession() ?: return
        exchangeCapturedCodexCode(code, session)
    }

    fun completeCodexOAuthManualUrl(callbackUrl: String) {
        val session = pendingOAuthSession ?: codexOAuth.loadPersistedSession() ?: run {
            _statusMessage.value = str(R.string.msg_login_cancel)
            return
        }
        val params = CodexOAuthManager.parseQueryParams(callbackUrl.trim().substringAfter("?", ""))
        val error = params["error"]
        if (!error.isNullOrBlank()) {
            _codexOAuthPending.value = false
            _statusMessage.value = "LOGIN ERROR · $error"
            return
        }
        val code = params["code"] ?: run {
            _statusMessage.value = "NO AUTH CODE ●"
            return
        }
        val returnedState = params["state"]
        if (!returnedState.isNullOrBlank() && returnedState != session.state) {
            _statusMessage.value = "STATE MISMATCH ●"
            return
        }
        manualOAuthOverride = true
        codexOAuth.cancelServer()
        exchangeCapturedCodexCode(code, session)
    }

    private fun exchangeCapturedCodexCode(code: String, session: OAuthFlowSession) {
        synchronized(oauthLock) {
            if (oauthExchangeInProgress || consumedOAuthCode == code) return
            oauthExchangeInProgress = true
            consumedOAuthCode = code
            pendingCapturedCode = null
        }
        viewModelScope.launch {
            try {
                val res = codexOAuth.exchangeCodeForTokens(code, session.codeVerifier)
                _codexOAuthPending.value = false
                _statusMessage.value = res.message
                if (res.success) {
                    pendingOAuthSession = null
                    reloadCredentialStatus()
                    refreshNow()
                }
            } finally {
                synchronized(oauthLock) {
                    oauthExchangeInProgress = false
                }
            }
        }
    }

    fun updateDisplayMetricMode(mode: DisplayMetricMode) {
        updateSettings { it.copy(displayMetricMode = mode) }
        WidgetUpdater.updateAllWidgets(app)
        ViveCodingService.refreshNotificationIfRunning(app)
    }

    fun updateSplitAntigravity(enabled: Boolean) {
        updateSettings { it.copy(splitAntigravityGroups = enabled) }
        WidgetUpdater.updateAllWidgets(app)
        ViveCodingService.refreshNotificationIfRunning(app)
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
            str(R.string.toast_vive_stop)
        } else {
            "VIBE ● " + com.quotapulse.app.data.model.TimeFormatter.formatViveClock(curSettings.vibeDurationMinutes * 60_000L)
        }
    }

    fun extendVibeCoding() {
        ViveCodingService.extendOneHour(app)
        _statusMessage.value = "VIBE +1H"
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

    fun updateNotifyOnEta(enabled: Boolean) {
        updateSettings { it.copy(notifyOnEta = enabled) }
    }

    fun updateEtaAlertMinutes(minutes: Int) {
        updateSettings { it.copy(etaAlertMinutes = minutes.coerceIn(10, 180)) }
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

    fun saveCodexTokens(accessToken: String, refreshToken: String, accountId: String) {
        if (accessToken.isNotBlank()) store.secure.putSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN, accessToken.trim())
        if (refreshToken.isNotBlank()) store.secure.putSecret(SecurePrefs.KEY_CODEX_REFRESH_TOKEN, refreshToken.trim())
        if (accountId.isNotBlank()) store.secure.putSecret(SecurePrefs.KEY_CODEX_ACCOUNT_ID, accountId.trim())
        reloadCredentialStatus()
        _statusMessage.value = str(R.string.msg_login_ok, "GPT")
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
        _statusMessage.value = str(R.string.msg_disconnected)
    }

    fun saveClaudeCredentials(sessionKey: String, oauthToken: String) {
        if (sessionKey.isNotBlank()) {
            store.secure.putSecret(SecurePrefs.KEY_CLAUDE_SESSION_KEY, sessionKey.trim())
        }
        if (oauthToken.isNotBlank()) {
            store.secure.putSecret(SecurePrefs.KEY_CLAUDE_OAUTH_TOKEN, oauthToken.trim())
        }
        reloadCredentialStatus()
        _statusMessage.value = str(R.string.msg_login_ok, "CLAUDE")
        refreshNow()
    }

    fun clearClaudeCredentials() {
        store.secure.putSecret(SecurePrefs.KEY_CLAUDE_COOKIE, null)
        store.secure.putSecret(SecurePrefs.KEY_CLAUDE_SESSION_KEY, null)
        store.secure.putSecret(SecurePrefs.KEY_CLAUDE_OAUTH_TOKEN, null)
        expireDomainCookies("https://claude.ai")
        repo.clearProviderState(ProviderId.CLAUDE)
        reloadCredentialStatus()
        _statusMessage.value = str(R.string.msg_disconnected)
    }

    fun clearAntigravityWeb() {
        store.secure.putSecret(SecurePrefs.KEY_AGY_WEB_CONNECTED, null)
        expireDomainCookies("https://antigravity.google.com")
        repo.clearProviderState(ProviderId.ANTIGRAVITY)
        reloadCredentialStatus()
        _statusMessage.value = str(R.string.msg_disconnected)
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
        _statusMessage.value = if (ok) str(R.string.msg_test_sent) else str(R.string.msg_need_perm)
    }

    fun hasNotificationPermission(): Boolean = repo.notificationManager.hasNotificationPermission()

    fun canPostPromotedNotifications(): Boolean = ViveCodingService.canPostPromotedNotifications(app)

    fun openPromotedNotificationSettings() {
        ViveCodingService.openPromotedNotificationSettings(app)
    }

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
                    str(R.string.tile_title),
                    icon,
                    app.mainExecutor
                ) { resultCode ->
                    _statusMessage.value = when (resultCode) {
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                            str(R.string.msg_tile_added)
                        android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                            str(R.string.msg_tile_added)
                        else ->
                            str(R.string.msg_tile_manual)
                    }
                }
            } catch (_: Exception) {
                _statusMessage.value = str(R.string.msg_tile_manual)
            }
        } else {
            _statusMessage.value = str(R.string.msg_tile_manual)
        }
    }

    private fun pinWidgetComponent(widgetClass: Class<*>) {
        val manager = AppWidgetManager.getInstance(app)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.isRequestPinAppWidgetSupported) {
            val provider = ComponentName(app, widgetClass)
            manager.requestPinAppWidget(provider, null, null)
        } else {
            _statusMessage.value = str(R.string.msg_widget_manual)
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = transform(store.loadSettings())
        store.saveSettings(updated)
    }

    private fun readCredentialStatus(): CredentialStatus = CredentialStatus(
        hasCodexCookie = store.secure.hasSecret(SecurePrefs.KEY_CODEX_COOKIE),
        hasCodexOAuth = store.secure.hasSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN) ||
            store.secure.hasSecret(SecurePrefs.KEY_CODEX_REFRESH_TOKEN),
        hasClaudeCookie = store.secure.hasSecret(SecurePrefs.KEY_CLAUDE_COOKIE) ||
            store.secure.hasSecret(SecurePrefs.KEY_CLAUDE_SESSION_KEY),
        hasClaudeOAuth = store.secure.hasSecret(SecurePrefs.KEY_CLAUDE_OAUTH_TOKEN),
        hasAgyWeb = store.secure.hasSecret(SecurePrefs.KEY_AGY_WEB_CONNECTED)
    )
}
