package com.prism.music.custom

import android.content.Context
import com.prism.music.AppContainer
import com.prism.music.data.db.AlbumPlays
import com.prism.music.data.db.ArtistPlays
import com.prism.music.data.db.DayTotal
import com.prism.music.data.db.HourTotal
import com.prism.music.data.db.SongPlays
import com.prism.music.data.db.mergeByArtistId
import com.prism.music.data.meta.Genres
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
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

data class ReplayDigestSong(
    val songId: String,
    val title: String,
    val artistName: String,
    val plays: Int,
    val ms: Long,
)

data class ReplayDigestArtist(
    val artistName: String,
    val plays: Int,
    val ms: Long,
)

data class ReplayDigestAlbum(
    val albumTitle: String,
    val artistName: String,
    val plays: Int,
    val ms: Long,
    val songs: Int,
)

/**
 * Replay 화면의 기존 DB·로컬 캐시에서만 신뢰성 있게 집계·압축한 개인화 통계 요약본.
 * 존재하지 않는 지표나 원시 가사 전문은 절대 포함하지 않습니다.
 */
data class ReplayReportDigest(
    val periodKey: String,
    val periodLabel: String,
    val countedScopeKey: String,
    val totalMs: Long,
    val plays: Int,
    val songCount: Int,
    val artistCount: Int,
    val activeDays: Int,
    val avgMinutesPerActiveDay: Int,
    val repeatIntensity: Float,
    val topArtistSharePct: Int,
    val top3ArtistsSharePct: Int,
    val peakHour: Int?,
    val peakHourMs: Long,
    val topWeekday: Int?,
    val weekendSharePct: Int,
    val nightSharePct: Int,
    val morningSharePct: Int,
    val longestStreakDays: Int,
    val biggestDayLabel: String?,
    val biggestDayMinutes: Int,
    val prevPeriodDeltaPct: Int?,
    val newArtistCount: Int,
    val topNewArtist: String?,
    val topSongs: List<ReplayDigestSong>,
    val topArtists: List<ReplayDigestArtist>,
    val topAlbums: List<ReplayDigestAlbum>,
    val topGenres: List<Pair<String, Int>>,
    val topMoods: List<Pair<String, Int>>,
    val cachedLyricKeywords: List<String>,
    val userTags: List<String>,
    val avgBpm: Int?,
    val avgEnergyPct: Int?,
    val measuredTraitsCount: Int,
    val dataFingerprint: String,
) {
    val totalMinutes: Int get() = (totalMs / 60_000L).toInt()

    val hasEnoughData: Boolean
        get() = plays >= AiReplayReportEngine.MIN_PLAYS &&
            totalMs >= AiReplayReportEngine.MIN_TOTAL_MS &&
            topSongs.isNotEmpty()
}

/**
 * 단일 JSON 요청으로 생성되어 기간·데이터 지문 기준으로 로컬 캐시되는 AI 개인화 음악 리포트.
 */
data class AiReplayReport(
    val personaTitle: String,
    val personaBadge: String,
    val headline: String,
    val listeningRhythmInsight: String,
    val tasteAndMoodInsight: String,
    val highlightMoments: List<String>,
    val keywords: List<String>,
    val closingNote: String,
    val modelLabel: String,
    val generatedAt: Long,
    val periodKey: String,
    val dataFingerprint: String,
)

object AiReplayReportEngine {
    const val CACHE_DIR_NAME = "ai_replay_report_cache"
    private const val CACHE_VERSION = "v1"

    /** 의미 있는 개인화 분석을 위한 최소 재생 기준 */
    const val MIN_PLAYS = 5
    const val MIN_TOTAL_MS = 5L * 60_000L

    private val memCache = object : LinkedHashMap<String, AiReplayReport>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AiReplayReport>?) = size > 16
    }
    private val inFlightLocks = ConcurrentHashMap<String, Mutex>()

    internal fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun cacheDir(context: Context): File = File(context.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    private fun cacheKey(periodKey: String, countedScopeKey: String): String =
        "${CACHE_VERSION}_${md5("$periodKey|$countedScopeKey")}"

    private fun cacheFile(context: Context, key: String): File = File(cacheDir(context), "$key.json")

    fun clearMemoryCache() {
        synchronized(memCache) { memCache.clear() }
    }

    /**
     * 해당 기간에 대해 로컬에 이미 저장된 리포트를 읽기 전용으로 불러옵니다.
     * 네트워크/AI API 호출을 절대 수행하지 않습니다.
     */
    fun getCachedForPeriod(
        context: Context,
        periodKey: String,
        countedScopeKey: String = "prism",
    ): AiReplayReport? {
        val key = cacheKey(periodKey, countedScopeKey)
        synchronized(memCache) { memCache[key]?.let { return it } }
        val file = cacheFile(context.applicationContext, key)
        if (!file.exists()) return null
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val parsed = parseStructuredJson(
                obj = obj,
                modelLabel = obj.optString("modelLabel", ""),
                generatedAt = obj.optLong("generatedAt", 0L),
                periodKey = obj.optString("periodKey", periodKey),
                dataFingerprint = obj.optString("dataFingerprint", ""),
            ) ?: return@runCatching null
            synchronized(memCache) { memCache[key] = parsed }
            parsed
        }.getOrNull()
    }

    private fun saveToCache(context: Context, countedScopeKey: String, report: AiReplayReport) {
        val key = cacheKey(report.periodKey, countedScopeKey)
        synchronized(memCache) { memCache[key] = report }
        runCatching {
            val obj = JSONObject().apply {
                put("personaTitle", report.personaTitle)
                put("personaBadge", report.personaBadge)
                put("headline", report.headline)
                put("listeningRhythmInsight", report.listeningRhythmInsight)
                put("tasteAndMoodInsight", report.tasteAndMoodInsight)
                put("highlightMoments", JSONArray(report.highlightMoments))
                put("keywords", JSONArray(report.keywords))
                put("closingNote", report.closingNote)
                put("modelLabel", report.modelLabel)
                put("generatedAt", report.generatedAt)
                put("periodKey", report.periodKey)
                put("dataFingerprint", report.dataFingerprint)
            }
            cacheFile(context.applicationContext, key).writeText(obj.toString(), Charsets.UTF_8)
        }
    }

    /**
     * Replay 화면의 기존 DB·로컬 캐시에서만 신뢰 가능한 통계를 집계해 [ReplayReportDigest]를 생성합니다.
     * 네트워크 호출이나 AI API 요청을 수행하지 않습니다.
     */
    suspend fun buildDigest(
        context: Context,
        container: AppContainer,
        periodKey: String,
        periodLabel: String,
        countedScopeKey: String,
        from: Long,
        to: Long,
        prevRange: Pair<Long, Long>?,
        totalMs: Long,
        plays: Int,
        songCount: Int,
        activeDays: Int,
        songs: List<SongPlays>,
        artists: List<ArtistPlays>,
        genres: List<Pair<String, Long>>,
    ): ReplayReportDigest = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val stats = container.imports.replay()

        val hours = runCatching { stats.byHour(from, to) }.getOrDefault(emptyList())
        val days = runCatching { stats.byDay(from, to) }.getOrDefault(emptyList())
        val artistCount = runCatching { stats.artistCount(from, to) }.getOrDefault(artists.size)
        val albums = runCatching { stats.topAlbums(from, to, 3) }.getOrDefault(emptyList())
        val newArtists = if (periodKey != "ALL") {
            runCatching { stats.newArtists(from, to).mergeByArtistId() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val prevTotalMs = prevRange?.let { (pf, pt) ->
            runCatching { stats.totalMs(pf, pt) }.getOrNull()
        }

        // 로컬 캐시 1: 분위기 이펙트 캐시 (CustomMoodEffects)
        val topForCache = songs.take(40)
        val topIds = topForCache.map { it.songId }
        val cachedMoodMap = runCatching {
            CustomMoodEffects.getCachedMoodThemesForSongs(appCtx, topIds)
        }.getOrDefault(emptyMap())
        val moodWeights = LinkedHashMap<String, Long>()
        var moodCoveredSongs = 0
        for (s in topForCache) {
            val theme = cachedMoodMap[s.songId] ?: continue
            moodCoveredSongs++
            moodWeights[theme.label] = (moodWeights[theme.label] ?: 0L) + s.ms.coerceAtLeast(1L)
        }
        val moodEntries = if (moodCoveredSongs >= 2) moodWeights else emptyMap()

        // 로컬 캐시 2: AI 가사 심층 해석 캐시 (AiSongAnalyzer)
        val keywordFreq = LinkedHashMap<String, Int>()
        for (s in songs.take(15)) {
            val analysis = runCatching {
                AiSongAnalyzer.getCachedAnyModel(appCtx, s.songId, emptyList())
            }.getOrNull() ?: continue
            val weight = s.plays.coerceIn(1, 5)
            for (kw in analysis.moodKeywords) {
                val clean = kw.trim().removePrefix("#")
                if (clean.length in 1..16) {
                    keywordFreq[clean] = (keywordFreq[clean] ?: 0) + weight
                }
            }
        }
        val topLyricKeywords = keywordFreq.entries
            .sortedByDescending { it.value }
            .take(6)
            .map { it.key }

        // 로컬 캐시 3: 사용자가 직접 지정한 곡 태그 (TagStore)
        val tagCounts = runCatching {
            container.tags.holds(topIds)
        }.getOrDefault(emptyMap())
        val userTags = tagCounts.entries
            .sortedByDescending { it.value }
            .take(5)
            .map { it.key }

        // 로컬 캐시 4: 스캔된 곡 오디오 특성 (song_traits — 최소 3곡 이상 실측값이 있을 때만 활용)
        val traitsDao = container.db.traits()
        var bpmWeightedSum = 0.0
        var bpmWeightTotal = 0.0
        var energyWeightedSum = 0.0
        var energyWeightTotal = 0.0
        var measuredCount = 0
        for (s in songs.take(20)) {
            val tr = runCatching { traitsDao.get(s.songId) }.getOrNull() ?: continue
            val w = s.ms.coerceAtLeast(1L).toDouble()
            var contributed = false
            val bpm = tr.bpm
            if (bpm != null && tr.bpmSure && bpm in 40.0..230.0) {
                bpmWeightedSum += bpm * w
                bpmWeightTotal += w
                contributed = true
            }
            val energy = tr.energy
            if (energy != null && energy in 0f..1f) {
                energyWeightedSum += energy * w
                energyWeightTotal += w
                contributed = true
            }
            if (contributed) measuredCount++
        }
        val avgBpm = if (measuredCount >= 3 && bpmWeightTotal > 0.0) {
            (bpmWeightedSum / bpmWeightTotal).roundToInt()
        } else null
        val avgEnergyPct = if (measuredCount >= 3 && energyWeightTotal > 0.0) {
            ((energyWeightedSum / energyWeightTotal) * 100.0).roundToInt().coerceIn(0, 100)
        } else null

        buildDigestFromInputs(
            periodKey = periodKey,
            periodLabel = periodLabel,
            countedScopeKey = countedScopeKey,
            totalMs = totalMs,
            plays = plays,
            songCount = songCount,
            artistCount = artistCount,
            activeDays = activeDays,
            songs = songs,
            artists = artists,
            albums = albums,
            hours = hours,
            days = days,
            prevTotalMs = prevTotalMs,
            newArtists = newArtists,
            genres = genres.map { (g, ms) -> Genres.shown(g) to ms },
            moodWeights = moodEntries,
            cachedLyricKeywords = topLyricKeywords,
            userTags = userTags,
            avgBpm = avgBpm,
            avgEnergyPct = avgEnergyPct,
            measuredTraitsCount = measuredCount,
        )
    }

    /**
     * 순수 집계·지문 계산 함수 (단위 테스트에서 Android/Room 의존성 없이 검증 가능).
     */
    internal fun buildDigestFromInputs(
        periodKey: String,
        periodLabel: String,
        countedScopeKey: String,
        totalMs: Long,
        plays: Int,
        songCount: Int,
        artistCount: Int,
        activeDays: Int,
        songs: List<SongPlays>,
        artists: List<ArtistPlays>,
        albums: List<AlbumPlays>,
        hours: List<HourTotal>,
        days: List<DayTotal>,
        prevTotalMs: Long?,
        newArtists: List<ArtistPlays>,
        genres: List<Pair<String, Long>>,
        moodWeights: Map<String, Long>,
        cachedLyricKeywords: List<String>,
        userTags: List<String>,
        avgBpm: Int?,
        avgEnergyPct: Int?,
        measuredTraitsCount: Int,
    ): ReplayReportDigest {
        val safeTotalMs = totalMs.coerceAtLeast(0L)
        val avgMinPerDay = if (activeDays > 0) ((safeTotalMs / 60_000.0) / activeDays).roundToInt() else 0
        val repeatIntensity = if (songCount > 0) plays.toFloat() / songCount.toFloat() else 0f

        val topArtistSharePct = if (safeTotalMs > 0L && artists.isNotEmpty()) {
            ((artists.first().ms.toDouble() / safeTotalMs.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
        } else 0
        val top3ArtistsSharePct = if (safeTotalMs > 0L && artists.isNotEmpty()) {
            ((artists.take(3).sumOf { it.ms }.toDouble() / safeTotalMs.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
        } else 0

        // 시간대/요일 분석 (HourTotal: weekday 0=월..6=일, hour 0..23)
        val byHour = LongArray(24)
        val byWeekday = LongArray(7)
        var hourTotalMs = 0L
        for (h in hours) {
            if (h.hour in 0..23) byHour[h.hour] += h.ms
            if (h.weekday in 0..6) byWeekday[h.weekday] += h.ms
            hourTotalMs += h.ms
        }
        val peakHour = byHour.indices.maxByOrNull { byHour[it] }?.takeIf { byHour[it] > 0L }
        val peakHourMs = peakHour?.let { byHour[it] } ?: 0L
        val topWeekday = byWeekday.indices.maxByOrNull { byWeekday[it] }?.takeIf { byWeekday[it] > 0L }

        val nightMs = byHour[22] + byHour[23] + byHour[0] + byHour[1] + byHour[2] + byHour[3] + byHour[4]
        val morningMs = byHour[5] + byHour[6] + byHour[7] + byHour[8] + byHour[9]
        val weekendMs = byWeekday[5] + byWeekday[6]
        val nightSharePct = if (hourTotalMs > 0L) ((nightMs.toDouble() / hourTotalMs) * 100.0).roundToInt().coerceIn(0, 100) else 0
        val morningSharePct = if (hourTotalMs > 0L) ((morningMs.toDouble() / hourTotalMs) * 100.0).roundToInt().coerceIn(0, 100) else 0
        val weekendSharePct = if (hourTotalMs > 0L) ((weekendMs.toDouble() / hourTotalMs) * 100.0).roundToInt().coerceIn(0, 100) else 0

        // 연속 감상일 & 최다 감상일 (DayTotal: day = "yyyy-MM-dd")
        val parsedDays = days.mapNotNull { d ->
            runCatching { LocalDate.parse(d.day) }.getOrNull()?.let { it to d }
        }.sortedBy { it.first }
        var longestStreak = 0
        var currentStreak = 0
        var prevDate: LocalDate? = null
        for ((date, d) in parsedDays) {
            if (d.ms <= 0L) continue
            currentStreak = if (prevDate != null && prevDate.plusDays(1) == date) currentStreak + 1 else 1
            if (currentStreak > longestStreak) longestStreak = currentStreak
            prevDate = date
        }
        val biggest = parsedDays.maxByOrNull { it.second.ms }?.takeIf { it.second.ms > 0L }
        val biggestDayLabel = biggest?.first?.let { "${it.monthValue}월 ${it.dayOfMonth}일" }
        val biggestDayMinutes = biggest?.second?.ms?.let { (it / 60_000L).toInt() } ?: 0

        val prevDeltaPct = if (prevTotalMs != null && prevTotalMs >= MIN_TOTAL_MS && safeTotalMs > 0L) {
            (((safeTotalMs - prevTotalMs).toDouble() / prevTotalMs.toDouble()) * 100.0).roundToInt().coerceIn(-99, 999)
        } else null

        val genreSum = genres.sumOf { it.second }.coerceAtLeast(1L)
        val topGenres = genres
            .filter { it.first.isNotBlank() && it.second > 0L }
            .sortedByDescending { it.second }
            .take(5)
            .map { (name, ms) -> name to ((ms.toDouble() / genreSum) * 100.0).roundToInt().coerceIn(1, 100) }

        val moodSum = moodWeights.values.sum().coerceAtLeast(1L)
        val topMoods = moodWeights.entries
            .filter { it.key.isNotBlank() && it.value > 0L }
            .sortedByDescending { it.value }
            .take(4)
            .map { (label, ms) -> label to ((ms.toDouble() / moodSum) * 100.0).roundToInt().coerceIn(1, 100) }

        val topSongsDigest = songs.take(8).map {
            ReplayDigestSong(
                songId = it.songId,
                title = it.title,
                artistName = it.artistName,
                plays = it.plays,
                ms = it.ms,
            )
        }
        val topArtistsDigest = artists.take(6).map {
            ReplayDigestArtist(
                artistName = it.artistName,
                plays = it.plays,
                ms = it.ms,
            )
        }
        val topAlbumsDigest = albums.take(3).map {
            ReplayDigestAlbum(
                albumTitle = it.albumTitle,
                artistName = it.artistName,
                plays = it.plays,
                ms = it.ms,
                songs = it.songs,
            )
        }

        // 데이터 지문: 같은 기간에서 실질적 청취 기록이 바뀌었을 때만 지문이 변경됨
        val fingerprintSource = buildString {
            append(periodKey).append('|').append(countedScopeKey).append('|')
            append(plays).append('|').append(safeTotalMs / 60_000L).append('|')
            append(songCount).append('|').append(activeDays).append('|')
            topSongsDigest.take(5).forEach { append(it.songId).append(':').append(it.plays).append(',') }
            append('|')
            topArtistsDigest.take(3).forEach { append(it.artistName).append(':').append(it.plays).append(',') }
            append('|')
            topGenres.take(3).forEach { append(it.first).append(':').append(it.second).append(',') }
            append('|')
            topMoods.take(3).forEach { append(it.first).append(':').append(it.second).append(',') }
            append('|')
            userTags.take(3).forEach { append(it).append(',') }
        }
        val fingerprint = md5(fingerprintSource).take(16)

        return ReplayReportDigest(
            periodKey = periodKey,
            periodLabel = periodLabel,
            countedScopeKey = countedScopeKey,
            totalMs = safeTotalMs,
            plays = plays,
            songCount = songCount,
            artistCount = artistCount.coerceAtLeast(topArtistsDigest.size),
            activeDays = activeDays,
            avgMinutesPerActiveDay = avgMinPerDay,
            repeatIntensity = repeatIntensity,
            topArtistSharePct = topArtistSharePct,
            top3ArtistsSharePct = top3ArtistsSharePct,
            peakHour = peakHour,
            peakHourMs = peakHourMs,
            topWeekday = topWeekday,
            weekendSharePct = weekendSharePct,
            nightSharePct = nightSharePct,
            morningSharePct = morningSharePct,
            longestStreakDays = longestStreak,
            biggestDayLabel = biggestDayLabel,
            biggestDayMinutes = biggestDayMinutes,
            prevPeriodDeltaPct = prevDeltaPct,
            newArtistCount = newArtists.size,
            topNewArtist = newArtists.firstOrNull()?.artistName,
            topSongs = topSongsDigest,
            topArtists = topArtistsDigest,
            topAlbums = topAlbumsDigest,
            topGenres = topGenres,
            topMoods = topMoods,
            cachedLyricKeywords = cachedLyricKeywords.take(6),
            userTags = userTags.take(5),
            avgBpm = avgBpm,
            avgEnergyPct = avgEnergyPct,
            measuredTraitsCount = measuredTraitsCount,
            dataFingerprint = fingerprint,
        )
    }

    internal fun weekdayLabelKo(weekday: Int): String = when (weekday) {
        0 -> "월요일"
        1 -> "화요일"
        2 -> "수요일"
        3 -> "목요일"
        4 -> "금요일"
        5 -> "토요일"
        6 -> "일요일"
        else -> ""
    }

    internal fun formatDurationKo(ms: Long): String {
        val totalMin = (ms / 60_000L).coerceAtLeast(0L)
        val h = totalMin / 60L
        val m = totalMin % 60L
        return when {
            h > 0 && m > 0 -> "${h}시간 ${m}분"
            h > 0 -> "${h}시간"
            else -> "${m.coerceAtLeast(1L)}분"
        }
    }

    internal fun formatHourKo(hour: Int): String {
        val h = hour.coerceIn(0, 23)
        return when {
            h == 0 -> "자정(0시)"
            h in 1..5 -> "새벽 ${h}시"
            h in 6..11 -> "오전 ${h}시"
            h == 12 -> "정오(12시)"
            h in 13..17 -> "오후 ${h - 12}시"
            h in 18..21 -> "저녁 ${h - 12}시"
            else -> "밤 ${h - 12}시"
        }
    }

    /**
     * 토큰 절약을 위해 집계·압축된 통계 요약본만 간결한 한국어 텍스트로 직렬화합니다.
     * 비어 있는 항목은 프롬프트에서 완전히 생략해 할루시네이션을 방지합니다.
     */
    internal fun buildCompactPrompt(digest: ReplayReportDigest): String = buildString {
        appendLine("기간: ${digest.periodLabel}")
        appendLine(
            "총 감상: ${formatDurationKo(digest.totalMs)} / ${digest.plays}회 재생 / " +
                "곡 ${digest.songCount}곡 / 아티스트 ${digest.artistCount}팀 / 활동일 ${digest.activeDays}일"
        )
        if (digest.activeDays > 0) {
            appendLine(
                "패턴 지표: 활동일 평균 ${digest.avgMinutesPerActiveDay}분, " +
                    "곡당 평균 반복 ${"%.1f".format(java.util.Locale.US, digest.repeatIntensity)}회, " +
                    "1위 아티스트 비중 ${digest.topArtistSharePct}%, 상위 3팀 비중 ${digest.top3ArtistsSharePct}%"
            )
        }
        digest.prevPeriodDeltaPct?.let { delta ->
            val sign = if (delta >= 0) "+$delta%" else "$delta%"
            appendLine("직전 동기간 대비 감상 시간 변화: $sign")
        }
        val rhythmParts = mutableListOf<String>()
        digest.peakHour?.let { rhythmParts += "피크 시간대 ${formatHourKo(it)} (${formatDurationKo(digest.peakHourMs)})" }
        digest.topWeekday?.let { rhythmParts += "최다 요일 ${weekdayLabelKo(it)}" }
        if (digest.nightSharePct > 0) rhythmParts += "심야(22~04시) ${digest.nightSharePct}%"
        if (digest.morningSharePct > 0) rhythmParts += "아침(05~09시) ${digest.morningSharePct}%"
        if (digest.weekendSharePct > 0) rhythmParts += "주말 비중 ${digest.weekendSharePct}%"
        if (digest.longestStreakDays >= 2) rhythmParts += "최장 연속 감상 ${digest.longestStreakDays}일"
        if (!digest.biggestDayLabel.isNullOrBlank() && digest.biggestDayMinutes > 0) {
            rhythmParts += "가장 많이 들은 날 ${digest.biggestDayLabel}(${digest.biggestDayMinutes}분)"
        }
        if (rhythmParts.isNotEmpty()) {
            appendLine("청취 리듬: ${rhythmParts.joinToString(", ")}")
        }
        if (digest.newArtistCount > 0) {
            val lead = digest.topNewArtist?.let { " (대표: $it)" }.orEmpty()
            appendLine("새로 발견한 아티스트: ${digest.newArtistCount}팀$lead")
        }
        if (digest.topArtists.isNotEmpty()) {
            val artistStr = digest.topArtists.take(5).mapIndexed { i, a ->
                "${i + 1}. ${a.artistName}(${formatDurationKo(a.ms)}, ${a.plays}회)"
            }.joinToString(" / ")
            appendLine("상위 아티스트: $artistStr")
        }
        if (digest.topSongs.isNotEmpty()) {
            val songStr = digest.topSongs.take(6).mapIndexed { i, s ->
                "${i + 1}. ${s.title} - ${s.artistName}(${s.plays}회, ${formatDurationKo(s.ms)})"
            }.joinToString(" / ")
            appendLine("상위 곡: $songStr")
        }
        if (digest.topAlbums.isNotEmpty()) {
            val albumStr = digest.topAlbums.take(3).joinToString(" / ") {
                "${it.albumTitle} - ${it.artistName}(${it.songs}곡, ${it.plays}회)"
            }
            appendLine("상위 앨범: $albumStr")
        }
        if (digest.topGenres.isNotEmpty()) {
            appendLine("로컬 캐시 장르 비중: ${digest.topGenres.joinToString(", ") { "${it.first} ${it.second}%" }}")
        }
        if (digest.topMoods.isNotEmpty()) {
            appendLine("로컬 캐시 무드 분위기 비중: ${digest.topMoods.joinToString(", ") { "${it.first} ${it.second}%" }}")
        }
        if (digest.cachedLyricKeywords.isNotEmpty()) {
            appendLine("가사 해석 캐시 정서 키워드: ${digest.cachedLyricKeywords.joinToString(", ")}")
        }
        if (digest.userTags.isNotEmpty()) {
            appendLine("사용자 직접 태그: ${digest.userTags.joinToString(", ")}")
        }
        if (digest.measuredTraitsCount >= 3 && (digest.avgBpm != null || digest.avgEnergyPct != null)) {
            val parts = mutableListOf<String>()
            digest.avgBpm?.let { parts += "평균 BPM $it" }
            digest.avgEnergyPct?.let { parts += "평균 에너지 ${it}%" }
            appendLine("측정된 음향 특성(${digest.measuredTraitsCount}곡 기준): ${parts.joinToString(", ")}")
        }
    }.trim()

    suspend fun generateReport(
        context: Context,
        http: OkHttpClient,
        digest: ReplayReportDigest,
        forceRefresh: Boolean = false,
    ): Result<AiReplayReport> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        if (!digest.hasEnoughData) {
            return@withContext Result.failure(
                IllegalStateException("분석할 재생 기록이 아직 충분하지 않습니다.")
            )
        }

        val config = AiTranslationConfigStore.getConfig(appCtx)
        if (config.apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("AI API 키가 설정되지 않았습니다.")
            )
        }

        val cacheKeyStr = cacheKey(digest.periodKey, digest.countedScopeKey)
        if (!forceRefresh) {
            getCachedForPeriod(appCtx, digest.periodKey, digest.countedScopeKey)
                ?.takeIf { it.dataFingerprint == digest.dataFingerprint }
                ?.let { return@withContext Result.success(it) }
        }

        if (inFlightLocks.size > 64) {
            inFlightLocks.entries.removeIf { !it.value.isLocked }
        }
        val mutex = inFlightLocks.computeIfAbsent(cacheKeyStr) { Mutex() }
        mutex.withLock {
            if (!forceRefresh) {
                getCachedForPeriod(appCtx, digest.periodKey, digest.countedScopeKey)
                    ?.takeIf { it.dataFingerprint == digest.dataFingerprint }
                    ?.let { return@withLock Result.success(it) }
            }

            val userPrompt = buildCompactPrompt(digest)
            val systemPrompt = """당신은 음악 큐레이터이자 개인화 청취 리포트 에디터입니다.
아래 제공된 사용자의 실제 청취 통계 요약본만을 바탕으로, 세련되고 따뜻한 한국어 개인화 음악 리포트를 작성해 주세요.

반드시 아래 JSON 객체 형식만 반환하세요 (코드블록이나 설명 문장 없이 순수 JSON):
{
  "personaTitle": "사용자의 이 기간 청취 정체성을 함축한 감각적인 칭호 (8~18자, 예: 새벽 1시의 서정적 몰입가)",
  "personaBadge": "짧은 리스너 유형 배지 (4~10자, 예: 심야 반복형, 깊은 탐험가)",
  "headline": "이 기간 음악 생활을 구체적인 아티스트/곡/수치와 함께 압축한 1~2문장 핵심 요약",
  "listeningRhythmInsight": "피크 시간대, 요일/주말 비중, 연속 감상일, 반복도 또는 직전 기간 대비 변화 등 실제 청취 리듬을 흥미롭게 풀어낸 2~3문장",
  "tasteAndMoodInsight": "상위 아티스트·곡·앨범과 함께 제공된 장르·무드·가사 키워드·사용자 태그가 있다면 자연스럽게 엮어낸 취향 분석 2~3문장",
  "highlightMoments": [
    "실제 수치·곡·아티스트에 근거한 인상적인 하이라이트 1 (1문장)",
    "실제 수치·곡·아티스트에 근거한 인상적인 하이라이트 2 (1문장)",
    "실제 수치·곡·아티스트에 근거한 인상적인 하이라이트 3 (1문장)"
  ],
  "keywords": ["키워드1", "키워드2", "키워드3", "키워드4"],
  "closingNote": "다음 플레이리스트가 기대되는 따뜻한 큐레이터의 한 문장 코멘트"
}

엄격한 규칙:
- 입력 요약본에 실제로 존재하는 수치, 곡명, 아티스트명, 시간대, 장르, 무드, 태그만 인용하세요.
- 입력에 없는 장르, 무드, BPM, 계절, 상황, 추측성 개인사는 절대 지어내지 마세요.
- 마크다운 기호(**, ##, - 등)와 이모지 남용은 피하고, 매거진 에디토리얼처럼 담백하고 품격 있는 한국어 존댓말(해요체)로 작성하세요.
- keywords는 '#' 없이 2~8자 한국어/영문 핵심 태그 3~5개로 작성하세요."""

            try {
                val maxTokens = if (config.provider == AiProvider.GEMINI) 2048 else 1400
                val raw = AiLyricsTranslator.generateText(
                    http = http,
                    config = config,
                    systemPrompt = systemPrompt,
                    userContent = userPrompt,
                    temperature = 0.52,
                    maxTokens = maxTokens,
                    jsonOutput = true,
                    jsonObjectMode = true,
                )
                val modelName = config.model.trim().ifBlank {
                    if (config.provider == AiProvider.GEMINI) AiConfig.DEFAULT_GEMINI_MODEL else AiConfig.DEFAULT_OPENAI_MODEL
                }
                val parsed = parseReport(
                    raw = raw,
                    modelLabel = "${config.provider.label} · $modelName",
                    periodKey = digest.periodKey,
                    dataFingerprint = digest.dataFingerprint,
                ) ?: return@withLock Result.failure(IllegalStateException("AI 리포트 응답을 해석하지 못했습니다. 다시 시도해 주세요."))

                saveToCache(appCtx, digest.countedScopeKey, parsed)
                Result.success(parsed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    internal fun parseReport(
        raw: String,
        modelLabel: String,
        periodKey: String,
        dataFingerprint: String,
        now: Long = System.currentTimeMillis(),
    ): AiReplayReport? {
        val obj = AiJsonUtils.parseJsonObjectRobust(raw) ?: return null
        return parseStructuredJson(
            obj = obj,
            modelLabel = modelLabel,
            generatedAt = now,
            periodKey = periodKey,
            dataFingerprint = dataFingerprint,
        )
    }

    private fun parseStructuredJson(
        obj: JSONObject,
        modelLabel: String,
        generatedAt: Long,
        periodKey: String,
        dataFingerprint: String,
    ): AiReplayReport? {
        val personaTitle = obj.optString("personaTitle", "")?.trim().orEmpty()
        val personaBadge = obj.optString("personaBadge", "")?.trim().orEmpty()
        val headline = obj.optString("headline", "")?.trim().orEmpty()
        val rhythm = obj.optString("listeningRhythmInsight", "")?.trim().orEmpty()
        val taste = obj.optString("tasteAndMoodInsight", "")?.trim().orEmpty()
        val closing = obj.optString("closingNote", "")?.trim().orEmpty()

        val highlights = mutableListOf<String>()
        obj.optJSONArray("highlightMoments")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i, "")?.trim()?.takeIf { it.isNotBlank() }?.let { highlights.add(it) }
            }
        }

        val keywords = mutableListOf<String>()
        obj.optJSONArray("keywords")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i, "")?.trim()?.removePrefix("#")?.takeIf { it.isNotBlank() }?.let { keywords.add(it) }
            }
        }

        if (personaTitle.isBlank() && headline.isBlank() && rhythm.isBlank() && taste.isBlank()) {
            return null
        }

        return AiReplayReport(
            personaTitle = personaTitle.ifBlank { "나만의 음악 리포트" },
            personaBadge = personaBadge.ifBlank { "AI 리스너 리포트" },
            headline = headline,
            listeningRhythmInsight = rhythm,
            tasteAndMoodInsight = taste,
            highlightMoments = highlights.take(4),
            keywords = keywords.take(5),
            closingNote = closing,
            modelLabel = modelLabel,
            generatedAt = generatedAt,
            periodKey = periodKey,
            dataFingerprint = dataFingerprint,
        )
    }
}
