package com.prism.music.ui.player

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.palette.graphics.Palette
import com.prism.music.data.prefs.VisualizerStyle
import com.prism.music.playback.ReactiveAudioEngine
import com.prism.music.playback.ReactiveAudioFrame
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// ---------------------------------------------------------------------------- 앨범 아트 3색 오로라 팔레트

@Immutable
internal data class AlbumThreeColors(val c0: Color, val c1: Color, val c2: Color)

private val albumThreeCache = object : LinkedHashMap<String, AlbumThreeColors>(0, 0.75f, true) {
    override fun removeEldestEntry(eldest: Map.Entry<String, AlbumThreeColors>) = size > 64
}

private fun tuneAuroraColor(rgb: Int, minLight: Float = 0.28f, maxLight: Float = 0.52f): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(rgb, hsl)
    hsl[1] = (hsl[1] * 1.12f).coerceIn(0.30f, 0.86f)
    hsl[2] = hsl[2].coerceIn(minLight, maxLight)
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun shiftHue(color: Color, degrees: Float, lightDelta: Float = 0f): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[0] = (hsl[0] + degrees + 360f) % 360f
    hsl[1] = hsl[1].coerceIn(0.36f, 0.84f)
    hsl[2] = (hsl[2] + lightDelta).coerceIn(0.26f, 0.54f)
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun hueDelta(a: Float, b: Float): Float {
    val d = abs(a - b)
    return if (d > 180f) 360f - d else d
}

@Composable
internal fun rememberAlbumThreeColors(url: String?, fallbackAccent: Color): AlbumThreeColors {
    val context = LocalContext.current
    val defaultSet = remember(fallbackAccent) {
        AlbumThreeColors(
            c0 = tuneAuroraColor(fallbackAccent.toArgb(), 0.30f, 0.50f),
            c1 = shiftHue(fallbackAccent, 38f, -0.06f),
            c2 = shiftHue(fallbackAccent, -42f, -0.08f),
        )
    }
    var raw by remember(url) {
        mutableStateOf(url?.let { synchronized(albumThreeCache) { albumThreeCache[it] } })
    }
    LaunchedEffect(url) {
        if (url == null) {
            raw = null
            return@LaunchedEffect
        }
        synchronized(albumThreeCache) { albumThreeCache[url] }?.let {
            raw = it
            return@LaunchedEffect
        }
        val built = withContext(Dispatchers.Default) {
            runCatching {
                val bmp = decodeSmall(context, url, 128) ?: return@runCatching null
                val palette = Palette.from(bmp).maximumColorCount(16).clearFilters().generate()
                val swatches = palette.swatches
                    .filter { it.population > 0 }
                    .sortedByDescending { sw ->
                        val hsl = FloatArray(3)
                        ColorUtils.colorToHSL(sw.rgb, hsl)
                        val lightWeight = when {
                            hsl[2] < 0.08f -> 0.25f
                            hsl[2] > 0.92f -> 0.35f
                            else -> 1f
                        }
                        sqrt(sw.population.toFloat()) * (0.28f + hsl[1]) * lightWeight
                    }
                val first = swatches.firstOrNull()?.rgb ?: return@runCatching null
                val h0 = FloatArray(3).also { ColorUtils.colorToHSL(first, it) }[0]
                val second = swatches.drop(1).firstOrNull { sw ->
                    val h = FloatArray(3).also { ColorUtils.colorToHSL(sw.rgb, it) }
                    h[1] >= 0.16f && hueDelta(h[0], h0) >= 28f
                }?.rgb
                val h1 = second?.let { FloatArray(3).also { a -> ColorUtils.colorToHSL(it, a) }[0] } ?: ((h0 + 45f) % 360f)
                val third = swatches.drop(1).firstOrNull { sw ->
                    if (sw.rgb == second) return@firstOrNull false
                    val h = FloatArray(3).also { ColorUtils.colorToHSL(sw.rgb, it) }
                    h[1] >= 0.14f && hueDelta(h[0], h0) >= 24f && hueDelta(h[0], h1) >= 24f
                }?.rgb
                val c0 = tuneAuroraColor(first, 0.30f, 0.52f)
                val c1 = second?.let { tuneAuroraColor(it, 0.28f, 0.50f) } ?: shiftHue(c0, 36f, -0.04f)
                val c2 = third?.let { tuneAuroraColor(it, 0.26f, 0.48f) } ?: shiftHue(c0, -40f, -0.06f)
                AlbumThreeColors(c0, c1, c2).also { synchronized(albumThreeCache) { albumThreeCache[url] = it } }
            }.getOrNull()
        }
        if (built != null) raw = built
    }
    val target = raw ?: defaultSet
    val anim0 by animateColorAsState(target.c0, tween(750, easing = FastOutSlowInEasing), label = "auroraC0")
    val anim1 by animateColorAsState(target.c1, tween(750, easing = FastOutSlowInEasing), label = "auroraC1")
    val anim2 by animateColorAsState(target.c2, tween(750, easing = FastOutSlowInEasing), label = "auroraC2")
    return AlbumThreeColors(anim0, anim1, anim2)
}

// ---------------------------------------------------------------------------- 120fps 오디오 반응형 상태 컨트롤러

internal class BokehParticle(
    var x: Float,
    var y: Float,
    val radiusFrac: Float,
    val speedY: Float,
    val driftX: Float,
    val phase: Float,
    val colorSlot: Int,
    val depth: Float,
)

/** 베이스 모드 우주 여행(3D 원근 워프) 흰색 빛 파티클 슬롯 (사전 할당, GC 0). */
internal class WarpStar(
    var angle: Float,
    var radialSpread: Float,
    var z: Float,
    var prevZ: Float,
    var sizeScale: Float,
    var brightness: Float,
)

/**
 * 120fps 비주얼라이저 실시간 상태 (Draw Phase 전용 읽기 -> 매 프레임 리컴포지션 0회).
 * - [presence] (0f..1f)로 재생 시작 시 부드럽게 페이드인, 일시정지 시 약 0.7초간 우아하게 페이드아웃됩니다.
 */
internal class ReactiveVisualizerState {
    val frameTick = mutableLongStateOf(0L)
    val frame = ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT)

    /** 0f(완전 정지) ~ 1f(활성). 일시정지/재개 시 부드러운 페이드 전환 담당. */
    var presence: Float = 0f

    // 공통 시간·페이즈
    var auroraTimeSec: Float = 0f
    var silkPhase: Float = 0f

    // 멜로디 모드 (Melody / Bloom) 물리 상태
    var melodyBreath: Float = 0f
    var melodyHaloRms: Float = 0f
    var melodyShimmer: Float = 0f
    val bokeh: Array<BokehParticle> = Array(18) { i ->
        val seed = (i * 0.6180339887f + 0.13f) % 1f
        val seed2 = (i * 0.3819660113f + 0.07f) % 1f
        val depth = 0.45f + (i % 4) * 0.18f
        BokehParticle(
            x = 0.05f + seed * 0.90f,
            y = 0.04f + seed2 * 0.92f,
            radiusFrac = (0.008f + (i % 5) * 0.0052f) * depth,
            speedY = (0.010f + (i % 4) * 0.0065f) * depth,
            driftX = (0.015f + (i % 5) * 0.005f),
            phase = i * 1.37f,
            colorSlot = i % 4,
            depth = depth,
        )
    }

    // 베이스 모드 (Bass / Pulse) 물리 상태
    var bassBounce: Float = 0f
    var bassBackdropPulse: Float = 0f
    var bassRmsSmooth: Float = 0f
    var kickImpulse: Float = 0f
    var shakeXDp: Float = 0f
    var shakeYDp: Float = 0f
    var rotationDeg: Float = 0f
    var chromaPx: Float = 0f

    /** 레퍼런스 스타일 4면 초밀집 스펙트럼(면당 44바 = 총 176바)의 부드러운 120fps 관성 버퍼 (GC 0). */
    val sideBars: Array<FloatArray> = Array(4) { FloatArray(BASS_BARS_PER_SIDE) }
    val roundBars: FloatArray = FloatArray(BASS_ROUND_BARS)

    /** 베이스 모드 우주 여행 흰색 빛 파티클 풀 (56개, 사전 할당). */
    val warpStars: Array<WarpStar> = Array(WARP_STAR_COUNT) { i ->
        val a = (i * 2.3999632f) % (2.0 * PI).toFloat()
        val spread = 0.38f + ((i * 0.75487766f) % 1f) * 1.15f
        val z0 = 0.10f + ((i.toFloat() / WARP_STAR_COUNT) * 0.88f)
        WarpStar(
            angle = a,
            radialSpread = spread,
            z = z0,
            prevZ = z0,
            sizeScale = 0.65f + (i % 5) * 0.24f,
            brightness = 0.55f + (i % 4) * 0.14f,
        )
    }
    private var starRecycleCounter: Int = 0

    private var prevBass: Float = 0f
    private var kickDir: Float = 1f
    private var kickAngle: Float = 0f
    private var kickCooldownSec: Float = 0f

    // API 33+ AGSL 셰이더 캐시
    val melodyShader: MelodyAuroraShader? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) MelodyAuroraShader() else null
    val bassShader: BassPulseBackdropShader? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) BassPulseBackdropShader() else null
    val chromaEffect: BassChromaEffect? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) BassChromaEffect() else null

    /** Smoothstep easing 적용된 최종 가시 계수 (0f..1f). */
    fun smoothPresence(): Float {
        val p = presence.coerceIn(0f, 1f)
        return p * p * (3f - 2f * p)
    }

    fun resetToRest() {
        frame.clear()
        presence = 0f
        melodyBreath = 0f
        melodyHaloRms = 0f
        melodyShimmer = 0f
        bassBounce = 0f
        bassBackdropPulse = 0f
        bassRmsSmooth = 0f
        kickImpulse = 0f
        shakeXDp = 0f
        shakeYDp = 0f
        rotationDeg = 0f
        chromaPx = 0f
        prevBass = 0f
        kickCooldownSec = 0f
        for (arr in sideBars) arr.fill(0f)
        roundBars.fill(0f)
        for (s in warpStars) s.prevZ = s.z
        frameTick.longValue++
    }

    fun stepPhysics(dtSec: Float, style: VisualizerStyle, playing: Boolean) {
        val dt = dtSec.coerceIn(0.001f, 0.05f)

        // 부드러운 페이드인(~0.30s) / 일시정지 시 페이드아웃(~0.70s)
        presence = if (playing) {
            (presence + dt / 0.30f).coerceAtMost(1f)
        } else {
            (presence - dt / 0.70f).coerceAtLeast(0f)
        }
        val pEase = smoothPresence()

        val bass = frame.bassImpact * pEase
        val midHigh = frame.midHighEnergy * pEase
        val rms = frame.rmsEnergy * pEase

        when (style) {
            VisualizerStyle.MELODY -> {
                val breathAlpha = 1f - exp((-dt / 0.065f).toDouble()).toFloat()
                melodyBreath += (bass - melodyBreath) * breathAlpha
                val rmsAlpha = 1f - exp((-dt / 0.24f).toDouble()).toFloat()
                melodyHaloRms += (rms - melodyHaloRms) * rmsAlpha
                val shimmerAlpha = 1f - exp((-dt / 0.085f).toDouble()).toFloat()
                melodyShimmer += (midHigh - melodyShimmer) * shimmerAlpha

                auroraTimeSec += dt * (0.65f + rms * 0.45f) * (0.25f + 0.75f * pEase)
                silkPhase += dt * (1.15f + midHigh * 1.85f + bass * 0.45f) * (0.20f + 0.80f * pEase)

                for (b in bokeh) {
                    b.y -= b.speedY * dt * (0.60f + rms * 0.65f) * (0.25f + 0.75f * pEase)
                    if (b.y < -0.05f) b.y = 1.05f
                }

                kickImpulse = 0f
                shakeXDp = 0f
                shakeYDp = 0f
                rotationDeg = 0f
                chromaPx = 0f
                bassBounce = 0f
                bassBackdropPulse = 0f
            }

            VisualizerStyle.BASS -> {
                auroraTimeSec += dt * (0.75f + rms * 0.40f) * (0.20f + 0.80f * pEase)

                // bassImpact.pow(1.8f) 탄력 바운스 (1.00 -> 1.065)
                val targetBounce = bass.pow(1.8f)
                val bounceAlpha = if (targetBounce >= bassBounce) 1f else 1f - exp((-dt / 0.072f).toDouble()).toFloat()
                bassBounce += (targetBounce - bassBounce) * bounceAlpha

                // 배경 펄스는 눈뽕 방지를 위해 느리고 안정적으로 감쇠
                val targetPulse = bass.pow(1.4f)
                val pulseAlpha = 1f - exp((-dt / (if (targetPulse > bassBackdropPulse) 0.085f else 0.22f)).toDouble()).toFloat()
                bassBackdropPulse += (targetPulse - bassBackdropPulse) * pulseAlpha

                val rmsAlpha = 1f - exp((-dt / 0.25f).toDouble()).toFloat()
                bassRmsSmooth += (rms - bassRmsSmooth) * rmsAlpha

                // 강한 킥(>= 0.75) 순간 짧은 미세 쉐이크(±2~3dp), 미세 회전(±0.8°), 미세 색수차(1~2px)
                // (사각형 쇼크웨이브 링은 사용자 요청에 따라 완전히 제거됨)
                kickCooldownSec = (kickCooldownSec - dt).coerceAtLeast(0f)
                val isHardKick = playing && bass >= HARD_KICK_THRESHOLD && (prevBass < HARD_KICK_THRESHOLD || kickCooldownSec <= 0f)
                if (isHardKick) {
                    val over = ((bass - HARD_KICK_THRESHOLD) / (1f - HARD_KICK_THRESHOLD)).coerceIn(0f, 1f)
                    kickImpulse = (0.72f + 0.28f * over).coerceAtLeast(kickImpulse)
                    kickDir = -kickDir
                    kickAngle += 2.39996f
                    kickCooldownSec = 0.115f
                }

                if (kickImpulse > 0.008f) {
                    kickImpulse *= exp((-dt / 0.032f).toDouble()).toFloat()
                    val osc = sin(kickImpulse * 14f)
                    shakeXDp = 2.5f * kickImpulse * kickDir * cos(kickAngle)
                    shakeYDp = 2.1f * kickImpulse * sin(kickAngle) * (0.6f + 0.4f * osc)
                    rotationDeg = 0.78f * kickImpulse * kickDir
                    chromaPx = 1.75f * kickImpulse
                } else {
                    kickImpulse = 0f
                    shakeXDp = 0f
                    shakeYDp = 0f
                    rotationDeg = 0f
                    chromaPx = 0f
                }

                // 4면 초밀집 연속 스펙트럼(면당 44바) 스무딩 갱신
                updateDenseBassSpectrum(dt, pEase, bass, midHigh)

                // 우주 여행 흰색 빛 파티클(3D 원근 워프) 갱신
                val warpSpeed = (0.20f + bassBounce * 0.92f + rms * 0.28f) * (0.15f + 0.85f * pEase)
                for (star in warpStars) {
                    star.prevZ = star.z
                    star.z -= warpSpeed * dt * (0.75f + 0.50f * star.sizeScale)
                    if (star.z <= 0.055f) {
                        starRecycleCounter++
                        star.z = 0.96f + ((starRecycleCounter * 0.137f) % 0.06f)
                        star.prevZ = star.z
                        star.angle = ((star.angle + 2.3999632f + starRecycleCounter * 0.07f) % (2.0 * PI).toFloat())
                        star.radialSpread = 0.34f + (((starRecycleCounter * 0.618034f) % 1f) * 1.18f)
                    }
                }
            }

            VisualizerStyle.OFF -> {}
        }

        prevBass = bass
        frameTick.longValue++
    }

    /**
     * 40개 FFT 밴드를 부드럽게 업샘플링하여 4면 각각 44개(총 176개)의 초밀집 연속 스펙트럼 바 높이를 계산합니다.
     * - 각 면 중앙에 강한 저음/중저음 피크가 모이고 양 모서리로 갈수록 고음 디테일이 자연스럽게 흐르는 레퍼런스 실루엣.
     */
    private fun updateDenseBassSpectrum(dt: Float, pEase: Float, bass: Float, midHigh: Float) {
        val bands = frame.bands
        val nBands = bands.size
        val riseAlpha = 1f - exp((-dt / 0.016f).toDouble()).toFloat()
        val fallAlpha = 1f - exp((-dt / 0.072f).toDouble()).toFloat()

        // 전체 평균 밴드 에너지를 계산해 라우드한 Phonk/EDM 트랙에서도 봉우리와 골이 역동적으로 살아나도록 로컬 대비 강조
        var bandSum = 0f
        for (k in 0 until nBands) bandSum += bands[k]
        val avgBand = if (nBands > 0) bandSum / nBands else 0f

        fun sampleBandSmooth(pos: Float): Float {
            val clamped = pos.coerceIn(0f, (nBands - 1).toFloat())
            val i1 = clamped.toInt()
            val f = clamped - i1
            val i0 = (i1 - 1).coerceAtLeast(0)
            val i2 = (i1 + 1).coerceAtMost(nBands - 1)
            val i3 = (i1 + 2).coerceAtMost(nBands - 1)
            val v0 = bands[i0]; val v1 = bands[i1]; val v2 = bands[i2]; val v3 = bands[i3]
            val f2 = f * f; val f3 = f2 * f
            val raw = (0.5f * (
                (2f * v1) +
                    (-v0 + v2) * f +
                    (2f * v0 - 5f * v1 + 4f * v2 - v3) * f2 +
                    (-v0 + 3f * v1 - 3f * v2 + v3) * f3
                )).coerceIn(0f, 1f)
            val contrastPeak = ((raw - avgBand * 0.48f) * 1.55f).coerceIn(0f, 1f)
            return (raw * 0.48f + contrastPeak * 0.52f).coerceIn(0f, 1f)
        }

        for (side in 0 until 4) {
            val arr = sideBars[side]
            val bandShift = when (side) {
                0 -> 0.0f // 상단: 베이스 중심 피크
                1 -> 1.5f // 우측: 펀치감 있는 중저음+서브 피크
                2 -> 0.5f // 하단: 상단과 균형 대칭
                else -> 1.5f // 좌측: 우측과 완벽 대칭
            }
            for (i in 0 until BASS_BARS_PER_SIDE) {
                val t = (i + 0.5f) / BASS_BARS_PER_SIDE
                val centerWeight = sin(t * PI).toFloat().coerceIn(0f, 1f)
                // 레퍼런스처럼 중앙이 뾰족·역동적으로 솟고 양 모서리로 갈수록 촘촘히 잦아드는 산맥 엔벨로프
                val mountainEnv = 0.10f + 0.90f * centerWeight.pow(0.88f)
                val bandCoord = ((1f - centerWeight).pow(1.18f) * 30f + bandShift)
                val spec = sampleBandSmooth(bandCoord)
                // 다중 고조파 리플로 중앙 메인 봉우리 양옆의 자연스러운 서브 봉우리 형성
                val harmonicRipple = 0.78f +
                    0.14f * sin(t * 22f + auroraTimeSec * 4.2f + side * 1.2f) +
                    0.08f * cos(t * 38f - auroraTimeSec * 5.6f)
                val punch = 0.52f + bass * 0.88f * centerWeight.pow(1.25f) + midHigh * 0.34f * (1f - centerWeight * 0.5f)
                val target = (spec.pow(1.08f) * punch * mountainEnv * harmonicRipple * pEase).coerceIn(0f, 1f)
                val prev = arr[i]
                val a = if (target >= prev) riseAlpha else fallAlpha
                val next = prev + (target - prev) * a
                arr[i] = if (next < 0.002f) 0f else next
            }
        }

        // 바이닐(원형) 표지용 144바 좌우 대칭 연속 스펙트럼
        val half = BASS_ROUND_BARS / 2
        for (i in 0 until BASS_ROUND_BARS) {
            val sym = if (i < half) i.toFloat() / half else (BASS_ROUND_BARS - 1 - i).toFloat() / half
            val bandCoord = sym.pow(1.15f) * 32f
            val rawSpec = sampleBandSmooth(bandCoord)
            val target = (rawSpec.pow(1.1f) * (0.65f + bass * 0.55f) * pEase).coerceIn(0f, 1f)
            val prev = roundBars[i]
            val a = if (target >= prev) riseAlpha else fallAlpha
            val next = prev + (target - prev) * a
            roundBars[i] = if (next < 0.002f) 0f else next
        }
    }

    companion object {
        const val HARD_KICK_THRESHOLD = 0.75f
        const val BASS_BARS_PER_SIDE = 44
        const val BASS_ROUND_BARS = 144
        const val WARP_STAR_COUNT = 56
    }
}

/**
 * 실시간 오디오 반응형 비주얼라이저 120fps 생명주기 및 박자 자동 싱크 컨트롤러.
 * - 일시정지 시: 백그라운드 FFT 워커는 즉시 정지(CPU 0%)하고, UI 이펙트는 약 0.7초간 부드럽게 페이드아웃한 뒤 자동 종료.
 * - `Off`, 미니 플레이어 축소, 가사/대기열/시트 덮임, 비디오 모드, 백그라운드·화면 꺼짐 시 즉시 중단.
 */
@Composable
internal fun rememberReactiveVisualizer(
    style: VisualizerStyle,
    songId: String,
    isPlaying: Boolean,
    visible: Boolean,
    reduceMotion: Boolean,
): ReactiveVisualizerState? {
    if (style == VisualizerStyle.OFF || reduceMotion) return null

    val pc = LocalContainer.current.player
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    var lifecycleStarted by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            lifecycleStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val renderEligible = visible && lifecycleStarted
    val audioActive = renderEligible && isPlaying
    val state = remember { ReactiveVisualizerState() }

    // 1. 백그라운드 FFT 엔진은 재생 중에만 활성 (일시정지·시트 덮임·백그라운드 시 즉시 0% CPU)
    DisposableEffect(audioActive) {
        if (audioActive) {
            ReactiveAudioEngine.acquire()
            onDispose { ReactiveAudioEngine.release() }
        } else {
            onDispose { }
        }
    }

    // 화면 가림/축소/백그라운드 진입 시에는 즉시 정지(잔상 없음)
    DisposableEffect(renderEligible) {
        if (!renderEligible) state.resetToRest()
        onDispose { }
    }

    // 2. Android 15+(API 35+) 120Hz 패널 프레임레이트 요청 (재생 중 화면 표시 시에만)
    DisposableEffect(audioActive) {
        if (audioActive && Build.VERSION.SDK_INT >= 35) {
            val before = view.requestedFrameRate
            view.requestedFrameRate = 120f
            onDispose { view.requestedFrameRate = before }
        } else {
            onDispose { }
        }
    }

    // 3. 120fps 프레임 루프: 재생 중 자동 박자 싱크 + 일시정지 시 ~0.7초 부드러운 페이드아웃 후 자동 종료
    val jumps by pc.jumps.collectAsState()
    LaunchedEffect(renderEligible, isPlaying, style, songId, jumps) {
        if (!renderEligible) {
            state.resetToRest()
            return@LaunchedEffect
        }
        // 이미 완전히 페이드아웃된 상태에서 일시정지라면 프레임 루프 자체를 돌리지 않음 (0% CPU)
        if (!isPlaying && state.presence <= 0.004f && state.frame.isNearZero()) {
            state.resetToRest()
            return@LaunchedEffect
        }

        val mediaIdHash = songId.hashCode()
        var shownPosMs = pc.position.toDouble()
        var lastNanos = -1L

        while (true) {
            var keepRunning = true
            withFrameNanos { nowNanos ->
                val actualPosMs = pc.position
                val player = pc.player
                val dtSec: Float
                if (lastNanos < 0L) {
                    shownPosMs = actualPosMs.toDouble()
                    dtSec = 1f / 120f
                } else {
                    val dtMs = ((nowNanos - lastNanos) / 1_000_000.0).coerceIn(0.5, 50.0)
                    dtSec = (dtMs / 1000.0).toFloat()
                    if (isPlaying && player?.isPlaying == true) {
                        val speed = player.playbackParameters.speed.coerceIn(0.25f, 4f)
                        shownPosMs += dtMs * speed
                        val err = actualPosMs - shownPosMs
                        shownPosMs = if (abs(err) > 250.0) actualPosMs.toDouble() else shownPosMs + err * 0.06
                    } else {
                        shownPosMs = actualPosMs.toDouble()
                    }
                }
                lastNanos = nowNanos

                if (isPlaying) {
                    val matched = ReactiveAudioEngine.sampleAt(shownPosMs.toLong(), mediaIdHash, state.frame)
                    if (!matched) state.frame.decay(dtSec)
                } else {
                    state.frame.decay(dtSec * 1.15f)
                }
                state.stepPhysics(dtSec, style, playing = isPlaying)

                if (!isPlaying && state.presence <= 0.004f && state.frame.isNearZero()) {
                    state.resetToRest()
                    keepRunning = false
                }
            }
            if (!keepRunning) break
        }
    }

    return state
}

// ---------------------------------------------------------------------------- 배경 블러/가장자리 발광 & 우주 여행 파티클

/**
 * 일반 재생 화면 배경 비주얼라이저 레이어 (Draw Phase 전용, 화면 상단~최하단 및 4면 가장자리 균일 발광).
 * - 멜로디 모드: 눈부심 없는 4면·전체 오로라 유영 + 사비 은은한 블룸 + 18개 깊이감 보케 입자.
 * - 베이스 모드: 딥 스페이스 4면 가장자리 강조색 아우라 + 우주 여행 흰색 빛 파티클(3D 원근 워프).
 */
@Composable
internal fun ReactiveBackdropLayer(
    state: ReactiveVisualizerState,
    style: VisualizerStyle,
    albumColors: AlbumThreeColors,
    accent: Color,
    visibility: () -> Float,
    coverCenterYFraction: Float = 0.36f,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.fillMaxSize()) {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val vis = (visibility().coerceIn(0f, 1f) * state.smoothPresence()).coerceIn(0f, 1f)
        if (vis <= 0.005f) return@Canvas

        when (style) {
            VisualizerStyle.MELODY -> drawMelodyBackdrop(state, albumColors, accent, vis)
            VisualizerStyle.BASS -> drawBassBackdrop(state, accent, coverCenterYFraction, vis)
            VisualizerStyle.OFF -> {}
        }
    }
}

private fun DrawScope.drawMelodyBackdrop(
    state: ReactiveVisualizerState,
    albumColors: AlbumThreeColors,
    accent: Color,
    vis: Float,
) {
    val rms = state.melodyHaloRms
    val bass = state.melodyBreath
    val midHigh = state.melodyShimmer
    val t = state.auroraTimeSec

    val shader = state.melodyShader
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
        drawRect(
            brush = shader.brush(
                width = size.width,
                height = size.height,
                timeSec = t,
                rms = rms,
                bass = bass,
                midHigh = midHigh,
                c0 = albumColors.c0,
                c1 = albumColors.c1,
                c2 = albumColors.c2,
                accent = accent,
                alpha = vis,
            ),
        )
    } else {
        // API 26~32 폴백: 화면 전체(상단~최하단)와 4면 가장자리에 고르게 퍼지는 눈부심 없는 오로라
        val minSide = min(size.width, size.height)
        val spread = 1.06f + rms * 0.16f
        val baseAlpha = (0.22f + rms * 0.10f + bass * 0.03f) * vis

        val cx0 = size.width * (0.42f + sin(t * 0.22f) * 0.26f)
        val cy0 = size.height * (0.22f + cos(t * 0.16f) * 0.12f)
        val r0 = minSide * 0.85f * spread
        drawCircle(
            Brush.radialGradient(listOf(albumColors.c0.copy(alpha = baseAlpha), Color.Transparent), Offset(cx0, cy0), r0),
            radius = r0,
            center = Offset(cx0, cy0),
            blendMode = BlendMode.Screen,
        )

        val cx1 = size.width * (0.58f + cos(t * 0.18f + 1.8f) * 0.28f)
        val cy1 = size.height * (0.52f + sin(t * 0.14f + 1.1f) * 0.15f)
        val r1 = minSide * 0.82f * spread
        drawCircle(
            Brush.radialGradient(listOf(albumColors.c1.copy(alpha = baseAlpha * 0.92f), Color.Transparent), Offset(cx1, cy1), r1),
            radius = r1,
            center = Offset(cx1, cy1),
            blendMode = BlendMode.Screen,
        )

        // 최하단까지 이어지는 3번째 오로라 블롭
        val cx2 = size.width * (0.48f + sin(t * 0.15f + 4.1f) * 0.28f)
        val cy2 = size.height * (0.84f + cos(t * 0.18f + 2.4f) * 0.10f)
        val r2 = minSide * 0.88f * spread
        drawCircle(
            Brush.radialGradient(listOf(albumColors.c2.copy(alpha = baseAlpha * 0.88f), Color.Transparent), Offset(cx2, cy2), r2),
            radius = r2,
            center = Offset(cx2, cy2),
            blendMode = BlendMode.Screen,
        )

        drawSoftEdgeFrameGlow(accent, (0.14f + rms * 0.08f) * vis)
    }

    // 깊이감 있는 18개 몽환 보케 입자 (화면 전체 상단~하단에 은은하게 유영, 눈뽕 방지 저휘도)
    val minSide = min(size.width, size.height)
    for (p in state.bokeh) {
        val twinkle = 0.55f + 0.45f * sin(t * 1.25f + p.phase)
        val alpha = (0.055f + 0.085f * rms + 0.085f * midHigh) * twinkle * p.depth * vis
        if (alpha <= 0.008f) continue
        val px = (p.x + sin(t * 0.30f + p.phase) * p.driftX) * size.width
        val py = p.y * size.height
        val rad = minSide * p.radiusFrac * (0.95f + 0.28f * rms)
        val col = when (p.colorSlot) {
            0 -> accent
            1 -> lerp(accent, Color.White, 0.28f)
            2 -> albumColors.c0
            else -> albumColors.c1
        }
        drawCircle(
            Brush.radialGradient(
                0.0f to col.copy(alpha = alpha * 0.95f),
                0.55f to col.copy(alpha = alpha * 0.35f),
                1.0f to Color.Transparent,
                center = Offset(px, py),
                radius = rad * 2.4f,
            ),
            radius = rad * 2.4f,
            center = Offset(px, py),
            blendMode = BlendMode.Screen,
        )
    }
}

private fun DrawScope.drawBassBackdrop(
    state: ReactiveVisualizerState,
    accent: Color,
    coverCenterYFraction: Float,
    vis: Float,
) {
    val bass = state.bassBackdropPulse
    val midHigh = state.frame.midHighEnergy
    val rms = state.bassRmsSmooth
    val t = state.auroraTimeSec

    // 1. 눈뽕 없는 균일한 딥 스페이스 + 화면 4면 가장자리/전체 강조색 아우라
    val shader = state.bassShader
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
        drawRect(
            brush = shader.brush(
                width = size.width,
                height = size.height,
                timeSec = t,
                bass = bass,
                midHigh = midHigh,
                rms = rms,
                accent = accent,
                alpha = vis,
            ),
        )
    } else {
        // API 26~32 폴백: 화면 전체를 균일하게 감싸는 딥 톤 + 4면 가장자리 강조색 아우라
        drawRect(Color.Black.copy(alpha = 0.32f * vis))
        drawSoftEdgeFrameGlow(accent, (0.18f + rms * 0.06f + bass * 0.10f) * vis)
        val minSide = min(size.width, size.height)
        val nebulaR = minSide * 0.95f
        val nebulaCenter = Offset(size.width * 0.5f, size.height * 0.52f)
        drawCircle(
            Brush.radialGradient(
                0.0f to accent.copy(alpha = (0.10f + bass * 0.10f) * vis),
                1.0f to Color.Transparent,
                center = nebulaCenter,
                radius = nebulaR,
            ),
            radius = nebulaR,
            center = nebulaCenter,
            blendMode = BlendMode.Screen,
        )
    }

    // 2. 우주 여행(3D 원근 워프) 흰색 빛 파티클 — 화면 중앙에서 사방(최하단 포함)으로 유영·질주
    val originX = size.width * 0.5f
    val originY = size.height * coverCenterYFraction
    val maxReach = hypot(size.width, size.height) * 0.72f
    val streakBoost = 1f + state.bassBounce * 1.45f

    for (star in state.warpStars) {
        val z = star.z
        if (z <= 0.05f || z >= 1.0f) continue

        // 원근 투영: 중심에서 바깥으로 갈수록 가속·확대
        val dirX = cos(star.angle)
        val dirY = sin(star.angle)
        val rNow = (star.radialSpread / z) * maxReach * 0.13f
        val zTrail = (star.prevZ + (star.prevZ - z) * streakBoost).coerceAtMost(1.0f)
        val rPrev = (star.radialSpread / zTrail) * maxReach * 0.13f

        val nx = originX + dirX * rNow
        val ny = originY + dirY * rNow
        val px = originX + dirX * rPrev
        val py = originY + dirY * rPrev

        // 화면 완전히 밖이면 건너뜀
        if (px < -40f && nx < -40f) continue
        if (px > size.width + 40f && nx > size.width + 40f) continue
        if (py < -40f && ny < -40f) continue
        if (py > size.height + 40f && ny > size.height + 40f) continue

        // 깊이 기반 부드러운 등장(z: 1.0 -> 0.78) 및 시선 가까이 자연 소멸(z -> 0.06)
        val fadeIn = ((1f - z) / 0.24f).coerceIn(0f, 1f)
        val depthBoost = (1f - z).pow(0.85f)
        val alpha = (fadeIn * star.brightness * (0.42f + 0.36f * depthBoost + 0.14f * state.bassBounce) * vis)
            .coerceIn(0f, 0.78f)
        if (alpha <= 0.015f) continue

        val headRadius = ((0.85f + depthBoost * 1.75f) * star.sizeScale).dp.toPx()
        val streakLenSq = (nx - px) * (nx - px) + (ny - py) * (ny - py)

        // 워프 빛 꼬리 (속도가 빨라질수록 우주 여행처럼 길게 뻗어 나감)
        if (streakLenSq > 1.5f) {
            // 은은한 강조색 미세 잔광
            drawLine(
                color = lerp(Color.White, accent, 0.32f).copy(alpha = alpha * 0.28f),
                start = Offset(px, py),
                end = Offset(nx, ny),
                strokeWidth = headRadius * 2.1f,
                cap = StrokeCap.Round,
                blendMode = BlendMode.Screen,
            )
            // 선명한 흰색 광선 줄기
            drawLine(
                color = Color.White.copy(alpha = alpha * 0.78f),
                start = Offset(px, py),
                end = Offset(nx, ny),
                strokeWidth = headRadius * 1.05f,
                cap = StrokeCap.Round,
                blendMode = BlendMode.Screen,
            )
        }

        // 흰색 별빛 헤드 + 미세 소프트 글로우
        drawCircle(
            color = lerp(Color.White, accent, 0.22f).copy(alpha = alpha * 0.26f),
            radius = headRadius * 2.3f,
            center = Offset(nx, ny),
            blendMode = BlendMode.Screen,
        )
        drawCircle(
            color = Color.White.copy(alpha = (alpha * 0.92f).coerceAtMost(0.82f)),
            radius = headRadius,
            center = Offset(nx, ny),
            blendMode = BlendMode.Screen,
        )
    }
}

/** API 32 이하 폴백용 4면(상/하/좌/우) 균일 가장자리 아우라 글로우. */
private fun DrawScope.drawSoftEdgeFrameGlow(accent: Color, alpha: Float) {
    if (alpha <= 0.005f) return
    val topH = size.height * 0.24f
    val sideW = size.width * 0.26f
    drawRect(
        Brush.verticalGradient(listOf(accent.copy(alpha = alpha), Color.Transparent), 0f, topH),
        blendMode = BlendMode.Screen,
    )
    drawRect(
        Brush.verticalGradient(listOf(Color.Transparent, accent.copy(alpha = alpha * 0.95f)), size.height - topH, size.height),
        blendMode = BlendMode.Screen,
    )
    drawRect(
        Brush.horizontalGradient(listOf(accent.copy(alpha = alpha * 0.85f), Color.Transparent), 0f, sideW),
        blendMode = BlendMode.Screen,
    )
    drawRect(
        Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(alpha = alpha * 0.85f)), size.width - sideW, size.width),
        blendMode = BlendMode.Screen,
    )
}

/**
 * 하단 컨트롤의 텍스트 가독성만 아주 옅게 보조하는 스크림 (하단이 과도하게 어두워지지 않도록 부드럽게 제한).
 */
@Composable
internal fun ReactiveControlLegibilityScrim(
    state: ReactiveVisualizerState?,
    inkLight: Boolean,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
) {
    if (state == null || inkLight) return
    Box(
        modifier
            .fillMaxSize()
            .drawBehind {
                @Suppress("UNUSED_VARIABLE")
                val tick = state.frameTick.longValue
                val vis = (visibility().coerceIn(0f, 1f) * state.smoothPresence()).coerceIn(0f, 1f)
                if (vis <= 0.01f) return@drawBehind
                drawRect(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.58f to Color.Transparent,
                        0.80f to Color.Black.copy(alpha = 0.10f * vis),
                        1.0f to Color.Black.copy(alpha = 0.18f * vis),
                    ),
                )
            },
    )
}

// ---------------------------------------------------------------------------- 표지 변형 (graphicsLayer 전용)

/**
 * 앨범 표지 외곽 컨테이너 `graphicsLayer` 변형 (`renderEffect` 미적용 -> 외곽 스펙트럼 클리핑 없음).
 */
internal fun Modifier.reactiveCoverLayer(
    state: ReactiveVisualizerState?,
    style: VisualizerStyle,
    baseScale: () -> Float,
    baseTranslationX: () -> Float,
    baseAlpha: () -> Float,
    visibility: () -> Float,
): Modifier = this.graphicsLayer {
    val vis = visibility().coerceIn(0f, 1f)
    val idle = baseScale()
    var extraScale = 1f
    var shakeX = 0f
    var shakeY = 0f
    var rotZ = 0f

    if (state != null && vis > 0.005f) {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val pVis = vis * state.smoothPresence()
        if (pVis > 0.005f) {
            when (style) {
                VisualizerStyle.MELODY -> {
                    extraScale = 1f + 0.028f * state.melodyBreath * pVis
                }
                VisualizerStyle.BASS -> {
                    extraScale = 1f + 0.065f * state.bassBounce * pVis
                    if (state.kickImpulse > 0.008f) {
                        shakeX = state.shakeXDp.dp.toPx() * pVis
                        shakeY = state.shakeYDp.dp.toPx() * pVis
                        rotZ = state.rotationDeg * pVis
                    }
                }
                VisualizerStyle.OFF -> {}
            }
        }
    }

    val totalScale = idle * extraScale
    scaleX = totalScale
    scaleY = totalScale
    translationX = baseTranslationX() + shakeX
    translationY = shakeY
    rotationZ = rotZ
    alpha = baseAlpha()
}

/**
 * 앨범 아트 내부 레이어 전용: API 33+ 베이스 모드 강한 킥(>= 0.75) 순간에만 1~2px 미세 색수차 적용.
 */
internal fun Modifier.reactiveCoverChroma(
    state: ReactiveVisualizerState?,
    style: VisualizerStyle,
    visibility: () -> Float,
): Modifier = if (state == null || style != VisualizerStyle.BASS || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
    this
} else {
    this.graphicsLayer {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val pVis = visibility().coerceIn(0f, 1f) * state.smoothPresence()
        val chroma = state.chromaEffect
        renderEffect = if (pVis > 0.01f && chroma != null && state.kickImpulse > 0.008f && state.chromaPx > 0.08f) {
            chroma.renderEffectOrNull(size.width, size.height, state.chromaPx * pVis)
        } else {
            null
        }
    }
}

// ---------------------------------------------------------------------------- 표지 외곽 스펙트럼 (멜로디 Silk Wave / 베이스 레퍼런스 초밀집 스펙트럼)

@Composable
internal fun ReactiveCoverAura(
    state: ReactiveVisualizerState,
    style: VisualizerStyle,
    accent: Color,
    albumTint: Color,
    round: Boolean,
    cornerPx: Float,
    maxOutwardPx: Float,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
) {
    val wavePath = remember { Path() }
    val fillPath = remember { Path() }
    val ptX = remember { FloatArray(SILK_SAMPLES) }
    val ptY = remember { FloatArray(SILK_SAMPLES) }
    val sampleOut = remember { FloatArray(4) }

    Canvas(modifier) {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val vis = (visibility().coerceIn(0f, 1f) * state.smoothPresence()).coerceIn(0f, 1f)
        if (vis <= 0.005f || size.width <= 1f || size.height <= 1f) return@Canvas

        val safeReach = maxOutwardPx.coerceAtLeast(10.dp.toPx())
        when (style) {
            VisualizerStyle.MELODY -> drawMelodyCoverAura(
                state = state,
                accent = accent,
                albumTint = albumTint,
                round = round,
                cornerPx = cornerPx,
                safeReach = safeReach,
                vis = vis,
                silkPath = wavePath,
                ptX = ptX,
                ptY = ptY,
                sampleOut = sampleOut,
            )
            VisualizerStyle.BASS -> drawBassReferenceSpectrum(
                state = state,
                accent = accent,
                round = round,
                cornerPx = cornerPx,
                safeReach = safeReach,
                vis = vis,
                crestPath = wavePath,
                fillPath = fillPath,
            )
            VisualizerStyle.OFF -> {}
        }
    }
}

private const val SILK_SAMPLES = 56

private fun DrawScope.drawMelodyCoverAura(
    state: ReactiveVisualizerState,
    accent: Color,
    albumTint: Color,
    round: Boolean,
    cornerPx: Float,
    safeReach: Float,
    vis: Float,
    silkPath: Path,
    ptX: FloatArray,
    ptY: FloatArray,
    sampleOut: FloatArray,
) {
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val halfMin = min(size.width, size.height) * 0.5f
    val rms = state.melodyHaloRms
    val bass = state.melodyBreath
    val midHigh = state.melodyShimmer
    val phase = state.silkPhase
    val bands = state.frame.bands

    // 1. 눈부심 없는 은은한 컬러 후광(Halo) — 부유감
    val haloRadius = halfMin + safeReach * (1.20f + rms * 0.70f)
    val haloColor = lerp(accent, albumTint, 0.32f)
    val haloAlpha = (0.14f + rms * 0.14f + bass * 0.05f) * vis
    drawCircle(
        Brush.radialGradient(
            0.46f to haloColor.copy(alpha = haloAlpha),
            0.78f to accent.copy(alpha = haloAlpha * 0.42f),
            1.0f to Color.Transparent,
            center = Offset(cx, cy),
            radius = haloRadius,
        ),
        radius = haloRadius,
        center = Offset(cx, cy),
        blendMode = BlendMode.Screen,
    )

    // 2. 3겹 반투명 실크 베지어 파동 (화려하고 유려한 다층 곡선 + 잔물결 반짝임)
    val baseGap = min(safeReach * 0.12f, 3.dp.toPx())
    val maxAmp = (safeReach - baseGap).coerceAtLeast(5.dp.toPx())
    val pearlAccent = lerp(accent, Color.White, 0.30f)

    for (layer in 2 downTo 0) {
        val layerFrac = layer / 2f
        val layerOffset = baseGap + layer * min(safeReach * 0.13f, 3.2.dp.toPx())
        val layerPhase = phase * (1f + layer * 0.24f) + layer * 2.094f
        val layerAmp = maxAmp * (0.28f + bass * 0.48f) * (1f - layerFrac * 0.18f)
        val rippleAmp = maxAmp * (0.07f + midHigh * 0.28f) * (0.80f + layerFrac * 0.22f)

        for (i in 0 until SILK_SAMPLES) {
            val u = i.toFloat() / SILK_SAMPLES
            contourPointAndNormal(u, size.width, size.height, round, cornerPx, sampleOut)
            val px = sampleOut[0]
            val py = sampleOut[1]
            val nx = sampleOut[2]
            val ny = sampleOut[3]

            val sym = if (u <= 0.5f) u * 2f else (1f - u) * 2f
            val bIdx = (sym * (bands.size - 1)).toInt().coerceIn(0, bands.size - 1)
            val bandVal = bands[bIdx]

            val angle = u * (2.0 * PI).toFloat()
            val macroWave = sin(angle * (3f + layer) + layerPhase) * 0.5f + 0.5f
            val microRipple = sin(angle * (10f + layer * 3f) - layerPhase * 1.6f) * rippleAmp
            val bandLift = bandVal * maxAmp * (0.24f + bass * 0.26f)

            val bottomSoft = if (ny > 0.35f) 1f - ((ny - 0.35f) / 0.65f) * 0.28f else 1f
            val outward = ((layerOffset + macroWave * layerAmp + bandLift + microRipple) * bottomSoft)
                .coerceIn(1.5.dp.toPx(), safeReach)

            ptX[i] = px + nx * outward
            ptY[i] = py + ny * outward
        }

        silkPath.rewind()
        silkPath.moveTo(ptX[0], ptY[0])
        for (i in 0 until SILK_SAMPLES) {
            val p0 = (i - 1 + SILK_SAMPLES) % SILK_SAMPLES
            val p1 = i
            val p2 = (i + 1) % SILK_SAMPLES
            val p3 = (i + 2) % SILK_SAMPLES
            val c1x = ptX[p1] + (ptX[p2] - ptX[p0]) / 6f
            val c1y = ptY[p1] + (ptY[p2] - ptY[p0]) / 6f
            val c2x = ptX[p2] - (ptX[p3] - ptX[p1]) / 6f
            val c2y = ptY[p2] - (ptY[p3] - ptY[p1]) / 6f
            silkPath.cubicTo(c1x, c1y, c2x, c2y, ptX[p2], ptY[p2])
        }
        silkPath.close()

        val shimmer = 0.78f + 0.22f * midHigh
        val strokeColor = when (layer) {
            0 -> lerp(accent, pearlAccent, midHigh * 0.45f)
            1 -> lerp(accent, albumTint, 0.24f)
            else -> lerp(accent, albumTint, 0.48f)
        }
        val strokeAlpha = (when (layer) {
            0 -> 0.48f
            1 -> 0.30f
            else -> 0.18f
        } * shimmer * vis).coerceIn(0f, 0.64f)

        val widthPx = (if (layer == 0) 1.9f + midHigh * 0.7f else if (layer == 1) 1.45f else 1.15f).dp.toPx()

        if (layer == 0) {
            drawPath(
                path = silkPath,
                color = accent.copy(alpha = (0.12f + midHigh * 0.12f) * vis),
                style = Stroke(width = widthPx * 3.0f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = BlendMode.Screen,
            )
        }
        drawPath(
            path = silkPath,
            color = strokeColor.copy(alpha = strokeAlpha),
            style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/**
 * 베이스 모드 레퍼런스 스타일 초밀집 연속 역동 스펙트럼:
 * - 앨범 표지 4면 테두리에 빈틈없이 밀착된 면당 44개(총 176개)의 미세 수직/수평 바
 * - 각 면 중앙이 산맥처럼 역동적으로 솟고 코너로 갈수록 매끄럽게 이어지는 실루엣
 * - 채워진 반투명 파동 실루엣 + 촘촘한 콤(Comb) 미세 바 + 은은한 외곽 크레스트 라인 (쇼크웨이브 사각 링 완전 제거)
 */
private fun DrawScope.drawBassReferenceSpectrum(
    state: ReactiveVisualizerState,
    accent: Color,
    round: Boolean,
    cornerPx: Float,
    safeReach: Float,
    vis: Float,
    crestPath: Path,
    fillPath: Path,
) {
    val w = size.width
    val h = size.height
    val deepAccent = lerp(accent, Color.Black, 0.32f)
    val tipAccent = lerp(accent, Color.White, 0.26f)

    // 표지 뒤쪽 은은한 코어 아우라 (눈부심 없는 안정적 입체감)
    val coreR = min(w, h) * 0.56f + safeReach * 0.65f
    drawCircle(
        Brush.radialGradient(
            0.55f to accent.copy(alpha = (0.14f + state.bassBounce * 0.12f) * vis),
            1.0f to Color.Transparent,
            center = Offset(w * 0.5f, h * 0.5f),
            radius = coreR,
        ),
        radius = coreR,
        center = Offset(w * 0.5f, h * 0.5f),
        blendMode = BlendMode.Screen,
    )

    if (round) {
        // 바이닐 원형 표지용 144바 초밀집 연속 방사 스펙트럼
        val cx = w * 0.5f
        val cy = h * 0.5f
        val baseR = min(w, h) * 0.5f - 1.dp.toPx()
        val count = ReactiveVisualizerState.BASS_ROUND_BARS
        val barWidth = ((2.0 * PI * baseR / count).toFloat() * 0.58f).coerceIn(1.1.dp.toPx(), 2.2.dp.toPx())
        val minLen = 2.dp.toPx()

        fillPath.rewind()
        crestPath.rewind()
        for (i in 0 until count) {
            val angle = (i.toFloat() / count) * (2.0 * PI).toFloat() - (PI * 0.5).toFloat()
            val nx = cos(angle)
            val ny = sin(angle)
            val v = state.roundBars[i]
            val bottomSoft = if (ny > 0.45f) 0.80f else 1f
            val len = (minLen + v * (safeReach - minLen)) * bottomSoft
            val tipX = cx + nx * (baseR + len)
            val tipY = cy + ny * (baseR + len)
            if (i == 0) {
                fillPath.moveTo(tipX, tipY)
                crestPath.moveTo(tipX, tipY)
            } else {
                fillPath.lineTo(tipX, tipY)
                crestPath.lineTo(tipX, tipY)
            }
        }
        fillPath.close()
        crestPath.close()

        drawPath(fillPath, color = deepAccent.copy(alpha = 0.28f * vis))
        for (i in 0 until count) {
            val angle = (i.toFloat() / count) * (2.0 * PI).toFloat() - (PI * 0.5).toFloat()
            val nx = cos(angle); val ny = sin(angle)
            val v = state.roundBars[i]
            val bottomSoft = if (ny > 0.45f) 0.80f else 1f
            val len = (minLen + v * (safeReach - minLen)) * bottomSoft
            val sx = cx + nx * baseR
            val sy = cy + ny * baseR
            val ex = cx + nx * (baseR + len)
            val ey = cy + ny * (baseR + len)
            val barCol = if (v > 0.65f) lerp(accent, tipAccent, (v - 0.65f) / 0.35f) else accent
            drawLine(
                color = barCol.copy(alpha = (0.62f + v * 0.30f) * vis),
                start = Offset(sx, sy),
                end = Offset(ex, ey),
                strokeWidth = barWidth,
                cap = StrokeCap.Round,
            )
        }
        drawPath(
            crestPath,
            color = tipAccent.copy(alpha = 0.42f * vis),
            style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round),
        )
        return
    }

    // 사각형/둥근 사각형 표지 4면 초밀집 연속 산맥 스펙트럼 (레퍼런스 사진 스타일!)
    val barsPerSide = ReactiveVisualizerState.BASS_BARS_PER_SIDE
    val inset = min(cornerPx * 0.48f, min(w, h) * 0.055f)
    val spanX = (w - inset * 2f).coerceAtLeast(16f)
    val spanY = (h - inset * 2f).coerceAtLeast(16f)
    val tuck = 1.5.dp.toPx() // 표지 경계 안쪽으로 살짝 밀착 -> 틈새 없음
    val minLen = 2.2.dp.toPx()

    // 각 면별로 [채움 실루엣 -> 초밀집 미세 바 -> 은은한 크레스트 라인] 3중 레이어 렌더링
    for (side in 0 until 4) {
        val arr = state.sideBars[side]
        val isHorizontal = side == 0 || side == 2
        val span = if (isHorizontal) spanX else spanY
        val step = span / barsPerSide
        // 레퍼런스처럼 촘촘하게 붙은 미세 바 비율 (바 60% / 틈새 40%)
        val barStroke = (step * 0.58f).coerceIn(1.2.dp.toPx(), 2.3.dp.toPx())
        // 하단 면만 제목과 여유 있게 조화되도록 피크 높이를 78%로 자연스럽게 조율
        val reach = if (side == 2) safeReach * 0.78f else safeReach

        fillPath.rewind()
        crestPath.rewind()

        // 채움 실루엣 시작점 (표지 테두리 시작)
        when (side) {
            0 -> fillPath.moveTo(inset, tuck)
            1 -> fillPath.moveTo(w - tuck, inset)
            2 -> fillPath.moveTo(inset, h - tuck)
            else -> fillPath.moveTo(tuck, inset)
        }

        for (i in 0 until barsPerSide) {
            val pos = inset + (i + 0.5f) * step
            val v = arr[i]
            val len = minLen + v * (reach - minLen)
            val tx: Float
            val ty: Float
            when (side) {
                0 -> { tx = pos; ty = -len }         // 상단 (위로)
                1 -> { tx = w + len; ty = pos }      // 우측 (오른쪽으로)
                2 -> { tx = pos; ty = h + len }      // 하단 (아래로)
                else -> { tx = -len; ty = pos }      // 좌측 (왼쪽으로)
            }
            fillPath.lineTo(tx, ty)
            if (i == 0) crestPath.moveTo(tx, ty) else crestPath.lineTo(tx, ty)
        }

        // 채움 실루엣 닫기 (표지 테두리 끝)
        when (side) {
            0 -> fillPath.lineTo(w - inset, tuck)
            1 -> fillPath.lineTo(w - tuck, h - inset)
            2 -> fillPath.lineTo(w - inset, h - tuck)
            else -> fillPath.lineTo(tuck, h - inset)
        }
        fillPath.close()

        // 1) 연속적인 볼륨감을 주는 반투명 파동 실루엣 베이스
        drawPath(
            path = fillPath,
            color = deepAccent.copy(alpha = (0.28f + state.bassBounce * 0.14f) * vis),
        )

        // 2) 외곽 미세 글로우 (눈부심 없는 은은한 네온 테두리)
        drawPath(
            path = crestPath,
            color = accent.copy(alpha = (0.18f + state.bassBounce * 0.14f) * vis),
            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )

        // 3) 레퍼런스 스타일 초밀집 미세 콤(Comb) 바 44개
        for (i in 0 until barsPerSide) {
            val pos = inset + (i + 0.5f) * step
            val v = arr[i]
            val len = minLen + v * (reach - minLen)
            val sx: Float; val sy: Float; val ex: Float; val ey: Float
            when (side) {
                0 -> { sx = pos; sy = tuck; ex = pos; ey = -len }
                1 -> { sx = w - tuck; sy = pos; ex = w + len; ey = pos }
                2 -> { sx = pos; sy = h - tuck; ex = pos; ey = h + len }
                else -> { sx = tuck; sy = pos; ex = -len; ey = pos }
            }
            val barCol = if (v > 0.62f) lerp(accent, tipAccent, (v - 0.62f) / 0.38f) else accent
            drawLine(
                color = barCol.copy(alpha = (0.58f + v * 0.34f) * vis),
                start = Offset(sx, sy),
                end = Offset(ex, ey),
                strokeWidth = barStroke,
                cap = StrokeCap.Round,
            )
        }

        // 4) 파동 봉우리를 매끄럽게 잇는 얇은 크레스트 라인
        drawPath(
            path = crestPath,
            color = tipAccent.copy(alpha = (0.34f + state.bassBounce * 0.22f) * vis),
            style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

// ---------------------------------------------------------------------------- 원형 / 둥근 사각형 정밀 외곽선 샘플러 (멜로디 Silk Wave용)

private fun contourPointAndNormal(
    u: Float,
    w: Float,
    h: Float,
    round: Boolean,
    cornerPx: Float,
    out: FloatArray,
) {
    val cx = w * 0.5f
    val cy = h * 0.5f
    if (round) {
        val r = min(w, h) * 0.5f
        val theta = u * (2.0 * PI).toFloat() - (PI * 0.5).toFloat()
        val nx = cos(theta)
        val ny = sin(theta)
        out[0] = cx + nx * r
        out[1] = cy + ny * r
        out[2] = nx
        out[3] = ny
        return
    }

    val r = cornerPx.coerceIn(0f, min(w, h) * 0.49f)
    val straightW = (w - 2f * r).coerceAtLeast(0f)
    val straightH = (h - 2f * r).coerceAtLeast(0f)
    val arcLen = (0.5 * PI * r).toFloat()
    val halfTop = straightW * 0.5f
    val perimeter = 2f * (straightW + straightH) + 4f * arcLen
    if (perimeter <= 0.001f) {
        out[0] = cx; out[1] = cy; out[2] = 0f; out[3] = -1f
        return
    }

    var d = ((u % 1f) + 1f) % 1f * perimeter

    if (d <= halfTop) {
        out[0] = cx + d; out[1] = 0f; out[2] = 0f; out[3] = -1f
        return
    }
    d -= halfTop

    if (d <= arcLen && r > 0f) {
        val a = -0.5f * PI.toFloat() + (d / arcLen) * (0.5f * PI.toFloat())
        val nx = cos(a); val ny = sin(a)
        out[0] = (w - r) + nx * r; out[1] = r + ny * r; out[2] = nx; out[3] = ny
        return
    }
    d -= arcLen

    if (d <= straightH) {
        out[0] = w; out[1] = r + d; out[2] = 1f; out[3] = 0f
        return
    }
    d -= straightH

    if (d <= arcLen && r > 0f) {
        val a = (d / arcLen) * (0.5f * PI.toFloat())
        val nx = cos(a); val ny = sin(a)
        out[0] = (w - r) + nx * r; out[1] = (h - r) + ny * r; out[2] = nx; out[3] = ny
        return
    }
    d -= arcLen

    if (d <= straightW) {
        out[0] = (w - r) - d; out[1] = h; out[2] = 0f; out[3] = 1f
        return
    }
    d -= straightW

    if (d <= arcLen && r > 0f) {
        val a = 0.5f * PI.toFloat() + (d / arcLen) * (0.5f * PI.toFloat())
        val nx = cos(a); val ny = sin(a)
        out[0] = r + nx * r; out[1] = (h - r) + ny * r; out[2] = nx; out[3] = ny
        return
    }
    d -= arcLen

    if (d <= straightH) {
        out[0] = 0f; out[1] = (h - r) - d; out[2] = -1f; out[3] = 0f
        return
    }
    d -= straightH

    if (d <= arcLen && r > 0f) {
        val a = PI.toFloat() + (d / arcLen) * (0.5f * PI.toFloat())
        val nx = cos(a); val ny = sin(a)
        out[0] = r + nx * r; out[1] = r + ny * r; out[2] = nx; out[3] = ny
        return
    }
    d -= arcLen

    out[0] = (r + d).coerceAtMost(cx)
    out[1] = 0f
    out[2] = 0f
    out[3] = -1f
}
