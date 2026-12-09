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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 다이나믹 아일랜드 / 이펙트 전용 모드 시 화면 전체 가장자리와 라운드 코너까지 매끄럽게 감싸는
 * 고품질 전역 분위기 · 오디오 반응형 듀얼 링 오버레이.
 *
 * - 다른 앱 작업이나 터치를 전혀 방해하지 않도록 베젤 외곽(약 2~11dp)에만 슬림하게 빛납니다.
 * - 기기 하드웨어 라운드 코너 반경을 자동 감지(API 31+)해 네 모서리까지 끊김 없이 감쌉니다.
 * - 역회전(Counter-rotating) 스페큘러 하이라이트 링 + 42종 곡 분위기별 전용 베젤 마이크로 이펙트를 제공합니다.
 */
class GlobalEdgeVisualizerOverlayView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density

    private var style: VisualizerStyle = VisualizerStyle.AUTO
    private var melodyClassic: Boolean = false
    private var intensityMul: Float = FloatingLyricsConfig.DEFAULT_EDGE_INTENSITY
    private var liquidGlassEnabled: Boolean =
        CustomSettings.isExtendedLiquidGlassEnabled(context) && CustomSettings.isGlassIslandBlurEnabled(context)
    private var glassStrength: Float =
        CustomSettings.liquidGlassIntensityMultiplier(CustomSettings.getLiquidGlassTone(context))
    private var liquidGlassCrystal: Boolean =
        CustomSettings.isLiquidGlassCrystalEnabled(context)

    private var accentColor: Int = Color.rgb(167, 139, 250)
    private var color0: Int = Color.rgb(167, 139, 250)
    private var color1: Int = Color.rgb(96, 165, 250)
    private var color2: Int = Color.rgb(244, 114, 182)
    private var activeMoodTheme: MoodEffectTheme? = null
    private var allowAccentFallback: Boolean = false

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

    // 오토 씬 분류기
    private var autoBassAvg = 0f
    private var autoMidAvg = 0f
    private var autoRmsAvg = 0f
    private var autoKickDensity = 0f
    private var autoDwellSec = 0f
    private var autoTargetBass = false
    private var sceneBlend = 0f

    // 베젤 외곽 2~9.5dp 안에 머무는 경량 마이크로 이펙트 풀 (28개 사전 할당, GC 0)
    private class EdgeMicroParticle(
        var pos: Float,
        var offsetFrac: Float,
        var speed: Float,
        var phase: Float,
        var sizeScale: Float,
        var rotDeg: Float,
        var rotSpeed: Float,
    )

    private val microParticles = Array(MICRO_PARTICLE_COUNT) { i ->
        EdgeMicroParticle(
            pos = ((i * 0.618034f) % 1f),
            offsetFrac = 0.18f + (i % 5) * 0.17f,
            speed = 0.06f + (i % 6) * 0.022f,
            phase = i * 1.37f,
            sizeScale = 0.72f + (i % 4) * 0.22f,
            rotDeg = (i * 43f) % 360f,
            rotSpeed = ((i % 5) - 2) * 32f,
        )
    }

    private val borderPath = Path()
    private val microPath = Path()
    private val borderRect = RectF()
    private val borderRadii = FloatArray(8)

    private var sweepShader: SweepGradient? = null
    private var neonRunnerShader: SweepGradient? = null
    private var specularCometShader: SweepGradient? = null
    private var prevSweepShader: SweepGradient? = null
    private var prevNeonRunnerShader: SweepGradient? = null
    private var prevSpecularShader: SweepGradient? = null
    private var prevPrimaryTint: Int = Color.rgb(167, 139, 250)
    private var prevSecondaryTint: Int = Color.rgb(244, 114, 182)
    private var prevIsRunner: Boolean = false
    private var rippleProgress: Float = 1f
    private var rippleAccentColor: Int = Color.rgb(167, 139, 250)
    private val sweepMatrix = Matrix()
    private val specularMatrix = Matrix()
    private var paletteDirty = true
    private val rippleCrestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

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
    private val specularRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glassCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var washCacheW = -1f
    private var washCacheH = -1f
    private var washCacheReach = -1
    private var washCachePrimary = 0
    private var washCacheSecondary = 0
    private var washTopGrad: LinearGradient? = null
    private var washBottomGrad: LinearGradient? = null
    private var washLeftGrad: LinearGradient? = null
    private var washRightGrad: LinearGradient? = null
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
        if (nextStyle == VisualizerStyle.OFF && activeMoodTheme == null && !allowAccentFallback) {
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

    fun setMoodTheme(theme: MoodEffectTheme?, allowAccentFallback: Boolean = this.allowAccentFallback) {
        if (activeMoodTheme != theme || this.allowAccentFallback != allowAccentFallback) {
            activeMoodTheme = theme
            this.allowAccentFallback = allowAccentFallback
            paletteDirty = true
            postInvalidateOnAnimation()
        }
    }

    fun setIntensity(intensity: Float) {
        intensityMul = intensity.coerceIn(FloatingLyricsConfig.EDGE_INTENSITY_RANGE)
        postInvalidateOnAnimation()
    }

    fun setLiquidGlassStyle(enabled: Boolean, strength: Float, crystal: Boolean = false) {
        val clamped = strength.coerceIn(0.5f, 1.4f)
        if (liquidGlassEnabled == enabled && glassStrength == clamped && liquidGlassCrystal == crystal) return
        liquidGlassEnabled = enabled
        glassStrength = clamped
        liquidGlassCrystal = crystal
        postInvalidateOnAnimation()
    }

    fun triggerColorRipple() {
        val prevSweep = sweepShader
        if (prevSweep != null && presence > 0.08f) {
            prevSweepShader = prevSweep
            prevNeonRunnerShader = neonRunnerShader
            prevSpecularShader = specularCometShader
            prevPrimaryTint = activeMoodTheme?.primaryColorInt ?: accentColor
            prevSecondaryTint = activeMoodTheme?.secondaryColorInt ?: color2
            prevIsRunner = isRunnerActive(activeMoodTheme)
            rippleProgress = 0f
        }
        paletteDirty = true
        postInvalidateOnAnimation()
    }

    private fun isRunnerActive(theme: MoodEffectTheme?): Boolean =
        theme == MoodEffectTheme.NEON_CITY ||
            theme == MoodEffectTheme.CYBER ||
            theme == MoodEffectTheme.CLUB ||
            theme == MoodEffectTheme.MIDNIGHT_DRIVE ||
            (style == VisualizerStyle.BASS && theme == null)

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
        rippleProgress = 1f
        prevSweepShader = null
        prevNeonRunnerShader = null
        prevSpecularShader = null
        invalidate()
    }

    fun stepAudio(frame: ReactiveAudioFrame, playing: Boolean, dtSec: Float): Boolean {
        val dt = dtSec.coerceIn(0.004f, 0.05f)
        val hasEffect = style != VisualizerStyle.OFF || activeMoodTheme != null || allowAccentFallback
        if (!hasEffect) {
            presence = 0f
            return false
        }

        presence = if (playing) {
            (presence + dt / 0.34f).coerceAtMost(1f)
        } else {
            (presence - dt / 0.58f).coerceAtLeast(0f)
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
            MoodEffectTheme.NEON_CITY,
            MoodEffectTheme.CYBER,
            MoodEffectTheme.CLUB,
            MoodEffectTheme.MIDNIGHT_DRIVE -> 1.48f
            MoodEffectTheme.STORM, MoodEffectTheme.FIRE, MoodEffectTheme.FIREWORKS, MoodEffectTheme.RAINBOW -> 1.26f
            MoodEffectTheme.MOONLIGHT, MoodEffectTheme.DREAM, MoodEffectTheme.NOSTALGIA, MoodEffectTheme.COFFEE_CAFE -> 0.70f
            else -> 0.94f
        }
        auroraTime += dt * (timeSpeed + rmsSmooth * 0.58f + bassBounce * 0.34f) * (0.28f + 0.72f * pEase)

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

        if (rippleProgress < 1f) {
            rippleProgress = (rippleProgress + dt / 0.92f).coerceAtMost(1f)
            if (rippleProgress >= 1f) {
                prevSweepShader = null
                prevNeonRunnerShader = null
                prevSpecularShader = null
            }
        }
        stepMicroParticles(dt)
        prevBass = tBass
        invalidate()
        return playing || presence > 0.008f
    }

    private fun stepMicroParticles(dt: Float) {
        val theme = activeMoodTheme
        val dir = when (theme) {
            null,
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
            MoodEffectTheme.ANIME_MAGIC -> -1f
            else -> 1f
        }
        val speedScale = when (theme) {
            null -> 0.65f
            MoodEffectTheme.RAIN, MoodEffectTheme.STORM -> 3.4f
            MoodEffectTheme.CYBER, MoodEffectTheme.MIDNIGHT_DRIVE -> 2.2f
            MoodEffectTheme.SNOW, MoodEffectTheme.WINTER, MoodEffectTheme.SNOWY_NIGHT, MoodEffectTheme.CHERRY_BLOSSOM -> 0.85f
            MoodEffectTheme.MOONLIGHT, MoodEffectTheme.DREAM, MoodEffectTheme.NOSTALGIA, MoodEffectTheme.COFFEE_CAFE -> 0.54f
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
        if (!paletteDirty && sweepShader != null && specularCometShader != null) return
        paletteDirty = false

        val theme = activeMoodTheme
        val cx = w * 0.5f
        val cy = h * 0.5f
        val ringPalette = themeRingColors(theme)
        if (theme == MoodEffectTheme.RAINBOW) {
            sweepShader = SweepGradient(
                cx, cy,
                intArrayOf(
                    0xFFF43F5E.toInt(), 0xFFF97316.toInt(), 0xFFFACC15.toInt(),
                    0xFF4ADE80.toInt(), 0xFF38BDF8.toInt(), 0xFFA855F7.toInt(), 0xFFF43F5E.toInt(),
                ),
                null,
            )
        } else {
            sweepShader = SweepGradient(
                cx, cy,
                intArrayOf(ringPalette[0], ringPalette[1], ringPalette[2], ringPalette[3], ringPalette[0]),
                null,
            )
        }

        val p = ringPalette[0]
        val s = ringPalette[2]
        val pDim = ColorUtils.setAlphaComponent(p, 52)
        val sDim = ColorUtils.setAlphaComponent(s, 52)
        val pBright = ColorUtils.blendARGB(p, Color.WHITE, 0.42f)
        val sBright = ColorUtils.blendARGB(s, Color.WHITE, 0.42f)
        neonRunnerShader = SweepGradient(
            cx, cy,
            intArrayOf(pDim, pBright, Color.WHITE, pBright, sDim, sBright, Color.WHITE, sBright, pDim),
            floatArrayOf(0f, 0.14f, 0.22f, 0.30f, 0.50f, 0.64f, 0.72f, 0.80f, 1f),
        )

        // 역회전하는 유리빛 하이라이트 2줄기 스페큘러 셰이더 (포인트로 표지 강조 색상 은은하게 가미)
        val crestA = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(p, Color.WHITE, 0.68f), 220)
        val accentKiss = if (theme != null) ColorUtils.blendARGB(s, accentColor, 0.44f) else s
        val crestB = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(accentKiss, Color.WHITE, 0.64f), 224)
        rippleAccentColor = if (theme != null) ColorUtils.blendARGB(theme.primaryColorInt, accentColor, 0.35f) else accentColor
        specularCometShader = SweepGradient(
            cx, cy,
            intArrayOf(Color.TRANSPARENT, crestA, Color.TRANSPARENT, Color.TRANSPARENT, crestB, Color.TRANSPARENT),
            floatArrayOf(0f, 0.08f, 0.18f, 0.50f, 0.58f, 0.68f),
        )
    }

    private fun themeRingColors(theme: MoodEffectTheme?): IntArray {
        if (theme == null) {
            return intArrayOf(color0, color1, accentColor, color2)
        }
        val p = theme.primaryColorInt
        val s = theme.secondaryColorInt
        val mid = ColorUtils.blendARGB(p, s, 0.5f)
        val base = when (theme) {
            MoodEffectTheme.AURORA -> intArrayOf(0xFF34D399.toInt(), 0xFF22D3EE.toInt(), 0xFFA78BFA.toInt(), 0xFF34D399.toInt())
            MoodEffectTheme.SUNSET -> intArrayOf(0xFF7C3AED.toInt(), 0xFFEC4899.toInt(), 0xFFF97316.toInt(), 0xFFFACC15.toInt())
            MoodEffectTheme.DAWN -> intArrayOf(0xFF6366F1.toInt(), 0xFFF472B6.toInt(), 0xFFFDBA74.toInt(), 0xFFFEF08A.toInt())
            MoodEffectTheme.FIREWORKS -> intArrayOf(0xFFFDE047.toInt(), 0xFFFB7185.toInt(), 0xFF38BDF8.toInt(), 0xFFC084FC.toInt())
            MoodEffectTheme.FIRE -> intArrayOf(0xFFDC2626.toInt(), 0xFFF97316.toInt(), 0xFFFDE047.toInt(), 0xFFEA580C.toInt())
            MoodEffectTheme.OCEAN, MoodEffectTheme.UNDERWATER -> intArrayOf(0xFF0284C7.toInt(), 0xFF06B6D4.toInt(), 0xFF67E8F9.toInt(), 0xFF38BDF8.toInt())
            MoodEffectTheme.RAIN, MoodEffectTheme.BREAKUP -> intArrayOf(0xFF2563EB.toInt(), 0xFF60A5FA.toInt(), 0xFFBAE6FD.toInt(), 0xFF3B82F6.toInt())
            MoodEffectTheme.SNOW, MoodEffectTheme.WINTER -> intArrayOf(0xFF7DD3FC.toInt(), 0xFFE0F2FE.toInt(), 0xFFFFFFFF.toInt(), 0xFFA5F3FC.toInt())
            MoodEffectTheme.CHERRY_BLOSSOM -> intArrayOf(0xFFF472B6.toInt(), 0xFFF9A8D4.toInt(), 0xFFFCE7F3.toInt(), 0xFFF472B6.toInt())
            MoodEffectTheme.ROSE -> intArrayOf(0xFF9F1239.toInt(), 0xFFE11D48.toInt(), 0xFFFB7185.toInt(), 0xFFBE123C.toInt())
            MoodEffectTheme.LANTERN -> intArrayOf(0xFFB45309.toInt(), 0xFFF59E0B.toInt(), 0xFFFEF08A.toInt(), 0xFFFB923C.toInt())
            MoodEffectTheme.BUTTERFLY -> intArrayOf(0xFF60A5FA.toInt(), 0xFFC084FC.toInt(), 0xFF38BDF8.toInt(), 0xFFE879F9.toInt())
            MoodEffectTheme.GOLD_LUXURY -> intArrayOf(0xFFB45309.toInt(), 0xFFFBBF24.toInt(), 0xFFFEF3C7.toInt(), 0xFFF59E0B.toInt())
            MoodEffectTheme.RAINBOW -> intArrayOf(0xFFF43F5E.toInt(), 0xFFFACC15.toInt(), 0xFF4ADE80.toInt(), 0xFF38BDF8.toInt())
            MoodEffectTheme.BLOOD_MOON -> intArrayOf(0xFF7F1D1D.toInt(), 0xFFDC2626.toInt(), 0xFFFB7185.toInt(), 0xFF991B1B.toInt())
            MoodEffectTheme.CLOUD_SKY -> intArrayOf(0xFF0284C7.toInt(), 0xFF38BDF8.toInt(), 0xFFE0F2FE.toInt(), 0xFF7DD3FC.toInt())
            MoodEffectTheme.COFFEE_CAFE -> intArrayOf(0xFF78350F.toInt(), 0xFFD97706.toInt(), 0xFFFDE68A.toInt(), 0xFFB45309.toInt())
            MoodEffectTheme.MIDNIGHT_DRIVE -> intArrayOf(0xFFF59E0B.toInt(), 0xFFEF4444.toInt(), 0xFFE0F2FE.toInt(), 0xFFFBBF24.toInt())
            MoodEffectTheme.ANIME_MAGIC -> intArrayOf(0xFF9333EA.toInt(), 0xFFA855F7.toInt(), 0xFF22D3EE.toInt(), 0xFFC084FC.toInt())
            MoodEffectTheme.CHERRY_WINE -> intArrayOf(0xFF881337.toInt(), 0xFFBE123C.toInt(), 0xFFFCD34D.toInt(), 0xFFE11D48.toInt())
            MoodEffectTheme.WATER_RIPPLE -> intArrayOf(0xFF0F766E.toInt(), 0xFF14B8A6.toInt(), 0xFFBAE6FD.toInt(), 0xFF38BDF8.toInt())
            MoodEffectTheme.SUNFLOWER -> intArrayOf(0xFFCA8A04.toInt(), 0xFFFACC15.toInt(), 0xFF84CC16.toInt(), 0xFFFDE047.toInt())
            MoodEffectTheme.SNOWY_NIGHT -> intArrayOf(0xFFEF4444.toInt(), 0xFFF59E0B.toInt(), 0xFF22C55E.toInt(), 0xFFE0F2FE.toInt())
            else -> intArrayOf(p, mid, s, ColorUtils.blendARGB(accentColor, p, 0.65f))
        }
        // 분위기 링의 고유 색감은 유지하되 마지막 스톱에 표지 강조 색상을 포인트(34%)로 살짝 가미
        base[3] = ColorUtils.blendARGB(base[3], accentColor, 0.34f)
        return base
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
        if (style == VisualizerStyle.OFF && theme == null && !allowAccentFallback) return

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
            MoodEffectTheme.NEON_CITY, MoodEffectTheme.CYBER, MoodEffectTheme.CLUB, MoodEffectTheme.MIDNIGHT_DRIVE -> 78f
            MoodEffectTheme.FIRE, MoodEffectTheme.STORM, MoodEffectTheme.RAINBOW -> 56f
            MoodEffectTheme.LOVE, MoodEffectTheme.ANIME_MAGIC -> 36f
            else -> 30f
        }
        sweepMatrix.setRotate((auroraTime * speedDeg) % 360f, cx, cy)
        sweepShader?.setLocalMatrix(sweepMatrix)
        neonRunnerShader?.setLocalMatrix(sweepMatrix)

        // 스페큘러 하이라이트 코멧은 반대 방향으로 조금 빠르게 회전해 입체감 강화
        specularMatrix.setRotate((-(auroraTime * (speedDeg * 1.45f)) % 360f + 360f) % 360f, cx, cy)
        specularCometShader?.setLocalMatrix(specularMatrix)

        val beatPulse = when (theme) {
            MoodEffectTheme.LOVE -> {
                val s = sin(auroraTime * 3.8f)
                val s2 = s * s
                val hb = s2 * s2 * s2
                0.24f * hb + kickImpulse * 0.36f
            }
            MoodEffectTheme.AURORA, MoodEffectTheme.WATER_RIPPLE -> 0.16f * sin(auroraTime * 2.1f) + rmsSmooth * 0.28f
            else -> kickImpulse * (0.28f + sceneBlend * 0.22f) + rmsSmooth * 0.24f
        }.coerceIn(0f, 0.74f)

        val activeShader = if (isRunnerActive(theme)) neonRunnerShader else sweepShader
        val sizeScale = (intensityMul / FloatingLyricsConfig.DEFAULT_EDGE_INTENSITY).coerceIn(0.65f, 1.35f)

        // 슬림하고 세련된 베젤 밀착형 링 크기 (화면 작업 방해 없음)
        val coreStroke = ((1.55f + beatPulse * 0.80f) * sizeScale).coerceIn(1.1f, 2.9f) * density
        val midStroke = ((3.3f + beatPulse * 1.5f) * sizeScale).coerceIn(2.1f, 5.6f) * density
        val outerStroke = ((6.8f + beatPulse * 2.8f) * sizeScale).coerceIn(3.8f, 11.0f) * density

        val baseRimAlpha = ((0.50f + rmsSmooth * 0.22f + beatPulse * 0.26f) * vis).coerceIn(0f, 0.88f)
        val baseGlowAlpha = ((0.20f + rmsSmooth * 0.15f + beatPulse * 0.17f) * vis).coerceIn(0f, 0.42f)

        val washReach = ((8.0f + beatPulse * 3.5f) * sizeScale).coerceIn(4.8f, 13.5f) * density
        val primaryTint = theme?.primaryColorInt ?: accentColor
        val secondaryTint = theme?.secondaryColorInt ?: color2

        if (rippleProgress < 0.995f && prevSweepShader != null) {
            prevSweepShader?.setLocalMatrix(sweepMatrix)
            prevNeonRunnerShader?.setLocalMatrix(sweepMatrix)
            prevSpecularShader?.setLocalMatrix(specularMatrix)
            val prevRingShader = if (prevIsRunner) (prevNeonRunnerShader ?: prevSweepShader) else prevSweepShader

            val inv = 1f - rippleProgress.coerceIn(0f, 1f)
            val eased = 1f - inv * inv * inv
            val waveY = (h * eased).coerceIn(0f, h)

            canvas.save()
            canvas.clipRect(0f, 0f, w, waveY)
            drawRingPass(
                canvas, w, h, washReach, primaryTint, secondaryTint,
                activeShader, specularCometShader,
                coreStroke, midStroke, outerStroke,
                baseRimAlpha, baseGlowAlpha, vis, beatPulse,
            )
            canvas.restore()

            canvas.save()
            canvas.clipRect(0f, waveY, w, h)
            drawRingPass(
                canvas, w, h, washReach, prevPrimaryTint, prevSecondaryTint,
                prevRingShader, prevSpecularShader,
                coreStroke, midStroke, outerStroke,
                baseRimAlpha, baseGlowAlpha, vis, beatPulse,
            )
            canvas.restore()

            // 상단 아일랜드에서 아래쪽 베젤로 퍼져 내려가는 컬러 리플 광채 파동 포인트
            val crestVis = sin(rippleProgress * PI.toFloat()).coerceIn(0f, 1f) * vis
            if (crestVis > 0.02f) {
                val edgeInset = coreStroke * 0.65f
                val glowR = (9.5f * sizeScale * density)
                val coreR = (3.4f * sizeScale * density)
                val glowCol = ColorUtils.setAlphaComponent(rippleAccentColor, (155f * crestVis).roundToInt().coerceIn(0, 200))
                val coreCol = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(rippleAccentColor, Color.WHITE, 0.62f), (235f * crestVis).roundToInt().coerceIn(0, 245))
                rippleCrestPaint.color = glowCol
                canvas.drawCircle(edgeInset, waveY, glowR, rippleCrestPaint)
                canvas.drawCircle(w - edgeInset, waveY, glowR, rippleCrestPaint)
                rippleCrestPaint.color = coreCol
                canvas.drawCircle(edgeInset, waveY, coreR, rippleCrestPaint)
                canvas.drawCircle(w - edgeInset, waveY, coreR, rippleCrestPaint)
            }
        } else {
            drawRingPass(
                canvas, w, h, washReach, primaryTint, secondaryTint,
                activeShader, specularCometShader,
                coreStroke, midStroke, outerStroke,
                baseRimAlpha, baseGlowAlpha, vis, beatPulse,
            )
        }

        // 3. 42종 분위기 테마별(또는 가사 없는 곡용 강조 색상) 전용 베젤 마이크로 이펙트 (항상 화면 외곽 2~9.5dp 띠 안에서만 연출)
        if (!melodyClassic || style != VisualizerStyle.MELODY) {
            if (theme != null) {
                drawThemeBezelMicroEffects(canvas, w, h, theme, vis, beatPulse)
            } else {
                drawAccentBezelMicroEffects(canvas, w, h, vis, beatPulse)
            }
        }
    }

    private fun drawRingPass(
        canvas: Canvas,
        w: Float,
        h: Float,
        washReach: Float,
        primaryTint: Int,
        secondaryTint: Int,
        ringShader: SweepGradient?,
        specShader: SweepGradient?,
        coreStroke: Float,
        midStroke: Float,
        outerStroke: Float,
        baseRimAlpha: Float,
        baseGlowAlpha: Float,
        vis: Float,
        beatPulse: Float,
    ) {
        drawSlimEdgeWash(canvas, w, h, washReach, primaryTint, secondaryTint, baseGlowAlpha * 0.88f)

        buildInsetRingPath(w, h, outerStroke * 0.32f)
        outerGlowPaint.shader = ringShader
        outerGlowPaint.strokeWidth = outerStroke
        outerGlowPaint.alpha = (baseGlowAlpha * 0.58f * 255f).roundToInt().coerceIn(0, 105)
        canvas.drawPath(borderPath, outerGlowPaint)

        buildInsetRingPath(w, h, midStroke * 0.42f)
        midAuraPaint.shader = ringShader
        midAuraPaint.strokeWidth = midStroke
        midAuraPaint.alpha = (baseRimAlpha * 0.46f * 255f).roundToInt().coerceIn(0, 135)
        canvas.drawPath(borderPath, midAuraPaint)

        buildInsetRingPath(w, h, coreStroke * 0.55f)
        coreRimPaint.shader = ringShader
        coreRimPaint.strokeWidth = coreStroke
        coreRimPaint.alpha = (baseRimAlpha * 255f).roundToInt().coerceIn(0, 232)
        canvas.drawPath(borderPath, coreRimPaint)

        specularRimPaint.shader = specShader
        specularRimPaint.strokeWidth = (coreStroke * 1.15f).coerceAtLeast(1.4f * density)
        specularRimPaint.alpha = ((0.48f + midHighSmooth * 0.32f + beatPulse * 0.25f) * vis * 255f).roundToInt().coerceIn(0, 235)
        canvas.drawPath(borderPath, specularRimPaint)

        if (liquidGlassEnabled) {
            val blendTarget = if (liquidGlassCrystal) Color.rgb(153, 246, 255) else Color.WHITE
            val threadCol = ColorUtils.blendARGB(primaryTint, blendTarget, if (liquidGlassCrystal) 0.78f else 0.72f)
            val mult = if (liquidGlassCrystal) 1.32f else 1.0f
            val threadAlpha = ((0.26f + midHighSmooth * 0.22f + beatPulse * 0.16f) * vis * glassStrength * mult * 255f).roundToInt().coerceIn(0, if (liquidGlassCrystal) 195 else 145)
            if (threadAlpha > 4) {
                glassCorePaint.color = ColorUtils.setAlphaComponent(threadCol, threadAlpha)
                glassCorePaint.strokeWidth = ((if (liquidGlassCrystal) 1.05f else 0.85f) * density).coerceAtLeast(1f)
                canvas.drawPath(borderPath, glassCorePaint)
            }
        }

        outerGlowPaint.shader = null
        midAuraPaint.shader = null
        coreRimPaint.shader = null
        specularRimPaint.shader = null
    }

    private fun pointTinted(baseColor: Int, index: Int): Int =
        if (index % 5 == 0) ColorUtils.blendARGB(baseColor, accentColor, 0.42f) else baseColor

    private fun drawAccentBezelMicroEffects(
        canvas: Canvas,
        w: Float,
        h: Float,
        vis: Float,
        beatPulse: Float,
    ) {
        val cornerGuard = maxOf(cornerTL, cornerBR) * 0.72f
        val spanY = (h - cornerGuard * 2f).coerceAtLeast(20f)
        val spanX = (w - cornerGuard * 2f).coerceAtLeast(20f)
        val aBase = ((0.44f + midHighSmooth * 0.28f + beatPulse * 0.24f) * vis).coerceIn(0f, 0.80f)
        val palette = intArrayOf(accentColor, color0, color1, color2)

        microPaint.style = Paint.Style.FILL
        for (i in 0 until 18) {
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
            val tw = 0.38f + 0.62f * ((sin(auroraTime * 2.8f + p.phase) + 1f) * 0.5f)
            val col = palette[i % palette.size]
            microPaint.color = ColorUtils.setAlphaComponent(col, (aBase * tw * 255f).roundToInt().coerceIn(0, 200))
            if (i % 3 == 0) {
                drawTinyFourPointStar(canvas, x, y, 3.0f * density * p.sizeScale * tw)
            } else {
                canvas.drawCircle(x, y, 1.55f * density * p.sizeScale, microPaint)
            }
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
        val cornerGuard = maxOf(cornerTL, cornerBR) * 0.72f
        val spanY = (h - cornerGuard * 2f).coerceAtLeast(20f)
        val spanX = (w - cornerGuard * 2f).coerceAtLeast(20f)
        val aBase = ((0.42f + midHighSmooth * 0.28f + beatPulse * 0.24f) * vis).coerceIn(0f, 0.78f)

        when (theme) {
            MoodEffectTheme.RAIN, MoodEffectTheme.BREAKUP, MoodEffectTheme.CITY_RAIN -> {
                val col = when (theme) {
                    MoodEffectTheme.RAIN -> 0xFFBAE6FD.toInt()
                    MoodEffectTheme.CITY_RAIN -> 0xFF22D3EE.toInt()
                    else -> 0xFF93C5FD.toInt()
                }
                microPaint.style = Paint.Style.STROKE
                microPaint.strokeWidth = 1.25f * density
                for (i in 0 until 16) {
                    val p = microParticles[i]
                    val left = i % 2 == 0
                    val x = if (left) (1.8f + p.offsetFrac * 5.0f) * density else w - (1.8f + p.offsetFrac * 5.0f) * density
                    val y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val len = (7f + p.sizeScale * 7f) * density
                    val dropCol = if (theme == MoodEffectTheme.CITY_RAIN && i % 3 == 0) theme.secondaryColorInt else col
                    microPaint.color = ColorUtils.setAlphaComponent(pointTinted(dropCol, i), (aBase * 0.85f * 255f).roundToInt().coerceIn(0, 185))
                    canvas.drawLine(x, y, x - 0.8f * density, y + len, microPaint)
                }
            }

            MoodEffectTheme.SNOW, MoodEffectTheme.WINTER, MoodEffectTheme.SNOWY_NIGHT,
            MoodEffectTheme.BLIZZARD, MoodEffectTheme.DANDELION -> {
                val colA = when (theme) {
                    MoodEffectTheme.WINTER -> 0xFFA5F3FC.toInt()
                    MoodEffectTheme.SNOWY_NIGHT -> 0xFFFDE047.toInt()
                    MoodEffectTheme.DANDELION -> 0xFFFEF08A.toInt()
                    else -> Color.WHITE
                }
                for (i in 0 until 18) {
                    val p = microParticles[i]
                    val left = i % 2 == 0
                    val x = if (left) (2.2f + p.offsetFrac * 5.5f) * density else w - (2.2f + p.offsetFrac * 5.5f) * density
                    val y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val a = (aBase * (0.6f + 0.4f * sin(auroraTime * 2f + p.phase)) * 255f).roundToInt().coerceIn(0, 195)
                    val col = if (theme == MoodEffectTheme.SNOWY_NIGHT && i % 3 == 1) 0xFFEF4444.toInt() else if (theme == MoodEffectTheme.SNOWY_NIGHT && i % 3 == 2) Color.WHITE else colA
                    microPaint.color = ColorUtils.setAlphaComponent(pointTinted(col, i), a)
                    if (i % 3 == 0) {
                        drawTinyCrystal(canvas, x, y, 3.2f * density * p.sizeScale, p.rotDeg)
                    } else {
                        microPaint.style = Paint.Style.FILL
                        canvas.drawCircle(x, y, 1.45f * density * p.sizeScale, microPaint)
                    }
                }
            }

            MoodEffectTheme.BUTTERFLY -> {
                microPaint.style = Paint.Style.FILL
                for (i in 0 until 12) {
                    val p = microParticles[i]
                    val left = i % 2 == 0
                    val sway = sin(auroraTime * 2.4f + p.phase) * 1.8f * density
                    val x = if (left) (3.0f + p.offsetFrac * 5.0f) * density + sway else w - (3.0f + p.offsetFrac * 5.0f) * density - sway
                    val y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val flap = 0.35f + 0.65f * abs(sin(auroraTime * 8.2f + p.phase))
                    val col = if (i % 2 == 0) theme.primaryColorInt else theme.secondaryColorInt
                    microPaint.color = ColorUtils.setAlphaComponent(pointTinted(col, i), (aBase * 0.9f * 255f).roundToInt().coerceIn(0, 195))
                    drawTinyButterfly(canvas, x, y, 3.6f * density * p.sizeScale, flap, p.rotDeg * 0.12f)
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
                val cA = theme.primaryColorInt
                val cB = theme.secondaryColorInt
                microPaint.style = Paint.Style.FILL
                for (i in 0 until 16) {
                    val p = microParticles[i]
                    val left = i % 2 == 0
                    val sway = sin(auroraTime * 1.9f + p.phase) * 1.5f * density
                    val x = if (left) (2.5f + p.offsetFrac * 5.2f) * density + sway else w - (2.5f + p.offsetFrac * 5.2f) * density - sway
                    val y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val col = if (i % 2 == 0) cA else cB
                    microPaint.color = ColorUtils.setAlphaComponent(pointTinted(col, i), (aBase * 0.85f * 255f).roundToInt().coerceIn(0, 190))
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

            MoodEffectTheme.LANTERN,
            MoodEffectTheme.FIRE,
            MoodEffectTheme.SUNSET,
            MoodEffectTheme.SUMMER,
            MoodEffectTheme.DAWN,
            MoodEffectTheme.DESERT,
            MoodEffectTheme.COFFEE_CAFE,
            MoodEffectTheme.CHERRY_WINE,
            MoodEffectTheme.BLOOD_MOON,
            MoodEffectTheme.CANDLELIGHT,
            MoodEffectTheme.GOLDEN_HOUR,
            MoodEffectTheme.VINYL_LOUNGE,
            MoodEffectTheme.FIRE_SPARKS -> {
                microPaint.style = Paint.Style.FILL
                for (i in 0 until 18) {
                    val p = microParticles[i]
                    val onBottom = i < 6
                    val x = if (onBottom) cornerGuard + p.pos.coerceIn(0f, 1f) * spanX
                    else if (i % 2 == 0) (2.0f + p.offsetFrac * 5.0f) * density
                    else w - (2.0f + p.offsetFrac * 5.0f) * density
                    val y = if (onBottom) h - (2.0f + p.offsetFrac * 4.5f) * density
                    else cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val flicker = 0.45f + 0.55f * sin(auroraTime * 5.2f + p.phase)
                    val col = if (i % 2 == 0) theme.primaryColorInt else theme.secondaryColorInt
                    microPaint.color = ColorUtils.setAlphaComponent(pointTinted(col, i), (aBase * flicker * 255f).roundToInt().coerceIn(0, 200))
                    canvas.drawCircle(x, y, (if (theme == MoodEffectTheme.LANTERN) 2.0f else 1.5f) * density * p.sizeScale, microPaint)
                }
            }

            MoodEffectTheme.RAINBOW -> {
                val rCols = intArrayOf(0xFFF43F5E.toInt(), 0xFFF97316.toInt(), 0xFFFACC15.toInt(), 0xFF4ADE80.toInt(), 0xFF38BDF8.toInt(), 0xFFA855F7.toInt())
                microPaint.style = Paint.Style.FILL
                for (i in 0 until 18) {
                    val p = microParticles[i]
                    val left = i % 2 == 0
                    val x = if (left) (2.2f + p.offsetFrac * 4.5f) * density else w - (2.2f + p.offsetFrac * 4.5f) * density
                    val y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val tw = 0.45f + 0.55f * ((sin(auroraTime * 3.2f + p.phase) + 1f) * 0.5f)
                    microPaint.color = ColorUtils.setAlphaComponent(rCols[i % rCols.size], (aBase * tw * 255f).roundToInt().coerceIn(0, 195))
                    drawTinyFourPointStar(canvas, x, y, 2.8f * density * p.sizeScale * tw)
                }
            }

            MoodEffectTheme.NIGHT_SKY,
            MoodEffectTheme.SPACE,
            MoodEffectTheme.MOONLIGHT,
            MoodEffectTheme.GOLD_LUXURY,
            MoodEffectTheme.ANIME_MAGIC,
            MoodEffectTheme.LOVE,
            MoodEffectTheme.FIREFLY,
            MoodEffectTheme.DREAM,
            MoodEffectTheme.NOSTALGIA,
            MoodEffectTheme.CLOUD_SKY,
            MoodEffectTheme.METEOR_SHOWER,
            MoodEffectTheme.COSMIC_DUST,
            MoodEffectTheme.CRYSTAL_PRISM,
            MoodEffectTheme.SUN_GLINT,
            MoodEffectTheme.PAPER_PLANE,
            MoodEffectTheme.PASTEL_CLOUDS -> {
                microPaint.style = Paint.Style.FILL
                for (i in 0 until 18) {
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
                    microPaint.color = ColorUtils.setAlphaComponent(pointTinted(col, i), (aBase * tw * 255f).roundToInt().coerceIn(0, 200))
                    if (theme == MoodEffectTheme.NIGHT_SKY || theme == MoodEffectTheme.SPACE || theme == MoodEffectTheme.MOONLIGHT ||
                        theme == MoodEffectTheme.GOLD_LUXURY || theme == MoodEffectTheme.ANIME_MAGIC ||
                        theme == MoodEffectTheme.METEOR_SHOWER || theme == MoodEffectTheme.COSMIC_DUST ||
                        theme == MoodEffectTheme.CRYSTAL_PRISM || theme == MoodEffectTheme.SUN_GLINT
                    ) {
                        drawTinyFourPointStar(canvas, x, y, 3.1f * density * p.sizeScale * tw)
                    } else {
                        canvas.drawCircle(x, y, 1.65f * density * p.sizeScale, microPaint)
                    }
                }
            }

            MoodEffectTheme.STORM, MoodEffectTheme.THUNDER_CLOUD -> {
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

            MoodEffectTheme.AURORA,
            MoodEffectTheme.OCEAN,
            MoodEffectTheme.WATER_RIPPLE,
            MoodEffectTheme.UNDERWATER,
            MoodEffectTheme.NEON_CITY,
            MoodEffectTheme.CYBER,
            MoodEffectTheme.CLUB,
            MoodEffectTheme.MIDNIGHT_DRIVE,
            MoodEffectTheme.MIST_FOG,
            MoodEffectTheme.MIDNIGHT_OCEAN -> {
                microPaint.style = Paint.Style.FILL
                for (i in 0 until 12) {
                    val p = microParticles[i]
                    val x = if (i % 2 == 0) (2.0f + p.offsetFrac * 3.5f) * density else w - (2.0f + p.offsetFrac * 3.5f) * density
                    val y = cornerGuard + p.pos.coerceIn(0f, 1f) * spanY
                    val boost = maxOf(0.35f, beatPulse)
                    val col = if (i % 3 == 0) Color.WHITE else theme.secondaryColorInt
                    microPaint.color = ColorUtils.setAlphaComponent(pointTinted(col, i), (boost * aBase * 225f).roundToInt().coerceIn(0, 175))
                    canvas.drawCircle(x, y, 1.35f * density, microPaint)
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

    private fun drawTinyButterfly(canvas: Canvas, cx: Float, cy: Float, sz: Float, flap: Float, tiltDeg: Float) {
        val wx = sz * flap.coerceIn(0.3f, 1f)
        canvas.save()
        canvas.rotate(tiltDeg, cx, cy)
        microPath.rewind()
        microPath.moveTo(cx, cy)
        microPath.cubicTo(cx + wx * 0.6f, cy - sz * 0.9f, cx + wx, cy - sz * 0.2f, cx, cy + sz * 0.4f)
        microPath.cubicTo(cx - wx, cy - sz * 0.2f, cx - wx * 0.6f, cy - sz * 0.9f, cx, cy)
        microPath.close()
        canvas.drawPath(microPath, microPaint)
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
        val aInt = (alpha * 255f).roundToInt().coerceIn(0, 118)
        val reachInt = reach.toInt().coerceAtLeast(1)
        if (washCacheW != w || washCacheH != h || washCacheReach != reachInt ||
            washCachePrimary != primaryCol || washCacheSecondary != secondaryCol || washTopGrad == null
        ) {
            washCacheW = w
            washCacheH = h
            washCacheReach = reachInt
            washCachePrimary = primaryCol
            washCacheSecondary = secondaryCol
            val c0 = ColorUtils.setAlphaComponent(primaryCol, 255)
            val c1 = ColorUtils.setAlphaComponent(secondaryCol, 255)
            washTopGrad = LinearGradient(0f, 0f, 0f, reach, c0, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            washBottomGrad = LinearGradient(0f, h, 0f, h - reach, c1, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            washLeftGrad = LinearGradient(0f, 0f, reach * 0.85f, 0f, c0, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            washRightGrad = LinearGradient(w, 0f, w - reach * 0.85f, 0f, c1, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }

        washPaint.alpha = aInt
        washPaint.shader = washTopGrad
        canvas.drawRect(0f, 0f, w, reach, washPaint)

        washPaint.shader = washBottomGrad
        canvas.drawRect(0f, h - reach, w, h, washPaint)

        washPaint.shader = washLeftGrad
        canvas.drawRect(0f, 0f, reach * 0.85f, h, washPaint)

        washPaint.shader = washRightGrad
        canvas.drawRect(w - reach * 0.85f, 0f, w, h, washPaint)

        washPaint.shader = null
        washPaint.alpha = 255
    }

    companion object {
        private const val MICRO_PARTICLE_COUNT = 28
    }
}
