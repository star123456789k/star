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
    NAMUWIKI("나무위키", "나무위키 번역", 0xFF34D399),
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
        NamuwikiLyricsProvider.clearCacheForSong(appCtx, songId)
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
        val namuwikiEnabled = CustomSettings.rememberNamuwikiLyricsEnabled()
        return "${engine.name}_${config.provider.name}_${config.model}_${config.endpoint}_${config.apiKey.hashCode()}_${config.prompt.hashCode()}_$namuwikiEnabled"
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

        val translated = if (isAiTranslationEnabled(context)) {
            try {
                val config = AiTranslationConfigStore.getConfig(context)
                val lines = listOf(text)
                val res = AiLyricsTranslator.translate(context, http, "comment_$commentId", lines, targetLang, config)
                res.translations.firstOrNull()?.takeIf { it.isNotBlank() } ?: text
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                try {
                    val res = LyricsTranslator(http).translate(listOf(text), targetLang)
                    res.translations.firstOrNull()?.takeIf { it.isNotBlank() } ?: text
                } catch (ex: CancellationException) {
                    throw ex
                } catch (_: Exception) {
                    text
                }
            }
        } else {
            try {
                val res = LyricsTranslator(http).translate(listOf(text), targetLang)
                res.translations.firstOrNull()?.takeIf { it.isNotBlank() } ?: text
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                text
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
            LyricsTranslator.Translation(res.from, res.to, merged)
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

        if (!hasRefinedAi && CustomSettings.isNamuwikiLyricsEnabled(appCtx) && targetLang.lowercase().startsWith("ko")) {
            val namu = NamuwikiLyricsProvider.translateWithNamuwiki(
                context = appCtx,
                http = http,
                song = song,
                lines = lines,
                targetLang = targetLang,
                fallbackForUnmatched = { unmatchedLines ->
                    if (aiEnabled && aiConfig != null) {
                        runCatching {
                            AiLyricsTranslator.translate(
                                context = appCtx,
                                http = http,
                                songId = "${song.id}_namu_gap",
                                lines = unmatchedLines,
                                targetLang = targetLang,
                                config = aiConfig,
                            )
                        }.onFailure { if (it is CancellationException) throw it }
                            .getOrNull()
                            ?: translateWithGoogleRepair(translator, unmatchedLines, targetLang)
                    } else {
                        translateWithGoogleRepair(translator, unmatchedLines, targetLang)
                    }
                },
            )
            if (namu != null) {
                setTranslationSource(
                    song.id,
                    if (namu.sameLanguage) null else LyricsTranslationSource.NAMUWIKI,
                )
                return namu
            }
        }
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

        val sample = comments.filter { it.text.isNotBlank() }.take(40)
        if (sample.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("요약할 댓글이 없습니다."))
        }

        val commentsPayload = buildString {
            if (songTitle.isNotBlank()) {
                appendLine("곡/영상 제목: $songTitle")
                appendLine()
            }
            sample.forEachIndexed { idx, c ->
                val badges = buildList {
                    if (c.isPinned) add("고정")
                    if (c.isCreator || c.isArtist) add("작성자")
                    if (!c.likeCount.isNullOrBlank()) add("좋아요 ${c.likeCount}")
                }.joinToString(", ")
                val badgeTag = if (badges.isNotEmpty()) " [$badges]" else ""
                val body = c.text.replace(Regex("\\s+"), " ").trim().take(280)
                appendLine("${idx + 1}. ${c.authorName}$badgeTag: $body")
            }
        }

        val systemPrompt = """당신은 유튜브 음악 영상의 댓글 반응 요약 전문가입니다.
주어진 댓글들을 분석해 한국어로 간결하고 읽기 쉽게 요약하세요.

출력 형식 (마크다운 특수기호 #, ** 등은 쓰지 말고 깔끔한 텍스트와 • 불릿만 사용):
한 줄 분위기: (이 곡에 대한 전반적 반응과 감상 분위기를 1~2문장으로 요약)

주요 포인트:
• (사람들이 가장 많이 공감하거나 언급하는 내용 1)
• (노래/음원 감상평, 추억, OST/출연작 정보 등 핵심 내용 2)
• (유용한 타임스탬프, TMI, 밈이나 인상적인 반응 3 — 없으면 생략)

분위기 키워드: #키워드1 #키워드2 #키워드3

규칙:
- 댓글에 없는 사실은 추측하거나 지어내지 마세요.
- 외국어 댓글도 자연스럽게 한국어로 녹여서 요약하세요.
- 모바일 화면에서 한눈에 읽히도록 전체 길이는 350~500자 내외로 유지하세요."""

        try {
            // Gemini 2.5 / 3.5 thinking 모델은 maxOutputTokens에 사고 토큰이 포함되므로 충분한 상한을 부여
            val tokenLimit = if (config.provider == AiProvider.GEMINI) 4096 else 1536
            val summary = AiLyricsTranslator.generateText(
                http = http,
                config = config,
                systemPrompt = systemPrompt,
                userContent = commentsPayload,
                temperature = 0.35,
                maxTokens = tokenLimit,
                jsonOutput = false
            ).trim()
            if (summary.isBlank()) {
                return@withContext Result.failure(IllegalStateException("AI 요약 결과가 비어 있습니다."))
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
