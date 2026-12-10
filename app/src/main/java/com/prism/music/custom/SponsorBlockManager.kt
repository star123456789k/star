package com.prism.music.custom

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * SponsorBlock 카테고리 정의 (YouTube / YouTube Music 커뮤니티 세그먼트 데이터베이스).
 */
enum class SponsorBlockCategory(
    val apiKey: String,
    val labelKo: String,
    val descriptionKo: String,
    val defaultEnabled: Boolean,
    val colorArgb: Long,
) {
    MUSIC_OFFTOPIC(
        apiKey = "music_offtopic",
        labelKo = "비음악 구간",
        descriptionKo = "뮤직비디오 앞·뒤 대화, 연기, 무음 구간",
        defaultEnabled = true,
        colorArgb = 0xFFFF9900L,
    ),
    SPONSOR(
        apiKey = "sponsor",
        labelKo = "스폰서 · 유료 광고",
        descriptionKo = "유료 프로모션, 협찬 소개",
        defaultEnabled = true,
        colorArgb = 0xFF00D400L,
    ),
    INTRO(
        apiKey = "intro",
        labelKo = "인트로 · 오프닝",
        descriptionKo = "시작 무음, 채널 로고, 오프닝",
        defaultEnabled = true,
        colorArgb = 0xFF00E5FFL,
    ),
    OUTRO(
        apiKey = "outro",
        labelKo = "아웃트로 · 엔딩",
        descriptionKo = "엔딩 크레딧, 마무리 화면",
        defaultEnabled = true,
        colorArgb = 0xFF3B82F6L,
    ),
    SELFPROMO(
        apiKey = "selfpromo",
        labelKo = "자체 홍보",
        descriptionKo = "굿즈, 공연, 채널·링크 홍보",
        defaultEnabled = true,
        colorArgb = 0xFFFACC15L,
    ),
    INTERACTION(
        apiKey = "interaction",
        labelKo = "구독 · 좋아요 요청",
        descriptionKo = "구독, 좋아요, 알림 설정 안내",
        defaultEnabled = true,
        colorArgb = 0xFFD946EFL,
    ),
    PREVIEW(
        apiKey = "preview",
        labelKo = "예고 · 요약",
        descriptionKo = "하이라이트 미리보기 또는 요약",
        defaultEnabled = false,
        colorArgb = 0xFF38BDF8L,
    ),
    FILLER(
        apiKey = "filler",
        labelKo = "여담 · 잡담",
        descriptionKo = "노래·본론과 무관한 잡담 구간",
        defaultEnabled = false,
        colorArgb = 0xFFA855F7L,
    );

    companion object {
        val DEFAULT_SET: Set<SponsorBlockCategory> = entries.filter { it.defaultEnabled }.toSet()

        fun fromApiKey(key: String): SponsorBlockCategory? =
            entries.firstOrNull { it.apiKey.equals(key, ignoreCase = true) }
    }
}

/**
 * SponsorBlock에서 조회된 단일 건너뛰기 구간.
 */
data class SponsorSegment(
    val uuid: String,
    val category: SponsorBlockCategory,
    val startMs: Long,
    val endMs: Long,
    val actionType: String = "skip",
) {
    val durationSec: Int get() = ((endMs - startMs) / 1000L).toInt().coerceAtLeast(1)
}

/**
 * 재생바(Scrubber)에 표시하기 위한 정규화(0..1) 세그먼트 정보.
 */
data class SponsorSegmentBar(
    val startFraction: Float,
    val endFraction: Float,
    val colorArgb: Long,
)

/**
 * SponsorBlock 모듈:
 * - 설정 영속화(SharedPreferences + StateFlow)
 * - 개인정보 보호형 SHA-256 4자리 해시 프리픽스 API 조회 (`https://sponsor.ajay.app/api/skipSegments/{prefix}`)
 * - 영상별 세그먼트 메모리 캐시(TTL 30분) 및 실시간 UI 구독
 */
object SponsorBlockManager {
    private const val TAG = "SponsorBlock"
    const val PREFS_NAME = "star_sponsorblock_prefs"

    private const val KEY_ENABLED = "sb_enabled"
    private const val KEY_CATEGORIES = "sb_categories"
    private const val KEY_SHOW_TOAST = "sb_show_toast"
    private const val KEY_SHOW_ON_SCRUBBER = "sb_show_on_scrubber"

    private const val API_BASE = "https://sponsor.ajay.app/api/skipSegments"
    private const val CACHE_TTL_MS = 30L * 60L * 1000L
    private const val MAX_CACHE_ENTRIES = 160

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private data class CacheEntry(
        val categorySignature: String,
        val segments: List<SponsorSegment>,
        val fetchedAtMs: Long,
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val _segmentsByVideo = MutableStateFlow<Map<String, List<SponsorSegment>>>(emptyMap())
    val segmentsByVideo: StateFlow<Map<String, List<SponsorSegment>>> = _segmentsByVideo

    private var _enabledFlow: MutableStateFlow<Boolean>? = null
    private var _categoriesFlow: MutableStateFlow<Set<SponsorBlockCategory>>? = null
    private var _showToastFlow: MutableStateFlow<Boolean>? = null
    private var _showOnScrubberFlow: MutableStateFlow<Boolean>? = null

    private fun getEnabledFlow(context: Context): MutableStateFlow<Boolean> =
        _enabledFlow ?: synchronized(this) {
            _enabledFlow ?: MutableStateFlow(isEnabled(context)).also { _enabledFlow = it }
        }

    private fun getCategoriesFlow(context: Context): MutableStateFlow<Set<SponsorBlockCategory>> =
        _categoriesFlow ?: synchronized(this) {
            _categoriesFlow ?: MutableStateFlow(getEnabledCategories(context)).also { _categoriesFlow = it }
        }

    private fun getShowToastFlow(context: Context): MutableStateFlow<Boolean> =
        _showToastFlow ?: synchronized(this) {
            _showToastFlow ?: MutableStateFlow(isShowSkipToastEnabled(context)).also { _showToastFlow = it }
        }

    private fun getShowOnScrubberFlow(context: Context): MutableStateFlow<Boolean> =
        _showOnScrubberFlow ?: synchronized(this) {
            _showOnScrubberFlow ?: MutableStateFlow(isShowOnScrubberEnabled(context)).also { _showOnScrubberFlow = it }
        }

    fun observeEnabled(context: Context): StateFlow<Boolean> = getEnabledFlow(context.applicationContext)
    fun observeEnabledCategories(context: Context): StateFlow<Set<SponsorBlockCategory>> = getCategoriesFlow(context.applicationContext)

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).commit()
        getEnabledFlow(context.applicationContext).value = enabled
        if (!enabled) {
            _segmentsByVideo.value = emptyMap()
        }
    }

    fun getEnabledCategories(context: Context): Set<SponsorBlockCategory> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_CATEGORIES)) return SponsorBlockCategory.DEFAULT_SET
        val raw = prefs.getStringSet(KEY_CATEGORIES, null) ?: return SponsorBlockCategory.DEFAULT_SET
        return raw.mapNotNull { SponsorBlockCategory.fromApiKey(it) }.toSet()
    }

    fun setEnabledCategories(context: Context, categories: Set<SponsorBlockCategory>) {
        val keys = categories.map { it.apiKey }.toSet()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_CATEGORIES, keys).commit()
        getCategoriesFlow(context.applicationContext).value = categories
        cache.clear()
        _segmentsByVideo.value = emptyMap()
    }

    fun toggleCategory(context: Context, category: SponsorBlockCategory, enabled: Boolean) {
        val current = getEnabledCategories(context).toMutableSet()
        if (enabled) current += category else current -= category
        setEnabledCategories(context, current)
    }

    fun isShowSkipToastEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SHOW_TOAST, true)

    fun setShowSkipToastEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHOW_TOAST, enabled).commit()
        getShowToastFlow(context.applicationContext).value = enabled
    }

    fun isShowOnScrubberEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SHOW_ON_SCRUBBER, true)

    fun setShowOnScrubberEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHOW_ON_SCRUBBER, enabled).commit()
        getShowOnScrubberFlow(context.applicationContext).value = enabled
    }

    fun resetToDefaults(context: Context) {
        setEnabled(context, false)
        setEnabledCategories(context, SponsorBlockCategory.DEFAULT_SET)
        setShowSkipToastEnabled(context, true)
        setShowOnScrubberEnabled(context, true)
    }

    fun reload(context: Context) {
        val app = context.applicationContext
        _enabledFlow?.value = isEnabled(app)
        _categoriesFlow?.value = getEnabledCategories(app)
        _showToastFlow?.value = isShowSkipToastEnabled(app)
        _showOnScrubberFlow?.value = isShowOnScrubberEnabled(app)
        cache.clear()
        _segmentsByVideo.value = emptyMap()
    }

    @Composable
    fun rememberEnabled(): Boolean {
        val ctx = LocalContext.current
        val flow = remember(ctx) { getEnabledFlow(ctx.applicationContext) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberEnabledCategories(): Set<SponsorBlockCategory> {
        val ctx = LocalContext.current
        val flow = remember(ctx) { getCategoriesFlow(ctx.applicationContext) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberShowSkipToast(): Boolean {
        val ctx = LocalContext.current
        val flow = remember(ctx) { getShowToastFlow(ctx.applicationContext) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberShowOnScrubber(): Boolean {
        val ctx = LocalContext.current
        val flow = remember(ctx) { getShowOnScrubberFlow(ctx.applicationContext) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberScrubberBars(videoId: String?, durationMs: Long): List<SponsorSegmentBar> {
        val enabled = rememberEnabled()
        val show = rememberShowOnScrubber()
        val allSegments by segmentsByVideo.collectAsState()
        return remember(enabled, show, videoId, durationMs, allSegments) {
            if (!enabled || !show || videoId.isNullOrBlank() || durationMs <= 0L) {
                emptyList()
            } else {
                val segs = allSegments[videoId].orEmpty()
                segs.mapNotNull { seg ->
                    val start = (seg.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    val end = (seg.endMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    if (end - start <= 0.002f) null
                    else SponsorSegmentBar(start, end, seg.category.colorArgb)
                }
            }
        }
    }

    fun cachedSegmentsFor(videoId: String): List<SponsorSegment>? = cache[videoId]?.segments

    /**
     * SponsorBlock 개인정보 보호 API용 SHA-256 해시 프리픽스(기본 4자리 소문자 16진수)를 계산합니다.
     */
    internal fun sha256Prefix(videoId: String, prefixLength: Int = 4): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.substring(0, prefixLength.coerceIn(4, 32))
    }

    /**
     * SponsorBlock `/api/skipSegments/{hashPrefix}` 요청 URL을 생성합니다.
     */
    internal fun buildSkipSegmentsUrl(
        videoId: String,
        categories: Collection<SponsorBlockCategory>,
    ): String {
        val prefix = sha256Prefix(videoId)
        val catJson = categories
            .sortedBy { it.apiKey }
            .joinToString(prefix = "[", postfix = "]") { "\"${it.apiKey}\"" }
        val actionJson = "[\"skip\"]"
        val encodedCats = URLEncoder.encode(catJson, "UTF-8")
        val encodedActions = URLEncoder.encode(actionJson, "UTF-8")
        return "$API_BASE/$prefix?categories=$encodedCats&actionTypes=$encodedActions"
    }

    /**
     * SponsorBlock 해시 프리픽스 응답 JSON을 파싱하여 [videoId]와 일치하는 유효 세그먼트 목록을 반환합니다.
     */
    internal fun parseSkipSegmentsResponse(
        jsonText: String,
        videoId: String,
        allowedCategories: Set<SponsorBlockCategory>,
    ): List<SponsorSegment> {
        val root = runCatching { json.parseToJsonElement(jsonText) }.getOrNull() as? JsonArray ?: return emptyList()
        val parsed = mutableListOf<SponsorSegment>()
        for (elem in root) {
            val videoObj = elem as? JsonObject ?: continue
            val vid = videoObj["videoID"]?.jsonPrimitive?.content ?: continue
            if (vid != videoId) continue
            val segArr = videoObj["segments"]?.jsonArray ?: continue
            for (segElem in segArr) {
                val segObj = segElem as? JsonObject ?: continue
                val actionType = segObj["actionType"]?.jsonPrimitive?.content ?: "skip"
                if (actionType.isNotBlank() && actionType != "skip") continue
                val categoryKey = segObj["category"]?.jsonPrimitive?.content ?: continue
                val category = SponsorBlockCategory.fromApiKey(categoryKey) ?: continue
                if (category !in allowedCategories) continue
                val bounds = segObj["segment"]?.jsonArray ?: continue
                if (bounds.size < 2) continue
                val startSec = bounds[0].jsonPrimitive.doubleOrNull ?: continue
                val endSec = bounds[1].jsonPrimitive.doubleOrNull ?: continue
                val startMs = (startSec * 1000.0).toLong().coerceAtLeast(0L)
                val endMs = (endSec * 1000.0).toLong()
                if (endMs <= startMs + 300L) continue
                val uuid = segObj["UUID"]?.jsonPrimitive?.content
                    ?.takeIf { it.isNotBlank() }
                    ?: "${videoId}_${category.apiKey}_${startMs}_${endMs}"
                parsed += SponsorSegment(
                    uuid = uuid,
                    category = category,
                    startMs = startMs,
                    endMs = endMs,
                    actionType = actionType,
                )
            }
        }
        return parsed
            .distinctBy { it.uuid }
            .sortedBy { it.startMs }
    }

    /**
     * 현재 재생 위치([positionMs])가 아직 건너뛰지 않은 세그먼트 내부에 진입했는지 판별합니다.
     */
    internal fun findActiveSkipSegment(
        segments: List<SponsorSegment>,
        positionMs: Long,
        skippedUuids: Set<String>,
        marginBeforeEndMs: Long = 350L,
    ): SponsorSegment? {
        if (segments.isEmpty() || positionMs < 0L) return null
        return segments.firstOrNull { seg ->
            seg.uuid !in skippedUuids &&
                positionMs >= seg.startMs &&
                positionMs < (seg.endMs - marginBeforeEndMs)
        }
    }

    /**
     * 주어진 YouTube [videoId]의 SponsorBlock 세그먼트를 조회(또는 캐시 반환)합니다.
     */
    suspend fun fetchSegments(
        context: Context,
        http: OkHttpClient,
        videoId: String,
    ): List<SponsorSegment> {
        val cleanId = videoId.trim()
        if (cleanId.isBlank() || cleanId.startsWith("local:")) return emptyList()
        if (!isEnabled(context)) return emptyList()
        val categories = getEnabledCategories(context)
        if (categories.isEmpty()) return emptyList()

        val sig = categories.map { it.apiKey }.sorted().joinToString(",")
        val now = System.currentTimeMillis()
        cache[cleanId]?.let { cached ->
            if (cached.categorySignature == sig && (now - cached.fetchedAtMs) < CACHE_TTL_MS) {
                publishSegments(cleanId, cached.segments)
                return cached.segments
            }
        }

        val fetched = withContext(Dispatchers.IO) {
            runCatching {
                val url = buildSkipSegmentsUrl(cleanId, categories)
                val client = http.newBuilder()
                    .callTimeout(5, TimeUnit.SECONDS)
                    .connectTimeout(4, TimeUnit.SECONDS)
                    .readTimeout(4, TimeUnit.SECONDS)
                    .build()
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", "PrismMusic-SponsorBlock/1.0")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    when (resp.code) {
                        200 -> {
                            val body = resp.body.string()
                            parseSkipSegmentsResponse(body, cleanId, categories)
                        }
                        404 -> emptyList() // 등록된 세그먼트 없음 (정상)
                        else -> {
                            Log.d(TAG, "API returned HTTP ${resp.code} for $cleanId")
                            null
                        }
                    }
                }
            }.onFailure { e ->
                Log.d(TAG, "Fetch failed for $cleanId: ${e.message}")
            }.getOrNull()
        } ?: return emptyList()

        if (cache.size >= MAX_CACHE_ENTRIES) {
            val oldestKey = cache.entries.minByOrNull { it.value.fetchedAtMs }?.key
            if (oldestKey != null) cache.remove(oldestKey)
        }
        cache[cleanId] = CacheEntry(sig, fetched, now)
        publishSegments(cleanId, fetched)
        return fetched
    }

    private fun publishSegments(videoId: String, segments: List<SponsorSegment>) {
        val current = _segmentsByVideo.value
        if (current[videoId] == segments) return
        val next = LinkedHashMap(current)
        if (segments.isEmpty()) next.remove(videoId) else next[videoId] = segments
        while (next.size > 24) {
            val firstKey = next.keys.firstOrNull() ?: break
            next.remove(firstKey)
        }
        _segmentsByVideo.value = next
    }
}
