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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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

@Composable
fun ConnectionsScreen(
    settings: AppSettings,
    credentials: CredentialStatus,
    bridgeTestResult: String?,
    onSelectSourceMode: (DataSourceMode) -> Unit,
    onSaveBridge: (url: String, token: String) -> Unit,
    onTestBridge: (url: String, token: String) -> Unit,
    onClearBridge: () -> Unit,
    onLaunchWebLogin: (ProviderId) -> Unit,
    onSaveCodexTokens: (access: String, refresh: String, accountId: String) -> Unit,
    onClearCodex: () -> Unit,
    onSaveClaudeTokens: (sessionKey: String, oauthToken: String) -> Unit,
    onClearClaude: () -> Unit
) {
    var bridgeUrl by remember(settings.bridgeBaseUrl) { mutableStateOf(settings.bridgeBaseUrl) }
    var bridgeToken by remember { mutableStateOf("") }

    var showCodexManual by remember { mutableStateOf(false) }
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

        // 1. Hybrid Data Source Mode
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

        // 2. PC Bridge / CodexBar serve
        item {
            SectionCard(
                title = "PC 브릿지 / CodexBar 연동",
                badgeText = if (settings.bridgeBaseUrl.isNotBlank()) "URL 설정됨" else "미설정",
                badgeColor = if (settings.bridgeBaseUrl.isNotBlank()) GeminiColor else TextMuted
            ) {
                Text(
                    text = "Codex · Claude · Antigravity(agy) 3개 모두 가장 안정적으로 동기화합니다. repo의 bridge/quotapulse_bridge.py 또는 codexbar serve 주소(LAN / Tailscale)를 입력하세요.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                OutlinedTextField(
                    value = bridgeUrl,
                    onValueChange = { bridgeUrl = it },
                    label = { Text("브릿지 URL (예: http://100.x.y.z:8765)") },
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

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF0E1420),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "PC 실행 예시:\npython3 bridge/quotapulse_bridge.py --port 8765\n또는:\ncodexbar serve --host 0.0.0.0 --port 8080 --dashboard-token TOKEN",
                        color = TextMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(10.dp)
                    )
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

        // 3. Codex Direct
        item {
            val statusLabel = when {
                credentials.hasCodexCookie && credentials.hasCodexOAuth -> "웹+OAuth 연동됨"
                credentials.hasCodexCookie -> "웹 로그인 연동됨"
                credentials.hasCodexOAuth -> "OAuth 연동됨"
                else -> "미연동"
            }
            SectionCard(
                title = "Codex (ChatGPT) 폰 단독 연동",
                badgeText = statusLabel,
                badgeColor = if (credentials.hasCodexCookie || credentials.hasCodexOAuth) CodexColor else TextMuted
            ) {
                Button(
                    onClick = { onLaunchWebLogin(ProviderId.CODEX) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = CodexColor)
                ) {
                    Text("ChatGPT 웹 로그인 (WebView)", color = Color(0xFF041C14), fontWeight = FontWeight.Bold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = { showCodexManual = !showCodexManual }) {
                        Text(
                            if (showCodexManual) "CLI OAuth 직접 입력 닫기 ▲" else "CLI OAuth 토큰 직접 입력 ▼",
                            color = TextSecondary,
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
                            text = "PC의 ~/.codex/auth.json 에서 tokens.access_token / refresh_token 을 붙여넣으면 자동 갱신됩니다.",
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

        // 4. Claude Code Direct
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

        // 5. Antigravity (agy) Info
        item {
            SectionCard(
                title = "Antigravity (agy) 연동 안내",
                badgeText = "PC 브릿지 전용",
                badgeColor = IndigoColor
            ) {
                Text(
                    text = "Google Antigravity 정책상 서드파티 모바일 앱에서 OAuth 토큰을 직접 재사용하는 것은 계정 정지 위험이 있습니다.\n\n대신 위 'PC 브릿지 / CodexBar 연동'을 연결하면 PC의 로컬 Antigravity(agy) 상태에서 Gemini 그룹(5h·주간)과 Claude/GPT 그룹(5h·주간) 한도를 안전하고 정확하게 받아와 홈 화면 위젯에 표시합니다.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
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
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
