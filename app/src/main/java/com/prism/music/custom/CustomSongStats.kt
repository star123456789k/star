package com.prism.music.custom

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.innertube.findAll
import com.prism.music.data.innertube.obj
import com.prism.music.data.innertube.str
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 유튜브 공식 좋아요 수(재생화면 알약 버튼) 및 음원 재생수(아티스트·앨범·빠른 선곡) 조회·영구 캐시·포맷터.
 *
 * - `filesDir/ai_song_stats_cache/stats.json`에 영구 저장되어 앱 재시작 및 백업·복원 시에도 유지됩니다.
 */
object CustomSongStats {

    const val CACHE_DIR_NAME = "ai_song_stats_cache"
    private const val CACHE_FILE = "stats.json"
    private const val MAX_PERSISTED_ENTRIES = 10_000

    data class LikeCountInfo(
        val defaultText: String?,
        val toggledText: String?,
    )

    private val likeCache = ConcurrentHashMap<String, LikeCountInfo>()
    private val playCountCache = ConcurrentHashMap<String, Long>()
    private val topSongsPlaylistIds = ConcurrentHashMap.newKeySet<String>()
    private val playFetchGate = Semaphore(4)
    private val diskLock = Any()

    fun markTopSongsPlaylist(playlistId: String?) {
        val raw = playlistId?.trim()?.takeIf { it.isNotBlank() } ?: return
        topSongsPlaylistIds.add(raw)
        topSongsPlaylistIds.add(raw.removePrefix("VL"))
    }

    fun isTopSongsPlaylist(playlistId: String?): Boolean {
        val raw = playlistId?.trim()?.takeIf { it.isNotBlank() } ?: return false
        return raw in topSongsPlaylistIds || raw.removePrefix("VL") in topSongsPlaylistIds
    }

    @Volatile
    private var diskLoaded = false

    private const val NO_COUNT = -1L

    private fun cacheDir(context: Context): File =
        File(context.applicationContext.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    private fun ensureLoaded(context: Context) {
        if (diskLoaded) return
        synchronized(diskLock) {
            if (diskLoaded) return
            loadFromDiskLocked(context.applicationContext)
            diskLoaded = true
        }
    }

    fun reloadFromDisk(context: Context) {
        synchronized(diskLock) {
            likeCache.clear()
            playCountCache.clear()
            loadFromDiskLocked(context.applicationContext)
            diskLoaded = true
        }
    }

    private fun loadFromDiskLocked(context: Context) {
        runCatching {
            val file = File(cacheDir(context), CACHE_FILE)
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            root.optJSONObject("likes")?.let { likesObj ->
                val keys = likesObj.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val item = likesObj.optJSONObject(id) ?: continue
                    val def = item.optString("d", "").takeIf { it.isNotBlank() }
                    val tog = item.optString("t", "").takeIf { it.isNotBlank() }
                    if (id.isNotBlank()) likeCache[id] = LikeCountInfo(def, tog)
                }
            }
            root.optJSONObject("plays")?.let { playsObj ->
                val keys = playsObj.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val v = playsObj.optLong(id, NO_COUNT)
                    if (id.isNotBlank() && v > 0L) playCountCache[id] = v
                }
            }
        }
    }

    private fun persistToDisk(context: Context) {
        synchronized(diskLock) {
            runCatching {
                val root = JSONObject()
                val likesObj = JSONObject()
                likeCache.entries.toList().takeLast(MAX_PERSISTED_ENTRIES).forEach { (id, info) ->
                    likesObj.put(id, JSONObject().apply {
                        if (info.defaultText != null) put("d", info.defaultText)
                        if (info.toggledText != null) put("t", info.toggledText)
                    })
                }
                val playsObj = JSONObject()
                playCountCache.entries.filter { it.value > 0L }.takeLast(MAX_PERSISTED_ENTRIES).forEach { (id, count) ->
                    playsObj.put(id, count)
                }
                root.put("likes", likesObj)
                root.put("plays", playsObj)
                File(cacheDir(context.applicationContext), CACHE_FILE).writeText(root.toString(), Charsets.UTF_8)
            }
        }
    }

    /** 백업 직전 메모리상의 좋아요·재생수 캐시(seed 포함)를 디스크에 동기화합니다. */
    fun flushToDisk(context: Context) {
        if (!diskLoaded && likeCache.isEmpty() && playCountCache.isEmpty()) return
        ensureLoaded(context)
        if (likeCache.isNotEmpty() || playCountCache.isNotEmpty()) {
            persistToDisk(context)
        }
    }

    fun seedPlayCount(songId: String, plays: Long?) {
        if (plays != null && plays > 0L) {
            playCountCache[songId] = plays
        }
    }

    fun seedPlayCounts(items: List<SongItem>) {
        for (item in items) {
            val p = item.plays
            if (p != null && p > 0L) {
                playCountCache[item.song.id] = p
            }
        }
    }

    fun hasLikeCached(context: Context, videoId: String): Boolean {
        ensureLoaded(context)
        return likeCache.containsKey(videoId)
    }

    fun hasPlayCountCached(context: Context, videoId: String): Boolean {
        ensureLoaded(context)
        val v = playCountCache[videoId]
        return v != null && v > 0L
    }

    /** 유튜브 뮤직 원본과 동일한 형식으로 음원 재생수를 포맷 (예: 908만회 재생, 2.1억회 재생). */
    fun formatPlayCount(count: Long, locale: Locale = Locale.getDefault()): String {
        if (count <= 0L) return ""
        return if (locale.language == "ko") {
            when {
                count >= 100_000_000L -> {
                    val v = count / 100_000_000.0
                    val s = String.format(Locale.US, "%.1f", v).removeSuffix(".0")
                    "${s}억회 재생"
                }
                count >= 100_000L -> "${count / 10_000L}만회 재생"
                count >= 10_000L -> {
                    val v = count / 10_000.0
                    val s = String.format(Locale.US, "%.1f", v).removeSuffix(".0")
                    "${s}만회 재생"
                }
                count >= 1_000L -> {
                    val v = count / 1_000.0
                    val s = String.format(Locale.US, "%.1f", v).removeSuffix(".0")
                    "${s}천회 재생"
                }
                else -> "${count}회 재생"
            }
        } else {
            when {
                count >= 1_000_000_000L -> {
                    val s = String.format(Locale.US, "%.1f", count / 1_000_000_000.0).removeSuffix(".0")
                    "${s}B plays"
                }
                count >= 1_000_000L -> {
                    val s = String.format(Locale.US, "%.1f", count / 1_000_000.0).removeSuffix(".0")
                    "${s}M plays"
                }
                count >= 1_000L -> {
                    val s = String.format(Locale.US, "%.1f", count / 1_000.0).removeSuffix(".0")
                    "${s}K plays"
                }
                else -> "$count plays"
            }
        }
    }

    private fun validCountText(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() && it.any(Char::isDigit) }

    suspend fun fetchLikeCount(innerTube: InnerTube, videoId: String, context: Context? = null): LikeCountInfo? = withContext(Dispatchers.IO) {
        if (context != null) ensureLoaded(context)
        likeCache[videoId]?.let { return@withContext it }
        runCatching {
            val res = innerTube.webPost("next", buildJsonObject { put("videoId", videoId) })
            var defaultText: String? = null
            var toggledText: String? = null

            val seg = res.findAll("segmentedLikeDislikeButtonViewModel").firstOrNull()
            val toggle = seg
                ?.obj("likeButtonViewModel", "likeButtonViewModel", "toggleButtonViewModel", "toggleButtonViewModel")
            if (toggle != null) {
                defaultText = validCountText(toggle.obj("defaultButtonViewModel", "buttonViewModel")?.str("title"))
                toggledText = validCountText(toggle.obj("toggledButtonViewModel", "buttonViewModel")?.str("title"))
            }

            if (defaultText == null && toggledText == null) {
                val factoid = res.findAll("factoidRenderer").firstOrNull { f ->
                    val label = f.obj("label")?.str("simpleText").orEmpty()
                    label.contains("좋아요") || label.contains("Like", ignoreCase = true)
                }
                val fv = validCountText(factoid?.obj("value")?.str("simpleText"))
                defaultText = fv
                toggledText = fv
            }

            val info = LikeCountInfo(defaultText, toggledText)
            likeCache[videoId] = info
            if (context != null) persistToDisk(context)
            info
        }.onFailure { e ->
            if (e is CancellationException) throw e
        }.getOrNull()
    }

    suspend fun fetchPlayCount(ytm: YouTubeMusic, videoId: String, context: Context? = null): Long? = withContext(Dispatchers.IO) {
        if (context != null) ensureLoaded(context)
        val cached = playCountCache[videoId]
        if (cached != null) return@withContext cached.takeIf { it > 0L }
        var succeeded = false
        val fetched = try {
            playFetchGate.withPermit {
                ytm.songFacts(videoId).count.also { succeeded = true }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val valid = fetched?.takeIf { it > 0L }
        if (valid != null) {
            playCountCache[videoId] = valid
            if (context != null) persistToDisk(context)
            return@withContext valid
        }
        if (succeeded) {
            playCountCache[videoId] = NO_COUNT
        }
        null
    }

    /** 재생화면 좋아요 버튼용 유튜브 공식 좋아요 수 (예: "8.6천", "118만"). */
    @Composable
    fun rememberLikeCountText(song: Song, isLiked: Boolean): String? {
        if (song.isLocal || song.isRss) return null
        val c = LocalContainer.current
        val context = LocalContext.current
        val videoId = c.versions.streamedOf(song.id) ?: song.id
        var info by remember(videoId) {
            ensureLoaded(context)
            mutableStateOf(likeCache[videoId])
        }

        LaunchedEffect(videoId) {
            ensureLoaded(context)
            if (likeCache[videoId] != null) {
                info = likeCache[videoId]
                return@LaunchedEffect
            }
            info = fetchLikeCount(c.innerTube, videoId, context)
        }

        val current = info ?: return null
        return if (isLiked) current.toggledText ?: current.defaultText else current.defaultText ?: current.toggledText
    }

    /** 아티스트·앨범·빠른 선곡 곡 행용 음원 재생수 텍스트 (예: "908만회 재생", "2.1억회 재생"). */
    @Composable
    fun rememberPlayCountText(song: Song, knownPlays: Long? = null): String? {
        if (song.isLocal || song.isRss) return null
        val c = LocalContainer.current
        val context = LocalContext.current
        val videoId = c.versions.streamedOf(song.id) ?: song.id

        if (knownPlays != null && knownPlays > 0L) {
            playCountCache[videoId] = knownPlays
        }

        var count by remember(videoId, knownPlays) {
            ensureLoaded(context)
            mutableStateOf(knownPlays?.takeIf { it > 0L } ?: playCountCache[videoId])
        }

        LaunchedEffect(videoId, knownPlays) {
            ensureLoaded(context)
            if (knownPlays != null && knownPlays > 0L) {
                if (playCountCache[videoId] != knownPlays) {
                    playCountCache[videoId] = knownPlays
                    withContext(Dispatchers.IO) { persistToDisk(context) }
                }
                count = knownPlays
                return@LaunchedEffect
            }
            val cached = playCountCache[videoId]
            if (cached != null) {
                count = cached
                return@LaunchedEffect
            }
            count = fetchPlayCount(c.ytm, videoId, context) ?: NO_COUNT
        }

        val valid = count?.takeIf { it > 0L } ?: return null
        return formatPlayCount(valid)
    }
}
