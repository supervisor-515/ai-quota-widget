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
import com.quotapulse.app.data.model.QuotaSnapshot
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
    val hasClaudeOAuth: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as QuotaPulseApp
    private val store = app.store
    private val repo = app.repository

    val snapshot: StateFlow<QuotaSnapshot> = store.snapshotFlow
    val settings: StateFlow<AppSettings> = store.settingsFlow

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _bridgeTestResult = MutableStateFlow<String?>(null)
    val bridgeTestResult: StateFlow<String?> = _bridgeTestResult.asStateFlow()

    private val _credentials = MutableStateFlow(readCredentialStatus())
    val credentials: StateFlow<CredentialStatus> = _credentials.asStateFlow()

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
        val manager = AppWidgetManager.getInstance(app)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.isRequestPinAppWidgetSupported) {
            val provider = ComponentName(
                app,
                if (isCombined) AllQuotaWidgetProvider::class.java else SingleProviderWidgetProvider::class.java
            )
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
        hasClaudeOAuth = store.secure.hasSecret(SecurePrefs.KEY_CLAUDE_OAUTH_TOKEN)
    )
}
