package com.prism.music.custom

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
import kotlin.math.abs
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

    private val controlsDivider: View
    private val controlsRow: LinearLayout
    private val songCaption: TextView
    private val playPauseBtn: TextView

    private val islandBg = GradientDrawable()
    private val artBg = GradientDrawable()

    // 실시간 오디오 호흡 테두리 렌더링 리소스 (사전 할당, GC 0)
    private val rimPath = Path()
    private val rimRect = RectF()
    private val rimRadii = FloatArray(8)
    private val rimMatrix = Matrix()
    private val rimGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rimStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var rimShader: SweepGradient? = null
    private var rimShaderW = -1f
    private var rimShaderH = -1f
    private var rimShaderAccent = 0
    private var accentColorInt: Int = Color.rgb(167, 139, 250)
    private var audioRms: Float = 0f
    private var audioBass: Float = 0f
    private var audioMidHigh: Float = 0f
    private var rimAngleDeg: Float = 0f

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

        // 우측 미니 라이브 파형 인디케이터
        waveView = IslandWaveView(context)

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
        islandContainer.addView(controlsDivider)
        islandContainer.addView(songCaption)
        islandContainer.addView(controlsRow)
        addView(islandContainer)

        mainRow.setOnTouchListener { _, event -> handleMainTouch(event) }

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
        val strokeAlpha = (config.opacity * 46f).roundToInt().coerceIn(18, 56)

        islandBg.setColor(Color.argb(alphaInt, 10, 11, 16))
        islandBg.setStroke(dp(1f), Color.argb(strokeAlpha, 255, 255, 255))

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
        val bottomPad = dp(9f * s)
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

        // 우측 파형 인디케이터 크기
        val waveW = dp(16f * s)
        val waveH = dp(14f * s)
        waveView.layoutParams = LinearLayout.LayoutParams(waveW, waveH).apply {
            marginStart = dp(8f * s)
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

    fun setPlaying(isPlaying: Boolean) {
        playingState = isPlaying
        playPauseBtn.text = if (isPlaying) "⏸" else "▶"
        waveView.setAnimating(isPlaying)
        if (!isPlaying) {
            clearAudioPulse()
        }
        islandContainer.animate()
            .alpha(if (isPlaying) 1f else 0.78f)
            .setDuration(200L)
            .start()
    }

    fun setAccentColor(colorInt: Int) {
        accentColorInt = colorInt
        rimShaderAccent = 0
        waveView.setAccentColor(colorInt)
        invalidate()
    }

    fun updateAudioPulse(rms: Float, bass: Float, midHigh: Float, lowBand: Float, midBand: Float, highBand: Float) {
        if (!currentConfig.audioReactiveBorder) return
        audioRms = rms.coerceIn(0f, 1f)
        audioBass = bass.coerceIn(0f, 1f)
        audioMidHigh = midHigh.coerceIn(0f, 1f)
        rimAngleDeg = (rimAngleDeg + 2.0f + audioRms * 3.2f + audioBass * 4.6f) % 360f
        waveView.updateLiveBands(lowBand, midBand, highBand)
        invalidate()
    }

    fun clearAudioPulse() {
        audioRms = 0f
        audioBass = 0f
        audioMidHigh = 0f
        waveView.clearLiveBands()
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!currentConfig.audioReactiveBorder) return
        val energy = (audioRms * 0.55f + audioBass * 0.75f + audioMidHigh * 0.25f).coerceIn(0f, 1f)
        if (!playingState && energy <= 0.01f) return

        val cw = islandContainer.width.toFloat()
        val ch = islandContainer.height.toFloat()
        if (cw <= 4f || ch <= 4f) return

        val left = islandContainer.left.toFloat() + islandContainer.translationX
        val top = islandContainer.top.toFloat() + islandContainer.translationY
        val inset = 0.85f * density
        rimRect.set(left + inset, top + inset, left + cw - inset, top + ch - inset)

        val s = currentConfig.scale.coerceIn(FloatingLyricsConfig.SCALE_RANGE)
        val bottomR = (22f * s * density - inset).coerceAtLeast(0f)
        val topR = if (currentConfig.style == FloatingIslandStyle.NOTCH_CONNECTED) 0f else (24f * s * density - inset).coerceAtLeast(0f)
        rimRadii[0] = topR; rimRadii[1] = topR; rimRadii[2] = topR; rimRadii[3] = topR
        rimRadii[4] = bottomR; rimRadii[5] = bottomR; rimRadii[6] = bottomR; rimRadii[7] = bottomR

        rimPath.rewind()
        rimPath.addRoundRect(rimRect, rimRadii, Path.Direction.CW)

        val cx = rimRect.centerX()
        val cy = rimRect.centerY()
        if (rimShader == null || rimShaderW != cw || rimShaderH != ch || rimShaderAccent != accentColorInt) {
            rimShaderW = cw
            rimShaderH = ch
            rimShaderAccent = accentColorInt
            val bright = ColorUtils.blendARGB(accentColorInt, Color.WHITE, 0.45f)
            val soft = ColorUtils.setAlphaComponent(accentColorInt, 110)
            val dim = ColorUtils.setAlphaComponent(accentColorInt, 38)
            rimShader = SweepGradient(
                cx,
                cy,
                intArrayOf(dim, soft, bright, accentColorInt, soft, dim),
                floatArrayOf(0f, 0.18f, 0.42f, 0.58f, 0.82f, 1f),
            )
        }

        rimMatrix.reset()
        rimMatrix.setRotate(rimAngleDeg, cx, cy)
        rimShader?.setLocalMatrix(rimMatrix)

        val glowAlpha = ((0.16f + audioRms * 0.22f + audioBass * 0.26f) * 255f).roundToInt().coerceIn(28, 175)
        val strokeAlpha = ((0.40f + audioRms * 0.26f + audioBass * 0.30f) * 255f).roundToInt().coerceIn(85, 245)

        rimGlowPaint.shader = rimShader
        rimGlowPaint.alpha = glowAlpha
        rimGlowPaint.strokeWidth = (2.3f + audioBass * 2.1f) * density
        canvas.drawPath(rimPath, rimGlowPaint)

        rimStrokePaint.shader = rimShader
        rimStrokePaint.alpha = strokeAlpha
        rimStrokePaint.strokeWidth = (1.0f + audioBass * 0.65f) * density
        canvas.drawPath(rimPath, rimStrokePaint)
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
        textColumn.animate().cancel()
        islandContainer.animate().cancel()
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
