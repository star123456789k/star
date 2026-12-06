package com.prism.music.custom

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.model.Song
import com.prism.music.data.model.hiRes
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import kotlinx.coroutines.launch

/**
 * 가사 화면의 '해석' 버튼으로 열리는 심층 AI 노래 · 가사 해석 바텀 시트.
 * - 3가지 관점 전환(종합 해석 / 문학적 심층 / 표현·언어)
 * - 화자·시점·제목의 의미 카드 + 베지어 감정 곡선 그래프 + 구간별 접기/펼치기 + 후리가나·은유 표현 카드 + 음악적 포인트
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSongAnalysisSheet(
    song: Song,
    lyricsLines: List<LyricLine>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val http = LocalContainer.current.http
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val configKey = CustomTranslationManager.rememberConfigKey()

    var focus by remember(song.id) { mutableStateOf(SongAnalysisFocus.COMPREHENSIVE) }
    var loading by remember(song.id, configKey, focus) { mutableStateOf(true) }
    var result by remember(song.id, configKey, focus) { mutableStateOf<SongAnalysisResult?>(null) }
    var error by remember(song.id, configKey, focus) { mutableStateOf<String?>(null) }
    var requestSeq by remember(song.id, configKey) { mutableIntStateOf(0) }
    val collapsedSections = remember(song.id, focus) { mutableStateMapOf<Int, Boolean>() }

    fun runAnalysis(targetFocus: SongAnalysisFocus, forceRefresh: Boolean) {
        val seq = ++requestSeq
        loading = true
        error = null
        scope.launch {
            val res = AiSongAnalyzer.analyze(
                context = context,
                http = http,
                song = song,
                lyricsLines = lyricsLines,
                focus = targetFocus,
                forceRefresh = forceRefresh,
            )
            if (requestSeq != seq) return@launch
            res.onSuccess {
                result = it
                error = null
            }.onFailure { err ->
                error = err.message ?: "AI 가사 해석에 실패했습니다."
            }
            loading = false
        }
    }

    LaunchedEffect(song.id, configKey, focus) {
        val cached = AiSongAnalyzer.getCached(context, song.id, lyricsLines, focus)
        if (cached != null) {
            result = cached
            error = null
            loading = false
        } else {
            runAnalysis(focus, forceRefresh = false)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 340.dp)
                .padding(bottom = 16.dp)
        ) {
            // 상단 헤더 (앨범 커버, 제목, 복사/다시해석/닫기)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    val artUrl = hiRes(song.thumbnail, 160)
                    if (artUrl != null) {
                        AsyncImage(
                            model = artUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(44.dp)
                        )
                    } else {
                        Icon(PrismIcons.Song, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = CustomCommentIcons.Sparkle,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "AI 심층 가사 해석",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = listOf(song.title, song.artistText).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (result != null && !loading) {
                    IconButton(
                        onClick = {
                            val text = result!!.toShareableText(song.title, song.artistText)
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("AI 가사 해석", text))
                            Toast.makeText(context, "해석 내용을 클립보드에 복사했습니다", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Icon(PrismIcons.Copy, contentDescription = "복사", modifier = Modifier.size(20.dp))
                    }
                }

                if (!loading) {
                    IconButton(onClick = { runAnalysis(focus, forceRefresh = true) }) {
                        Icon(PrismIcons.Refresh, contentDescription = "다시 해석", modifier = Modifier.size(20.dp))
                    }
                }

                IconButton(
                    onClick = {
                        scope.launch {
                            sheetState.hide()
                            onDismiss()
                        }
                    }
                ) {
                    Icon(PrismIcons.Close, contentDescription = "닫기", modifier = Modifier.size(21.dp))
                }
            }

            // 3가지 해석 관점 전환 칩 (종합 해석 / 문학적 심층 / 표현·언어)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                val primary = MaterialTheme.colorScheme.primary
                val pillShape = RoundedCornerShape(12.dp)
                SongAnalysisFocus.entries.forEach { mode ->
                    val selected = focus == mode
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(pillShape)
                            .background(
                                if (selected) primary.copy(alpha = 0.18f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f)
                            )
                            .border(
                                width = if (selected) 1.15.dp else 0.75.dp,
                                color = if (selected) primary.copy(alpha = 0.72f)
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                shape = pillShape,
                            )
                            .clickable {
                                if (!selected) focus = mode
                            }
                            .padding(vertical = 7.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        Text(
                            text = mode.subtitle,
                            fontSize = 9.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (selected) 0.9f else 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            when {
                loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(34.dp),
                                strokeWidth = 3.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "AI가 '${focus.label}' 관점으로 가사를 깊이 분석하고 있습니다...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            val cfg = remember(context, configKey) { AiTranslationConfigStore.getConfig(context) }
                            val modelName = cfg.model.ifBlank {
                                if (cfg.provider == AiProvider.GEMINI) AiConfig.DEFAULT_GEMINI_MODEL else AiConfig.DEFAULT_OPENAI_MODEL
                            }
                            Text(
                                text = "${cfg.provider.label} · $modelName",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                            )
                        }
                    }
                }

                error != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = error ?: "해석 중 오류가 발생했습니다.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(onClick = { runAnalysis(focus, forceRefresh = true) }) {
                                Text("다시 시도")
                            }
                        }
                    }
                }

                result != null -> {
                    val data = result!!
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // 분위기 키워드 칩
                        if (data.moodKeywords.isNotEmpty()) {
                            item(key = "keywords") {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    items(data.moodKeywords) { kw ->
                                        val label = if (kw.startsWith("#")) kw else "#$kw"
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.62f))
                                                .padding(horizontal = 11.dp, vertical = 5.dp)
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (!data.rawFallback.isNullOrBlank()) {
                            item(key = "raw") {
                                AnalysisSectionCard(title = "전체 가사 · 노래 해석") {
                                    Text(
                                        text = data.rawFallback,
                                        style = MaterialTheme.typography.bodyMedium,
                                        lineHeight = 22.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        } else {
                            // 1. 한 줄 요약
                            if (data.oneLineSummary.isNotBlank()) {
                                item(key = "summary") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f))
                                            .border(
                                                1.dp,
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.34f),
                                                RoundedCornerShape(16.dp)
                                            )
                                            .padding(14.dp)
                                    ) {
                                        Text(
                                            text = "한 줄 핵심 요약",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = data.oneLineSummary,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            lineHeight = 23.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }

                            // 2. 곡의 감정선 곡선 시각화 (Canvas 베지어 그래프)
                            if (data.emotionArc.size >= 2) {
                                item(key = "emotion_arc") {
                                    EmotionArcCard(points = data.emotionArc)
                                }
                            }

                            // 3. 화자 · 대상 · 배경 · 제목의 의미
                            data.narrativeFrame?.takeIf { it.isNotEmpty() }?.let { nf ->
                                item(key = "narrative_frame") {
                                    AnalysisSectionCard(title = "화자 · 시점 · 제목의 의미") {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (nf.speaker.isNotBlank()) NarrativeMetaRow("화자", nf.speaker)
                                            if (nf.listener.isNotBlank()) NarrativeMetaRow("대상", nf.listener)
                                            if (nf.setting.isNotBlank()) NarrativeMetaRow("배경", nf.setting)
                                            if (nf.titleMeaning.isNotBlank()) NarrativeMetaRow("제목 의미", nf.titleMeaning)
                                        }
                                    }
                                }
                            }

                            // 4. 노래 배경 및 전반적 해석
                            if (data.backgroundAndTheme.isNotBlank()) {
                                item(key = "theme") {
                                    AnalysisSectionCard(title = "노래 배경 및 전반적 해석") {
                                        Text(
                                            text = data.backgroundAndTheme,
                                            style = MaterialTheme.typography.bodyMedium,
                                            lineHeight = 22.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }

                            // 5. 구간별 전체 가사 상세 해석 (접기/펼치기 지원)
                            if (data.sections.isNotEmpty()) {
                                item(key = "sections_header") {
                                    val anyExpanded = data.sections.indices.any { collapsedSections[it] != true }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp, start = 4.dp, end = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "구간별 전체 가사 해석",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = if (anyExpanded) "모두 접기" else "모두 펼치기",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    val targetCollapsed = anyExpanded
                                                    data.sections.indices.forEach { collapsedSections[it] = targetCollapsed }
                                                }
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }

                                itemsIndexed(
                                    items = data.sections,
                                    key = { idx, sec -> "sec_${focus.key}_${idx}_${sec.sectionTitle}" }
                                ) { idx, sec ->
                                    val collapsed = collapsedSections[idx] == true
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                            .border(
                                                1.dp,
                                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                                RoundedCornerShape(16.dp)
                                            )
                                            .clickable { collapsedSections[idx] = !collapsed }
                                            .padding(14.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text(
                                                    text = sec.sectionTitle,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (sec.emotionTag.isNotBlank()) {
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                                    ) {
                                                        Text(
                                                            text = sec.emotionTag,
                                                            fontSize = 10.5.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.primary,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                }
                                            }
                                            Icon(
                                                imageVector = if (collapsed) PrismIcons.ChevronDown else PrismIcons.ChevronUp,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }

                                        AnimatedVisibility(visible = !collapsed) {
                                            Column {
                                                if (sec.lyricExcerpt.isNotBlank()) {
                                                    Spacer(Modifier.height(8.dp))
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f))
                                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .width(3.dp)
                                                                .height(if (sec.translatedExcerpt.isNotBlank()) 44.dp else 30.dp)
                                                                .clip(RoundedCornerShape(2.dp))
                                                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.72f))
                                                        )
                                                        Spacer(Modifier.width(9.dp))
                                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                            Text(
                                                                text = sec.lyricExcerpt,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                fontStyle = FontStyle.Italic,
                                                                lineHeight = 18.sp,
                                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                                                            )
                                                            if (sec.translatedExcerpt.isNotBlank()) {
                                                                Text(
                                                                    text = sec.translatedExcerpt,
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    lineHeight = 17.5.sp,
                                                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.88f),
                                                                )
                                                            }
                                                        }
                                                    }
                                                }

                                                Spacer(Modifier.height(8.dp))
                                                Text(
                                                    text = sec.interpretation,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    lineHeight = 21.5.sp,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // 6. 핵심 표현 · 후리가나 · 은유 카드 (v2 구조화 카드 우선, v1 불릿 폴백)
                            if (data.expressionCards.isNotEmpty()) {
                                item(key = "expr_cards") {
                                    AnalysisSectionCard(title = "핵심 표현 · 후리가나 · 은유 노트") {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            data.expressionCards.forEach { card ->
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.58f))
                                                        .border(
                                                            0.75.dp,
                                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                                            RoundedCornerShape(12.dp),
                                                        )
                                                        .padding(11.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Text(
                                                        text = card.expression,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                    )
                                                    if (card.reading.isNotBlank() || card.literalMeaning.isNotBlank()) {
                                                        Row(
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                        ) {
                                                            if (card.reading.isNotBlank()) {
                                                                Text(
                                                                    text = card.reading,
                                                                    fontSize = 11.5.sp,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    color = MaterialTheme.colorScheme.primary,
                                                                )
                                                            }
                                                            if (card.reading.isNotBlank() && card.literalMeaning.isNotBlank()) {
                                                                Text(
                                                                    text = "·",
                                                                    fontSize = 11.sp,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                )
                                                            }
                                                            if (card.literalMeaning.isNotBlank()) {
                                                                Text(
                                                                    text = "직역: ${card.literalMeaning}",
                                                                    fontSize = 11.5.sp,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.weight(1f, fill = false),
                                                                )
                                                            }
                                                        }
                                                    }
                                                    if (card.nuance.isNotBlank()) {
                                                        Text(
                                                            text = card.nuance,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            fontSize = 13.sp,
                                                            lineHeight = 19.5.sp,
                                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } else if (data.notableExpressions.isNotEmpty()) {
                                item(key = "notable") {
                                    AnalysisSectionCard(title = "인상적인 구절 · 표현 노트") {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            data.notableExpressions.forEach { note ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                                ) {
                                                    Text(
                                                        text = "•",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                    Text(
                                                        text = note,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        lineHeight = 20.5.sp,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // 7. 음악적 · 사운드 감상 포인트
                            if (data.musicalHighlights.isNotEmpty()) {
                                item(key = "musical") {
                                    AnalysisSectionCard(title = "음악적 · 사운드 감상 포인트") {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            data.musicalHighlights.forEach { item ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                                ) {
                                                    Text(
                                                        text = "♪",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                    Text(
                                                        text = item,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        lineHeight = 20.5.sp,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 하단 모델 표기 및 다시 해석 버튼
                        item(key = "footer") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = data.modelLabel.ifBlank { "AI 해석 완료" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                )
                                TextButton(onClick = { runAnalysis(focus, forceRefresh = true) }) {
                                    Text("이 관점으로 다시 해석", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NarrativeMetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(62.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f))
                .padding(horizontal = 6.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun EmotionArcCard(points: List<EmotionArcPoint>) {
    val primary = MaterialTheme.colorScheme.primary
    val surfaceColor = MaterialTheme.colorScheme.surface
    AnalysisSectionCard(title = "곡의 감정선 · 기승전결 흐름") {
        Column(modifier = Modifier.fillMaxWidth()) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(78.dp)
            ) {
                val n = points.size
                if (n < 2) return@Canvas
                val padX = 16.dp.toPx()
                val padTop = 12.dp.toPx()
                val padBottom = 10.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                val usableH = (size.height - padTop - padBottom).coerceAtLeast(1f)

                val xs = FloatArray(n)
                val ys = FloatArray(n)
                for (i in 0 until n) {
                    xs[i] = padX + (i.toFloat() / (n - 1)) * usableW
                    val norm = ((points[i].intensity - 1).coerceIn(0, 4)) / 4f
                    ys[i] = padTop + (1f - norm) * usableH
                }

                val curvePath = Path().apply {
                    moveTo(xs[0], ys[0])
                    for (i in 0 until n - 1) {
                        val midX = (xs[i] + xs[i + 1]) * 0.5f
                        cubicTo(midX, ys[i], midX, ys[i + 1], xs[i + 1], ys[i + 1])
                    }
                }
                val fillPath = Path().apply {
                    addPath(curvePath)
                    lineTo(xs[n - 1], size.height)
                    lineTo(xs[0], size.height)
                    close()
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        listOf(primary.copy(alpha = 0.28f), primary.copy(alpha = 0.02f)),
                        startY = padTop,
                        endY = size.height,
                    ),
                )
                drawPath(
                    path = curvePath,
                    color = primary.copy(alpha = 0.24f),
                    style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    path = curvePath,
                    color = primary,
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                for (i in 0 until n) {
                    drawCircle(color = primary.copy(alpha = 0.25f), radius = 7.dp.toPx(), center = Offset(xs[i], ys[i]))
                    drawCircle(color = surfaceColor, radius = 4.2.dp.toPx(), center = Offset(xs[i], ys[i]))
                    drawCircle(color = primary, radius = 2.8.dp.toPx(), center = Offset(xs[i], ys[i]))
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                points.forEach { pt ->
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = pt.stage,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (pt.emotion.isNotBlank()) {
                            Text(
                                text = pt.emotion,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalysisSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(
                1.dp,
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                RoundedCornerShape(16.dp)
            )
            .padding(14.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(7.dp))
        content()
    }
}
