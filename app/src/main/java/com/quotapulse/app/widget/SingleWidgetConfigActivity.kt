package com.quotapulse.app.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.ui.theme.CardSurface
import com.quotapulse.app.ui.theme.ClaudeColor
import com.quotapulse.app.ui.theme.CodexColor
import com.quotapulse.app.ui.theme.DarkBg
import com.quotapulse.app.ui.theme.GeminiColor
import com.quotapulse.app.ui.theme.IndigoColor
import com.quotapulse.app.ui.theme.QuotaPulseTheme
import com.quotapulse.app.ui.theme.TextMuted

class SingleWidgetConfigActivity : ComponentActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setResult(RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContent {
            QuotaPulseTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = DarkBg
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .systemBarsPadding()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "개별 위젯 서비스 선택",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "홈 화면에 표시할 AI 서비스 또는 Antigravity 모델 그룹을 선택하세요.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted
                        )
                        Spacer(Modifier.height(4.dp))

                        SingleWidgetTarget.entries.forEach { target ->
                            val accent = when (target) {
                                SingleWidgetTarget.CODEX -> CodexColor
                                SingleWidgetTarget.CLAUDE -> ClaudeColor
                                SingleWidgetTarget.ANTIGRAVITY_COMBINED,
                                SingleWidgetTarget.ANTIGRAVITY_GEMINI -> GeminiColor
                                SingleWidgetTarget.ANTIGRAVITY_CLAUDE_GPT -> IndigoColor
                            }
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectTarget(target) },
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = CardSurface)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = target.shortTitle,
                                            color = accent,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = target.label,
                                            color = TextMuted,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    Text(
                                        text = "선택 →",
                                        color = accent,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun selectTarget(target: SingleWidgetTarget) {
        val app = application as QuotaPulseApp
        app.store.saveSingleWidgetTarget(appWidgetId, target)

        val manager = AppWidgetManager.getInstance(this)
        SingleProviderWidgetProvider.updateWidget(this, manager, appWidgetId, isRefreshing = false)

        val result = Intent().apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        setResult(RESULT_OK, result)
        finish()
    }
}
