package com.prism.music.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.prism.music.R
import com.prism.music.data.CheckStatus
import com.prism.music.data.LiveProbe
import com.prism.music.data.SelfTest
import com.prism.music.data.SelfTestCheck
import com.prism.music.data.SelfTestChecks
import com.prism.music.data.SelfTestRow
import com.prism.music.data.SelfTestText
import com.prism.music.tr
import com.prism.music.ui.theme.PrismIcons

/**
 * "Is playback working?" (1.8.7, plan §9): upgraded diagnostics sheet with live progress banner,
 * color-coded check items with concise technical details, quick-fix buttons for battery and notifications,
 * and copy/share/retry actions.
 */
@Composable
internal fun SelfTestSheet(checks: () -> List<SelfTestCheck>, share: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var rows by remember { mutableStateOf<List<SelfTestRow>>(emptyList()) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(round) { SelfTest(checks()).run { rows = it } }

    val total = rows.size
    val finished = rows.count { it.result.status != CheckStatus.WAITING && it.result.status != CheckStatus.RUNNING }
    val okCount = rows.count { it.result.status == CheckStatus.OK }
    val problemCount = rows.count { it.result.status == CheckStatus.PROBLEM }
    val skippedCount = rows.count { it.result.status == CheckStatus.SKIPPED }
    val done = total > 0 && finished == total

    val okTint = Color(0xFF2E9E5B)
    val problemTint = scheme.error

    RowsSheet(tr(R.string.selftest_title), onDismiss, info = tr(R.string.selftest_info)) {
        // Summary / live progress banner
        val bannerBg = when {
            !done -> scheme.surfaceContainerHigh
            problemCount > 0 -> scheme.errorContainer.copy(alpha = 0.55f)
            else -> okTint.copy(alpha = 0.14f)
        }
        val bannerTitle = when {
            !done -> "재생 환경 진단 중... ($finished/$total)"
            problemCount == 0 -> "모든 항목이 정상입니다"
            else -> "문제 ${problemCount}건이 발견되었습니다"
        }
        val bannerSubtitle = when {
            !done -> "네트워크, 스트림, 가사 및 기기 권한을 순서대로 확인하고 있습니다."
            else -> buildString {
                append("정상 ${okCount}건")
                if (problemCount > 0) append(" · 문제 ${problemCount}건")
                if (skippedCount > 0) append(" · 건너뜀 ${skippedCount}건")
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(bannerBg)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!done) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = scheme.primary)
                } else {
                    Icon(
                        if (problemCount > 0) PrismIcons.Close else PrismIcons.CheckCircle,
                        contentDescription = null,
                        tint = if (problemCount > 0) problemTint else okTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        bannerTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (done && problemCount > 0) problemTint else scheme.onSurface,
                    )
                    Text(
                        bannerSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            if (!done && total > 0) {
                LinearProgressIndicator(
                    progress = { (finished.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                )
            }
        }

        // Individual color-coded check rows
        for (row in rows) {
            val status = row.result.status
            val problem = status == CheckStatus.PROBLEM
            val statusColor = when (status) {
                CheckStatus.OK -> okTint
                CheckStatus.PROBLEM -> problemTint
                CheckStatus.RUNNING -> scheme.primary
                CheckStatus.WAITING, CheckStatus.SKIPPED -> scheme.onSurfaceVariant
            }
            val valueText = when (status) {
                CheckStatus.OK -> {
                    val detail = row.result.detail?.takeIf { it.isNotBlank() }
                    if (detail != null) "${SelfTestText.status(row.result)} · $detail"
                    else SelfTestText.status(row.result)
                }
                else -> SelfTestText.value(row.result)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    Modifier
                        .padding(top = 2.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (status == CheckStatus.RUNNING) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.8.dp, color = statusColor)
                    } else {
                        Icon(selfTestIcon(status), contentDescription = null, tint = statusColor, modifier = Modifier.size(15.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        row.check.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (problem) FontWeight.SemiBold else FontWeight.Normal,
                        color = scheme.onSurface,
                    )
                    Text(
                        valueText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (problem) problemTint else scheme.onSurfaceVariant,
                    )
                }
            }
            if (row.check.key == SelfTestChecks.BATTERY && problem) {
                LinkRow(tr(R.string.selftest_allow_background), external = true) { LiveProbe.openBatteryPage(context) }
            }
            if (row.check.key == SelfTestChecks.NOTIFICATIONS && problem) {
                LinkRow("앱 알림 설정 열기", external = true) { LiveProbe.openNotificationPage(context) }
            }
        }

        // Actions
        LinkRow("진단 결과 복사", icon = PrismIcons.Copy, action = true, enabled = done) {
            val report = SelfTestText.report(rows)
            SelfTestText.last = report
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText(tr(R.string.selftest_title), report))
            Toast.makeText(context, "진단 결과를 클립보드에 복사했습니다", Toast.LENGTH_SHORT).show()
        }
        LinkRow(tr(R.string.selftest_share), icon = PrismIcons.Share, action = true, enabled = done) {
            share(SelfTestText.report(rows))
        }
        LinkRow(tr(R.string.selftest_again), icon = PrismIcons.Refresh, action = true, enabled = done) {
            round++
        }
    }
}

/**
 * The mark before a check's row, so a problem is told from a pass at a glance and not only by its words.
 */
internal fun selfTestIcon(status: CheckStatus) = when (status) {
    CheckStatus.OK -> PrismIcons.Check
    CheckStatus.PROBLEM -> PrismIcons.Close
    CheckStatus.SKIPPED -> PrismIcons.Remove
    CheckStatus.WAITING, CheckStatus.RUNNING -> PrismIcons.Sync
}