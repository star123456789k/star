package com.prism.music.custom

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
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
import kotlin.math.abs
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

    private val islandContainer: LinearLayout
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

        islandContainer = LinearLayout(context).apply {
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
            setTextColor(Color.argb(220, 206, 224, 255))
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
        val alphaInt = (config.opacity * 255f).roundToInt().coerceIn(85, 255)
        islandBg.setColor(Color.argb(alphaInt, 10, 11, 16))
        applyBorderTint(config)

        val bottomR = dp(22f * s).toFloat()
        val topR = if (config.style == FloatingIslandStyle.NOTCH_CONNECTED) 0f else dp(24f * s).toFloat()
        islandBg.cornerRadii = floatArrayOf(topR, topR, topR, topR, bottomR, bottomR, bottomR, bottomR)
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
        val strokeAlpha = (config.opacity * 46f).roundToInt().coerceIn(18, 56)
        val borderColor = if (config.audioReactiveBorder) {
            ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(accentColorInt, Color.WHITE, 0.35f),
                (config.opacity * 64f).roundToInt().coerceIn(26, 74)
            )
        } else {
            Color.argb(strokeAlpha, 255, 255, 255)
        }
        islandBg.setStroke(dp(1f), borderColor)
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
        invalidate()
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
}
