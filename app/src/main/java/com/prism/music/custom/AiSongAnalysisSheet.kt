package com.prism.music.custom

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * 가사 화면의 '해석' 버튼으로 열리는 심층 AI 노래 · 가사 종합 해석 바텀 시트.
 *
 * - 기존 v2 캐시 해석을 재분석 없이 런타임 타임라인 매칭([LyricSectionTimelineMatcher])
 * - 실측 타임스탬프 기반 단조 Cubic Bezier 감정 곡선 + 실시간 플레이헤드 + 노드 탭 시점 점프
 * - 라이브 재생 싱크 구간 카드 (시간 범위 · ▶ 점프 · 활성 카드 테두리 글로우 · 하단 진행률 바)
 * - 핵심 표현 카드 시점 듣기(`▶ MM:SS`)
 * - 150ms 재생 위치 폴링은 Canvas draw 단계 람다로 격리해 시트 전체 리컴포지션을 방지하며,
 *   사용자가 수동 스크롤 시 Auto-Follow를 자동 해제해 읽기 흐름을 방해하지 않습니다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSongAnalysisSheet(
    song: Song,
    lyricsLines: List<LyricLine>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val container = LocalContainer.current
    val http = container.http
    val player = container.player
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    val configKey = CustomTranslationManager.rememberConfigKey()

    val currentPlayingSong by player.currentSong.collectAsState()
    val isPlaying by player.isPlaying.collectAsState()
    val isSameSong = currentPlayingSong?.id == song.id

    var loading by remember(song.id, configKey) { mutableStateOf(true) }
    var result by remember(song.id, configKey) { mutableStateOf<SongAnalysisResult?>(null) }
    var error by remember(song.id, configKey) { mutableStateOf<String?>(null) }
    var requestSeq by remember(song.id, configKey) { mutableIntStateOf(0) }
    val collapsedSections = remember(song.id) { mutableStateMapOf<Int, Boolean>() }

    var menuExpanded by remember { mutableStateOf(false) }
    var showShareCard by remember { mutableStateOf(false) }
    var autoFollow by remember(song.id) { mutableStateOf(true) }

    // 150ms 폴링 위치: Composable 본문에서 직접 읽지 않고 draw 람다 내부에서만 읽어 리컴포지션 격리
    val livePosMs = remember(song.id) { mutableLongStateOf(if (isSameSong) player.lyricPosition.coerceAtLeast(0L) else -1L) }
    // 구간이 실제로 바뀔 때만 갱신되는 정수 상태
    var activeSectionIndex by remember(song.id) { mutableIntStateOf(-1) }

    val songDurationMs = remember(song.id, song.durationSec, isSameSong) {
        val playerDur = if (isSameSong) player.duration.takeIf { it > 0L } else null
        playerDur ?: (song.durationSec.toLong() * 1000L).takeIf { it > 0L } ?: 0L
    }

    val timeline = remember(result, lyricsLines, songDurationMs) {
        result?.let { LyricSectionTimelineMatcher.match(it, lyricsLines, songDurationMs) }
    }

    val canSync = isSameSong && timeline?.hasSyncedLyrics == true

    // 150ms 재생 위치 폴링 (구간 변경 시에만 activeSectionIndex 상태 업데이트)
    LaunchedEffect(song.id, isSameSong, isPlaying, timeline) {
        if (!isSameSong || timeline == null || !timeline.hasSyncedLyrics) {
            livePosMs.longValue = -1L
            if (activeSectionIndex != -1) activeSectionIndex = -1
            return@LaunchedEffect
        }
        while (true) {
            val pos = player.lyricPosition.coerceAtLeast(0L)
            livePosMs.longValue = pos
            val nextIdx = LyricSectionTimelineMatcher.activeSectionForPosition(timeline.sections, pos)
            if (nextIdx != activeSectionIndex) {
                activeSectionIndex = nextIdx
            }
            if (!isPlaying) break
            delay(150L)
        }
    }

    // 사용자 수동 드래그/스크롤 감지 시 Auto-Follow 자동 일시정지
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start && autoFollow) {
                autoFollow = false
            }
        }
    }

    val manualScrollGuard = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f && autoFollow) {
                    autoFollow = false
                }
                return Offset.Zero
            }
        }
    }

    // Auto-Follow: 활성 구간이 바뀌면 해당 구간 카드로 부드럽게 스크롤
    fun sectionListItemIndex(data: SongAnalysisResult, secIdx: Int): Int {
        var idx = 0
        if (data.moodKeywords.isNotEmpty()) idx++
        if (!data.rawFallback.isNullOrBlank()) return -1
        if (data.oneLineSummary.isNotBlank()) idx++
        if (data.resolvedEmotionArc().size >= 2) idx++
        if (data.narrativeFrame?.isNotEmpty() == true) idx++
        if (data.backgroundAndTheme.isNotBlank()) idx++
        if (data.sections.isEmpty() || secIdx !in data.sections.indices) return -1
        idx++ // sections_header
        return idx + secIdx
    }

    LaunchedEffect(activeSectionIndex, autoFollow, result) {
        val data = result ?: return@LaunchedEffect
        if (!autoFollow || !canSync || activeSectionIndex < 0) return@LaunchedEffect
        if (listState.isScrollInProgress) return@LaunchedEffect
        val targetItem = sectionListItemIndex(data, activeSectionIndex)
        if (targetItem >= 0) {
            if (collapsedSections[activeSectionIndex] == true) {
                collapsedSections[activeSectionIndex] = false
            }
            runCatching { listState.animateScrollToItem(targetItem, scrollOffset = -18) }
        }
    }

    fun seekToTimestamp(targetMs: Long) {
        if (targetMs < 0L) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (isSameSong) {
            player.seekToLyric(targetMs)
            livePosMs.longValue = targetMs
            timeline?.let { tl ->
                val nextIdx = LyricSectionTimelineMatcher.activeSectionForPosition(tl.sections, targetMs)
                if (nextIdx != activeSectionIndex) activeSectionIndex = nextIdx
            }
        } else {
            Toast.makeText(context, "현재 재생 중인 곡에서만 시점 이동이 가능합니다", Toast.LENGTH_SHORT).show()
        }
    }

    fun runAnalysis(forceRefresh: Boolean) {
        val seq = ++requestSeq
        loading = true
        error = null
        scope.launch {
            val res = AiSongAnalyzer.analyze(
                context = context,
                http = http,
                song = song,
                lyricsLines = lyricsLines,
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

    LaunchedEffect(song.id, configKey) {
        val cached = AiSongAnalyzer.getCached(context, song.id, lyricsLines)
        if (cached != null) {
            result = cached
            error = null
            loading = false
        } else {
            runAnalysis(forceRefresh = false)
        }
    }

    PauseBackgroundEffectsWhileOpen()
    val prismTokens = LocalPrismDesignTokens.current
    val prismSynthOn = prismTokens.isPrismSynth
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CustomLiquidGlass.glassReadingSheetContainerColor(MaterialTheme.colorScheme.surface),
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        scrimColor = CustomLiquidGlass.readingSheetScrimColor(),
        shape = sheetShape,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(sheetShape)
                .then(
                    if (prismSynthOn) {
                        Modifier.chromaticPrismOverlay(
                            shape = sheetShape,
                            active = false,
                            rimWidth = 1.5.dp,
                            obsidianAlpha = 0f,
                        )
                    } else Modifier
                )
                .heightIn(min = 340.dp)
                .padding(bottom = 16.dp),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                CustomLiquidGlass.GlassDragHandle()
            }
            // 간결한 상단 헤더: 썸네일 · 제목 + Follow 토글 + ⋯ 메뉴(복사·다시 분석) + 닫기
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val thumbShape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(thumbShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .then(if (prismSynthOn) Modifier.crystalTileBezel(shape = thumbShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    val artUrl = hiRes(song.thumbnail, 160)
                    if (artUrl != null) {
                        AsyncImage(
                            model = artUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(42.dp),
                        )
                    } else {
                        Icon(
                            PrismIcons.Song,
                            null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = CustomCommentIcons.Sparkle,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "AI 가사 해석",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = listOf(song.title, song.artistText).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Follow 토글 칩 (타임스탬프 동기화 가능 시 표시)
                if (canSync && result != null && !loading) {
                    val followBg by animateColorAsState(
                        targetValue = if (autoFollow) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        animationSpec = tween(200),
                        label = "followBg",
                    )
                    val followFg = if (autoFollow) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(followBg)
                            .border(
                                width = 1.dp,
                                color = if (autoFollow) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else Color.Transparent,
                                shape = CircleShape,
                            )
                            .clickable {
                                val next = !autoFollow
                                autoFollow = next
                                if (next && activeSectionIndex >= 0 && result != null) {
                                    val idx = sectionListItemIndex(result!!, activeSectionIndex)
                                    if (idx >= 0) {
                                        collapsedSections[activeSectionIndex] = false
                                        scope.launch {
                                            runCatching { listState.animateScrollToItem(idx, scrollOffset = -18) }
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("analysis_follow_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (autoFollow) MaterialTheme.colorScheme.primary else followFg.copy(alpha = 0.45f)),
                        )
                        Text(
                            text = "따라가기",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = followFg,
                            maxLines = 1,
                        )
                    }
                }

                // ⋯ 메뉴 (복사 · 다시 분석)
                if (!loading) {
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("analysis_more_menu"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "더보기",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            if (result != null) {
                                DropdownMenuItem(
                                    text = { Text("이미지로 공유") },
                                    leadingIcon = { Icon(PrismIcons.Share, null, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        menuExpanded = false
                                        showShareCard = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("텍스트 복사") },
                                    leadingIcon = { Icon(PrismIcons.Copy, null, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        menuExpanded = false
                                        val text = result!!.toShareableText(song.title, song.artistText)
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("AI 가사 해석", text))
                                        Toast.makeText(context, "해석 내용을 클립보드에 복사했습니다", Toast.LENGTH_SHORT).show()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("다시 분석") },
                                leadingIcon = { Icon(PrismIcons.Refresh, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    runAnalysis(forceRefresh = true)
                                },
                            )
                        }
                    }
                }

                IconButton(
                    onClick = {
                        scope.launch {
                            sheetState.hide()
                            onDismiss()
                        }
                    },
                    modifier = Modifier.testTag("analysis_close_button"),
                ) {
                    Icon(PrismIcons.Close, contentDescription = "닫기", modifier = Modifier.size(21.dp))
                }
            }

            when {
                loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(34.dp),
                                strokeWidth = 3.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "AI가 전체 가사와 곡의 흐름을 깊이 분석하고 있습니다...",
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
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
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
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                text = error ?: "해석 중 오류가 발생했습니다.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Button(onClick = { runAnalysis(forceRefresh = true) }) {
                                Text("다시 시도")
                            }
                        }
                    }
                }

                result != null -> {
                    val data = result!!
                    val tl = timeline
                    val positionFractionProvider: () -> Float = remember(tl, canSync) {
                        {
                            if (!canSync || tl == null || tl.totalDurationMs <= 0L) -1f
                            else {
                                val pos = livePosMs.longValue
                                if (pos < 0L) -1f else (pos.toFloat() / tl.totalDurationMs.toFloat()).coerceIn(0f, 1f)
                            }
                        }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .nestedScroll(manualScrollGuard),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // 분위기 키워드 칩
                        if (data.moodKeywords.isNotEmpty()) {
                            item(key = "keywords") {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    items(data.moodKeywords) { kw ->
                                        val label = if (kw.startsWith("#")) kw else "#$kw"
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.62f))
                                                .padding(horizontal = 11.dp, vertical = 5.dp),
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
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
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        } else {
                            // 1. 한 줄 요약
                            if (data.oneLineSummary.isNotBlank()) {
                                item(key = "summary") {
                                    val sumDark = com.prism.music.ui.theme.LocalIsDark.current
                                    val sumAccent = CustomLiquidGlass.harmonizeAccentForGlass(MaterialTheme.colorScheme.primary, sumDark)
                                    val sumShape = RoundedCornerShape(20.dp)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(sumShape)
                                            .background(sumAccent.copy(alpha = if (sumDark) 0.14f else 0.10f))
                                            .then(with(CustomLiquidGlass) { Modifier.specularGlassBorder(sumShape, dark = sumDark, width = 1.dp, accentTint = sumAccent) })
                                            .padding(14.dp),
                                    ) {
                                        Text(
                                            text = "한 줄 핵심 요약",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = sumAccent,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = data.oneLineSummary,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            lineHeight = 23.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }

                            // 2. 실측 시간축 기반 단조 Cubic Bezier 감정 곡선 + 인터랙티브 플레이헤드/노드 탭
                            if (data.resolvedEmotionArc().size >= 2 && tl != null && tl.emotionNodes.size >= 2) {
                                item(key = "emotion_arc") {
                                    val activeNodeIdx = remember(activeSectionIndex, tl.emotionNodes) {
                                        if (activeSectionIndex < 0) -1
                                        else tl.emotionNodes.indexOfLast { it.sectionIndex == activeSectionIndex }
                                            .takeIf { it >= 0 }
                                            ?: tl.emotionNodes.indexOfLast { (it.sectionIndex ?: -1) <= activeSectionIndex }
                                    }
                                    EmotionArcCard(
                                        nodes = tl.emotionNodes,
                                        hasSyncedTimeline = tl.hasSyncedLyrics,
                                        activeNodeIndex = activeNodeIdx,
                                        positionFractionProvider = positionFractionProvider,
                                        onNodeClick = { node ->
                                            if (tl.hasSyncedLyrics) seekToTimestamp(node.targetMs)
                                            val secIdx = node.sectionIndex
                                            if (secIdx != null && secIdx in data.sections.indices) {
                                                collapsedSections[secIdx] = false
                                                val itemIdx = sectionListItemIndex(data, secIdx)
                                                if (itemIdx >= 0) {
                                                    scope.launch {
                                                        runCatching { listState.animateScrollToItem(itemIdx, scrollOffset = -18) }
                                                    }
                                                }
                                            }
                                        },
                                    )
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
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }

                            // 5. 라이브 재생 싱크 구간별 전체 가사 해석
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
                                    key = { idx, sec -> "sec_${idx}_${sec.sectionTitle}" },
                                ) { idx, sec ->
                                    val secTl = tl?.sections?.getOrNull(idx)
                                    val isActive = canSync && activeSectionIndex == idx
                                    val collapsed = collapsedSections[idx] == true
                                    val sectionProgressProvider: () -> Float = remember(secTl, isActive) {
                                        {
                                            if (!isActive || secTl == null) 0f
                                            else LyricSectionTimelineMatcher.sectionProgress(secTl, livePosMs.longValue)
                                        }
                                    }
                                    LiveSectionCard(
                                        section = sec,
                                        timeline = secTl,
                                        hasSyncedLyrics = tl?.hasSyncedLyrics == true,
                                        isActive = isActive,
                                        collapsed = collapsed,
                                        progressProvider = sectionProgressProvider,
                                        onToggleCollapse = { collapsedSections[idx] = !collapsed },
                                        onJump = { secTl?.let { seekToTimestamp(it.startMs) } },
                                    )
                                }
                            }

                            // 6. 핵심 표현 · 후리가나 · 은유 카드 (시점 듣기 버튼 포함)
                            if (data.expressionCards.isNotEmpty()) {
                                item(key = "expr_cards") {
                                    AnalysisSectionCard(title = "핵심 표현 · 후리가나 · 은유 노트") {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            data.expressionCards.forEachIndexed { idx, card ->
                                                val matchedTimeMs = tl?.expressionTimesMs?.get(idx)
                                                ExpressionCardItem(
                                                    card = card,
                                                    matchedTimeMs = matchedTimeMs,
                                                    onJump = { ms -> seekToTimestamp(ms) },
                                                )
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
                                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                                ) {
                                                    Text(
                                                        text = "•",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                    Text(
                                                        text = note,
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
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = data.modelLabel.ifBlank { "AI 해석 완료" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                )
                                TextButton(onClick = { runAnalysis(forceRefresh = true) }) {
                                    Text("다시 해석하기", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showShareCard && result != null) {
        AiAnalysisShareDialog(
            song = song,
            result = result!!,
            timeline = timeline,
            onDismiss = { showShareCard = false },
        )
    }
}

@Composable
private fun LiveSectionCard(
    section: LyricSectionAnalysis,
    timeline: LyricSectionTimelineMatcher.MatchedSectionTimeline?,
    hasSyncedLyrics: Boolean,
    isActive: Boolean,
    collapsed: Boolean,
    progressProvider: () -> Float,
    onToggleCollapse: () -> Unit,
    onJump: () -> Unit,
) {
    val dark = com.prism.music.ui.theme.LocalIsDark.current
    val primary = CustomLiquidGlass.harmonizeAccentForGlass(MaterialTheme.colorScheme.primary, dark)
    val secondary = CustomLiquidGlass.harmonizeAccentForGlass(MaterialTheme.colorScheme.secondary, dark)
    val bgColor by animateColorAsState(
        targetValue = if (isActive) primary.copy(alpha = if (dark) 0.13f else 0.09f)
        else CustomLiquidGlass.recessedGlassFill(dark, MaterialTheme.colorScheme.surfaceContainerHigh, alpha = if (dark) 0.36f else 0.62f),
        animationSpec = tween(260),
        label = "secBg",
    )
    val shape = RoundedCornerShape(20.dp)
    val innerQuoteRadius = CustomLiquidGlass.concentricRadius(20.dp, 14.dp, min = 10.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor)
            .then(
                with(CustomLiquidGlass) {
                    Modifier.specularGlassBorder(
                        shape = shape,
                        dark = dark,
                        width = if (isActive) 1.25.dp else 1.dp,
                        accentTint = if (isActive) primary else Color.Unspecified,
                    )
                }
            )
            .clickable { onToggleCollapse() },
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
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
                    val sectionDisplayTitle = if (section.phase.isNotBlank() && !section.sectionTitle.contains(section.phase)) {
                        "${section.phase} · ${section.sectionTitle}"
                    } else {
                        section.sectionTitle
                    }
                    Text(
                        text = sectionDisplayTitle,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (section.emotionTag.isNotBlank()) {
                        val tagShape = RoundedCornerShape(8.dp)
                        Box(
                            modifier = Modifier
                                .clip(tagShape)
                                .background(secondary.copy(alpha = if (isActive) 0.22f else 0.14f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = section.emotionTag,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = secondary,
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

            // 시간 범위(예: 01:08–01:44) + ▶ 점프 버튼만 깔끔하게 배치
            if (hasSyncedLyrics && timeline != null && timeline.endMs > timeline.startMs) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val prismTokens = LocalPrismDesignTokens.current
                    val rangeText = "${LyricSectionTimelineMatcher.formatAnalysisTime(timeline.startMs)}–${LyricSectionTimelineMatcher.formatAnalysisTime(timeline.endMs)}"
                    val rangeStyle = if (prismTokens.isPrismSynth) {
                        prismTokens.numericStyle.telemetryTextStyle.copy(
                            fontSize = MaterialTheme.typography.labelSmall.fontSize,
                            lineHeight = MaterialTheme.typography.labelSmall.lineHeight,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                        )
                    } else {
                        MaterialTheme.typography.labelSmall
                    }
                    Text(
                        text = rangeText,
                        style = rangeStyle,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                        color = if (isActive) primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    )

                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(primary.copy(alpha = if (isActive) 0.22f else 0.12f))
                            .clickable(onClick = onJump)
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                            .testTag("section_jump_${timeline.sectionIndex}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "구간으로 이동",
                            tint = primary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "점프",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primary,
                        )
                    }
                }
            }

            AnimatedVisibility(visible = !collapsed) {
                Column {
                    if (section.lyricExcerpt.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        val quoteShape = RoundedCornerShape(innerQuoteRadius)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(quoteShape)
                                .background(CustomLiquidGlass.recessedGlassFill(dark, MaterialTheme.colorScheme.surface, alpha = if (dark) 0.52f else 0.72f))
                                .then(with(CustomLiquidGlass) { Modifier.specularGlassBorder(quoteShape, dark = dark, width = 0.75.dp) })
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(if (section.translatedExcerpt.isNotBlank()) 44.dp else 30.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(primary.copy(alpha = 0.72f)),
                            )
                            Spacer(Modifier.width(9.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = section.lyricExcerpt,
                                    style = CustomScriptLocale.applyScriptLocale(MaterialTheme.typography.bodySmall, section.lyricExcerpt),
                                    fontStyle = FontStyle.Italic,
                                    lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                                )
                                if (section.translatedExcerpt.isNotBlank()) {
                                    Text(
                                        text = section.translatedExcerpt,
                                        style = MaterialTheme.typography.bodySmall,
                                        lineHeight = 17.5.sp,
                                        color = primary.copy(alpha = 0.88f),
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = section.interpretation,
                        style = MaterialTheme.typography.bodyMedium,
                        lineHeight = 21.5.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        // 활성 구간 하단 얇은 진행률 바 (draw 단계 람다로 읽어 리컴포지션 제로)
        if (isActive) {
            val trackColor = primary.copy(alpha = 0.14f)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp),
            ) {
                val frac = progressProvider().coerceIn(0f, 1f)
                drawRect(color = trackColor, size = size)
                if (frac > 0f) {
                    drawRoundRect(
                        color = primary,
                        size = Size(size.width * frac, size.height),
                        cornerRadius = CornerRadius(size.height, size.height),
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpressionCardItem(
    card: ExpressionNoteCard,
    matchedTimeMs: Long?,
    onJump: (Long) -> Unit,
) {
    val dark = com.prism.music.ui.theme.LocalIsDark.current
    val primary = CustomLiquidGlass.harmonizeAccentForGlass(MaterialTheme.colorScheme.primary, dark)
    val exprShape = RoundedCornerShape(CustomLiquidGlass.concentricRadius(20.dp, 8.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(exprShape)
            .background(CustomLiquidGlass.recessedGlassFill(dark, MaterialTheme.colorScheme.surface, alpha = if (dark) 0.44f else 0.68f))
            .then(with(CustomLiquidGlass) { Modifier.specularGlassBorder(exprShape, dark = dark, width = 0.85.dp) })
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = card.expression,
                style = CustomScriptLocale.applyScriptLocale(MaterialTheme.typography.bodyMedium, card.expression),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (matchedTimeMs != null && matchedTimeMs >= 0L) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(primary.copy(alpha = 0.14f))
                        .clickable { onJump(matchedTimeMs) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("expression_jump_${matchedTimeMs}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "이 표현 시점으로 이동",
                        tint = primary,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = LyricSectionTimelineMatcher.formatAnalysisTime(matchedTimeMs),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = primary,
                    )
                }
            }
        }

        val displayRead = card.displayReading()
        if (displayRead.isNotBlank()) {
            Text(
                text = displayRead,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = primary,
            )
        }
        if (card.literalMeaning.isNotBlank()) {
            Text(
                text = "직역 · ${card.literalMeaning}",
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
                .clip(RoundedCornerShape(8.dp))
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

/**
 * 실측 타임스탬프 기반 단조 Cubic Bezier 감정 곡선 카드.
 * - 각 노드를 매칭된 실제 시간축(`fractionX`)에 배치해 곡의 진짜 클라이맥스 위치를 드러냄
 * - Fritsch-Carlson 단조 보간으로 오버슈트·상하 클리핑 없이 노드를 매끄럽게 통과
 * - 실시간 플레이헤드 점을 draw 단계 람다로 그려 리컴포지션 없음
 * - 각 노드 탭 시 해당 시점으로 즉시 `seekTo` + 현재 구간 노드 강조 라벨 표시
 */
@Composable
private fun EmotionArcCard(
    nodes: List<LyricSectionTimelineMatcher.MatchedEmotionNode>,
    hasSyncedTimeline: Boolean,
    activeNodeIndex: Int,
    positionFractionProvider: () -> Float,
    onNodeClick: (LyricSectionTimelineMatcher.MatchedEmotionNode) -> Unit,
) {
    val dark = com.prism.music.ui.theme.LocalIsDark.current
    val prismTokens = LocalPrismDesignTokens.current
    val prismSynthOn = prismTokens.isPrismSynth
    val prismDisp = prismTokens.prismDispersionScale
    val primary = CustomLiquidGlass.harmonizeAccentForGlass(MaterialTheme.colorScheme.primary, dark)
    val secondary = CustomLiquidGlass.harmonizeAccentForGlass(MaterialTheme.colorScheme.secondary, dark)
    val tertiary = CustomLiquidGlass.harmonizeAccentForGlass(MaterialTheme.colorScheme.tertiary, dark)
    val surfaceColor = MaterialTheme.colorScheme.surface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    AnalysisSectionCard(title = "곡의 감정선 · 기승전결 흐름") {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 현재 활성 구간 노드 강조 라벨 (실시간 동기화 시)
            val activeNode = nodes.getOrNull(activeNodeIndex)
            if (activeNode != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (prismSynthOn) Color(0xFF28F3FF) else primary),
                        )
                        Text(
                            text = listOf(activeNode.stage, activeNode.emotion)
                                .filter { it.isNotBlank() }
                                .joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (hasSyncedTimeline) {
                        val activeTsStyle = if (prismSynthOn) {
                            prismTokens.numericStyle.telemetryTextStyle.copy(
                                fontSize = MaterialTheme.typography.labelSmall.fontSize,
                                lineHeight = MaterialTheme.typography.labelSmall.lineHeight,
                                fontWeight = FontWeight.SemiBold,
                            )
                        } else {
                            MaterialTheme.typography.labelSmall
                        }
                        Text(
                            text = LyricSectionTimelineMatcher.formatAnalysisTime(activeNode.targetMs),
                            style = activeTsStyle,
                            fontWeight = FontWeight.SemiBold,
                            color = if (prismSynthOn) Color(0xFF28F3FF).copy(alpha = 0.92f) else primary.copy(alpha = 0.85f),
                        )
                    }
                }
            }

            // Y축 의미(감정 고조도) + 탭 안내 힌트
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "감정 고조도",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = onSurfaceVariant.copy(alpha = 0.72f),
                )
                if (hasSyncedTimeline) {
                    Text(
                        text = "단계 탭 · 해당 구간 이동",
                        fontSize = 9.5.sp,
                        color = onSurfaceVariant.copy(alpha = 0.65f),
                    )
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(94.dp)
                    .pointerInput(nodes, hasSyncedTimeline) {
                        if (!hasSyncedTimeline) return@pointerInput
                        detectTapGestures { tapOffset ->
                            val padX = 16.dp.toPx()
                            val padTop = 14.dp.toPx()
                            val padBottom = 14.dp.toPx()
                            val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                            val usableH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                            val hitRadius = 32.dp.toPx()
                            var nearestIdx = -1
                            var nearestDist = Float.MAX_VALUE
                            nodes.forEachIndexed { idx, node ->
                                val nx = padX + node.fractionX.coerceIn(0f, 1f) * usableW
                                val normY = ((node.intensity - 1).coerceIn(0, 4)) / 4f
                                val ny = padTop + (1f - normY) * usableH
                                val d = hypot(tapOffset.x - nx, tapOffset.y - ny)
                                if (d < nearestDist) {
                                    nearestDist = d
                                    nearestIdx = idx
                                }
                            }
                            if (nearestIdx >= 0 && nearestDist <= hitRadius) {
                                onNodeClick(nodes[nearestIdx])
                            }
                        }
                    }
                    .testTag("emotion_arc_canvas"),
            ) {
                val n = nodes.size
                if (n < 2) return@Canvas
                val padX = 16.dp.toPx()
                val padTop = 14.dp.toPx()
                val padBottom = 14.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                val usableH = (size.height - padTop - padBottom).coerceAtLeast(1f)
                val minY = padTop
                val maxY = size.height - padBottom

                // 은은한 기준선 (저/중/고)
                val gridColor = onSurfaceVariant.copy(alpha = 0.10f)
                listOf(0f, 0.5f, 1f).forEach { level ->
                    val gy = padTop + level * usableH
                    drawLine(
                        color = gridColor,
                        start = Offset(padX, gy),
                        end = Offset(size.width - padX, gy),
                        strokeWidth = 0.8.dp.toPx(),
                    )
                }

                val xs = FloatArray(n)
                val ys = FloatArray(n)
                for (i in 0 until n) {
                    xs[i] = padX + nodes[i].fractionX.coerceIn(0f, 1f) * usableW
                    val norm = ((nodes[i].intensity - 1).coerceIn(0, 4)) / 4f
                    ys[i] = padTop + (1f - norm) * usableH
                }

                // 전주(0:00)부터 아웃트로(곡 끝)까지 곡선이 중간에 끊기지 않고 전체 타임라인을 자연스럽게 이어주도록 경계 앵커 보강
                val endX = size.width - padX
                val curveXList = ArrayList<Float>(n + 2)
                val curveYList = ArrayList<Float>(n + 2)
                if (xs[0] > padX + 4f) {
                    curveXList.add(padX)
                    curveYList.add((maxY + (ys[0] - maxY) * 0.72f).coerceIn(minY, maxY))
                }
                for (i in 0 until n) {
                    curveXList.add(xs[i])
                    curveYList.add(ys[i])
                }
                if (xs[n - 1] < endX - 4f) {
                    curveXList.add(endX)
                    curveYList.add((maxY + (ys[n - 1] - maxY) * 0.74f).coerceIn(minY, maxY))
                }
                val curveXs = FloatArray(curveXList.size) { curveXList[it] }
                val curveYs = FloatArray(curveYList.size) { curveYList[it] }

                val segments = LyricSectionTimelineMatcher.computeMonotoneCubicSegments(curveXs, curveYs, minY, maxY)
                val curvePath = Path().apply {
                    moveTo(curveXs[0], curveYs[0])
                    segments.forEach { seg ->
                        cubicTo(seg.c1x, seg.c1y, seg.c2x, seg.c2y, seg.x1, seg.y1)
                    }
                }
                val fillPath = Path().apply {
                    addPath(curvePath)
                    lineTo(curveXs[curveXs.lastIndex], maxY + 6.dp.toPx())
                    lineTo(curveXs[0], maxY + 6.dp.toPx())
                    close()
                }

                if (prismSynthOn) {
                    val synthCyan = Color(0xFF28F3FF)
                    val synthMagenta = Color(0xFFFF4FD8)
                    val glowGain = prismDisp.coerceIn(0.75f, 1.45f)
                    // 1. 발광 광섬유 아래쪽 반투명 프리즘 그라데이션 오라
                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                synthCyan.copy(alpha = (0.24f * glowGain).coerceAtMost(0.36f)),
                                primary.copy(alpha = (0.14f * glowGain).coerceAtMost(0.24f)),
                                synthMagenta.copy(alpha = (0.06f * glowGain).coerceAtMost(0.12f)),
                                Color.Transparent,
                            ),
                            startY = padTop,
                            endY = maxY + 6.dp.toPx(),
                        ),
                    )
                    // 2. 발광 광섬유 신스 파동 곡선 (외곽 오로라 블룸 + 크로마틱 본체 + 순백 1dp 광섬유 코어)
                    val fiberGradient = Brush.horizontalGradient(
                        0.00f to synthCyan,
                        0.48f to primary,
                        1.00f to synthMagenta,
                        startX = padX,
                        endX = size.width - padX,
                    )
                    drawPath(
                        path = curvePath,
                        brush = fiberGradient,
                        alpha = (0.34f * glowGain).coerceAtMost(0.52f),
                        style = Stroke(width = 8.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        blendMode = androidx.compose.ui.graphics.BlendMode.Screen,
                    )
                    drawPath(
                        path = curvePath,
                        brush = fiberGradient,
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawPath(
                        path = curvePath,
                        color = Color.White.copy(alpha = (0.86f * glowGain).coerceIn(0.68f, 0.96f)),
                        style = Stroke(width = 0.95.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        blendMode = androidx.compose.ui.graphics.BlendMode.Screen,
                    )

                    // 3. 각 단계 광섬유 발광 노드
                    for (i in 0 until n) {
                        val isCurrentNode = i == activeNodeIndex
                        val nodeColor = when {
                            i == 0 -> synthCyan
                            i == n - 1 -> synthMagenta
                            else -> primary
                        }
                        drawCircle(
                            brush = Brush.radialGradient(
                                0.0f to nodeColor.copy(alpha = if (isCurrentNode) 0.56f else 0.30f),
                                1.0f to Color.Transparent,
                                center = Offset(xs[i], ys[i]),
                                radius = if (isCurrentNode) 12.dp.toPx() else 7.5.dp.toPx(),
                            ),
                            radius = if (isCurrentNode) 12.dp.toPx() else 7.5.dp.toPx(),
                            center = Offset(xs[i], ys[i]),
                            blendMode = androidx.compose.ui.graphics.BlendMode.Screen,
                        )
                        drawCircle(
                            color = prismTokens.obsidianBaseColor,
                            radius = if (isCurrentNode) 5.0.dp.toPx() else 3.8.dp.toPx(),
                            center = Offset(xs[i], ys[i]),
                        )
                        drawCircle(
                            color = if (isCurrentNode) Color.White else nodeColor,
                            radius = if (isCurrentNode) 3.2.dp.toPx() else 2.4.dp.toPx(),
                            center = Offset(xs[i], ys[i]),
                        )
                    }

                    // 4. 실시간 광섬유 레이저 플레이헤드
                    val posFrac = positionFractionProvider()
                    if (posFrac in 0f..1f && segments.isNotEmpty()) {
                        val playX = padX + posFrac * usableW
                        val playY = LyricSectionTimelineMatcher.evaluateCurveYAtX(segments, playX).coerceIn(minY, maxY)
                        drawLine(
                            brush = Brush.verticalGradient(
                                0.0f to Color.White.copy(alpha = 0.80f),
                                0.5f to synthCyan.copy(alpha = 0.45f),
                                1.0f to Color.Transparent,
                                startY = playY,
                                endY = maxY + 4.dp.toPx(),
                            ),
                            start = Offset(playX, playY),
                            end = Offset(playX, maxY + 4.dp.toPx()),
                            strokeWidth = 1.4.dp.toPx(),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                0.0f to Color.White.copy(alpha = 0.82f),
                                0.45f to synthCyan.copy(alpha = 0.44f),
                                1.0f to Color.Transparent,
                                center = Offset(playX, playY),
                                radius = 11.dp.toPx(),
                            ),
                            radius = 11.dp.toPx(),
                            center = Offset(playX, playY),
                            blendMode = androidx.compose.ui.graphics.BlendMode.Screen,
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 3.8.dp.toPx(),
                            center = Offset(playX, playY),
                        )
                    }
                } else {
                    // 곡선 아래 멀티톤 조화 그라데이션 채우기
                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                primary.copy(alpha = 0.26f),
                                tertiary.copy(alpha = 0.09f),
                                Color.Transparent,
                            ),
                            startY = padTop,
                            endY = maxY + 6.dp.toPx(),
                        ),
                    )
                    // 외곽 글로우 + 동적 멀티톤(Primary → Secondary) 메인 곡선
                    val curveGradient = Brush.horizontalGradient(
                        colors = listOf(primary, secondary, tertiary),
                        startX = padX,
                        endX = size.width - padX,
                    )
                    drawPath(
                        path = curvePath,
                        color = primary.copy(alpha = 0.20f),
                        style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawPath(
                        path = curvePath,
                        brush = curveGradient,
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )

                    // 각 단계 노드 렌더링 (현재 활성 노드는 강조 후광)
                    for (i in 0 until n) {
                        val isCurrentNode = i == activeNodeIndex
                        if (isCurrentNode) {
                            drawCircle(
                                color = primary.copy(alpha = 0.30f),
                                radius = 10.dp.toPx(),
                                center = Offset(xs[i], ys[i]),
                            )
                        } else {
                            drawCircle(
                                color = primary.copy(alpha = 0.18f),
                                radius = 6.5.dp.toPx(),
                                center = Offset(xs[i], ys[i]),
                            )
                        }
                        drawCircle(
                            color = surfaceColor,
                            radius = if (isCurrentNode) 5.2.dp.toPx() else 4.0.dp.toPx(),
                            center = Offset(xs[i], ys[i]),
                        )
                        drawCircle(
                            color = primary,
                            radius = if (isCurrentNode) 3.6.dp.toPx() else 2.6.dp.toPx(),
                            center = Offset(xs[i], ys[i]),
                        )
                    }

                    // 실시간 재생 위치 플레이헤드 점 (draw 단계에서 람다 호출 → 리컴포지션 없음)
                    val posFrac = positionFractionProvider()
                    if (posFrac in 0f..1f && segments.isNotEmpty()) {
                        val playX = padX + posFrac * usableW
                        val playY = LyricSectionTimelineMatcher.evaluateCurveYAtX(segments, playX).coerceIn(minY, maxY)
                        drawLine(
                            color = primary.copy(alpha = 0.28f),
                            start = Offset(playX, playY),
                            end = Offset(playX, maxY + 4.dp.toPx()),
                            strokeWidth = 1.2.dp.toPx(),
                        )
                        drawCircle(
                            color = primary.copy(alpha = 0.32f),
                            radius = 8.5.dp.toPx(),
                            center = Offset(playX, playY),
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 4.6.dp.toPx(),
                            center = Offset(playX, playY),
                        )
                        drawCircle(
                            color = primary,
                            radius = 2.8.dp.toPx(),
                            center = Offset(playX, playY),
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                val nodeChipShape = RoundedCornerShape(CustomLiquidGlass.concentricRadius(20.dp, 14.dp, min = 10.dp))
                nodes.forEachIndexed { idx, node ->
                    val isCurrent = idx == activeNodeIndex
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(nodeChipShape)
                            .background(
                                if (isCurrent) primary.copy(alpha = 0.16f)
                                else CustomLiquidGlass.recessedGlassFill(dark, surfaceColor, alpha = if (dark) 0.42f else 0.62f),
                            )
                            .then(
                                with(CustomLiquidGlass) {
                                    Modifier.specularGlassBorder(
                                        shape = nodeChipShape,
                                        dark = dark,
                                        width = if (isCurrent) 1.dp else 0.75.dp,
                                        accentTint = if (isCurrent) primary else Color.Unspecified,
                                    )
                                }
                            )
                            .clickable(enabled = hasSyncedTimeline || node.sectionIndex != null) { onNodeClick(node) }
                            .padding(horizontal = 4.dp, vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = node.stage,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isCurrent) primary else primary.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (node.emotion.isNotBlank()) {
                            Text(
                                text = node.emotion,
                                fontSize = 9.5.sp,
                                color = if (isCurrent) MaterialTheme.colorScheme.onSurface else onSurfaceVariant,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (hasSyncedTimeline) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = if (isCurrent) primary else onSurfaceVariant.copy(alpha = 0.68f),
                                    modifier = Modifier.size(10.dp),
                                )
                                Text(
                                    text = LyricSectionTimelineMatcher.formatAnalysisTime(node.targetMs),
                                    style = if (prismSynthOn) {
                                        prismTokens.numericStyle.telemetryTextStyle.copy(fontSize = 9.sp, lineHeight = 11.sp)
                                    } else {
                                        androidx.compose.ui.text.TextStyle(fontSize = 9.sp)
                                    },
                                    color = if (isCurrent) primary else onSurfaceVariant.copy(alpha = 0.78f),
                                    maxLines = 1,
                                )
                            }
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
    val dark = com.prism.music.ui.theme.LocalIsDark.current
    val primary = CustomLiquidGlass.harmonizeAccentForGlass(MaterialTheme.colorScheme.primary, dark)
    val cardShape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(CustomLiquidGlass.recessedGlassFill(dark, MaterialTheme.colorScheme.surfaceContainerHigh, alpha = if (dark) 0.36f else 0.62f))
            .then(with(CustomLiquidGlass) { Modifier.specularGlassBorder(cardShape, dark = dark, width = 1.dp) })
            .padding(14.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = primary,
        )
        Spacer(Modifier.height(7.dp))
        content()
    }
}
