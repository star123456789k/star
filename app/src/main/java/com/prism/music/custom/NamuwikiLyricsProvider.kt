package com.prism.music.custom

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.prism.music.data.SongVersions
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.lyrics.Lyrics
import com.prism.music.data.lyrics.LyricsTranslator
import com.prism.music.data.model.Song
import com.prism.music.data.model.UNKNOWN_ARTIST
import com.prism.music.data.prefs.LyricsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class NamuwikiLyricPair(
    val original: String,
    val translation: String,
)

/**
 * 나무위키(namu.wiki) 곡 문서에서 외국어 가사-한국어 번역 쌍을 순수 HTTP로 조회·파싱하고,
 * 기존 싱크 가사 라인에 정밀 병합(또는 미보유 곡 비싱크 가사 폴백)하는 프로바이더.
 */
object NamuwikiLyricsProvider {
    const val CACHE_DIR_NAME = "namuwiki_lyrics_cache"
    const val SOURCE_LABEL = "나무위키"

    // v2: 이전 버전에서 저장된 BLOCKED(24시간) 캐시를 무효화한다.
    private const val CACHE_VERSION = 2
    private const val WEBVIEW_TIMEOUT_MS = 12_000L
    private const val CONNECT_TIMEOUT_MS = 4_500L
    private const val READ_TIMEOUT_MS = 5_500L
    private const val MAX_REDIRECTS = 3
    private const val NEGATIVE_TTL_MS = 7L * 24L * 3600_000L
    private const val BLOCKED_TTL_MS = 24L * 3600_000L
    private const val SESSION_CLOUDFLARE_COOLDOWN_MS = 10L * 60_000L
    private const val MIN_MERGE_SIMILARITY = 0.65f
    private const val LOCALITY_BONUS = 0.08f
    private const val LOCALITY_WINDOW = 6

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"

    private val CF_MARKERS = listOf(
        "just a moment",
        "cf-browser-verification",
        "challenge-platform",
        "attention required",
    )

    private val MUSIC_KEYWORDS = listOf("작사", "작곡", "수록", "발매")
    private val MUSIC_DISAMBIGUATORS = setOf("노래", "곡", "싱글", "음반", "앨범", "ost", "음악", "타이틀곡", "타이틀")

    internal enum class CacheStatus { OK, NOT_FOUND, BLOCKED, NO_LYRICS }

    internal data class CachedEntry(
        val status: CacheStatus,
        val savedAt: Long,
        val docTitle: String,
        val pairs: List<NamuwikiLyricPair>,
    )

    private sealed interface FetchOutcome {
        data class Success(val html: String) : FetchOutcome
        data object NotFound : FetchOutcome
        data object Blocked : FetchOutcome
    }

    private val memoryCache = ConcurrentHashMap<String, CachedEntry>()
    private val inFlightLocks = ConcurrentHashMap<String, Mutex>()

    @Volatile
    private var cloudflareBlockedUntil: Long = 0L

    fun clearMemoryCache() {
        memoryCache.clear()
        cloudflareBlockedUntil = 0L
    }

    /** 모든 곡의 나무위키 캐시(BLOCKED 포함)와 전역 쿨다운을 비웁니다. */
    fun clearAllCaches(context: Context) {
        memoryCache.clear()
        cloudflareBlockedUntil = 0L
        runCatching {
            File(context.applicationContext.filesDir, CACHE_DIR_NAME).deleteRecursively()
            File(context.applicationContext.cacheDir, CACHE_DIR_NAME).deleteRecursively()
        }
    }

    /** 사용자가 인앱 창에서 직접 인증을 마친 뒤: 쿠키를 저장하고 차단 상태를 즉시 해제합니다. */
    fun onUserVerified(context: Context) {
        runCatching { CookieManager.getInstance().flush() }
        clearAllCaches(context)
    }

    fun clearCacheForSong(context: Context, songId: String) {
        val key = songId
        memoryCache.remove(key)
        cloudflareBlockedUntil = 0L
        runCatching { cacheFile(context, songId).delete() }
    }

    // ------------------------------------------------------------------------- Public Entrypoints

    /**
     * 기존 싱크(또는 원문) 가사 [lines]에 대응하는 나무위키 한국어 번역을 조회해 병합합니다.
     * 차단·미발견·롤백 시 null을 반환해 기존 AI/Google 번역기로 즉시 폴백할 수 있게 합니다.
     */
    suspend fun translateWithNamuwiki(
        context: Context,
        http: OkHttpClient,
        song: Song,
        lines: List<String>,
        targetLang: String,
        fallbackForUnmatched: (suspend (List<String>) -> LyricsTranslator.Translation?)? = null,
    ): LyricsTranslator.Translation? = withContext(Dispatchers.IO) {
        if (!targetLang.lowercase().startsWith("ko")) return@withContext null
        val foreignCount = lines.count { isForeignOriginalLine(it) }
        if (foreignCount < 2) return@withContext null

        val pairs = fetchPairsForSong(context.applicationContext, http, song, force = false)
            ?.takeIf { it.isNotEmpty() }
            ?: return@withContext null

        val merged = mergeWithSyncedLyrics(lines, pairs)?.toMutableList() ?: return@withContext null

        // 대부분의 줄은 나무위키로 매칭되고 소수의 외국어 줄(추임새 등)만 누락된 경우 기존 번역기로 보완
        val missingIndices = mutableListOf<Int>()
        val missingTexts = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            if (isForeignOriginalLine(line) && merged.getOrNull(idx).isNullOrBlank()) {
                missingIndices.add(idx)
                missingTexts.add(line)
            }
        }
        if (missingTexts.isNotEmpty() && fallbackForUnmatched != null) {
            val repaired = runCatching { fallbackForUnmatched(missingTexts) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
            if (repaired != null) {
                missingIndices.forEachIndexed { mIdx, origIdx ->
                    val tr = repaired.translations.getOrNull(mIdx)?.trim()?.takeIf { it.isNotEmpty() }
                    if (tr != null) merged[origIdx] = tr
                }
            }
        }

        LyricsTranslator.Translation(
            from = "namuwiki",
            to = targetLang,
            translations = merged,
        )
    }

    /**
     * 기존 가사 소스에 싱크/일반 가사가 전혀 없는 곡에 대해 나무위키 원문을 비싱크(Unsynced) 가사로 반환합니다.
     */
    suspend fun fetchAsUnsyncedLyrics(
        context: Context,
        http: OkHttpClient,
        song: Song,
        force: Boolean = false,
    ): Lyrics? = withContext(Dispatchers.IO) {
        if (song.isEpisode || song.isLive) return@withContext null
        val pairs = fetchPairsForSong(context.applicationContext, http, song, force = force)
            ?.takeIf { it.size >= 4 }
            ?: return@withContext null
        Lyrics(
            source = LyricsSource.GENIUS,
            synced = false,
            lines = pairs.map { LyricLine(timeMs = -1L, text = it.original) },
            sourceLabelOverride = SOURCE_LABEL,
        )
    }

    // ------------------------------------------------------------------------- Fetch + Caching

    private suspend fun fetchPairsForSong(
        appCtx: Context,
        http: OkHttpClient,
        song: Song,
        force: Boolean,
    ): List<NamuwikiLyricPair>? = withContext(Dispatchers.IO) {
        if (!force) {
            getCachedValidEntry(appCtx, song.id)?.let { entry ->
                return@withContext if (entry.status == CacheStatus.OK) entry.pairs else null
            }
        }
        val mutex = inFlightLocks.computeIfAbsent(song.id) { Mutex() }
        mutex.withLock {
            if (!force) {
                getCachedValidEntry(appCtx, song.id)?.let { entry ->
                    return@withLock if (entry.status == CacheStatus.OK) entry.pairs else null
                }
            } else {
                cloudflareBlockedUntil = 0L
            }

            if (System.currentTimeMillis() < cloudflareBlockedUntil) {
                return@withLock null
            }

            val shown = SongVersions.shownOf(song)
            val rawTitle = shown.title.trim()
            if (rawTitle.isBlank()) return@withLock null
            val artistVariants = extractArtistVariants(song)
            val baseTitle = extractBaseTitle(rawTitle)
            val candidates = buildCandidateTitles(rawTitle, artistVariants)
            if (candidates.isEmpty()) return@withLock null

            val client = buildHttpClient(http)
            var sawBlocked = false
            var matchedAnyDoc = false
            var foundDocTitle = ""
            var bestPairs: List<NamuwikiLyricPair> = emptyList()

            for (docTitle in candidates) {
                val url = buildNamuwikiUrl(docTitle)
                when (val outcome = httpGetText(client, url).let {
                    // OkHttp가 차단되면 숨김 WebView(사용자가 인증해 둔 쿠키 재사용)로 한 번만 다시 시도한다.
                    if (it is FetchOutcome.Blocked) webViewGetText(appCtx, url) else it
                }) {
                    is FetchOutcome.Blocked -> {
                        sawBlocked = true
                        cloudflareBlockedUntil = System.currentTimeMillis() + SESSION_CLOUDFLARE_COOLDOWN_MS
                        break
                    }
                    is FetchOutcome.NotFound -> continue
                    is FetchOutcome.Success -> {
                        val (valid, resolvedTitle) = verifySongDocument(outcome.html, baseTitle, rawTitle, artistVariants)
                        if (!valid) continue
                        matchedAnyDoc = true
                        foundDocTitle = resolvedTitle
                        val cleanHtml = stripScriptsStylesAndRuby(outcome.html)
                        val region = isolateLyricsRegion(cleanHtml, baseTitle, rawTitle) ?: cleanHtml
                        val pairs = extractLyricPairs(region)
                        if (pairs.size >= 4) {
                            bestPairs = pairs
                            break
                        }
                    }
                }
            }

            val now = System.currentTimeMillis()
            val entry = when {
                bestPairs.isNotEmpty() -> CachedEntry(CacheStatus.OK, now, foundDocTitle, bestPairs)
                sawBlocked -> CachedEntry(CacheStatus.BLOCKED, now, "", emptyList())
                matchedAnyDoc -> CachedEntry(CacheStatus.NO_LYRICS, now, foundDocTitle, emptyList())
                else -> CachedEntry(CacheStatus.NOT_FOUND, now, "", emptyList())
            }
            saveCachedEntry(appCtx, song.id, entry)
            bestPairs.takeIf { it.isNotEmpty() }
        }
    }

    private fun getCachedValidEntry(context: Context, songId: String): CachedEntry? {
        val mem = memoryCache[songId]
        if (mem != null && !isEntryExpired(mem)) return mem
        if (mem != null) memoryCache.remove(songId)

        val file = cacheFile(context, songId)
        if (!file.exists()) return null
        val loaded = runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            if (obj.optInt("version", 0) != CACHE_VERSION) return@runCatching null
            val status = CacheStatus.entries.firstOrNull { it.name == obj.optString("status") } ?: return@runCatching null
            val savedAt = obj.optLong("savedAt", 0L)
            val docTitle = obj.optString("docTitle", "")
            val arr = obj.optJSONArray("pairs")
            val pairs = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val orig = item.optString("o", "")
                        val tr = item.optString("t", "")
                        if (orig.isNotBlank() && tr.isNotBlank()) add(NamuwikiLyricPair(orig, tr))
                    }
                }
            }
            CachedEntry(status, savedAt, docTitle, pairs)
        }.getOrNull() ?: return null

        if (isEntryExpired(loaded)) return null
        memoryCache[songId] = loaded
        return loaded
    }

    private fun isEntryExpired(entry: CachedEntry): Boolean {
        val age = System.currentTimeMillis() - entry.savedAt
        return when (entry.status) {
            CacheStatus.OK -> entry.pairs.isEmpty()
            CacheStatus.BLOCKED -> age > BLOCKED_TTL_MS
            CacheStatus.NOT_FOUND, CacheStatus.NO_LYRICS -> age > NEGATIVE_TTL_MS
        }
    }

    private fun saveCachedEntry(context: Context, songId: String, entry: CachedEntry) {
        memoryCache[songId] = entry
        runCatching {
            val arr = JSONArray()
            entry.pairs.forEach { pair ->
                arr.put(JSONObject().apply {
                    put("o", pair.original)
                    put("t", pair.translation)
                })
            }
            val obj = JSONObject().apply {
                put("version", CACHE_VERSION)
                put("status", entry.status.name)
                put("savedAt", entry.savedAt)
                put("docTitle", entry.docTitle)
                put("pairs", arr)
            }
            cacheFile(context, songId).writeText(obj.toString(), Charsets.UTF_8)
        }
    }

    private fun cacheFile(context: Context, songId: String): File {
        val dir = File(context.filesDir, CACHE_DIR_NAME).apply { mkdirs() }
        return File(dir, "${md5(songId)}.json")
    }

    private fun md5(input: String): String =
        MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    // ------------------------------------------------------------------------- Section 1: Candidate Discovery & Doc Verification

    private val parenMetadataRe = Regex(
        "\\s*[(\\[]\\s*(?:feat\\.?|ft\\.?|featuring|ver\\.?|version|remaster(?:ed)?|remix|live|official|lyric(?:s)?|audio|video|visualizer|music\\s*video|mv|hd|4k|explicit|clean|radio\\s*edit|acoustic|inst\\.?|instrumental|sped\\s*up|slowed|reverb|tv\\s*size|anime\\s*size|short\\s*ver\\.?|full\\s*ver\\.?|prod\\.|covered|\\d{4}\\s*remaster)[^)\\]]*[)\\]]",
        RegexOption.IGNORE_CASE,
    )
    private val trailingDashMetadataRe = Regex(
        "\\s+[-–—]\\s+(?:official|lyric|lyrics|audio|video|remaster|single\\s*ver|live|acoustic|inst|instrumental|tv\\s*size).*$",
        RegexOption.IGNORE_CASE,
    )
    private val anyTrailingParenRe = Regex("\\(([^()]+)\\)\\s*$")

    internal fun extractBaseTitle(rawTitle: String): String {
        var cur = rawTitle.trim()
        cur = cur.replace(parenMetadataRe, " ")
        cur = cur.replace(trailingDashMetadataRe, "")
        return cur.replace(Regex("\\s+"), " ").trim()
    }

    internal fun extractArtistVariants(song: Song): List<String> {
        val shown = SongVersions.shownOf(song)
        val rawNames = shown.artists
            .mapNotNull { it.name.trim().takeIf { n -> n.isNotBlank() && n != UNKNOWN_ARTIST } }
            .ifEmpty {
                shown.artistText
                    .split(",", "&", "×")
                    .map { it.trim() }
                    .filter { it.isNotBlank() && it != UNKNOWN_ARTIST }
            }
        val out = LinkedHashSet<String>()
        for (raw in rawNames) {
            val match = anyTrailingParenRe.find(raw)
            if (match != null) {
                val outer = raw.substring(0, match.range.first).trim()
                val inner = match.groupValues[1].trim()
                if (outer.isNotBlank()) out.add(outer)
                if (inner.isNotBlank()) out.add(inner)
            } else {
                out.add(raw)
            }
        }
        return out.toList()
    }

    internal fun buildCandidateTitles(rawTitle: String, artistVariants: List<String>): List<String> {
        val raw = rawTitle.trim()
        val base = extractBaseTitle(raw).ifBlank { raw }
        if (base.isBlank()) return emptyList()

        val candidates = LinkedHashSet<String>()
        // 1) baseTitle(아티스트) — 괄호 별칭 분리 시 최대 2개 변형 모두 우선 시도
        for (artist in artistVariants.take(2)) {
            if (artist.isNotBlank()) {
                candidates.add("$base($artist)")
            }
        }
        // 2) baseTitle
        candidates.add(base)
        // 3) baseTitle(노래)
        candidates.add("$base(노래)")
        // 4) baseTitle(곡) / 원본 제목(다를 경우)
        candidates.add("$base(곡)")
        if (raw.isNotBlank() && raw != base) {
            candidates.add(raw)
        }
        return candidates.toList().take(4)
    }

    internal fun buildNamuwikiUrl(docTitle: String): String {
        val encoded = URLEncoder.encode(docTitle, "UTF-8").replace("+", "%20")
        return "https://namu.wiki/w/$encoded"
    }

    private val htmlTitleTagRe = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    internal fun verifySongDocument(
        html: String,
        baseTitle: String,
        rawTitle: String,
        artistVariants: List<String>,
    ): Pair<Boolean, String> {
        val rawHtmlTitle = htmlTitleTagRe.find(html)?.groupValues?.getOrNull(1)?.let { decodeHtmlEntities(stripHtmlTags(it)) }?.trim().orEmpty()
        if (rawHtmlTitle.isBlank()) return false to ""
        val pageTitle = rawHtmlTitle.removeSuffix(" - 나무위키").trim()
        if (pageTitle.isBlank()) return false to ""

        val parenMatch = anyTrailingParenRe.find(pageTitle)
        val docMain = if (parenMatch != null) pageTitle.substring(0, parenMatch.range.first).trim() else pageTitle
        val docParen = parenMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()

        val normDocMain = normalizeForMatch(docMain)
        val normBase = normalizeForMatch(baseTitle)
        val normRaw = normalizeForMatch(rawTitle)

        val titleMatches = (normBase.isNotEmpty() && (normDocMain == normBase || normDocMain.contains(normBase) || normBase.contains(normDocMain))) ||
            (normRaw.isNotEmpty() && (normDocMain == normRaw || normDocMain.contains(normRaw) || normRaw.contains(normDocMain)))
        if (!titleMatches) return false to pageTitle

        if (docParen.isNotBlank()) {
            val normParen = normalizeForMatch(docParen)
            val isMusicParen = MUSIC_DISAMBIGUATORS.any { normParen.contains(it) }
            val isArtistParen = artistVariants.any { av ->
                val na = normalizeForMatch(av)
                na.isNotEmpty() && (normParen.contains(na) || na.contains(normParen))
            }
            if (!isMusicParen && !isArtistParen) return false to pageTitle
        }

        val plainBody = decodeHtmlEntities(stripHtmlTags(stripScriptsStylesAndRuby(html)))
        if (!MUSIC_KEYWORDS.any { plainBody.contains(it) }) return false to pageTitle

        if (artistVariants.isNotEmpty()) {
            val hasArtist = artistVariants.any { artist -> containsArtistName(plainBody, artist) }
            if (!hasArtist) return false to pageTitle
        }

        return true to pageTitle
    }

    private fun containsArtistName(body: String, artist: String): Boolean {
        val trimmed = artist.trim()
        if (trimmed.isEmpty()) return false
        val isShortAscii = trimmed.length <= 2 && trimmed.all { it.code < 128 }
        return if (isShortAscii) {
            Regex("(?<![A-Za-z0-9])${Regex.escape(trimmed)}(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)
                .containsMatchIn(body)
        } else {
            body.contains(trimmed, ignoreCase = true)
        }
    }

    // ------------------------------------------------------------------------- Section 2: Pure HTTP GET & Cloudflare Detection

    private fun buildHttpClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private fun httpGetText(client: OkHttpClient, initialUrl: String): FetchOutcome {
        var url = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7")
                .build()
            try {
                client.newCall(req).execute().use { resp ->
                    val code = resp.code
                    if (code in setOf(301, 302, 303, 307, 308)) {
                        val loc = resp.header("Location") ?: return FetchOutcome.NotFound
                        if (hop >= MAX_REDIRECTS) return FetchOutcome.NotFound
                        url = resp.request.url.resolve(loc)?.toString() ?: return FetchOutcome.NotFound
                        return@use
                    }
                    if (code == 403 || code == 429 || code == 503) {
                        return FetchOutcome.Blocked
                    }
                    if (code == 404 || !resp.isSuccessful) {
                        return FetchOutcome.NotFound
                    }
                    val body = resp.body.string()
                    if (isCloudflareOrBlocked(body)) {
                        return FetchOutcome.Blocked
                    }
                    return FetchOutcome.Success(body)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return FetchOutcome.NotFound
            }
        }
        return FetchOutcome.NotFound
    }

    /**
     * 화면 밖 WebView로 문서를 한 번 로드한다(JS·DOM Storage·쿠키 사용, 동시 1건).
     * 챌린지/차단 페이지가 보이면 대기·우회 없이 즉시 Blocked를 반환한다.
     * 인증이 필요하면 설정의 "나무위키 인증 / 쿠키 갱신"에서 사용자가 직접 통과해야 한다.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun webViewGetText(appCtx: Context, url: String): FetchOutcome =
        webViewMutex.withLock {
            withContext(Dispatchers.Main) {
                val wv = try {
                    WebView(appCtx)
                } catch (_: Throwable) {
                    return@withContext FetchOutcome.Blocked
                }
                try {
                    val done = CompletableDeferred<FetchOutcome>()
                    wv.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        userAgentString = USER_AGENT
                    }
                    CookieManager.getInstance().apply {
                        setAcceptCookie(true)
                        setAcceptThirdPartyCookies(wv, true)
                    }
                    wv.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, finishedUrl: String?) {
                            view.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                                val html = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                                done.complete(if (isCloudflareOrBlocked(html)) FetchOutcome.Blocked else FetchOutcome.Success(html))
                            }
                        }

                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                            if (request.isForMainFrame && errorResponse.statusCode == 404) done.complete(FetchOutcome.NotFound)
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) done.complete(FetchOutcome.NotFound)
                        }
                    }
                    wv.loadUrl(url)
                    withTimeoutOrNull(WEBVIEW_TIMEOUT_MS) { done.await() } ?: FetchOutcome.NotFound
                } finally {
                    runCatching { wv.stopLoading() }
                    runCatching { wv.webViewClient = WebViewClient() }
                    runCatching { wv.destroy() }
                }
            }
        }

    private val webViewMutex = Mutex()

    internal fun isCloudflareOrBlocked(body: String): Boolean {
        if (body.isBlank()) return true
        val headLower = body.take(4_000).lowercase()
        if (CF_MARKERS.any { headLower.contains(it) }) return true
        if (!body.any { it in '\uAC00'..'\uD7A3' }) return true
        return false
    }

    // ------------------------------------------------------------------------- Section 3: HTML Pre-cleaning, Region Isolation & Pair Extraction

    private val scriptBlockRe = Regex("<script\\b[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val styleBlockRe = Regex("<style\\b[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val noscriptBlockRe = Regex("<noscript\\b[^>]*>.*?</noscript>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val commentRe = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val rubyRtRpRe = Regex("<r[tp]\\b[^>]*>.*?</r[tp]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val headingRe = Regex("<h([1-6])\\b[^>]*>(.*?)</h\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val summaryRe = Regex("<summary\\b[^>]*>(.*?)</summary>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val headingNumberPrefixRe = Regex("^\\s*\\d+(?:\\.\\d+)*\\.?\\s*")
    private val htmlTagRe = Regex("<[^>]+>")
    private val blockBreakRe = Regex("(?i)(?:<br\\s*/?>|</(?:p|div|li|tr|h[1-6]|blockquote)>)")
    private val footnoteRe = Regex("\\[(?:\\d{1,3}|[a-zA-Z]|주\\s*\\d*|각주\\s*\\d*|해석\\s*\\d*|번역\\s*\\d*)\\]")
    private val bracketedSectionTagRe = Regex("^\\[(?:intro|verse|pre-chorus|chorus|post-chorus|bridge|outro|hook|rap|interlude|instrumental|간주|후렴|전주|브릿지|아웃트로)[^\\]]*]$", RegexOption.IGNORE_CASE)
    private val multiSpaceRe = Regex("[ \\t\\xA0]+")

    private data class HeadingSection(
        val level: Int,
        val title: String,
        val start: Int,
        val contentStart: Int,
        var sectionEnd: Int,
    )

    private data class DetailsBlock(
        val start: Int,
        val end: Int,
        val summary: String,
        val bodyHtml: String,
    )

    internal fun stripScriptsStylesAndRuby(html: String): String = html
        .replace(scriptBlockRe, "")
        .replace(styleBlockRe, "")
        .replace(noscriptBlockRe, "")
        .replace(commentRe, "")
        .replace(rubyRtRpRe, "")

    internal fun isolateLyricsRegion(cleanHtml: String, baseTitle: String, rawTitle: String): String? {
        val sections = parseHeadingSections(cleanHtml)
        val normBase = normalizeForMatch(baseTitle)
        val normRaw = normalizeForMatch(rawTitle)

        fun isTitleHeading(title: String): Boolean {
            val nt = normalizeForMatch(title)
            if (nt.isEmpty()) return false
            return (normBase.isNotEmpty() && (nt == normBase || nt.contains(normBase) || normBase.contains(nt))) ||
                (normRaw.isNotEmpty() && (nt == normRaw || nt.contains(normRaw) || normRaw.contains(nt)))
        }

        fun isLyricsHeading(title: String): Boolean {
            val lower = title.trim().lowercase()
            return lower == "가사" ||
                lower.startsWith("가사 ") ||
                lower.startsWith("가사/") ||
                lower.startsWith("가사·") ||
                lower.endsWith(" 가사") ||
                lower.contains("가사 및") ||
                lower.contains("가사/해석") ||
                lower.contains("가사 해석") ||
                lower.contains("가사 번역")
        }

        // 1순위: 곡 제목 섹션 내부의 '가사' 하위 섹션 또는 접이식 블록
        val titleSections = sections.filter { isTitleHeading(it.title) }
        for (ts in titleSections) {
            val childLyrics = sections.firstOrNull { sec ->
                sec.start > ts.start && sec.start < ts.sectionEnd && sec.level > ts.level && isLyricsHeading(sec.title)
            }
            if (childLyrics != null) {
                return preferDetailsInside(cleanHtml.substring(childLyrics.contentStart, childLyrics.sectionEnd))
            }
            val tsHtml = cleanHtml.substring(ts.contentStart, ts.sectionEnd)
            findLyricsDetailsBlocks(tsHtml).singleOrNull()?.let { return it.bodyHtml }
        }

        // 2순위: 문서 내 일반 '가사' 헤딩 섹션 (정확한 "가사" 명칭 우선)
        val lyricsSections = sections.filter { isLyricsHeading(it.title) }
            .sortedBy { if (it.title.trim() == "가사") 0 else 1 }
        for (ls in lyricsSections) {
            val sub = cleanHtml.substring(ls.contentStart, ls.sectionEnd)
            val resolved = preferDetailsInside(sub)
            if (resolved.isNotBlank()) return resolved
        }

        // 3순위: 곡 제목 섹션 전체 또는 문서 내 유일한 '<details><summary>...가사...</summary>' 블록
        titleSections.firstOrNull()?.let { ts ->
            val sub = cleanHtml.substring(ts.contentStart, ts.sectionEnd)
            if (sub.isNotBlank()) return sub
        }

        val allLyricsDetails = findLyricsDetailsBlocks(cleanHtml)
        if (allLyricsDetails.size == 1) {
            return allLyricsDetails.first().bodyHtml
        }
        return null
    }

    private fun preferDetailsInside(sectionHtml: String): String {
        val details = findLyricsDetailsBlocks(sectionHtml)
        return when {
            details.size == 1 -> details.first().bodyHtml
            details.isNotEmpty() -> details.maxByOrNull { it.bodyHtml.length }?.bodyHtml ?: sectionHtml
            else -> sectionHtml
        }
    }

    private fun parseHeadingSections(html: String): List<HeadingSection> {
        val list = headingRe.findAll(html).map { m ->
            val level = m.groupValues[1].toIntOrNull() ?: 6
            val cleanHeading = cleanLineText(decodeHtmlEntities(stripHtmlTags(m.groupValues[2])))
                .replace(headingNumberPrefixRe, "")
                .trim()
            HeadingSection(level, cleanHeading, m.range.first, m.range.last + 1, html.length)
        }.toList()

        for (i in list.indices) {
            val cur = list[i]
            for (j in (i + 1) until list.size) {
                if (list[j].level <= cur.level) {
                    cur.sectionEnd = list[j].start
                    break
                }
            }
        }
        return list
    }

    private fun findLyricsDetailsBlocks(html: String): List<DetailsBlock> {
        val out = ArrayList<DetailsBlock>()
        val lower = html.lowercase()
        var idx = 0
        while (idx < lower.length) {
            val open = lower.indexOf("<details", idx)
            if (open < 0) break
            val openTagEnd = lower.indexOf('>', open)
            if (openTagEnd < 0) break

            var depth = 1
            var scan = openTagEnd + 1
            var closeIdx = -1
            while (scan < lower.length && depth > 0) {
                val nextOpen = lower.indexOf("<details", scan)
                val nextClose = lower.indexOf("</details>", scan)
                if (nextClose < 0) break
                if (nextOpen in 0 until nextClose) {
                    depth++
                    scan = nextOpen + 8
                } else {
                    depth--
                    if (depth == 0) closeIdx = nextClose
                    scan = nextClose + 10
                }
            }
            if (closeIdx < 0) break

            val inner = html.substring(openTagEnd + 1, closeIdx)
            val sumMatch = summaryRe.find(inner)
            val summaryText = sumMatch?.groupValues?.getOrNull(1)?.let { cleanLineText(decodeHtmlEntities(stripHtmlTags(it))) }.orEmpty()
            if (summaryText.contains("가사") || summaryText.contains("펼치기") || summaryText.contains("보기")) {
                val body = if (sumMatch != null) inner.removeRange(sumMatch.range) else inner
                out.add(DetailsBlock(open, closeIdx + 10, summaryText, body))
            }
            idx = closeIdx + 10
        }
        return out
    }

    internal fun extractLyricPairs(regionHtml: String): List<NamuwikiLyricPair> {
        val tablePairs = extractPairsFromTables(regionHtml)
        if (tablePairs.size >= 4) return tablePairs

        val interleavedPairs = extractPairsFromInterleavedLines(regionHtml)
        if (interleavedPairs.size >= 4) return interleavedPairs

        return if (tablePairs.size >= interleavedPairs.size) tablePairs else interleavedPairs
    }

    /**
     * 전략 B: 레거시 2~3열 <table> 파싱.
     * 각 <tr>에서 한글이 주가 아닌 첫 번째 <td>를 원문으로, 한글이 주를 이루고 메타 셀이 아닌 마지막 <td>를 번역으로 선택해
     * 가운데 독음(발음) 열을 자동으로 건너뜁니다.
     */
    internal fun extractPairsFromTables(regionHtml: String): List<NamuwikiLyricPair> {
        val tables = findElementBlocks(regionHtml, "table")
        var best = emptyList<NamuwikiLyricPair>()
        for (tableHtml in tables) {
            val rows = findElementBlocks(tableHtml, "tr")
            if (rows.size < 4) continue
            val pairs = ArrayList<NamuwikiLyricPair>()
            for (rowHtml in rows) {
                val cells = findTableCells(rowHtml)
                if (cells.size < 2) continue

                val cellLines = cells.map { cellHtml -> htmlFragmentToCleanLines(cellHtml) }
                val origIdx = cellLines.indexOfFirst { lines ->
                    lines.isNotEmpty() && lines.any { isForeignOriginalLine(it) && !isMetaLine(it) }
                }
                if (origIdx < 0) continue

                val transIdx = ((origIdx + 1) until cellLines.size).lastOrNull { idx ->
                    val lines = cellLines[idx].filter { !isMetaLine(it) }
                    lines.isNotEmpty() && lines.count { isMostlyHangul(it) } * 2 >= lines.size
                } ?: continue

                val origLines = cellLines[origIdx].filter { !isMetaLine(it) && isForeignOriginalLine(it) }
                val transLines = cellLines[transIdx].filter { !isMetaLine(it) && isMostlyHangul(it) }
                if (origLines.isEmpty() || transLines.isEmpty()) continue

                if (origLines.size == transLines.size) {
                    for (k in origLines.indices) {
                        pairs.add(NamuwikiLyricPair(origLines[k], transLines[k]))
                    }
                } else {
                    pairs.add(NamuwikiLyricPair(origLines.joinToString(" "), transLines.joinToString(" ")))
                }
            }
            if (pairs.size > best.size) best = pairs
        }
        return best
    }

    /**
     * 전략 A: 최신 접이식 [ 가사 보기 ] / 줄 교차 레이아웃 파싱.
     * 상단 멤버 파트 색상 범례와 메타 줄을 걸러낸 뒤, 비한글 원문 줄 뒤 최대 2개의 한글 줄을 읽어
     * "원문 → 한글 독음 → 한글 번역" 3줄 구조에서 마지막 한글 줄(뜻 번역)로 덮어씁니다.
     */
    internal fun extractPairsFromInterleavedLines(regionHtml: String): List<NamuwikiLyricPair> {
        val rawLines = htmlFragmentToCleanLines(regionHtml)
        if (rawLines.isEmpty()) return emptyList()

        // 상단 멤버 파트 색상 범례/메타 라인 제거 (첫 외국어 원문 줄 이전의 한글/범례 라인 건너뛰기)
        val filtered = ArrayList<String>(rawLines.size)
        var seenFirstForeign = false
        for (line in rawLines) {
            if (isMetaLine(line)) continue
            val foreign = isForeignOriginalLine(line)
            if (!seenFirstForeign) {
                if (!foreign || isLikelyLegendLine(line)) continue
                seenFirstForeign = true
            } else if (isLikelyLegendLine(line)) {
                continue
            }
            filtered.add(line)
        }
        if (filtered.isEmpty()) return emptyList()

        var foreignCount = 0
        var koreanCount = 0
        var foreignFollowedByKorean = 0
        val pairs = ArrayList<NamuwikiLyricPair>()

        var i = 0
        while (i < filtered.size) {
            val line = filtered[i]
            if (isForeignOriginalLine(line)) {
                foreignCount++
                var chosenKorean: String? = null
                var step = 1
                // 비한글 원문 줄 뒤 최대 2개의 연속 한글 줄 탐색 → 마지막 한글 줄로 덮어써 독음 제거
                while (step <= 2 && i + step < filtered.size) {
                    val next = filtered[i + step]
                    if (isForeignOriginalLine(next)) break
                    if (isMostlyHangul(next)) {
                        koreanCount++
                        chosenKorean = next
                    }
                    step++
                }
                if (chosenKorean != null) {
                    foreignFollowedByKorean++
                    pairs.add(NamuwikiLyricPair(line, chosenKorean))
                }
                i += step
            } else {
                if (isMostlyHangul(line)) koreanCount++
                i++
            }
        }

        if (foreignCount < 4 || koreanCount < 4) return emptyList()
        if (foreignFollowedByKorean.toFloat() / foreignCount.toFloat() < 0.85f) return emptyList()
        return pairs
    }

    private fun htmlFragmentToCleanLines(fragment: String): List<String> =
        decodeHtmlEntities(stripHtmlTags(fragment.replace(blockBreakRe, "\n")))
            .lineSequence()
            .map { cleanLineText(it) }
            .filter { it.isNotBlank() }
            .toList()

    private fun findElementBlocks(html: String, tagName: String): List<String> {
        val out = ArrayList<String>()
        val lower = html.lowercase()
        val openPat = "<$tagName"
        val closePat = "</$tagName>"
        var idx = 0
        while (idx < lower.length) {
            val open = lower.indexOf(openPat, idx)
            if (open < 0) break
            val afterName = lower.getOrNull(open + openPat.length)
            if (afterName != null && afterName != '>' && !afterName.isWhitespace()) {
                idx = open + openPat.length
                continue
            }
            val openEnd = lower.indexOf('>', open)
            if (openEnd < 0) break
            var depth = 1
            var scan = openEnd + 1
            var closeIdx = -1
            while (scan < lower.length && depth > 0) {
                val nextOpen = lower.indexOf(openPat, scan)
                val nextClose = lower.indexOf(closePat, scan)
                if (nextClose < 0) break
                if (nextOpen in 0 until nextClose) {
                    val c = lower.getOrNull(nextOpen + openPat.length)
                    if (c == '>' || c?.isWhitespace() == true) depth++
                    scan = nextOpen + openPat.length
                } else {
                    depth--
                    if (depth == 0) closeIdx = nextClose
                    scan = nextClose + closePat.length
                }
            }
            if (closeIdx < 0) break
            out.add(html.substring(openEnd + 1, closeIdx))
            idx = closeIdx + closePat.length
        }
        return out
    }

    private fun findTableCells(rowHtml: String): List<String> {
        // 헤더 행(<th>)만 있거나 <th>와 혼재된 헤더 셀 제외: <td>만 추출
        return findElementBlocks(rowHtml, "td")
    }

    private fun stripHtmlTags(s: String): String = s.replace(htmlTagRe, "")

    internal fun cleanLineText(line: String): String = line
        .replace(footnoteRe, "")
        .replace(multiSpaceRe, " ")
        .trim()

    internal fun decodeHtmlEntities(s: String): String {
        if ('&' !in s) return s
        val named = s
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        return numericEntityRe.replace(named) { m ->
            val raw = m.groupValues[1]
            val cp = if (raw.startsWith("x", ignoreCase = true)) {
                raw.drop(1).toIntOrNull(16)
            } else {
                raw.toIntOrNull(10)
            }
            if (cp != null && cp in 1..0x10FFFF) String(Character.toChars(cp)) else m.value
        }
    }

    private val numericEntityRe = Regex("&#(x[0-9a-fA-F]+|\\d+);")

    internal fun isMostlyHangul(line: String): Boolean {
        var hangul = 0
        var letters = 0
        for (ch in line) {
            if (ch in '\uAC00'..'\uD7A3' || ch in '\u3131'..'\u318E') hangul++
            if (ch.isLetter()) letters++
        }
        return hangul > 0 && (letters == 0 || hangul.toFloat() / letters.toFloat() >= 0.45f)
    }

    internal fun isForeignOriginalLine(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || !trimmed.any { it.isLetterOrDigit() }) return false
        return !isMostlyHangul(trimmed)
    }

    private val exactMetaLines = setOf(
        "가사", "원문", "번역", "해석", "발음", "독음", "한국어", "한글", "영어", "일본어",
        "펼치기", "접기", "가사 보기", "[ 가사 보기 ]", "[가사 보기]", "가사 접기", "[ 가사 접기 ]",
        "파트", "파트 분배", "출처", "참고",
    )

    private val metaPrefixRe = Regex(
        "^(?:작사|작곡|편곡|번역|역자|가창|보컬|코러스|프로듀서|프로듀싱|수록|발매|출처|참고|주의|역주|※|▶|●|■|◆|★)\\s*[:：\\-]?\\s*",
        RegexOption.IGNORE_CASE,
    )

    private fun isMetaLine(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return true
        val lower = t.lowercase()
        if (lower in exactMetaLines) return true
        if (lower.startsWith("[") && lower.endsWith("]") && (lower.contains("가사") || lower.contains("펼치") || lower.contains("접기") || bracketedSectionTagRe.matches(t))) {
            return true
        }
        if (bracketedSectionTagRe.matches(t)) return true
        if (metaPrefixRe.containsMatchIn(t)) {
            // "작사 : ...", "번역 : ..." 같은 짧은 크레딧 라인 필터링
            if (t.length <= 80 && (t.contains(':') || t.contains('：') || t.startsWith("※") || t.startsWith("작사") || t.startsWith("작곡") || t.startsWith("편곡"))) {
                return true
            }
        }
        return false
    }

    private fun isLikelyLegendLine(line: String): Boolean {
        val t = line.trim()
        // 상단 파트 범례(예: "원영 / 유진 / 가을", "ALL / 합창", 짧은 색상 구분 라벨)
        if (t == "ALL" || t == "합창" || t == "단체") return true
        if (t.length <= 40 && isMostlyHangul(t) && (t.contains(" / ") || t.contains(" · ") || t.endsWith("파트"))) {
            return true
        }
        return false
    }

    // ------------------------------------------------------------------------- Section 4: Precision Merge & Rollback

    private val nonAlphaNumRe = Regex("[^\\p{L}\\p{N}]")

    internal fun normalizeForMatch(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFKC)
            .replace(nonAlphaNumRe, "")

    internal fun dice2Gram(a: String, b: String): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        if (a == b) return 1f
        if (a.length < 2 || b.length < 2) {
            return if (a == b) 1f else 0f
        }
        val mapA = HashMap<Int, Int>(a.length)
        var countA = 0
        for (i in 0 until a.length - 1) {
            val gram = (a[i].code shl 16) or a[i + 1].code
            mapA[gram] = (mapA[gram] ?: 0) + 1
            countA++
        }
        var overlap = 0
        val countB = b.length - 1
        for (i in 0 until countB) {
            val gram = (b[i].code shl 16) or b[i + 1].code
            val rem = mapA[gram] ?: 0
            if (rem > 0) {
                overlap++
                mapA[gram] = rem - 1
            }
        }
        return (2f * overlap) / (countA + countB).toFloat()
    }

    internal fun lineSimilarity(normA: String, normB: String): Float {
        if (normA.isEmpty() || normB.isEmpty()) return 0f
        val dice = dice2Gram(normA, normB)
        val minLen = minOf(normA.length, normB.length)
        val maxLen = maxOf(normA.length, normB.length)
        val containRatio = if (minLen >= 3 && (normA.contains(normB) || normB.contains(normA))) {
            minLen.toFloat() / maxLen.toFloat()
        } else {
            0f
        }
        return maxOf(dice, containRatio)
    }

    /**
     * 기존 싱크 가사의 원문/타임스탬프를 전혀 손대지 않고 나무위키 번역 쌍과 매칭합니다.
     * - 2-gram Dice 계수 + 부분 문자열 포함 비율이 [MIN_MERGE_SIMILARITY] (0.65f) 이상일 때 매칭
     * - 현재 커서 범위(cursor..cursor+6) 내 후보에 +0.08f 지역성 가산점으로 반복 후렴구 순서 보호
     * - 매칭 줄 수가 max(2, min(싱크줄수, 나무위키쌍수) / 4) 미만이면 오매칭으로 판단해 null 반환(롤백)
     */
    internal fun mergeWithSyncedLyrics(
        syncedLines: List<String>,
        namuPairs: List<NamuwikiLyricPair>,
    ): List<String?>? {
        if (syncedLines.isEmpty() || namuPairs.isEmpty()) return null

        val normNamu = Array(namuPairs.size) { idx -> normalizeForMatch(namuPairs[idx].original) }
        val out = arrayOfNulls<String>(syncedLines.size)
        var cursor = 0
        var matchedCount = 0
        var matchableCount = 0

        for (i in syncedLines.indices) {
            val line = syncedLines[i]
            if (line.isBlank()) continue
            val normSynced = normalizeForMatch(line)
            if (normSynced.isEmpty()) continue
            matchableCount++
            if (isMostlyHangul(line)) continue

            var bestIdx = -1
            var bestScore = 0f
            val windowEnd = cursor + LOCALITY_WINDOW

            for (j in namuPairs.indices) {
                val nn = normNamu[j]
                if (nn.isEmpty()) continue
                val baseSim = lineSimilarity(normSynced, nn)
                val bonus = if (j in cursor..windowEnd) LOCALITY_BONUS else 0f
                val total = baseSim + bonus
                if (total > bestScore) {
                    bestScore = total
                    bestIdx = j
                }
            }

            if (bestIdx >= 0 && bestScore >= MIN_MERGE_SIMILARITY) {
                out[i] = namuPairs[bestIdx].translation
                cursor = (bestIdx + 1).coerceAtMost(namuPairs.size)
                matchedCount++
            }
        }

        val minRequired = maxOf(2, minOf(matchableCount, namuPairs.size) / 4)
        if (matchedCount < minRequired) return null
        return out.toList()
    }
}
