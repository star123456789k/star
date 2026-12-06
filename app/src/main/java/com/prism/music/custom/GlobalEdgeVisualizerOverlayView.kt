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
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 다이나믹 아일랜드 활성화 시 화면 전체 4면 가장자리에 전역으로 그려지는 오디오 반응형 비주얼라이저 오버레이.
 * - 터치 통과(FLAG_NOT_TOUCHABLE) 투명 윈도우로서 앱/게임/런처 조작을 전혀 방해하지 않습니다.
 * - 화면 중앙은 항상 100% 투명하게 비워 두고, 기기 하드웨어 라운드 코너 곡률을 자동 감지해 가장자리만 감쌉니다.
 * - 앱 설정의 비주얼라이저 모드(오토 / 멜로디 / 베이스) 및 곡 분위기 색감과 실시간 연동됩니다.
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
    private var moodPrimary: Int? = null
    private var moodSecondary: Int? = null

    private var cornerTL = 26f * density
    private var cornerTR = 26f * density
    private var cornerBR = 26f * density
    private var cornerBL = 26f * density
    private var avgCornerR = 26f * density

    // 오디오 물리 상태 (GC 0)
    private var presence = 0f
    private var rmsSmooth = 0f
    private var bassSmooth = 0f
    private var midHighSmooth = 0f
    private var kickImpulse = 0f
    private var bassBounce = 0f
    private var prevBass = 0f
    private var auroraTime = 0f

    // 오토 씬 3상태 분류기 (멜로디 ↔ 베이스 ↔ 클라이맥스 융합)
    private var autoBassAvg = 0f
    private var autoMidAvg = 0f
    private var autoRmsAvg = 0f
    private var autoKickDensity = 0f
    private var autoDwellSec = 0f
    private var autoClimaxDwellSec = 0f
    private var autoTargetBass = false
    private var autoTargetClimax = false
    private var sceneBlend = 0f
    private var climaxFusion = 0f

    private val smoothBands = FloatArray(BAND_COUNT)
    private val sideWave = Array(4) { FloatArray(WAVE_POINTS) }
    private val ptX = FloatArray(WAVE_POINTS)
    private val ptY = FloatArray(WAVE_POINTS)

    private val wavePath = Path()
    private val crestPath = Path()
    private val borderPath = Path()
    private val borderRect = RectF()
    private val borderRadii = FloatArray(8)

    private var sweepShader: SweepGradient? = null
    private val sweepMatrix = Matrix()
    private var paletteDirty = true

    private val edgeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val waveFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val crestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val motePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    fun setVisualizerStyle(nextStyle: VisualizerStyle, nextMelodyClassic: Boolean) {
        style = nextStyle
        melodyClassic = nextMelodyClassic
        if (nextStyle == VisualizerStyle.OFF) {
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

    fun setMoodTint(primary: Int?, secondary: Int?) {
        if (moodPrimary != primary || moodSecondary != secondary) {
            moodPrimary = primary
            moodSecondary = secondary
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
        climaxFusion = 0f
        autoTargetBass = false
        autoTargetClimax = false
        autoDwellSec = 0f
        autoClimaxDwellSec = 0f
        smoothBands.fill(0f)
        for (w in sideWave) w.fill(0f)
        invalidate()
    }

    /**
     * 60fps 주기로 오디오 프레임을 반영합니다.
     * 일시정지 후 페이드아웃이 완전히 끝나면 false를 반환해 서비스가 오디오 캡처를 해제할 수 있게 합니다.
     */
    fun stepAudio(frame: ReactiveAudioFrame, playing: Boolean, dtSec: Float): Boolean {
        val dt = dtSec.coerceIn(0.004f, 0.05f)
        if (style == VisualizerStyle.OFF) {
            presence = 0f
            return false
        }

        presence = if (playing) {
            (presence + dt / 0.30f).coerceAtMost(1f)
        } else {
            (presence - dt / 0.58f).coerceAtLeast(0f)
        }
        val pEase = presence * presence * (3f - 2f * presence)

        val tRms = frame.rmsEnergy * pEase
        val tBass = frame.bassImpact * pEase
        val tMid = frame.midHighEnergy * pEase

        val attack = 1f - exp((-dt / 0.032f).toDouble()).toFloat()
        val release = 1f - exp((-dt / 0.145f).toDouble()).toFloat()
        rmsSmooth += (tRms - rmsSmooth) * if (tRms > rmsSmooth) attack else release
        bassSmooth += (tBass - bassSmooth) * if (tBass > bassSmooth) attack else release
        midHighSmooth += (tMid - midHighSmooth) * if (tMid > midHighSmooth) attack else release

        val risingKick = playing && tBass >= 0.44f && (prevBass < 0.42f || tBass - prevBass >= 0.13f)
        if (risingKick) {
            kickImpulse = maxOf(kickImpulse, (tBass * 1.1f).coerceIn(0.35f, 1.0f))
        }
        kickImpulse *= exp((-dt / 0.14f).toDouble()).toFloat()
        if (kickImpulse < 0.005f) kickImpulse = 0f

        val bounceTarget = (tBass * 0.65f + kickImpulse * 0.45f).coerceIn(0f, 1.1f)
        bassBounce += (bounceTarget - bassBounce) * if (bounceTarget > bassBounce) 0.38f else 0.16f

        auroraTime += dt * (0.78f + rmsSmooth * 0.62f) * (0.25f + 0.75f * pEase)

        when (style) {
            VisualizerStyle.MELODY -> {
                sceneBlend = 0f
                climaxFusion = 0f
            }
            VisualizerStyle.BASS -> {
                sceneBlend = 1f
                climaxFusion = 0f
            }
            VisualizerStyle.AUTO -> {
                val slow = 1f - exp((-dt / 1.65f).toDouble()).toFloat()
                autoBassAvg += (tBass - autoBassAvg) * slow
                autoMidAvg += (tMid - autoMidAvg) * slow
                autoRmsAvg += (tRms - autoRmsAvg) * slow

                val kDecay = exp((-dt / 2.2f).toDouble()).toFloat()
                autoKickDensity = (autoKickDensity * kDecay + if (risingKick) 0.38f else 0f).coerceIn(0f, 1.3f)
                val bScore = (autoKickDensity * 0.46f + autoBassAvg * 0.34f + autoRmsAvg * 0.18f).coerceIn(0f, 1.3f)

                if (playing) {
                    autoDwellSec += dt
                    autoClimaxDwellSec += dt
                }
                if (!autoTargetBass && autoDwellSec >= 2.2f && bScore >= 0.52f) {
                    autoTargetBass = true
                    autoDwellSec = 0f
                } else if (autoTargetBass && autoDwellSec >= 2.6f && bScore <= 0.34f) {
                    autoTargetBass = false
                    autoDwellSec = 0f
                }

                val bothHigh = autoMidAvg >= 0.38f && autoRmsAvg >= 0.42f && (autoKickDensity >= 0.28f || autoBassAvg >= 0.28f)
                val exitClimax = autoMidAvg <= 0.28f || autoRmsAvg <= 0.32f || (autoKickDensity <= 0.18f && autoBassAvg <= 0.18f)
                if (!autoTargetClimax && ((playing && tMid >= 0.50f && tBass >= 0.60f) || (bothHigh && autoClimaxDwellSec >= 1.5f))) {
                    autoTargetClimax = true
                    autoClimaxDwellSec = 0f
                } else if (autoTargetClimax && autoClimaxDwellSec >= 2.0f && exitClimax) {
                    autoTargetClimax = false
                    autoClimaxDwellSec = 0f
                }

                val tScene = if (autoTargetBass) 1f else 0f
                sceneBlend += ((tScene - sceneBlend).coerceIn(-dt / 1.1f, dt / 1.1f))
                val tFuse = if (autoTargetClimax && playing) 1f else 0f
                climaxFusion += ((tFuse - climaxFusion).coerceIn(-dt / 0.85f, dt / 1.2f))
            }
            VisualizerStyle.OFF -> {}
        }

        // 32밴드 스무딩 + 4면 가장자리 스펙트럼 파형 갱신
        val src = frame.bands
        val count = min(BAND_COUNT, src.size)
        val bRise = 1f - exp((-dt / 0.022f).toDouble()).toFloat()
        val bFall = 1f - exp((-dt / 0.110f).toDouble()).toFloat()
        for (i in 0 until count) {
            val tv = (src[i] * pEase).coerceIn(0f, 1f)
            val prev = smoothBands[i]
            smoothBands[i] = prev + (tv - prev) * if (tv > prev) bRise else bFall
        }

        val bandLast = (BAND_COUNT - 1).coerceAtLeast(1)
        for (side in 0 until 4) {
            val wave = sideWave[side]
            for (i in 0 until WAVE_POINTS) {
                if (i == 0 || i == WAVE_POINTS - 1) {
                    wave[i] = 0f
                    continue
                }
                val u = i.toFloat() / (WAVE_POINTS - 1)
                val sym = 1f - kotlin.math.abs(u * 2f - 1f)
                val env = sin(u * PI).toFloat().pow(0.62f)
                val bPos = ((sym * 0.72f + ((side * 0.17f) % 0.24f)) * bandLast).coerceIn(0f, bandLast.toFloat())
                val idx0 = bPos.toInt().coerceIn(0, bandLast)
                val idx1 = (idx0 + 1).coerceAtMost(bandLast)
                val frac = bPos - idx0
                val sample = smoothBands[idx0] + (smoothBands[idx1] - smoothBands[idx0]) * frac
                val shaped = (sample.pow(0.76f) * 0.78f + tBass * 0.34f + kickImpulse * 0.24f).coerceIn(0f, 1.25f)
                wave[i] = env * shaped
            }
        }

        prevBass = tBass
        invalidate()
        return playing || presence > 0.008f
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
        val fallback = 26f * density
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && insets != null) {
            val tl = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
            val tr = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat() ?: 0f
            val br = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat() ?: 0f
            val bl = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f
            cornerTL = if (tl > 4f) tl else fallback
            cornerTR = if (tr > 4f) tr else fallback
            cornerBR = if (br > 4f) br else fallback
            cornerBL = if (bl > 4f) bl else fallback
        } else {
            cornerTL = fallback
            cornerTR = fallback
            cornerBR = fallback
            cornerBL = fallback
        }
        avgCornerR = (cornerTL + cornerTR + cornerBR + cornerBL) * 0.25f
        borderRadii[0] = cornerTL; borderRadii[1] = cornerTL
        borderRadii[2] = cornerTR; borderRadii[3] = cornerTR
        borderRadii[4] = cornerBR; borderRadii[5] = cornerBR
        borderRadii[6] = cornerBL; borderRadii[7] = cornerBL
    }

    private fun ensureSweepShader(w: Float, h: Float) {
        if (!paletteDirty && sweepShader != null) return
        paletteDirty = false
        val m0 = moodPrimary?.let { ColorUtils.blendARGB(color0, it, 0.36f) } ?: color0
        val m1 = moodSecondary?.let { ColorUtils.blendARGB(color1, it, 0.36f) } ?: color1
        val acc = moodPrimary?.let { ColorUtils.blendARGB(accentColor, it, 0.28f) } ?: accentColor
        val colors = intArrayOf(m0, m1, acc, color2, m0)
        sweepShader = SweepGradient(w * 0.5f, h * 0.5f, colors, null)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (style == VisualizerStyle.OFF) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 2f || h <= 2f) return

        val pEase = presence * presence * (3f - 2f * presence)
        val vis = (pEase * intensityMul).coerceIn(0f, 1.35f)
        if (vis <= 0.01f) return

        ensureSweepShader(w, h)
        val cx = w * 0.5f
        val cy = h * 0.5f
        sweepMatrix.setRotate((auroraTime * 28f) % 360f, cx, cy)
        sweepShader?.setLocalMatrix(sweepMatrix)

        val melodyVis = when (style) {
            VisualizerStyle.MELODY -> vis
            VisualizerStyle.AUTO -> vis * maxOf(1f - sceneBlend, climaxFusion * 0.90f)
            else -> 0f
        }
        val bassVis = when (style) {
            VisualizerStyle.BASS -> vis
            VisualizerStyle.AUTO -> vis * maxOf(sceneBlend, climaxFusion)
            else -> 0f
        }

        if (melodyVis > 0.01f) {
            drawMelodyEdgeAura(canvas, w, h, melodyVis)
        }
        if (bassVis > 0.01f) {
            drawBassEdgeSpectrum(canvas, w, h, bassVis)
        }
    }

    private fun drawMelodyEdgeAura(canvas: Canvas, w: Float, h: Float, vis: Float) {
        val effAccent = moodPrimary?.let { ColorUtils.blendARGB(accentColor, it, 0.32f) } ?: accentColor
        val auraMul = if (melodyClassic) 0.78f else 1.05f
        val reach = (16f + rmsSmooth * 10f + midHighSmooth * 7f).coerceIn(10f, 32f) * density * auraMul
        val edgeAlpha = ((0.18f + rmsSmooth * 0.18f + midHighSmooth * 0.12f) * vis).coerceIn(0f, 0.44f)

        // 4면 안쪽으로 부드럽게 스며드는 오로라 가장자리 글로우 (중앙은 완전 투명)
        drawEdgeWash(canvas, w, h, reach, effAccent, ColorUtils.blendARGB(color1, color2, 0.5f), edgeAlpha)

        // 기기 라운드 코너 곡률을 따라 회전하는 SweepGradient 3색 오로라 림
        val shader = sweepShader
        borderRect.set(0f, 0f, w, h)
        borderPath.rewind()
        borderPath.addRoundRect(borderRect, borderRadii, Path.Direction.CW)

        rimPaint.shader = shader
        rimPaint.strokeWidth = (10f + rmsSmooth * 6f) * density
        rimPaint.alpha = (edgeAlpha * 0.52f * 255f).roundToInt().coerceIn(0, 125)
        canvas.drawPath(borderPath, rimPaint)

        rimPaint.strokeWidth = (2.2f + midHighSmooth * 1.4f) * density
        rimPaint.alpha = ((0.44f + rmsSmooth * 0.28f + midHighSmooth * 0.18f) * vis * 255f).roundToInt().coerceIn(0, 195)
        canvas.drawPath(borderPath, rimPaint)
        rimPaint.shader = null

        // 와이드 오로라 모드일 때 좌/우 화면 가장자리를 따라 흐르는 섬세한 반짝임 입자
        if (!melodyClassic) {
            val aBase = ((0.26f + midHighSmooth * 0.34f) * vis).coerceIn(0f, 0.56f)
            for (i in 0 until 8) {
                val leftSide = i % 2 == 0
                val yFrac = ((i * 0.23f + auroraTime * (0.045f + (i % 3) * 0.015f)) % 0.86f) + 0.07f
                val mx = if (leftSide) (4f + sin(auroraTime * 1.8f + i) * 2f) * density else w - (4f + cos(auroraTime * 1.8f + i) * 2f) * density
                val my = yFrac * h
                val twinkle = 0.45f + 0.55f * ((sin(auroraTime * 3.1f + i * 1.7f) + 1f) * 0.5f)
                motePaint.color = ColorUtils.setAlphaComponent(if (leftSide) color0 else color1, (aBase * twinkle * 255f).roundToInt().coerceIn(0, 165))
                canvas.drawCircle(mx, my, (2.2f + (i % 3) * 0.8f) * density, motePaint)
            }
        }
    }

    private fun drawBassEdgeSpectrum(canvas: Canvas, w: Float, h: Float, vis: Float) {
        val effAccent = moodPrimary?.let { ColorUtils.blendARGB(accentColor, it, 0.28f) } ?: accentColor
        val brightAccent = ColorUtils.blendARGB(effAccent, Color.WHITE, 0.36f)
        val deepAccent = ColorUtils.blendARGB(effAccent, Color.BLACK, 0.22f)

        // 1. 4면 가장자리 + 킥 코너 글로우
        val baseReach = (14f + bassBounce * 12f + kickImpulse * 8f).coerceIn(10f, 34f) * density
        val glowAlpha = ((0.18f + bassSmooth * 0.20f + kickImpulse * 0.24f) * vis).coerceIn(0f, 0.54f)
        drawEdgeWash(canvas, w, h, baseReach, effAccent, moodSecondary ?: color2, glowAlpha)

        // 2. 4면 안쪽으로 솟구치는 실시간 32밴드 통짜 스펙트럼 웨이브 (최대 침투 <= 28dp * intensity)
        val maxInward = (24f * (intensityMul / FloatingLyricsConfig.DEFAULT_EDGE_INTENSITY).coerceIn(0.65f, 1.35f)) * density
        val pad = avgCornerR.coerceIn(14f * density, min(w, h) * 0.20f)
        val bodyAlpha = ((0.38f + bassBounce * 0.20f) * vis).coerceIn(0f, 0.62f)
        val lineAlpha = ((0.72f + kickImpulse * 0.24f) * vis).coerceIn(0f, 0.88f)

        crestPaint.color = ColorUtils.setAlphaComponent(brightAccent, (lineAlpha * 255f).roundToInt().coerceIn(0, 225))
        crestPaint.strokeWidth = (1.6f + kickImpulse * 0.8f) * density

        for (side in 0 until 4) {
            val wave = sideWave[side]
            val isHoriz = side == 0 || side == 2
            val span = (if (isHoriz) w else h) - pad * 2f
            if (span <= 16f) continue
            var peak = 0f
            for (v in wave) if (v > peak) peak = v
            if (peak <= 0.02f) continue

            val denom = (WAVE_POINTS - 1).coerceAtLeast(1)
            for (i in 0 until WAVE_POINTS) {
                val u = i.toFloat() / denom
                val pos = pad + u * span
                val depth = (wave[i] * maxInward).coerceIn(0f, maxInward * 1.2f)
                when (side) {
                    0 -> { ptX[i] = pos; ptY[i] = depth }
                    1 -> { ptX[i] = w - depth; ptY[i] = pos }
                    2 -> { ptX[i] = pos; ptY[i] = h - depth }
                    else -> { ptX[i] = depth; ptY[i] = pos }
                }
            }
            buildInwardEdgePaths(side, ptX, ptY, WAVE_POINTS, pad, w, h, wavePath, crestPath)

            val ext = (maxInward * peak).coerceAtLeast(6f * density)
            val aPeak = (bodyAlpha * 255f).roundToInt().coerceIn(0, 175)
            val aEdge = (bodyAlpha * 0.35f * 255f).roundToInt().coerceIn(0, 90)
            val cCrest = ColorUtils.setAlphaComponent(brightAccent, aPeak)
            val cEdge = ColorUtils.setAlphaComponent(deepAccent, aEdge)

            waveFillPaint.shader = when (side) {
                0 -> LinearGradient(0f, 0f, 0f, ext, cEdge, cCrest, Shader.TileMode.CLAMP)
                1 -> LinearGradient(w, 0f, w - ext, 0f, cEdge, cCrest, Shader.TileMode.CLAMP)
                2 -> LinearGradient(0f, h, 0f, h - ext, cEdge, cCrest, Shader.TileMode.CLAMP)
                else -> LinearGradient(0f, 0f, ext, 0f, cEdge, cCrest, Shader.TileMode.CLAMP)
            }
            canvas.drawPath(wavePath, waveFillPaint)
            waveFillPaint.shader = null
            canvas.drawPath(crestPath, crestPaint)
        }

        // 3. 킥 타격 순간 외곽 라운드 림 번쩍임
        if (kickImpulse > 0.04f) {
            borderRect.set(0f, 0f, w, h)
            borderPath.rewind()
            borderPath.addRoundRect(borderRect, borderRadii, Path.Direction.CW)
            rimPaint.shader = sweepShader
            rimPaint.strokeWidth = (2.6f + kickImpulse * 2.2f) * density
            rimPaint.alpha = (kickImpulse * 0.80f * vis * 255f).roundToInt().coerceIn(0, 215)
            canvas.drawPath(borderPath, rimPaint)
            rimPaint.shader = null
        }
    }

    private fun drawEdgeWash(
        canvas: Canvas,
        w: Float,
        h: Float,
        reach: Float,
        primaryCol: Int,
        secondaryCol: Int,
        alpha: Float,
    ) {
        if (alpha <= 0.008f) return
        val aInt = (alpha * 255f).roundToInt().coerceIn(0, 160)
        val c0 = ColorUtils.setAlphaComponent(primaryCol, aInt)
        val c1 = ColorUtils.setAlphaComponent(secondaryCol, aInt)

        edgeGlowPaint.shader = LinearGradient(0f, 0f, 0f, reach, c0, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, reach, edgeGlowPaint)

        edgeGlowPaint.shader = LinearGradient(0f, h, 0f, h - reach, c1, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, h - reach, w, h, edgeGlowPaint)

        edgeGlowPaint.shader = LinearGradient(0f, 0f, reach * 0.85f, 0f, c0, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, reach * 0.85f, h, edgeGlowPaint)

        edgeGlowPaint.shader = LinearGradient(w, 0f, w - reach * 0.85f, 0f, c1, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(w - reach * 0.85f, 0f, w, h, edgeGlowPaint)
        edgeGlowPaint.shader = null
    }

    private fun buildInwardEdgePaths(
        side: Int,
        x: FloatArray,
        y: FloatArray,
        count: Int,
        pad: Float,
        w: Float,
        h: Float,
        fillOut: Path,
        crestOut: Path,
    ) {
        fillOut.rewind()
        crestOut.rewind()

        when (side) {
            0 -> fillOut.moveTo(pad, 0f)
            1 -> fillOut.moveTo(w, pad)
            2 -> fillOut.moveTo(pad, h)
            else -> fillOut.moveTo(0f, pad)
        }
        fillOut.lineTo(x[0], y[0])
        crestOut.moveTo(x[0], y[0])

        for (i in 0 until count - 1) {
            val p0 = (i - 1).coerceAtLeast(0)
            val p1 = i
            val p2 = i + 1
            val p3 = (i + 2).coerceAtMost(count - 1)
            val c1x = x[p1] + (x[p2] - x[p0]) / 6f
            val c1y = y[p1] + (y[p2] - y[p0]) / 6f
            val c2x = x[p2] - (x[p3] - x[p1]) / 6f
            val c2y = y[p2] - (y[p3] - y[p1]) / 6f
            fillOut.cubicTo(c1x, c1y, c2x, c2y, x[p2], y[p2])
            crestOut.cubicTo(c1x, c1y, c2x, c2y, x[p2], y[p2])
        }

        when (side) {
            0 -> fillOut.lineTo(w - pad, 0f)
            1 -> fillOut.lineTo(w, h - pad)
            2 -> fillOut.lineTo(w - pad, h)
            else -> fillOut.lineTo(0f, h - pad)
        }
        fillOut.close()
    }

    companion object {
        private const val BAND_COUNT = 32
        private const val WAVE_POINTS = 29
    }
}
