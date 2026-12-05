package com.prism.music.custom

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.prism.music.data.innertube.InnerTube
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
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 유튜브 공식 좋아요 수(재생화면 알약 버튼) 및 음원 재생수(아티스트 화면) 조회·캐시·포맷터.
 */
object CustomSongStats {

    data class LikeCountInfo(
        val defaultText: String?,
        val toggledText: String?,
    )

    private val likeCache = ConcurrentHashMap<String, LikeCountInfo>()
    private val playCountCache = ConcurrentHashMap<String, Long>()
    private val playFetchGate = Semaphore(4)

    private const val NO_COUNT = -1L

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

    suspend fun fetchLikeCount(innerTube: InnerTube, videoId: String): LikeCountInfo? = withContext(Dispatchers.IO) {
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
            info
        }.onFailure { e ->
            if (e is CancellationException) throw e
        }.getOrNull()
    }

    /** 재생화면 좋아요 버튼용 유튜브 공식 좋아요 수 (예: "8.6천", "118만"). */
    @Composable
    fun rememberLikeCountText(song: Song, isLiked: Boolean): String? {
        if (song.isLocal || song.isRss) return null
        val c = LocalContainer.current
        val videoId = c.versions.streamedOf(song.id) ?: song.id
        var info by remember(videoId) { mutableStateOf(likeCache[videoId]) }

        LaunchedEffect(videoId) {
            if (likeCache[videoId] != null) {
                info = likeCache[videoId]
                return@LaunchedEffect
            }
            info = fetchLikeCount(c.innerTube, videoId)
        }

        val current = info ?: return null
        return if (isLiked) current.toggledText ?: current.defaultText else current.defaultText ?: current.toggledText
    }

    /** 아티스트 화면 곡 행용 음원 재생수 텍스트 (예: "908만회 재생", "2.1억회 재생"). */
    @Composable
    fun rememberPlayCountText(song: Song, knownPlays: Long? = null): String? {
        if (song.isLocal || song.isRss) return null
        val c = LocalContainer.current
        val videoId = c.versions.streamedOf(song.id) ?: song.id

        if (knownPlays != null && knownPlays > 0L) {
            playCountCache[videoId] = knownPlays
        }

        var count by remember(videoId, knownPlays) {
            mutableStateOf(knownPlays?.takeIf { it > 0L } ?: playCountCache[videoId])
        }

        LaunchedEffect(videoId, knownPlays) {
            if (knownPlays != null && knownPlays > 0L) {
                count = knownPlays
                return@LaunchedEffect
            }
            val cached = playCountCache[videoId]
            if (cached != null) {
                count = cached
                return@LaunchedEffect
            }
            val fetched = try {
                playFetchGate.withPermit {
                    withContext(Dispatchers.IO) {
                        c.ytm.songFacts(videoId).count
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val resolved = fetched?.takeIf { it > 0L } ?: NO_COUNT
            playCountCache[videoId] = resolved
            count = resolved
        }

        val valid = count?.takeIf { it > 0L } ?: return null
        return formatPlayCount(valid)
    }
}
