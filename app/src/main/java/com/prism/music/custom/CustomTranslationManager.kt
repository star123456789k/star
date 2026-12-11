package com.prism.music.custom

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.prism.music.data.SongVersions
import com.prism.music.data.lyrics.LyricsTranslator
import com.prism.music.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File

data class CommentSummaryResult(
    val summary: String,
    val analyzedCount: Int
)

enum class LyricsTranslationSource(
    val shortLabel: String,
    val fullLabel: String,
    val accentColorHex: Long,
) {
    AI("AI", "AI 번역", 0xFFC084FC),
    AI_REFINED("AI 개선", "AI 개선 번역", 0xFFFBBF24),
    GOOGLE("Google", "Google 번역", 0xFF60A5FA),
}

object CustomTranslationManager {

    const val COMMENT_CACHE_DIR_NAME = "ai_comments_cache"
    private const val TRANSLATIONS_FILE = "translations.json"
    private const val SUMMARIES_FILE = "summaries.json"
    private const val MAX_PERSISTED_TRANSLATIONS = 400
    private const val MAX_PERSISTED_SUMMARIES = 150

    private val commentCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val commentSummaryCache = java.util.concurrent.ConcurrentHashMap<String, CommentSummaryResult>()
    private val summaryInFlightLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val _lyricsRetranslateFlow = MutableStateFlow(0)
    val lyricsRetranslateFlow: StateFlow<Int> get() = _lyricsRetranslateFlow
    private val _refiningSongs = MutableStateFlow<Set<String>>(emptySet())
    val refiningSongs: StateFlow<Set<String>> get() = _refiningSongs
    private val _translationSources = MutableStateFlow<Map<String, LyricsTranslationSource>>(emptyMap())
    val translationSources: StateFlow<Map<String, LyricsTranslationSource>> get() = _translationSources
    private val refineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val diskLock = Any()

    @Composable
    fun rememberLyricsRetranslateVersion(): Int = _lyricsRetranslateFlow.collectAsState().value

    @Composable
    fun rememberIsRefining(songId: String): Boolean {
        val set by _refiningSongs.collectAsState()
        return songId in set
    }

    @Composable
    fun rememberTranslationSource(songId: String): LyricsTranslationSource? {
        val map by _translationSources.collectAsState()
        return map[songId]
    }

    fun setTranslationSource(songId: String, source: LyricsTranslationSource?) {
        _translationSources.value = if (source == null) {
            _translationSources.value - songId
        } else {
            _translationSources.value + (songId to source)
        }
    }

    /** 캐시가 갱신되었음을 가사 화면·스트립·전체화면·플로팅 가사에 즉시 알립니다. */
    fun notifyLyricsUpdated() {
        _lyricsRetranslateFlow.value += 1
    }

    /** 특정 곡의 AI 번역 가사 캐시를 삭제하고 가사 화면·스트립·전체화면·플로팅 가사를 즉시 다시 번역합니다. */
    fun retranslateSongLyrics(context: Context, songId: String) {
        val appCtx = context.applicationContext
        AiLyricsTranslator.clearCacheForSong(appCtx, songId)
        setTranslationSource(songId, null)
        _lyricsRetranslateFlow.value += 1
        Toast.makeText(appCtx, "AI 가사를 다시 번역하는 중...", Toast.LENGTH_SHORT).show()
    }

    /**
     * 특정 곡의 가사 번역을 음악적 리듬·운율과 문학적 감성을 고려해 AI로 개선합니다.
     */
    fun refineSongLyrics(
        context: Context,
        http: OkHttpClient,
        song: Song,
        lines: List<String>,
        targetLang: String,
    ) {
        val appCtx = context.applicationContext
        val config = AiTranslationConfigStore.getConfig(appCtx)
        if (config.apiKey.isBlank()) {
            mainHandler.post {
                Toast.makeText(appCtx, "AI API 키를 먼저 설정해 주세요 (설정 → 가사 및 노래 → AI 번역 설정)", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (lines.all { it.isBlank() }) {
            mainHandler.post { Toast.makeText(appCtx, "개선할 가사가 없습니다.", Toast.LENGTH_SHORT).show() }
            return
        }
        if (song.id in _refiningSongs.value) {
            mainHandler.post { Toast.makeText(appCtx, "이미 가사 번역을 개선하는 중입니다...", Toast.LENGTH_SHORT).show() }
            return
        }
        if (AiTranslationConfigStore.getEngine(appCtx) != TranslationEngine.AI) {
            AiTranslationConfigStore.setEngine(appCtx, TranslationEngine.AI)
        }

        _refiningSongs.value = _refiningSongs.value + song.id
        mainHandler.post {
            Toast.makeText(appCtx, "AI가 음악적·문학적 감성으로 가사 번역을 개선하는 중...", Toast.LENGTH_SHORT).show()
        }

        val shown = SongVersions.shownOf(song)
        refineScope.launch {
            try {
                AiLyricsTranslator.refineLyrics(
                    context = appCtx,
                    http = http,
                    songId = song.id,
                    songTitle = shown.title,
                    artistName = shown.artistText,
                    lines = lines,
                    targetLang = targetLang,
                    config = config,
                )
                setTranslationSource(song.id, LyricsTranslationSource.AI_REFINED)
                notifyLyricsUpdated()
                mainHandler.post {
                    Toast.makeText(appCtx, "가사 번역이 문학·음악적으로 개선되었습니다", Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.take(70) ?: "알 수 없는 오류"
                mainHandler.post {
                    Toast.makeText(appCtx, "번역 개선 실패: $msg", Toast.LENGTH_LONG).show()
                }
            } finally {
                _refiningSongs.value = _refiningSongs.value - song.id
            }
        }
    }

    @Volatile
    private var diskLoaded = false

    @Volatile
    private var lastErrorToastAt = 0L

    fun ensureDiskCacheLoaded(context: Context) {
        if (diskLoaded) return
        synchronized(diskLock) {
            if (diskLoaded) return
            loadDiskCacheLocked(context.applicationContext)
            diskLoaded = true
        }
    }

    fun reloadFromDisk(context: Context) {
        synchronized(diskLock) {
            commentCache.clear()
            commentSummaryCache.clear()
            loadDiskCacheLocked(context.applicationContext)
            diskLoaded = true
        }
    }

    private fun cacheDir(context: Context): File = File(context.filesDir, COMMENT_CACHE_DIR_NAME).apply { mkdirs() }

    private fun loadDiskCacheLocked(context: Context) {
        runCatching {
            val transFile = File(cacheDir(context), TRANSLATIONS_FILE)
            if (transFile.exists()) {
                val obj = JSONObject(transFile.readText(Charsets.UTF_8))
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank() && v.isNotBlank()) commentCache[k] = v
                }
            }
        }
        runCatching {
            val sumFile = File(cacheDir(context), SUMMARIES_FILE)
            if (sumFile.exists()) {
                val obj = JSONObject(sumFile.readText(Charsets.UTF_8))
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val item = obj.optJSONObject(k) ?: continue
                    val summary = item.optString("summary", "")
                    val count = item.optInt("analyzedCount", 0)
                    if (k.isNotBlank() && summary.isNotBlank()) {
                        commentSummaryCache[k] = CommentSummaryResult(summary, count)
                    }
                }
            }
        }
    }

    private fun persistTranslations(context: Context) {
        synchronized(diskLock) {
            runCatching {
                val entries = commentCache.entries.toList().takeLast(MAX_PERSISTED_TRANSLATIONS)
                val obj = JSONObject()
                entries.forEach { (k, v) -> obj.put(k, v) }
                File(cacheDir(context.applicationContext), TRANSLATIONS_FILE).writeText(obj.toString(), Charsets.UTF_8)
            }
        }
    }

    private fun persistSummaries(context: Context) {
        synchronized(diskLock) {
            runCatching {
                val entries = commentSummaryCache.entries.toList().takeLast(MAX_PERSISTED_SUMMARIES)
                val obj = JSONObject()
                entries.forEach { (k, v) ->
                    obj.put(k, JSONObject().apply {
                        put("summary", v.summary)
                        put("analyzedCount", v.analyzedCount)
                    })
                }
                File(cacheDir(context.applicationContext), SUMMARIES_FILE).writeText(obj.toString(), Charsets.UTF_8)
            }
        }
    }

    /** 백업 직전 메모리상의 댓글 번역·요약 캐시를 디스크에 동기화합니다. */
    fun flushToDisk(context: Context) {
        if (commentCache.isNotEmpty()) persistTranslations(context)
        if (commentSummaryCache.isNotEmpty()) persistSummaries(context)
    }

    fun getCachedCommentTranslation(commentId: String): String? = commentCache[commentId]

    fun getCachedCommentSummary(cacheKey: String): CommentSummaryResult? = commentSummaryCache[cacheKey]

    fun isKorean(text: String): Boolean {
        var hangulCount = 0
        var totalLetters = 0
        for (ch in text) {
            if (ch in '\uAC00'..'\uD7A3') hangulCount++
            if (ch.isLetter()) totalLetters++
        }
        return hangulCount > 0 && (totalLetters == 0 || (hangulCount.toFloat() / totalLetters) >= 0.35f)
    }

    @Composable
    fun rememberConfigKey(): String {
        val context = LocalContext.current
        remember(context) {
            ensureDiskCacheLoaded(context)
            AiTranslationConfigStore.getConfig(context)
        }
        val engine by AiTranslationConfigStore.engineFlow.collectAsState()
        val config by AiTranslationConfigStore.configFlow.collectAsState()
        return "${engine.name}_${config.provider.name}_${config.model}_${config.endpoint}_${config.apiKey.hashCode()}_${config.prompt.hashCode()}"
    }

    suspend fun translateComment(
        context: Context,
        http: OkHttpClient,
        commentId: String,
        text: String,
        targetLang: String = "ko"
    ): String = withContext(Dispatchers.IO) {
        ensureDiskCacheLoaded(context)
        commentCache[commentId]?.let { return@withContext it }

        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@withContext text

        val translated = if (isAiTranslationEnabled(context)) {
            try {
                val config = AiTranslationConfigStore.getConfig(context)
                val langName = AiLyricsTranslator.getReadableLang(targetLang)
                val systemPrompt = """You translate YouTube music listener comments naturally into $langName.
Preserve conversational tone, slang nuance, timestamps (e.g. 1:23), and emojis.
Return ONLY the translated comment text with no quotes, prefixes, or explanations."""
                val tokenLimit = if (config.provider == AiProvider.GEMINI) 1024 else 512
                AiLyricsTranslator.generateText(
                    http = http,
                    config = config,
                    systemPrompt = systemPrompt,
                    userContent = trimmed,
                    temperature = 0.2,
                    maxTokens = tokenLimit,
                    jsonOutput = false,
                    thinkingBudget = 0,
                ).trim().takeIf { it.isNotBlank() } ?: trimmed
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                try {
                    val res = LyricsTranslator(http).translate(listOf(trimmed), targetLang)
                    res.translations.firstOrNull()?.takeIf { it.isNotBlank() } ?: trimmed
                } catch (ex: CancellationException) {
                    throw ex
                } catch (_: Exception) {
                    trimmed
                }
            }
        } else {
            try {
                val res = LyricsTranslator(http).translate(listOf(trimmed), targetLang)
                res.translations.firstOrNull()?.takeIf { it.isNotBlank() } ?: trimmed
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                trimmed
            }
        }

        commentCache[commentId] = translated
        persistTranslations(context)
        translated
    }

    fun isAiTranslationEnabled(context: Context): Boolean {
        val engine = AiTranslationConfigStore.getEngine(context)
        val config = AiTranslationConfigStore.getConfig(context)
        return engine == TranslationEngine.AI && config.apiKey.isNotBlank()
    }

    /**
     * Google 번역 시 일본어+영어 등 다국어 혼합곡에서 영어 라인이 원문 그대로 반환되거나 누락되는 경우,
     * 해당 영어 라인들만 별도로 재번역해 결합합니다.
     */
    suspend fun translateWithGoogleRepair(
        translator: LyricsTranslator,
        lines: List<String>,
        targetLang: String
    ): LyricsTranslator.Translation {
        val res = translator.translate(lines, targetLang)
        if (res.sameLanguage || targetLang.lowercase().startsWith("en")) return res

        val repairIndices = mutableListOf<Int>()
        val repairTexts = mutableListOf<String>()
        lines.forEachIndexed { idx, orig ->
            val trimmed = orig.trim()
            if (trimmed.isNotBlank()) {
                val curTrans = res.translations.getOrNull(idx)
                if (AiLyricsTranslator.needsTargetRepair(trimmed, curTrans, targetLang)) {
                    repairIndices.add(idx)
                    repairTexts.add(trimmed)
                }
            }
        }

        if (repairTexts.isEmpty() || repairTexts.size == lines.count { it.isNotBlank() }) {
            return res
        }

        return try {
            val repaired = translator.translate(repairTexts, targetLang)
            val merged = res.translations.toMutableList()
            while (merged.size < lines.size) merged.add(null)
            repairIndices.forEachIndexed { rIdx, origIdx ->
                val newText = repaired.translations.getOrNull(rIdx)?.takeIf { it.isNotBlank() }
                if (newText != null) {
                    merged[origIdx] = newText
                }
            }
            LyricsTranslator.Translation(res.from, res.to, merged, res.readings)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            res
        }
    }

    suspend fun translateSongLyrics(
        context: Context,
        http: OkHttpClient,
        translator: LyricsTranslator,
        song: Song,
        lines: List<String>,
        targetLang: String,
    ): LyricsTranslator.Translation {
        val appCtx = context.applicationContext
        val aiEnabled = isAiTranslationEnabled(appCtx)
        val aiConfig = if (aiEnabled) AiTranslationConfigStore.getConfig(appCtx) else null
        val hasRefinedAi = aiConfig != null && AiLyricsTranslator.isRefinedCached(appCtx, song.id, targetLang, aiConfig)

        return if (aiEnabled) {
            var usedGoogleFallback = false
            val res = translate(
                context = appCtx,
                http = http,
                songId = song.id,
                lines = lines,
                targetLang = targetLang,
                fallback = {
                    usedGoogleFallback = true
                    translateWithGoogleRepair(translator, lines, targetLang)
                },
            )
            val source = when {
                res.sameLanguage -> null
                usedGoogleFallback -> LyricsTranslationSource.GOOGLE
                hasRefinedAi -> LyricsTranslationSource.AI_REFINED
                else -> LyricsTranslationSource.AI
            }
            setTranslationSource(song.id, source)
            res
        } else {
            val res = translateWithGoogleRepair(translator, lines, targetLang)
            setTranslationSource(
                song.id,
                if (res.sameLanguage) null else LyricsTranslationSource.GOOGLE,
            )
            res
        }
    }

    suspend fun translate(
        context: Context,
        http: OkHttpClient,
        songId: String,
        lines: List<String>,
        targetLang: String,
        fallback: suspend () -> LyricsTranslator.Translation
    ): LyricsTranslator.Translation {
        if (!isAiTranslationEnabled(context)) {
            return fallback()
        }

        val config = AiTranslationConfigStore.getConfig(context)
        return try {
            AiLyricsTranslator.translate(
                context = context,
                http = http,
                songId = songId,
                lines = lines,
                targetLang = targetLang,
                config = config
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PrismAiTranslate", "AI translation failed for $songId: $e, falling back to Google Translate")
            val now = SystemClock.elapsedRealtime()
            if (now - lastErrorToastAt >= 30_000L) {
                lastErrorToastAt = now
                withContext(Dispatchers.Main) {
                    val msg = e.message?.take(60) ?: "오류"
                    Toast.makeText(context, "AI 번역 실패: Google 번역으로 대체합니다 ($msg)", Toast.LENGTH_SHORT).show()
                }
            }
            fallback()
        }
    }

    /**
     * Parses YouTube localized count strings like "1.2만", "3.4천", "15K", "2.1M", "1,234", "답글 42개".
     */
    internal fun parseCommentMetricCount(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val cleaned = raw.trim().replace(",", "").replace(" ", "")
        val match = Regex("""(\d+(?:\.\d+)?)\s*([kKmMbB]|천|만|억|万|億)?""").find(cleaned) ?: return 0L
        val num = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val mult = when (match.groupValues[2].lowercase()) {
            "k", "천" -> 1_000.0
            "만", "万" -> 10_000.0
            "m" -> 1_000_000.0
            "억", "億" -> 100_000_000.0
            "b" -> 1_000_000_000.0
            else -> 1.0
        }
        return (num * mult).toLong().coerceAtLeast(0L)
    }

    private fun normalizeForDedup(text: String): String =
        text.lowercase()
            .replace(Regex("[\\p{Punct}\\s]+"), "")
            .take(120)

    private fun extractBigrams(norm: String): Set<String> {
        if (norm.length < 2) return if (norm.isEmpty()) emptySet() else setOf(norm)
        val out = HashSet<String>(norm.length)
        for (i in 0 until norm.length - 1) {
            out.add(norm.substring(i, i + 2))
        }
        return out
    }

    internal fun bigramJaccardSimilarity(a: String, b: String): Double {
        val na = normalizeForDedup(a)
        val nb = normalizeForDedup(b)
        if (na.isEmpty() || nb.isEmpty()) return 0.0
        if (na == nb) return 1.0
        val sa = extractBigrams(na)
        val sb = extractBigrams(nb)
        var inter = 0
        for (g in sa) if (g in sb) inter++
        val union = sa.size + sb.size - inter
        return if (union <= 0) 0.0 else inter.toDouble() / union.toDouble()
    }

    internal fun rankCommentsForSummary(comments: List<YouTubeComment>, maxCount: Int = 100): List<YouTubeComment> {
        val timestampRegex = Regex("""\b\d{1,2}:\d{2}\b""")
        val seenExact = HashSet<String>()
        val uniqueExact = comments.filter { c ->
            val trimmed = c.text.trim()
            if (trimmed.length < 2) return@filter false
            val norm = trimmed.lowercase().replace(Regex("\\s+"), " ").take(120)
            seenExact.add(norm)
        }

        // Engagement priority order first so the highest-liked version of any repeated meme wins
        val rankedAll = uniqueExact.sortedByDescending { commentPriorityScore(it, timestampRegex) }

        // Near-duplicate spam suppression via character-bigram Jaccard similarity (>= 0.84)
        // Requires matching digit signatures so comments citing different timestamps (e.g. 1:24 vs 2:48) are preserved.
        val selectedSignatures = ArrayList<Pair<String, Set<String>>>(maxCount)
        val dedupedRanked = ArrayList<YouTubeComment>(rankedAll.size)
        for (c in rankedAll) {
            val isPrivileged = c.isPinned || c.isCreator || c.isArtist
            val norm = normalizeForDedup(c.text)
            val digits = norm.filter { it.isDigit() }
            val bigrams = extractBigrams(norm)
            if (!isPrivileged && norm.length >= 8) {
                val isNearDup = selectedSignatures.any { (existingDigits, existing) ->
                    if (existingDigits != digits || existing.isEmpty() || bigrams.isEmpty()) false
                    else {
                        val minSize = minOf(existing.size, bigrams.size)
                        val maxSize = maxOf(existing.size, bigrams.size)
                        if (minSize.toDouble() / maxSize.toDouble() < 0.70) false
                        else {
                            var inter = 0
                            for (g in bigrams) if (g in existing) inter++
                            val union = existing.size + bigrams.size - inter
                            union > 0 && (inter.toDouble() / union.toDouble()) >= 0.84
                        }
                    }
                }
                if (isNearDup) continue
            }
            dedupedRanked.add(c)
            if (bigrams.isNotEmpty()) selectedSignatures.add(digits to bigrams)
        }

        if (dedupedRanked.size <= maxCount) {
            return dedupedRanked
        }
        // Top 75% by engagement (likes, creator/pinned/hearted, replies), plus 25% diverse remaining comments
        val topQuota = (maxCount * 3) / 4
        val topTier = dedupedRanked.take(topQuota)
        val topIds = topTier.mapTo(HashSet()) { it.id }
        val diverseTail = dedupedRanked
            .filter { it.id !in topIds && it.text.trim().length >= 12 }
            .take(maxCount - topTier.size)
        return topTier + diverseTail
    }

    private fun commentPriorityScore(c: YouTubeComment, timestampRegex: Regex): Double {
        val likes = parseCommentMetricCount(c.likeCount)
        val replies = parseCommentMetricCount(c.replyCountText)
        var score = kotlin.math.ln((likes + 1).toDouble()) * 32.0 +
            (likes.coerceAtMost(500_000L) / 500.0) +
            kotlin.math.ln((replies + 1).toDouble()) * 14.0
        if (c.isPinned) score += 220.0
        if (c.isCreator || c.isArtist) score += 200.0
        if (c.isHearted) score += 75.0
        if (timestampRegex.containsMatchIn(c.text)) score += 18.0
        val len = c.text.trim().length
        if (len in 20..260) score += 10.0 else if (len < 6 && likes < 5) score -= 25.0
        return score
    }

    suspend fun summarizeComments(
        context: Context,
        http: OkHttpClient,
        cacheKey: String,
        songTitle: String,
        comments: List<YouTubeComment>,
        forceRefresh: Boolean = false
    ): Result<CommentSummaryResult> = withContext(Dispatchers.IO) {
        ensureDiskCacheLoaded(context)
        if (!forceRefresh) {
            commentSummaryCache[cacheKey]?.let { return@withContext Result.success(it) }
        }

        val config = AiTranslationConfigStore.getConfig(context)
        if (config.apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("AI API 키가 설정되지 않았습니다.\n설정 → 가사 및 노래 → AI 번역 설정에서 API 키를 입력해 주세요.")
            )
        }

        if (summaryInFlightLocks.size > 128) {
            summaryInFlightLocks.entries.removeIf { !it.value.isLocked }
        }
        val mutex = summaryInFlightLocks.computeIfAbsent(cacheKey) { Mutex() }
        mutex.withLock {
            if (!forceRefresh) {
                commentSummaryCache[cacheKey]?.let { return@withLock Result.success(it) }
            }

            val sample = rankCommentsForSummary(comments, maxCount = 100)
            if (sample.isEmpty()) {
                return@withLock Result.failure(IllegalStateException("요약할 댓글이 없습니다."))
            }

        val highLikeCut = (sample.size * 3 / 5).coerceAtLeast(1)
        val commentsPayload = buildString {
            if (songTitle.isNotBlank()) {
                appendLine("곡/영상 제목: $songTitle")
            }
            appendLine("분석 대상 댓글 수: ${sample.size}개 (좋아요·공감·작성자/고정 댓글 우선 정렬)")
            appendLine()
            appendLine("=== 핵심 인기·고공감 댓글 (가중치 최우선) ===")
            sample.forEachIndexed { idx, c ->
                if (idx == highLikeCut && sample.size > highLikeCut) {
                    appendLine()
                    appendLine("=== 추가 청취자 반응 ===")
                }
                val badges = buildList {
                    if (c.isPinned) add("고정")
                    if (c.isCreator || c.isArtist) add("아티스트/작성자")
                    if (c.isHearted) add("하트")
                    val likes = parseCommentMetricCount(c.likeCount)
                    if (!c.likeCount.isNullOrBlank() && likes > 0L) add("좋아요 ${c.likeCount}")
                    val replies = parseCommentMetricCount(c.replyCountText)
                    if (replies > 0L) add("답글 ${replies}개")
                }.joinToString(", ")
                val badgeTag = if (badges.isNotEmpty()) " [$badges]" else ""
                val body = c.text.replace(Regex("\\s+"), " ").trim().take(240)
                appendLine("${idx + 1}. ${c.authorName}$badgeTag: $body")
            }
        }

        val systemPrompt = """당신은 유튜브 음악 영상의 댓글 여론을 깊이 있게 분석하는 음악 커뮤니티 애널리스트입니다.
주어진 댓글들(좋아요가 많은 인기 댓글과 고정·아티스트 댓글이 상단에 우선 배치됨)을 종합 분석해 한국어로 풍성하고 읽기 쉽게 요약하세요.

출력 형식 (마크다운 특수기호 #, **, ``` 등은 쓰지 말고 깔끔한 텍스트와 • 불릿만 사용):
한 줄 핵심 분위기: (이 곡에 대한 청취자들의 지배적인 감정과 반응을 1~2문장으로 선명하게 정리)

가장 많은 공감을 얻은 반응:
• (좋아요가 많은 상위 댓글들에서 가장 크게 공감받는 핵심 포인트 1)
• (반복적으로 언급되는 감상평·추억·스토리·공감대 2)
• (보컬·멜로디·가사·편곡·라이브 등 음악적 평가 포인트 3)

하이라이트 & TMI:
• (자주 언급되는 킬링파트 타임스탬프, OST/드라마/애니/게임 출전, 비하인드, 아티스트·고정 댓글 내용 등 — 실제로 댓글에 있는 내용만 1~2개 작성, 없으면 항목 생략)

대표 명댓글 한마디:
• "(공감이 특히 높거나 여운이 남는 인기 댓글의 핵심 표현을 자연스러운 한국어로 의역 1~2개)"

분위기 키워드: #키워드1 #키워드2 #키워드3 #키워드4

규칙:
- 좋아요 수와 답글 수가 높은 댓글, 고정/아티스트/하트 댓글의 의견에 가장 높은 비중을 두고 요약하세요.
- 댓글에 없는 정보는 절대 지어내거나 추측하지 마세요.
- 영어·일본어 등 외국어 댓글도 모두 자연스러운 한국어로 녹여서 반영하세요.
- 모바일에서 가독성이 좋도록 전체 길이는 550~850자 내외로 알차게 작성하세요."""

            try {
                // Gemini 2.5 / 3.5 모델은 thinkingBudget=0으로 즉시 요약 + 충분한 maxTokens 보장
                val tokenLimit = if (config.provider == AiProvider.GEMINI) 4096 else 2048
                val summary = AiLyricsTranslator.generateText(
                    http = http,
                    config = config,
                    systemPrompt = systemPrompt,
                    userContent = commentsPayload,
                    temperature = 0.35,
                    maxTokens = tokenLimit,
                    jsonOutput = false,
                    thinkingBudget = 0,
                ).trim()
                if (summary.isBlank()) {
                    return@withLock Result.failure(IllegalStateException("AI 요약 결과가 비어 있습니다."))
                }
                val result = CommentSummaryResult(summary = summary, analyzedCount = sample.size)
                commentSummaryCache[cacheKey] = result
                persistSummaries(context)
                Result.success(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
}
