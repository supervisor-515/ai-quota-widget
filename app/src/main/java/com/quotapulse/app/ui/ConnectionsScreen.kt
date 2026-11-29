package com.quotapulse.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DataSourceMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.network.DiscoveredBridge
import com.quotapulse.app.ui.theme.BorderSubtle
import com.quotapulse.app.ui.theme.CardSurface
import com.quotapulse.app.ui.theme.CardSurfaceAlt
import com.quotapulse.app.ui.theme.ClaudeColor
import com.quotapulse.app.ui.theme.CodexColor
import com.quotapulse.app.ui.theme.DangerColor
import com.quotapulse.app.ui.theme.GeminiColor
import com.quotapulse.app.ui.theme.IndigoColor
import com.quotapulse.app.ui.theme.TextMuted
import com.quotapulse.app.ui.theme.TextPrimary
import com.quotapulse.app.ui.theme.TextSecondary
import com.quotapulse.app.ui.theme.WarnColor

@Composable
fun ConnectionsScreen(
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
    onStartCodexBrowserOAuth: () -> Unit,
    onCompleteCodexOAuthManualUrl: (String) -> Unit,
    onLaunchWebLogin: (ProviderId) -> Unit,
    onSaveCodexTokens: (access: String, refresh: String, accountId: String) -> Unit,
    onClearCodex: () -> Unit,
    onSaveClaudeTokens: (sessionKey: String, oauthToken: String) -> Unit,
    onClearClaude: () -> Unit,
    onOpenAntigravityQuickInput: () -> Unit,
    onClearAntigravity: () -> Unit
) {
    var bridgeUrl by remember(settings.bridgeBaseUrl) { mutableStateOf(settings.bridgeBaseUrl) }
    var bridgeToken by remember { mutableStateOf("") }

    var showCodexManual by remember { mutableStateOf(false) }
    var codexCallbackUrl by remember { mutableStateOf("") }
    var codexAccess by remember { mutableStateOf("") }
    var codexRefresh by remember { mutableStateOf("") }
    var codexAccountId by remember { mutableStateOf("") }

    var showClaudeManual by remember { mutableStateOf(false) }
    var claudeSessionKey by remember { mutableStateOf("") }
    var claudeOAuth by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "서비스 연동",
                color = TextPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "모든 토큰과 쿠키는 기기 내 Android Keystore(AES-256)로 암호화 보관됩니다.",
                color = TextMuted,
                fontSize = 12.sp
            )
        }

        // 1. Codex Direct (Browser OAuth PKCE first + fixed WebView)
        item {
            val statusLabel = when {
                credentials.hasCodexCookie && credentials.hasCodexOAuth -> "브라우저+웹 연동됨"
                credentials.hasCodexOAuth -> "OAuth 연동됨"
                credentials.hasCodexCookie -> "웹 로그인 연동됨"
                else -> "미연동"
            }
            SectionCard(
                title = "Codex (ChatGPT) 폰 단독 연동",
                badgeText = statusLabel,
                badgeColor = if (credentials.hasCodexCookie || credentials.hasCodexOAuth) CodexColor else TextMuted
            ) {
                Text(
                    text = "시스템 Chrome 브라우저로 정식 Codex OAuth 로그인을 진행하면 Google/Apple/이메일 계정 모두 바로 연동되고 자동 갱신됩니다.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Button(
                    onClick = onStartCodexBrowserOAuth,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = CodexColor)
                ) {
                    Text(
                        text = if (codexOAuthPending) "브라우저 로그인 대기 중... (다시 열기)" else "ChatGPT 브라우저 로그인 (추천)",
                        color = Color(0xFF041C14),
                        fontWeight = FontWeight.Bold
                    )
                }

                if (codexOAuthPending) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CardSurfaceAlt,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "브라우저에서 로그인하면 자동으로 완료됩니다. 만약 브라우저가 '연결할 수 없음(localhost:1455)' 화면에 멈추면 주소창 URL을 복사해 아래에 붙여넣으세요.",
                                color = WarnColor,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                            OutlinedTextField(
                                value = codexCallbackUrl,
                                onValueChange = { codexCallbackUrl = it },
                                label = { Text("http://localhost:1455/auth/callback?code=... 붙여넣기") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    onCompleteCodexOAuthManualUrl(codexCallbackUrl)
                                    codexCallbackUrl = ""
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("콜백 URL로 로그인 완료")
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = { onLaunchWebLogin(ProviderId.CODEX) },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, BorderSubtle)
                ) {
                    Text("인앱 WebView 로그인 (보조)", color = TextSecondary)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = { showCodexManual = !showCodexManual }) {
                        Text(
                            if (showCodexManual) "CLI OAuth 직접 입력 닫기 ▲" else "CLI OAuth 토큰 직접 입력 ▼",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    if (credentials.hasCodexCookie || credentials.hasCodexOAuth) {
                        TextButton(onClick = onClearCodex) {
                            Text("연동 해제", color = DangerColor, fontSize = 12.sp)
                        }
                    }
                }

                AnimatedVisibility(visible = showCodexManual) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "PC의 ~/.codex/auth.json 에서 tokens.access_token / refresh_token 을 붙여넣을 수도 있습니다.",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                        OutlinedTextField(
                            value = codexAccess,
                            onValueChange = { codexAccess = it },
                            label = { Text("Access Token") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = codexRefresh,
                            onValueChange = { codexRefresh = it },
                            label = { Text("Refresh Token (자동 갱신용)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = codexAccountId,
                            onValueChange = { codexAccountId = it },
                            label = { Text("ChatGPT Account ID (선택)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                onSaveCodexTokens(codexAccess, codexRefresh, codexAccountId)
                                codexAccess = ""
                                codexRefresh = ""
                                codexAccountId = ""
                                showCodexManual = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Codex 토큰 저장 및 동기화")
                        }
                    }
                }
            }
        }

        // 2. Claude Code Direct
        item {
            val statusLabel = when {
                credentials.hasClaudeCookie && credentials.hasClaudeOAuth -> "웹+OAuth 연동됨"
                credentials.hasClaudeCookie -> "웹 세션 연동됨"
                credentials.hasClaudeOAuth -> "OAuth 연동됨"
                else -> "미연동"
            }
            SectionCard(
                title = "Claude Code 폰 단독 연동",
                badgeText = statusLabel,
                badgeColor = if (credentials.hasClaudeCookie || credentials.hasClaudeOAuth) ClaudeColor else TextMuted
            ) {
                Text(
                    text = "Anthropic OAuth 사용량 API는 429 제한이 잦아, 웹 로그인(sessionKey 쿠키) 방식을 권장합니다.",
                    color = TextMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                Button(
                    onClick = { onLaunchWebLogin(ProviderId.CLAUDE) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = ClaudeColor)
                ) {
                    Text("Claude 웹 로그인 (WebView)", color = Color(0xFF1F0B07), fontWeight = FontWeight.Bold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = { showClaudeManual = !showClaudeManual }) {
                        Text(
                            if (showClaudeManual) "쿠키/토큰 직접 입력 닫기 ▲" else "sessionKey / OAuth 직접 입력 ▼",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    if (credentials.hasClaudeCookie || credentials.hasClaudeOAuth) {
                        TextButton(onClick = onClearClaude) {
                            Text("연동 해제", color = DangerColor, fontSize = 12.sp)
                        }
                    }
                }

                AnimatedVisibility(visible = showClaudeManual) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = claudeSessionKey,
                            onValueChange = { claudeSessionKey = it },
                            label = { Text("claude.ai sessionKey 쿠키 (sk-ant-sid...)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = claudeOAuth,
                            onValueChange = { claudeOAuth = it },
                            label = { Text("Claude Code OAuth Access Token (선택)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                onSaveClaudeTokens(claudeSessionKey, claudeOAuth)
                                claudeSessionKey = ""
                                claudeOAuth = ""
                                showClaudeManual = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Claude 인증 저장 및 동기화")
                        }
                    }
                }
            }
        }

        // 3. Antigravity (agy) — Phone-only official web login + quick input
        item {
            SectionCard(
                title = "Antigravity (agy) 폰 단독 연동",
                badgeText = if (credentials.hasAgyWeb) "웹 로그인 연동됨" else "미연동",
                badgeColor = if (credentials.hasAgyWeb) GeminiColor else TextMuted
            ) {
                Text(
                    text = "PC 없이 공식 웹(antigravity.google.com/remote)에 로그인하면 Settings → Models의 Gemini · Claude/GPT 5시간·주간 한도와 리셋 시간을 자동으로 읽어옵니다.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Button(
                    onClick = { onLaunchWebLogin(ProviderId.ANTIGRAVITY) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = GeminiColor)
                ) {
                    Text("Antigravity 웹 로그인 (PC 없이 폰 단독)", color = Color(0xFF04131E), fontWeight = FontWeight.Bold)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onOpenAntigravityQuickInput) {
                        Text("수동 입력 / 붙여넣기 (보조)", color = IndigoColor, fontSize = 12.sp)
                    }
                    if (credentials.hasAgyWeb) {
                        TextButton(onClick = onClearAntigravity) {
                            Text("연동 해제", color = DangerColor, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // 4. PC Bridge / CodexBar serve + LAN Auto-Discovery
        item {
            SectionCard(
                title = "PC 브릿지 / CodexBar 연동 (선택)",
                badgeText = if (settings.bridgeBaseUrl.isNotBlank()) "URL 설정됨" else "미설정",
                badgeColor = if (settings.bridgeBaseUrl.isNotBlank()) GeminiColor else TextMuted
            ) {
                Text(
                    text = "PC에서 quotapulse_bridge.py 또는 codexbar serve를 실행하면 Antigravity 포함 3개 한도를 자동 동기화합니다.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                OutlinedButton(
                    onClick = onScanLanBridges,
                    enabled = !isScanningLan,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, GeminiColor)
                ) {
                    if (isScanningLan) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = GeminiColor
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("같은 Wi-Fi에서 PC 브릿지 찾는 중...", color = GeminiColor)
                    } else {
                        Text("같은 Wi-Fi에서 PC 브릿지 자동 찾기", color = GeminiColor)
                    }
                }

                if (discoveredBridges.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        discoveredBridges.forEach { found ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = CardSurfaceAlt,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { bridgeUrl = found.url }
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(found.label, color = GeminiColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Text(found.url, color = TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                    }
                                    Text("선택", color = GeminiColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = bridgeUrl,
                    onValueChange = { bridgeUrl = it },
                    label = { Text("브릿지 URL (예: http://192.168.0.10:8765)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = bridgeToken,
                    onValueChange = { bridgeToken = it },
                    label = {
                        Text(
                            if (credentials.hasBridgeToken) "Bearer 토큰 (저장됨 · 변경 시만 입력)"
                            else "Bearer 토큰 (선택)"
                        )
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = { onTestBridge(bridgeUrl, bridgeToken) },
                        modifier = Modifier.weight(1f),
                        border = BorderStroke(1.dp, GeminiColor)
                    ) {
                        Text("연결 테스트", color = GeminiColor)
                    }
                    Button(
                        onClick = {
                            onSaveBridge(bridgeUrl, bridgeToken)
                            bridgeToken = ""
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = GeminiColor)
                    ) {
                        Text("저장", color = Color(0xFF04131E), fontWeight = FontWeight.Bold)
                    }
                }

                if (!bridgeTestResult.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CardSurfaceAlt,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = bridgeTestResult,
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (settings.bridgeBaseUrl.isNotBlank() || credentials.hasBridgeToken) {
                    TextButton(onClick = {
                        bridgeUrl = ""
                        bridgeToken = ""
                        onClearBridge()
                    }) {
                        Text("브릿지 설정 초기화", color = DangerColor, fontSize = 12.sp)
                    }
                }
            }
        }

        // 5. Hybrid Data Source Mode
        item {
            SectionCard(title = "데이터 수집 모드") {
                DataSourceMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectSourceMode(mode) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(
                            selected = settings.sourceMode == mode,
                            onClick = { onSelectSourceMode(mode) }
                        )
                        Column(modifier = Modifier.padding(top = 10.dp)) {
                            Text(
                                text = mode.label,
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = mode.description,
                                color = TextMuted,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
fun SectionCard(
    title: String,
    badgeText: String? = null,
    badgeColor: Color = GeminiColor,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                    modifier = Modifier.weight(1f)
                )
                if (!badgeText.isNullOrBlank()) {
                    PillBadge(text = badgeText, color = badgeColor)
                }
            }
            content()
        }
    }
}
