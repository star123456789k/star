package com.prism.music.custom

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 애플 다이나믹 아일랜드 스타일의 상단 플로팅 가사 네이티브 오버레이 뷰.
 * WindowManager(TYPE_APPLICATION_OVERLAY) 위에서 가볍고 안정적으로 동작하며
 * 상단 상태바/카메라 펀치홀에 자연스럽게 연결되는 디자인과 탭 확장 미니 컨트롤을 제공합니다.
 */
class FloatingLyricsOverlayView(
    context: Context,
    private val onPrev: () -> Unit,
    private val onPlayPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onOpenApp: () -> Unit,
    private val onTempHide: () -> Unit,
    private val onConfigChanged: () -> Unit = {},
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())

    private val islandContainer: IslandMoodContainer
    private val mainRow: LinearLayout
    private val artFrame: FrameLayout
    private val artImage: ImageView
    private val artPlaceholder: TextView
    private val textColumn: LinearLayout
    private val primaryText: TextView
    private val secondaryText: TextView
    private val waveView: IslandWaveView
    private val spectrumView: IslandSpectrumView

    private val controlsDivider: View
    private val controlsRow: LinearLayout
    private val songCaption: TextView
    private val playPauseBtn: TextView

    private val islandBg = GradientDrawable()
    private val artBg = GradientDrawable()

    private var accentColorInt: Int = Color.rgb(167, 139, 250)
    private var liquidGlassEnabled: Boolean =
        CustomSettings.isExtendedLiquidGlassEnabled(context) && CustomSettings.isGlassIslandBlurEnabled(context)
    private var liquidGlassStrength: Float =
        CustomSettings.liquidGlassIntensityMultiplier(CustomSettings.getLiquidGlassTone(context))
    private var liquidGlassCrystal: Boolean =
        CustomSettings.isLiquidGlassCrystalEnabled(context)
    private var transBrightness: Float =
        CustomSettings.getLyricsTransBrightness(context)

    private var currentConfig = FloatingLyricsConfig()
    private var topCutoutClearancePx = 0
    private var expanded = false
    private var playingState = false
    private var lastPrimary = ""
    private var lastSecondary = ""

    private val autoCollapseRunnable = Runnable { setExpanded(false) }

    private fun dp(v: Float): Int = (v * density).roundToInt()

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!currentConfig.touchThrough) {
                    setExpanded(!expanded)
                }
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (!currentConfig.touchThrough) {
                    onOpenApp()
                }
            }
        }
    )

    private var downY = 0f
    private var swipedUp = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        clipChildren = false
        clipToPadding = false

        islandContainer = IslandMoodContainer(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = islandBg
            elevation = dp(10f).toFloat()
            clipToOutline = true
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        }

        mainRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // 좌측 원형 앨범 아트
        artBg.shape = GradientDrawable.OVAL
        artBg.setColor(Color.argb(72, 255, 255, 255))

        artFrame = FrameLayout(context).apply {
            background = artBg
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }

        artPlaceholder = TextView(context).apply {
            text = "♪"
            setTextColor(Color.argb(215, 255, 255, 255))
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        artImage = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        artFrame.addView(artPlaceholder)
        artFrame.addView(artImage)

        // 중앙 원문 가사 + 번역 가사
        textColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        primaryText = TextView(context).apply {
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER_HORIZONTAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setShadowLayer(4f, 0f, 1.2f, Color.argb(190, 0, 0, 0))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        secondaryText = TextView(context).apply {
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            gravity = Gravity.CENTER_HORIZONTAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setShadowLayer(3.5f, 0f, 1f, Color.argb(175, 0, 0, 0))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2f)
            }
        }

        textColumn.addView(primaryText)
        textColumn.addView(secondaryText)
        setTranslationBrightness(transBrightness)

        // 우측 미니 3막대 파형 (실시간 20Hz-20kHz 파형 OFF 시 폴백)
        waveView = IslandWaveView(context)

        // 하단 풀-위드스 실시간 20Hz–20kHz 32밴드 오디오 파형 스펙트럼 뷰
        spectrumView = IslandSpectrumView(context)

        mainRow.addView(artFrame)
        mainRow.addView(textColumn)
        mainRow.addView(waveView)

        // 탭 시 펼쳐지는 미니 컨트롤 영역
        controlsDivider = View(context).apply {
            setBackgroundColor(Color.argb(38, 255, 255, 255))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(0.75f)).apply {
                topMargin = dp(7f)
                bottomMargin = dp(6f)
            }
        }

        songCaption = TextView(context).apply {
            setTextColor(Color.argb(175, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            gravity = Gravity.CENTER_HORIZONTAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(4f)
            }
        }

        controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun makeControlButton(symbol: String, desc: String, onClick: () -> Unit): TextView {
            val pill = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12f).toFloat()
                setColor(Color.argb(36, 255, 255, 255))
            }
            return TextView(context).apply {
                text = symbol
                contentDescription = desc
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                gravity = Gravity.CENTER
                background = pill
                isClickable = true
                isFocusable = false
                setOnClickListener {
                    scheduleAutoCollapse()
                    onClick()
                }
                layoutParams = LinearLayout.LayoutParams(dp(36f), dp(28f)).apply {
                    marginStart = dp(4f)
                    marginEnd = dp(4f)
                }
            }
        }

        val prevBtn = makeControlButton("⏮", "이전 곡") { onPrev() }
        playPauseBtn = makeControlButton("⏸", "재생/일시정지") { onPlayPause() }
        val nextBtn = makeControlButton("⏭", "다음 곡") { onNext() }
        val openBtn = makeControlButton("↗", "앱 열기") {
            setExpanded(false)
            onOpenApp()
        }
        val hideBtn = makeControlButton("✕", "숨기기") {
            setExpanded(false)
            onTempHide()
        }

        controlsRow.addView(prevBtn)
        controlsRow.addView(playPauseBtn)
        controlsRow.addView(nextBtn)
        controlsRow.addView(openBtn)
        controlsRow.addView(hideBtn)

        islandContainer.addView(mainRow)
        islandContainer.addView(spectrumView)
        islandContainer.addView(controlsDivider)
        islandContainer.addView(songCaption)
        islandContainer.addView(controlsRow)
        addView(islandContainer)

        mainRow.setOnTouchListener { _, event -> handleMainTouch(event) }
        spectrumView.setOnTouchListener { _, event -> handleMainTouch(event) }

        applyConfig(currentConfig, 0)
    }

    private fun handleMainTouch(event: MotionEvent): Boolean {
        if (currentConfig.touchThrough) return false
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = event.rawY
                swipedUp = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - downY
                if (dy < -dp(36f) && !swipedUp) {
                    swipedUp = true
                    setExpanded(false)
                    onTempHide()
                } else if (abs(dy) > touchSlop && dy < 0f) {
                    islandContainer.translationY = (dy * 0.35f).coerceAtLeast(-dp(24f).toFloat())
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                islandContainer.animate().translationY(0f).setDuration(150L).start()
                return true
            }
        }
        return false
    }

    fun applyConfig(config: FloatingLyricsConfig, topCutoutPx: Int) {
        currentConfig = config
        topCutoutClearancePx = topCutoutPx

        val s = config.scale.coerceIn(FloatingLyricsConfig.SCALE_RANGE)
        val glassFactor = if (liquidGlassEnabled) 0.86f else 1f
        val alphaInt = (config.opacity * glassFactor * 255f).roundToInt().coerceIn(if (liquidGlassEnabled) 110 else 85, 255)
        islandBg.setColor(Color.argb(alphaInt, 10, 11, 16))
        applyArtGlassRim()
        applyBorderTint(config)

        val bottomR = dp(22f * s).toFloat()
        val topR = if (config.style == FloatingIslandStyle.NOTCH_CONNECTED) 0f else dp(24f * s).toFloat()
        islandBg.cornerRadii = floatArrayOf(topR, topR, topR, topR, bottomR, bottomR, bottomR, bottomR)
        islandContainer.updateCornerRadii(topR, bottomR)
        islandContainer.setReactiveBorderEnabled(config.audioReactiveBorder, config.opacity)
        islandContainer.background = islandBg

        // 상단바 연결형일 때 펀치홀 카메라/상태바 아래로 가사 텍스트가 자연스럽게 떨어지도록 상단 내부 여백 계산
        val extraTopForNotch = if (config.style == FloatingIslandStyle.NOTCH_CONNECTED) {
            val offsetPx = dp(config.topOffsetDp).coerceAtLeast(0)
            (topCutoutClearancePx - offsetPx).coerceIn(dp(6f), dp(34f))
        } else {
            dp(8f * s)
        }
        val sidePad = dp(13f * s)
        val bottomPad = if (config.audioReactiveBorder) dp(7f * s) else dp(9f * s)
        islandContainer.setPadding(sidePad, extraTopForNotch, sidePad, bottomPad)

        // 앨범 아트 크기 & 표시 여부
        val artSize = dp(28f * s)
        artFrame.visibility = if (config.showAlbumArt) View.VISIBLE else View.GONE
        artFrame.layoutParams = LinearLayout.LayoutParams(artSize, artSize).apply {
            marginEnd = dp(9f * s)
        }
        artPlaceholder.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f * s)

        // 원문 · 번역 텍스트 크기 (원문과 번역문 완전 독립 조절)
        val origS = config.origTextScale.coerceIn(FloatingLyricsConfig.ORIG_TEXT_SCALE_RANGE)
        val transS = config.transTextScale.coerceIn(FloatingLyricsConfig.TRANS_TEXT_SCALE_RANGE)
        primaryText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * origS)
        secondaryText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * transS)
        (secondaryText.layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(2f * s)

        // 실시간 20Hz-20kHz 파형 ON: 하단 풀-위드스 스펙트럼 표시 + 우측 3막대 숨김 (가사 가로 여유 확보)
        // OFF: 클래식 우측 3막대 파형만 표시
        val showSpectrum = config.audioReactiveBorder
        val waveW = dp(16f * s)
        val waveH = dp(14f * s)
        waveView.visibility = if (showSpectrum) View.GONE else View.VISIBLE
        waveView.setAnimating(playingState && !showSpectrum)
        waveView.layoutParams = LinearLayout.LayoutParams(waveW, waveH).apply {
            marginStart = dp(8f * s)
        }
        spectrumView.visibility = if (showSpectrum) View.VISIBLE else View.GONE
        spectrumView.setPlaying(playingState)
        spectrumView.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(20f * s)
        ).apply {
            topMargin = dp(5f * s)
        }

        if (!config.showTranslation) {
            secondaryText.visibility = View.GONE
        } else if (lastSecondary.isNotBlank()) {
            secondaryText.visibility = View.VISIBLE
        }

        if (config.touchThrough && expanded) {
            setExpanded(false)
        }

        requestLayout()
        invalidate()
    }

    fun setSongMeta(title: String, artist: String) {
        val label = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" · ")
        songCaption.text = label
    }

    fun setArtwork(bitmap: Bitmap?) {
        if (bitmap != null && !bitmap.isRecycled) {
            artImage.setImageBitmap(bitmap)
            artImage.visibility = View.VISIBLE
            artPlaceholder.visibility = View.GONE
        } else {
            artImage.setImageDrawable(null)
            artImage.visibility = View.GONE
            artPlaceholder.visibility = View.VISIBLE
        }
    }

    private fun applyBorderTint(config: FloatingLyricsConfig) {
        // 외곽 발광 테두리는 IslandMoodContainer.dispatchDraw에서 분위기/팔레트 SweepGradient로 정밀 렌더링
        islandBg.setStroke(0, Color.TRANSPARENT)
    }

    fun setPlaying(isPlaying: Boolean) {
        playingState = isPlaying
        playPauseBtn.text = if (isPlaying) "⏸" else "▶"
        waveView.setAnimating(isPlaying && !currentConfig.audioReactiveBorder)
        spectrumView.setPlaying(isPlaying)
        if (!isPlaying) {
            clearAudioSpectrum()
        }
        islandContainer.animate()
            .alpha(if (isPlaying) 1f else 0.78f)
            .setDuration(200L)
            .start()
    }

    fun setAccentColor(colorInt: Int) {
        accentColorInt = colorInt
        applyBorderTint(currentConfig)
        waveView.setAccentColor(colorInt)
        spectrumView.setAccentColor(colorInt)
        islandContainer.setPalette(colorInt, colorInt, colorInt, colorInt)
        invalidate()
    }

    fun setPalette(accent: Int, c0: Int, c1: Int, c2: Int) {
        accentColorInt = accent
        applyBorderTint(currentConfig)
        waveView.setAccentColor(accent)
        spectrumView.setAccentColor(accent)
        islandContainer.setPalette(accent, c0, c1, c2)
    }

    fun setMoodTheme(theme: MoodEffectTheme?) {
        islandContainer.setMoodTheme(theme)
    }

    fun setTranslationBrightness(brightness: Float) {
        val b = brightness.coerceIn(CustomSettings.MIN_LYRICS_TRANS_BRIGHTNESS, CustomSettings.MAX_LYRICS_TRANS_BRIGHTNESS)
        transBrightness = b
        val lift = ((b - 0.80f) / 0.20f).coerceIn(0f, 1f)
        val r = (206 + (255 - 206) * lift).roundToInt().coerceIn(0, 255)
        val g = (224 + (255 - 224) * lift).roundToInt().coerceIn(0, 255)
        val a = (b * 255f).roundToInt().coerceIn(115, 255)
        secondaryText.setTextColor(Color.argb(a, r, g, 255))
    }

    fun setLiquidGlassStyle(enabled: Boolean, strength: Float, crystal: Boolean = false) {
        val clamped = strength.coerceIn(0.5f, 1.4f)
        if (liquidGlassEnabled == enabled && liquidGlassStrength == clamped && liquidGlassCrystal == crystal) return
        liquidGlassEnabled = enabled
        liquidGlassStrength = clamped
        liquidGlassCrystal = crystal
        val glassFactor = if (enabled) (if (crystal) 0.82f else 0.86f) else 1f
        val alphaInt = (currentConfig.opacity * glassFactor * 255f).roundToInt().coerceIn(if (enabled) 104 else 85, 255)
        islandBg.setColor(Color.argb(alphaInt, 10, 11, 16))
        applyArtGlassRim()
        islandContainer.setLiquidGlassStyle(enabled, clamped, crystal)
        invalidate()
    }

    private fun applyArtGlassRim() {
        if (liquidGlassEnabled) {
            val a = ((if (liquidGlassCrystal) 130f else 92f) * liquidGlassStrength).roundToInt().coerceIn(48, 185)
            val rimCol = if (liquidGlassCrystal) Color.argb(a, 196, 244, 255) else Color.argb(a, 255, 255, 255)
            artBg.setStroke(((if (liquidGlassCrystal) 1.0f else 0.8f) * density).roundToInt().coerceAtLeast(1), rimCol)
        } else {
            artBg.setStroke(0, Color.TRANSPARENT)
        }
    }

    fun triggerColorRipple() {
        islandContainer.triggerColorRipple()
    }

    fun stepAmbientMood(rms: Float, bass: Float, midHigh: Float, playing: Boolean, dtSec: Float) {
        islandContainer.stepMood(rms, bass, midHigh, playing, dtSec)
    }

    fun updateAudioSpectrum(bands: FloatArray, rms: Float, bass: Float) {
        if (!currentConfig.audioReactiveBorder) return
        spectrumView.updateSpectrum(bands, rms, bass)
    }

    fun clearAudioSpectrum() {
        spectrumView.decayToIdle()
    }

    fun updateLyric(primary: String, secondary: String?, isFallbackTitle: Boolean = false) {
        val cleanPrimary = primary.trim()
        val cleanSecondary = if (currentConfig.showTranslation) secondary?.trim().orEmpty() else ""
        if (cleanPrimary == lastPrimary && cleanSecondary == lastSecondary) return

        val firstBind = lastPrimary.isEmpty()
        lastPrimary = cleanPrimary
        lastSecondary = cleanSecondary

        val applyText = {
            primaryText.text = cleanPrimary
            primaryText.alpha = if (isFallbackTitle) 0.86f else 1f
            if (cleanSecondary.isNotBlank()) {
                secondaryText.text = cleanSecondary
                secondaryText.visibility = View.VISIBLE
            } else {
                secondaryText.text = ""
                secondaryText.visibility = View.GONE
            }
        }

        if (firstBind) {
            applyText()
            return
        }

        textColumn.animate().cancel()
        textColumn.animate()
            .alpha(0f)
            .translationY(-dp(3.5f).toFloat())
            .setDuration(90L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                applyText()
                textColumn.translationY = dp(4f).toFloat()
                textColumn.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(150L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            .start()
    }

    fun setExpanded(show: Boolean) {
        expanded = show
        handler.removeCallbacks(autoCollapseRunnable)
        val vis = if (show) View.VISIBLE else View.GONE
        controlsDivider.visibility = vis
        songCaption.visibility = if (show && songCaption.text.isNotBlank()) View.VISIBLE else View.GONE
        controlsRow.visibility = vis
        if (show) scheduleAutoCollapse()
    }

    private fun scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapseRunnable)
        handler.postDelayed(autoCollapseRunnable, 4200L)
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        onConfigChanged()
    }

    fun onDetached() {
        handler.removeCallbacksAndMessages(null)
        waveView.setAnimating(false)
        spectrumView.clearImmediate()
        textColumn.animate().cancel()
        islandContainer.animate().cancel()
    }

    /**
     * 다이나믹 아일랜드 하단 실시간 20Hz–20kHz 32밴드 오디오 파형 스펙트럼 뷰.
     * - 좌측(20Hz 서브 베이스)부터 중앙(보컬/중역) · 우측(20kHz 고역)까지 로그 스케일 실시간 반응
     * - 빠른 어택 / 부드러운 디케이 + 플로팅 피크 홀드 캡 + 앨범 강조색 그라데이션 (GC 0)
     */
    private class IslandSpectrumView(context: Context) : View(context) {
        private val density = context.resources.displayMetrics.density
        private val bars = FloatArray(BAR_COUNT)
        private val peaks = FloatArray(BAR_COUNT)
        private val peakHold = IntArray(BAR_COUNT)

        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val floorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(38, 255, 255, 255)
        }
        private val rect = RectF()

        private var accentColor = Color.rgb(167, 139, 250)
        private var barShader: LinearGradient? = null
        private var shaderH = -1f
        private var shaderAccent = 0
        private var playing = false
        private var decayingToIdle = false

        fun setAccentColor(colorInt: Int) {
            accentColor = colorInt
            shaderAccent = 0
            invalidate()
        }

        fun setPlaying(active: Boolean) {
            playing = active
            if (!active) {
                decayToIdle()
            } else {
                invalidate()
            }
        }

        fun updateSpectrum(bands: FloatArray, rms: Float, bass: Float) {
            if (bands.isEmpty()) return
            decayingToIdle = false
            val srcLast = (bands.size - 1).coerceAtLeast(1)
            val safeRms = rms.coerceIn(0f, 1f)
            val safeBass = bass.coerceIn(0f, 1f)

            for (i in 0 until BAR_COUNT) {
                val frac = i.toFloat() / (BAR_COUNT - 1)
                val srcPos = frac * srcLast
                val i0 = srcPos.toInt().coerceIn(0, srcLast)
                val i1 = (i0 + 1).coerceAtMost(srcLast)
                val t = srcPos - i0
                var v = bands[i0] + (bands[i1] - bands[i0]) * t

                if (i <= 5) {
                    val bassW = 1f - i / 6f
                    v = (v * 0.72f + safeBass * 0.62f * bassW + safeRms * 0.10f).coerceIn(0f, 1f)
                } else {
                    val highLift = 1f + frac * 0.24f
                    v = (v * highLift).coerceIn(0f, 1f)
                }

                val shaped = v.pow(0.84f).coerceIn(0f, 1f)
                val prev = bars[i]
                val next = if (shaped > prev) {
                    prev + (shaped - prev) * 0.62f
                } else {
                    prev + (shaped - prev) * 0.24f
                }
                bars[i] = if (next < 0.004f) 0f else next

                if (bars[i] >= peaks[i]) {
                    peaks[i] = bars[i]
                    peakHold[i] = 6
                } else if (peakHold[i] > 0) {
                    peakHold[i]--
                } else {
                    peaks[i] = (peaks[i] - 0.026f).coerceAtLeast(bars[i])
                }
            }
            invalidate()
        }

        fun decayToIdle() {
            decayingToIdle = true
            postInvalidateOnAnimation()
        }

        fun clearImmediate() {
            decayingToIdle = false
            bars.fill(0f)
            peaks.fill(0f)
            peakHold.fill(0)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            if (decayingToIdle) {
                var anyActive = false
                for (i in 0 until BAR_COUNT) {
                    val nb = bars[i] * 0.80f
                    val np = peaks[i] * 0.80f
                    bars[i] = if (nb < 0.005f) 0f else nb
                    peaks[i] = if (np < 0.005f) 0f else np
                    if (bars[i] > 0f || peaks[i] > 0f) anyActive = true
                }
                if (anyActive) {
                    postInvalidateOnAnimation()
                } else {
                    decayingToIdle = false
                }
            }

            val floorH = (0.85f * density).coerceAtLeast(1f)
            val topPad = 1.0f * density
            val baseY = h - floorH
            val usableH = (baseY - topPad).coerceAtLeast(4f)

            // 하단 기준선
            rect.set(0f, baseY, w, h)
            canvas.drawRoundRect(rect, floorH * 0.5f, floorH * 0.5f, floorPaint)

            if (barShader == null || shaderH != usableH || shaderAccent != accentColor) {
                shaderH = usableH
                shaderAccent = accentColor
                val crest = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.62f)
                val mid = ColorUtils.setAlphaComponent(accentColor, 245)
                val base = ColorUtils.setAlphaComponent(accentColor, 150)
                barShader = LinearGradient(
                    0f,
                    topPad,
                    0f,
                    baseY,
                    intArrayOf(crest, mid, base),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }

            val gap = (w * 0.011f).coerceIn(1.2f * density, 2.4f * density)
            val barW = ((w - gap * (BAR_COUNT - 1)) / BAR_COUNT).coerceAtLeast(1.5f * density)
            val radius = barW * 0.5f
            val minH = (2.1f * density).coerceAtMost(usableH * 0.24f)
            val peakCapH = (1.5f * density).coerceAtLeast(1.5f)
            val peakTint = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.74f)

            barPaint.shader = barShader

            for (i in 0 until BAR_COUNT) {
                val x = i * (barW + gap)
                val v = bars[i]
                val barH = (minH + v * (usableH - minH)).coerceIn(minH, usableH)
                val topY = baseY - barH

                if (v > 0.12f) {
                    glowPaint.color = ColorUtils.setAlphaComponent(
                        accentColor,
                        (v * 56f).roundToInt().coerceIn(0, 60)
                    )
                    val gPad = 0.75f * density
                    rect.set(x - gPad, (topY - gPad).coerceAtLeast(0f), x + barW + gPad, baseY)
                    canvas.drawRoundRect(rect, radius + gPad, radius + gPad, glowPaint)
                }

                barPaint.alpha = if (playing || v > 0.01f) 255 else 110
                rect.set(x, topY, x + barW, baseY)
                canvas.drawRoundRect(rect, radius, radius, barPaint)

                val pk = peaks[i]
                if (pk > 0.08f && pk > v + 0.035f) {
                    val peakY = (baseY - (minH + pk * (usableH - minH))).coerceAtLeast(0f)
                    peakPaint.color = ColorUtils.setAlphaComponent(
                        peakTint,
                        (pk * 225f).roundToInt().coerceIn(72, 235)
                    )
                    rect.set(x, peakY, x + barW, (peakY + peakCapH).coerceAtMost(baseY))
                    canvas.drawRoundRect(rect, peakCapH * 0.5f, peakCapH * 0.5f, peakPaint)
                }
            }
        }

        companion object {
            private const val BAR_COUNT = 32
        }
    }

    /**
     * 다이나믹 아일랜드 우측 3막대 미니 오디오 파형 뷰 (실시간 저·중·고역 FFT 밴드 우선, 미사용 시 부드러운 사인파 폴백)
     */
    private class IslandWaveView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 167, 139, 250)
            style = Paint.Style.FILL
        }
        private val rect = RectF()
        private var accentColor = Color.rgb(167, 139, 250)
        private var phase = 0f
        private var animating = false
        private var animator: ValueAnimator? = null
        private var liveMode = false
        private val liveBands = FloatArray(3)

        fun setAccentColor(colorInt: Int) {
            accentColor = colorInt
            invalidate()
        }

        fun updateLiveBands(low: Float, mid: Float, high: Float) {
            liveMode = true
            liveBands[0] = (liveBands[0] + (low.coerceIn(0f, 1f) - liveBands[0]) * 0.42f)
            liveBands[1] = (liveBands[1] + (mid.coerceIn(0f, 1f) - liveBands[1]) * 0.42f)
            liveBands[2] = (liveBands[2] + (high.coerceIn(0f, 1f) - liveBands[2]) * 0.42f)
            invalidate()
        }

        fun clearLiveBands() {
            liveMode = false
            liveBands.fill(0f)
            invalidate()
        }

        fun setAnimating(active: Boolean) {
            if (animating == active) return
            animating = active
            if (active) {
                animator?.cancel()
                animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
                    duration = 1100L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        phase = it.animatedValue as Float
                        if (!liveMode) invalidate()
                    }
                    start()
                }
            } else {
                animator?.cancel()
                animator = null
                liveMode = false
                liveBands.fill(0f)
                invalidate()
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            animator?.cancel()
            animator = null
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val barCount = 3
            val gap = w * 0.14f
            val barW = (w - gap * (barCount - 1)) / barCount
            val radius = barW / 2f
            paint.color = if (animating) {
                ColorUtils.setAlphaComponent(accentColor, 240)
            } else {
                Color.argb(120, 255, 255, 255)
            }

            for (i in 0 until barCount) {
                val frac = when {
                    animating && liveMode -> (0.22f + liveBands[i] * 0.78f).coerceIn(0.22f, 1f)
                    animating -> {
                        val wave = (sin(phase.toDouble() + i * 1.45) + 1.0) / 2.0
                        (0.28 + wave * 0.72).toFloat()
                    }
                    else -> if (i == 1) 0.45f else 0.28f
                }
                val barH = (h * frac).coerceAtLeast(barW)
                val left = i * (barW + gap)
                val top = (h - barH) / 2f
                rect.set(left, top, left + barW, top + barH)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
        }
    }

    /**
     * 다이나믹 아일랜드 캡슐 내부 분위기 배경 워시 + 20개 미니 파티클 + 듀얼 발광 테두리 림 컨테이너 (GC 0).
     * 가사 텍스트 가독성을 해치지 않는 범위 내에서 42종 곡 분위기 테마에 맞는 애니메이션을 입힙니다.
     */
    private class IslandMoodContainer(context: Context) : LinearLayout(context) {
        private val density = context.resources.displayMetrics.density

        private class MiniParticle(
            var x: Float,
            var y: Float,
            var depth: Float,
            var size: Float,
            var phase: Float,
            var rotDeg: Float,
            var rotSpeed: Float,
        )

        private val particles = Array(20) { i ->
            MiniParticle(
                x = moodHash01(i * 1973 + 17),
                y = moodHash01(i * 9277 + 313),
                depth = 0.45f + moodHash01(i * 5381 + 97) * 0.55f,
                size = 0.75f + moodHash01(i * 4219 + 211) * 0.85f,
                phase = moodHash01(i * 7919 + 53) * 6.2831853f,
                rotDeg = moodHash01(i * 2687 + 41) * 360f,
                rotSpeed = (moodHash01(i * 8111 + 173) - 0.5f) * 120f,
            )
        }

        private var moodTheme: MoodEffectTheme? = null
        private var accentColor: Int = Color.rgb(167, 139, 250)
        private var color0: Int = Color.rgb(167, 139, 250)
        private var color1: Int = Color.rgb(96, 165, 250)
        private var color2: Int = Color.rgb(244, 114, 182)
        private var reactiveBorder: Boolean = true
        private var opacitySetting: Float = 0.88f

        private var topR: Float = 0f
        private var bottomR: Float = 22f * density
        private val cornerRadii = FloatArray(8)
        private val rectF = RectF()
        private val clipPath = Path()
        private val shapePath = Path()
        private val sweepMatrix = Matrix()
        private val specMatrix = Matrix()
        private var rimShader: SweepGradient? = null
        private var specShader: SweepGradient? = null
        private var shaderDirty = true

        private var rmsSmooth = 0f
        private var bassSmooth = 0f
        private var midHighSmooth = 0f
        private var timeSec = 0f
        private var rippleProgress = 1f

        private var liquidGlassEnabled: Boolean =
            CustomSettings.isExtendedLiquidGlassEnabled(context) && CustomSettings.isGlassIslandBlurEnabled(context)
        private var liquidGlassStrength: Float =
            CustomSettings.liquidGlassIntensityMultiplier(CustomSettings.getLiquidGlassTone(context))
        private var liquidGlassCrystal: Boolean =
            CustomSettings.isLiquidGlassCrystalEnabled(context)
        private var glassW = -1f
        private var glassH = -1f
        private var glassCachedPrimary = 0
        private var glassCachedStrength = -1f
        private var glassCachedCrystal = false
        private var meniscusShader: LinearGradient? = null
        private var bounceShader: LinearGradient? = null
        private var bevelShader: LinearGradient? = null
        private val glassMeniscusPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val innerBevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val outerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        init {
            setWillNotDraw(false)
        }

        fun updateCornerRadii(topRadius: Float, bottomRadius: Float) {
            topR = topRadius
            bottomR = bottomRadius
            cornerRadii[0] = topR; cornerRadii[1] = topR
            cornerRadii[2] = topR; cornerRadii[3] = topR
            cornerRadii[4] = bottomR; cornerRadii[5] = bottomR
            cornerRadii[6] = bottomR; cornerRadii[7] = bottomR
            invalidate()
        }

        fun setReactiveBorderEnabled(reactive: Boolean, opacity: Float) {
            reactiveBorder = reactive
            opacitySetting = opacity
            invalidate()
        }

        fun setMoodTheme(theme: MoodEffectTheme?) {
            if (moodTheme != theme) {
                moodTheme = theme
                shaderDirty = true
                invalidate()
            }
        }

        fun triggerColorRipple() {
            rippleProgress = 0f
            invalidate()
        }

        fun setLiquidGlassStyle(enabled: Boolean, strength: Float, crystal: Boolean = false) {
            liquidGlassEnabled = enabled
            liquidGlassStrength = strength.coerceIn(0.5f, 1.4f)
            liquidGlassCrystal = crystal
            glassCachedStrength = -1f
            invalidate()
        }

        private fun ensureGlassShaders(w: Float, h: Float, cPrimary: Int) {
            if (glassW == w && glassH == h && glassCachedPrimary == cPrimary &&
                glassCachedStrength == liquidGlassStrength && glassCachedCrystal == liquidGlassCrystal &&
                meniscusShader != null && bounceShader != null && bevelShader != null
            ) return
            glassW = w
            glassH = h
            glassCachedPrimary = cPrimary
            glassCachedStrength = liquidGlassStrength
            glassCachedCrystal = liquidGlassCrystal
            val topA = ((if (liquidGlassCrystal) 52f else 36f) * liquidGlassStrength).roundToInt().coerceIn(18, 82)
            val midA = ((if (liquidGlassCrystal) 14f else 10f) * liquidGlassStrength).roundToInt().coerceIn(4, 24)
            meniscusShader = LinearGradient(
                0f, 0f, 0f, h * 0.44f,
                intArrayOf(
                    if (liquidGlassCrystal) Color.argb(topA, 240, 250, 255) else Color.argb(topA, 255, 255, 255),
                    if (liquidGlassCrystal) Color.argb(midA, 153, 246, 255) else Color.argb(midA, 255, 255, 255),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.34f, 1f),
                Shader.TileMode.CLAMP,
            )
            val bounceCol = ColorUtils.blendARGB(cPrimary, if (liquidGlassCrystal) Color.rgb(153, 246, 255) else Color.WHITE, 0.58f)
            val bounceA = ((if (liquidGlassCrystal) 28f else 20f) * liquidGlassStrength).roundToInt().coerceIn(10, 48)
            bounceShader = LinearGradient(
                0f, h * 0.80f, 0f, h,
                intArrayOf(Color.TRANSPARENT, ColorUtils.setAlphaComponent(bounceCol, bounceA)),
                null,
                Shader.TileMode.CLAMP,
            )
            if (liquidGlassCrystal) {
                val bevTopA = (138f * liquidGlassStrength).roundToInt().coerceIn(72, 210)
                val bevCyanA = (96f * liquidGlassStrength).roundToInt().coerceIn(48, 150)
                val bevVioletA = (88f * liquidGlassStrength).roundToInt().coerceIn(44, 138)
                val bevBotA = (74f * liquidGlassStrength).roundToInt().coerceIn(36, 120)
                bevelShader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(
                        Color.argb(bevTopA, 255, 255, 255),
                        Color.argb(bevCyanA, 153, 246, 255),
                        Color.argb(22, 248, 250, 252),
                        Color.argb(bevVioletA, 216, 180, 254),
                        Color.argb(bevBotA, 224, 242, 254),
                    ),
                    floatArrayOf(0f, 0.24f, 0.50f, 0.78f, 1f),
                    Shader.TileMode.CLAMP,
                )
            } else {
                val bevTopA = (86f * liquidGlassStrength).roundToInt().coerceIn(48, 128)
                val bevMidA = (12f * liquidGlassStrength).roundToInt().coerceIn(6, 22)
                val bevBotA = (36f * liquidGlassStrength).roundToInt().coerceIn(18, 56)
                bevelShader = LinearGradient(
                    0f, 0f, 0f, h,
                    intArrayOf(Color.argb(bevTopA, 255, 255, 255), Color.argb(bevMidA, 255, 255, 255), Color.argb(bevBotA, 255, 255, 255)),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
        }

        fun setPalette(accent: Int, c0: Int, c1: Int, c2: Int) {
            accentColor = accent
            color0 = c0
            color1 = c1
            color2 = c2
            shaderDirty = true
            invalidate()
        }

        fun stepMood(rms: Float, bass: Float, midHigh: Float, playing: Boolean, dtSec: Float) {
            val dt = dtSec.coerceIn(0.004f, 0.05f)
            val targetMul = if (playing) 1f else 0.2f
            rmsSmooth += ((rms * targetMul) - rmsSmooth) * 0.25f
            bassSmooth += ((bass * targetMul) - bassSmooth) * 0.28f
            midHighSmooth += ((midHigh * targetMul) - midHighSmooth) * 0.25f
            timeSec += dt * (0.85f + rmsSmooth * 0.55f + bassSmooth * 0.35f)
            if (rippleProgress < 1f) {
                rippleProgress = (rippleProgress + dt / 0.65f).coerceAtMost(1f)
            }

            val theme = moodTheme
            val upward = when (theme) {
                MoodEffectTheme.FIRE,
                MoodEffectTheme.LOVE,
                MoodEffectTheme.FIREFLY,
                MoodEffectTheme.DREAM,
                MoodEffectTheme.DAWN,
                MoodEffectTheme.OCEAN,
                MoodEffectTheme.SPRING,
                MoodEffectTheme.SUMMER,
                MoodEffectTheme.LANTERN,
                MoodEffectTheme.BUTTERFLY,
                MoodEffectTheme.COFFEE_CAFE,
                MoodEffectTheme.CHERRY_WINE,
                MoodEffectTheme.UNDERWATER,
                MoodEffectTheme.GOLD_LUXURY,
                MoodEffectTheme.ANIME_MAGIC,
                MoodEffectTheme.CANDLELIGHT,
                MoodEffectTheme.DANDELION,
                MoodEffectTheme.FIRE_SPARKS,
                MoodEffectTheme.GOLDEN_HOUR,
                MoodEffectTheme.PASTEL_CLOUDS -> true
                else -> false
            }
            val fastFall = theme == MoodEffectTheme.RAIN || theme == MoodEffectTheme.STORM || theme == MoodEffectTheme.CYBER ||
                theme == MoodEffectTheme.CITY_RAIN || theme == MoodEffectTheme.METEOR_SHOWER || theme == MoodEffectTheme.BLIZZARD
            val speedScale = when {
                fastFall -> 1.15f
                theme == MoodEffectTheme.CHERRY_BLOSSOM || theme == MoodEffectTheme.SNOW || theme == MoodEffectTheme.SNOWY_NIGHT ||
                    theme == MoodEffectTheme.AUTUMN || theme == MoodEffectTheme.WISTERIA || theme == MoodEffectTheme.BAMBOO_WIND -> 0.24f
                upward -> 0.22f
                else -> 0.14f
            }

            for (p in particles) {
                if (theme == MoodEffectTheme.DESERT || theme == MoodEffectTheme.MIDNIGHT_DRIVE || theme == MoodEffectTheme.CLOUD_SKY ||
                    theme == MoodEffectTheme.MIST_FOG || theme == MoodEffectTheme.PAPER_PLANE || theme == MoodEffectTheme.THUNDER_CLOUD
                ) {
                    val hSpd = when (theme) {
                        MoodEffectTheme.MIDNIGHT_DRIVE -> 0.95f
                        MoodEffectTheme.PAPER_PLANE -> 0.42f
                        MoodEffectTheme.CLOUD_SKY, MoodEffectTheme.MIST_FOG, MoodEffectTheme.THUNDER_CLOUD -> 0.09f
                        else -> 0.36f
                    }
                    p.x += (hSpd * p.depth) * dt
                    if (p.x > 1.08f) p.x -= 1.16f
                } else {
                    val driftX = when {
                        theme == MoodEffectTheme.METEOR_SHOWER -> -0.68f
                        theme == MoodEffectTheme.BLIZZARD -> -0.52f
                        fastFall -> -0.10f
                        theme == MoodEffectTheme.CHERRY_BLOSSOM || theme == MoodEffectTheme.AUTUMN || theme == MoodEffectTheme.ROSE ||
                            theme == MoodEffectTheme.SUNFLOWER || theme == MoodEffectTheme.WISTERIA || theme == MoodEffectTheme.BAMBOO_WIND ||
                            theme == MoodEffectTheme.DANDELION ->
                            sin(timeSec * 2.1f + p.phase) * 0.08f + 0.04f
                        theme == MoodEffectTheme.BUTTERFLY -> sin(timeSec * 3.4f + p.phase) * 0.14f
                        else -> sin(timeSec * 1.4f + p.phase) * 0.045f
                    }
                    p.x += driftX * p.depth * dt
                    p.y += (if (upward) -1f else 1f) * speedScale * p.depth * dt
                    if (p.y > 1.08f) p.y = -0.08f else if (p.y < -0.08f) p.y = 1.08f
                    if (p.x > 1.08f) p.x -= 1.16f else if (p.x < -0.08f) p.x += 1.16f
                }
                p.rotDeg = (p.rotDeg + p.rotSpeed * dt) % 360f
            }
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            shaderDirty = true
        }

        private fun ensureRimShader(w: Float, h: Float) {
            if (!shaderDirty && rimShader != null && specShader != null) return
            shaderDirty = false
            val theme = moodTheme
            val cx = w * 0.5f
            val cy = h * 0.5f
            if (theme == MoodEffectTheme.RAINBOW) {
                rimShader = SweepGradient(
                    cx, cy,
                    intArrayOf(
                        0xFFF43F5E.toInt(), 0xFFF97316.toInt(), 0xFFFACC15.toInt(),
                        0xFF4ADE80.toInt(), 0xFF38BDF8.toInt(), 0xFFA855F7.toInt(), 0xFFF43F5E.toInt(),
                    ),
                    null,
                )
            } else {
                val cA = theme?.primaryColorInt ?: accentColor
                val cB = theme?.secondaryColorInt ?: color1
                val cC = if (theme != null) ColorUtils.blendARGB(cA, cB, 0.5f) else color0
                val pointTouch = if (theme != null) ColorUtils.blendARGB(cA, accentColor, 0.38f) else color2
                rimShader = SweepGradient(
                    cx,
                    cy,
                    if (theme == null) intArrayOf(accentColor, color0, color1, color2, accentColor) else intArrayOf(cA, cB, cC, pointTouch, cA),
                    null,
                )
            }
            val hiBase = theme?.let { ColorUtils.blendARGB(it.primaryColorInt, accentColor, 0.30f) } ?: accentColor
            val hi = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(hiBase, Color.WHITE, 0.65f), 215)
            specShader = SweepGradient(
                cx, cy,
                intArrayOf(Color.TRANSPARENT, hi, Color.TRANSPARENT, Color.TRANSPARENT, hi, Color.TRANSPARENT),
                floatArrayOf(0f, 0.09f, 0.20f, 0.50f, 0.59f, 0.70f),
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 2f || h <= 2f) return

            val theme = moodTheme
            val cPrimary = theme?.primaryColorInt ?: accentColor
            val cSecondary = theme?.secondaryColorInt ?: color1

            rectF.set(0f, 0f, w, h)
            clipPath.rewind()
            clipPath.addRoundRect(rectF, cornerRadii, Path.Direction.CW)

            canvas.save()
            canvas.clipPath(clipPath)

            // 1. 캡슐 내부 은은한 분위기 그라데이션 워시 (텍스트 가독성 보존을 위해 알파 14~48로 절제)
            val topTint = ColorUtils.setAlphaComponent(cPrimary, (24f + rmsSmooth * 20f).roundToInt().coerceIn(14, 48))
            val botTint = ColorUtils.setAlphaComponent(cSecondary, (18f + bassSmooth * 22f).roundToInt().coerceIn(12, 46))
            washPaint.shader = LinearGradient(0f, 0f, w, h, topTint, botTint, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, washPaint)
            washPaint.shader = null

            // 2. 캡슐 내부 60종 분위기별 미니 이펙트 입자
            val pAlpha = (78f + rmsSmooth * 48f + midHighSmooth * 44f).roundToInt().coerceIn(60, 175)
            when (theme) {
                MoodEffectTheme.RAIN, MoodEffectTheme.STORM, MoodEffectTheme.BREAKUP,
                MoodEffectTheme.CITY_RAIN, MoodEffectTheme.THUNDER_CLOUD -> {
                    particlePaint.style = Paint.Style.STROKE
                    particlePaint.strokeWidth = 1.0f * density
                    for (i in particles.indices) {
                        val p = particles[i]
                        val px = p.x * w
                        val py = p.y * h
                        val len = (5f + 5f * p.depth) * density
                        val col = if (theme == MoodEffectTheme.CITY_RAIN && i % 3 == 0) cPrimary else cSecondary
                        particlePaint.color = ColorUtils.setAlphaComponent(col, pAlpha)
                        canvas.drawLine(px, py, px - 1.2f * density, py + len, particlePaint)
                    }
                }
                MoodEffectTheme.METEOR_SHOWER, MoodEffectTheme.FIRE_SPARKS -> {
                    particlePaint.style = Paint.Style.STROKE
                    particlePaint.strokeWidth = 1.35f * density
                    for (i in 0 until 12) {
                        val p = particles[i]
                        val px = p.x * w
                        val py = p.y * h
                        val len = (9f + 7f * p.depth) * density
                        val col = if (i % 2 == 0) cPrimary else cSecondary
                        particlePaint.color = ColorUtils.setAlphaComponent(col, pAlpha)
                        if (theme == MoodEffectTheme.METEOR_SHOWER) {
                            canvas.drawLine(px + len * 0.7f, py - len * 0.6f, px, py, particlePaint)
                        } else {
                            canvas.drawLine(px, py, px + sin(p.phase) * len * 0.4f, py + len * 0.65f, particlePaint)
                        }
                    }
                }
                MoodEffectTheme.MIDNIGHT_DRIVE, MoodEffectTheme.DESERT, MoodEffectTheme.PAPER_PLANE -> {
                    particlePaint.style = Paint.Style.STROKE
                    particlePaint.strokeWidth = 1.25f * density
                    for (i in particles.indices) {
                        val p = particles[i]
                        val px = p.x * w
                        val py = p.y * h
                        val len = (if (theme == MoodEffectTheme.MIDNIGHT_DRIVE) 14f else 8f) * p.depth * density
                        val col = if (i % 2 == 0) cPrimary else cSecondary
                        particlePaint.color = ColorUtils.setAlphaComponent(col, pAlpha)
                        canvas.drawLine(px - len, py, px, py, particlePaint)
                    }
                }
                MoodEffectTheme.SNOW, MoodEffectTheme.WINTER, MoodEffectTheme.SNOWY_NIGHT,
                MoodEffectTheme.BLIZZARD, MoodEffectTheme.DANDELION -> {
                    particlePaint.style = Paint.Style.FILL
                    for (i in particles.indices) {
                        val p = particles[i]
                        val col = if ((theme == MoodEffectTheme.SNOWY_NIGHT || theme == MoodEffectTheme.DANDELION) && i % 3 == 0) cPrimary else Color.WHITE
                        particlePaint.color = ColorUtils.setAlphaComponent(col, pAlpha)
                        canvas.drawCircle(p.x * w, p.y * h, (1.2f + p.size * 0.9f) * density, particlePaint)
                    }
                }
                MoodEffectTheme.BUTTERFLY -> {
                    particlePaint.style = Paint.Style.FILL
                    for (i in 0 until 10) {
                        val p = particles[i]
                        val px = p.x * w
                        val py = p.y * h
                        val flap = 0.35f + 0.65f * abs(sin(timeSec * 8f + p.phase))
                        val sz = 3.2f * p.size * density
                        val wx = sz * flap
                        particlePaint.color = ColorUtils.setAlphaComponent(if (i % 2 == 0) cPrimary else cSecondary, pAlpha)
                        shapePath.rewind()
                        shapePath.moveTo(px, py)
                        shapePath.cubicTo(px + wx * 0.6f, py - sz * 0.85f, px + wx, py - sz * 0.2f, px, py + sz * 0.4f)
                        shapePath.cubicTo(px - wx, py - sz * 0.2f, px - wx * 0.6f, py - sz * 0.85f, px, py)
                        shapePath.close()
                        canvas.drawPath(shapePath, particlePaint)
                    }
                }
                MoodEffectTheme.CHERRY_BLOSSOM,
                MoodEffectTheme.ROSE,
                MoodEffectTheme.AUTUMN,
                MoodEffectTheme.FOREST,
                MoodEffectTheme.SPRING,
                MoodEffectTheme.SUNFLOWER,
                MoodEffectTheme.WISTERIA,
                MoodEffectTheme.BAMBOO_WIND -> {
                    particlePaint.style = Paint.Style.FILL
                    for (i in particles.indices) {
                        val p = particles[i]
                        val px = p.x * w
                        val py = p.y * h
                        particlePaint.color = ColorUtils.setAlphaComponent(if (i % 2 == 0) cPrimary else cSecondary, pAlpha)
                        canvas.save()
                        canvas.rotate(p.rotDeg, px, py)
                        val r = 2.6f * p.size * density
                        shapePath.rewind()
                        shapePath.moveTo(px, py - r)
                        shapePath.cubicTo(px + r * 0.7f, py - r * 0.4f, px + r * 0.7f, py + r * 0.4f, px, py + r)
                        shapePath.cubicTo(px - r * 0.7f, py + r * 0.4f, px - r * 0.7f, py - r * 0.4f, px, py - r)
                        shapePath.close()
                        canvas.drawPath(shapePath, particlePaint)
                        canvas.restore()
                    }
                }
                MoodEffectTheme.AURORA, MoodEffectTheme.OCEAN, MoodEffectTheme.RAINBOW, MoodEffectTheme.CLOUD_SKY,
                MoodEffectTheme.MIST_FOG, MoodEffectTheme.PASTEL_CLOUDS, MoodEffectTheme.MIDNIGHT_OCEAN -> {
                    shapePath.rewind()
                    shapePath.moveTo(0f, h)
                    var x = 0f
                    val step = (w / 14f).coerceAtLeast(10f)
                    while (x <= w + step) {
                        val u = x / w.coerceAtLeast(1f)
                        val wy = h * 0.62f + sin(u * 4.5f + timeSec * 1.8f) * 6f * density
                        shapePath.lineTo(x, wy)
                        x += step
                    }
                    shapePath.lineTo(w, h)
                    shapePath.close()
                    particlePaint.style = Paint.Style.FILL
                    particlePaint.color = ColorUtils.setAlphaComponent(cPrimary, (34f + rmsSmooth * 30f).roundToInt().coerceIn(22, 72))
                    canvas.drawPath(shapePath, particlePaint)
                }
                MoodEffectTheme.WATER_RIPPLE, MoodEffectTheme.UNDERWATER, MoodEffectTheme.CHERRY_WINE,
                MoodEffectTheme.VINYL_LOUNGE -> {
                    particlePaint.style = Paint.Style.STROKE
                    particlePaint.strokeWidth = 1.0f * density
                    for (i in 0 until 12) {
                        val p = particles[i]
                        particlePaint.color = ColorUtils.setAlphaComponent(if (i % 2 == 0) cPrimary else cSecondary, pAlpha)
                        canvas.drawCircle(p.x * w, p.y * h, (1.8f + p.size * 1.6f) * density, particlePaint)
                    }
                }
                MoodEffectTheme.LOVE -> {
                    particlePaint.style = Paint.Style.FILL
                    for (i in 0 until 10) {
                        val p = particles[i]
                        val px = p.x * w
                        val py = p.y * h
                        val sz = 2.5f * p.size * density
                        particlePaint.color = ColorUtils.setAlphaComponent(if (i % 2 == 0) cPrimary else cSecondary, pAlpha)
                        shapePath.rewind()
                        shapePath.moveTo(px, py + sz * 0.4f)
                        shapePath.cubicTo(px - sz, py - sz * 0.2f, px - sz * 0.5f, py - sz * 0.9f, px, py - sz * 0.3f)
                        shapePath.cubicTo(px + sz * 0.5f, py - sz * 0.9f, px + sz, py - sz * 0.2f, px, py + sz * 0.4f)
                        shapePath.close()
                        canvas.drawPath(shapePath, particlePaint)
                    }
                }
                MoodEffectTheme.GOLD_LUXURY, MoodEffectTheme.ANIME_MAGIC, MoodEffectTheme.NIGHT_SKY, MoodEffectTheme.SPACE,
                MoodEffectTheme.COSMIC_DUST, MoodEffectTheme.SUN_GLINT, MoodEffectTheme.CRYSTAL_PRISM,
                MoodEffectTheme.GOLDEN_HOUR, MoodEffectTheme.CANDLELIGHT, null -> {
                    particlePaint.style = Paint.Style.FILL
                    val thirdCol = if (theme == null) color2 else cSecondary
                    for (i in particles.indices) {
                        val p = particles[i]
                        val px = p.x * w
                        val py = p.y * h
                        val tw = 0.45f + 0.55f * ((sin(timeSec * 3.8f + p.phase) + 1f) * 0.5f)
                        val col = when (i % 3) {
                            0 -> cPrimary
                            1 -> cSecondary
                            else -> thirdCol
                        }
                        particlePaint.color = ColorUtils.setAlphaComponent(col, (pAlpha * tw).roundToInt().coerceIn(28, 175))
                        if (i % 3 == 0) {
                            val arm = (2.8f + p.size * 1.2f) * density * tw
                            val inn = arm * 0.25f
                            shapePath.rewind()
                            shapePath.moveTo(px, py - arm); shapePath.lineTo(px + inn, py - inn)
                            shapePath.lineTo(px + arm, py); shapePath.lineTo(px + inn, py + inn)
                            shapePath.lineTo(px, py + arm); shapePath.lineTo(px - inn, py + inn)
                            shapePath.lineTo(px - arm, py); shapePath.lineTo(px - inn, py - inn)
                            shapePath.close()
                            canvas.drawPath(shapePath, particlePaint)
                        } else {
                            canvas.drawCircle(px, py, (1.1f + p.size * 0.85f) * density, particlePaint)
                        }
                    }
                }
                else -> {
                    // 풍등·카페·불꽃·노을·불꽃놀이·클럽·네온·사이버·반딧불·꿈·레트로·붉은달·달빛·새벽 또는 기본 보케
                    particlePaint.style = Paint.Style.FILL
                    for (i in particles.indices) {
                        val p = particles[i]
                        val tw = 0.40f + 0.60f * ((sin(timeSec * 3.2f + p.phase) + 1f) * 0.5f)
                        val baseCol = if (i % 2 == 0) cPrimary else cSecondary
                        val col = if (theme != null && i % 5 == 0) ColorUtils.blendARGB(baseCol, accentColor, 0.38f) else baseCol
                        particlePaint.color = ColorUtils.setAlphaComponent(col, (pAlpha * tw).roundToInt().coerceIn(24, 165))
                        canvas.drawCircle(p.x * w, p.y * h, (1.15f + p.size * 0.95f) * density, particlePaint)
                    }
                }
            }
            if (rippleProgress < 0.995f) {
                val inv = 1f - rippleProgress.coerceIn(0f, 1f)
                val eased = 1f - inv * inv * inv
                val waveY = h * eased
                val bandH = 14f * density
                val crestAlpha = (sin(rippleProgress * PI.toFloat()).coerceIn(0f, 1f) * 115f).roundToInt().coerceIn(0, 120)
                if (crestAlpha > 2) {
                    val waveColor = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(cPrimary, accentColor, 0.45f), crestAlpha)
                    washPaint.shader = LinearGradient(
                        0f, (waveY - bandH).coerceAtLeast(0f),
                        0f, (waveY + bandH).coerceAtMost(h),
                        intArrayOf(Color.TRANSPARENT, waveColor, Color.TRANSPARENT),
                        null,
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawRect(0f, (waveY - bandH).coerceAtLeast(0f), w, (waveY + bandH).coerceAtMost(h), washPaint)
                    washPaint.shader = null
                }
            }
            if (liquidGlassEnabled) {
                ensureGlassShaders(w, h, cPrimary)
                glassMeniscusPaint.shader = meniscusShader
                canvas.drawRect(0f, 0f, w, h * 0.44f, glassMeniscusPaint)
                glassMeniscusPaint.shader = bounceShader
                canvas.drawRect(0f, h * 0.80f, w, h, glassMeniscusPaint)
                glassMeniscusPaint.shader = null
            }
            particlePaint.style = Paint.Style.FILL
            canvas.restore()
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            ensureRimShader(w, h)
            val rimStroke = (1.45f + bassSmooth * 0.60f) * density
            val inset = rimStroke * 0.5f
            rectF.set(inset, inset, w - inset, h - inset)
            val rT = (topR - inset).coerceAtLeast(0f)
            val rB = (bottomR - inset).coerceAtLeast(0f)
            cornerRadii[0] = rT; cornerRadii[1] = rT
            cornerRadii[2] = rT; cornerRadii[3] = rT
            cornerRadii[4] = rB; cornerRadii[5] = rB
            cornerRadii[6] = rB; cornerRadii[7] = rB

            clipPath.rewind()
            clipPath.addRoundRect(rectF, cornerRadii, Path.Direction.CW)

            val cx = w * 0.5f
            val cy = h * 0.5f
            sweepMatrix.setRotate((timeSec * 36f) % 360f, cx, cy)
            rimShader?.setLocalMatrix(sweepMatrix)
            specMatrix.setRotate((-(timeSec * 52f) % 360f + 360f) % 360f, cx, cy)
            specShader?.setLocalMatrix(specMatrix)

            // 외곽 부드러운 할로 림
            outerRimPaint.shader = rimShader
            outerRimPaint.strokeWidth = rimStroke * 2.1f
            val baseA = if (reactiveBorder) {
                (opacitySetting * (94f + rmsSmooth * 74f + bassSmooth * 56f)).roundToInt()
            } else {
                (opacitySetting * 78f).roundToInt()
            }
            outerRimPaint.alpha = (baseA * 0.36f).roundToInt().coerceIn(22, 92)
            canvas.drawPath(clipPath, outerRimPaint)

            // 주 코어 발광 림
            rimPaint.shader = rimShader
            rimPaint.strokeWidth = rimStroke
            rimPaint.alpha = baseA.coerceIn(54, 224)
            canvas.drawPath(clipPath, rimPaint)

            // 역회전 스페큘러 하이라이트 림
            rimPaint.shader = specShader
            rimPaint.strokeWidth = rimStroke * 1.15f
            rimPaint.alpha = ((0.52f + midHighSmooth * 0.32f) * opacitySetting * 255f).roundToInt().coerceIn(40, 225)
            canvas.drawPath(clipPath, rimPaint)

            if (liquidGlassEnabled) {
                ensureGlassShaders(w, h, moodTheme?.primaryColorInt ?: accentColor)
                val bevelInset = rimStroke * 0.85f
                rectF.set(bevelInset, bevelInset, w - bevelInset, h - bevelInset)
                val brT = (topR - bevelInset).coerceAtLeast(0f)
                val brB = (bottomR - bevelInset).coerceAtLeast(0f)
                cornerRadii[0] = brT; cornerRadii[1] = brT
                cornerRadii[2] = brT; cornerRadii[3] = brT
                cornerRadii[4] = brB; cornerRadii[5] = brB
                cornerRadii[6] = brB; cornerRadii[7] = brB
                clipPath.rewind()
                clipPath.addRoundRect(rectF, cornerRadii, Path.Direction.CW)
                innerBevelPaint.shader = bevelShader
                innerBevelPaint.strokeWidth = 0.85f * density
                canvas.drawPath(clipPath, innerBevelPaint)
                innerBevelPaint.shader = null
            }

            outerRimPaint.shader = null
            rimPaint.shader = null
        }
    }
}
