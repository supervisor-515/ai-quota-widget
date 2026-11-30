package com.quotapulse.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.quotapulse.app.ui.theme.WarnColor

@Composable
fun ConnectionsScreen(
    credentials: CredentialStatus,
    codexOAuthPending: Boolean,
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
                text = "각 서비스에 로그인하면 5시간·주간 한도와 초기화 시간을 기기에서 직접 동기화합니다. 모든 인증 정보는 Android Keystore(AES-256)로 암호화 보관됩니다.",
                color = TextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }

        // 1. Codex (ChatGPT)
        item {
            val statusLabel = when {
                credentials.hasCodexCookie && credentials.hasCodexOAuth -> "OAuth + 웹 연동됨"
                credentials.hasCodexOAuth -> "OAuth 연동됨"
                credentials.hasCodexCookie -> "웹 연동됨"
                else -> "미연동"
            }
            SectionCard(
                title = "Codex (ChatGPT)",
                badgeText = statusLabel,
                badgeColor = if (credentials.hasCodexCookie || credentials.hasCodexOAuth) CodexColor else TextMuted
            ) {
                Text(
                    text = "시스템 브라우저로 ChatGPT OAuth 로그인을 진행하면 Google·Apple·이메일 계정 모두 바로 연동되며 토큰이 자동 갱신됩니다.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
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
                                text = "브라우저에서 로그인하면 자동으로 완료됩니다. 만약 브라우저가 '연결할 수 없음(localhost:1455)' 화면에서 멈추면 주소창 URL을 복사해 아래에 붙여넣으세요.",
                                color = WarnColor,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                            OutlinedTextField(
                                value = codexCallbackUrl,
                                onValueChange = { codexCallbackUrl = it },
                                label = { Text("콜백 URL (http://localhost:1455/auth/callback?...)") },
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
                    Text("인앱 웹 로그인 (보조)", color = TextSecondary)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = { showCodexManual = !showCodexManual }) {
                        Text(
                            if (showCodexManual) "토큰 직접 입력 닫기 ▲" else "OAuth 토큰 직접 입력 ▼",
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
                            text = "Codex OAuth의 access_token / refresh_token을 직접 입력해 연동할 수도 있습니다.",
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

        // 2. Claude Code
        item {
            val statusLabel = when {
                credentials.hasClaudeCookie && credentials.hasClaudeOAuth -> "웹 + OAuth 연동됨"
                credentials.hasClaudeCookie -> "웹 연동됨"
                credentials.hasClaudeOAuth -> "OAuth 연동됨"
                else -> "미연동"
            }
            SectionCard(
                title = "Claude Code",
                badgeText = statusLabel,
                badgeColor = if (credentials.hasClaudeCookie || credentials.hasClaudeOAuth) ClaudeColor else TextMuted
            ) {
                Text(
                    text = "claude.ai에 웹 로그인하면 5시간·주간 한도와 초기화 시간을 안정적으로 불러옵니다.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Button(
                    onClick = { onLaunchWebLogin(ProviderId.CLAUDE) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = ClaudeColor)
                ) {
                    Text("Claude 웹 로그인", color = Color(0xFF1F0B07), fontWeight = FontWeight.Bold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = { showClaudeManual = !showClaudeManual }) {
                        Text(
                            if (showClaudeManual) "쿠키·토큰 직접 입력 닫기 ▲" else "sessionKey / OAuth 직접 입력 ▼",
                            color = TextMuted,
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

        // 3. Antigravity (AGY)
        item {
            SectionCard(
                title = "Antigravity (Gemini · Claude/GPT)",
                badgeText = if (credentials.hasAgyWeb) "웹 연동됨" else "미연동",
                badgeColor = if (credentials.hasAgyWeb) GeminiColor else TextMuted
            ) {
                Text(
                    text = "Google 계정으로 Antigravity 공식 웹(Settings → Models)에 로그인하면 Gemini와 Claude/GPT 모델 그룹의 5시간·주간 한도와 초기화 시간을 자동으로 불러옵니다.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Button(
                    onClick = { onLaunchWebLogin(ProviderId.ANTIGRAVITY) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = GeminiColor)
                ) {
                    Text("Antigravity 웹 로그인", color = Color(0xFF04131E), fontWeight = FontWeight.Bold)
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
