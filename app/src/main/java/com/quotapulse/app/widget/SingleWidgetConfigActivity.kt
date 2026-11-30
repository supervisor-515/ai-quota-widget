package com.quotapulse.app.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.Ink
import com.quotapulse.app.ui.theme.InkLine
import com.quotapulse.app.ui.theme.QuotaPulseTheme

class SingleWidgetConfigActivity : ComponentActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Ink)
                        .systemBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Mono(stringResource(R.string.w_picker_title), bold = true, size = 13.sp, spacing = 0.sp)
                    Spacer(Modifier.height(22.dp))
                    HorizontalDivider(color = InkLine)
                    SingleWidgetTarget.entries.forEach { target ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectTarget(target) }
                                .padding(vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Mono(stringResource(optionRes(target)), bold = true, size = 12.sp, modifier = Modifier.weight(1f))
                            Mono("→", color = FgMuted, size = 12.sp)
                        }
                        HorizontalDivider(color = InkLine)
                    }
                }
            }
        }
    }

    private fun optionRes(target: SingleWidgetTarget): Int = when (target) {
        SingleWidgetTarget.CODEX -> R.string.w_picker_opt_gpt
        SingleWidgetTarget.CLAUDE -> R.string.w_picker_opt_claude
        SingleWidgetTarget.ANTIGRAVITY_COMBINED -> R.string.w_picker_opt_agy
        SingleWidgetTarget.ANTIGRAVITY_GEMINI -> R.string.w_picker_opt_agy_gemini
        SingleWidgetTarget.ANTIGRAVITY_CLAUDE_GPT -> R.string.w_picker_opt_agy_cgpt
    }

    private fun selectTarget(target: SingleWidgetTarget) {
        val app = application as QuotaPulseApp
        app.store.saveSingleWidgetTarget(appWidgetId, target)

        val manager = AppWidgetManager.getInstance(this)
        SingleProviderWidgetProvider.updateWidget(this, manager, appWidgetId, isRefreshing = false)

        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }
}
