package com.prism.music.custom

import android.content.Context
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class LyricSectionAnalysis(
    val sectionTitle: String,
    val lyricExcerpt: String,
    val interpretation: String,
)

data class SongAnalysisResult(
    val oneLineSummary: String,
    val moodKeywords: List<String>,
    val backgroundAndTheme: String,
    val sections: List<LyricSectionAnalysis>,
    val notableExpressions: List<String>,
    val rawFallback: String? = null,
    val modelLabel: String = "",
    val analyzedAt: Long = 0L,
) {
    fun toShareableText(songTitle: String, artist: String): String = buildString {
        appendLine("🎵 $songTitle" + if (artist.isNotBlank()) " - $artist" else "")
        appendLine()
        if (!rawFallback.isNullOrBlank()) {
            appendLine(rawFallback.trim())
            return@buildString
        }
        if (oneLineSummary.isNotBlank()) {
            appendLine("■ 한 줄 요약")
            appendLine(oneLineSummary)
            appendLine()
        }
        if (moodKeywords.isNotEmpty()) {
            appendLine(moodKeywords.joinToString(" ") { if (it.startsWith("#")) it else "#$it" })
            appendLine()
        }
        if (backgroundAndTheme.isNotBlank()) {
            appendLine("■ 노래 배경 및 전반적 해석")
            appendLine(backgroundAndTheme)
            appendLine()
        }
        if (sections.isNotEmpty()) {
            appendLine("■ 구간별 전체 가사 해석")
            sections.forEach { sec ->
                appendLine()
                appendLine("[${sec.sectionTitle}]")
                if (sec.lyricExcerpt.isNotBlank()) {
                    appendLine("\"${sec.lyricExcerpt}\"")
                }
                appendLine(sec.interpretation)
            }
            appendLine()
        }
        if (notableExpressions.isNotEmpty()) {
            appendLine("■ 인상적인 구절 · 표현 노트")
            notableExpressions.forEach { note ->
                appendLine("• $note")
            }
        }
    }.trim()
}

/**
 * 연결된 AI(Gemini / OpenAI 호환)를 활용해 전체 가사와 노래의 의미·배경·구간별 해석을 생성하고
 * 로컬 캐시(files/ai_song_analysis_cache)에 영속화합니다.
 */
object AiSongAnalyzer {
    const val CACHE_DIR_NAME = "ai_song_analysis_cache"
    private const val CACHE_VERSION = "v1"

    private val memCache = object : LinkedHashMap<String, SongAnalysisResult>(20, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SongAnalysisResult>?) = size > 24
    }
    private val inFlightLocks = ConcurrentHashMap<String, Mutex>()

    fun clearMemoryCache() {
        synchronized(memCache) { memCache.clear() }
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun cacheDir(context: Context): File {
        return File(context.filesDir, CACHE_DIR_NAME).apply { mkdirs() }
    }

    private fun cleanLyricLines(lines: List<LyricLine>): List<String> {
        return lines.mapNotNull { line ->
            if (line.isGap) return@mapNotNull null
            val t = line.text.trim()
            if (t.isBlank() || (t.startsWith("[") && t.endsWith("]"))) null else t
        }
    }

    private fun cacheKey(songId: String, cleanedLines: List<String>, config: AiConfig): String {
        val lyricsHash = md5(cleanedLines.joinToString("\n"))
        val modelHash = md5("${CACHE_VERSION}_${config.provider.name}_${config.model}_${config.endpoint}")
        return "${CACHE_VERSION}_${md5(songId)}_${lyricsHash.take(12)}_${modelHash.take(12)}"
    }

    private fun getCacheFile(context: Context, key: String): File {
        return File(cacheDir(context), "$key.json")
    }

    private fun loadFromCache(context: Context, key: String): SongAnalysisResult? {
        synchronized(memCache) {
            memCache[key]?.let { return it }
        }
        val file = getCacheFile(context, key)
        if (!file.exists()) return null

        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val keywords = mutableListOf<String>()
            json.optJSONArray("moodKeywords")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i, "").trim().takeIf { it.isNotBlank() }?.let { keywords.add(it) }
                }
            }
            val sections = mutableListOf<LyricSectionAnalysis>()
            json.optJSONArray("sections")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("sectionTitle", "").trim()
                    val excerpt = obj.optString("lyricExcerpt", "").trim()
                    val interp = obj.optString("interpretation", "").trim()
                    if (interp.isNotBlank()) {
                        sections.add(
                            LyricSectionAnalysis(
                                sectionTitle = title.ifBlank { "구간 ${i + 1}" },
                                lyricExcerpt = excerpt,
                                interpretation = interp
                            )
                        )
                    }
                }
            }
            val notes = mutableListOf<String>()
            json.optJSONArray("notableExpressions")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i, "").trim().takeIf { it.isNotBlank() }?.let { notes.add(it) }
                }
            }
            val res = SongAnalysisResult(
                oneLineSummary = json.optString("oneLineSummary", "").trim(),
                moodKeywords = keywords,
                backgroundAndTheme = json.optString("backgroundAndTheme", "").trim(),
                sections = sections,
                notableExpressions = notes,
                rawFallback = json.optString("rawFallback", "").takeIf { it.isNotBlank() },
                modelLabel = json.optString("modelLabel", ""),
                analyzedAt = json.optLong("analyzedAt", 0L),
            )
            if (res.oneLineSummary.isBlank() && res.backgroundAndTheme.isBlank() && res.sections.isEmpty() && res.rawFallback.isNullOrBlank()) {
                return@runCatching null
            }
            synchronized(memCache) { memCache[key] = res }
            res
        }.getOrNull()
    }

    private fun saveToCache(context: Context, key: String, result: SongAnalysisResult) {
        synchronized(memCache) { memCache[key] = result }
        runCatching {
            val json = JSONObject().apply {
                put("oneLineSummary", result.oneLineSummary)
                put("moodKeywords", JSONArray(result.moodKeywords))
                put("backgroundAndTheme", result.backgroundAndTheme)
                put("sections", JSONArray().apply {
                    result.sections.forEach { sec ->
                        put(JSONObject().apply {
                            put("sectionTitle", sec.sectionTitle)
                            put("lyricExcerpt", sec.lyricExcerpt)
                            put("interpretation", sec.interpretation)
                        })
                    }
                })
                put("notableExpressions", JSONArray(result.notableExpressions))
                put("rawFallback", result.rawFallback ?: "")
                put("modelLabel", result.modelLabel)
                put("analyzedAt", result.analyzedAt)
            }
            getCacheFile(context, key).writeText(json.toString(), Charsets.UTF_8)
        }
    }

    fun getCached(context: Context, songId: String, lyricsLines: List<LyricLine>): SongAnalysisResult? {
        val cleaned = cleanLyricLines(lyricsLines)
        if (cleaned.isEmpty()) return null
        val config = AiTranslationConfigStore.getConfig(context)
        val key = cacheKey(songId, cleaned, config)
        return loadFromCache(context, key)
    }

    suspend fun analyze(
        context: Context,
        http: OkHttpClient,
        song: Song,
        lyricsLines: List<LyricLine>,
        forceRefresh: Boolean = false,
    ): Result<SongAnalysisResult> = withContext(Dispatchers.IO) {
        val config = AiTranslationConfigStore.getConfig(context)
        if (config.apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("AI API 키가 설정되지 않았습니다.\n설정 → 가사 및 노래 → 번역 엔진(AI 번역)에서 API 키를 입력해 주세요.")
            )
        }

        val cleaned = cleanLyricLines(lyricsLines)
        if (cleaned.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("해석할 가사가 없습니다."))
        }

        val key = cacheKey(song.id, cleaned, config)
        if (!forceRefresh) {
            loadFromCache(context, key)?.let { return@withContext Result.success(it) }
        }

        val mutex = inFlightLocks.computeIfAbsent(key) { Mutex() }
        mutex.withLock {
            if (!forceRefresh) {
                loadFromCache(context, key)?.let { return@withLock Result.success(it) }
            }

            val lyricsBody = buildString {
                var chars = 0
                cleaned.take(150).forEachIndexed { idx, line ->
                    if (chars > 6500) return@forEachIndexed
                    appendLine("${idx + 1}. $line")
                    chars += line.length + 5
                }
            }

            val userPrompt = buildString {
                appendLine("곡 제목: ${song.title}")
                if (song.artistText.isNotBlank()) appendLine("아티스트: ${song.artistText}")
                song.album?.title?.takeIf { it.isNotBlank() }?.let { appendLine("앨범: $it") }
                appendLine()
                appendLine("[전체 가사]")
                append(lyricsBody)
            }

            val systemPrompt = """당신은 음악 평론가이자 다국어 가사 해석 전문가입니다.
주어진 노래 정보와 전체 가사를 깊이 분석하여 한국어로 이해하기 쉽고 풍부하게 해석해 주세요.

반드시 아래 JSON 객체 형식만 반환하세요 (코드블록 없이 순수 JSON):
{
  "oneLineSummary": "이 노래의 핵심 메시지와 감정선을 1~2문장으로 압축한 요약",
  "moodKeywords": ["키워드1", "키워드2", "키워드3", "키워드4"],
  "backgroundAndTheme": "노래가 전하는 전체 스토리, 화자의 시점과 감정 흐름, 상징과 배경 의미를 4~6문장으로 깊이 있게 설명",
  "sections": [
    {
      "sectionTitle": "1절 / 도입부 (또는 후렴, 2절, 브릿지, 아웃트로 등 흐름에 맞게 4~7개 구간으로 구분)",
      "lyricExcerpt": "이 구간을 대표하는 핵심 원문 가사 1~3줄",
      "interpretation": "이 구간 가사의 의미, 은유/비유, 감정 변화를 한국어로 알기 쉽게 상세 해석 (3~5문장)"
    }
  ],
  "notableExpressions": [
    "원문 구절이나 관용구/중의적 표현 — 뜻과 뉘앙스 해설 (3~5개)"
  ]
}

규칙:
- 모든 설명은 자연스럽고 품격 있는 한국어로 작성하세요.
- 외국어 가사(영어, 일본어 등)의 경우 직역뿐 아니라 숨은 뉘앙스와 문화적 맥락까지 짚어 주세요.
- 전체 가사의 처음부터 끝까지 빠짐없이 흐름대로 구간을 나눠 해석하세요.
- 확인되지 않은 가짜 비화나 거짓 사실은 지어내지 말고, 가사와 잘 알려진 맥락을 중심으로 해석하세요.
- 마크다운 기호(**, ## 등)는 사용하지 마세요."""

            try {
                val tokenLimit = if (config.provider == AiProvider.GEMINI) 8192 else 3500
                val raw = AiLyricsTranslator.generateText(
                    http = http,
                    config = config,
                    systemPrompt = systemPrompt,
                    userContent = userPrompt,
                    temperature = 0.4,
                    maxTokens = tokenLimit,
                    jsonOutput = true
                )
                val modelName = config.model.trim().ifBlank {
                    if (config.provider == AiProvider.GEMINI) AiConfig.DEFAULT_GEMINI_MODEL else AiConfig.DEFAULT_OPENAI_MODEL
                }
                val parsed = parseAnalysis(
                    raw = raw,
                    modelLabel = "${config.provider.label} · $modelName"
                )
                saveToCache(context, key, parsed)
                Result.success(parsed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private fun parseAnalysis(raw: String, modelLabel: String): SongAnalysisResult {
        val now = System.currentTimeMillis()
        var text = raw.trim()
        if (text.startsWith("```json")) text = text.removePrefix("```json").trim()
        else if (text.startsWith("```")) text = text.removePrefix("```").trim()
        if (text.endsWith("```")) text = text.removeSuffix("```").trim()

        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        val jsonStr = if (start != -1 && end > start) text.substring(start, end + 1) else text

        val obj = runCatching { JSONObject(jsonStr) }.getOrNull()
        if (obj != null) {
            val oneLine = obj.optString("oneLineSummary", "").trim()
            val bg = obj.optString("backgroundAndTheme", "").trim()
            val keywords = mutableListOf<String>()
            obj.optJSONArray("moodKeywords")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i, "").trim().removePrefix("#").takeIf { it.isNotBlank() }?.let { keywords.add(it) }
                }
            }
            val sections = mutableListOf<LyricSectionAnalysis>()
            obj.optJSONArray("sections")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val title = item.optString("sectionTitle", "").trim().ifBlank { "구간 ${i + 1}" }
                    val excerpt = item.optString("lyricExcerpt", "").trim()
                    val interp = item.optString("interpretation", "").trim()
                    if (interp.isNotBlank()) {
                        sections.add(LyricSectionAnalysis(title, excerpt, interp))
                    }
                }
            }
            val notes = mutableListOf<String>()
            obj.optJSONArray("notableExpressions")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i, "").trim().takeIf { it.isNotBlank() }?.let { notes.add(it) }
                }
            }

            if (oneLine.isNotBlank() || bg.isNotBlank() || sections.isNotEmpty()) {
                return SongAnalysisResult(
                    oneLineSummary = oneLine,
                    moodKeywords = keywords,
                    backgroundAndTheme = bg,
                    sections = sections,
                    notableExpressions = notes,
                    rawFallback = null,
                    modelLabel = modelLabel,
                    analyzedAt = now,
                )
            }
        }

        // JSON 형식을 지키지 않은 커스텀 모델의 경우 원문 전체를 깔끔하게 표시
        return SongAnalysisResult(
            oneLineSummary = "",
            moodKeywords = emptyList(),
            backgroundAndTheme = "",
            sections = emptyList(),
            notableExpressions = emptyList(),
            rawFallback = text.ifBlank { "AI 해석 응답이 비어 있습니다." },
            modelLabel = modelLabel,
            analyzedAt = now,
        )
    }
}
