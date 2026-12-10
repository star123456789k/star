package com.prism.music.custom

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.media3.exoplayer.ExoPlayer
import com.prism.music.AppContainer
import com.prism.music.playback.toSong
import com.prism.music.playback.videoModeId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * PlaybackService와 연동되어 재생 중인 곡/뮤직비디오의 SponsorBlock 세그먼트를 조회하고
 * 해당 구간 진입 시 자동으로 건너뛰는 컨트롤러.
 *
 * - 한 곡당 이미 건너뛴 세그먼트 UUID를 기억하여, 사용자가 일부러 되감아 듣는 경우 무한 스킵을 방지합니다.
 * - 건너뛰려는 세그먼트가 곡 끝까지 이어지면 다음 곡으로 자연스럽게 넘깁니다.
 */
class SponsorBlockController(
    private val context: Context,
    private val container: AppContainer,
    private val player: ExoPlayer,
    private val scope: CoroutineScope,
) {
    private var settingsJob: Job? = null
    private var fetchJob: Job? = null
    private var watchJob: Job? = null

    private var activeVideoId: String? = null
    private var activeSegments: List<SponsorSegment> = emptyList()
    private val skippedUuids = HashSet<String>()
    private var lastToast: Toast? = null

    fun start() {
        settingsJob?.cancel()
        settingsJob = scope.launch {
            combine(
                SponsorBlockManager.observeEnabled(context),
                SponsorBlockManager.observeEnabledCategories(context),
            ) { enabled, categories -> enabled to categories }.collect { (enabled, _) ->
                if (!enabled) {
                    clearActive()
                } else {
                    refreshForCurrentMedia(resetSkipped = false)
                }
            }
        }
        refreshForCurrentMedia(resetSkipped = true)
    }

    fun onSongChanged() {
        refreshForCurrentMedia(resetSkipped = true)
    }

    fun onPlaybackChanged() {
        if (!SponsorBlockManager.isEnabled(context)) {
            watchJob?.cancel()
            watchJob = null
            return
        }
        if (player.isPlaying && activeSegments.isNotEmpty()) {
            ensureWatching()
        } else {
            watchJob?.cancel()
            watchJob = null
        }
    }

    fun stop() {
        settingsJob?.cancel()
        settingsJob = null
        clearActive()
        lastToast?.cancel()
        lastToast = null
    }

    private fun clearActive() {
        fetchJob?.cancel()
        fetchJob = null
        watchJob?.cancel()
        watchJob = null
        activeVideoId = null
        activeSegments = emptyList()
        skippedUuids.clear()
    }

    private fun currentTargetVideoId(): String? {
        val item = player.currentMediaItem ?: return null
        val song = item.toSong() ?: return null
        if (song.isLocal || song.isLive) return null
        return item.videoModeId ?: container.versions.streamedOf(song.id) ?: song.id
    }

    private fun refreshForCurrentMedia(resetSkipped: Boolean) {
        if (!SponsorBlockManager.isEnabled(context)) {
            clearActive()
            return
        }
        val videoId = currentTargetVideoId()
        if (videoId.isNullOrBlank()) {
            clearActive()
            return
        }
        if (resetSkipped || videoId != activeVideoId) {
            skippedUuids.clear()
        }
        activeVideoId = videoId
        activeSegments = emptyList()
        watchJob?.cancel()
        watchJob = null

        fetchJob?.cancel()
        fetchJob = scope.launch {
            val segments = SponsorBlockManager.fetchSegments(context, container.http, videoId)
            if (!isActive || activeVideoId != videoId || !SponsorBlockManager.isEnabled(context)) return@launch
            activeSegments = segments
            if (segments.isNotEmpty() && player.isPlaying) {
                ensureWatching()
            }
        }
    }

    private fun ensureWatching() {
        if (watchJob?.isActive == true) return
        watchJob = scope.launch {
            while (isActive && player.isPlaying && activeSegments.isNotEmpty() && SponsorBlockManager.isEnabled(context)) {
                val videoId = activeVideoId
                if (videoId == null || currentTargetVideoId() != videoId) break
                val posMs = player.currentPosition
                val seg = SponsorBlockManager.findActiveSkipSegment(activeSegments, posMs, skippedUuids)
                if (seg != null) {
                    skippedUuids += seg.uuid
                    val durationMs = player.duration
                    val nearEnd = durationMs > 0L && seg.endMs >= durationMs - 600L
                    Log.i("SponsorBlock", "Skipping ${seg.category.apiKey} on $videoId: ${seg.startMs}ms -> ${seg.endMs}ms (nearEnd=$nearEnd)")
                    if (nearEnd && player.hasNextMediaItem()) {
                        player.seekToNextMediaItem()
                    } else {
                        val targetMs = if (durationMs > 0L) seg.endMs.coerceAtMost(durationMs - 100L).coerceAtLeast(0L) else seg.endMs
                        player.seekTo(targetMs)
                    }
                    if (SponsorBlockManager.isShowSkipToastEnabled(context)) {
                        showSkipToast(seg)
                    }
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun showSkipToast(segment: SponsorSegment) {
        runCatching {
            lastToast?.cancel()
            val msg = "SponsorBlock · ${segment.category.labelKo} 건너뜀 (${segment.durationSec}초)"
            lastToast = Toast.makeText(context.applicationContext, msg, Toast.LENGTH_SHORT).also { it.show() }
        }
    }

    companion object {
        private const val POLL_INTERVAL_MS = 250L
    }
}
