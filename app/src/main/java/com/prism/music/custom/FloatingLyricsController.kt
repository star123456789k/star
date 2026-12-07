package com.prism.music.custom

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.input.InputManager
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
import com.prism.music.data.prefs.ArtworkSwatch
import com.prism.music.data.prefs.ColorSource
import com.prism.music.data.prefs.PerformancePart
import com.prism.music.data.prefs.VisualizerStyle
import com.prism.music.ui.theme.pickSwatch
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
    private var visualizerJob: Job? = null
    private var glassStyleJob: Job? = null
    private var moodJob: Job? = null
    private var loadJob: Job? = null
    private var translateJob: Job? = null
    private var tickJob: Job? = null
    private var audioJob: Job? = null
    private var pauseHideJob: Job? = null

    private var overlayView: FloatingLyricsOverlayView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var edgeOverlayView: GlobalEdgeVisualizerOverlayView? = null
    private var receiverRegistered = false
    private var audioAcquired = false
    private val audioFrame = ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT)
    private var currentPalette: EdgePalette = DEFAULT_PALETTE
    private var activeVisualizerStyle: VisualizerStyle = VisualizerStyle.AUTO
    private var melodyClassicVariant: Boolean = false
    private var reduceMotion: Boolean = false
    private var visualizerPaused: Boolean = false
    private var moodEffectEnabled: Boolean = CustomSettings.isMoodEffectEnabled(context)
    private var moodEffectOverride: String = CustomSettings.getMoodEffectOverride(context)
    private var activeMoodTheme: MoodEffectTheme? = CustomMoodEffects.activeMoodFlow.value?.theme
    private var liquidGlassEnabled: Boolean =
        CustomSettings.isExtendedLiquidGlassEnabled(context) && CustomSettings.isGlassIslandBlurEnabled(context)
    private var liquidGlassStrength: Float =
        CustomSettings.liquidGlassIntensityMultiplier(CustomSettings.getLiquidGlassTone(context))
    private var liquidGlassCrystal: Boolean =
        CustomSettings.isLiquidGlassCrystalEnabled(context)
    private var transBrightness: Float =
        CustomSettings.getLyricsTransBrightness(context)
    private var edgeFadePending: Boolean = false

    private var config = FloatingLyricsSettings.get(context)
    private var appVisible = c.visible.value
    private var screenInteractive = true
    private var pausedHidden = false
    private var tempHiddenSongId: String? = null

    private var currentSongId: String? = null
    private var currentSong: Song? = null
    private var currentLyrics: Lyrics? = null
    private var currentAnyLyrics: Lyrics? = null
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

        visualizerJob = scope.launch(Dispatchers.Main) {
            combine(
                c.settings.flow.map {
                    VisualPrefTuple(
                        style = it.visualizer,
                        reduceMotion = it.reduceMotion,
                        visualizerPaused = it.performancePauses(PerformancePart.VISUALIZER),
                        colorSource = it.colorSource,
                        accent = it.accent,
                        artworkSwatch = it.artworkSwatch,
                        artworkVivid = it.artworkVivid,
                    )
                }.distinctUntilChanged(),
                CustomSettings.observeMelodyVariant(context),
                CustomMoodEffects.activeMoodFlow,
                CustomSettings.observeMoodEffectEnabled(context),
                CustomSettings.observeMoodEffectOverride(context),
            ) { prefs, melVariant, moodMatch, mEnabled, mOverride ->
                VisualStateSnapshot(
                    style = prefs.style,
                    reduceMotion = prefs.reduceMotion,
                    visualizerPaused = prefs.visualizerPaused,
                    melodyClassic = melVariant == CustomSettings.MELODY_VARIANT_BUILD42,
                    moodTheme = if (mEnabled) (MoodEffectTheme.fromKey(mOverride) ?: moodMatch?.theme) else null,
                    moodEnabled = mEnabled,
                    moodOverride = mOverride,
                    colorSource = prefs.colorSource,
                    accent = prefs.accent,
                    artworkSwatch = prefs.artworkSwatch,
                    artworkVivid = prefs.artworkVivid,
                )
            }.distinctUntilChanged().collect { snap ->
                val moodPrefChanged = moodEffectEnabled != snap.moodEnabled || moodEffectOverride != snap.moodOverride
                val visibilityChanged = activeVisualizerStyle != snap.style ||
                    reduceMotion != snap.reduceMotion ||
                    visualizerPaused != snap.visualizerPaused ||
                    activeMoodTheme != snap.moodTheme ||
                    moodEffectEnabled != snap.moodEnabled
                activeVisualizerStyle = snap.style
                reduceMotion = snap.reduceMotion
                visualizerPaused = snap.visualizerPaused
                melodyClassicVariant = snap.melodyClassic
                moodEffectEnabled = snap.moodEnabled
                moodEffectOverride = snap.moodOverride
                activeMoodTheme = snap.moodTheme

                currentPalette = resolveAccentEdgePalette(currentArtwork)
                overlayView?.setPalette(currentPalette.accent, currentPalette.c0, currentPalette.c1, currentPalette.c2)
                edgeOverlayView?.setPalette(currentPalette.accent, currentPalette.c0, currentPalette.c1, currentPalette.c2)

                val effStyle = effectiveEdgeStyle()
                val allowAccentFallback = moodEffectEnabled || config.effectOnlyMode
                edgeOverlayView?.setVisualizerStyle(effStyle, snap.melodyClassic)
                edgeOverlayView?.setMoodTheme(snap.moodTheme, allowAccentFallback)
                overlayView?.setMoodTheme(snap.moodTheme)

                if (moodPrefChanged) {
                    currentSong?.let { s -> resolveSongMood(s, currentAnyLyrics ?: currentLyrics) }
                }
                if (visibilityChanged) {
                    updateVisibility(forceRelayout = false)
                }
            }
        }

        onSongChanged()
        onPlaybackChanged()

        glassStyleJob = scope.launch(Dispatchers.Main) {
            launch {
                combine(
                    CustomSettings.observeExtendedLiquidGlass(context),
                    CustomSettings.observeLiquidGlassTone(context),
                    CustomSettings.observeGlassIslandBlur(context),
                    CustomSettings.observeLiquidGlassCrystal(context),
                ) { ext, tone, islandOn, crystal ->
                    Triple(ext && islandOn, CustomSettings.liquidGlassIntensityMultiplier(tone), ext && crystal)
                }.distinctUntilChanged().collect { (enabled, strength, crystal) ->
                    liquidGlassEnabled = enabled
                    liquidGlassStrength = strength
                    liquidGlassCrystal = crystal
                    overlayView?.setLiquidGlassStyle(enabled, strength, crystal)
                    edgeOverlayView?.setLiquidGlassStyle(enabled, strength, crystal)
                }
            }
            launch {
                CustomSettings.observeLyricsTransBrightness(context).collect { brightness ->
                    transBrightness = brightness
                    overlayView?.setTranslationBrightness(brightness)
                }
            }
        }
    }

    fun stop() {
        configJob?.cancel()
        visibleJob?.cancel()
        permissionJob?.cancel()
        translateSettingJob?.cancel()
        visualizerJob?.cancel()
        glassStyleJob?.cancel()
        moodJob?.cancel()
        loadJob?.cancel()
        translateJob?.cancel()
        tickJob?.cancel()
        stopAudioReactiveLoop()
        pauseHideJob?.cancel()
        unregisterScreenReceiver()
        detachOverlay()
        detachEdgeOverlay()
        FloatingLyricsNotification.cancel(context)
        currentSongId = null
        currentSong = null
        currentLyrics = null
        currentAnyLyrics = null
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
            moodJob?.cancel()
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

        val hadPreviousSong = currentSongId != null
        currentSongId = song.id
        currentSong = song
        currentLyrics = null
        currentAnyLyrics = null
        currentTranslation = null
        currentArtwork = null
        currentPalette = resolveAccentEdgePalette(null)

        if (hadPreviousSong) {
            edgeOverlayView?.triggerColorRipple()
            overlayView?.triggerColorRipple()
        }
        overlayView?.setSongMeta(song.title, song.artistText)
        overlayView?.setArtwork(null)
        overlayView?.setPalette(currentPalette.accent, currentPalette.c0, currentPalette.c1, currentPalette.c2)
        edgeOverlayView?.setPalette(currentPalette.accent, currentPalette.c0, currentPalette.c1, currentPalette.c2)
        overlayView?.updateLyric("♪ ${song.title}", song.artistText, isFallbackTitle = true)

        loadJob?.cancel()
        moodJob?.cancel()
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
        if (playing) {
            edgeFadePending = false
        } else if (edgeOverlayView != null) {
            edgeFadePending = true
        }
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
            // 1. 앨범 아트 로드 & 강조 색상(표지/사용자 지정/다이나믹) 팔레트 추출
            launch {
                val bmp = withContext(Dispatchers.IO) { fetchArtwork(song.thumbnail) }
                val palette = withContext(Dispatchers.Default) { resolveAccentEdgePalette(bmp) }
                if (currentSongId == song.id) {
                    val paletteChanged = currentPalette != palette
                    currentArtwork = bmp
                    currentPalette = palette
                    if (paletteChanged && activeMoodTheme == null) {
                        edgeOverlayView?.triggerColorRipple()
                    }
                    overlayView?.setArtwork(bmp)
                    overlayView?.setPalette(palette.accent, palette.c0, palette.c1, palette.c2)
                    edgeOverlayView?.setPalette(palette.accent, palette.c0, palette.c1, palette.c2)
                }
            }

            // 1.5 이미 저장된 가사가 있으면 즉시 분위기 매칭 (가사 미확인 상태에서 제목만으로 추측 금지)
            val cachedSavedLyrics = if (!song.isEpisode) {
                withContext(Dispatchers.IO) { runCatching { c.lyrics.savedOnly(song) }.getOrNull() }
            } else null
            if (currentSongId != song.id) return@launch
            if (cachedSavedLyrics != null && CustomMoodEffects.hasActualLyrics(cachedSavedLyrics.lines)) {
                currentAnyLyrics = cachedSavedLyrics
                resolveSongMood(song, cachedSavedLyrics)
            }

            // 2. 가사 로드 (에피소드 제외; 가사 유무 확인 후 분위기/강조색상 이펙트 분기)
            if (song.isEpisode) {
                resolveSongMood(song, null)
                return@launch
            }
            val fetched = cachedSavedLyrics ?: withContext(Dispatchers.IO) {
                runCatching { c.lyrics.auto(song) }.getOrNull()
            }
            if (currentSongId != song.id) return@launch
            val synced = fetched?.takeIf { it.synced && it.lines.any { line -> line.timeMs >= 0 } }
            currentLyrics = synced
            currentAnyLyrics = synced ?: fetched
            resolveSongMood(song, synced ?: fetched)
            if (synced != null && !config.effectOnlyMode) {
                tickOnce()
                if (config.showTranslation) {
                    startTranslation(song, synced)
                }
            }
        }
    }

    private fun resolveSongMood(song: Song, lyrics: Lyrics?) {
        moodJob?.cancel()
        if (!moodEffectEnabled) {
            CustomMoodEffects.setNoLyricsAccentMode(false)
            applyResolvedMood(null)
            return
        }
        val manual = MoodEffectTheme.fromKey(moodEffectOverride)
        if (manual != null) {
            val res = MoodMatchResult(manual, manual.label, "직접 고정 선택")
            CustomMoodEffects.setNoLyricsAccentMode(false)
            CustomMoodEffects.updateActiveMood(res)
            applyResolvedMood(manual)
            return
        }
        val lines = lyrics?.lines.orEmpty()
        if (!CustomMoodEffects.hasActualLyrics(lines)) {
            // 가사가 없는 곡(연주곡 등)은 제목 키워드/AI 캐시 추측 없이 앱 강조 색상(표지 색상) 링·이펙트 사용
            CustomMoodEffects.updateActiveMood(null)
            CustomMoodEffects.setNoLyricsAccentMode(true)
            applyResolvedMood(null)
            return
        }
        CustomMoodEffects.setNoLyricsAccentMode(false)
        moodJob = scope.launch(Dispatchers.Main) {
            val targetLang = c.settings.current.lyrics.translateTo
            val quick = withContext(Dispatchers.IO) {
                val transTitle = runCatching { CustomTitleTranslator.getBestCached(context, song, targetLang) }.getOrNull()
                (CustomMoodEffects.getCachedAiMatch(context, song.id)
                    ?: CustomMoodEffects.matchByKeywords(context, song, lines, transTitle))
                    ?.also { CustomMoodEffects.recordResolvedMood(context, song, it) }
            }
            if (currentSongId != song.id) return@launch
            if (quick != null) {
                CustomMoodEffects.updateActiveMood(quick)
                applyResolvedMood(quick.theme)
            }
            val ai = CustomMoodEffects.classifyWithAiIfAvailable(context, c.http, song, lines)
            if (currentSongId != song.id) return@launch
            if (ai != null) {
                CustomMoodEffects.recordResolvedMood(context, song, ai)
                CustomMoodEffects.updateActiveMood(ai)
                applyResolvedMood(ai.theme)
            } else if (quick == null) {
                CustomMoodEffects.updateActiveMood(null)
                applyResolvedMood(null)
            }
        }
    }

    private fun applyResolvedMood(theme: MoodEffectTheme?) {
        val changed = activeMoodTheme != theme
        if (changed) {
            edgeOverlayView?.triggerColorRipple()
            overlayView?.triggerColorRipple()
        }
        activeMoodTheme = theme
        edgeOverlayView?.setMoodTheme(theme, moodEffectEnabled || config.effectOnlyMode)
        overlayView?.setMoodTheme(theme)
        if (changed) {
            updateVisibility(forceRelayout = false)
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

    private fun effectiveEdgeStyle(): VisualizerStyle =
        if (config.effectOnlyMode && activeVisualizerStyle == VisualizerStyle.OFF) {
            VisualizerStyle.MELODY
        } else {
            activeVisualizerStyle
        }

    private fun shouldShowIslandCapsule(): Boolean =
        shouldShowOverlay() && !config.effectOnlyMode

    private fun shouldShowEdgeVisualizer(): Boolean {
        if (!shouldShowOverlay()) return false
        if (reduceMotion || visualizerPaused) return false
        if (config.effectOnlyMode) return true
        if (!config.edgeVisualizer) return false
        return activeVisualizerStyle != VisualizerStyle.OFF || activeMoodTheme != null || moodEffectEnabled
    }

    private fun updateVisibility(forceRelayout: Boolean = false) {
        val show = shouldShowOverlay()
        if (!show) {
            tickJob?.cancel()
            tickJob = null
            edgeFadePending = false
            stopAudioReactiveLoop()
            detachOverlay()
            detachEdgeOverlay()
            return
        }

        val song = currentSong
        if (song != null && currentLyrics == null && loadJob?.isActive != true) {
            loadSongResources(song)
        }

        val showIsland = shouldShowIslandCapsule()
        val showEdge = shouldShowEdgeVisualizer()
        var needBringIslandToFront = false
        if (!showEdge) {
            edgeFadePending = false
            detachEdgeOverlay()
        } else if (edgeOverlayView == null) {
            attachEdgeOverlay()
            needBringIslandToFront = showIsland && overlayView != null
        } else if (forceRelayout) {
            edgeOverlayView?.setIntensity(config.edgeVisualizerIntensity)
            edgeOverlayView?.setVisualizerStyle(effectiveEdgeStyle(), melodyClassicVariant)
            edgeOverlayView?.setMoodTheme(activeMoodTheme, moodEffectEnabled || config.effectOnlyMode)
            runCatching { wm?.updateViewLayout(edgeOverlayView, buildEdgeLayoutParams()) }
        }

        if (!showIsland) {
            tickJob?.cancel()
            tickJob = null
            detachOverlay()
        } else {
            if (needBringIslandToFront) {
                // 전역 가장자리 뷰를 새로 붙였으면 다이나믹 아일랜드 캡슐을 다시 최상단 Z-오더로 올림
                detachOverlay()
            }
            if (overlayView == null) {
                attachOverlay()
            } else if (forceRelayout) {
                applyLayoutUpdate()
            }
            startTickerIfNeeded()
            tickOnce()
        }

        syncAudioReactiveLoop()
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
        view.setPalette(currentPalette.accent, currentPalette.c0, currentPalette.c1, currentPalette.c2)
        view.setMoodTheme(activeMoodTheme)
        view.setLiquidGlassStyle(liquidGlassEnabled, liquidGlassStrength, liquidGlassCrystal)
        view.setTranslationBrightness(transBrightness)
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

    private fun attachEdgeOverlay() {
        val manager = wm ?: return
        if (!FloatingLyricsSettings.canDrawOverlays(context)) return

        val view = GlobalEdgeVisualizerOverlayView(context).apply {
            setVisualizerStyle(effectiveEdgeStyle(), melodyClassicVariant)
            setPalette(currentPalette.accent, currentPalette.c0, currentPalette.c1, currentPalette.c2)
            setMoodTheme(activeMoodTheme, moodEffectEnabled || config.effectOnlyMode)
            setIntensity(config.edgeVisualizerIntensity)
            setLiquidGlassStyle(liquidGlassEnabled, liquidGlassStrength, liquidGlassCrystal)
        }
        val params = buildEdgeLayoutParams()
        try {
            manager.addView(view, params)
            edgeOverlayView = view
        } catch (e: Exception) {
            Log.w(TAG, "Failed to attach global edge visualizer overlay: $e")
            view.clearImmediate()
        }
    }

    private fun detachEdgeOverlay() {
        val view = edgeOverlayView ?: return
        edgeOverlayView = null
        view.clearImmediate()
        runCatching { wm?.removeViewImmediate(view) }
    }

    private fun buildEdgeLayoutParams(): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val im = context.getSystemService(InputManager::class.java)
                val maxOp = runCatching { im?.maximumObscuringOpacityForTouch ?: 0.8f }.getOrDefault(0.8f)
                alpha = (maxOp - 0.02f).coerceIn(0.55f, 0.78f)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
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
        val hasEdge = edgeOverlayView != null
        val hasIsland = overlayView != null
        val playing = player.isPlaying
        val needAudio = (hasIsland || hasEdge) &&
            screenInteractive &&
            currentSongId != null &&
            (playing || (hasEdge && edgeFadePending))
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
            var lastNs = System.nanoTime()
            while (isActive) {
                val view = overlayView
                val edge = edgeOverlayView
                val songId = currentSongId
                val isNowPlaying = player.isPlaying
                val activeEdge = edge != null
                val activeIsland = view != null
                if ((!activeIsland && !activeEdge) || songId == null || (!isNowPlaying && !(activeEdge && edgeFadePending))) {
                    break
                }
                val nowNs = System.nanoTime()
                val dtSec = ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
                lastNs = nowNs

                val matched = if (isNowPlaying) {
                    ReactiveAudioEngine.sampleAt(player.currentPosition, songId.hashCode(), audioFrame)
                } else {
                    false
                }
                if (!matched) audioFrame.decay(dtSec)

                if (activeIsland) {
                    view!!.stepAmbientMood(audioFrame.rmsEnergy, audioFrame.bassImpact, audioFrame.midHighEnergy, isNowPlaying, dtSec)
                    if (config.audioReactiveBorder && isNowPlaying) {
                        view.updateAudioSpectrum(audioFrame.bands, audioFrame.rmsEnergy, audioFrame.bassImpact)
                    }
                }
                if (activeEdge) {
                    val stillVisible = edge!!.stepAudio(audioFrame, isNowPlaying, dtSec)
                    if (!isNowPlaying && !stillVisible) {
                        edgeFadePending = false
                        if (!activeIsland) break
                    }
                }
                delay(if (activeEdge) 16L else 22L)
            }
            stopAudioReactiveLoop()
        }
    }

    private fun stopAudioReactiveLoop() {
        audioJob?.cancel()
        audioJob = null
        edgeFadePending = false
        if (audioAcquired) {
            audioAcquired = false
            ReactiveAudioEngine.release()
        }
        audioFrame.clear()
        overlayView?.clearAudioSpectrum()
        edgeOverlayView?.clearImmediate()
    }

    private fun buildPaletteFromSeed(seedColor: Int): EdgePalette {
        val opaque = seedColor or (0xFF shl 24)
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(opaque, hsl)
        if (hsl[1] < 0.12f) {
            return EdgePalette(
                accent = Color.rgb(235, 238, 245),
                c0 = Color.rgb(220, 224, 232),
                c1 = Color.rgb(245, 247, 250),
                c2 = Color.rgb(176, 184, 198),
            )
        }
        fun makeTone(hShift: Float, minL: Float, maxL: Float): Int {
            val copy = floatArrayOf(
                (hsl[0] + hShift + 360f) % 360f,
                hsl[1].coerceIn(0.46f, 0.94f),
                hsl[2].coerceIn(minL, maxL),
            )
            return ColorUtils.HSLToColor(copy)
        }
        return EdgePalette(
            accent = makeTone(0f, 0.56f, 0.78f),
            c0 = makeTone(0f, 0.48f, 0.72f),
            c1 = makeTone(24f, 0.54f, 0.76f),
            c2 = makeTone(-28f, 0.42f, 0.66f),
        )
    }

    private fun resolveAccentEdgePalette(bmp: Bitmap?): EdgePalette {
        val s = c.settings.current
        when (s.colorSource) {
            ColorSource.CUSTOM -> return buildPaletteFromSeed(s.accent)
            ColorSource.DYNAMIC -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val dynamicPalette = runCatching {
                        val a1 = ContextCompat.getColor(context, android.R.color.system_accent1_200)
                        val c0 = ContextCompat.getColor(context, android.R.color.system_accent1_300)
                        val c1 = ContextCompat.getColor(context, android.R.color.system_accent2_200)
                        val c2 = ContextCompat.getColor(context, android.R.color.system_accent3_200)
                        EdgePalette(accent = a1, c0 = c0, c1 = c1, c2 = c2)
                    }.getOrNull()
                    if (dynamicPalette != null) return dynamicPalette
                }
                return buildPaletteFromSeed(s.accent)
            }
            ColorSource.ARTWORK -> {
                if (bmp == null || bmp.isRecycled) return buildPaletteFromSeed(s.accent)
                return runCatching {
                    val palette = Palette.from(bmp).maximumColorCount(12).clearFilters().generate()
                    val picked = pickSwatch(palette, s.artworkSwatch, s.artworkVivid) ?: return@runCatching buildPaletteFromSeed(s.accent)
                    val base = buildPaletteFromSeed(picked)
                    val pickedHsl = FloatArray(3)
                    ColorUtils.colorToHSL(picked, pickedHsl)
                    if (pickedHsl[1] < 0.12f && !s.artworkVivid) {
                        return@runCatching base
                    }
                    fun tune(rgb: Int, minL: Float = 0.46f, maxL: Float = 0.74f): Int {
                        val hsl = FloatArray(3)
                        ColorUtils.colorToHSL(rgb, hsl)
                        hsl[1] = hsl[1].coerceIn(0.46f, 0.94f)
                        hsl[2] = hsl[2].coerceIn(minL, maxL)
                        return ColorUtils.HSLToColor(hsl)
                    }
                    val c1 = palette.lightVibrantSwatch?.rgb?.let { tune(it, 0.52f, 0.78f) } ?: base.c1
                    val c2 = palette.darkVibrantSwatch?.rgb?.let { tune(it, 0.42f, 0.68f) }
                        ?: palette.mutedSwatch?.rgb?.let { tune(it, 0.44f, 0.68f) }
                        ?: base.c2
                    EdgePalette(accent = base.accent, c0 = base.c0, c1 = c1, c2 = c2)
                }.getOrDefault(buildPaletteFromSeed(s.accent))
            }
        }
    }

    private data class EdgePalette(val accent: Int, val c0: Int, val c1: Int, val c2: Int)

    private data class VisualPrefTuple(
        val style: VisualizerStyle,
        val reduceMotion: Boolean,
        val visualizerPaused: Boolean,
        val colorSource: ColorSource,
        val accent: Int,
        val artworkSwatch: ArtworkSwatch,
        val artworkVivid: Boolean,
    )

    private data class VisualStateSnapshot(
        val style: VisualizerStyle,
        val reduceMotion: Boolean,
        val visualizerPaused: Boolean,
        val melodyClassic: Boolean,
        val moodTheme: MoodEffectTheme?,
        val moodEnabled: Boolean,
        val moodOverride: String,
        val colorSource: ColorSource,
        val accent: Int,
        val artworkSwatch: ArtworkSwatch,
        val artworkVivid: Boolean,
    )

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
        private val DEFAULT_PALETTE = EdgePalette(
            accent = DEFAULT_ACCENT_COLOR,
            c0 = Color.rgb(167, 139, 250),
            c1 = Color.rgb(96, 165, 250),
            c2 = Color.rgb(244, 114, 182),
        )
    }
}
