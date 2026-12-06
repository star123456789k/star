package com.prism.music.custom

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.media3.common.Player
import androidx.palette.graphics.Palette
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.prism.music.AppContainer
import com.prism.music.PrismActivity
import com.prism.music.data.lyrics.Lyrics
import com.prism.music.data.lyrics.LyricsTranslator
import com.prism.music.data.model.Song
import com.prism.music.data.model.hiRes
import com.prism.music.playback.CarLyricsCard
import com.prism.music.playback.ReactiveAudioEngine
import com.prism.music.playback.ReactiveAudioFrame
import com.prism.music.playback.toSong
import com.prism.music.ui.player.defaultTranslateTarget
import com.prism.music.ui.tv.TvDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * PlaybackService에서 실행되는 다이나믹 아일랜드 상단 플로팅 가사 컨트롤러.
 *
 * - 다른 앱 사용 시 상단 상태바에 자연스럽게 연결되는 플로팅 가사/번역 캡슐을 표시
 * - 앱이 전면(visible)에 있을 때는 기본적으로 자동 숨김 (설정에서 "앱 안에서도 표시" 가능)
 * - 화면 꺼짐 / 잠금화면 / TV 환경에서는 자동으로 멈춰 배터리 소모를 최소화
 * - 기존 AI/Google 번역 캐시(CustomTranslationManager)와 LyricsRepository를 그대로 재사용
 */
class FloatingLyricsController(
    private val context: Context,
    private val c: AppContainer,
    private val player: Player,
    private val scope: CoroutineScope,
    private val onStateChanged: () -> Unit = {},
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    private var configJob: Job? = null
    private var visibleJob: Job? = null
    private var permissionJob: Job? = null
    private var translateSettingJob: Job? = null
    private var loadJob: Job? = null
    private var translateJob: Job? = null
    private var tickJob: Job? = null
    private var audioJob: Job? = null
    private var pauseHideJob: Job? = null

    private var overlayView: FloatingLyricsOverlayView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var receiverRegistered = false
    private var audioAcquired = false
    private val audioFrame = ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT)
    private var currentAccentColor: Int = DEFAULT_ACCENT_COLOR

    private var config = FloatingLyricsSettings.get(context)
    private var appVisible = c.visible.value
    private var screenInteractive = true
    private var pausedHidden = false
    private var tempHiddenSongId: String? = null

    private var currentSongId: String? = null
    private var currentSong: Song? = null
    private var currentLyrics: Lyrics? = null
    private var currentTranslation: LyricsTranslator.Translation? = null
    private var currentArtwork: Bitmap? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    updateVisibility()
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenInteractive = true
                    updateVisibility()
                }
            }
        }
    }

    fun start() {
        if (TvDevice.isTv(context)) return
        screenInteractive = power?.isInteractive != false
        registerScreenReceiver()

        configJob = scope.launch(Dispatchers.Main) {
            FloatingLyricsSettings.observe(context).collect { next ->
                val prev = config
                config = next
                if (next.enabled && !prev.enabled) {
                    tempHiddenSongId = null
                    pausedHidden = false
                }
                if (next.showTranslation && !prev.showTranslation && currentLyrics != null) {
                    currentSong?.let { song -> currentLyrics?.let { startTranslation(song, it) } }
                }
                if (next.enabled != prev.enabled || next.showMediaButton != prev.showMediaButton) {
                    onStateChanged()
                }
                syncNotification()
                updateVisibility(forceRelayout = true)
            }
        }

        visibleJob = scope.launch(Dispatchers.Main) {
            c.visible.collect { visible ->
                appVisible = visible
                updateVisibility()
            }
        }

        permissionJob = scope.launch(Dispatchers.Main) {
            FloatingLyricsSettings.permissionPulse.collect {
                syncNotification()
                onStateChanged()
                updateVisibility(forceRelayout = true)
            }
        }

        AiTranslationConfigStore.init(context)
        translateSettingJob = scope.launch(Dispatchers.Main) {
            combine(
                c.settings.flow.map { it.lyrics.translateTo }.distinctUntilChanged(),
                AiTranslationConfigStore.engineFlow,
                AiTranslationConfigStore.configFlow,
                CustomTranslationManager.lyricsRetranslateFlow,
            ) { targetLang, engine, aiCfg, retranslateVer ->
                arrayOf<Any>(targetLang, engine, aiCfg, retranslateVer).contentHashCode()
            }.distinctUntilChanged().drop(1).collectLatest {
                delay(250L)
                val song = currentSong
                val lyrics = currentLyrics
                if (config.enabled && config.showTranslation && song != null && lyrics != null) {
                    startTranslation(song, lyrics)
                }
            }
        }

        onSongChanged()
        onPlaybackChanged()
    }

    fun stop() {
        configJob?.cancel()
        visibleJob?.cancel()
        permissionJob?.cancel()
        translateSettingJob?.cancel()
        loadJob?.cancel()
        translateJob?.cancel()
        tickJob?.cancel()
        stopAudioReactiveLoop()
        pauseHideJob?.cancel()
        unregisterScreenReceiver()
        detachOverlay()
        FloatingLyricsNotification.cancel(context)
        currentSongId = null
        currentSong = null
        currentLyrics = null
        currentTranslation = null
        currentArtwork = null
    }

    fun onSongChanged() {
        if (TvDevice.isTv(context)) return
        val song = player.currentMediaItem?.toSong()
        if (song == null) {
            currentSongId = null
            currentSong = null
            currentLyrics = null
            currentTranslation = null
            currentArtwork = null
            loadJob?.cancel()
            translateJob?.cancel()
            syncNotification()
            updateVisibility()
            return
        }
        if (song.id == currentSongId) {
            syncNotification()
            updateVisibility()
            return
        }

        // 곡이 바뀌면 임시 숨김 해제
        if (tempHiddenSongId != null && tempHiddenSongId != song.id) {
            tempHiddenSongId = null
        }

        currentSongId = song.id
        currentSong = song
        currentLyrics = null
        currentTranslation = null
        currentArtwork = null
        currentAccentColor = DEFAULT_ACCENT_COLOR

        overlayView?.setSongMeta(song.title, song.artistText)
        overlayView?.setArtwork(null)
        overlayView?.setAccentColor(currentAccentColor)
        overlayView?.updateLyric("♪ ${song.title}", song.artistText, isFallbackTitle = true)

        loadJob?.cancel()
        translateJob?.cancel()
        if (config.enabled) {
            loadSongResources(song)
        }
        syncNotification()
        updateVisibility()
    }

    private fun syncNotification() {
        if (TvDevice.isTv(context)) return
        FloatingLyricsNotification.sync(
            context = context,
            config = config,
            songTitle = currentSong?.title,
            hasSong = currentSong != null && player.mediaItemCount > 0,
        )
    }

    fun onPlaybackChanged() {
        if (TvDevice.isTv(context)) return
        val playing = player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
        overlayView?.setPlaying(playing)
        syncAudioReactiveLoop()

        pauseHideJob?.cancel()
        if (playing) {
            pausedHidden = false
            updateVisibility()
        } else if (config.hideWhenPaused) {
            pauseHideJob = scope.launch(Dispatchers.Main) {
                delay(3000L)
                if (!player.isPlaying) {
                    pausedHidden = true
                    updateVisibility()
                }
            }
        } else {
            pausedHidden = false
            updateVisibility()
        }
    }

    private fun loadSongResources(song: Song) {
        loadJob?.cancel()
        loadJob = scope.launch(Dispatchers.Main) {
            // 1. 앨범 아트 로드 & 오디오 반응형 테두리 강조색 추출
            launch {
                val bmp = withContext(Dispatchers.IO) { fetchArtwork(song.thumbnail) }
                val accent = withContext(Dispatchers.Default) { extractAccentColor(bmp) }
                if (currentSongId == song.id) {
                    currentArtwork = bmp
                    currentAccentColor = accent
                    overlayView?.setArtwork(bmp)
                    overlayView?.setAccentColor(accent)
                }
            }

            // 2. 싱크 가사 로드 (에피소드 제외)
            if (song.isEpisode) return@launch
            val fetched = withContext(Dispatchers.IO) {
                runCatching { c.lyrics.auto(song) }.getOrNull()
            }
            if (currentSongId != song.id) return@launch
            val synced = fetched?.takeIf { it.synced && it.lines.any { line -> line.timeMs >= 0 } }
            currentLyrics = synced
            if (synced != null) {
                tickOnce()
                if (config.showTranslation) {
                    startTranslation(song, synced)
                }
            }
        }
    }

    private fun startTranslation(song: Song, lyrics: Lyrics) {
        translateJob?.cancel()
        val lines = lyrics.lines
        if (lines.isEmpty()) return

        val texts = lines.map { l ->
            if (l.isGap || (l.text.startsWith("[") && l.text.endsWith("]"))) "" else l.text
        }
        if (texts.all { it.isBlank() }) return

        val targetLang = c.settings.current.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
        translateJob = scope.launch(Dispatchers.Main) {
            val result = withContext(Dispatchers.IO) {
                try {
                    if (CustomTranslationManager.isAiTranslationEnabled(context)) {
                        CustomTranslationManager.translate(
                            context = context,
                            http = c.http,
                            songId = song.id,
                            lines = texts,
                            targetLang = targetLang,
                            fallback = { CustomTranslationManager.translateWithGoogleRepair(c.translator, texts, targetLang) }
                        )
                    } else {
                        CustomTranslationManager.translateWithGoogleRepair(c.translator, texts, targetLang)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Floating lyrics translation failed for ${song.id}: $e")
                    null
                }
            }
            if (currentSongId == song.id && result != null) {
                currentTranslation = result
                tickOnce()
            }
        }
    }

    private suspend fun fetchArtwork(thumbnail: String?): Bitmap? {
        val url = hiRes(thumbnail, 128) ?: return null
        return runCatching {
            val req = ImageRequest.Builder(context)
                .data(url)
                .size(96)
                .allowHardware(false)
                .build()
            (context.imageLoader.execute(req) as? SuccessResult)?.image?.toBitmap()
        }.getOrNull()
    }

    private fun shouldShowOverlay(): Boolean {
        if (TvDevice.isTv(context)) return false
        if (!config.enabled) return false
        if (!FloatingLyricsSettings.canDrawOverlays(context)) return false
        if (!screenInteractive) return false
        if (keyguard?.isKeyguardLocked == true) return false
        if (!config.showInApp && appVisible) return false
        val song = currentSong ?: return false
        if (tempHiddenSongId == song.id) return false
        if (config.hideWhenPaused && pausedHidden && !player.isPlaying) return false
        return player.mediaItemCount > 0
    }

    private fun updateVisibility(forceRelayout: Boolean = false) {
        val show = shouldShowOverlay()
        if (!show) {
            tickJob?.cancel()
            tickJob = null
            stopAudioReactiveLoop()
            detachOverlay()
            return
        }

        val song = currentSong
        if (song != null && currentLyrics == null && loadJob?.isActive != true) {
            loadSongResources(song)
        }

        if (overlayView == null) {
            attachOverlay()
        } else if (forceRelayout) {
            applyLayoutUpdate()
        }

        startTickerIfNeeded()
        syncAudioReactiveLoop()
        tickOnce()
    }

    private fun attachOverlay() {
        val manager = wm ?: return
        if (!FloatingLyricsSettings.canDrawOverlays(context)) return

        val view = FloatingLyricsOverlayView(
            context = context,
            onPrev = {
                if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem() else player.seekTo(0L)
            },
            onPlayPause = {
                if (player.isPlaying) player.pause() else player.play()
            },
            onNext = {
                if (player.hasNextMediaItem()) player.seekToNextMediaItem()
            },
            onOpenApp = {
                runCatching {
                    context.startActivity(
                        Intent(context, PrismActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                }
            },
            onTempHide = {
                tempHiddenSongId = currentSongId
                updateVisibility()
                Toast.makeText(context, "플로팅 가사를 잠시 숨겼습니다 (다음 곡에서 다시 표시)", Toast.LENGTH_SHORT).show()
            },
            onConfigChanged = {
                applyLayoutUpdate()
            },
        )

        val params = buildLayoutParams()
        val cutoutPx = topCutoutHeightPx()
        view.applyConfig(config, cutoutPx)
        currentSong?.let { s ->
            view.setSongMeta(s.title, s.artistText)
            view.updateLyric("♪ ${s.title}", s.artistText, isFallbackTitle = true)
        }
        view.setArtwork(currentArtwork)
        view.setAccentColor(currentAccentColor)
        view.setPlaying(player.isPlaying)

        try {
            manager.addView(view, params)
            overlayView = view
            layoutParams = params
        } catch (e: Exception) {
            Log.w(TAG, "Failed to attach floating lyrics overlay: $e")
            view.onDetached()
        }
    }

    private fun applyLayoutUpdate() {
        val manager = wm ?: return
        val view = overlayView ?: return
        val params = buildLayoutParams()
        val cutoutPx = topCutoutHeightPx()
        view.applyConfig(config, cutoutPx)
        try {
            manager.updateViewLayout(view, params)
            layoutParams = params
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update floating lyrics layout: $e")
        }
    }

    private fun detachOverlay() {
        val view = overlayView ?: return
        overlayView = null
        layoutParams = null
        view.onDetached()
        runCatching { wm?.removeViewImmediate(view) }
    }

    private fun buildLayoutParams(): WindowManager.LayoutParams {
        val dm = context.resources.displayMetrics
        val density = dm.density
        val maxIslandWidthPx = (480f * density).roundToInt().coerceAtMost(dm.widthPixels)
        val widthPx = (dm.widthPixels * config.widthPercent.coerceIn(FloatingLyricsConfig.WIDTH_RANGE)).roundToInt()
            .coerceIn((200f * density).roundToInt().coerceAtMost(maxIslandWidthPx), maxIslandWidthPx)

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (config.touchThrough) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        val yPosPx = if (config.style == FloatingIslandStyle.NOTCH_CONNECTED) {
            (config.topOffsetDp * density).roundToInt()
        } else {
            val baseCapsuleTop = (topCutoutHeightPx().coerceAtLeast((6f * density).roundToInt()))
            baseCapsuleTop + (config.topOffsetDp * density).roundToInt()
        }

        return WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = yPosPx
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun topCutoutHeightPx(): Int {
        val density = context.resources.displayMetrics.density
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cutoutTop = runCatching {
                wm?.currentWindowMetrics?.windowInsets?.displayCutout?.boundingRectTop?.height() ?: 0
            }.getOrDefault(0)
            if (cutoutTop > 0) {
                return cutoutTop + (2f * density).roundToInt()
            }
        }
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarPx = if (resId > 0) context.resources.getDimensionPixelSize(resId) else (28f * density).roundToInt()
        return statusBarPx.coerceIn((20f * density).roundToInt(), (44f * density).roundToInt())
    }

    private fun startTickerIfNeeded() {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                runCatching { tickOnce() }
                delay(if (player.isPlaying) 140L else 600L)
            }
        }
    }

    private fun syncAudioReactiveLoop() {
        val needAudio = overlayView != null &&
            config.audioReactiveBorder &&
            player.isPlaying &&
            screenInteractive &&
            currentSongId != null
        if (!needAudio) {
            stopAudioReactiveLoop()
            return
        }
        if (!audioAcquired) {
            ReactiveAudioEngine.acquire()
            audioAcquired = true
        }
        if (audioJob?.isActive == true) return
        audioJob = scope.launch(Dispatchers.Main) {
            var smoothRms = 0f
            var smoothBass = 0f
            var smoothMid = 0f
            while (isActive) {
                val view = overlayView
                val songId = currentSongId
                if (view == null || songId == null || !config.audioReactiveBorder || !player.isPlaying) {
                    break
                }
                val matched = ReactiveAudioEngine.sampleAt(player.currentPosition, songId.hashCode(), audioFrame)
                if (!matched) audioFrame.decay(0.033f)

                smoothRms += (audioFrame.rmsEnergy - smoothRms) * 0.25f
                smoothBass += (audioFrame.bassImpact - smoothBass) * 0.42f
                smoothMid += (audioFrame.midHighEnergy - smoothMid) * 0.30f

                val bands = audioFrame.bands
                val lowB = ((bands.getOrNull(2) ?: 0f) + (bands.getOrNull(5) ?: 0f)) * 0.5f
                val midB = ((bands.getOrNull(14) ?: 0f) + (bands.getOrNull(18) ?: 0f)) * 0.5f
                val highB = ((bands.getOrNull(26) ?: 0f) + (bands.getOrNull(31) ?: 0f)) * 0.5f

                view.updateAudioPulse(smoothRms, smoothBass, smoothMid, lowB, midB, highB)
                delay(33L)
            }
            stopAudioReactiveLoop()
        }
    }

    private fun stopAudioReactiveLoop() {
        audioJob?.cancel()
        audioJob = null
        if (audioAcquired) {
            audioAcquired = false
            ReactiveAudioEngine.release()
        }
        audioFrame.clear()
        overlayView?.clearAudioPulse()
    }

    private fun extractAccentColor(bmp: Bitmap?): Int {
        if (bmp == null || bmp.isRecycled) return DEFAULT_ACCENT_COLOR
        return runCatching {
            val palette = Palette.from(bmp).maximumColorCount(12).clearFilters().generate()
            val rgb = palette.vibrantSwatch?.rgb
                ?: palette.lightVibrantSwatch?.rgb
                ?: palette.dominantSwatch?.rgb
                ?: return@runCatching DEFAULT_ACCENT_COLOR
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(rgb, hsl)
            hsl[1] = (hsl[1] * 1.18f).coerceIn(0.45f, 0.92f)
            hsl[2] = hsl[2].coerceIn(0.56f, 0.78f)
            ColorUtils.HSLToColor(hsl)
        }.getOrDefault(DEFAULT_ACCENT_COLOR)
    }

    private fun tickOnce() {
        val view = overlayView ?: return
        val song = currentSong ?: return
        val lyrics = currentLyrics
        if (lyrics == null || player.currentMediaItem?.mediaId != song.id) {
            view.updateLyric("♪ ${song.title}", song.artistText, isFallbackTitle = true)
            return
        }

        val lines = lyrics.lines
        val pos = c.player.lyricPosition
        val idx = CarLyricsCard.lineAt(lines, pos)
        val line = lines.getOrNull(idx)

        val isLongSilence = if (line != null && line.endMs > 0) {
            val next = lines.drop(idx + 1).firstOrNull { !it.isGap && it.text.isNotBlank() }
            pos > line.endMs + 2_200L && (next == null || next.timeMs - pos > 3_000L)
        } else {
            false
        }

        if (line == null || line.isGap || line.text.isBlank() || isLongSilence) {
            view.updateLyric("♪ ${song.title}", song.artistText, isFallbackTitle = true)
            return
        }

        val origText = line.text.trim()
        val transText = if (config.showTranslation) {
            currentTranslation
                ?.takeUnless { it.sameLanguage }
                ?.translations
                ?.getOrNull(idx)
                ?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals(origText, ignoreCase = true) }
        } else {
            null
        }

        view.updateLyric(origText, transText, isFallbackTitle = false)
    }

    private fun registerScreenReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
    }

    private fun unregisterScreenReceiver() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { context.unregisterReceiver(screenReceiver) }
    }

    companion object {
        private const val TAG = "FloatingLyrics"
        private val DEFAULT_ACCENT_COLOR = Color.rgb(167, 139, 250)
    }
}
