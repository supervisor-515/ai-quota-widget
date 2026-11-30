package com.quotapulse.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DataSourceMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.network.DiscoveredBridge
import com.quotapulse.app.ui.components.Segmented
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.components.PillButton
import com.quotapulse.app.ui.theme.Alert
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.InkLine
import com.quotapulse.app.ui.theme.MonoFont

@Composable
fun ConnectionsScreen(
    snapshot: QuotaSnapshot,
    settings: AppSettings,
    credentials: CredentialStatus,
    bridgeTestResult: String?,
    codexOAuthPending: Boolean,
    isScanningLan: Boolean,
    discoveredBridges: List<DiscoveredBridge>,
    onSelectSourceMode: (DataSourceMode) -> Unit,
    onSaveBridge: (url: String, token: String) -> Unit,
    onTestBridge: (url: String, token: String) -> Unit,
    onClearBridge: () -> Unit,
    onScanLanBridges: () -> Unit,
    onApplyBridgePairingUri: (String) -> Boolean,
    onStartCodexBrowserOAuth: () -> Unit,
    onCompleteCodexOAuthManualUrl: (String) -> Unit,
    onLaunchWebLogin: (ProviderId) -> Unit,
    onSaveCodexTokens: (access: String, refresh: String, accountId: String) -> Unit,
    onClearCodex: () -> Unit,
    onSaveClaudeTokens: (sessionKey: String, oauthToken: String) -> Unit,
    onClearClaude: () -> Unit,
    onClearAntigravity: () -> Unit
) {
    var open by remember { mutableStateOf<ProviderId?>(null) }
    var callbackUrl by remember { mutableStateOf("") }
    var codexAccess by remember { mutableStateOf("") }
    var codexRefresh by remember { mutableStateOf("") }
    var codexAccount by remember { mutableStateOf("") }
    var claudeSession by remember { mutableStateOf("") }
    var claudeOAuth by remember { mutableStateOf("") }
    var bridgeUrl by remember(settings.bridgeBaseUrl) { mutableStateOf(settings.bridgeBaseUrl) }
    var bridgeToken by remember { mutableStateOf("") }
    var pairing by remember { mutableStateOf("") }
    var showPair by remember { mutableStateOf(false) }

    val codexOn = credentials.hasCodexCookie || credentials.hasCodexOAuth
    val claudeOn = credentials.hasClaudeCookie || credentials.hasClaudeOAuth
    val agyOn = credentials.hasAgyWeb

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 24.dp)
    ) {
        item {
            Mono(stringResource(R.string.connect_header), bold = true, spacing = 2.sp)
            Spacer(Modifier.height(22.dp))
            HorizontalDivider(color = InkLine)
        }

        // GPT CODEX
        item {
            ServiceRow(
                label = stringResource(R.string.svc_gpt),
                connected = codexOn,
                needsLogin = snapshot[ProviderId.CODEX].status == ProviderStatus.UNAUTHENTICATED,
                expanded = open == ProviderId.CODEX,
                onToggle = { open = if (open == ProviderId.CODEX) null else ProviderId.CODEX },
                onLogin = onStartCodexBrowserOAuth
            ) {
                if (codexOAuthPending) {
                    Mono(stringResource(R.string.connect_oauth_pending), color = FgMuted, size = 10.sp)
                    MonoField(callbackUrl, { callbackUrl = it }, stringResource(R.string.connect_callback_url), secret = false)
                    PillButton(stringResource(R.string.connect_done), {
                        onCompleteCodexOAuthManualUrl(callbackUrl); callbackUrl = ""
                    }, Modifier.fillMaxWidth())
                }
                PillButton(stringResource(R.string.connect_web_login), { onLaunchWebLogin(ProviderId.CODEX) }, Modifier.fillMaxWidth(), primary = false)
                Mono(stringResource(R.string.connect_token_toggle), color = FgMuted, size = 10.sp)
                MonoField(codexAccess, { codexAccess = it }, stringResource(R.string.connect_access_token))
                MonoField(codexRefresh, { codexRefresh = it }, stringResource(R.string.connect_refresh_token))
                MonoField(codexAccount, { codexAccount = it }, stringResource(R.string.connect_account_id), secret = false)
                PillButton(stringResource(R.string.connect_save), {
                    onSaveCodexTokens(codexAccess, codexRefresh, codexAccount)
                    codexAccess = ""; codexRefresh = ""; codexAccount = ""; open = null
                }, Modifier.fillMaxWidth())
                if (codexOn) {
                    Disconnect { onClearCodex(); open = null }
                }
            }
        }

        // CLAUDE CODE
        item {
            ServiceRow(
                label = stringResource(R.string.svc_claude),
                connected = claudeOn,
                needsLogin = snapshot[ProviderId.CLAUDE].status == ProviderStatus.UNAUTHENTICATED,
                expanded = open == ProviderId.CLAUDE,
                onToggle = { open = if (open == ProviderId.CLAUDE) null else ProviderId.CLAUDE },
                onLogin = { onLaunchWebLogin(ProviderId.CLAUDE) }
            ) {
                Mono(stringResource(R.string.connect_token_toggle), color = FgMuted, size = 10.sp)
                MonoField(claudeSession, { claudeSession = it }, stringResource(R.string.connect_session_key))
                MonoField(claudeOAuth, { claudeOAuth = it }, stringResource(R.string.connect_oauth_token))
                PillButton(stringResource(R.string.connect_save), {
                    onSaveClaudeTokens(claudeSession, claudeOAuth)
                    claudeSession = ""; claudeOAuth = ""; open = null
                }, Modifier.fillMaxWidth())
                if (claudeOn) {
                    Disconnect { onClearClaude(); open = null }
                }
            }
        }

        // GEMINI AGY
        item {
            ServiceRow(
                label = stringResource(R.string.svc_gemini),
                connected = agyOn,
                needsLogin = snapshot[ProviderId.ANTIGRAVITY].status == ProviderStatus.UNAUTHENTICATED,
                expanded = open == ProviderId.ANTIGRAVITY,
                onToggle = { open = if (open == ProviderId.ANTIGRAVITY) null else ProviderId.ANTIGRAVITY },
                onLogin = { onLaunchWebLogin(ProviderId.ANTIGRAVITY) }
            ) {
                PillButton(stringResource(R.string.connect_login_btn), { onLaunchWebLogin(ProviderId.ANTIGRAVITY) }, Modifier.fillMaxWidth(), primary = false)
                if (agyOn) {
                    Disconnect { onClearAntigravity(); open = null }
                }
            }
        }

        // PC BRIDGE (optional)
        item {
            Spacer(Modifier.height(26.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Mono(stringResource(R.string.connect_bridge_label), color = FgMuted, size = 10.sp, modifier = Modifier.weight(1f))
                if (isScanningLan) {
                    Mono(stringResource(R.string.connect_bridge_scanning), color = FgMuted, size = 10.sp)
                } else {
                    PillButton(stringResource(R.string.connect_bridge_scan), onScanLanBridges, primary = false, height = 32.dp)
                }
                Spacer(Modifier.padding(horizontal = 3.dp))
                PillButton(stringResource(R.string.connect_bridge_pair), { showPair = !showPair }, primary = false, height = 32.dp)
            }
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                discoveredBridges.forEach { found ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .border(1.dp, InkLine, RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Mono(found.label, bold = true, size = 12.sp, spacing = 0.sp)
                            Mono(found.url, color = FgMuted, size = 10.sp, spacing = 0.sp)
                        }
                        PillButton(stringResource(R.string.connect_bridge_use), { bridgeUrl = found.url }, primary = false, height = 32.dp)
                    }
                }
                AnimatedVisibility(visible = showPair) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MonoField(pairing, { pairing = it }, "quotapulse://bridge?…", secret = false)
                        PillButton(stringResource(R.string.connect_done), {
                            if (onApplyBridgePairingUri(pairing)) { pairing = ""; showPair = false }
                        }, Modifier.fillMaxWidth())
                    }
                }
                MonoField(bridgeUrl, { bridgeUrl = it }, stringResource(R.string.connect_bridge_url), secret = false)
                MonoField(bridgeToken, { bridgeToken = it }, stringResource(R.string.connect_bridge_token))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.connect_bridge_test), { onTestBridge(bridgeUrl, bridgeToken) }, Modifier.weight(1f), primary = false, height = 40.dp)
                    PillButton(stringResource(R.string.connect_save), { onSaveBridge(bridgeUrl, bridgeToken) }, Modifier.weight(1f), height = 40.dp)
                }
                if (!bridgeTestResult.isNullOrBlank()) {
                    Mono(bridgeTestResult, color = FgMuted, size = 10.sp, spacing = 0.sp)
                }
                if (settings.bridgeBaseUrl.isNotBlank()) {
                    Disconnect { onClearBridge(); bridgeUrl = "" }
                }
            }
        }

        // SOURCE
        item {
            Spacer(Modifier.height(22.dp))
            HorizontalDivider(color = InkLine)
            Row(modifier = Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Mono(stringResource(R.string.connect_source_label), size = 12.sp, spacing = 0.sp, modifier = Modifier.weight(1f))
                Segmented(
                    listOf(
                        DataSourceMode.AUTO to stringResource(R.string.connect_source_auto),
                        DataSourceMode.BRIDGE_ONLY to stringResource(R.string.connect_source_pc),
                        DataSourceMode.DIRECT_ONLY to stringResource(R.string.connect_source_phone)
                    ),
                    settings.sourceMode,
                    onSelectSourceMode
                )
            }
            HorizontalDivider(color = InkLine)
        }

        item {
            Spacer(Modifier.height(22.dp))
            Mono(stringResource(R.string.connect_keystore_note), color = FgMuted, size = 10.sp)
        }
    }
}

@Composable
private fun ServiceRow(
    label: String,
    connected: Boolean,
    needsLogin: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onLogin: () -> Unit,
    details: @Composable () -> Unit
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Mono(
                text = if (needsLogin) "$label ●" else label,
                bold = true,
                size = 12.sp,
                color = if (needsLogin) Alert else Fg,
                modifier = Modifier.weight(1f)
            )
            when {
                needsLogin || !connected -> PillButton(
                    stringResource(R.string.connect_login_btn), onLogin,
                    primary = needsLogin || !connected, height = 36.dp
                )
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Mono(stringResource(R.string.state_on), color = FgMuted, size = 10.sp)
                    Spacer(Modifier.padding(horizontal = 6.dp))
                    PillButton(stringResource(R.string.connect_manage_btn), onToggle, primary = false, height = 36.dp)
                }
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) { details() }
        }
        HorizontalDivider(color = InkLine)
    }
}

@Composable
private fun Disconnect(onClick: () -> Unit) {
    Mono(
        text = stringResource(R.string.connect_disconnect),
        color = Alert,
        size = 11.sp,
        bold = true,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 8.dp)
    )
}

@Composable
private fun MonoField(value: String, onChange: (String) -> Unit, label: String, secret: Boolean = true) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Mono(label, color = FgMuted, size = 10.sp) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        textStyle = TextStyle(fontFamily = MonoFont, fontSize = 12.sp, color = Fg),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Fg,
            unfocusedBorderColor = InkLine,
            cursorColor = Fg
        ),
        modifier = Modifier.fillMaxWidth()
    )
}
