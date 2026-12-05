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
                ytm.search(q, SearchFilter.SONGS).items.filterIsInstance<SongItem>().map { it.song }
            }.getOrDefault(emptyList())
            for ((idx, s) in candidates.take(8).withIndex()) {
                val score = scoreSongCandidate(track, s, idx)
                if (score > bestScore) {
                    bestScore = score
                    best = s
                }
            }
            if (best != null && bestScore >= 70) break
        }

        // 곡 검색에서 못 찾은 경우 뮤직비디오 검색 폴백
        if (best == null) {
            val fallback = runCatching {
                ytm.search("${track.title} ${track.artist}".trim(), SearchFilter.VIDEOS).items
                    .filterIsInstance<SongItem>()
                    .firstOrNull()
                    ?.song
            }.getOrNull()
            best = fallback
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
        val picked = candidates.maxByOrNull { c ->
            var sc = 0
            val ct = norm(stripParens(c.title))
            val cs = norm(c.subtitle)
            if (ct == normTitle) sc += 60
            else if (ct.contains(normTitle) || normTitle.contains(ct)) sc += 35
            if (normArtist.isNotBlank() && cs.contains(normArtist)) sc += 30
            sc
        } ?: candidates.firstOrNull()
        picked?.let { resolvedAlbums[album.id] = it }
        picked
    }

    private fun scoreSongCandidate(track: AppleChartSong, candidate: Song, rankIndex: Int): Int {
        var score = 20 - rankIndex * 3
        val targetTitle = norm(stripParens(track.title))
        val candTitle = norm(stripParens(candidate.title))
        val targetArtist = norm(track.artist)
        val candArtist = norm(candidate.artistText)

        if (targetTitle.isNotEmpty() && candTitle == targetTitle) score += 60
        else if (targetTitle.isNotEmpty() && (candTitle.contains(targetTitle) || targetTitle.contains(candTitle))) score += 38

        if (targetArtist.isNotEmpty()) {
            if (candArtist == targetArtist) score += 45
            else if (candArtist.contains(targetArtist) || targetArtist.contains(candArtist)) score += 32
            else {
                val words = track.artist.lowercase(Locale.US).split(Regex("[\\s,&]+")).filter { it.length >= 2 }
                val hits = words.count { w -> candidate.artistText.lowercase(Locale.US).contains(w) }
                score += hits * 14
            }
        }

        if (!candidate.isVideo) score += 14

        // 원곡 제목에 없는 커버/MR/속도조절 버전 페널티
        val origLow = track.title.lowercase(Locale.US)
        val candLow = candidate.title.lowercase(Locale.US)
        val unwanted = listOf("karaoke", "instrumental", "nightcore", "slowed", "sped up", "8d", "cover", "노래방", "반주", "커버")
        for (tag in unwanted) {
            if (tag in candLow && tag !in origLow) score -= 50
        }
        return score
    }

    private fun stripParens(text: String): String =
        text.replace(Regex("\\s*[\\(\\[](?:feat\\.?|ft\\.?|with|ver\\.?|version|remaster|from\\s).*?[\\)\\]]", RegexOption.IGNORE_CASE), "")
            .trim()

    private fun norm(s: String): String =
        s.lowercase(Locale.US).replace(Regex("[^\\p{L}\\p{Nd}]"), "")
}
