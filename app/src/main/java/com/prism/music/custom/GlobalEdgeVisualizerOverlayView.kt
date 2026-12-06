package com.prism.music.custom

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.view.RoundedCorner
import android.view.View
import android.view.WindowInsets
import androidx.core.graphics.ColorUtils
import com.prism.music.data.prefs.VisualizerStyle
import com.prism.music.playback.ReactiveAudioFrame
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 다이나믹 아일랜드 / 이펙트 전용 모드 시 화면 전체 가장자리와 라운드 코너까지 매끄럽게 감싸는
 * 슬림한 전역 분위기·오디오 반응형 링 오버레이.
 *
 * - 다른 앱 작업이나 터치를 전혀 방해하지 않도록 베젤 외곽(약 2~11dp)에만 얇고 은은하게 빛납니다.
 * - 기기 하드웨어 라운드 코너 반경을 자동 감지(API 31+)해 둥근 모서리까지 끊김 없이 링으로 연결합니다.
 * - 28종 곡 분위기 테마에 따라 링 그라데이션 패턴과 베젤 마이크로 이펙트(빗방울·눈결정·꽃잎·네온 러너·번개·별빛 등)가 달라집니다.
 */
class GlobalEdgeVisualizerOverlayView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density

    private var style: VisualizerStyle = VisualizerStyle.AUTO
    private var melodyClassic: Boolean = false
    private var intensityMul: Float = FloatingLyricsConfig.DEFAULT_EDGE_INTENSITY

    private var accentColor: Int = Color.rgb(167, 139, 250)
    private var color0: Int = Color.rgb(167, 139, 250)
    private var color1: Int = Color.rgb(96, 165, 250)
    private var color2: Int = Color.rgb(244, 114, 182)
    private var activeMoodTheme: MoodEffectTheme? = null

    private var cornerTL = 28f * density
    private var cornerTR = 28f * density
    private var cornerBR = 28f * density
    private var cornerBL = 28f * density

    // 오디오 물리 상태 (GC 0)
    private var presence = 0f
    private var rmsSmooth = 0f
    private var bassSmooth = 0f
    private var midHighSmooth = 0f
    private var kickImpulse = 0f
    private var bassBounce = 0f
    private var prevBass = 0f
    private var auroraTime = 0f
    private var prevMoodAlpha = 0f
    private var prevTheme: MoodEffectTheme? = null

    // 오토 씬 분류기
    private var autoBassAvg = 0f
    private var autoMidAvg = 0f
    private var autoRmsAvg = 0f
    private var autoKickDensity = 0f
    private var autoDwellSec = 0f
    private var autoTargetBass = false
    private var sceneBlend = 0f

    // 베젤 외곽 2~10dp 안에 머무는 경량 마이크로 이펙트 풀 (24개 사전 할당, GC 0)
    private class EdgeMicroParticle(
        var pos: Float, // 0f..1f 진행도 (좌/우 변 또는 전체 둘레)
        var offsetFrac: Float, // 베젤로부터의 얇은 거리 (0.15f..1f)
        var speed: Float,
        var phase: Float,
        var sizeScale: Float,
        var rotDeg: Float,
        var rotSpeed: Float,
        val slot: Int,
    )

    private val microParticles = Array(MICRO_PARTICLE_COUNT) { i ->
        EdgeMicroParticle(
            pos = ((i * 0.618034f) % 1f),
            offsetFrac = 0.20f + (i % 5) * 0.16f,
            speed = 0.06f + (i % 6) * 0.022f,
            phase = i * 1.37f,
            sizeScale = 0.72f + (i % 4) * 0.22f,
            rotDeg = (i * 43f) % 360f,
            rotSpeed = ((i % 5) - 2) * 32f,
            slot = i,
        )
    }

    private val borderPath = Path()
    private val microPath = Path()
    private val borderRect = RectF()
    private val borderRadii = FloatArray(8)

    private var sweepShader: SweepGradient? = null
    private var neonRunnerShader: SweepGradient? = null
    private val sweepMatrix = Matrix()
    private var paletteDirty = true

    private val outerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val midAuraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val coreRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val microPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    fun setVisualizerStyle(nextStyle: VisualizerStyle, nextMelodyClassic: Boolean) {
        style = nextStyle
        melodyClassic = nextMelodyClassic
        if (nextStyle == VisualizerStyle.OFF && activeMoodTheme == null) {
            clearImmediate()
        }
        postInvalidateOnAnimation()
    }

    fun setPalette(accent: Int, c0: Int, c1: Int, c2: Int) {
        accentColor = accent
        color0 = c0
        color1 = c1
        color2 = c2
        paletteDirty = true
        postInvalidateOnAnimation()
    }

    fun setMoodTheme(theme: MoodEffectTheme?) {
        if (activeMoodTheme != theme) {
            prevTheme = activeMoodTheme
            prevMoodAlpha = if (prevTheme != null) 1f else 0f
            activeMoodTheme = theme
            paletteDirty = true
            postInvalidateOnAnimation()
        }
    }

    fun setIntensity(intensity: Float) {
        intensityMul = intensity.coerceIn(FloatingLyricsConfig.EDGE_INTENSITY_RANGE)
        postInvalidateOnAnimation()
    }

    fun clearImmediate() {
        presence = 0f
        rmsSmooth = 0f
        bassSmooth = 0f
        midHighSmooth = 0f
        kickImpulse = 0f
        bassBounce = 0f
        prevBass = 0f
        sceneBlend = 0f
        autoTargetBass = false
        autoDwellSec = 0f
        invalidate()
    }

    /**
     * 60fps 주기로 오디오 프레임을 반영합니다.
     * 일시정지 후 페이드아웃이 완전히 끝나면 false를 반환합니다.
     */
    fun stepAudio(frame: ReactiveAudioFrame, playing: Boolean, dtSec: Float): Boolean {
        val dt = dtSec.coerceIn(0.004f, 0.05f)
        val hasEffect = style != VisualizerStyle.OFF || activeMoodTheme != null
        if (!hasEffect) {
            presence = 0f
            return false
        }

        presence = if (playing) {
            (presence + dt / 0.35f).coerceAtMost(1f)
        } else {
            (presence - dt / 0.60f).coerceAtLeast(0f)
        }
        val pEase = presence * presence * (3f - 2f * presence)

        val tRms = frame.rmsEnergy * pEase
        val tBass = frame.bassImpact * pEase
        val tMid = frame.midHighEnergy * pEase

        val attack = 1f - exp((-dt / 0.036f).toDouble()).toFloat()
        val release = 1f - exp((-dt / 0.16f).toDouble()).toFloat()
        rmsSmooth += (tRms - rmsSmooth) * if (tRms > rmsSmooth) attack else release
        bassSmooth += (tBass - bassSmooth) * if (tBass > bassSmooth) attack else release
        midHighSmooth += (tMid - midHighSmooth) * if (tMid > midHighSmooth) attack else release

        val risingKick = playing && tBass >= 0.46f && (prevBass < 0.44f || tBass - prevBass >= 0.14f)
        if (risingKick) {
            kickImpulse = maxOf(kickImpulse, (tBass * 1.05f).coerceIn(0.32f, 1.0f))
        }
        kickImpulse *= exp((-dt / 0.15f).toDouble()).toFloat()
        if (kickImpulse < 0.005f) kickImpulse = 0f

        val bounceTarget = (tBass * 0.62f + kickImpulse * 0.42f).coerceIn(0f, 1.0f)
        bassBounce += (bounceTarget - bassBounce) * if (bounceTarget > bassBounce) 0.35f else 0.14f

        val timeSpeed = when (activeMoodTheme) {
            MoodEffectTheme.NEON_CITY, MoodEffectTheme.CYBER, MoodEffectTheme.CLUB -> 1.45f
            MoodEffectTheme.STORM, MoodEffectTheme.FIRE, MoodEffectTheme.FIREWORKS -> 1.25f
            MoodEffectTheme.MOONLIGHT, MoodEffectTheme.DREAM, MoodEffectTheme.NOSTALGIA -> 0.68f
            else -> 0.92f
        }
        auroraTime += dt * (timeSpeed + rmsSmooth * 0.55f + bassBounce * 0.32f) * (0.28f + 0.72f * pEase)

        if (prevMoodAlpha > 0f) {
            prevMoodAlpha = (prevMoodAlpha - dt / 0.85f).coerceAtLeast(0f)
            if (prevMoodAlpha <= 0f) prevTheme = null
        }

        when (style) {
            VisualizerStyle.MELODY -> sceneBlend = 0f
            VisualizerStyle.BASS -> sceneBlend = 1f
            VisualizerStyle.AUTO -> {
                val slow = 1f - exp((-dt / 1.75f).toDouble()).toFloat()
                autoBassAvg += (tBass - autoBassAvg) * slow
                autoMidAvg += (tMid - autoMidAvg) * slow
                autoRmsAvg += (tRms - autoRmsAvg) * slow
                val kDecay = exp((-dt / 2.2f).toDouble()).toFloat()
                autoKickDensity = (autoKickDensity * kDecay + if (risingKick) 0.36f else 0f).coerceIn(0f, 1.3f)
                val bScore = (autoKickDensity * 0.46f + autoBassAvg * 0.34f + autoRmsAvg * 0.18f).coerceIn(0f, 1.3f)

                if (playing) autoDwellSec += dt
                if (!autoTargetBass && autoDwellSec >= 2.2f && bScore >= 0.52f) {
                    autoTargetBass = true
                    autoDwellSec = 0f
                } else if (autoTargetBass && autoDwellSec >= 2.6f && bScore <= 0.34f) {
                    autoTargetBass = false
                    autoDwellSec = 0f
                }
                val target = if (autoTargetBass) 1f else 0f
                sceneBlend += (target - sceneBlend).coerceIn(-dt / 1.15f, dt / 1.15f)
            }
            VisualizerStyle.OFF -> sceneBlend = 0f
        }

        stepMicroParticles(dt)
        prevBass = tBass
        invalidate()
        return playing || presence > 0.008f
    }

    private fun stepMicroParticles(dt: Float) {
        val theme = activeMoodTheme ?: return
        val dir = when (theme) {
            MoodEffectTheme.FIRE,
            MoodEffectTheme.LOVE,
            MoodEffectTheme.FIREFLY,
            MoodEffectTheme.DREAM,
            MoodEffectTheme.DAWN,
            MoodEffectTheme.OCEAN,
            MoodEffectTheme.SPRING,
            MoodEffectTheme.SUMMER -> -1f
            else -> 1f
        }
        val speedScale = when (theme) {
            MoodEffectTheme.RAIN, MoodEffectTheme.STORM -> 3.4f
            MoodEffectTheme.CYBER -> 2.1f
            MoodEffectTheme.SNOW, MoodEffectTheme.WINTER, MoodEffectTheme.CHERRY_BLOSSOM -> 0.85f
            MoodEffectTheme.MOONLIGHT, MoodEffectTheme.DREAM, MoodEffectTheme.NOSTALGIA -> 0.52f
            else -> 1.0f
        }
        for (p in microParticles) {
            p.pos += dir * p.speed * speedScale * dt
            if (p.pos > 1.06f) p.pos -= 1.12f
            else if (p.pos < -0.06f) p.pos += 1.12f
            p.rotDeg = (p.rotDeg + p.rotSpeed * dt) % 360f
        }
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        updateCornerRadii(insets)
        return super.onApplyWindowInsets(insets)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        paletteDirty = true
        updateCornerRadii(rootWindowInsets)
    }

    private fun updateCornerRadii(insets: WindowInsets?) {
        val fallback = 28f * density
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && insets != null) {
            val tl = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
            val tr = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat() ?: 0f
            val br = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat() ?: 0f
            val bl = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f
            cornerTL = if (tl > 6f) tl else fallback
            cornerTR = if (tr > 6f) tr else fallback
            cornerBR = if (br > 6f) br else fallback
            cornerBL = if (bl > 6f) bl else fallback
        } else {
            cornerTL = fallback
            cornerTR = fallback
            cornerBR = fallback
            cornerBL = fallback
        }
    }

    private fun ensureShaders(w: Float, h: Float) {
        if (!paletteDirty && sweepShader != null) return
        paletteDirty = false

        val theme = activeMoodTheme
        val ringPalette = themeRingColors(theme)
        sweepShader = SweepGradient(
            w * 0.5f,
            h * 0.5f,
            intArrayOf(ringPalette[0], ringPalette[1], ringPalette[2], ringPalette[3], ringPalette[0]),
            null,
        )

        val p = ringPalette[0]
        val s = ringPalette[2]
        val pDim = ColorUtils.setAlphaComponent(p, 48)
        val sDim = ColorUtils.setAlphaComponent(s, 48)
        val pBright = ColorUtils.blendARGB(p, Color.WHITE, 0.38f)
        val sBright = ColorUtils.blendARGB(s, Color.WHITE, 0.38f)
        neonRunnerShader = SweepGradient(
            w * 0.5f,
            h * 0.5f,
            intArrayOf(pDim, pBright, Color.WHITE, pBright, sDim, sBright, Color.WHITE, sBright, pDim),
            floatArrayOf(0f, 0.14f, 0.22f, 0.30f, 0.50f, 0.64f, 0.72f, 0.80f, 1f),
        )
    }

    private fun themeRingColors(theme: MoodEffectTheme?): IntArray {
        if (theme == null) {
            return intArrayOf(color0, color1, accentColor, color2)
        }
        val p = theme.primaryColorInt
        val s = theme.secondaryColorInt
        val mid = ColorUtils.blendARGB(p, s, 0.5f)
        return when (theme) {
            MoodEffectTheme.AURORA -> intArrayOf(0xFF34D399.toInt(), 0xFF22D3EE.toInt(), 0xFFA78BFA.toInt(), 0xFF34D399.toInt())
            MoodEffectTheme.SUNSET -> intArrayOf(0xFF7C3AED.toInt(), 0xFFEC4899.toInt(), 0xFFF97316.toInt(), 0xFFFACC15.toInt())
            MoodEffectTheme.DAWN -> intArrayOf(0xFF6366F1.toInt(), 0xFFF472B6.toInt(), 0xFFFDBA74.toInt(), 0xFFFEF08A.toInt())
            MoodEffectTheme.FIREWORKS -> intArrayOf(0xFFFDE047.toInt(), 0xFFFB7185.toInt(), 0xFF38BDF8.toInt(), 0xFFC084FC.toInt())
            MoodEffectTheme.FIRE -> intArrayOf(0xFFDC2626.toInt(), 0xFFF97316.toInt(), 0xFFFDE047.toInt(), 0xFFEA580C.toInt())
            MoodEffectTheme.OCEAN -> intArrayOf(0xFF0284C7.toInt(), 0xFF06B6D4.toInt(), 0xFF67E8F9.toInt(), 0xFF38BDF8.toInt())
            MoodEffectTheme.RAIN, MoodEffectTheme.BREAKUP -> intArrayOf(0xFF2563EB.toInt(), 0xFF60A5FA.toInt(), 0xFFBAE6FD.toInt(), 0xFF3B82F6.toInt())
            MoodEffectTheme.SNOW, MoodEffectTheme.WINTER -> intArrayOf(0xFF7DD3FC.toInt(), 0xFFE0F2FE.toInt(), 0xFFFFFFFF.toInt(), 0xFFA5F3FC.toInt())
            MoodEffectTheme.CHERRY_BLOSSOM -> intArrayOf(0xFFF472B6.toInt(), 0xFFF9A8D4.toInt(), 0xFFFCE7F3.toInt(), 0xFFF472B6.toInt())
            MoodEffectTheme.ROSE -> intArrayOf(0xFF9F1239.toInt(), 0xFFE11D48.toInt(), 0xFFFB7185.toInt(), 0xFFBE123C.toInt())
            else -> intArrayOf(p, mid, s, ColorUtils.blendARGB(accentColor, p, 0.65f))
        }
    }

    private fun buildInsetRingPath(w: Float, h: Float, insetPx: Float) {
        val safeInset = insetPx.coerceIn(0.5f, min(w, h) * 0.10f)
        borderRect.set(safeInset, safeInset, w - safeInset, h - safeInset)
        borderRadii[0] = (cornerTL - safeInset).coerceAtLeast(4f)
        borderRadii[1] = borderRadii[0]
        borderRadii[2] = (cornerTR - safeInset).coerceAtLeast(4f)
        borderRadii[3] = borderRadii[2]
        borderRadii[4] = (cornerBR - safeInset).coerceAtLeast(4f)
        borderRadii[5] = borderRadii[4]
        borderRadii[6] = (cornerBL - safeInset).coerceAtLeast(4f)
        borderRadii[7] = borderRadii[6]
        borderPath.rewind()
        borderPath.addRoundRect(borderRect, borderRadii, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val theme = activeMoodTheme
        if (style == VisualizerStyle.OFF && theme == null) return

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val pEase = presence * presence * (3f - 2f * presence)
        val vis = (pEase * intensityMul).coerceIn(0f, 1.35f)
        if (vis <= 0.01f) return

        ensureShaders(w, h)

        val cx = w * 0.5f
        val cy = h * 0.5f
        val speedDeg = when (theme) {
            MoodEffectTheme.NEON_CITY, MoodEffectTheme.CYBER, MoodEffectTheme.CLUB -> 76f
            MoodEffectTheme.FIRE, MoodEffectTheme.STORM -> 54f
            MoodEffectTheme.LOVE -> 32f
            else -> 28f
        }
        sweepMatrix.setRotate((auroraTime * speedDeg) % 360f, cx, cy)
        sweepShader?.setLocalMatrix(sweepMatrix)
        neonRunnerShader?.setLocalMatrix(sweepMatrix)

        // 테마 특성별 박자 감응도 (사랑: 심장박동 2박, 불꽃/폭풍: 강렬, 달빛/꿈: 은은함)
        val beatPulse = when (theme) {
            MoodEffectTheme.LOVE -> {
                val s = sin(auroraTime * 3.8f)
                val s2 = s * s
                val hb = s2 * s2 * s2
                0.22f * hb + kickImpulse * 0.35f
            }
            MoodEffectTheme.AURORA -> 0.16f * sin(auroraTime * 2.1f) + rmsSmooth * 0.25f
            else -> kickImpulse * (0.28f + sceneBlend * 0.22f) + rmsSmooth * 0.22f
        }.coerceIn(0f, 0.72f)

        val isRunnerTheme = theme == MoodEffectTheme.NEON_CITY ||
            theme == MoodEffectTheme.CYBER ||
            theme == MoodEffectTheme.CLUB ||
            style == VisualizerStyle.BASS && theme == null

        val activeShader = if (isRunnerTheme) neonRunnerShader else sweepShader
        val sizeScale = (intensityMul / FloatingLyricsConfig.DEFAULT_EDGE_INTENSITY).coerceIn(0.65f, 1.35f)

        // 매우 슬림한 베젤 밀착형 링 크기 (작업 방해 없이 은은한 분위기 전달)
        val coreStroke = ((1.45f + beatPulse * 0.75f) * sizeScale).coerceIn(1.0f, 2.8f) * density
        val midStroke = ((3.1f + beatPulse * 1.4f) * sizeScale).coerceIn(2.0f, 5.4f) * density
        val outerStroke = ((6.2f + beatPulse * 2.6f) * sizeScale).coerceIn(3.5f, 10.5f) * density

        val baseRimAlpha = ((0.46f + rmsSmooth * 0.20f + beatPulse * 0.24f) * vis).coerceIn(0f, 0.80f)
        val baseGlowAlpha = ((0.18f + rmsSmooth * 0.14f + beatPulse * 0.16f) * vis).coerceIn(0f, 0.38f)

        // 1. 얇은 외곽 페더링 베젤 글로우 (2~8dp만 스며듬)
        val washReach = ((7.5f + beatPulse * 3.5f) * sizeScale).coerceIn(4.5f, 13.5f) * density
        val primaryTint = theme?.primaryColorInt ?: accentColor
        val secondaryTint = theme?.secondaryColorInt ?: color2
        drawSlimEdgeWash(canvas, w, h, washReach, primaryTint, secondaryTint, baseGlowAlpha * 0.85f)

        // 2. 기기 실제 라운드 코너까지 감싸는 3겹 링 (외곽 아우라 -> 중간 광채 -> 선명한 코어 링)
        buildInsetRingPath(w, h, outerStroke * 0.32f)
        outerGlowPaint.shader = activeShader
        outerGlowPaint.strokeWidth = outerStroke
        outerGlowPaint.alpha = (baseGlowAlpha * 0.55f * 255f).roundToInt().coerceIn(0, 95)
        canvas.drawPath(borderPath, outerGlowPaint)

        buildInsetRingPath(w, h, midStroke * 0.42f)
        midAuraPaint.shader = activeShader
        midAuraPaint.strokeWidth = midStroke
        midAuraPaint.alpha = (baseRimAlpha * 0.42f * 255f).roundToInt().coerceIn(0, 120)
        canvas.drawPath(borderPath, midAuraPaint)

        buildInsetRingPath(w, h, coreStroke * 0.55f)
        coreRimPaint.shader = activeShader
        coreRimPaint.strokeWidth = coreStroke
        coreRimPaint.alpha = (baseRimAlpha * 255f).roundToInt().coerceIn(0, 210)
        canvas.drawPath(borderPath, coreRimPaint)

        outerGlowPaint.shader = null
        midAuraPaint.shader = null
        coreRimPaint.shader = null

        // 3. 분위기 테마별 전용 베젤 마이크로 이펙트 (항상 화면 외곽 2~9dp 띠 안에서만 연출)
        if (theme != null && (!melodyClassic || style != VisualizerStyle.MELODY)) {
            drawThemeBezelMicroEffects(canvas, w, h, theme, vis, beatPulse)
        }
    }

    private fun drawThemeBezelMicroEffects(
        canvas: Canvas,
        w: Float,
        h: Float,
        theme: MoodEffectTheme,
        vis: Float,
        beatPulse: Float,
    ) {
        val marginMax = 8.5f * density
        val cornerGuard = maxOf(cornerTL, cornerBR) * 0.75f
        val spanY = (h - cornerGuard * 2f).coerceAtLeast(20f)
        val spanX = (w - cornerGuard * 2f).coerceAtLeast(20f)
        val aBase = ((0.38f + midHighSmooth * 0.26f + beatPulse * 0.22f) * vis).coerceIn(0f, 0.72f)

        when (theme) {
            MoodEffectTheme.RAIN, MoodEffectTheme.BREAKUP -> {
                val col = if (theme == MoodEffectTheme.RAIN) 0xFFBAE6FD.toInt() else 0xFF93C5FD.toInt()
                microPaint.style = Paint.Style.STROKE
                microPaint.strokeWidth = 1.25f * density
                for (i in 0 until 14) {
                    val p = microParticles[i]
                    val left = i % 2 == 0
                    val x = if (left) (1.8f + p.offsetFrac * 5.0f) * density else w - (1.8f + p.offsetFrac * 5.0f) * density
                    val y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val len = (7f + p.sizeScale * 7f) * density
                    microPaint.color = ColorUtils.setAlphaComponent(col, (aBase * 0.85f * 255f).roundToInt().coerceIn(0, 180))
                    canvas.drawLine(x, y, x - 0.8f * density, y + len, microPaint)
                }
            }

            MoodEffectTheme.SNOW, MoodEffectTheme.WINTER -> {
                val col = if (theme == MoodEffectTheme.WINTER) 0xFFA5F3FC.toInt() else Color.WHITE
                for (i in 0 until 16) {
                    val p = microParticles[i]
                    val left = i % 2 == 0
                    val x = if (left) (2.2f + p.offsetFrac * 5.5f) * density else w - (2.2f + p.offsetFrac * 5.5f) * density
                    val y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val a = (aBase * (0.6f + 0.4f * sin(auroraTime * 2f + p.phase)) * 255f).roundToInt().coerceIn(0, 185)
                    microPaint.color = ColorUtils.setAlphaComponent(col, a)
                    if (i % 3 == 0) {
                        drawTinyCrystal(canvas, x, y, 3.0f * density * p.sizeScale, p.rotDeg)
                    } else {
                        microPaint.style = Paint.Style.FILL
                        canvas.drawCircle(x, y, 1.4f * density * p.sizeScale, microPaint)
                    }
                }
            }

            MoodEffectTheme.CHERRY_BLOSSOM, MoodEffectTheme.ROSE, MoodEffectTheme.AUTUMN, MoodEffectTheme.FOREST, MoodEffectTheme.SPRING -> {
                val cA = theme.primaryColorInt
                val cB = theme.secondaryColorInt
                microPaint.style = Paint.Style.FILL
                for (i in 0 until 14) {
                    val p = microParticles[i]
                    val left = i % 2 == 0
                    val sway = sin(auroraTime * 1.9f + p.phase) * 1.5f * density
                    val x = if (left) (2.5f + p.offsetFrac * 5.2f) * density + sway else w - (2.5f + p.offsetFrac * 5.2f) * density - sway
                    val y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val col = if (i % 2 == 0) cA else cB
                    microPaint.color = ColorUtils.setAlphaComponent(col, (aBase * 0.85f * 255f).roundToInt().coerceIn(0, 185))
                    canvas.save()
                    canvas.rotate(p.rotDeg, x, y)
                    val len = 3.2f * density * p.sizeScale
                    val wid = len * 0.55f
                    microPath.rewind()
                    microPath.moveTo(x, y - len)
                    microPath.cubicTo(x + wid, y - len * 0.4f, x + wid, y + len * 0.4f, x, y + len)
                    microPath.cubicTo(x - wid, y + len * 0.4f, x - wid, y - len * 0.4f, x, y - len)
                    microPath.close()
                    canvas.drawPath(microPath, microPaint)
                    canvas.restore()
                }
            }

            MoodEffectTheme.FIRE, MoodEffectTheme.SUNSET, MoodEffectTheme.SUMMER, MoodEffectTheme.DAWN, MoodEffectTheme.DESERT -> {
                // 하단/측면 베젤 위로 피어오르는 작은 불티·태양 입자
                microPaint.style = Paint.Style.FILL
                for (i in 0 until 16) {
                    val p = microParticles[i]
                    val onBottom = i < 6
                    val x = if (onBottom) cornerGuard + p.pos.coerceIn(0f, 1f) * spanX
                    else if (i % 2 == 0) (2.0f + p.offsetFrac * 5.0f) * density
                    else w - (2.0f + p.offsetFrac * 5.0f) * density
                    val y = if (onBottom) h - (2.0f + p.offsetFrac * 4.5f) * density
                    else cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val flicker = 0.45f + 0.55f * sin(auroraTime * 5.5f + p.phase)
                    val col = if (i % 2 == 0) theme.primaryColorInt else theme.secondaryColorInt
                    microPaint.color = ColorUtils.setAlphaComponent(col, (aBase * flicker * 255f).roundToInt().coerceIn(0, 195))
                    canvas.drawCircle(x, y, 1.5f * density * p.sizeScale, microPaint)
                }
            }

            MoodEffectTheme.NIGHT_SKY, MoodEffectTheme.SPACE, MoodEffectTheme.MOONLIGHT, MoodEffectTheme.LOVE, MoodEffectTheme.FIREFLY, MoodEffectTheme.DREAM, MoodEffectTheme.NOSTALGIA -> {
                // 라운드 가장자리를 따라 반짝이는 4각 별 / 진주 반딧불 보케
                microPaint.style = Paint.Style.FILL
                for (i in 0 until 16) {
                    val p = microParticles[i]
                    val edgeZone = i % 4
                    val x: Float
                    val y: Float
                    when (edgeZone) {
                        0 -> { x = cornerGuard + p.pos.coerceIn(0f, 1f) * spanX; y = (2.2f + p.offsetFrac * 4.2f) * density }
                        1 -> { x = w - (2.2f + p.offsetFrac * 4.2f) * density; y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY }
                        2 -> { x = cornerGuard + p.pos.coerceIn(0f, 1f) * spanX; y = h - (2.2f + p.offsetFrac * 4.2f) * density }
                        else -> { x = (2.2f + p.offsetFrac * 4.2f) * density; y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY }
                    }
                    val tw = 0.35f + 0.65f * ((sin(auroraTime * 3.0f + p.phase) + 1f) * 0.5f)
                    val col = if (i % 2 == 0) theme.primaryColorInt else theme.secondaryColorInt
                    microPaint.color = ColorUtils.setAlphaComponent(col, (aBase * tw * 255f).roundToInt().coerceIn(0, 195))
                    if (theme == MoodEffectTheme.NIGHT_SKY || theme == MoodEffectTheme.SPACE || theme == MoodEffectTheme.MOONLIGHT) {
                        drawTinyFourPointStar(canvas, x, y, 3.0f * density * p.sizeScale * tw)
                    } else {
                        canvas.drawCircle(x, y, 1.65f * density * p.sizeScale, microPaint)
                    }
                }
            }

            MoodEffectTheme.STORM -> {
                // 킥 타격 시 라운드 코너 베젤에 미세 전기 방전 아크
                if (kickImpulse > 0.18f || (sin(auroraTime * 9f) > 0.88f)) {
                    val flashA = (maxOf(kickImpulse, 0.45f) * vis * 0.85f * 255f).roundToInt().coerceIn(0, 215)
                    microPaint.style = Paint.Style.STROKE
                    microPaint.strokeWidth = 1.6f * density
                    microPaint.color = ColorUtils.setAlphaComponent(0xFFE0F2FE.toInt(), flashA)
                    val sideRight = ((auroraTime * 2f).toInt() % 2) == 0
                    val bx = if (sideRight) w - 3.5f * density else 3.5f * density
                    val by = h * 0.18f
                    microPath.rewind()
                    microPath.moveTo(bx, by)
                    microPath.lineTo(bx + (if (sideRight) -4f else 4f) * density, by + 18f * density)
                    microPath.lineTo(bx + (if (sideRight) 1f else -1f) * density, by + 30f * density)
                    microPath.lineTo(bx + (if (sideRight) -5f else 5f) * density, by + 48f * density)
                    canvas.drawPath(microPath, microPaint)
                }
            }

            MoodEffectTheme.FIREWORKS -> {
                // 네 귀퉁이 베젤 근처에서 번갈아 터지는 작은 불꽃 스파클
                val phase = (auroraTime * 0.65f) % 1f
                val cornerIdx = ((auroraTime * 0.65f).toInt()) % 4
                val cx = if (cornerIdx == 0 || cornerIdx == 3) marginMax * 1.4f else w - marginMax * 1.4f
                val cy = if (cornerIdx < 2) cornerTL * 0.72f else h - cornerBR * 0.72f
                val r = (4f + phase * 14f) * density
                val fa = ((1f - phase) * aBase * 255f).roundToInt().coerceIn(0, 195)
                microPaint.style = Paint.Style.STROKE
                microPaint.strokeWidth = 1.3f * density
                microPaint.color = ColorUtils.setAlphaComponent(if (cornerIdx % 2 == 0) theme.primaryColorInt else theme.secondaryColorInt, fa)
                for (ray in 0 until 8) {
                    val a = ray * (PI.toFloat() / 4f)
                    canvas.drawLine(
                        cx + cos(a) * r * 0.45f,
                        cy + sin(a) * r * 0.45f,
                        cx + cos(a) * r,
                        cy + sin(a) * r,
                        microPaint,
                    )
                }
            }

            MoodEffectTheme.AURORA, MoodEffectTheme.OCEAN, MoodEffectTheme.NEON_CITY, MoodEffectTheme.CYBER, MoodEffectTheme.CLUB -> {
                // 이미 고대비 유영 SweepGradient 링 자체가 오로라·물결·네온 러너 효과를 깔끔하게 연출하므로
                // 킥/고음 순간에만 얇은 외곽 하이라이트 스파크 점 몇 개만 절제 있게 배치
                if (beatPulse > 0.12f) {
                    microPaint.style = Paint.Style.FILL
                    for (i in 0 until 8) {
                        val p = microParticles[i]
                        val x = if (i % 2 == 0) 2.2f * density else w - 2.2f * density
                        val y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                        microPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, (beatPulse * aBase * 220f).roundToInt().coerceIn(0, 165))
                        canvas.drawCircle(x, y, 1.35f * density, microPaint)
                    }
                }
            }
        }
        microPaint.style = Paint.Style.FILL
    }

    private fun drawTinyCrystal(canvas: Canvas, cx: Float, cy: Float, r: Float, rotDeg: Float) {
        microPaint.style = Paint.Style.STROKE
        microPaint.strokeWidth = 0.9f * density
        canvas.save()
        canvas.rotate(rotDeg, cx, cy)
        for (k in 0 until 3) {
            val a = k * (PI.toFloat() / 3f)
            val dx = cos(a) * r
            val dy = sin(a) * r
            canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, microPaint)
        }
        canvas.restore()
    }

    private fun drawTinyFourPointStar(canvas: Canvas, cx: Float, cy: Float, arm: Float) {
        val inner = arm * 0.25f
        microPath.rewind()
        microPath.moveTo(cx, cy - arm)
        microPath.lineTo(cx + inner, cy - inner)
        microPath.lineTo(cx + arm, cy)
        microPath.lineTo(cx + inner, cy + inner)
        microPath.lineTo(cx, cy + arm)
        microPath.lineTo(cx - inner, cy + inner)
        microPath.lineTo(cx - arm, cy)
        microPath.lineTo(cx - inner, cy - inner)
        microPath.close()
        canvas.drawPath(microPath, microPaint)
    }

    private fun drawSlimEdgeWash(
        canvas: Canvas,
        w: Float,
        h: Float,
        reach: Float,
        primaryCol: Int,
        secondaryCol: Int,
        alpha: Float,
    ) {
        if (alpha <= 0.008f) return
        val aInt = (alpha * 255f).roundToInt().coerceIn(0, 110)
        val c0 = ColorUtils.setAlphaComponent(primaryCol, aInt)
        val c1 = ColorUtils.setAlphaComponent(secondaryCol, aInt)

        washPaint.shader = LinearGradient(0f, 0f, 0f, reach, c0, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, reach, washPaint)

        washPaint.shader = LinearGradient(0f, h, 0f, h - reach, c1, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, h - reach, w, h, washPaint)

        washPaint.shader = LinearGradient(0f, 0f, reach * 0.85f, 0f, c0, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, reach * 0.85f, h, washPaint)

        washPaint.shader = LinearGradient(w, 0f, w - reach * 0.85f, 0f, c1, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(w - reach * 0.85f, 0f, w, h, washPaint)
        washPaint.shader = null
    }

    companion object {
        private const val MICRO_PARTICLE_COUNT = 24
    }
}
