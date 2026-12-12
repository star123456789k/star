package com.prism.music.custom

import android.content.Context
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class NarrativeFrame(
    val speaker: String = "",
    val listener: String = "",
    val setting: String = "",
    val titleMeaning: String = "",
) {
    fun isNotEmpty(): Boolean =
        speaker.isNotBlank() || listener.isNotBlank() || setting.isNotBlank() || titleMeaning.isNotBlank()
}

data class EmotionArcPoint(
    val stage: String,
    val emotion: String,
    val intensity: Int, // 1..5
)

data class ExpressionNoteCard(
    val expression: String,
    val reading: String = "",
    val literalMeaning: String = "",
    val nuance: String = "",
    val readingNative: String = "",
    val readingKo: String = "",
) {
    /** UI 표시용 통합 발음 문자열 (신규 readingKo/readingNative 우선, 기존 v2 캐시 reading 하위 호환) */
    fun displayReading(): String {
        val ko = readingKo.trim()
        val native = readingNative.trim()
        return when {
            ko.isNotBlank() && native.isNotBlank() && !ko.equals(native, ignoreCase = true) -> "$ko ($native)"
            ko.isNotBlank() -> ko
            native.isNotBlank() -> native
            else -> reading.trim()
        }
    }
}

data class LyricSectionAnalysis(
    val sectionTitle: String,
    val lyricExcerpt: String,
    val translatedExcerpt: String = "",
    val emotionTag: String = "",
    val interpretation: String,
    val startTimeSec: Int? = null,
    val endTimeSec: Int? = null,
    val phase: String = "",
    val intensity: Int = 0, // 1..5 (0 = legacy v2 cache without per-section intensity)
)

data class SongAnalysisResult(
    val oneLineSummary: String,
    val moodKeywords: List<String>,
    val narrativeFrame: NarrativeFrame? = null,
    val emotionArc: List<EmotionArcPoint> = emptyList(),
    val backgroundAndTheme: String,
    val sections: List<LyricSectionAnalysis>,
    val expressionCards: List<ExpressionNoteCard> = emptyList(),
    val notableExpressions: List<String> = emptyList(),
    val musicalHighlights: List<String> = emptyList(),
    val rawFallback: String? = null,
    val modelLabel: String = "",
    val analyzedAt: Long = 0L,
) {
    /**
     * Single Source of Truth 감정선 포인트 목록.
     * 신규 통합 스키마(sections에 intensity 1..5 포함)에서는 sections와 1:1로 일치하는 곡선을 생성하고,
     * 기존 v2 캐시에서는 저장된 emotionArc로 매끄럽게 폴백합니다.
     */
    fun resolvedEmotionArc(): List<EmotionArcPoint> {
        val hasUnifiedSections = sections.size >= 2 && sections.any { it.intensity in 1..5 }
        if (hasUnifiedSections) {
            return sections.mapIndexed { idx, sec ->
                val fallbackIntensity = emotionArc.getOrNull(idx)?.intensity ?: 3
                val label = sec.phase.trim().ifBlank { sec.sectionTitle.trim() }.ifBlank { "구간 ${idx + 1}" }
                EmotionArcPoint(
                    stage = label,
                    emotion = sec.emotionTag.trim(),
                    intensity = (if (sec.intensity in 1..5) sec.intensity else fallbackIntensity).coerceIn(1, 5),
                )
            }
        }
        return emotionArc
    }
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
        narrativeFrame?.takeIf { it.isNotEmpty() }?.let { nf ->
            appendLine("■ 화자 · 시점 · 제목의 의미")
            if (nf.speaker.isNotBlank()) appendLine("• 화자: ${nf.speaker}")
            if (nf.listener.isNotBlank()) appendLine("• 대상: ${nf.listener}")
            if (nf.setting.isNotBlank()) appendLine("• 배경: ${nf.setting}")
            if (nf.titleMeaning.isNotBlank()) appendLine("• 제목의 의미: ${nf.titleMeaning}")
            appendLine()
        }
        if (emotionArc.isNotEmpty()) {
            appendLine("■ 감정선 흐름")
            appendLine(emotionArc.joinToString(" → ") { "${it.stage}(${it.emotion})" })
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
                val tag = if (sec.emotionTag.isNotBlank()) " · ${sec.emotionTag}" else ""
                appendLine("[${sec.sectionTitle}$tag]")
                if (sec.lyricExcerpt.isNotBlank()) appendLine("\"${sec.lyricExcerpt}\"")
                if (sec.translatedExcerpt.isNotBlank()) appendLine("→ ${sec.translatedExcerpt}")
                appendLine(sec.interpretation)
            }
            appendLine()
        }
        if (expressionCards.isNotEmpty()) {
            appendLine("■ 핵심 표현 · 은유 · 어감 노트")
            expressionCards.forEach { card ->
                val displayRead = card.displayReading()
                val readPart = if (displayRead.isNotBlank()) " ($displayRead)" else ""
                val litPart = if (card.literalMeaning.isNotBlank()) " [직역: ${card.literalMeaning}]" else ""
                appendLine("• ${card.expression}$readPart$litPart")
                if (card.nuance.isNotBlank()) appendLine("  ${card.nuance}")
            }
            appendLine()
        } else if (notableExpressions.isNotEmpty()) {
            appendLine("■ 인상적인 구절 · 표현 노트")
            notableExpressions.forEach { note -> appendLine("• $note") }
            appendLine()
        }
        if (musicalHighlights.isNotEmpty()) {
            appendLine("■ 음악적 · 사운드 감상 포인트")
            musicalHighlights.forEach { h -> appendLine("• $h") }
        }
    }.trim()
}

/**
 * 연결된 AI(Gemini / OpenAI 호환)를 활용해 전체 가사·화자 시점·감정 곡선·구간별 해석·
 * 원문 핵심 표현(후리가나/은유)·음악적 감상 포인트를 심층 분석하고 로컬 캐시에 영속화합니다.
 */
object AiSongAnalyzer {
    const val CACHE_DIR_NAME = "ai_song_analysis_cache"
    private const val CACHE_VERSION = "v2"

    private val memCache = object : LinkedHashMap<String, SongAnalysisResult>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SongAnalysisResult>?) = size > 32
    }
    private val inFlightLocks = ConcurrentHashMap<String, Mutex>()

    private val _cacheVersion = MutableStateFlow(0)
    /** AI 심층 해석 캐시가 새로 저장될 때마다 증가해 플레이어 감정선 트래커가 추가 API 호출 없이 즉시 반영하도록 알림 */
    val cacheVersion: StateFlow<Int> = _cacheVersion

    fun clearMemoryCache() {
        synchronized(memCache) { memCache.clear() }
        _cacheVersion.value++
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun cacheDir(context: Context): File = File(context.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    private fun cleanLyricLines(lines: List<LyricLine>): List<String> = lines.mapNotNull { line ->
        if (line.isGap) return@mapNotNull null
        val t = line.text.trim()
        if (t.isBlank() || (t.startsWith("[") && t.endsWith("]"))) null else t
    }

    /**
     * 타임스탬프가 있는 싱크 가사면 각 줄 앞에 `[mm:ss]`를 붙여 AI가 구간 시작/종료 시점을 정확히 짚도록 돕습니다.
     */
    internal fun formatLyricsLinesWithOptionalTimestamps(lines: List<LyricLine>): List<String> {
        val valid = lines.mapNotNull { line ->
            if (line.isGap) return@mapNotNull null
            val t = line.text.trim()
            if (t.isBlank() || (t.startsWith("[") && t.endsWith("]"))) null else line to t
        }
        val timed = valid.filter { it.first.timeMs >= 0L }
        val hasSynced = timed.size >= 2 &&
            timed.maxOf { it.first.timeMs } > timed.minOf { it.first.timeMs }
        if (!hasSynced) return valid.map { it.second }
        return valid.map { (line, text) ->
            if (line.timeMs >= 0L) {
                "[${LyricSectionTimelineMatcher.formatAnalysisTime(line.timeMs)}] $text"
            } else {
                text
            }
        }
    }

    /**
     * 싱크 가사 타임라인에서 긴 간주·휴식 구간([minGapMs] 이상)을 탐지합니다.
     * AI가 간주 앞에서 곡이 끝난 것으로 오해하고 감정선/구간 해석을 중단하지 않도록 힌트로 제공합니다.
     */
    internal fun detectInstrumentalBreaks(
        lines: List<LyricLine>,
        minGapMs: Long = 12_000L,
    ): List<Pair<Long, Long>> {
        val timed = lines
            .filter { !it.isGap && it.text.isNotBlank() && it.timeMs >= 0L }
            .sortedBy { it.timeMs }
        if (timed.size < 2) return emptyList()
        val breaks = mutableListOf<Pair<Long, Long>>()
        for (i in 0 until timed.lastIndex) {
            val cur = timed[i]
            val next = timed[i + 1]
            val curEnd = if (cur.endMs > cur.timeMs) cur.endMs else cur.timeMs
            if (next.timeMs - curEnd >= minGapMs) {
                breaks.add(curEnd to next.timeMs)
            }
        }
        return breaks
    }

    /**
     * Builds the lyrics text for song analysis while guaranteeing that Intro, Mid/Chorus,
     * Bridge, and Outro are all represented even on very long tracks (>150 lines or >6500 chars),
     * instead of blindly truncating the second half of the song.
     */
    internal fun buildBalancedLyricsPrompt(
        cleaned: List<String>,
        maxLines: Int = 150,
        maxChars: Int = 6500,
    ): String {
        if (cleaned.isEmpty()) return ""
        val estimatedTotal = cleaned.sumOf { it.length + 6 }
        if (cleaned.size <= maxLines && estimatedTotal <= maxChars) {
            return buildString(estimatedTotal + 32) {
                cleaned.forEachIndexed { idx, line ->
                    appendLine("${idx + 1}. $line")
                }
            }
        }

        val targetLines = maxLines.coerceAtMost(cleaned.size)
        val headCount = (targetLines * 0.45).toInt().coerceAtLeast(10)
        val tailCount = (targetLines * 0.25).toInt().coerceAtLeast(8)
        val midCount = (targetLines - headCount - tailCount).coerceAtLeast(6)

        val headRange = 0 until headCount.coerceAtMost(cleaned.size)
        val tailStart = (cleaned.size - tailCount).coerceAtLeast(headRange.last + 1)
        val tailRange = tailStart until cleaned.size
        val midSpan = (tailStart - (headRange.last + 1)).coerceAtLeast(0)
        val midStart = headRange.last + 1 + ((midSpan - midCount).coerceAtLeast(0) / 2)
        val midEnd = (midStart + midCount).coerceAtMost(tailStart)
        val midRange = midStart until midEnd

        val headCharBudget = (maxChars * 0.45).toInt()
        val midCharBudget = (maxChars * 0.30).toInt()
        val tailCharBudget = (maxChars * 0.25).toInt()

        fun appendRange(sb: StringBuilder, range: IntRange, charBudget: Int): Int {
            var used = 0
            var lastIncluded = range.first - 1
            for (idx in range) {
                val entry = "${idx + 1}. ${cleaned[idx]}\n"
                if (used + entry.length > charBudget && used > 0) break
                sb.append(entry)
                used += entry.length
                lastIncluded = idx
            }
            return lastIncluded
        }

        fun appendTailRange(sb: StringBuilder, range: IntRange, charBudget: Int): Int {
            val picked = ArrayList<Int>(range.count())
            var used = 0
            for (idx in range.last downTo range.first) {
                val entryLen = "${idx + 1}. ${cleaned[idx]}\n".length
                if (used + entryLen > charBudget && picked.isNotEmpty()) break
                picked.add(idx)
                used += entryLen
            }
            picked.reverse()
            for (idx in picked) {
                sb.append("${idx + 1}. ${cleaned[idx]}\n")
            }
            return picked.firstOrNull() ?: range.first
        }

        return buildString(maxChars + 128) {
            val headLast = appendRange(this, headRange, headCharBudget)
            val tailBuf = StringBuilder(tailCharBudget + 64)
            val tailFirst = if (tailRange.first <= tailRange.last) {
                appendTailRange(tailBuf, tailRange, tailCharBudget)
            } else {
                cleaned.size
            }
            if (midRange.first <= midRange.last) {
                val skipped1 = (midRange.first - 1 - headLast).coerceAtLeast(0)
                if (skipped1 > 0) appendLine("... (중략: ${skipped1}줄) ...")
                val midLast = appendRange(this, midRange, midCharBudget)
                val skipped2 = (tailFirst - 1 - midLast).coerceAtLeast(0)
                if (skipped2 > 0) appendLine("... (중략: ${skipped2}줄) ...")
            } else {
                val skipped = (tailFirst - 1 - headLast).coerceAtLeast(0)
                if (skipped > 0) appendLine("... (중략: ${skipped}줄) ...")
            }
            append(tailBuf)
        }
    }

    private fun cacheKey(
        songId: String,
        cleanedLines: List<String>,
        config: AiConfig,
    ): String {
        val lyricsHash = md5(cleanedLines.joinToString("\n"))
        val modelHash = md5("${CACHE_VERSION}_comprehensive_${config.provider.name}_${config.model}_${config.endpoint}")
        return "${CACHE_VERSION}_comprehensive_${md5(songId)}_${lyricsHash.take(12)}_${modelHash.take(12)}"
    }

    private fun getCacheFile(context: Context, key: String): File = File(cacheDir(context), "$key.json")

    private fun loadFromCache(context: Context, key: String): SongAnalysisResult? {
        synchronized(memCache) { memCache[key]?.let { return it } }
        val file = getCacheFile(context, key)
        if (!file.exists()) return null

        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val parsed = parseStructuredJson(
                obj = json,
                modelLabel = json.optString("modelLabel", ""),
                analyzedAt = json.optLong("analyzedAt", 0L),
                rawFallback = json.optString("rawFallback", "").takeIf { it.isNotBlank() },
            ) ?: return@runCatching null
            synchronized(memCache) { memCache[key] = parsed }
            parsed
        }.getOrNull()
    }

    private fun saveToCache(context: Context, key: String, result: SongAnalysisResult) {
        synchronized(memCache) { memCache[key] = result }
        runCatching {
            val json = JSONObject().apply {
                put("oneLineSummary", result.oneLineSummary)
                put("moodKeywords", JSONArray(result.moodKeywords))
                result.narrativeFrame?.takeIf { it.isNotEmpty() }?.let { nf ->
                    put("narrativeFrame", JSONObject().apply {
                        put("speaker", nf.speaker)
                        put("listener", nf.listener)
                        put("setting", nf.setting)
                        put("titleMeaning", nf.titleMeaning)
                    })
                }
                put("emotionArc", JSONArray().apply {
                    result.emotionArc.forEach { pt ->
                        put(JSONObject().apply {
                            put("stage", pt.stage)
                            put("emotion", pt.emotion)
                            put("intensity", pt.intensity)
                        })
                    }
                })
                put("backgroundAndTheme", result.backgroundAndTheme)
                put("sections", JSONArray().apply {
                    result.sections.forEach { sec ->
                        put(JSONObject().apply {
                            put("sectionTitle", sec.sectionTitle)
                            if (sec.phase.isNotBlank()) put("phase", sec.phase)
                            if (sec.intensity in 1..5) put("intensity", sec.intensity)
                            put("lyricExcerpt", sec.lyricExcerpt)
                            put("translatedExcerpt", sec.translatedExcerpt)
                            put("emotionTag", sec.emotionTag)
                            put("interpretation", sec.interpretation)
                            sec.startTimeSec?.let { put("startTimeSec", it) }
                            sec.endTimeSec?.let { put("endTimeSec", it) }
                        })
                    }
                })
                put("expressionCards", JSONArray().apply {
                    result.expressionCards.forEach { card ->
                        put(JSONObject().apply {
                            put("expression", card.expression)
                            put("reading", card.reading)
                            if (card.readingNative.isNotBlank()) put("readingNative", card.readingNative)
                            if (card.readingKo.isNotBlank()) put("readingKo", card.readingKo)
                            put("literalMeaning", card.literalMeaning)
                            put("nuance", card.nuance)
                        })
                    }
                })
                put("notableExpressions", JSONArray(result.notableExpressions))
                put("musicalHighlights", JSONArray(result.musicalHighlights))
                put("rawFallback", result.rawFallback ?: "")
                put("modelLabel", result.modelLabel)
                put("analyzedAt", result.analyzedAt)
            }
            getCacheFile(context, key).writeText(json.toString(), Charsets.UTF_8)
        }
        _cacheVersion.value++
    }

    fun getCached(
        context: Context,
        songId: String,
        lyricsLines: List<LyricLine>,
    ): SongAnalysisResult? {
        val cleaned = cleanLyricLines(lyricsLines)
        if (cleaned.isEmpty()) return null
        val config = AiTranslationConfigStore.getConfig(context)
        val key = cacheKey(songId, cleaned, config)
        return loadFromCache(context, key)
    }

    /**
     * 모델/프로바이더 설정이 바뀐 뒤에도 해당 곡의 기존 로컬 AI 심층 해석 캐시를 읽기 전용으로 조회합니다.
     * 네트워크/AI API 호출을 절대 수행하지 않습니다.
     */
    fun getCachedAnyModel(
        context: Context,
        songId: String,
        lyricsLines: List<LyricLine>,
    ): SongAnalysisResult? {
        if (songId.isBlank()) return null
        getCached(context, songId, lyricsLines)?.let { return it }

        val songHash = md5(songId)
        val prefix = "${CACHE_VERSION}_comprehensive_${songHash}_"
        synchronized(memCache) {
            memCache.entries.lastOrNull { it.key.startsWith(prefix) }?.value?.let { return it }
        }

        val dir = cacheDir(context)
        val candidates = dir.listFiles { f ->
            f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".json")
        }?.sortedByDescending { it.lastModified() }.orEmpty()

        for (file in candidates) {
            val key = file.name.removeSuffix(".json")
            loadFromCache(context, key)?.let { return it }
        }
        return null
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

        if (inFlightLocks.size > 128) {
            inFlightLocks.entries.removeIf { !it.value.isLocked }
        }
        val mutex = inFlightLocks.computeIfAbsent(key) { Mutex() }
        mutex.withLock {
            if (!forceRefresh) {
                loadFromCache(context, key)?.let { return@withLock Result.success(it) }
            }

            val promptLines = formatLyricsLinesWithOptionalTimestamps(lyricsLines)
            val lyricsBody = buildBalancedLyricsPrompt(promptLines, maxLines = 150, maxChars = 6500)
            val timedLines = lyricsLines
                .filter { !it.isGap && it.text.isNotBlank() && it.timeMs >= 0L }
                .sortedBy { it.timeMs }
            val instrumentalBreaks = detectInstrumentalBreaks(lyricsLines)
            val songDurationMs = when {
                song.durationSec > 0 -> song.durationSec * 1000L
                timedLines.isNotEmpty() -> timedLines.last().let { maxOf(it.endMs, it.timeMs + 8_000L) }
                else -> 0L
            }

            val userPrompt = buildString {
                appendLine("곡 제목: ${song.title}")
                if (song.artistText.isNotBlank()) appendLine("아티스트: ${song.artistText}")
                song.album?.title?.takeIf { it.isNotBlank() }?.let { appendLine("앨범: $it") }
                if (songDurationMs > 0L) {
                    appendLine("곡 전체 길이: ${LyricSectionTimelineMatcher.formatAnalysisTime(songDurationMs)} (총 ${songDurationMs / 1000L}초)")
                }
                if (timedLines.size >= 2) {
                    val lastMs = timedLines.last().timeMs
                    appendLine("마지막 가사 시점: ${LyricSectionTimelineMatcher.formatAnalysisTime(lastMs)} (${lastMs / 1000L}초)")
                }
                if (instrumentalBreaks.isNotEmpty()) {
                    val summary = instrumentalBreaks.take(4).joinToString(", ") { (s, e) ->
                        "${LyricSectionTimelineMatcher.formatAnalysisTime(s)}~${LyricSectionTimelineMatcher.formatAnalysisTime(e)}"
                    }
                    appendLine("중간 간주/휴식 구간: $summary (간주 이후에도 곡이 끝까지 이어지므로 절대 중간에 멈추지 말고 마지막 가사·아웃트로까지 모두 분석하세요)")
                }
                appendLine()
                appendLine("[전체 가사]")
                append(lyricsBody)
            }

            val systemPrompt = """당신은 음악 평론가이자 문학·다국어 가사 해석 전문가입니다.
주어진 노래 정보와 전체 가사를 깊이 분석하여 노래의 스토리, 화자의 심리 변화, 감정선, 구간별 해석, 시적 은유 및 핵심 원문 표현(발음·어감 차이), 음악적 포인트를 한국어로 통찰력 있고 품격 있게 종합 해석해 주세요.

반드시 아래 JSON 객체 형식만 반환하세요 (코드블록 없이 순수 JSON):
{
  "oneLineSummary": "이 노래의 핵심 메시지와 감정선을 1~2문장으로 압축한 핵심 요약",
  "moodKeywords": ["키워드1", "키워드2", "키워드3", "키워드4", "키워드5"],
  "narrativeFrame": {
    "speaker": "가사 속 화자의 정체·심리 상태 (1문장)",
    "listener": "화자가 말을 거는 대상 (연인, 과거의 나, 세상 등 1문장)",
    "setting": "노래가 펼쳐지는 시간적·공간적·계절적 배경 (1문장)",
    "titleMeaning": "곡 제목에 담긴 표면적 의미와 숨은 상징/중의성 (1~2문장)"
  },
  "backgroundAndTheme": "노래 전체를 관통하는 서사, 상징 체계, 정서적 여운을 4~6문장으로 깊이 있게 설명",
  "sections": [
    {
      "sectionTitle": "1절 / 프리코러스 / 후렴 / 2절 / 브릿지 / 아웃트로 등 곡 흐름에 맞게 4~6개 구간",
      "phase": "기승전결 단계 라벨 (예: 도입, 전개, 고조, 절정, 전환, 여운)",
      "intensity": 3,
      "startTimeSec": 12,
      "endTimeSec": 45,
      "emotionTag": "이 구간의 핵심 정서 1단어(예: 체념, 벅참, 그리움)",
      "lyricExcerpt": "이 구간을 대표하는 원문 가사 1~2줄 ([mm:ss] 제외)",
      "translatedExcerpt": "위 원문 인용구의 자연스러운 문학적 한국어 번역 (원문이 한국어면 빈 문자열)",
      "interpretation": "이 구간 가사의 의미, 은유/비유, 화자의 감정 변화를 3~5문장으로 상세 해석"
    }
  ],
  "expressionCards": [
    {
      "expression": "인상적인 원문 구절·단어·관용구 (4~6개)",
      "readingNative": "일본어 한자 후리가나(히라가나/가타카나) 등 원어 발음 표기. 한국어·영어면 빈 문자열",
      "readingKo": "한국어 독음(예: 미러 튠, 카가미). 한국어 원문이면 빈 문자열",
      "literalMeaning": "직역 또는 사전적 뜻 (한국어면 핵심 어원/뜻)",
      "nuance": "이 표현이 곡에서 가지는 문학적 뉘앙스, 중의적 의미, 언어유희, 문화적 맥락 해설 (2~3문장)"
    }
  ],
  "musicalHighlights": [
    "보컬 창법, 곡 구조·전조, 가사와 리듬의 호흡 등 감상 시 주목할 음악적 포인트 (2~4개)"
  ]
}

규칙:
- 모든 설명은 자연스럽고 품격 있는 한국어로 작성하세요.
- sections 배열이 상단 감정 곡선과 하단 구간 카드의 단일 원본입니다. 각 구간에 intensity(1=가장 잔잔함 ~ 5=감정·사비 폭발)와 phase(도입·전개·절정·여운 등)를 반드시 기입해 감정선 흐름이 한눈에 드러나게 하세요.
- 전체 가사의 처음부터 끝까지 빠짐없이 흐름대로 4~6개 구간으로 나눠 해석하세요. 중간에 긴 간주·휴식 구간이 있더라도 절대 그 앞에서 멈추지 말고, 간주 이후의 2절·브릿지·최종 후렴·아웃트로까지 곡의 끝까지 완결되게 구성하세요.
- [전체 가사]에 [mm:ss] 타임스탬프가 포함된 경우, 각 구간의 실제 시작/종료 초를 정수 startTimeSec, endTimeSec에 정확히 기록하고, 마지막 구간의 endTimeSec은 곡 끝 또는 마지막 가사 종료 시점까지 포함하세요 (타임스탬프가 없으면 생략).
- 각 구간의 lyricExcerpt와 expressionCards의 expression은 [전체 가사]에 실제로 등장하는 원문 구절을 타임스탬프([mm:ss]) 없이 변형 없이 그대로 인용하세요.
- 할루시네이션 방지(필수): 곡 제목·아티스트 메타데이터와 가사 원문에 명시되지 않은 인명(보컬 본명·작곡가·프로듀서 이름·별명 등)이나 확인되지 않은 제작 비화는 절대 추측하거나 지어내지 마세요.
- 마크다운 기호(**, ## 등)는 사용하지 마세요."""

            try {
                val tokenLimit = if (config.provider == AiProvider.GEMINI) 8192 else 6144
                val raw = AiLyricsTranslator.generateText(
                    http = http,
                    config = config,
                    systemPrompt = systemPrompt,
                    userContent = userPrompt,
                    temperature = 0.42,
                    maxTokens = tokenLimit,
                    jsonOutput = true,
                    jsonObjectMode = true,
                )
                val modelName = config.model.trim().ifBlank {
                    if (config.provider == AiProvider.GEMINI) AiConfig.DEFAULT_GEMINI_MODEL else AiConfig.DEFAULT_OPENAI_MODEL
                }
                val parsed = parseAnalysis(
                    raw = raw,
                    modelLabel = "${config.provider.label} · $modelName",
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

    internal fun parseAnalysis(raw: String, modelLabel: String): SongAnalysisResult {
        val now = System.currentTimeMillis()
        val text = AiJsonUtils.stripCodeFences(raw)

        val obj = AiJsonUtils.parseJsonObjectRobust(raw)
        if (obj != null) {
            parseStructuredJson(obj, modelLabel, now, rawFallback = null)?.let { return it }
        }

        return SongAnalysisResult(
            oneLineSummary = "",
            moodKeywords = emptyList(),
            backgroundAndTheme = "",
            sections = emptyList(),
            rawFallback = text.ifBlank { "AI 해석 응답이 비어 있습니다." },
            modelLabel = modelLabel,
            analyzedAt = now,
        )
    }

    private fun parseStructuredJson(
        obj: JSONObject,
        modelLabel: String,
        analyzedAt: Long,
        rawFallback: String?,
    ): SongAnalysisResult? {
        val oneLine = obj.optString("oneLineSummary", "").trim()
        val bg = obj.optString("backgroundAndTheme", "").trim()

        val keywords = mutableListOf<String>()
        obj.optJSONArray("moodKeywords")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i, "").trim().removePrefix("#").takeIf { it.isNotBlank() }?.let { keywords.add(it) }
            }
        }

        val narrative = obj.optJSONObject("narrativeFrame")?.let { nf ->
            NarrativeFrame(
                speaker = nf.optString("speaker", "").trim(),
                listener = nf.optString("listener", "").trim(),
                setting = nf.optString("setting", "").trim(),
                titleMeaning = nf.optString("titleMeaning", "").trim(),
            ).takeIf { it.isNotEmpty() }
        }

        val arc = mutableListOf<EmotionArcPoint>()
        obj.optJSONArray("emotionArc")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val stage = item.optString("stage", "").trim()
                val emotion = item.optString("emotion", "").trim()
                val intensity = item.optInt("intensity", 3).coerceIn(1, 5)
                if (stage.isNotBlank() || emotion.isNotBlank()) {
                    arc.add(EmotionArcPoint(stage.ifBlank { "단계 ${i + 1}" }, emotion, intensity))
                }
            }
        }

        val sections = mutableListOf<LyricSectionAnalysis>()
        obj.optJSONArray("sections")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("sectionTitle", "").trim().ifBlank { "구간 ${i + 1}" }
                val phase = item.optString("phase", "").trim()
                val rawIntensity = if (item.has("intensity") && !item.isNull("intensity")) {
                    item.optInt("intensity", 0)
                } else 0
                val normalizedIntensity = when {
                    rawIntensity in 1..5 -> rawIntensity
                    rawIntensity > 5 -> ((rawIntensity.coerceIn(0, 100) / 20f).toInt() + 1).coerceIn(1, 5)
                    else -> 0
                }
                val excerpt = item.optString("lyricExcerpt", "").trim()
                val transExcerpt = item.optString("translatedExcerpt", "").trim()
                val emotionTag = item.optString("emotionTag", "").trim()
                val interp = item.optString("interpretation", "").trim()
                val startSec = if (item.has("startTimeSec") && !item.isNull("startTimeSec")) {
                    item.optInt("startTimeSec", -1).takeIf { it >= 0 }
                } else null
                val endSec = if (item.has("endTimeSec") && !item.isNull("endTimeSec")) {
                    item.optInt("endTimeSec", -1).takeIf { it >= 0 }
                } else null
                if (interp.isNotBlank()) {
                    sections.add(
                        LyricSectionAnalysis(
                            sectionTitle = title,
                            lyricExcerpt = excerpt,
                            translatedExcerpt = transExcerpt,
                            emotionTag = emotionTag,
                            interpretation = interp,
                            startTimeSec = startSec,
                            endTimeSec = endSec,
                            phase = phase,
                            intensity = normalizedIntensity,
                        )
                    )
                }
            }
        }

        val exprCards = mutableListOf<ExpressionNoteCard>()
        obj.optJSONArray("expressionCards")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val expr = item.optString("expression", "").trim()
                val reading = item.optString("reading", "").trim()
                val readingNative = item.optString("readingNative", "").trim()
                val readingKo = item.optString("readingKo", "").trim()
                val lit = item.optString("literalMeaning", "").trim()
                val nuance = item.optString("nuance", "").trim()
                if (expr.isNotBlank() && (nuance.isNotBlank() || lit.isNotBlank())) {
                    exprCards.add(
                        ExpressionNoteCard(
                            expression = expr,
                            reading = reading,
                            literalMeaning = lit,
                            nuance = nuance,
                            readingNative = readingNative,
                            readingKo = readingKo,
                        )
                    )
                }
            }
        }

        val notes = mutableListOf<String>()
        obj.optJSONArray("notableExpressions")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i, "").trim().takeIf { it.isNotBlank() }?.let { notes.add(it) }
            }
        }

        val musical = mutableListOf<String>()
        obj.optJSONArray("musicalHighlights")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i, "").trim().takeIf { it.isNotBlank() }?.let { musical.add(it) }
            }
        }

        if (oneLine.isBlank() && bg.isBlank() && sections.isEmpty() && rawFallback.isNullOrBlank()) {
            return null
        }

        return SongAnalysisResult(
            oneLineSummary = oneLine,
            moodKeywords = keywords,
            narrativeFrame = narrative,
            emotionArc = arc,
            backgroundAndTheme = bg,
            sections = sections,
            expressionCards = exprCards,
            notableExpressions = notes,
            musicalHighlights = musical,
            rawFallback = rawFallback,
            modelLabel = modelLabel,
            analyzedAt = analyzedAt,
        )
    }
}
