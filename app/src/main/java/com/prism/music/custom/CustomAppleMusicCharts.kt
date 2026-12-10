package com.prism.music.custom

import com.prism.music.data.innertube.ChartCountry
import com.prism.music.data.innertube.SearchFilter
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Apple Music 공식 국가별 실시간 차트(Apple Marketing Tools RSS JSON API) 제공자 및
 * YouTube Music 음원 매칭 리졸버.
 *
 * - 순위·메타데이터·아트워크는 Apple Music 공식 실시간 차트에서 불러옵니다.
 * - 사용자가 곡이나 앨범을 선택하면 YouTube Music에서 가장 일치하는 공식 음원/앨범을 찾아 즉시 재생·이동합니다.
 */
object CustomAppleMusicCharts {

    data class AppleChartSong(
        val rank: Int,
        val id: String,
        val title: String,
        val artist: String,
        val artworkUrl: String?,
        val genre: String?,
        val explicit: Boolean,
    )

    data class AppleChartAlbum(
        val rank: Int,
        val id: String,
        val title: String,
        val artist: String,
        val artworkUrl: String?,
        val genre: String?,
    )

    data class AppleChartsPage(
        val countryCode: String,
        val countryName: String,
        val countries: List<ChartCountry>,
        val topSongs: List<AppleChartSong>,
        val topAlbums: List<AppleChartAlbum>,
    )

    private data class CountryDef(val code: String, val ko: String, val en: String)

    private val COUNTRY_DEFS = listOf(
        CountryDef("KR", "대한민국", "South Korea"),
        CountryDef("US", "미국", "United States"),
        CountryDef("JP", "일본", "Japan"),
        CountryDef("GB", "영국", "United Kingdom"),
        CountryDef("TW", "대만", "Taiwan"),
        CountryDef("CA", "캐나다", "Canada"),
        CountryDef("AU", "호주", "Australia"),
        CountryDef("FR", "프랑스", "France"),
        CountryDef("DE", "독일", "Germany"),
        CountryDef("BR", "브라질", "Brazil"),
        CountryDef("MX", "멕시코", "Mexico"),
        CountryDef("ES", "스페인", "Spain"),
        CountryDef("IT", "이탈리아", "Italy"),
        CountryDef("NL", "네덜란드", "Netherlands"),
        CountryDef("SE", "스웨덴", "Sweden"),
        CountryDef("ID", "인도네시아", "Indonesia"),
        CountryDef("PH", "필리핀", "Philippines"),
        CountryDef("TH", "태국", "Thailand"),
        CountryDef("VN", "베트남", "Vietnam"),
        CountryDef("IN", "인도", "India"),
    )

    private const val CACHE_TTL_MS = 10 * 60 * 1000L
    private val chartCache = ConcurrentHashMap<String, Pair<Long, AppleChartsPage>>()
    private val resolvedSongs = ConcurrentHashMap<String, Song>()
    private val resolvedAlbums = ConcurrentHashMap<String, AlbumItem>()

    private fun isKo(): Boolean = Locale.getDefault().language.equals("ko", ignoreCase = true)

    fun countries(): List<ChartCountry> {
        val ko = isKo()
        return COUNTRY_DEFS.map { ChartCountry(it.code, if (ko) it.ko else it.en) }
    }

    fun normalizeCountry(requested: String?): String {
        val upper = requested?.trim()?.uppercase(Locale.US)
        if (!upper.isNullOrBlank() && upper != "ZZ" && COUNTRY_DEFS.any { it.code == upper }) {
            return upper
        }
        val localeCountry = Locale.getDefault().country.uppercase(Locale.US)
        if (COUNTRY_DEFS.any { it.code == localeCountry }) return localeCountry
        return if (isKo()) "KR" else "US"
    }

    suspend fun loadCharts(http: OkHttpClient, countryCode: String?): AppleChartsPage = withContext(Dispatchers.IO) {
        val code = normalizeCountry(countryCode)
        val now = System.currentTimeMillis()
        chartCache[code]?.let { (ts, cached) ->
            if (now - ts < CACHE_TTL_MS && cached.topSongs.isNotEmpty()) return@withContext cached
        }

        val list = countries()
        val def = COUNTRY_DEFS.firstOrNull { it.code == code } ?: COUNTRY_DEFS.first()
        val countryName = if (isKo()) def.ko else def.en

        val (songs, albums) = coroutineScope {
            val songsDef = async {
                fetchSongs(http, code, 100).ifEmpty { fetchSongs(http, code, 50) }
            }
            val albumsDef = async {
                runCatching { fetchAlbums(http, code, 25) }.getOrDefault(emptyList())
            }
            songsDef.await() to albumsDef.await()
        }

        if (songs.isEmpty() && albums.isEmpty()) {
            throw IOException("Apple Music 차트를 불러오지 못했습니다 ($countryName)")
        }

        AppleChartsPage(
            countryCode = code,
            countryName = countryName,
            countries = list,
            topSongs = songs,
            topAlbums = albums,
        ).also { chartCache[code] = now to it }
    }

    private fun fetchJson(http: OkHttpClient, url: String): JSONObject? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .header("Accept", "application/json")
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) null else JSONObject(body)
            }
        }.getOrNull()
    }

    private fun upgradeArtwork(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return raw.replace("100x100bb", "600x600bb")
            .replace("200x200bb", "600x600bb")
    }

    private fun fetchSongs(http: OkHttpClient, countryCode: String, limit: Int): List<AppleChartSong> {
        val cc = countryCode.lowercase(Locale.US)
        val root = fetchJson(http, "https://rss.marketingtools.apple.com/api/v2/$cc/music/most-played/$limit/songs.json")
            ?: return emptyList()
        val results = root.optJSONObject("feed")?.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<AppleChartSong>(results.length())
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val name = item.optString("name", "").trim()
            val artist = item.optString("artistName", "").trim()
            val id = item.optString("id", "").ifBlank { "$cc-s-$i" }
            if (name.isEmpty()) continue
            val genres = item.optJSONArray("genres")
            val primaryGenre = if (genres != null && genres.length() > 0) {
                genres.optJSONObject(0)?.optString("name")?.takeIf { it.isNotBlank() }
            } else null
            val advisory = item.optString("contentAdvisoryRating", "")
            out += AppleChartSong(
                rank = out.size + 1,
                id = id,
                title = name,
                artist = artist,
                artworkUrl = upgradeArtwork(item.optString("artworkUrl100", "").takeIf { it.isNotBlank() }),
                genre = primaryGenre,
                explicit = advisory.startsWith("Expl", ignoreCase = true),
            )
        }
        return out
    }

    private fun fetchAlbums(http: OkHttpClient, countryCode: String, limit: Int): List<AppleChartAlbum> {
        val cc = countryCode.lowercase(Locale.US)
        val root = fetchJson(http, "https://rss.marketingtools.apple.com/api/v2/$cc/music/most-played/$limit/albums.json")
            ?: return emptyList()
        val results = root.optJSONObject("feed")?.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<AppleChartAlbum>(results.length())
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val name = item.optString("name", "").trim()
            val artist = item.optString("artistName", "").trim()
            val id = item.optString("id", "").ifBlank { "$cc-a-$i" }
            if (name.isEmpty()) continue
            val genres = item.optJSONArray("genres")
            val primaryGenre = if (genres != null && genres.length() > 0) {
                genres.optJSONObject(0)?.optString("name")?.takeIf { it.isNotBlank() }
            } else null
            out += AppleChartAlbum(
                rank = out.size + 1,
                id = id,
                title = name,
                artist = artist,
                artworkUrl = upgradeArtwork(item.optString("artworkUrl100", "").takeIf { it.isNotBlank() }),
                genre = primaryGenre,
            )
        }
        return out
    }

    /** Apple Music 차트 곡을 YouTube Music 공식 음원([Song])으로 매칭합니다. */
    suspend fun resolveToYouTubeSong(ytm: YouTubeMusic, track: AppleChartSong): Song? = withContext(Dispatchers.IO) {
        resolvedSongs[track.id]?.let { return@withContext it }

        val cleanTrackTitle = stripParens(track.title)
        val primaryArtist = track.artist.split("&", ",", "feat.", "Feat.", "x ", "X ").firstOrNull()?.trim().orEmpty()
        val queries = listOf(
            "${track.title} ${track.artist}".trim(),
            "$cleanTrackTitle $primaryArtist".trim(),
        ).distinct().filter { it.isNotBlank() }

        var best: Song? = null
        var bestScore = Int.MIN_VALUE

        for (q in queries) {
            val candidates = runCatching {
                ytm.search(q, SearchFilter.SONGS).items.filterIsInstance<SongItem>()
            }.getOrDefault(emptyList())
            for ((idx, item) in candidates.take(10).withIndex()) {
                val score = scoreSongCandidate(track, item.song, item.plays, idx)
                if (score > bestScore) {
                    bestScore = score
                    best = item.song
                }
            }
            if (best != null && bestScore >= 95) break
        }

        // 곡 검색에서 적절한 후보를 못 찾은 경우 뮤직비디오 검색 후보도 동일하게 점수화해 선택
        if (best == null || bestScore < 35) {
            val videoCandidates = runCatching {
                ytm.search("${track.title} ${track.artist}".trim(), SearchFilter.VIDEOS).items
                    .filterIsInstance<SongItem>()
            }.getOrDefault(emptyList())
            for ((idx, item) in videoCandidates.take(8).withIndex()) {
                val score = scoreSongCandidate(track, item.song, item.plays, idx)
                if (score > bestScore) {
                    bestScore = score
                    best = item.song
                }
            }
        }

        best?.let { resolvedSongs[track.id] = it }
        best
    }

    /** Apple Music 차트 앨범을 YouTube Music 앨범([AlbumItem])으로 매칭합니다. */
    suspend fun resolveToYouTubeAlbum(ytm: YouTubeMusic, album: AppleChartAlbum): AlbumItem? = withContext(Dispatchers.IO) {
        resolvedAlbums[album.id]?.let { return@withContext it }
        val q = "${stripParens(album.title)} ${album.artist}".trim()
        val candidates = runCatching {
            ytm.search(q, SearchFilter.ALBUMS).items.filterIsInstance<AlbumItem>()
        }.getOrDefault(emptyList())
        val normTitle = norm(stripParens(album.title))
        val normArtist = norm(album.artist)
        val picked = candidates.withIndex().maxByOrNull { (idx, c) ->
            var sc = (10 - idx * 2).coerceAtLeast(0)
            val ct = norm(stripParens(c.title))
            val cs = norm(c.subtitle)
            if (normTitle.isNotEmpty() && ct == normTitle) sc += 65
            else if (normTitle.isNotEmpty() && (ct.contains(normTitle) || normTitle.contains(ct))) sc += 38
            if (normArtist.isNotBlank() && cs.contains(normArtist)) sc += 35
            sc
        }?.value ?: candidates.firstOrNull()
        picked?.let { resolvedAlbums[album.id] = it }
        picked
    }

    private fun scoreSongCandidate(
        track: AppleChartSong,
        candidate: Song,
        plays: Long?,
        rankIndex: Int,
    ): Int = scoreYouTubeMatchCandidate(
        targetTitle = track.title,
        targetArtist = track.artist,
        targetExplicit = track.explicit,
        targetDurationSec = null,
        candidateTitle = candidate.title,
        candidateArtist = candidate.artistText,
        candidateDurationSec = candidate.durationSec,
        candidateIsVideo = candidate.isVideo,
        candidateHasAlbum = candidate.album != null,
        candidateExplicit = candidate.explicit,
        candidatePlays = plays,
        rankIndex = rankIndex,
    )

    private val UNWANTED_VARIANT_TOKENS = listOf(
        "karaoke", "instrumental", "nightcore", "slowed", "sped up", "8d",
        "cover", "live", "remix", "acoustic", "piano ver", "concert", "fancam",
        "mr", "off vocal", "1 hour", "1시간", "노래방", "반주", "커버",
        "라이브", "직캠", "피아노", "리믹스", "어쿠스틱", "떼창", "inst.",
    )

    private val ASCII_BOUNDARY_VARIANTS = setOf(
        "mr", "8d", "live", "cover", "remix", "acoustic", "concert", "fancam", "karaoke", "nightcore",
    )

    private fun containsVariantToken(haystackLower: String, token: String): Boolean {
        if (token in ASCII_BOUNDARY_VARIANTS) {
            return Regex("(?<![a-z0-9])${Regex.escape(token)}(?![a-z0-9])").containsMatchIn(haystackLower)
        }
        return token in haystackLower
    }

    /**
     * Apple Music 차트 곡과 YouTube Music 검색 후보 간의 적합도 점수를 계산합니다.
     * - 제목/아티스트 정규화 일치도, 공식 음원/Topic 채널/앨범 메타데이터 여부, 재생 길이 오차(±5초 우대),
     *   원곡에 없는 커버·라이브·노래방·MR·리믹스·배속 변형 페널티를 종합 평가합니다.
     */
    internal fun scoreYouTubeMatchCandidate(
        targetTitle: String,
        targetArtist: String,
        targetExplicit: Boolean = false,
        targetDurationSec: Int? = null,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationSec: Int = 0,
        candidateIsVideo: Boolean = false,
        candidateHasAlbum: Boolean = false,
        candidateExplicit: Boolean = false,
        candidatePlays: Long? = null,
        rankIndex: Int = 0,
    ): Int {
        var score = (18 - rankIndex * 2).coerceAtLeast(0)
        val normTargetTitle = norm(stripParens(targetTitle))
        val normCandTitle = norm(stripParens(candidateTitle))
        val normTargetArtist = norm(targetArtist)
        val normCandArtist = norm(candidateArtist)

        // 1. 제목 일치도
        if (normTargetTitle.isNotEmpty() && normCandTitle == normTargetTitle) {
            score += 65
        } else if (normTargetTitle.isNotEmpty() && (normCandTitle.contains(normTargetTitle) || normTargetTitle.contains(normCandTitle))) {
            score += 40
        } else if (normTargetTitle.isNotEmpty()) {
            val targetWords = stripParens(targetTitle).lowercase(Locale.US)
                .split(Regex("[\\s\\-_,/&()\\[\\]]+")).filter { it.length >= 2 }.distinct()
            val candLowForWords = candidateTitle.lowercase(Locale.US)
            val wordHits = targetWords.count { w -> candLowForWords.contains(w) }
            score += (wordHits * 12).coerceAtMost(30)
        }

        // 2. 아티스트 일치도
        if (normTargetArtist.isNotEmpty()) {
            if (normCandArtist == normTargetArtist) {
                score += 48
            } else if (normCandArtist.contains(normTargetArtist) || normTargetArtist.contains(normCandArtist)) {
                score += 34
            } else {
                val words = targetArtist.lowercase(Locale.US)
                    .split(Regex("[\\s,&]+")).filter { it.length >= 2 }.distinct()
                val candArtistLow = candidateArtist.lowercase(Locale.US)
                val hits = words.count { w -> candArtistLow.contains(w) }
                score += (hits * 15).coerceAtMost(30)
            }
        }

        // 3. 공식 음원·채널·앨범·재생수 보너스
        if (!candidateIsVideo) score += 18
        if (candidateHasAlbum) score += 12

        val candArtistLow = candidateArtist.lowercase(Locale.US)
        if ("- topic" in candArtistLow || "official" in candArtistLow || "vevo" in candArtistLow) {
            score += 14
        }
        if (targetExplicit && candidateExplicit) score += 6
        if (candidatePlays != null) {
            if (candidatePlays >= 1_000_000L) score += 8
            else if (candidatePlays >= 100_000L) score += 4
        }

        // 4. 재생 길이 검증 (기준 길이가 있으면 ±5초 우대, >20초 페널티 / 기준 없으면 쇼츠·1시간 루프 페널티)
        if (targetDurationSec != null && targetDurationSec > 0 && candidateDurationSec > 0) {
            val delta = kotlin.math.abs(candidateDurationSec - targetDurationSec)
            score += when {
                delta <= 5 -> 26
                delta <= 12 -> 14
                delta > 45 -> -65
                delta > 20 -> -35
                else -> 0
            }
        } else if (candidateDurationSec > 0) {
            if (candidateDurationSec < 45) score -= 45
            else if (candidateDurationSec > 720) score -= 45
        }

        // 5. 원곡에 없는 변형(커버/라이브/노래방/MR/속도조절/리믹스 등) 페널티
        // 반대로 원곡 제목 자체가 해당 변형(예: Live, Remix)을 명시한 경우 우대
        val origLow = targetTitle.lowercase(Locale.US)
        val candLow = candidateTitle.lowercase(Locale.US)
        for (tag in UNWANTED_VARIANT_TOKENS) {
            val inTarget = containsVariantToken(origLow, tag)
            val inCandTitle = containsVariantToken(candLow, tag)
            val inCandArtist = containsVariantToken(candArtistLow, tag)
            if (inTarget) {
                if (inCandTitle) score += 14
            } else {
                if (inCandTitle) score -= 55
                else if (inCandArtist) score -= 35
            }
        }

        return score
    }

    private fun stripParens(text: String): String =
        text.replace(Regex("\\s*[\\(\\[](?:feat\\.?|ft\\.?|with|ver\\.?|version|remaster|from\\s).*?[\\)\\]]", RegexOption.IGNORE_CASE), "")
            .trim()

    private fun norm(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^\\p{L}\\p{Nd}]"), "")
}
