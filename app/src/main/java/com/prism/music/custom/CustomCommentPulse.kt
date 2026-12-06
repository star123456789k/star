package com.prism.music.custom

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.lyrics.LyricsTranslator
import com.prism.music.data.model.Song
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

@Immutable
data class CommentPulseMoment(
    val commentId: String,
    val timeMs: Long,
    val timeLabel: String,
    val author: String,
    val originalText: String,
    val koreanText: String,
    val likesText: String?,
    val likeScore: Long,
)

/**
 * 유튜브 인기 댓글 중 타임스탬프(`1:24`, `2:08` 등)가 포함된 명댓글을 추출하고
 * 외국어 댓글은 자동으로 한국어 번역(AI / Google 폴백) 후 영속 캐싱합니다.
 */
object CustomCommentPulse {
    private const val CACHE_FILE_NAME = "comment_pulse_cache.json"
    private const val MAX_CACHED_SONGS = 160
    private const val MAX_MOMENTS_PER_SONG = 12
    private const val MERGE_WINDOW_MS = 5_000L
    private const val DISPLAY_LEAD_MS = 400L
    private const val DISPLAY_HOLD_MS = 4_800L

    private val TIMESTAMP_REGEX = Regex("""(?<!\d)(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?!\d)""")

    private val memCache = ConcurrentHashMap<String, List<CommentPulseMoment>>()
    private val inFlight = ConcurrentHashMap<String, Mutex>()
    private val diskLock = Any()

    @Volatile
    private var diskLoaded = false

    fun ensureLoaded(context: Context) {
        if (diskLoaded) return
        synchronized(diskLock) {
            if (diskLoaded) return
            loadFromDiskLocked(context.applicationContext)
            diskLoaded = true
        }
    }

    fun reloadFromDisk(context: Context) {
        synchronized(diskLock) {
            memCache.clear()
            loadFromDiskLocked(context.applicationContext)
            diskLoaded = true
        }
    }

    fun flushToDisk(context: Context) {
        if (memCache.isNotEmpty()) persistToDisk(context.applicationContext)
    }

    private fun cacheFile(context: Context): File {
        val dir = File(context.filesDir, CustomTranslationManager.COMMENT_CACHE_DIR_NAME).apply { mkdirs() }
        return File(dir, CACHE_FILE_NAME)
    }

    private fun loadFromDiskLocked(context: Context) {
        runCatching {
            val file = cacheFile(context)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val songId = keys.next()
                val arr = root.optJSONArray(songId) ?: continue
                val list = ArrayList<CommentPulseMoment>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    val timeMs = o.optLong("t", -1L)
                    val label = o.optString("l", "")
                    val ko = o.optString("ko", "")
                    if (timeMs >= 0L && ko.isNotBlank()) {
                        list.add(
                            CommentPulseMoment(
                                commentId = id,
                                timeMs = timeMs,
                                timeLabel = label,
                                author = o.optString("a", ""),
                                originalText = o.optString("orig", ko),
                                koreanText = ko,
                                likesText = o.optString("likes", "").takeIf { it.isNotBlank() },
                                likeScore = o.optLong("score", 0L),
                            )
                        )
                    }
                }
                memCache[songId] = list
            }
        }
    }

    private fun persistToDisk(context: Context) {
        synchronized(diskLock) {
            runCatching {
                val entries = memCache.entries.toList().takeLast(MAX_CACHED_SONGS)
                val root = JSONObject()
                entries.forEach { (songId, list) ->
                    val arr = JSONArray()
                    list.forEach { m ->
                        arr.put(
                            JSONObject().apply {
                                put("id", m.commentId)
                                put("t", m.timeMs)
                                put("l", m.timeLabel)
                                put("a", m.author)
                                put("orig", m.originalText)
                                put("ko", m.koreanText)
                                put("likes", m.likesText ?: "")
                                put("score", m.likeScore)
                            }
                        )
                    }
                    root.put(songId, arr)
                }
                cacheFile(context).writeText(root.toString(), Charsets.UTF_8)
            }
        }
    }

    fun getCached(context: Context, songId: String): List<CommentPulseMoment>? {
        ensureLoaded(context)
        return memCache[songId]
    }

    /**
     * 곡의 인기 댓글에서 타임스탬프 명댓글을 수집하고 외국어 댓글은 일괄 한국어 번역해 반환합니다.
     */
    suspend fun loadMoments(
        context: Context,
        innerTube: InnerTube,
        http: OkHttpClient,
        songId: String,
        durationMs: Long,
    ): List<CommentPulseMoment> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        memCache[songId]?.let { return@withContext it }

        val mutex = inFlight.computeIfAbsent(songId) { Mutex() }
        mutex.withLock {
            memCache[songId]?.let { return@withLock it }

            val state = try {
                YouTubeCommentsRepository.loadInitialComments(innerTube, songId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@withLock emptyList()
            }

            val comments = (state as? CommentsState.Success)?.comments.orEmpty()
            if (comments.isEmpty()) {
                memCache[songId] = emptyList()
                return@withLock emptyList()
            }

            val rawCandidates = extractTimestampCandidates(comments, durationMs)
            if (rawCandidates.isEmpty()) {
                memCache[songId] = emptyList()
                persistToDisk(appCtx)
                return@withLock emptyList()
            }

            // 한국어가 아닌 댓글만 모아 한 번에 일괄 배치 번역 (AI 설정 시 AI, 아니면 Google 폴백)
            val foreignIndices = mutableListOf<Int>()
            val foreignTexts = mutableListOf<String>()
            rawCandidates.forEachIndexed { idx, c ->
                if (!CustomTranslationManager.isKorean(c.originalText)) {
                    foreignIndices.add(idx)
                    foreignTexts.add(c.originalText)
                }
            }

            val translatedMap = HashMap<Int, String>()
            if (foreignTexts.isNotEmpty()) {
                val transRes = try {
                    CustomTranslationManager.translate(
                        context = appCtx,
                        http = http,
                        songId = "comment_pulse_$songId",
                        lines = foreignTexts,
                        targetLang = "ko",
                    ) {
                        LyricsTranslator(http).translate(foreignTexts, "ko")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }

                foreignIndices.forEachIndexed { fIdx, origIdx ->
                    val translated = transRes?.translations?.getOrNull(fIdx)?.trim()
                    if (!translated.isNullOrBlank()) {
                        translatedMap[origIdx] = cleanDisplaySnippet(translated)
                    }
                }
            }

            val finalMoments = rawCandidates.mapIndexed { idx, c ->
                c.copy(koreanText = translatedMap[idx] ?: c.originalText)
            }.sortedBy { it.timeMs }

            memCache[songId] = finalMoments
            persistToDisk(appCtx)
            finalMoments
        }
    }

    private fun extractTimestampCandidates(
        comments: List<YouTubeComment>,
        durationMs: Long,
    ): List<CommentPulseMoment> {
        val raw = mutableListOf<CommentPulseMoment>()
        val maxValidMs = if (durationMs > 12_000L) durationMs - 2_500L else Long.MAX_VALUE

        for (comment in comments) {
            val fullText = comment.text.trim()
            if (fullText.isBlank()) continue
            val allMatches = TIMESTAMP_REGEX.findAll(fullText).toList()
            // 타임스탬프가 5개 이상인 트랙리스트/타임라인 나열 댓글은 제외
            if (allMatches.isEmpty() || allMatches.size > 4) continue

            val score = parseLikeScore(comment.likeCount) + (if (comment.isHearted) 500L else 0L)
            val lines = fullText.lines().map { it.trim() }.filter { it.isNotBlank() }

            // 한 댓글에서는 대표 타임스탬프 1개(또는 최대 2개)만 추출
            var addedForComment = 0
            for (m in allMatches) {
                if (addedForComment >= 2) break
                val parsedMs = parseMatchToMs(m) ?: continue
                if (parsedMs < 2_500L || parsedMs > maxValidMs) continue

                val label = m.value
                // 해당 타임스탬프가 포함된 줄(혹은 짧은 본문 전체)에서 깔끔한 문구 추출
                val lineWithStamp = lines.firstOrNull { it.contains(label) } ?: fullText
                var snippet = lineWithStamp.replace(label, " ")
                snippet = snippet.replace(Regex("""^[\s\-–—:|·•~\[\]()「」『』]+"""), "").trim()
                if (snippet.length < 2) {
                    // 타임스탬프만 단독 줄에 적고 다음 줄에 내용을 쓴 경우 다음 줄 사용
                    val lineIdx = lines.indexOfFirst { it.contains(label) }
                    val nextLine = lines.getOrNull(lineIdx + 1)
                    val prevLine = lines.getOrNull(lineIdx - 1)
                    snippet = (nextLine ?: prevLine ?: "").trim()
                }
                snippet = cleanDisplaySnippet(snippet)
                if (snippet.length < 2) continue

                raw.add(
                    CommentPulseMoment(
                        commentId = comment.id,
                        timeMs = parsedMs,
                        timeLabel = label,
                        author = comment.authorName,
                        originalText = snippet,
                        koreanText = snippet,
                        likesText = comment.likeCount?.takeIf { it.isNotBlank() && it != "0" },
                        likeScore = score,
                    )
                )
                addedForComment++
            }
        }

        if (raw.isEmpty()) return emptyList()

        // 좋아요 높은 순으로 우선 채택하되 ±5초 이내 중복 구간은 대표 1개만 유지
        val selected = mutableListOf<CommentPulseMoment>()
        val sortedByPopularity = raw.sortedWith(compareByDescending<CommentPulseMoment> { it.likeScore }.thenBy { it.timeMs })
        for (cand in sortedByPopularity) {
            if (selected.size >= MAX_MOMENTS_PER_SONG) break
            if (selected.none { abs(it.timeMs - cand.timeMs) < MERGE_WINDOW_MS }) {
                selected.add(cand)
            }
        }
        return selected.sortedBy { it.timeMs }
    }

    private fun parseMatchToMs(match: MatchResult): Long? {
        val hStr = match.groupValues[1]
        val mStr = match.groupValues[2]
        val sStr = match.groupValues[3]
        val h = hStr.toLongOrNull() ?: 0L
        val m = mStr.toLongOrNull() ?: return null
        val s = sStr.toLongOrNull() ?: return null
        if (s >= 60L || (h > 0L && m >= 60L) || h > 4L) return null
        return ((h * 3600L) + (m * 60L) + s) * 1000L
    }

    private fun parseLikeScore(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val s = raw.trim().replace(",", "").replace(" ", "")
        val numMatch = Regex("""([\d.]+)""").find(s)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return 0L
        val mul = when {
            s.contains("억") -> 100_000_000.0
            s.contains("만") -> 10_000.0
            s.contains("천") -> 1_000.0
            s.endsWith("M", ignoreCase = true) -> 1_000_000.0
            s.endsWith("K", ignoreCase = true) -> 1_000.0
            else -> 1.0
        }
        return (numMatch * mul).toLong()
    }

    private fun cleanDisplaySnippet(text: String): String {
        val collapsed = text.replace(Regex("""\s+"""), " ").trim()
        return if (collapsed.length > 88) collapsed.take(86).trimEnd() + "…" else collapsed
    }

    fun activeMomentAt(moments: List<CommentPulseMoment>, positionMs: Long): CommentPulseMoment? {
        if (moments.isEmpty() || positionMs < 0L) return null
        var best: CommentPulseMoment? = null
        for (m in moments) {
            if (positionMs in (m.timeMs - DISPLAY_LEAD_MS)..(m.timeMs + DISPLAY_HOLD_MS)) {
                if (best == null || m.timeMs >= best.timeMs) best = m
            }
        }
        return best
    }

    @Composable
    fun rememberPulseMoments(
        song: Song,
        durationMs: Long,
        enabled: Boolean,
    ): List<CommentPulseMoment> {
        val context = LocalContext.current
        val container = LocalContainer.current
        val configKey = CustomTranslationManager.rememberConfigKey()
        val eligible = enabled && !song.isLocal && !song.isRss && !song.isEpisode && !song.isLive

        var moments by remember(song.id, eligible) {
            mutableStateOf(if (eligible) getCached(context, song.id).orEmpty() else emptyList())
        }

        LaunchedEffect(song.id, eligible, durationMs, configKey) {
            if (!eligible) {
                moments = emptyList()
                return@LaunchedEffect
            }
            val loaded = loadMoments(
                context = context,
                innerTube = container.innerTube,
                http = container.http,
                songId = song.id,
                durationMs = durationMs,
            )
            moments = loaded
        }

        return moments
    }
}

/**
 * 앨범 커버 하단 모서리(곡 제목·아티스트명 바로 위)에 은은하게 떠오르는
 * 한국어 자동 번역 타임스탬프 명댓글 펄스 칩.
 */
@Composable
fun CommentPulseOverlayChip(
    moment: CommentPulseMoment?,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    var lastShown by remember { mutableStateOf<CommentPulseMoment?>(null) }
    if (moment != null) lastShown = moment

    AnimatedVisibility(
        visible = moment != null,
        enter = fadeIn(tween(320, easing = FastOutSlowInEasing)) +
            slideInVertically(tween(340, easing = FastOutSlowInEasing)) { it / 3 },
        exit = fadeOut(tween(420, easing = FastOutSlowInEasing)) +
            slideOutVertically(tween(380, easing = FastOutSlowInEasing)) { it / 4 },
        modifier = modifier,
    ) {
        val m = moment ?: lastShown ?: return@AnimatedVisibility
        Row(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(shape)
                .background(Color(0xC20C0E14))
                .border(0.9.dp, accent.copy(alpha = 0.52f), shape)
                .clickable(onClick = onClick)
                .padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.24f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = CustomCommentIcons.Comment,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = m.timeLabel,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = m.koreanText,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 12.sp,
                lineHeight = 15.5.sp,
                color = Color.White.copy(alpha = 0.95f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!m.likesText.isNullOrBlank()) {
                Spacer(Modifier.width(1.dp))
                Text(
                    text = "♥ ${m.likesText}",
                    fontSize = 10.sp,
                    color = Color.White.copy(alpha = 0.68f),
                    maxLines = 1,
                )
            }
        }
    }
}
