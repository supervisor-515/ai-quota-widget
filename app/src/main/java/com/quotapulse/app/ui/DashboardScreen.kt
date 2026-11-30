package com.quotapulse.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.ui.components.DotBar
import com.quotapulse.app.ui.components.DotNumber
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.components.PillButton
import com.quotapulse.app.ui.components.QuotaEntry
import com.quotapulse.app.ui.components.fillFraction
import com.quotapulse.app.ui.components.isLow
import com.quotapulse.app.ui.components.numberColor
import com.quotapulse.app.ui.components.quotaEntries
import com.quotapulse.app.ui.components.shown
import com.quotapulse.app.ui.theme.Alert
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.InkLine
import kotlinx.coroutines.delay

@Composable
fun DashboardScreen(
    snapshot: QuotaSnapshot,
    settings: AppSettings,
    isRefreshing: Boolean,
    viveEndsAtMs: Long,
    onRefresh: () -> Unit,
    onLoadDemo: () -> Unit,
    onNavigateConnections: () -> Unit,
    onViveCta: () -> Unit
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    val entries = quotaEntries(snapshot, settings.splitAntigravityGroups, nowMs)
    val allUnconfigured = snapshot.providers.values.all {
        it.status == ProviderStatus.NOT_CONFIGURED && it.windows.isEmpty()
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Mono(stringResource(R.string.home_header), bold = true, spacing = 2.sp)
            if (snapshot.isDemoData) {
                Spacer(Modifier.width(10.dp))
                Mono(stringResource(R.string.sample_badge), color = FgMuted, size = 10.sp)
            }
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = onRefresh,
                enabled = !isRefreshing,
                modifier = Modifier.size(44.dp).border(1.dp, Color333, CircleShape)
            ) {
                if (isRefreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Fg)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.home_refresh_a11y), tint = Fg, modifier = Modifier.size(18.dp))
                }
            }
        }

        if (allUnconfigured) {
            FirstRun(onConnect = onNavigateConnections, onSample = onLoadDemo)
            return@Column
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 20.dp)
        ) {
            item { Hero(entries, snapshot, settings, nowMs) }
            item { Spacer(Modifier.height(18.dp)); HorizontalDivider(color = InkLine) }
            entries.forEach { entry ->
                item {
                    EntryRow(entry, settings, nowMs, onNavigateConnections)
                    HorizontalDivider(color = InkLine)
                }
            }
            item {
                Spacer(Modifier.height(18.dp))
                val active = viveEndsAtMs > nowMs
                PillButton(
                    text = if (active) {
                        stringResource(R.string.home_vive_cta, TimeFormatter.formatViveClock(viveEndsAtMs - nowMs))
                    } else {
                        stringResource(R.string.home_vive_cta_idle)
                    },
                    onClick = onViveCta,
                    modifier = Modifier.fillMaxWidth(),
                    height = 48.dp
                )
            }
        }
    }
}

private val Color333 = androidx.compose.ui.graphics.Color(0xFF333333)

@Composable
private fun Hero(entries: List<QuotaEntry>, snapshot: QuotaSnapshot, settings: AppSettings, nowMs: Long) {
    val lowest = entries.filter { it.w5h != null }.minByOrNull { it.w5h!!.remainingPercent }
    Column(modifier = Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Mono(
            text = if (lowest != null) stringResource(R.string.home_lowest_label, lowest.shortLabel) else stringResource(R.string.unit_5h),
            color = FgMuted,
            size = 10.sp
        )
        val w = lowest?.w5h
        DotNumber(
            text = w?.shown(settings)?.toString() ?: stringResource(R.string.state_none),
            size = 112.sp,
            color = numberColor(w, settings)
        )
        val reset = w?.let { TimeFormatter.formatResetShort(it.resetsAtEpochMs, nowMs) }.orEmpty()
        val sync = if (snapshot.lastSyncedEpochMs > 0L) {
            stringResource(R.string.home_sync, TimeFormatter.formatClockTime(snapshot.lastSyncedEpochMs))
        } else {
            stringResource(R.string.state_none)
        }
        Mono(text = listOf(reset, sync).filter { it.isNotBlank() }.joinToString(" · "), color = FgMuted, size = 11.sp)
    }
}

@Composable
private fun EntryRow(entry: QuotaEntry, settings: AppSettings, nowMs: Long, onLogin: () -> Unit) {
    val q = entry.quota
    val needsLogin = q.status == ProviderStatus.UNAUTHENTICATED
    val none = entry.w5h == null && entry.w7d == null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (needsLogin) Modifier.clickable(onClick = onLogin) else Modifier)
            .padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Mono(entry.label, bold = true, size = 12.sp, color = if (entry.w5h?.isLow(settings) == true) Alert else Fg, modifier = Modifier.weight(1f))
            when {
                needsLogin -> Mono(stringResource(R.string.state_login), color = Alert, size = 11.sp, bold = true)
                none -> DotNumber(stringResource(R.string.state_none), 28.sp, color = Color333)
                else -> DotNumber(entry.w5h?.shown(settings)?.toString() ?: stringResource(R.string.state_none), 28.sp, color = numberColor(entry.w5h, settings))
            }
        }
        if (!none) {
            DotBar(
                progress = entry.w5h?.fillFraction(settings) ?: 0f,
                fill = if (entry.w5h?.isLow(settings) == true) Alert else Fg
            )
            Row {
                val r5 = entry.w5h?.let { TimeFormatter.formatResetShort(it.resetsAtEpochMs, nowMs) }.orEmpty()
                Mono("${stringResource(R.string.unit_5h)} $r5".trim(), color = FgMuted, size = 10.sp, modifier = Modifier.weight(1f))
                entry.w7d?.let { w ->
                    val r7 = TimeFormatter.formatResetShort(w.resetsAtEpochMs, nowMs)
                    Mono("${stringResource(R.string.unit_weekly, w.shown(settings))} $r7".trim(), color = FgMuted, size = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun FirstRun(onConnect: () -> Unit, onSample: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        Spacer(Modifier.weight(1f))
        HorizontalDivider(color = InkLine)
        listOf("GPT", "CLAUDE", "GEMINI").forEach { name ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Mono(name, bold = true, size = 12.sp, modifier = Modifier.weight(1f))
                DotNumber(stringResource(R.string.state_none), 40.sp, color = Color333)
            }
            HorizontalDivider(color = InkLine)
        }
        Spacer(Modifier.weight(1f))
        PillButton(stringResource(R.string.onboard_connect), onConnect, Modifier.fillMaxWidth(), height = 52.dp)
        Spacer(Modifier.height(8.dp))
        PillButton(stringResource(R.string.onboard_sample), onSample, Modifier.fillMaxWidth(), primary = false, height = 48.dp)
    }
}

