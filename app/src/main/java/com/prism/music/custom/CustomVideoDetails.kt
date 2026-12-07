package com.prism.music.custom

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.arr
import com.prism.music.data.innertube.bestThumbnail
import com.prism.music.data.innertube.findAll
import com.prism.music.data.innertube.findFirst
import com.prism.music.data.innertube.obj
import com.prism.music.data.innertube.str
import com.prism.music.data.innertube.text
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

data class VideoChapter(
    val title: String,
    val startMs: Long,
    val thumbnailUrl: String? = null,
)

data class VideoExtraInfo(
    val videoId: String,
    val description: String? = null,
    val chapters: List<VideoChapter> = emptyList(),
)

/**
 * 유튜브 영상의 설명란, 공식 챕터/타임스탬프, 댓글·설명 내 타임스탬프 파싱 및 클릭 이동 공통 엔진.
 * - `youtube.com/next` 응답을 메모리 캐시해 플레이어·곡 정보·댓글이 중복 네트워크 호출 없이 공유합니다.
 */
object CustomVideoDetails {
    private const val MAX_CACHE = 120
    private val cache = object : LinkedHashMap<String, VideoExtraInfo>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, VideoExtraInfo>?) = size > MAX_CACHE
    }
    private val inFlight = ConcurrentHashMap<String, Mutex>()

    private val TIMESTAMP_REGEX = Regex("""(?<![\d:/A-Za-z])(?:(\d{1,2}):)?(\d{1,2}):([0-5]\d)(?![\d:])""")

    data class TimestampMatch(
        val range: IntRange,
        val raw: String,
        val ms: Long,
    )

    fun findTimestamps(text: String, maxDurationMs: Long = Long.MAX_VALUE): List<TimestampMatch> {
        if (text.isBlank() || ':' !in text) return emptyList()
        val out = mutableListOf<TimestampMatch>()
        for (m in TIMESTAMP_REGEX.findAll(text)) {
            val hStr = m.groupValues[1]
            val mStr = m.groupValues[2]
            val sStr = m.groupValues[3]
            val h = if (hStr.isNotEmpty()) hStr.toLongOrNull() ?: continue else 0L
            val min = mStr.toLongOrNull() ?: continue
            val sec = sStr.toLongOrNull() ?: continue
            if (hStr.isNotEmpty() && min > 59L) continue
            if (sec > 59L) continue
            if (h > 24L) continue
            val totalMs = ((h * 3600L) + (min * 60L) + sec) * 1000L
            if (maxDurationMs in 1L until Long.MAX_VALUE && totalMs > maxDurationMs + 5_000L) continue
            out.add(TimestampMatch(m.range, m.value, totalMs))
        }
        return out
    }

    fun parseSingleTimestampMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return findTimestamps(raw.trim()).firstOrNull()?.ms
    }

    fun formatTimestamp(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    fun getCached(videoId: String): VideoExtraInfo? = synchronized(cache) { cache[videoId] }

    /** `YouTubeMusic.heatmap` 또는 `YouTubeCommentsRepository`가 이미 받은 `next` 응답을 재사용해 캐시 시드. */
    fun seedFromNext(videoId: String, nextRes: JsonObject, fallbackDescription: String? = null): VideoExtraInfo {
        val parsed = parseNextResponse(videoId, nextRes, fallbackDescription)
        synchronized(cache) {
            val existing = cache[videoId]
            val merged = mergeInfo(existing, parsed)
            cache[videoId] = merged
            return merged
        }
    }

    fun seedDescription(videoId: String, description: String?) {
        val clean = description?.trim()?.takeIf { it.isNotBlank() } ?: return
        synchronized(cache) {
            val existing = cache[videoId]
            val chapters = existing?.chapters?.takeIf { it.isNotEmpty() } ?: extractChaptersFromDescription(clean)
            val bestDesc = if ((existing?.description?.length ?: 0) >= clean.length) existing?.description else clean
            cache[videoId] = VideoExtraInfo(videoId, bestDesc, chapters)
        }
    }

    suspend fun load(
        innerTube: InnerTube,
        videoId: String,
        fallbackDescription: String? = null,
    ): VideoExtraInfo = withContext(Dispatchers.IO) {
        val cached = getCached(videoId)
        if (cached != null && (!cached.description.isNullOrBlank() || cached.chapters.isNotEmpty())) {
            val merged = mergeInfo(cached, VideoExtraInfo(videoId, fallbackDescription, extractChaptersFromDescription(fallbackDescription)))
            if (merged != cached) synchronized(cache) { cache[videoId] = merged }
            return@withContext merged
        }

        val lock = inFlight.computeIfAbsent(videoId) { Mutex() }
        lock.withLock {
            val recheck = getCached(videoId)
            if (recheck != null && (!recheck.description.isNullOrBlank() || recheck.chapters.isNotEmpty())) {
                return@withLock mergeInfo(recheck, VideoExtraInfo(videoId, fallbackDescription, extractChaptersFromDescription(fallbackDescription)))
            }
            val parsed = try {
                val res = innerTube.webPost("next", buildJsonObject { put("videoId", videoId) })
                parseNextResponse(videoId, res, fallbackDescription)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                val cleanFallback = fallbackDescription?.trim()?.takeIf { it.isNotBlank() }
                VideoExtraInfo(videoId, cleanFallback, extractChaptersFromDescription(cleanFallback))
            }
            synchronized(cache) {
                val merged = mergeInfo(cache[videoId], parsed)
                cache[videoId] = merged
                merged
            }
        }
    }

    private fun mergeInfo(a: VideoExtraInfo?, b: VideoExtraInfo): VideoExtraInfo {
        if (a == null) return b
        val desc = listOfNotNull(a.description, b.description).maxByOrNull { it.length }
        val chapters = when {
            a.chapters.size >= b.chapters.size && a.chapters.isNotEmpty() -> a.chapters
            b.chapters.isNotEmpty() -> b.chapters
            else -> extractChaptersFromDescription(desc)
        }
        return VideoExtraInfo(b.videoId, desc, chapters)
    }

    private fun parseNextResponse(videoId: String, res: JsonObject, fallbackDescription: String?): VideoExtraInfo {
        // 1. 영상 설명 추출 (전체 설명 패널 → 보조 정보 설명 → player shortDescription 폴백)
        val descCandidates = mutableListOf<String>()
        res.findAll("expandableVideoDescriptionBodyRenderer").forEach { node ->
            node.obj("attributedDescriptionBodyText").str("content")?.trim()?.takeIf { it.isNotBlank() }?.let(descCandidates::add)
            node.obj("descriptionBodyText").text()?.trim()?.takeIf { it.isNotBlank() }?.let(descCandidates::add)
        }
        res.findAll("videoSecondaryInfoRenderer").forEach { node ->
            node.obj("attributedDescription").str("content")?.trim()?.takeIf { it.isNotBlank() }?.let(descCandidates::add)
            node.obj("description").text()?.trim()?.takeIf { it.isNotBlank() }?.let(descCandidates::add)
        }
        fallbackDescription?.trim()?.takeIf { it.isNotBlank() }?.let(descCandidates::add)
        val bestDescription = descCandidates.maxByOrNull { it.length }

        // 2. 공식 유튜브 챕터(타임스탬프) 추출
        val chapters = parseStructuredChapters(res).ifEmpty {
            extractChaptersFromDescription(bestDescription)
        }
        return VideoExtraInfo(videoId = videoId, description = bestDescription, chapters = chapters)
    }

    private fun parseStructuredChapters(res: JsonElement): List<VideoChapter> {
        val byStartMs = linkedMapOf<Long, VideoChapter>()

        // 2-a. chapterRenderer (가장 표준적인 유튜브 챕터 구조)
        res.findAll("chapterRenderer").forEach { ch ->
            val startMs = ch.str("timeRangeStartMillis")?.toLongOrNull() ?: return@forEach
            val title = ch.obj("title").text()?.trim().orEmpty()
            val thumb = ch.obj("thumbnail").bestThumbnail()
            if (startMs >= 0L) {
                byStartMs.putIfAbsent(startMs, VideoChapter(title.ifBlank { formatTimestamp(startMs) }, startMs, thumb))
            }
        }

        // 2-b. macroMarkersListEntity (MARKER_TYPE_TIMESTAMPS / MARKER_TYPE_CHAPTERS)
        if (byStartMs.size < 2) {
            res.findAll("macroMarkersListEntity").forEach { entity ->
                val type = entity.str("markersList", "markerType").orEmpty()
                if (type == "MARKER_TYPE_TIMESTAMPS" || type == "MARKER_TYPE_CHAPTERS") {
                    entity.arr("markersList", "markers")?.forEach { m ->
                        val startMs = m.str("startMillis")?.toLongOrNull() ?: return@forEach
                        val title = m.obj("title").text()?.trim()
                            ?: m.str("title")?.trim()
                            ?: ""
                        val thumb = m.obj("thumbnailDetails").bestThumbnail() ?: m.obj("thumbnail").bestThumbnail()
                        if (startMs >= 0L) {
                            byStartMs.putIfAbsent(startMs, VideoChapter(title.ifBlank { formatTimestamp(startMs) }, startMs, thumb))
                        }
                    }
                }
            }
        }

        // 2-c. macroMarkersListItemRenderer (설명 패널 내 챕터 리스트)
        if (byStartMs.size < 2) {
            res.findAll("macroMarkersListItemRenderer").forEach { item ->
                val startSec = item.findFirst("watchEndpoint").str("startTimeSeconds")?.toLongOrNull()
                val startMs = startSec?.times(1000L) ?: parseSingleTimestampMs(item.obj("timeDescription").text())
                if (startMs != null && startMs >= 0L) {
                    val title = item.obj("title").text()?.trim().orEmpty()
                    val thumb = item.obj("thumbnail").bestThumbnail()
                    byStartMs.putIfAbsent(startMs, VideoChapter(title.ifBlank { formatTimestamp(startMs) }, startMs, thumb))
                }
            }
        }

        val sorted = byStartMs.values.sortedBy { it.startMs }
        return if (sorted.size >= 2) sorted else emptyList()
    }

    /**
     * 공식 챕터가 없어도 영상 설명란에 `0:00 인트로`, `02:30 - 후렴` 형태로 타임스탬프가 2개 이상
     * 적혀 있다면 자동으로 챕터 목록을 추출합니다.
     */
    fun extractChaptersFromDescription(description: String?): List<VideoChapter> {
        if (description.isNullOrBlank()) return emptyList()
        val byStartMs = linkedMapOf<Long, VideoChapter>()
        for (rawLine in description.lines()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            val match = findTimestamps(line).firstOrNull() ?: continue
            val ms = match.ms
            val before = line.substring(0, match.range.first).trim()
            val after = line.substring(match.range.last + 1).trim()
            val rawTitle = when {
                after.isNotBlank() -> after
                before.isNotBlank() -> before
                else -> ""
            }
            val cleaned = rawTitle
                .trimStart('-', '–', '—', ':', '|', '·', '•', ')', ']', '}', '>', ' ')
                .trimEnd('-', '–', '—', ':', '|', '·', '•', '(', '[', '{', '<', ' ')
                .trim()
            byStartMs.putIfAbsent(ms, VideoChapter(cleaned.ifBlank { formatTimestamp(ms) }, ms, null))
        }
        val sorted = byStartMs.values.sortedBy { it.startMs }
        return if (sorted.size >= 2) sorted else emptyList()
    }

    /** 현재 재생 위치([positionMs])가 속한 챕터 인덱스 반환. */
    fun activeChapterIndex(chapters: List<VideoChapter>, positionMs: Long): Int {
        if (chapters.isEmpty()) return -1
        var idx = 0
        for (i in chapters.indices) {
            if (chapters[i].startMs <= positionMs + 400L) idx = i else break
        }
        return idx
    }

    @Composable
    fun rememberVideoInfo(videoId: String?, enabled: Boolean = true): VideoExtraInfo? {
        val c = LocalContainer.current
        var info by remember(videoId) { mutableStateOf(videoId?.let { getCached(it) }) }
        LaunchedEffect(videoId, enabled) {
            if (!enabled || videoId.isNullOrBlank()) return@LaunchedEffect
            val cached = getCached(videoId)
            if (cached != null) {
                info = cached
                if (cached.chapters.isNotEmpty() || !cached.description.isNullOrBlank()) return@LaunchedEffect
            }
            info = load(c.innerTube, videoId)
        }
        return info
    }
}

/**
 * 댓글·답글·영상 설명 내의 타임스탬프(`0:00`, `2:30`, `1:05:20` 등)를 자동으로 강조 링크로 변환하고,
 * 누르면 해당 시점(ms)으로 즉시 이동시켜 주는 공통 텍스트 컴포저블.
 */
@Composable
fun TimestampClickableText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    linkColor: Color = Color(0xFF60A5FA),
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    maxDurationMs: Long = Long.MAX_VALUE,
    onTimestampClick: (ms: Long, label: String) -> Unit,
) {
    val matches = remember(text, maxDurationMs) { CustomVideoDetails.findTimestamps(text, maxDurationMs) }
    if (matches.isEmpty()) {
        Text(
            text = text,
            style = style,
            color = color,
            modifier = modifier,
            maxLines = maxLines,
            overflow = overflow,
        )
        return
    }
    val annotated = remember(text, matches, linkColor) {
        buildAnnotatedString {
            append(text)
            val linkStyle = TextLinkStyles(
                style = SpanStyle(
                    color = linkColor,
                    fontWeight = FontWeight.SemiBold,
                )
            )
            for (m in matches) {
                addLink(
                    LinkAnnotation.Clickable(
                        tag = "ts:${m.ms}",
                        styles = linkStyle,
                    ) {
                        onTimestampClick(m.ms, m.raw)
                    },
                    start = m.range.first,
                    end = m.range.last + 1,
                )
            }
        }
    }
    Text(
        text = annotated,
        style = style,
        color = color,
        modifier = modifier,
        maxLines = maxLines,
        overflow = overflow,
    )
}

/**
 * 유튜브 영상의 챕터(타임스탬프) 목록을 보여주고 탭 즉시 해당 위치로 이동하는 바텀 시트.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoChaptersSheet(
    songTitle: String,
    chapters: List<VideoChapter>,
    positionMs: Long,
    onSelect: (VideoChapter) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val activeIdx = remember(chapters, positionMs) { CustomVideoDetails.activeChapterIndex(chapters, positionMs) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CustomLiquidGlass.glassSheetContainerColor(MaterialTheme.colorScheme.surface),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { CustomLiquidGlass.GlassDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "타임스탬프 · 챕터 (${chapters.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (songTitle.isNotBlank()) {
                        Text(
                            text = songTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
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

            Spacer(Modifier.height(6.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(chapters, key = { i, ch -> "${ch.startMs}_$i" }) { idx, ch ->
                    val isActive = idx == activeIdx
                    val primary = MaterialTheme.colorScheme.primary
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isActive) primary.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f)
                            )
                            .border(
                                width = if (isActive) 1.dp else 0.7.dp,
                                color = if (isActive) primary.copy(alpha = 0.58f)
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(14.dp),
                            )
                            .clickable {
                                onSelect(ch)
                                scope.launch {
                                    sheetState.hide()
                                    onDismiss()
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!ch.thumbnailUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = ch.thumbnailUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 56.dp, height = 34.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            )
                            Spacer(Modifier.width(10.dp))
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ch.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                color = if (isActive) primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Spacer(Modifier.width(10.dp))

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isActive) primary.copy(alpha = 0.24f)
                                    else MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = CustomVideoDetails.formatTimestamp(ch.startMs),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = if (isActive) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
