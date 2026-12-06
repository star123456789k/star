package com.prism.music.custom

import android.content.Context
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.model.Song
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

enum class MoodEffectTheme(
    val label: String,
    val emoji: String,
    val sampleKeywords: String,
) {
    RAIN("비", "🌧️", "비, 빗소리, 장마, 우산, 소나기, 雨, rain"),
    SNOW("눈", "❄️", "첫눈, 함박눈, 눈송이, 雪, 粉雪, snow"),
    NIGHT_SKY("밤하늘", "🌌", "밤하늘, 은하수, 별빛, 유성, 달빛, 夜空, 星空, starry"),
    CHERRY_BLOSSOM("벚꽃", "🌸", "벚꽃, 꽃잎, 꽃비, 사쿠라, 桜, 花びら, sakura"),
    OCEAN("바다", "🌊", "바다, 파도, 해변, 수평선, 심해, 海, 波, ocean"),
    SPRING("봄", "🌿", "봄바람, 봄날, 새싹, 꽃바람, 春, 春風, spring"),
    SUMMER("여름", "☀️", "여름, 한여름, 태양, 해바라기, 청량, 夏, summer"),
    AUTUMN("가을", "🍁", "가을, 낙엽, 단풍, 코스모스, 秋, 紅葉, autumn"),
    WINTER("겨울", "🧊", "겨울, 한겨울, 입김, 크리스마스, 서리, 冬, winter"),
    BREAKUP("이별", "💧", "이별, 그리움, 눈물, 외로움, 슬픔, 別れ, 涙, goodbye"),
    LOVE("사랑", "💗", "사랑, 설렘, 고백, 두근, 로맨스, 愛, 恋, love"),
    FIRE("불꽃", "🔥", "불꽃, 타올라, 화염, 불타, 열정, 炎, fire, flame"),
    SUNSET("노을", "🌅", "노을, 석양, 황혼, 해질녘, 夕焼け, 黄昏, sunset"),
    FIREFLY("반딧불", "✨", "반딧불, 숲속, 초원, 여름밤, 마법, 蛍, 森, firefly"),
    NEON_CITY("도시·네온", "🌃", "네온, 야경, 도시, 드라이브, 가로등, ネオン, neon, city"),
    DREAM("꿈·몽환", "☁️", "꿈, 몽환, 구름, 환상, 날개, 夢, 雲, dream, cloud"),
    FIREWORKS("불꽃놀이", "🎆", "불꽃놀이, 축제, 파티, 팡파레, 폭죽, 花火, fireworks"),
    STORM("폭풍·번개", "⚡", "폭풍, 번개, 천둥, 태풍, 벼락, 嵐, 雷, storm");

    companion object {
        fun fromKey(raw: String?): MoodEffectTheme? {
            if (raw.isNullOrBlank()) return null
            val norm = raw.trim().uppercase()
            return entries.firstOrNull { it.name == norm || it.label == raw.trim() }
        }
    }
}

data class MoodMatchResult(
    val theme: MoodEffectTheme,
    val keyword: String,
    val source: String,
    val reason: String = "",
)

/**
 * AI 가사 분석 + 다국어 키워드 추출 기반 곡 분위기 자동 매칭 이펙트 엔진 및 제로-GC Canvas 렌더러.
 */
object CustomMoodEffects {
    const val CACHE_DIR_NAME = "ai_mood_effect_cache"
    private const val CACHE_VERSION = "v1"

    private val _activeMoodFlow = MutableStateFlow<MoodMatchResult?>(null)
    val activeMoodFlow: StateFlow<MoodMatchResult?> = _activeMoodFlow

    private val memCache = object : LinkedHashMap<String, MoodMatchResult>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MoodMatchResult>?) = size > 80
    }
    private val inFlightLocks = ConcurrentHashMap<String, Mutex>()

    private data class KeywordRule(
        val theme: MoodEffectTheme,
        val strongWords: List<String>,
        val normalWords: List<String>,
    )

    private val KEYWORD_RULES = listOf(
        KeywordRule(
            MoodEffectTheme.CHERRY_BLOSSOM,
            strongWords = listOf("벚꽃", "사쿠라", "꽃비", "桜", "さくら", "sakura", "cherry blossom", "cherry blossoms"),
            normalWords = listOf("꽃잎", "흩날리", "꽃잎이", "花びら", "petal", "petals"),
        ),
        KeywordRule(
            MoodEffectTheme.FIREWORKS,
            strongWords = listOf("불꽃놀이", "폭죽", "팡파레", "花火", "打ち上げ花火", "firework", "fireworks"),
            normalWords = listOf("축제", "페스티벌", "파티", "祭り", "festival", "celebration"),
        ),
        KeywordRule(
            MoodEffectTheme.STORM,
            strongWords = listOf("천둥", "번개", "벼락", "폭풍", "태풍", "폭우", "雷", "稲妻", "嵐", "thunder", "lightning", "thunderstorm"),
            normalWords = listOf("바람이 몰아", "소용돌이", "storm", "tempest", "hurricane"),
        ),
        KeywordRule(
            MoodEffectTheme.RAIN,
            strongWords = listOf("빗소리", "빗물", "소나기", "장마", "우산", "이슬비", "가랑비", "雨音", "梅雨", "傘", "raindrop", "raindrops", "drizzle"),
            normalWords = listOf("비가 ", "비가내", "비 내리", "비에 젖", "비처럼", "아메", "雨", "rain", "rainy", "pouring"),
        ),
        KeywordRule(
            MoodEffectTheme.SNOW,
            strongWords = listOf("첫눈", "함박눈", "눈꽃", "눈송이", "설원", "눈이 내", "눈사람", "粉雪", "吹雪", "snowfall", "snowflake", "snowflakes"),
            normalWords = listOf("하얀 눈", "흰 눈", "설경", "雪", "ゆき", "snow", "snowing", "snowy"),
        ),
        KeywordRule(
            MoodEffectTheme.NIGHT_SKY,
            strongWords = listOf("밤하늘", "은하수", "별똥별", "유성", "별빛", "달빛", "별자리", "夜空", "星空", "銀河", "流れ星", "night sky", "starlight", "moonlight", "milky way"),
            normalWords = listOf("새벽별", "밤의 별", "어둔 하늘", "별이 빛", "星", "月明かり", "starry", "stars", "galaxy", "constellation"),
        ),
        KeywordRule(
            MoodEffectTheme.OCEAN,
            strongWords = listOf("바닷가", "파도", "해변", "수평선", "백사장", "심해", "바닷물", "모래사장", "砂浜", "海辺", "波音", "ocean", "waves", "seashore"),
            normalWords = listOf("바다", "물결", "항해", "푸른 물", "海", "波", "sea", "beach", "tide", "surf"),
        ),
        KeywordRule(
            MoodEffectTheme.SUNSET,
            strongWords = listOf("노을", "석양", "황혼", "해질녘", "붉은 하늘", "夕焼け", "夕暮れ", "黄昏", "sunset", "twilight", "dusk"),
            normalWords = listOf("저녁놀", "해가 지", "저무는", "붉게 물든", "golden hour", "horizon"),
        ),
        KeywordRule(
            MoodEffectTheme.FIREFLY,
            strongWords = listOf("반딧불", "반딧불이", "개똥벌레", "蛍", "ほたる", "firefly", "fireflies"),
            normalWords = listOf("숲속", "반짝이는 숲", "요정", "마법 같은", "동화 속", "森の", "fairytale", "enchanted", "glowing"),
        ),
        KeywordRule(
            MoodEffectTheme.NEON_CITY,
            strongWords = listOf("네온", "네온사인", "야경", "가로등", "고속도로", "미드나잇", "ネオン", "夜景", "都会", "neon", "skyline", "city lights"),
            normalWords = listOf("도시", "빌딩", "드라이브", "새벽 거리", "불빛", "전광판", "街灯", "midnight", "downtown", "freeway"),
        ),
        KeywordRule(
            MoodEffectTheme.SPRING,
            strongWords = listOf("봄바람", "봄날", "새봄", "꽃바람", "민들레", "새싹", "春風", "春の日", "springtime"),
            normalWords = listOf("봄이 ", "봄은 ", "봄의 ", "따스한", "꽃봉오리", "산들바람", "春", "spring", "breeze", "bloom"),
        ),
        KeywordRule(
            MoodEffectTheme.SUMMER,
            strongWords = listOf("한여름", "뜨거운 태양", "해바라기", "여름밤", "여름날", "아이스", "真夏", "ひまわり", "summertime"),
            normalWords = listOf("여름", "태양", "햇살", "청량", "선풍기", "夏", "太陽", "summer", "sunshine", "sunny"),
        ),
        KeywordRule(
            MoodEffectTheme.AUTUMN,
            strongWords = listOf("가을", "낙엽", "단풍", "코스모스", "갈대", "은행나무", "紅葉", "落ち葉", "枯葉", "autumn", "fall leaves"),
            normalWords = listOf("쓸쓸한 바람", "낙엽이", "붉은 잎", "秋", "あき", "september", "october"),
        ),
        KeywordRule(
            MoodEffectTheme.WINTER,
            strongWords = listOf("한겨울", "입김", "크리스마스", "빙하", "고드름", "서리", "겨울밤", "真冬", "クリスマス", "frost", "christmas"),
            normalWords = listOf("겨울", "추위", "얼음", "시린", "찬 바람", "冬", "ふゆ", "winter", "december", "freezing"),
        ),
        KeywordRule(
            MoodEffectTheme.FIRE,
            strongWords = listOf("화염", "불길", "불꽃", "타올라", "불태워", "잿더미", "炎", "燃え", "inferno", "wildfire"),
            normalWords = listOf("불타", "뜨겁게", "열정", "불씨", "火花", "fire", "flame", "burn", "burning", "blaze"),
        ),
        KeywordRule(
            MoodEffectTheme.BREAKUP,
            strongWords = listOf("이별", "헤어짐", "헤어져", "이별하", "실연", "미련", "別れ", "失恋", "heartbreak", "breakup"),
            normalWords = listOf("눈물", "그리움", "그리워", "외로움", "혼자", "떠나간", "슬픔", "안녕", "涙", "寂しい", "lonely", "tears", "goodbye", "miss you"),
        ),
        KeywordRule(
            MoodEffectTheme.LOVE,
            strongWords = listOf("사랑해", "사랑하", "첫사랑", "고백", "로맨스", "심장박동", "愛してる", "大好き", "恋心", "fall in love"),
            normalWords = listOf("사랑", "설렘", "두근거", "연인", "키스", "포옹", "마음속", "愛", "恋", "好き", "love", "darling", "romance", "heartbeat", "sweetheart"),
        ),
        KeywordRule(
            MoodEffectTheme.DREAM,
            strongWords = listOf("몽환", "백일몽", "꿈결", "꿈속", "뭉게구름", "유영", "幻想", "夢の中", "daydream", "floating"),
            normalWords = listOf("꿈", "구름", "환상", "날개", "하늘을 날", "천사", "夢", "雲", "翼", "dream", "cloud", "clouds", "fantasy", "angel"),
        ),
    )

    fun updateActiveMood(result: MoodMatchResult?) {
        _activeMoodFlow.value = result
    }

    fun clearMemoryCache() {
        synchronized(memCache) { memCache.clear() }
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        return md.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun cacheDir(context: Context): File = File(context.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    private fun cacheKey(songId: String, config: AiConfig): String =
        "${CACHE_VERSION}_${md5(songId)}_${md5("${config.provider.name}_${config.model}_${config.endpoint}").take(10)}"

    private fun cleanLyricTexts(lines: List<LyricLine>): List<String> = lines.mapNotNull { line ->
        if (line.isGap) return@mapNotNull null
        val t = line.text.trim()
        if (t.isBlank() || (t.startsWith("[") && t.endsWith("]"))) null else t
    }

    fun getCachedAiMatch(context: Context, songId: String): MoodMatchResult? {
        val config = AiTranslationConfigStore.getConfig(context)
        val key = cacheKey(songId, config)
        synchronized(memCache) { memCache[key]?.let { return it } }
        val file = File(cacheDir(context), "$key.json")
        if (!file.exists()) return null
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@runCatching null
            val keyword = obj.optString("keyword", theme.label).trim().ifBlank { theme.label }
            val reason = obj.optString("reason", "").trim()
            val res = MoodMatchResult(theme = theme, keyword = keyword, source = "AI 분석", reason = reason)
            synchronized(memCache) { memCache[key] = res }
            res
        }.getOrNull()
    }

    private fun saveAiMatch(context: Context, key: String, result: MoodMatchResult) {
        synchronized(memCache) { memCache[key] = result }
        runCatching {
            val obj = JSONObject().apply {
                put("theme", result.theme.name)
                put("keyword", result.keyword)
                put("reason", result.reason)
                put("savedAt", System.currentTimeMillis())
            }
            File(cacheDir(context), "$key.json").writeText(obj.toString(), Charsets.UTF_8)
        }
    }

    /**
     * 제목 · 번역 제목 · 가사 · 번역 가사 · 이미 캐시된 AI 해석 키워드를 종합 스캔해 즉시 최적의 분위기 테마를 찾습니다.
     */
    fun matchByKeywords(
        context: Context,
        song: Song,
        lyricsLines: List<LyricLine>,
        translatedTitle: String? = null,
        translatedLyrics: List<String>? = null,
    ): MoodMatchResult? {
        val titleBlock = listOfNotNull(song.title, translatedTitle).joinToString(" ").lowercase()
        val cachedAi = runCatching { AiSongAnalyzer.getCached(context, song.id, lyricsLines) }.getOrNull()
        val aiKeywordsBlock = buildString {
            cachedAi?.moodKeywords?.forEach { append(' ').append(it) }
            cachedAi?.oneLineSummary?.let { append(' ').append(it) }
            cachedAi?.narrativeFrame?.setting?.let { append(' ').append(it) }
        }.lowercase()
        val lyricsBlock = (cleanLyricTexts(lyricsLines).take(120) + translatedLyrics.orEmpty().take(120))
            .joinToString("\n")
            .lowercase()

        if (titleBlock.isBlank() && aiKeywordsBlock.isBlank() && lyricsBlock.isBlank()) return null

        var bestTheme: MoodEffectTheme? = null
        var bestScore = 0
        var bestKeyword = ""
        var bestFromAi = false

        for (rule in KEYWORD_RULES) {
            var score = 0
            var matchedKw = ""
            var hitInAi = false

            for (w in rule.strongWords) {
                val wl = w.lowercase()
                if (wl in titleBlock) {
                    score += 8
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (aiKeywordsBlock.isNotEmpty() && wl in aiKeywordsBlock) {
                    score += 7
                    hitInAi = true
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (lyricsBlock.isNotEmpty() && wl in lyricsBlock) {
                    val count = countOccurrences(lyricsBlock, wl).coerceAtMost(4)
                    score += 4 * count
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
            }
            for (w in rule.normalWords) {
                val wl = w.lowercase()
                if (wl in titleBlock) {
                    score += 4
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (aiKeywordsBlock.isNotEmpty() && wl in aiKeywordsBlock) {
                    score += 4
                    hitInAi = true
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
                if (lyricsBlock.isNotEmpty() && wl in lyricsBlock) {
                    val count = countOccurrences(lyricsBlock, wl).coerceAtMost(5)
                    score += 2 * count
                    if (matchedKw.isEmpty()) matchedKw = w.trim()
                }
            }

            if (score > bestScore && score >= 4) {
                bestScore = score
                bestTheme = rule.theme
                bestKeyword = matchedKw.ifBlank { rule.theme.label }
                bestFromAi = hitInAi
            }
        }

        val chosen = bestTheme ?: return null
        val src = if (bestFromAi) "AI · 가사 키워드" else "가사 · 제목 키워드"
        return MoodMatchResult(
            theme = chosen,
            keyword = bestKeyword,
            source = src,
        )
    }

    private fun countOccurrences(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var idx = 0
        while (count < 6) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) break
            count++
            idx = found + needle.length
        }
        return count
    }

    /**
     * 연결된 AI 엔진이 설정되어 있을 때 노래 제목·가사를 한 번만 경량 분류하여 정확한 분위기 테마를 캐시합니다.
     * API 키가 없거나 오프라인일 경우 조용히 null을 반환합니다.
     */
    suspend fun classifyWithAiIfAvailable(
        context: Context,
        http: OkHttpClient,
        song: Song,
        lyricsLines: List<LyricLine>,
    ): MoodMatchResult? = withContext(Dispatchers.IO) {
        val config = AiTranslationConfigStore.getConfig(context)
        if (config.apiKey.isBlank()) return@withContext null

        getCachedAiMatch(context, song.id)?.let { return@withContext it }

        val cleaned = cleanLyricTexts(lyricsLines)
        if (cleaned.isEmpty()) return@withContext null

        val key = cacheKey(song.id, config)
        val mutex = inFlightLocks.computeIfAbsent(key) { Mutex() }
        mutex.withLock {
            getCachedAiMatch(context, song.id)?.let { return@withLock it }

            val lyricSample = buildString {
                var chars = 0
                cleaned.take(64).forEachIndexed { idx, line ->
                    if (chars > 1800) return@forEachIndexed
                    appendLine("${idx + 1}. $line")
                    chars += line.length + 5
                }
            }

            val systemPrompt = """You classify a song's dominant visual atmosphere from its title and lyrics into ONE theme key.
Allowed theme keys (choose exactly one):
RAIN, SNOW, NIGHT_SKY, CHERRY_BLOSSOM, OCEAN, SPRING, SUMMER, AUTUMN, WINTER, BREAKUP, LOVE, FIRE, SUNSET, FIREFLY, NEON_CITY, DREAM, FIREWORKS, STORM

Return pure JSON only:
{"theme":"THEME_KEY","keyword":"가장 상징적인 한국어 키워드 1~2단어","reason":"짧은 한국어 이유 1문장"}"""

            val userPrompt = buildString {
                appendLine("Title: ${song.title}")
                if (song.artistText.isNotBlank()) appendLine("Artist: ${song.artistText}")
                appendLine("Lyrics:")
                append(lyricSample)
            }

            try {
                val raw = AiLyricsTranslator.generateText(
                    http = http,
                    config = config,
                    systemPrompt = systemPrompt,
                    userContent = userPrompt,
                    temperature = 0.25,
                    maxTokens = 180,
                    jsonOutput = true,
                )
                var jsonText = raw.trim()
                if (jsonText.startsWith("```json")) jsonText = jsonText.removePrefix("```json").trim()
                else if (jsonText.startsWith("```")) jsonText = jsonText.removePrefix("```").trim()
                if (jsonText.endsWith("```")) jsonText = jsonText.removeSuffix("```").trim()
                val s = jsonText.indexOf('{')
                val e = jsonText.lastIndexOf('}')
                if (s != -1 && e > s) jsonText = jsonText.substring(s, e + 1)

                val obj = JSONObject(jsonText)
                val theme = MoodEffectTheme.fromKey(obj.optString("theme")) ?: return@withLock null
                val keyword = obj.optString("keyword", theme.label).trim().ifBlank { theme.label }
                val reason = obj.optString("reason", "").trim()
                val result = MoodMatchResult(
                    theme = theme,
                    keyword = keyword,
                    source = "AI 가사 분석",
                    reason = reason,
                )
                saveAiMatch(context, key, result)
                result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
}

/** 18종 분위기 이펙트 공용 제로-GC 파티클 슬롯 (48개 사전 할당). */
private class MoodParticle(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    var size: Float,
    var phase: Float,
    var depth: Float,
    var rotDeg: Float,
    var rotSpeed: Float,
    var colorSlot: Int,
)

private const val MOOD_PARTICLE_COUNT = 48

/**
 * 재생 화면 배경 위로 곡의 분위기(비 · 눈 · 밤하늘 · 벚꽃 · 바다 · 계절 · 이별 · 사랑 등 18종)에 맞는
 * 감성적 시각 이펙트를 자연스럽게 오버레이하는 컴포저블.
 */
@Composable
fun MoodEffectOverlayLayer(
    song: Song,
    lyricsLines: List<LyricLine>,
    isPlaying: Boolean,
    visible: Boolean,
    inkLight: Boolean,
    reduceMotion: Boolean,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val c = LocalContainer.current
    val enabled = CustomSettings.rememberMoodEffectEnabled()
    val intensityLevel = CustomSettings.rememberMoodEffectIntensity()
    val overrideName = CustomSettings.rememberMoodEffectOverride()

    if (!enabled || inkLight || reduceMotion) {
        LaunchedEffect(enabled) {
            if (!enabled) CustomMoodEffects.updateActiveMood(null)
        }
        return
    }

    val lyricsKey = lyricsLines.size
    var resolvedMatch by remember(song.id, overrideName) { mutableStateOf<MoodMatchResult?>(null) }

    LaunchedEffect(song.id, lyricsKey, overrideName) {
        val manual = MoodEffectTheme.fromKey(overrideName)
        if (manual != null) {
            val res = MoodMatchResult(manual, manual.label, "직접 고정 선택")
            resolvedMatch = res
            CustomMoodEffects.updateActiveMood(res)
            return@LaunchedEffect
        }

        // 1차: 이미 캐시된 AI 분류 결과 또는 즉시 다국어 가사/제목 키워드 매칭
        val targetLang = c.settings.current.lyrics.translateTo
        val transTitle = runCatching { CustomTitleTranslator.getBestCached(context, song, targetLang) }.getOrNull()
        val quick = CustomMoodEffects.getCachedAiMatch(context, song.id)
            ?: CustomMoodEffects.matchByKeywords(context, song, lyricsLines, transTitle)
        if (quick != null) {
            resolvedMatch = quick
            CustomMoodEffects.updateActiveMood(quick)
        }

        // 2차: AI 키가 설정되어 있으면 비동기로 정확한 AI 분위기 매칭 시도
        val ai = CustomMoodEffects.classifyWithAiIfAvailable(context, c.http, song, lyricsLines)
        if (ai != null) {
            resolvedMatch = ai
            CustomMoodEffects.updateActiveMood(ai)
        } else if (quick == null) {
            // 가사 대기 중이어도 타이틀만으로 재시도; 완전히 매칭 키워드가 없으면 깔끔하게 무이펙트 유지
            resolvedMatch = null
            CustomMoodEffects.updateActiveMood(null)
        }
    }

    val activeTheme = resolvedMatch?.theme
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var lifecycleStarted by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            lifecycleStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val particles = remember {
        Array(MOOD_PARTICLE_COUNT) { i ->
            val seed1 = (i * 0.6180339887f + 0.13f) % 1f
            val seed2 = (i * 0.3819660113f + 0.07f) % 1f
            val depth = 0.40f + (i % 5) * 0.15f
            MoodParticle(
                x = seed1,
                y = seed2,
                vx = ((i % 7) - 3) * 0.014f,
                vy = 0.08f + (i % 6) * 0.032f,
                size = 0.65f + (i % 5) * 0.24f,
                phase = i * 1.41f,
                depth = depth,
                rotDeg = (i * 37f) % 360f,
                rotSpeed = ((i % 5) - 2) * 28f,
                colorSlot = i % 4,
            )
        }
    }
    val shapePath = remember { Path() }
    val frameTick = remember { mutableLongStateOf(0L) }
    var presence by remember { mutableFloatStateOf(0f) }
    var timeSec by remember { mutableFloatStateOf(0f) }
    var currentTheme by remember { mutableStateOf<MoodEffectTheme?>(null) }
    var prevTheme by remember { mutableStateOf<MoodEffectTheme?>(null) }
    var transitionProgress by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(activeTheme) {
        if (activeTheme != currentTheme) {
            prevTheme = currentTheme
            currentTheme = activeTheme
            transitionProgress = if (prevTheme == null) 1f else 0f
        }
    }

    val activeAnim = visible && lifecycleStarted && (isPlaying || presence > 0.005f) && (currentTheme != null || prevTheme != null)
    val view = LocalView.current
    DisposableEffect(activeAnim && isPlaying) {
        if (activeAnim && isPlaying && Build.VERSION.SDK_INT >= 35) {
            val before = view.requestedFrameRate
            view.requestedFrameRate = 120f
            onDispose { view.requestedFrameRate = before }
        } else {
            onDispose { }
        }
    }

    LaunchedEffect(activeAnim, isPlaying, currentTheme) {
        if (!activeAnim) return@LaunchedEffect
        var lastNanos = -1L
        while (true) {
            var keepRunning = true
            withFrameNanos { nowNanos ->
                val dt = if (lastNanos < 0L) 0.016f else ((nowNanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNanos = nowNanos

                val wantOn = isPlaying && currentTheme != null && visible
                presence = if (wantOn) {
                    (presence + dt / 0.65f).coerceAtMost(1f)
                } else {
                    (presence - dt / 0.85f).coerceAtLeast(0f)
                }

                if (transitionProgress < 1f) {
                    transitionProgress = (transitionProgress + dt / 1.10f).coerceAtMost(1f)
                    if (transitionProgress >= 1f) prevTheme = null
                }

                if (presence <= 0.002f && !wantOn) {
                    keepRunning = false
                } else {
                    timeSec += dt
                    stepMoodParticles(particles, dt, currentTheme ?: prevTheme)
                    frameTick.longValue++
                }
            }
            if (!keepRunning) break
        }
    }

    if (presence <= 0.004f && !activeAnim) return

    val intensityMul = when (intensityLevel) {
        0 -> 0.58f
        2 -> 1.38f
        else -> 1.0f
    }

    Canvas(modifier.fillMaxSize()) {
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick.longValue
        val pEase = presence * presence * (3f - 2f * presence)
        val vis = (visibility().coerceIn(0f, 1f) * pEase * intensityMul).coerceIn(0f, 1.45f)
        if (vis <= 0.006f) return@Canvas

        val t = timeSec
        val pT = transitionProgress.coerceIn(0f, 1f)
        val oldT = prevTheme
        val newT = currentTheme
        if (oldT != null && pT < 0.99f) {
            drawMoodTheme(oldT, particles, shapePath, t, vis * (1f - pT))
        }
        if (newT != null) {
            drawMoodTheme(newT, particles, shapePath, t, vis * pT)
        }
    }
}

private fun stepMoodParticles(
    particles: Array<MoodParticle>,
    dt: Float,
    theme: MoodEffectTheme?,
) {
    val upward = when (theme) {
        MoodEffectTheme.LOVE, MoodEffectTheme.FIRE, MoodEffectTheme.FIREFLY, MoodEffectTheme.DREAM -> true
        else -> false
    }
    val fastFall = when (theme) {
        MoodEffectTheme.RAIN, MoodEffectTheme.STORM -> true
        else -> false
    }

    for (i in particles.indices) {
        val p = particles[i]
        when {
            fastFall -> {
                p.x += (-0.095f * p.depth) * dt
                p.y += (0.85f + 0.55f * p.depth) * dt
            }
            upward -> {
                val sway = sin(p.phase + p.y * 5.2f) * 0.028f * p.depth
                p.x += sway * dt
                val speedY = when (theme) {
                    MoodEffectTheme.FIRE -> 0.22f + 0.16f * p.depth
                    MoodEffectTheme.LOVE -> 0.075f + 0.06f * p.depth
                    MoodEffectTheme.FIREFLY -> 0.032f + 0.025f * p.depth
                    else -> 0.045f + 0.035f * p.depth
                }
                p.y -= speedY * dt
            }
            else -> {
                val drift = when (theme) {
                    MoodEffectTheme.CHERRY_BLOSSOM, MoodEffectTheme.AUTUMN -> 0.055f + sin(p.phase + p.y * 4.5f) * 0.045f
                    else -> sin(p.phase + p.y * 4.0f) * 0.022f
                }
                val fallRate = when (theme) {
                    MoodEffectTheme.SNOW, MoodEffectTheme.WINTER -> 0.068f + 0.055f * p.depth
                    MoodEffectTheme.CHERRY_BLOSSOM, MoodEffectTheme.AUTUMN -> 0.088f + 0.062f * p.depth
                    MoodEffectTheme.BREAKUP -> 0.16f + 0.12f * p.depth
                    else -> 0.052f + 0.038f * p.depth
                }
                p.x += drift * p.depth * dt
                p.y += fallRate * dt
            }
        }

        p.rotDeg = (p.rotDeg + p.rotSpeed * dt) % 360f

        if (upward && p.y < -0.08f) {
            p.y = 1.06f
            p.x = (p.x + 0.37f) % 1f
        } else if (!upward && p.y > 1.08f) {
            p.y = -0.06f
            p.x = ((i * 0.618034f) + p.y * 0.17f + 1.0f) % 1f
        }
        if (p.x < -0.08f) p.x += 1.12f
        else if (p.x > 1.08f) p.x -= 1.12f
    }
}

private fun DrawScope.drawMoodTheme(
    theme: MoodEffectTheme,
    particles: Array<MoodParticle>,
    path: Path,
    t: Float,
    vis: Float,
) {
    val w = size.width
    val h = size.height
    val cappedVis = vis.coerceIn(0f, 1.4f)

    when (theme) {
        MoodEffectTheme.RAIN -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFF1D3557).copy(alpha = (0.14f * cappedVis).coerceAtMost(0.22f)),
                    0.5f to Color.Transparent,
                    1.0f to Color(0xFF457B9D).copy(alpha = (0.12f * cappedVis).coerceAtMost(0.18f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 40) {
                val p = particles[i]
                val x1 = p.x * w
                val y1 = p.y * h
                val streak = (18f + 22f * p.depth).dp.toPx()
                val dx = -streak * 0.14f
                val alpha = (0.20f + 0.24f * p.depth) * cappedVis.coerceAtMost(1.1f)
                drawLine(
                    color = Color(0xFFBAE6FD).copy(alpha = alpha.coerceIn(0f, 0.48f)),
                    start = Offset(x1, y1),
                    end = Offset(x1 + dx, y1 + streak),
                    strokeWidth = (0.9f + 0.55f * p.depth).dp.toPx(),
                    cap = StrokeCap.Round,
                    blendMode = BlendMode.Screen,
                )
            }
            // 상단·하단 은은한 빗방울 파문 링
            for (r in 0 until 4) {
                val cycle = ((t * 0.55f + r * 0.25f) % 1f)
                val rx = w * (0.18f + ((r * 0.23f) % 0.65f))
                val ry = h * (0.72f + (r % 2) * 0.14f)
                val rad = (6f + cycle * 26f).dp.toPx()
                val ra = ((1f - cycle) * 0.22f * cappedVis).coerceIn(0f, 0.28f)
                drawCircle(
                    color = Color(0xFF93C5FD).copy(alpha = ra),
                    radius = rad,
                    center = Offset(rx, ry),
                    style = Stroke(width = 1.dp.toPx()),
                    blendMode = BlendMode.Screen,
                )
            }
        }

        MoodEffectTheme.SNOW, MoodEffectTheme.WINTER -> {
            val frostTint = if (theme == MoodEffectTheme.WINTER) Color(0xFFA5F3FC) else Color(0xFFE0F2FE)
            drawRect(
                Brush.verticalGradient(
                    0.0f to frostTint.copy(alpha = (0.12f * cappedVis).coerceAtMost(0.18f)),
                    0.5f to Color.Transparent,
                    1.0f to frostTint.copy(alpha = (0.10f * cappedVis).coerceAtMost(0.16f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 38) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val rad = (1.6f + p.size * 2.1f * p.depth).dp.toPx()
                val alpha = ((0.28f + 0.34f * p.depth) * cappedVis).coerceIn(0f, 0.68f)
                drawCircle(
                    color = frostTint.copy(alpha = alpha * 0.30f),
                    radius = rad * 2.2f,
                    center = Offset(cx, cy),
                    blendMode = BlendMode.Screen,
                )
                drawCircle(
                    color = Color.White.copy(alpha = alpha),
                    radius = rad,
                    center = Offset(cx, cy),
                    blendMode = BlendMode.Screen,
                )
            }
        }

        MoodEffectTheme.NIGHT_SKY -> {
            drawRect(
                Brush.radialGradient(
                    0.0f to Color(0xFF312E81).copy(alpha = (0.20f * cappedVis).coerceAtMost(0.28f)),
                    0.7f to Color(0xFF1E1B4B).copy(alpha = (0.12f * cappedVis).coerceAtMost(0.18f)),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.5f, h * 0.30f),
                    radius = h * 0.72f,
                ),
                blendMode = BlendMode.Screen,
            )
            // 반짝이는 별빛 + 가끔 떨어지는 유성 1줄기
            for (i in 0 until 36) {
                val seedX = (i * 0.618033f) % 1f
                val seedY = ((i * 0.381966f) % 0.72f) + 0.04f
                val twinkle = (0.35f + 0.65f * ((sin(t * (1.8f + (i % 4) * 0.6f) + i * 1.9f) + 1f) * 0.5f))
                val r = (0.9f + (i % 3) * 0.65f).dp.toPx()
                val a = (twinkle * 0.58f * cappedVis).coerceIn(0f, 0.66f)
                val starCol = if (i % 4 == 0) Color(0xFFC4B5FD) else Color(0xFFF8FAFC)
                drawCircle(starCol.copy(alpha = a * 0.32f), r * 2.6f, Offset(seedX * w, seedY * h), blendMode = BlendMode.Screen)
                drawCircle(starCol.copy(alpha = a), r, Offset(seedX * w, seedY * h), blendMode = BlendMode.Screen)
            }
            val meteorCycle = (t * 0.22f) % 1f
            if (meteorCycle < 0.32f) {
                val mt = meteorCycle / 0.32f
                val sx = w * (0.82f - mt * 0.55f)
                val sy = h * (0.08f + mt * 0.26f)
                val ma = (sin(mt * PI).toFloat() * 0.72f * cappedVis).coerceIn(0f, 0.75f)
                drawLine(
                    brush = Brush.linearGradient(
                        listOf(Color.Transparent, Color(0xFFE0E7FF).copy(alpha = ma)),
                        start = Offset(sx + 48.dp.toPx(), sy - 22.dp.toPx()),
                        end = Offset(sx, sy),
                    ),
                    start = Offset(sx + 48.dp.toPx(), sy - 22.dp.toPx()),
                    end = Offset(sx, sy),
                    strokeWidth = 1.8.dp.toPx(),
                    cap = StrokeCap.Round,
                    blendMode = BlendMode.Screen,
                )
            }
        }

        MoodEffectTheme.CHERRY_BLOSSOM -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFFF472B6).copy(alpha = (0.12f * cappedVis).coerceAtMost(0.18f)),
                    0.6f to Color.Transparent,
                    1.0f to Color(0xFFFBCFE8).copy(alpha = (0.10f * cappedVis).coerceAtMost(0.16f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 26) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val len = (4.8f + p.size * 3.8f).dp.toPx()
                val wid = len * 0.55f
                val a = ((0.38f + 0.32f * p.depth) * cappedVis).coerceIn(0f, 0.72f)
                val petalCol = if (i % 3 == 0) Color(0xFFFCE7F3) else Color(0xFFF9A8D4)
                rotate(p.rotDeg, pivot = Offset(cx, cy)) {
                    path.rewind()
                    path.moveTo(cx, cy - len * 0.5f)
                    path.cubicTo(cx + wid, cy - len * 0.2f, cx + wid * 0.8f, cy + len * 0.4f, cx, cy + len * 0.5f)
                    path.cubicTo(cx - wid * 0.8f, cy + len * 0.4f, cx - wid, cy - len * 0.2f, cx, cy - len * 0.5f)
                    path.close()
                    drawPath(path, petalCol.copy(alpha = a), blendMode = BlendMode.Screen)
                }
            }
        }

        MoodEffectTheme.OCEAN -> {
            val seaBlue = Color(0xFF0EA5E9)
            val aqua = Color(0xFF38BDF8)
            for (layer in 0..2) {
                val baseY = h * (0.76f + layer * 0.06f)
                val amp = (10f + layer * 5f).dp.toPx()
                val speed = (1.1f + layer * 0.4f)
                path.rewind()
                path.moveTo(0f, h)
                path.lineTo(0f, baseY)
                var x = 0f
                val step = (w / 18f).coerceAtLeast(12f)
                while (x <= w + step) {
                    val u = (x / w.coerceAtLeast(1f))
                    val y = baseY + sin(u * 2f * PI.toFloat() * (1.4f + layer * 0.3f) + t * speed + layer * 1.3f) * amp
                    path.lineTo(x, y)
                    x += step
                }
                path.lineTo(w, h)
                path.close()
                val wa = ((0.14f - layer * 0.03f) * cappedVis).coerceIn(0f, 0.22f)
                drawPath(
                    path = path,
                    brush = Brush.verticalGradient(
                        listOf(aqua.copy(alpha = wa), seaBlue.copy(alpha = wa * 0.35f)),
                        startY = baseY - amp,
                        endY = h,
                    ),
                    blendMode = BlendMode.Screen,
                )
            }
            for (i in 0 until 18) {
                val p = particles[i]
                val cx = p.x * w
                val cy = ((1f - p.y) * 0.55f + 0.42f) * h
                val r = (1.4f + p.size * 1.4f).dp.toPx()
                drawCircle(Color(0xFFBAE6FD).copy(alpha = (0.28f * cappedVis).coerceIn(0f, 0.42f)), r, Offset(cx, cy), style = Stroke(1.dp.toPx()), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.SPRING -> {
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color(0xFF86EFAC).copy(alpha = (0.16f * cappedVis).coerceAtMost(0.24f)),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.25f, h * 0.22f),
                    radius = w * 0.72f,
                ),
                radius = w * 0.72f,
                center = Offset(w * 0.25f, h * 0.22f),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 24) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val col = when (i % 3) {
                    0 -> Color(0xFFBBF7D0)
                    1 -> Color(0xFFFDE68A)
                    else -> Color(0xFFFBCFE8)
                }
                val r = (1.8f + p.size * 1.8f).dp.toPx()
                drawCircle(col.copy(alpha = (0.36f * p.depth * cappedVis).coerceIn(0f, 0.54f)), r, Offset(cx, cy), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.SUMMER -> {
            // 상단 우측 따뜻한 태양 광선 플레어 + 은은한 열기 입자
            val sunX = w * 0.84f
            val sunY = h * 0.14f
            val sunR = w * (0.68f + sin(t * 0.9f) * 0.04f)
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color(0xFFFDE047).copy(alpha = (0.24f * cappedVis).coerceAtMost(0.32f)),
                    0.45f to Color(0xFFFB923C).copy(alpha = (0.12f * cappedVis).coerceAtMost(0.18f)),
                    1.0f to Color.Transparent,
                    center = Offset(sunX, sunY),
                    radius = sunR,
                ),
                radius = sunR,
                center = Offset(sunX, sunY),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 16) {
                val p = particles[i]
                val r = (2.5f + p.size * 2.5f).dp.toPx()
                drawCircle(
                    Color(0xFFFEF08A).copy(alpha = (0.24f * p.depth * cappedVis).coerceIn(0f, 0.38f)),
                    r,
                    Offset(p.x * w, ((1f - p.y) * 0.85f + 0.08f) * h),
                    blendMode = BlendMode.Screen,
                )
            }
        }

        MoodEffectTheme.AUTUMN -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFFEA580C).copy(alpha = (0.12f * cappedVis).coerceAtMost(0.18f)),
                    0.6f to Color.Transparent,
                    1.0f to Color(0xFFD97706).copy(alpha = (0.11f * cappedVis).coerceAtMost(0.17f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 22) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val len = (6.0f + p.size * 4.2f).dp.toPx()
                val wid = len * 0.65f
                val col = when (i % 3) {
                    0 -> Color(0xFFFB923C)
                    1 -> Color(0xFFFBBF24)
                    else -> Color(0xFFEF4444)
                }
                val a = ((0.36f + 0.28f * p.depth) * cappedVis).coerceIn(0f, 0.65f)
                rotate(p.rotDeg, pivot = Offset(cx, cy)) {
                    path.rewind()
                    path.moveTo(cx, cy - len * 0.5f)
                    path.lineTo(cx + wid * 0.5f, cy)
                    path.lineTo(cx, cy + len * 0.5f)
                    path.lineTo(cx - wid * 0.5f, cy)
                    path.close()
                    drawPath(path, col.copy(alpha = a), blendMode = BlendMode.Screen)
                }
            }
        }

        MoodEffectTheme.BREAKUP -> {
            // 차분한 블루그레이 비네트 + 떨어지는 감성 물방울 빛
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFF3B82F6).copy(alpha = (0.11f * cappedVis).coerceAtMost(0.16f)),
                    0.5f to Color.Transparent,
                    1.0f to Color(0xFF1D4ED8).copy(alpha = (0.14f * cappedVis).coerceAtMost(0.20f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 22) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val r = (1.8f + p.size * 1.4f).dp.toPx()
                val a = ((0.26f + 0.28f * p.depth) * cappedVis).coerceIn(0f, 0.54f)
                drawLine(
                    color = Color(0xFF93C5FD).copy(alpha = a * 0.6f),
                    start = Offset(cx, cy - r * 3.5f),
                    end = Offset(cx, cy),
                    strokeWidth = r * 0.7f,
                    cap = StrokeCap.Round,
                    blendMode = BlendMode.Screen,
                )
                drawCircle(Color(0xFFDBEAFE).copy(alpha = a), r, Offset(cx, cy), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.LOVE -> {
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color(0xFFF43F5E).copy(alpha = (0.16f * cappedVis).coerceAtMost(0.24f)),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.5f, h * 0.40f),
                    radius = w * 0.78f,
                ),
                radius = w * 0.78f,
                center = Offset(w * 0.5f, h * 0.40f),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 20) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val sz = (4.2f + p.size * 3.2f).dp.toPx()
                val a = ((0.30f + 0.28f * p.depth) * cappedVis).coerceIn(0f, 0.58f)
                val col = if (i % 2 == 0) Color(0xFFFB7185) else Color(0xFFF9A8D4)
                path.rewind()
                path.moveTo(cx, cy + sz * 0.35f)
                path.cubicTo(cx - sz * 0.9f, cy - sz * 0.2f, cx - sz * 0.45f, cy - sz * 0.9f, cx, cy - sz * 0.32f)
                path.cubicTo(cx + sz * 0.45f, cy - sz * 0.9f, cx + sz * 0.9f, cy - sz * 0.2f, cx, cy + sz * 0.35f)
                path.close()
                drawPath(path, col.copy(alpha = a), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.FIRE -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.55f to Color(0xFFEA580C).copy(alpha = (0.12f * cappedVis).coerceAtMost(0.18f)),
                    1.0f to Color(0xFFDC2626).copy(alpha = (0.24f * cappedVis).coerceAtMost(0.32f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 34) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val flicker = (0.55f + 0.45f * sin(t * 7f + p.phase))
                val r = (1.4f + p.size * 1.9f).dp.toPx()
                val col = when (i % 3) {
                    0 -> Color(0xFFFDE047)
                    1 -> Color(0xFFFB923C)
                    else -> Color(0xFFEF4444)
                }
                val a = (flicker * 0.64f * cappedVis).coerceIn(0f, 0.72f)
                drawCircle(col.copy(alpha = a * 0.32f), r * 2.5f, Offset(cx, cy), blendMode = BlendMode.Screen)
                drawCircle(col.copy(alpha = a), r, Offset(cx, cy), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.SUNSET -> {
            drawRect(
                Brush.verticalGradient(
                    0.00f to Color(0xFF7C3AED).copy(alpha = (0.14f * cappedVis).coerceAtMost(0.20f)),
                    0.42f to Color(0xFFEC4899).copy(alpha = (0.14f * cappedVis).coerceAtMost(0.20f)),
                    0.82f to Color(0xFFF97316).copy(alpha = (0.18f * cappedVis).coerceAtMost(0.26f)),
                    1.00f to Color(0xFFFACC15).copy(alpha = (0.14f * cappedVis).coerceAtMost(0.20f)),
                ),
                blendMode = BlendMode.Screen,
            )
        }

        MoodEffectTheme.FIREFLY -> {
            for (i in 0 until 26) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val pulse = ((sin(t * (2.1f + (i % 4) * 0.5f) + p.phase) + 1f) * 0.5f)
                val r = (2.0f + p.size * 2.2f).dp.toPx()
                val col = if (i % 3 == 0) Color(0xFFBEF264) else Color(0xFFFDE047)
                val a = (pulse * 0.68f * cappedVis).coerceIn(0f, 0.72f)
                drawCircle(col.copy(alpha = a * 0.28f), r * 3.2f, Offset(cx, cy), blendMode = BlendMode.Screen)
                drawCircle(col.copy(alpha = a), r, Offset(cx, cy), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.NEON_CITY -> {
            // 좌(시안) · 우(마젠타) 네온 광선 + 천천히 지나가는 도시 보케
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color(0xFF06B6D4).copy(alpha = (0.20f * cappedVis).coerceAtMost(0.26f)),
                    1.0f to Color.Transparent,
                    center = Offset(0f, h * 0.35f),
                    radius = w * 0.68f,
                ),
                radius = w * 0.68f,
                center = Offset(0f, h * 0.35f),
                blendMode = BlendMode.Screen,
            )
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color(0xFFEC4899).copy(alpha = (0.20f * cappedVis).coerceAtMost(0.26f)),
                    1.0f to Color.Transparent,
                    center = Offset(w, h * 0.65f),
                    radius = w * 0.68f,
                ),
                radius = w * 0.68f,
                center = Offset(w, h * 0.65f),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 14) {
                val bx = ((i * 0.618f + t * 0.015f) % 1f) * w
                val by = (0.58f + ((i * 0.382f) % 0.36f)) * h
                val r = (8f + (i % 4) * 5f).dp.toPx()
                val col = if (i % 2 == 0) Color(0xFF22D3EE) else Color(0xFFF472B6)
                drawCircle(col.copy(alpha = (0.14f * cappedVis).coerceIn(0f, 0.22f)), r, Offset(bx, by), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.DREAM -> {
            for (i in 0 until 8) {
                val cx = (((i * 0.618f) + t * 0.018f) % 1.2f - 0.1f) * w
                val cy = (0.14f + (i % 5) * 0.16f) * h
                val r = (48f + (i % 3) * 24f).dp.toPx()
                val col = if (i % 2 == 0) Color(0xFFC4B5FD) else Color(0xFFBAE6FD)
                val a = (0.16f * cappedVis).coerceIn(0f, 0.24f)
                drawCircle(
                    Brush.radialGradient(listOf(col.copy(alpha = a), Color.Transparent), Offset(cx, cy), r),
                    radius = r,
                    center = Offset(cx, cy),
                    blendMode = BlendMode.Screen,
                )
            }
            for (i in 0 until 16) {
                val p = particles[i]
                drawCircle(
                    Color(0xFFE0E7FF).copy(alpha = (0.34f * p.depth * cappedVis).coerceIn(0f, 0.45f)),
                    (1.5f + p.size).dp.toPx(),
                    Offset(p.x * w, p.y * h),
                    blendMode = BlendMode.Screen,
                )
            }
        }

        MoodEffectTheme.FIREWORKS -> {
            for (b in 0 until 3) {
                val cycle = (t * 0.58f + b * 0.333f) % 1f
                val cx = w * (0.20f + ((b * 0.31f + kotlin.math.floor((t * 0.58f + b * 0.333f).toDouble()).toFloat() * 0.23f) % 0.60f))
                val cy = h * (0.16f + (b % 2) * 0.16f)
                val radius = (10f + cycle * 64f).dp.toPx()
                val fade = (1f - cycle).let { it * it }
                val col = when (b) {
                    0 -> Color(0xFFFDE047)
                    1 -> Color(0xFFFB7185)
                    else -> Color(0xFF38BDF8)
                }
                val a = (fade * 0.72f * cappedVis).coerceIn(0f, 0.75f)
                if (a > 0.02f) {
                    for (ray in 0 until 12) {
                        val ang = ray * (2f * PI.toFloat() / 12f)
                        val ex = cx + cos(ang) * radius
                        val ey = cy + sin(ang) * radius
                        val sx = cx + cos(ang) * (radius * 0.62f)
                        val sy = cy + sin(ang) * (radius * 0.62f)
                        drawLine(col.copy(alpha = a), Offset(sx, sy), Offset(ex, ey), 1.8.dp.toPx(), cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                    }
                }
            }
        }

        MoodEffectTheme.STORM -> {
            // 강풍 빗줄기 + 주기적인 부드러운 번개 섬광(눈부심 방지 저알파 캡)
            for (i in 0 until 40) {
                val p = particles[i]
                val x1 = p.x * w
                val y1 = p.y * h
                val streak = (22f + 26f * p.depth).dp.toPx()
                val dx = -streak * 0.26f
                val alpha = ((0.22f + 0.26f * p.depth) * cappedVis).coerceIn(0f, 0.50f)
                drawLine(
                    color = Color(0xFFCBD5E1).copy(alpha = alpha),
                    start = Offset(x1, y1),
                    end = Offset(x1 + dx, y1 + streak),
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Round,
                    blendMode = BlendMode.Screen,
                )
            }
            val flashPhase = (t * 0.28f) % 1f
            if (flashPhase < 0.08f) {
                val pulse = exp((-flashPhase * 34.0)).toFloat()
                val fa = (pulse * 0.20f * cappedVis).coerceIn(0f, 0.24f)
                drawRect(Color(0xFFE0F2FE).copy(alpha = fa), blendMode = BlendMode.Screen)
                path.rewind()
                val bx = w * 0.72f
                path.moveTo(bx, 0f)
                path.lineTo(bx - 18.dp.toPx(), h * 0.14f)
                path.lineTo(bx + 8.dp.toPx(), h * 0.20f)
                path.lineTo(bx - 14.dp.toPx(), h * 0.36f)
                drawPath(
                    path,
                    Color(0xFFBAE6FD).copy(alpha = (pulse * 0.62f * cappedVis).coerceIn(0f, 0.68f)),
                    style = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    blendMode = BlendMode.Screen,
                )
            }
        }
    }
}
