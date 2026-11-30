package com.quotapulse.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.ui.theme.CardSurface
import com.quotapulse.app.ui.theme.GeminiColor
import com.quotapulse.app.ui.theme.IndigoColor
import com.quotapulse.app.ui.theme.TextMuted
import com.quotapulse.app.ui.theme.TextPrimary
import com.quotapulse.app.ui.theme.TextSecondary
import kotlin.math.roundToInt

/**
 * Dialog allowing phone-only users (without a PC bridge) to quickly track Antigravity (agy)
 * quotas either by pasting `Settings > Models` / `/usage` text or adjusting quick sliders + reset timers.
 * Pre-fills current saved values from [currentQuota] when available.
 */
@Composable
fun AntigravityQuickInputDialog(
    currentQuota: ProviderQuota? = null,
    onDismiss: () -> Unit,
    onApplyPaste: (rawText: String, isRemaining: Boolean) -> Boolean,
    onApplyManual: (
        g5hRem: Int,
        g5hReset: String,
        g7dRem: Int,
        g7dReset: String,
        c5hRem: Int,
        c5hReset: String,
        c7dRem: Int,
        c7dReset: String
    ) -> Unit
) {
    val nowMs = remember { System.currentTimeMillis() }
    val projected = remember(currentQuota) { currentQuota?.withAutoResetApplied(nowMs) }

    fun initialRemaining(kind: WindowKind, group: String): Int =
        projected?.windowFor(kind, group)?.remainingPercent?.roundToInt()?.coerceIn(0, 100) ?: 100

    fun initialResetText(kind: WindowKind, group: String, fallback: String): String {
        val w = projected?.windowFor(kind, group) ?: return fallback
        val cd = TimeFormatter.formatCountdown(w.resetsAtEpochMs, null, nowMs)
        return if (cd.isBlank() || cd == "곧 리셋") fallback else cd
    }

    var tab by remember { mutableIntStateOf(0) } // 0 = quick sliders, 1 = text paste
    var pasteText by remember { mutableStateOf("") }
    var pasteIsRemaining by remember { mutableStateOf(true) }

    var g5h by remember { mutableIntStateOf(initialRemaining(WindowKind.FIVE_HOUR, "Gemini")) }
    var g5hReset by remember { mutableStateOf(initialResetText(WindowKind.FIVE_HOUR, "Gemini", "5h")) }
    var g7d by remember { mutableIntStateOf(initialRemaining(WindowKind.WEEKLY, "Gemini")) }
    var g7dReset by remember { mutableStateOf(initialResetText(WindowKind.WEEKLY, "Gemini", "6d 23h")) }

    var c5h by remember { mutableIntStateOf(initialRemaining(WindowKind.FIVE_HOUR, "Claude/GPT")) }
    var c5hReset by remember { mutableStateOf(initialResetText(WindowKind.FIVE_HOUR, "Claude/GPT", "5h")) }
    var c7d by remember { mutableIntStateOf(initialRemaining(WindowKind.WEEKLY, "Claude/GPT")) }
    var c7dReset by remember { mutableStateOf(initialResetText(WindowKind.WEEKLY, "Claude/GPT", "6d 23h")) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(
                text = "Antigravity (agy) 빠른 입력",
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "입력한 리셋 시간이 지나면 PC가 없어도 위젯이 자동으로 100% 리셋 상태로 갱신되고 정확한 시각에 알림을 보냅니다.",
                    color = TextMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        label = { Text("슬라이더 입력") }
                    )
                    FilterChip(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        label = { Text("/usage 붙여넣기") }
                    )
                }

                if (tab == 0) {
                    Text("Gemini 그룹 (남은 한도 %)", color = GeminiColor, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    QuickSliderRow("5시간 남음", g5h) { g5h = it }
                    OutlinedTextField(
                        value = g5hReset,
                        onValueChange = { g5hReset = it },
                        label = { Text("Gemini 5h 리셋까지 (예: 3h 20m)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    QuickSliderRow("주간 남음", g7d) { g7d = it }
                    OutlinedTextField(
                        value = g7dReset,
                        onValueChange = { g7dReset = it },
                        label = { Text("Gemini 주간 리셋까지 (예: 4d 10h)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(4.dp))
                    Text("Claude / GPT 그룹 (남은 한도 %)", color = IndigoColor, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    QuickSliderRow("5시간 남음", c5h) { c5h = it }
                    OutlinedTextField(
                        value = c5hReset,
                        onValueChange = { c5hReset = it },
                        label = { Text("Claude/GPT 5h 리셋까지 (예: 2h 10m)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    QuickSliderRow("주간 남음", c7d) { c7d = it }
                    OutlinedTextField(
                        value = c7dReset,
                        onValueChange = { c7dReset = it },
                        label = { Text("Claude/GPT 주간 리셋까지 (예: 5d 2h)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = pasteIsRemaining,
                            onClick = { pasteIsRemaining = true },
                            label = { Text("남은 % 기준") }
                        )
                        FilterChip(
                            selected = !pasteIsRemaining,
                            onClick = { pasteIsRemaining = false },
                            label = { Text("사용 % 기준") }
                        )
                    }
                    OutlinedTextField(
                        value = pasteText,
                        onValueChange = { pasteText = it },
                        label = { Text("Models / agy /usage 텍스트 붙여넣기") },
                        placeholder = {
                            Text(
                                "예:\nGemini: Weekly 82% (resets in 4d 6h), Five Hour 95% (resets in 3h 10m)\nClaude/GPT: Weekly 64% (resets in 2d 5h), Five Hour 20% (resets in 45m)",
                                fontSize = 11.sp
                            )
                        },
                        minLines = 4,
                        maxLines = 7,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (tab == 0) {
                        onApplyManual(g5h, g5hReset, g7d, g7dReset, c5h, c5hReset, c7d, c7dReset)
                        onDismiss()
                    } else {
                        if (onApplyPaste(pasteText, pasteIsRemaining)) {
                            onDismiss()
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = GeminiColor)
            ) {
                Text("위젯에 반영", color = Color(0xFF04131E), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("취소", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun QuickSliderRow(label: String, value: Int, onChange: (Int) -> Unit) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, color = TextSecondary, fontSize = 12.sp)
            Text("${value}%", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt().coerceIn(0, 100)) },
            valueRange = 0f..100f
        )
    }
}
