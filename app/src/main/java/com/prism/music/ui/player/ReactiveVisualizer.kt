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

private fun tuneAuroraColor(rgb: Int, minLight: Float = 0.34f, maxLight: Float = 0.58f): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(rgb, hsl)
    hsl[1] = (hsl[1] * 1.24f).coerceIn(0.42f, 0.94f)
    hsl[2] = hsl[2].coerceIn(minLight, maxLight)
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun shiftHue(color: Color, degrees: Float, lightDelta: Float = 0f): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[0] = (hsl[0] + degrees + 360f) % 360f
    hsl[1] = hsl[1].coerceIn(0.45f, 0.92f)
    hsl[2] = (hsl[2] + lightDelta).coerceIn(0.32f, 0.60f)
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
            c0 = tuneAuroraColor(fallbackAccent.toArgb(), 0.36f, 0.56f),
            c1 = shiftHue(fallbackAccent, 42f, -0.04f),
            c2 = shiftHue(fallbackAccent, -46f, -0.06f),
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
                        sqrt(sw.population.toFloat()) * (0.30f + hsl[1]) * lightWeight
                    }
                val first = swatches.firstOrNull()?.rgb ?: return@runCatching null
                val h0 = FloatArray(3).also { ColorUtils.colorToHSL(first, it) }[0]
                val second = swatches.drop(1).firstOrNull { sw ->
                    val h = FloatArray(3).also { ColorUtils.colorToHSL(sw.rgb, it) }
                    h[1] >= 0.16f && hueDelta(h[0], h0) >= 28f
                }?.rgb
                val h1 = second?.let { FloatArray(3).also { a -> ColorUtils.colorToHSL(it, a) }[0] } ?: ((h0 + 48f) % 360f)
                val third = swatches.drop(1).firstOrNull { sw ->
                    if (sw.rgb == second) return@firstOrNull false
                    val h = FloatArray(3).also { ColorUtils.colorToHSL(sw.rgb, it) }
                    h[1] >= 0.14f && hueDelta(h[0], h0) >= 24f && hueDelta(h[0], h1) >= 24f
                }?.rgb
                val c0 = tuneAuroraColor(first, 0.36f, 0.58f)
                val c1 = second?.let { tuneAuroraColor(it, 0.34f, 0.56f) } ?: shiftHue(c0, 40f, -0.03f)
                val c2 = third?.let { tuneAuroraColor(it, 0.32f, 0.54f) } ?: shiftHue(c0, -44f, -0.05f)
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
    val isSpark: Boolean,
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

/** 공간(스테레오 분리) 모드 좌·중앙·우 방향성 발광 입자 슬롯 (사전 할당, GC 0). */
internal class SpatialSpark(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    var life: Float,
    var maxLife: Float,
    var sizeDp: Float,
    val zone: Int, // -1: Left, 0: Center, +1: Right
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

    /** 베이스 모드 우주 여행 빛 파티클 속도 배율 (매우 느림 0.35x ~ 초고속 2.25x). */
    @Volatile var bassStarSpeedMultiplier: Float = 1.0f

    /** 베이스 모드 스펙트럼 기준선 오프셋 (-16dp 표지 안쪽 매립 ~ +16dp 바깥쪽 돌출). */
    @Volatile var bassSpectrumOffsetDp: Float = 0f

    /** 멜로디 모드 스타일 전환 (false: 와이드 오로라 / true: 간결한 클래식). */
    @Volatile var melodyClassicBuild42: Boolean = false

    /** 오토 씬 크로스페이드 진행도 (0f: 멜로디 ↔ 1f: 베이스). */
    var sceneBlend: Float = 0f

    /** 오토 씬 사비/클라이맥스 융합도 (0f: 단독 씬 ↔ 1f: 멜로디+베이스 동시 융합 폭발). */
    var climaxFusion: Float = 0f

    /** 오토 씬 전환 순간 퍼지는 프리즘 광채 링 강도 (1f -> 0f, ~0.75초). */
    var transitionShimmer: Float = 0f

    // 오토 씬 실시간 오디오 분류기 상태 (GC 0)
    private var autoKickDensity: Float = 0f
    private var autoBassAvg: Float = 0f
    private var autoMidHighAvg: Float = 0f
    private var autoRmsAvg: Float = 0f
    private var autoTargetBass: Boolean = false
    private var autoTargetClimax: Boolean = false
    private var autoDwellSec: Float = 0f
    private var autoClimaxDwellSec: Float = 0f

    // 보컬 성량 연동 가사 타이포용 부드러운 에너지 (0f..1f)
    var vocalEnergySmooth: Float = 0f

    // 공통 시간·페이즈
    var auroraTimeSec: Float = 0f
    var silkPhase: Float = 0f

    // 멜로디 모드 (현재): 14개 몽환 보케 + 14개 반짝이는 별빛 모트 = 28개 입자
    var melodyBreath: Float = 0f
    var melodyHaloRms: Float = 0f
    var melodyShimmer: Float = 0f
    val bokeh: Array<BokehParticle> = Array(28) { i ->
        val isSpark = i >= 14
        val seed = (i * 0.6180339887f + 0.11f) % 1f
        val seed2 = (i * 0.3819660113f + 0.05f) % 1f
        val depth = if (isSpark) 0.65f + (i % 4) * 0.12f else 0.45f + (i % 5) * 0.15f
        BokehParticle(
            x = 0.04f + seed * 0.92f,
            y = 0.03f + seed2 * 0.94f,
            radiusFrac = if (isSpark) (0.0038f + (i % 3) * 0.0018f) else (0.011f + (i % 5) * 0.0065f) * depth,
            speedY = if (isSpark) (0.022f + (i % 4) * 0.009f) else (0.011f + (i % 4) * 0.006f) * depth,
            driftX = if (isSpark) (0.022f + (i % 4) * 0.006f) else (0.016f + (i % 5) * 0.005f),
            phase = i * 1.37f,
            colorSlot = i % 4,
            depth = depth,
            isSpark = isSpark,
        )
    }

    // 멜로디 모드 (빌드 42 클래식): 간결하고 은은한 18개 몽환 보케 입자
    val classicBokeh: Array<BokehParticle> = Array(18) { i ->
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
            isSpark = false,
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

    /** 통짜 연속 웨이브 스펙트럼용 4면 36포인트(주 파동 + 잔상 에코 파동) 버퍼 (GC 0). */
    val sideWave: Array<FloatArray> = Array(4) { FloatArray(BASS_WAVE_POINTS) }
    val sideEcho: Array<FloatArray> = Array(4) { FloatArray(BASS_WAVE_POINTS) }
    val roundWave: FloatArray = FloatArray(BASS_ROUND_POINTS)

    /** 베이스 모드 우주 여행 흰색 빛 파티클 풀 (68개, 사전 할당). */
    val warpStars: Array<WarpStar> = Array(WARP_STAR_COUNT) { i ->
        val a = (i * 2.3999632f) % (2.0 * PI).toFloat()
        val spread = 0.34f + ((i * 0.75487766f) % 1f) * 1.22f
        val z0 = 0.08f + ((i.toFloat() / WARP_STAR_COUNT) * 0.90f)
        WarpStar(
            angle = a,
            radialSpread = spread,
            z = z0,
            prevZ = z0,
            sizeScale = 0.55f + (i % 5) * 0.22f,
            brightness = 0.52f + (i % 4) * 0.14f,
        )
    }
    private var starRecycleCounter: Int = 0

    // 공간(스테레오 분리) 모드 물리 상태 (GC 0)
    var spatialLeft: Float = 0f
    var spatialCenter: Float = 0f
    var spatialRight: Float = 0f
    var spatialPanSmooth: Float = 0f
    val spatialLeftBands = FloatArray(ReactiveAudioEngine.SPATIAL_BAND_COUNT)
    val spatialCenterBands = FloatArray(ReactiveAudioEngine.SPATIAL_BAND_COUNT)
    val spatialRightBands = FloatArray(ReactiveAudioEngine.SPATIAL_BAND_COUNT)
    val spatialSideWave: Array<FloatArray> = Array(4) { FloatArray(BASS_WAVE_POINTS) }
    val spatialRoundWave: FloatArray = FloatArray(BASS_ROUND_POINTS)
    val spatialSparks: Array<SpatialSpark> = Array(36) { i ->
        val zone = (i % 3) - 1
        val frac = (i / 3) / 12f
        SpatialSpark(
            x = when (zone) {
                -1 -> 0.04f + frac * 0.24f
                +1 -> 0.96f - frac * 0.24f
                else -> 0.36f + frac * 0.28f
            },
            y = 0.18f + ((i * 0.381966f) % 0.62f),
            vx = 0f,
            vy = 0f,
            life = 0.1f + frac * 0.8f,
            maxLife = 1.2f + (i % 4) * 0.35f,
            sizeDp = 1.4f + (i % 4) * 0.55f,
            zone = zone,
        )
    }
    private var spatialSpawnCounter: Int = 0

    private var prevBass: Float = 0f
    private var kickDir: Float = 1f
    private var kickAngle: Float = 0f
    private var kickCooldownSec: Float = 0f

    // API 33+ AGSL 셰이더 캐시
    val melodyShader: MelodyAuroraShader? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) MelodyAuroraShader() else null
    val melodyClassicShader: MelodyAuroraClassicShader? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) MelodyAuroraClassicShader() else null
    val bassShader: BassPulseBackdropShader? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) BassPulseBackdropShader() else null
    val chromaEffect: BassChromaEffect? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) BassChromaEffect() else null

    /** Smoothstep easing 적용된 최종 가시 계수 (0f..1f). */
    fun smoothPresence(): Float {
        val p = presence.coerceIn(0f, 1f)
        return p * p * (3f - 2f * p)
    }

    /** 오토 씬 크로스페이드용 Smoothstep 곡선 (0f: 멜로디 ↔ 1f: 베이스). */
    fun smoothSceneBlend(): Float {
        val b = sceneBlend.coerceIn(0f, 1f)
        return b * b * (3f - 2f * b)
    }

    /** 오토 씬 클라이맥스 융합 Smoothstep 곡선 (0f: 단독 ↔ 1f: 멜로디+베이스 동시 융합). */
    fun smoothClimaxFusion(): Float {
        val f = climaxFusion.coerceIn(0f, 1f)
        return f * f * (3f - 2f * f)
    }

    fun resetToRest() {
        frame.clear()
        presence = 0f
        sceneBlend = 0f
        climaxFusion = 0f
        transitionShimmer = 0f
        autoKickDensity = 0f
        autoBassAvg = 0f
        autoMidHighAvg = 0f
        autoRmsAvg = 0f
        autoTargetBass = false
        autoTargetClimax = false
        autoDwellSec = 0f
        autoClimaxDwellSec = 0f
        vocalEnergySmooth = 0f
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
        for (arr in sideWave) arr.fill(0f)
        for (arr in sideEcho) arr.fill(0f)
        roundWave.fill(0f)
        for (s in warpStars) s.prevZ = s.z
        spatialLeft = 0f
        spatialCenter = 0f
        spatialRight = 0f
        spatialPanSmooth = 0f
        spatialLeftBands.fill(0f)
        spatialCenterBands.fill(0f)
        spatialRightBands.fill(0f)
        for (arr in spatialSideWave) arr.fill(0f)
        spatialRoundWave.fill(0f)
        frameTick.longValue++
    }

    fun stepPhysics(dtSec: Float, style: VisualizerStyle, playing: Boolean) {
        val dt = dtSec.coerceIn(0.001f, 0.05f)

        presence = if (playing) {
            (presence + dt / 0.30f).coerceAtMost(1f)
        } else {
            (presence - dt / 0.70f).coerceAtLeast(0f)
        }
        val pEase = smoothPresence()

        val bass = frame.bassImpact * pEase
        val midHigh = frame.midHighEnergy * pEase
        val rms = frame.rmsEnergy * pEase

        // 보컬 성량 연동 에너지 (가사 스트립 공유용)
        val vocalTarget = (midHigh * 0.72f + rms * 0.28f).coerceIn(0f, 1f)
        val vocalAlpha = 1f - exp((-dt / 0.110f).toDouble()).toFloat()
        vocalEnergySmooth += (vocalTarget - vocalEnergySmooth) * vocalAlpha

        when (style) {
            VisualizerStyle.MELODY -> {
                sceneBlend = 0f
                climaxFusion = 0f
                transitionShimmer = 0f
                stepMelodyPhysics(dt, pEase, bass, midHigh, rms)
                clearBassMotion()
            }

            VisualizerStyle.BASS -> {
                sceneBlend = 1f
                climaxFusion = 0f
                transitionShimmer = 0f
                auroraTimeSec += dt * (0.85f + rms * 0.45f) * (0.20f + 0.80f * pEase)
                stepBassPhysics(dt, pEase, bass, midHigh, rms, playing)
            }

            VisualizerStyle.AUTO -> {
                // 최근 ~2초 구간 오디오 특성(킥 밀도, 저음, 보컬/고음, 전체 성량)으로 3상태(멜로디 / 베이스 / 클라이맥스 융합) 자동 분류
                val slowAlpha = 1f - exp((-dt / 1.75f).toDouble()).toFloat()
                autoBassAvg += (bass - autoBassAvg) * slowAlpha
                autoMidHighAvg += (midHigh - autoMidHighAvg) * slowAlpha
                autoRmsAvg += (rms - autoRmsAvg) * slowAlpha

                val kickHit = playing && bass >= 0.48f && (prevBass < 0.46f || bass - prevBass >= 0.15f)
                val kickDecay = exp((-dt / 2.20f).toDouble()).toFloat()
                autoKickDensity = (autoKickDensity * kickDecay + if (kickHit) 0.38f else 0f).coerceIn(0f, 1.30f)

                val bassDominance = (autoBassAvg / (autoMidHighAvg * 0.62f + 0.18f)).coerceIn(0f, 1.5f)
                val bassScore = (autoKickDensity * 0.46f + autoBassAvg * 0.32f + bassDominance * 0.20f + autoRmsAvg * 0.14f)
                    .coerceIn(0f, 1.3f)

                if (playing) {
                    autoDwellSec += dt
                    autoClimaxDwellSec += dt
                }

                // 1) 단독 멜로디 ↔ 단독 베이스 전환 (히스테리시스 + 최소 체류 시간)
                val enterBass = !autoTargetBass && autoDwellSec >= 2.4f && (bassScore >= 0.54f || (bass >= 0.78f && autoRmsAvg >= 0.40f))
                val returnMelody = autoTargetBass && autoDwellSec >= 2.8f && bassScore <= 0.34f
                if (enterBass) {
                    autoTargetBass = true
                    autoDwellSec = 0f
                    transitionShimmer = 1f
                } else if (returnMelody) {
                    autoTargetBass = false
                    autoDwellSec = 0f
                    transitionShimmer = 1f
                }

                // 2) 멜로디(보컬·선율) + 저음(킥·베이스)이 함께 터지는 사비/클라이맥스 융합 판정!
                val bothHigh = autoMidHighAvg >= 0.40f && autoRmsAvg >= 0.44f && (autoKickDensity >= 0.30f || autoBassAvg >= 0.30f)
                val explosiveDrop = playing && midHigh >= 0.52f && bass >= 0.62f && rms >= 0.48f
                val exitClimax = autoMidHighAvg <= 0.29f || autoRmsAvg <= 0.33f || (autoKickDensity <= 0.18f && autoBassAvg <= 0.20f)
                if (!autoTargetClimax && (explosiveDrop || (bothHigh && autoClimaxDwellSec >= 1.5f))) {
                    autoTargetClimax = true
                    autoClimaxDwellSec = 0f
                    transitionShimmer = 1f
                } else if (autoTargetClimax && autoClimaxDwellSec >= 2.1f && exitClimax) {
                    autoTargetClimax = false
                    autoClimaxDwellSec = 0f
                }

                val targetBlend = if (autoTargetBass) 1f else 0f
                sceneBlend = if (targetBlend > sceneBlend) {
                    (sceneBlend + dt / 1.25f).coerceAtMost(1f)
                } else {
                    (sceneBlend - dt / 1.25f).coerceAtLeast(0f)
                }

                val targetFusion = if (autoTargetClimax && playing) 1f else 0f
                climaxFusion = if (targetFusion > climaxFusion) {
                    (climaxFusion + dt / 0.85f).coerceAtMost(1f)
                } else {
                    (climaxFusion - dt / 1.35f).coerceAtLeast(0f)
                }

                transitionShimmer = (transitionShimmer - dt / 0.78f).coerceAtLeast(0f)

                val needMelody = sceneBlend < 0.995f || climaxFusion > 0.005f
                val needBass = sceneBlend > 0.005f || climaxFusion > 0.005f

                if (needMelody) {
                    stepMelodyPhysics(dt, pEase, bass, midHigh, rms)
                } else {
                    auroraTimeSec += dt * (0.85f + rms * 0.45f) * (0.20f + 0.80f * pEase)
                }
                if (needBass) {
                    stepBassPhysics(dt, pEase, bass, midHigh, rms, playing)
                } else {
                    clearBassMotion()
                }
            }

            VisualizerStyle.SPATIAL -> {
                sceneBlend = 0f
                climaxFusion = 0f
                transitionShimmer = 0f
                stepSpatialPhysics(dt, pEase, rms)
                clearBassMotion()
            }

            VisualizerStyle.OFF -> {}
        }

        prevBass = bass
        frameTick.longValue++
    }

    private fun clearBassMotion() {
        kickImpulse = 0f
        shakeXDp = 0f
        shakeYDp = 0f
        rotationDeg = 0f
        chromaPx = 0f
        bassBounce = 0f
        bassBackdropPulse = 0f
    }

    private fun stepMelodyPhysics(dt: Float, pEase: Float, bass: Float, midHigh: Float, rms: Float) {
        val breathAlpha = 1f - exp((-dt / 0.060f).toDouble()).toFloat()
        melodyBreath += (bass - melodyBreath) * breathAlpha
        val rmsAlpha = 1f - exp((-dt / 0.20f).toDouble()).toFloat()
        melodyHaloRms += (rms - melodyHaloRms) * rmsAlpha
        val shimmerAlpha = 1f - exp((-dt / 0.070f).toDouble()).toFloat()
        melodyShimmer += (midHigh - melodyShimmer) * shimmerAlpha

        if (melodyClassicBuild42) {
            auroraTimeSec += dt * (0.72f + rms * 0.42f) * (0.25f + 0.75f * pEase)
            silkPhase += dt * (1.05f + midHigh * 1.90f + bass * 0.50f) * (0.20f + 0.80f * pEase)
            for (b in classicBokeh) {
                b.y -= b.speedY * dt * (0.58f + rms * 0.65f) * (0.25f + 0.75f * pEase)
                if (b.y < -0.06f) b.y = 1.06f
            }
        } else {
            auroraTimeSec += dt * (0.85f + rms * 0.55f) * (0.25f + 0.75f * pEase)
            silkPhase += dt * (1.35f + midHigh * 2.20f + bass * 0.65f) * (0.20f + 0.80f * pEase)
            for (b in bokeh) {
                b.y -= b.speedY * dt * (0.65f + rms * 0.80f + (if (b.isSpark) midHigh * 0.45f else 0f)) * (0.25f + 0.75f * pEase)
                if (b.y < -0.06f) b.y = 1.06f
            }
        }
    }

    private fun stepBassPhysics(dt: Float, pEase: Float, bass: Float, midHigh: Float, rms: Float, playing: Boolean) {
        val targetBounce = bass.pow(1.8f)
        val bounceAlpha = if (targetBounce >= bassBounce) 1f else 1f - exp((-dt / 0.070f).toDouble()).toFloat()
        bassBounce += (targetBounce - bassBounce) * bounceAlpha

        val targetPulse = bass.pow(1.35f)
        val pulseAlpha = 1f - exp((-dt / (if (targetPulse > bassBackdropPulse) 0.070f else 0.20f)).toDouble()).toFloat()
        bassBackdropPulse += (targetPulse - bassBackdropPulse) * pulseAlpha

        val rmsAlpha = 1f - exp((-dt / 0.22f).toDouble()).toFloat()
        bassRmsSmooth += (rms - bassRmsSmooth) * rmsAlpha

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

        // 통짜 연속 스펙트럼 갱신
        updateSolidBassWave(dt, pEase, bass, midHigh)

        // 우주 여행 흰색 빛 파티클(3D 원근 워프) — 사용자 선택 속도 배율 적용
        val speedMul = bassStarSpeedMultiplier.coerceIn(0.25f, 3.0f)
        val warpSpeed = (0.20f + bassBounce * 0.96f + rms * 0.28f) * speedMul * (0.15f + 0.85f * pEase)
        for (star in warpStars) {
            star.prevZ = star.z
            star.z -= warpSpeed * dt * (0.72f + 0.56f * star.sizeScale)
            if (star.z <= 0.055f) {
                starRecycleCounter++
                star.z = 0.96f + ((starRecycleCounter * 0.137f) % 0.06f)
                star.prevZ = star.z
                star.angle = ((star.angle + 2.3999632f + starRecycleCounter * 0.07f) % (2.0 * PI).toFloat())
                star.radialSpread = 0.32f + (((starRecycleCounter * 0.618034f) % 1f) * 1.24f)
            }
        }
    }

    private fun stepSpatialPhysics(dt: Float, pEase: Float, rms: Float) {
        val tLeft = (frame.leftEnergy * 1.35f).coerceIn(0f, 1f) * pEase
        val tCenter = (frame.centerEnergy * 1.18f).coerceIn(0f, 1f) * pEase
        val tRight = (frame.rightEnergy * 1.35f).coerceIn(0f, 1f) * pEase
        val tPan = frame.stereoPan.coerceIn(-1f, 1f) * pEase

        val eAttack = 1f - exp((-dt / 0.025f).toDouble()).toFloat()
        val eRelease = 1f - exp((-dt / 0.115f).toDouble()).toFloat()
        spatialLeft += (tLeft - spatialLeft) * if (tLeft > spatialLeft) eAttack else eRelease
        spatialCenter += (tCenter - spatialCenter) * if (tCenter > spatialCenter) eAttack else eRelease
        spatialRight += (tRight - spatialRight) * if (tRight > spatialRight) eAttack else eRelease

        val panAlpha = 1f - exp((-dt / 0.075f).toDouble()).toFloat()
        spatialPanSmooth += (tPan - spatialPanSmooth) * panAlpha

        auroraTimeSec += dt * (0.65f + rms * 0.50f) * (0.25f + 0.75f * pEase)

        val bRise = 1f - exp((-dt / 0.018f).toDouble()).toFloat()
        val bFall = 1f - exp((-dt / 0.095f).toDouble()).toFloat()
        for (i in spatialLeftBands.indices) {
            val tl = frame.leftBands[i] * pEase
            val tc = frame.centerBands[i] * pEase
            val tr = frame.rightBands[i] * pEase
            spatialLeftBands[i] += (tl - spatialLeftBands[i]) * if (tl > spatialLeftBands[i]) bRise else bFall
            spatialCenterBands[i] += (tc - spatialCenterBands[i]) * if (tc > spatialCenterBands[i]) bRise else bFall
            spatialRightBands[i] += (tr - spatialRightBands[i]) * if (tr > spatialRightBands[i]) bRise else bFall
        }

        // 커버 4면(0:Top=Center, 1:Right=Right, 2:Bottom=Center, 3:Left=Left) 파형 갱신
        val spLast = (spatialLeftBands.size - 1).coerceAtLeast(1)
        val nPts = BASS_WAVE_POINTS
        for (i in 0 until nPts) {
            val t = i.toFloat() / (nPts - 1)
            val env = sin(t * PI).toFloat().pow(0.75f)
            val bPos = (1f - kotlin.math.abs(t * 2f - 1f)) * spLast
            val idx0 = bPos.toInt().coerceIn(0, spLast)
            val idx1 = (idx0 + 1).coerceAtMost(spLast)
            val frac = bPos - idx0

            val cVal = (spatialCenterBands[idx0] + (spatialCenterBands[idx1] - spatialCenterBands[idx0]) * frac)
            val lVal = (spatialLeftBands[idx0] + (spatialLeftBands[idx1] - spatialLeftBands[idx0]) * frac)
            val rVal = (spatialRightBands[idx0] + (spatialRightBands[idx1] - spatialRightBands[idx0]) * frac)

            spatialSideWave[0][i] = (env * cVal.pow(0.86f) * 1.12f).coerceIn(0f, 1.15f)
            spatialSideWave[1][i] = (env * rVal.pow(0.82f) * 1.24f).coerceIn(0f, 1.25f)
            spatialSideWave[2][i] = (env * cVal.pow(0.86f) * 0.96f).coerceIn(0f, 1.05f)
            spatialSideWave[3][i] = (env * lVal.pow(0.82f) * 1.24f).coerceIn(0f, 1.25f)
        }

        // 원형 커버 96포인트(u=0 상단부터 시계방향): 우측=Right, 좌측=Left, 상/하=Center
        val nRound = BASS_ROUND_POINTS
        for (i in 0 until nRound) {
            val u = i.toFloat() / nRound
            val angle = u * (2.0 * PI).toFloat() - (PI * 0.5).toFloat()
            val nx = cos(angle)
            val ny = sin(angle)
            val rightW = nx.coerceAtLeast(0f)
            val leftW = (-nx).coerceAtLeast(0f)
            val centerW = (1f - kotlin.math.abs(nx)).coerceIn(0f, 1f)
            val bPos = ((ny + 1f) * 0.5f * spLast).coerceIn(0f, spLast.toFloat())
            val idx0 = bPos.toInt().coerceIn(0, spLast)
            val idx1 = (idx0 + 1).coerceAtMost(spLast)
            val frac = bPos - idx0
            val lB = spatialLeftBands[idx0] + (spatialLeftBands[idx1] - spatialLeftBands[idx0]) * frac
            val cB = spatialCenterBands[idx0] + (spatialCenterBands[idx1] - spatialCenterBands[idx0]) * frac
            val rB = spatialRightBands[idx0] + (spatialRightBands[idx1] - spatialRightBands[idx0]) * frac
            spatialRoundWave[i] = ((leftW * lB + rightW * rB + centerW * cB) * 1.18f).coerceIn(0f, 1.25f)
        }

        // 좌·중앙·우 방향성 입자 물리
        for (sp in spatialSparks) {
            val zoneEnergy = when (sp.zone) {
                -1 -> spatialLeft
                +1 -> spatialRight
                else -> spatialCenter
            }
            val speedScale = (0.35f + zoneEnergy * 1.65f) * (0.20f + 0.80f * pEase)
            sp.x += sp.vx * dt * speedScale
            sp.y += sp.vy * dt * speedScale
            sp.life -= dt * (0.45f + zoneEnergy * 0.70f)
            if (sp.life <= 0f || sp.x < -0.05f || sp.x > 1.05f || sp.y < -0.05f || sp.y > 1.05f) {
                spatialSpawnCounter++
                val r1 = (spatialSpawnCounter * 0.618034f) % 1f
                val r2 = (spatialSpawnCounter * 0.381966f + 0.17f) % 1f
                when (sp.zone) {
                    -1 -> {
                        sp.x = 0.01f + r1 * 0.04f
                        sp.y = 0.14f + r2 * 0.68f
                        sp.vx = 0.14f + r1 * 0.12f
                        sp.vy = (r2 - 0.5f) * 0.06f
                    }
                    +1 -> {
                        sp.x = 0.99f - r1 * 0.04f
                        sp.y = 0.14f + r2 * 0.68f
                        sp.vx = -(0.14f + r1 * 0.12f)
                        sp.vy = (r2 - 0.5f) * 0.06f
                    }
                    else -> {
                        sp.x = 0.36f + r1 * 0.28f
                        sp.y = 0.28f + r2 * 0.22f
                        sp.vx = (r1 - 0.5f) * 0.05f
                        sp.vy = -(0.08f + r2 * 0.09f)
                    }
                }
                sp.maxLife = 1.0f + r1 * 0.7f
                sp.life = sp.maxLife
            }
        }
    }

    /**
     * 통짜(Solid Filled) 연속 웨이브 스펙트럼 포인트 계산:
     * - 양 모서리(t=0, t=1)와 조용한 골짜기에서는 높이가 0dp로 완전히 표지 테두리에 밀착되고,
     *   소리가 터지는 봉우리에서만 매끄럽고 역동적으로 솟아오르도록 기저선(baseline)을 제거합니다.
     */
    private fun updateSolidBassWave(dt: Float, pEase: Float, bass: Float, midHigh: Float) {
        val bands = frame.bands
        val nBands = bands.size
        val riseAlpha = 1f - exp((-dt / 0.015f).toDouble()).toFloat()
        val fallAlpha = 1f - exp((-dt / 0.068f).toDouble()).toFloat()
        val echoAlpha = 1f - exp((-dt / 0.155f).toDouble()).toFloat()

        var bandSum = 0f
        for (k in 0 until nBands) bandSum += bands[k]
        val avgBand = if (nBands > 0) bandSum / nBands else 0f

        fun sampleDynamicBand(pos: Float): Float {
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
            // 마스터링된 음원에서도 골짜기는 깔끔하게 내려가고 피크는 역동적으로 솟는 대비 프로파일
            val aboveFloor = ((raw - 0.30f) / 0.70f).coerceIn(0f, 1f)
            val localContrast = ((raw - avgBand * 0.84f) * 2.35f).coerceIn(0f, 1f)
            return (aboveFloor.pow(1.85f) * 0.28f + localContrast.pow(1.35f) * 0.72f).coerceIn(0f, 1f)
        }

        for (side in 0 until 4) {
            val wave = sideWave[side]
            val echo = sideEcho[side]
            val bandShift = when (side) {
                0 -> 0.0f
                1 -> 1.6f
                2 -> 0.6f
                else -> 1.6f
            }
            for (i in 0 until BASS_WAVE_POINTS) {
                val t = i.toFloat() / (BASS_WAVE_POINTS - 1) // 0.0 .. 1.0 (양 끝점은 정확히 0 -> 표지 안쪽으로 매립)
                if (i == 0 || i == BASS_WAVE_POINTS - 1) {
                    wave[i] = 0f
                    echo[i] = 0f
                    continue
                }
                val centerWeight = sin(t * PI).toFloat().coerceIn(0f, 1f)
                // 라운드 모서리 직전에는 정확히 0으로 매립하고 직선 변 전체를 넓게 쓰면서 중앙 봉우리가 솟는 프로파일
                val cornerFade = centerWeight.pow(0.42f)
                val centerMountain = 0.42f + 0.58f * centerWeight.pow(1.35f)
                val mountainEnv = cornerFade * centerMountain
                val bandCoord = ((1f - centerWeight).pow(1.15f) * 30f + bandShift)
                val spec = sampleDynamicBand(bandCoord)
                val organic = 0.82f +
                    0.12f * sin(t * 20f + auroraTimeSec * 4.4f + side * 1.15f) +
                    0.06f * cos(t * 34f - auroraTimeSec * 5.8f)
                val punch = 0.46f + bass * 1.14f * centerWeight.pow(1.10f) + midHigh * 0.38f * (1f - centerWeight * 0.40f)
                val target = (spec * punch * mountainEnv * organic * pEase).coerceIn(0f, 1f)

                val prev = wave[i]
                val a = if (target >= prev) riseAlpha else fallAlpha
                val next = prev + (target - prev) * a
                wave[i] = if (next < 0.002f) 0f else next

                // 살짝 느리게 뒤따르는 잔상 에코 파동(입체감 극대화)
                val eNext = echo[i] + (wave[i] - echo[i]) * echoAlpha
                echo[i] = if (eNext < 0.002f) 0f else eNext
            }
        }

        val half = BASS_ROUND_POINTS / 2
        for (i in 0 until BASS_ROUND_POINTS) {
            val sym = if (i < half) i.toFloat() / half else (BASS_ROUND_POINTS - 1 - i).toFloat() / half
            val spec = sampleDynamicBand(sym.pow(1.15f) * 32f)
            val target = (spec * (0.62f + bass * 0.72f) * pEase).coerceIn(0f, 1f)
            val prev = roundWave[i]
            val a = if (target >= prev) riseAlpha else fallAlpha
            val next = prev + (target - prev) * a
            roundWave[i] = if (next < 0.002f) 0f else next
        }
    }

    companion object {
        const val HARD_KICK_THRESHOLD = 0.75f
        const val BASS_WAVE_POINTS = 37
        const val BASS_ROUND_POINTS = 72
        const val WARP_STAR_COUNT = 68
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
    bassStarSpeedMultiplier: Float = 1.0f,
    bassSpectrumOffsetDp: Float = 0f,
    melodyClassicBuild42: Boolean = false,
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
    state.bassStarSpeedMultiplier = bassStarSpeedMultiplier
    state.bassSpectrumOffsetDp = bassSpectrumOffsetDp
    state.melodyClassicBuild42 = melodyClassicBuild42

    DisposableEffect(audioActive) {
        if (audioActive) {
            ReactiveAudioEngine.acquire()
            onDispose { ReactiveAudioEngine.release() }
        } else {
            onDispose { }
        }
    }

    DisposableEffect(audioActive, style) {
        if (audioActive && style == VisualizerStyle.SPATIAL) {
            ReactiveAudioEngine.acquireSpatial()
            onDispose { ReactiveAudioEngine.releaseSpatial() }
        } else {
            onDispose { }
        }
    }

    DisposableEffect(renderEligible) {
        if (!renderEligible) state.resetToRest()
        onDispose { }
    }

    DisposableEffect(audioActive) {
        if (audioActive && Build.VERSION.SDK_INT >= 35) {
            val before = view.requestedFrameRate
            view.requestedFrameRate = 120f
            onDispose { view.requestedFrameRate = before }
        } else {
            onDispose { }
        }
    }

    val jumps by pc.jumps.collectAsState()
    LaunchedEffect(renderEligible, isPlaying, style, songId, jumps) {
        if (!renderEligible) {
            state.resetToRest()
            return@LaunchedEffect
        }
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

/**
 * 비주얼라이저가 꺼져 있거나 가사 화면이 열려 있을 때도 보컬 성량 연동 가사 타이포를
 * 제로 리컴포지션으로 구동하는 경량 오디오 팔로워 (전역 햅틱은 PlaybackService가 전담).
 */
internal class ReactiveVocalState {
    val frameTick = mutableLongStateOf(0L)
    var vocalEnergy: Float = 0f
    var rmsEnergy: Float = 0f
}

@Composable
internal fun rememberReactiveVocalState(
    songId: String,
    isPlaying: Boolean,
    active: Boolean,
    enableVocal: Boolean,
    reduceMotion: Boolean,
): ReactiveVocalState? {
    val needVocal = enableVocal && !reduceMotion
    if (!needVocal) return null

    val pc = LocalContainer.current.player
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

    val running = active && isPlaying && lifecycleStarted
    val state = remember { ReactiveVocalState() }
    val frame = remember { ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT) }

    DisposableEffect(running) {
        if (running) {
            ReactiveAudioEngine.acquire()
            onDispose { ReactiveAudioEngine.release() }
        } else {
            onDispose { }
        }
    }

    val jumps by pc.jumps.collectAsState()
    LaunchedEffect(running, songId, jumps) {
        if (!running) {
            state.vocalEnergy = 0f
            state.rmsEnergy = 0f
            state.frameTick.longValue++
            return@LaunchedEffect
        }
        val mediaIdHash = songId.hashCode()
        var shownPosMs = pc.position.toDouble()
        var lastNanos = -1L

        while (true) {
            withFrameNanos { nowNanos ->
                val actualPosMs = pc.position
                val player = pc.player
                val dtSec: Float
                if (lastNanos < 0L) {
                    shownPosMs = actualPosMs.toDouble()
                    dtSec = 1f / 60f
                } else {
                    val dtMs = ((nowNanos - lastNanos) / 1_000_000.0).coerceIn(0.5, 50.0)
                    dtSec = (dtMs / 1000.0).toFloat()
                    if (player?.isPlaying == true) {
                        val speed = player.playbackParameters.speed.coerceIn(0.25f, 4f)
                        shownPosMs += dtMs * speed
                        val err = actualPosMs - shownPosMs
                        shownPosMs = if (abs(err) > 250.0) actualPosMs.toDouble() else shownPosMs + err * 0.06
                    } else {
                        shownPosMs = actualPosMs.toDouble()
                    }
                }
                lastNanos = nowNanos

                val matched = ReactiveAudioEngine.sampleAt(shownPosMs.toLong(), mediaIdHash, frame)
                if (!matched) frame.decay(dtSec)

                val targetV = (frame.midHighEnergy * 0.74f + frame.rmsEnergy * 0.26f).coerceIn(0f, 1f)
                val a = 1f - exp((-dtSec / 0.115f).toDouble()).toFloat()
                state.vocalEnergy += (targetV - state.vocalEnergy) * a
                state.rmsEnergy += (frame.rmsEnergy - state.rmsEnergy) * a
                state.frameTick.longValue++
            }
        }
    }

    return state
}

// ---------------------------------------------------------------------------- 배경 오로라/가장자리 발광 & 우주 여행 파티클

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
            VisualizerStyle.AUTO -> {
                val b = state.smoothSceneBlend()
                val f = state.smoothClimaxFusion()
                // 클라이맥스 융합 시: 화려한 멜로디 오로라 커튼을 유지하면서 우주 워프 빛 파티클 + 은은한 베이스 엣지가 동시 폭발
                val mVis = vis * maxOf(1f - b, f * 0.86f)
                val bStarVis = vis * maxOf(b, f)
                val bNebulaWeight = if (f > 0.01f) (b * (1f - f * 0.70f) + f * 0.28f).coerceIn(0f, 1f) else 1f
                if (mVis > 0.008f) drawMelodyBackdrop(state, albumColors, accent, mVis)
                if (bStarVis > 0.008f) drawBassBackdrop(state, accent, coverCenterYFraction, bStarVis, nebulaWeight = bNebulaWeight)
            }
            VisualizerStyle.SPATIAL -> drawSpatialBackdrop(state, albumColors, accent, coverCenterYFraction, vis)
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
    if (state.melodyClassicBuild42) {
        drawMelodyBackdropBuild42(state, albumColors, accent, vis)
        return
    }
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
        // API 26~32 폴백: 한층 화려하고 풍성한 4블롭 실크 오로라 + 프리즘 4면 가장자리 글로우
        val minSide = min(size.width, size.height)
        val spread = 1.06f + rms * 0.22f
        val baseAlpha = (0.32f + rms * 0.18f + bass * 0.06f) * vis

        val cx0 = size.width * (0.40f + sin(t * 0.25f) * 0.28f)
        val cy0 = size.height * (0.20f + cos(t * 0.18f) * 0.12f)
        val r0 = minSide * 0.88f * spread
        drawCircle(
            Brush.radialGradient(listOf(albumColors.c0.copy(alpha = baseAlpha), Color.Transparent), Offset(cx0, cy0), r0),
            radius = r0,
            center = Offset(cx0, cy0),
            blendMode = BlendMode.Screen,
        )

        val cx1 = size.width * (0.62f + cos(t * 0.20f + 1.8f) * 0.30f)
        val cy1 = size.height * (0.50f + sin(t * 0.16f + 1.1f) * 0.16f)
        val r1 = minSide * 0.86f * spread
        drawCircle(
            Brush.radialGradient(listOf(albumColors.c1.copy(alpha = baseAlpha * 0.94f), Color.Transparent), Offset(cx1, cy1), r1),
            radius = r1,
            center = Offset(cx1, cy1),
            blendMode = BlendMode.Screen,
        )

        val cx2 = size.width * (0.46f + sin(t * 0.17f + 4.1f) * 0.30f)
        val cy2 = size.height * (0.84f + cos(t * 0.20f + 2.4f) * 0.12f)
        val r2 = minSide * 0.90f * spread
        drawCircle(
            Brush.radialGradient(listOf(albumColors.c2.copy(alpha = baseAlpha * 0.90f), Color.Transparent), Offset(cx2, cy2), r2),
            radius = r2,
            center = Offset(cx2, cy2),
            blendMode = BlendMode.Screen,
        )

        val cx3 = size.width * (0.52f + cos(t * 0.15f + 0.7f) * 0.24f)
        val cy3 = size.height * (0.36f + sin(t * 0.21f + 3.2f) * 0.18f)
        val r3 = minSide * 0.72f * (1f + midHigh * 0.18f)
        drawCircle(
            Brush.radialGradient(listOf(accent.copy(alpha = (0.22f + rms * 0.14f + midHigh * 0.10f) * vis), Color.Transparent), Offset(cx3, cy3), r3),
            radius = r3,
            center = Offset(cx3, cy3),
            blendMode = BlendMode.Screen,
        )

        drawSoftEdgeFrameGlow(accent, (0.22f + rms * 0.12f + midHigh * 0.06f) * vis)
    }

    // 화려하고 깊이감 있는 28개 보케 오브 + 반짝이는 별빛 모트 (상단~최하단 전체 유영)
    val minSide = min(size.width, size.height)
    for (p in state.bokeh) {
        val twinkle = 0.48f + 0.52f * sin(t * (if (p.isSpark) 2.6f else 1.35f) + p.phase)
        val px = (p.x + sin(t * 0.34f + p.phase) * p.driftX) * size.width
        val py = p.y * size.height
        val col = when (p.colorSlot) {
            0 -> accent
            1 -> lerp(accent, Color.White, 0.38f)
            2 -> albumColors.c0
            else -> albumColors.c1
        }

        if (p.isSpark) {
            // 멜로디 반짝임 모트 (보컬/심벌 midHighEnergy에 반응해 별처럼 영롱하게 빛남)
            val sparkAlpha = (0.14f + 0.22f * midHigh + 0.14f * rms) * twinkle * p.depth * vis
            if (sparkAlpha <= 0.015f) continue
            val r = minSide * p.radiusFrac * (0.9f + 0.5f * midHigh)
            drawCircle(
                Brush.radialGradient(listOf(col.copy(alpha = sparkAlpha * 0.55f), Color.Transparent), Offset(px, py), r * 3.4f),
                radius = r * 3.4f,
                center = Offset(px, py),
                blendMode = BlendMode.Screen,
            )
            drawCircle(
                color = lerp(col, Color.White, 0.55f).copy(alpha = (sparkAlpha * 1.15f).coerceAtMost(0.75f)),
                radius = r,
                center = Offset(px, py),
                blendMode = BlendMode.Screen,
            )
        } else {
            // 유리빛 보케 오브 (입체감 있는 부드러운 내부 글로우 + 전경 오브 미세 링)
            val orbAlpha = (0.09f + 0.13f * rms + 0.09f * midHigh) * twinkle * p.depth * vis
            if (orbAlpha <= 0.01f) continue
            val rad = minSide * p.radiusFrac * (0.95f + 0.34f * rms)
            drawCircle(
                Brush.radialGradient(
                    0.0f to col.copy(alpha = orbAlpha * 0.85f),
                    0.62f to col.copy(alpha = orbAlpha * 0.38f),
                    1.0f to Color.Transparent,
                    center = Offset(px, py),
                    radius = rad * 2.1f,
                ),
                radius = rad * 2.1f,
                center = Offset(px, py),
                blendMode = BlendMode.Screen,
            )
            if (p.depth > 0.72f) {
                drawCircle(
                    color = lerp(col, Color.White, 0.30f).copy(alpha = orbAlpha * 0.45f),
                    radius = rad * 1.15f,
                    center = Offset(px, py),
                    style = Stroke(width = 1.dp.toPx()),
                    blendMode = BlendMode.Screen,
                )
            }
        }
    }
}

/** 빌드 42(클래식) 멜로디 배경: 간결하고 차분한 오로라 + 18개 은은한 보케 입자. */
private fun DrawScope.drawMelodyBackdropBuild42(
    state: ReactiveVisualizerState,
    albumColors: AlbumThreeColors,
    accent: Color,
    vis: Float,
) {
    val rms = state.melodyHaloRms
    val bass = state.melodyBreath
    val midHigh = state.melodyShimmer
    val t = state.auroraTimeSec

    val shader = state.melodyClassicShader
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

    val minSide = min(size.width, size.height)
    for (p in state.classicBokeh) {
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
    nebulaWeight: Float = 1f,
) {
    val bass = state.bassBackdropPulse
    val midHigh = state.frame.midHighEnergy
    val rms = state.bassRmsSmooth
    val t = state.auroraTimeSec
    val nebVis = (vis * nebulaWeight).coerceIn(0f, 1f)

    // 1. 한층 화사하고 균형 잡힌 4면 가장자리 + 우주 성운(Nebula) 강조색 발광
    if (nebVis > 0.01f) {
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
                    alpha = nebVis,
                ),
            )
        } else {
            drawRect(Color.Black.copy(alpha = 0.26f * nebVis))
            drawSoftEdgeFrameGlow(accent, (0.28f + rms * 0.10f + bass * 0.18f) * nebVis)
            val minSide = min(size.width, size.height)
            val nebulaR = minSide * 0.98f
            val nebulaCenter = Offset(size.width * 0.5f, size.height * 0.50f)
            drawCircle(
                Brush.radialGradient(
                    0.0f to accent.copy(alpha = (0.16f + bass * 0.18f + rms * 0.08f) * nebVis),
                    1.0f to Color.Transparent,
                    center = nebulaCenter,
                    radius = nebulaR,
                ),
                radius = nebulaR,
                center = nebulaCenter,
                blendMode = BlendMode.Screen,
            )
        }
    }

    // 2. 우주 여행(3D 원근 워프) 흰색 빛 파티클 — 속도 단계에 맞춰 은하수 유영 ~ 하이퍼스페이스 질주
    val originX = size.width * 0.5f
    val originY = size.height * coverCenterYFraction
    val maxReach = hypot(size.width, size.height) * 0.72f
    val speedMul = state.bassStarSpeedMultiplier.coerceIn(0.25f, 3.0f)
    // 느린 속도에서는 은은한 별빛 점으로, 빠른 속도에서는 날렵한 워프 꼬리로 자연스럽게 전환
    val streakBoost = (0.55f + state.bassBounce * 1.45f) * speedMul.pow(0.75f)

    for (star in state.warpStars) {
        val z = star.z
        if (z <= 0.05f || z >= 1.0f) continue

        val dirX = cos(star.angle)
        val dirY = sin(star.angle)
        val rNow = (star.radialSpread / z) * maxReach * 0.13f
        val zTrail = (star.prevZ + (star.prevZ - z) * streakBoost).coerceAtMost(1.0f)
        val rPrev = (star.radialSpread / zTrail) * maxReach * 0.13f

        val nx = originX + dirX * rNow
        val ny = originY + dirY * rNow
        val px = originX + dirX * rPrev
        val py = originY + dirY * rPrev

        if (px < -48f && nx < -48f) continue
        if (px > size.width + 48f && nx > size.width + 48f) continue
        if (py < -48f && ny < -48f) continue
        if (py > size.height + 48f && ny > size.height + 48f) continue

        val fadeIn = ((1f - z) / 0.24f).coerceIn(0f, 1f)
        val depthBoost = (1f - z).pow(0.85f)
        val alpha = (fadeIn * star.brightness * (0.44f + 0.36f * depthBoost + 0.16f * state.bassBounce) * vis)
            .coerceIn(0f, 0.84f)
        if (alpha <= 0.015f) continue

        val headRadius = ((0.75f + depthBoost * 1.45f) * star.sizeScale).dp.toPx()
        val dx = nx - px
        val dy = ny - py
        val streakLenSq = dx * dx + dy * dy

        // 날렵한 테이퍼드 워프 꼬리 (투명 -> 흰색 그라데이션으로 매끄럽게 이어짐)
        if (streakLenSq > 2.2f) {
            val tailBrush = Brush.linearGradient(
                colors = listOf(Color.Transparent, Color.White.copy(alpha = alpha * 0.80f)),
                start = Offset(px, py),
                end = Offset(nx, ny),
            )
            val glowBrush = Brush.linearGradient(
                colors = listOf(Color.Transparent, lerp(Color.White, accent, 0.38f).copy(alpha = alpha * 0.30f)),
                start = Offset(px, py),
                end = Offset(nx, ny),
            )
            drawLine(
                brush = glowBrush,
                start = Offset(px, py),
                end = Offset(nx, ny),
                strokeWidth = headRadius * 2.2f,
                cap = StrokeCap.Round,
                blendMode = BlendMode.Screen,
            )
            drawLine(
                brush = tailBrush,
                start = Offset(px, py),
                end = Offset(nx, ny),
                strokeWidth = headRadius * 0.95f,
                cap = StrokeCap.Round,
                blendMode = BlendMode.Screen,
            )
        }

        drawCircle(
            color = lerp(Color.White, accent, 0.25f).copy(alpha = alpha * 0.28f),
            radius = headRadius * 2.4f,
            center = Offset(nx, ny),
            blendMode = BlendMode.Screen,
        )
        drawCircle(
            color = Color.White.copy(alpha = (alpha * 0.94f).coerceAtMost(0.86f)),
            radius = headRadius,
            center = Offset(nx, ny),
            blendMode = BlendMode.Screen,
        )
    }
}

private fun DrawScope.drawSoftEdgeFrameGlow(accent: Color, alpha: Float) {
    if (alpha <= 0.005f) return
    val topH = size.height * 0.26f
    val sideW = size.width * 0.28f
    drawRect(
        Brush.verticalGradient(listOf(accent.copy(alpha = alpha), Color.Transparent), 0f, topH),
        blendMode = BlendMode.Screen,
    )
    drawRect(
        Brush.verticalGradient(listOf(Color.Transparent, accent.copy(alpha = alpha * 0.96f)), size.height - topH, size.height),
        blendMode = BlendMode.Screen,
    )
    drawRect(
        Brush.horizontalGradient(listOf(accent.copy(alpha = alpha * 0.88f), Color.Transparent), 0f, sideW),
        blendMode = BlendMode.Screen,
    )
    drawRect(
        Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(alpha = alpha * 0.88f)), size.width - sideW, size.width),
        blendMode = BlendMode.Screen,
    )
}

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
                        0.60f to Color.Transparent,
                        0.82f to Color.Black.copy(alpha = 0.09f * vis),
                        1.0f to Color.Black.copy(alpha = 0.16f * vis),
                    ),
                )
            },
    )
}

// ---------------------------------------------------------------------------- 표지 변형 (graphicsLayer 전용)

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
                    extraScale = 1f + 0.032f * state.melodyBreath * pVis
                }
                VisualizerStyle.BASS -> {
                    extraScale = 1f + 0.068f * state.bassBounce * pVis
                    if (state.kickImpulse > 0.008f) {
                        shakeX = state.shakeXDp.dp.toPx() * pVis
                        shakeY = state.shakeYDp.dp.toPx() * pVis
                        rotZ = state.rotationDeg * pVis
                    }
                }
                VisualizerStyle.AUTO -> {
                    val b = state.smoothSceneBlend()
                    val f = state.smoothClimaxFusion()
                    val bassPower = maxOf(b, f)
                    val mScale = 0.032f * state.melodyBreath * (1f - bassPower)
                    val bScale = 0.068f * state.bassBounce * bassPower
                    extraScale = 1f + (mScale + bScale) * pVis
                    if (bassPower > 0.05f && state.kickImpulse > 0.008f) {
                        val kVis = pVis * bassPower
                        shakeX = state.shakeXDp.dp.toPx() * kVis
                        shakeY = state.shakeYDp.dp.toPx() * kVis
                        rotZ = state.rotationDeg * kVis
                    }
                }
                VisualizerStyle.SPATIAL -> {
                    extraScale = 1f + (0.028f * state.spatialCenter + 0.020f * state.frame.bassImpact) * pVis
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
    if (style == VisualizerStyle.SPATIAL && state != null) {
        val visP = visibility().coerceIn(0f, 1f) * state.smoothPresence()
        if (visP > 0.005f) {
            cameraDistance = 14f * density
            rotationY = (state.spatialPanSmooth * 3.8f * visP).coerceIn(-4.5f, 4.5f)
        } else {
            rotationY = 0f
        }
    }
    alpha = baseAlpha()
}

internal fun Modifier.reactiveCoverChroma(
    state: ReactiveVisualizerState?,
    style: VisualizerStyle,
    visibility: () -> Float,
): Modifier = if (state == null || (style != VisualizerStyle.BASS && style != VisualizerStyle.AUTO) || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
    this
} else {
    this.graphicsLayer {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val sceneMul = if (style == VisualizerStyle.AUTO) maxOf(state.smoothSceneBlend(), state.smoothClimaxFusion()) else 1f
        val pVis = visibility().coerceIn(0f, 1f) * state.smoothPresence() * sceneMul
        val chroma = state.chromaEffect
        renderEffect = if (pVis > 0.02f && chroma != null && state.kickImpulse > 0.008f && state.chromaPx > 0.08f) {
            chroma.renderEffectOrNull(size.width, size.height, state.chromaPx * pVis)
        } else {
            null
        }
    }
}

// ---------------------------------------------------------------------------- 표지 외곽 스펙트럼 (화려한 멜로디 리본 / 통짜 밀착 베이스 웨이브 / 오토 크로스페이드)

@Composable
internal fun ReactiveCoverAura(
    state: ReactiveVisualizerState,
    style: VisualizerStyle,
    accent: Color,
    albumTint: Color,
    round: Boolean,
    cornerPx: Float,
    maxOutwardPx: Float,
    bassMaxOutwardPx: Float = maxOutwardPx,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
) {
    val wavePath = remember { Path() }
    val fillPath = remember { Path() }
    val echoPath = remember { Path() }
    val ptX = remember { FloatArray(MAX_PATH_PTS) }
    val ptY = remember { FloatArray(MAX_PATH_PTS) }
    val sampleOut = remember { FloatArray(4) }
    val spatialLeftCol = remember(accent) { lerp(accent, Color(0xFF4CC9F0), 0.45f) }
    val spatialRightCol = remember(accent) { lerp(accent, Color(0xFFF72585), 0.45f) }

    Canvas(modifier) {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val vis = (visibility().coerceIn(0f, 1f) * state.smoothPresence()).coerceIn(0f, 1f)
        if (vis <= 0.005f || size.width <= 1f || size.height <= 1f) return@Canvas

        val safeMelodyReach = maxOutwardPx.coerceAtLeast(10.dp.toPx())
        val safeBassReach = bassMaxOutwardPx.coerceAtLeast(10.dp.toPx())
        when (style) {
            VisualizerStyle.MELODY -> drawMelodyCoverAura(
                state = state,
                accent = accent,
                albumTint = albumTint,
                round = round,
                cornerPx = cornerPx,
                safeReach = safeMelodyReach,
                vis = vis,
                silkPath = wavePath,
                ptX = ptX,
                ptY = ptY,
                sampleOut = sampleOut,
            )
            VisualizerStyle.BASS -> drawBassSolidSpectrum(
                state = state,
                accent = accent,
                round = round,
                cornerPx = cornerPx,
                safeReach = safeBassReach,
                vis = vis,
                crestPath = wavePath,
                fillPath = fillPath,
                echoPath = echoPath,
                ptX = ptX,
                ptY = ptY,
            )
            VisualizerStyle.AUTO -> {
                val b = state.smoothSceneBlend()
                val f = state.smoothClimaxFusion()
                // 클라이맥스 융합 구간: 외곽에 멜로디 실크 웨이브가 더 넓게 넘실거리고, 안쪽엔 베이스 통짜 스펙트럼이 동시에 터짐!
                val mVis = vis * maxOf(1f - b, f * 0.94f)
                val bVis = vis * maxOf(b, f)
                val fusedMelodyReach = safeMelodyReach * (1f + f * 0.14f)
                if (mVis > 0.008f) {
                    drawMelodyCoverAura(
                        state = state,
                        accent = accent,
                        albumTint = albumTint,
                        round = round,
                        cornerPx = cornerPx,
                        safeReach = fusedMelodyReach,
                        vis = mVis,
                        silkPath = wavePath,
                        ptX = ptX,
                        ptY = ptY,
                        sampleOut = sampleOut,
                    )
                }
                if (bVis > 0.008f) {
                    drawBassSolidSpectrum(
                        state = state,
                        accent = accent,
                        round = round,
                        cornerPx = cornerPx,
                        safeReach = safeBassReach,
                        vis = bVis,
                        crestPath = wavePath,
                        fillPath = fillPath,
                        echoPath = echoPath,
                        ptX = ptX,
                        ptY = ptY,
                    )
                }
                // 클라이맥스 융합 시 표지 뒤쪽 듀얼 컬러 블룸 + 전환 프리즘 광채 링
                if (f > 0.02f) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val burstR = min(size.width, size.height) * 0.58f + safeBassReach * (1.25f + state.bassBounce * 0.65f)
                    val burstA = ((0.14f + state.bassBounce * 0.14f + state.melodyHaloRms * 0.08f) * f * vis).coerceIn(0f, 0.34f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.45f to lerp(accent, albumTint, 0.35f).copy(alpha = burstA),
                            0.78f to lerp(accent, Color.White, 0.25f).copy(alpha = burstA * 0.45f),
                            1.00f to Color.Transparent,
                            center = Offset(cx, cy),
                            radius = burstR,
                        ),
                        radius = burstR,
                        center = Offset(cx, cy),
                        blendMode = BlendMode.Screen,
                    )
                }
                val shimmer = state.transitionShimmer
                if (shimmer > 0.01f) {
                    val progress = 1f - shimmer
                    val ease = 1f - (1f - progress) * (1f - progress)
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val rBase = min(size.width, size.height) * 0.52f
                    val ringR = rBase + ease * (safeBassReach * 1.85f + 18.dp.toPx())
                    val ringAlpha = (shimmer * (1f - progress * 0.5f) * 0.38f * vis).coerceIn(0f, 0.40f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.66f to Color.Transparent,
                            0.86f to lerp(accent, Color.White, 0.38f).copy(alpha = ringAlpha),
                            1.00f to Color.Transparent,
                            center = Offset(cx, cy),
                            radius = ringR,
                        ),
                        radius = ringR,
                        center = Offset(cx, cy),
                        blendMode = BlendMode.Screen,
                    )
                }
            }
            VisualizerStyle.SPATIAL -> drawSpatialCoverAura(
                state = state,
                leftCol = spatialLeftCol,
                centerCol = accent,
                rightCol = spatialRightCol,
                round = round,
                cornerPx = cornerPx,
                safeReach = safeMelodyReach,
                vis = vis,
                crestPath = wavePath,
                fillPath = fillPath,
                ptX = ptX,
                ptY = ptY,
            )
            VisualizerStyle.OFF -> {}
        }
    }
}

private const val SILK_SAMPLES = 72
private const val SILK_SAMPLES_BUILD42 = 60
private const val MAX_PATH_PTS = 80

/** 부드러운 소프트-니 상한 압축: 사각형 한계선에 깎이지 않고 큰 파동도 둥글고 자연스럽게 넘실거림. */
private fun softWaveCeiling(value: Float, ceiling: Float): Float {
    if (value <= 0f) return value
    val knee = ceiling * 0.68f
    if (value <= knee) return value
    val excess = value - knee
    val head = (ceiling - knee).coerceAtLeast(1f)
    return knee + head * (1f - exp((-excess / head).toDouble()).toFloat())
}

private fun sampleSmoothBand(bands: FloatArray, pos: Float): Float {
    if (bands.isEmpty()) return 0f
    val clamped = pos.coerceIn(0f, (bands.size - 1).toFloat())
    val i0 = clamped.toInt()
    val i1 = (i0 + 1).coerceAtMost(bands.size - 1)
    val f = clamped - i0
    return bands[i0] + (bands[i1] - bands[i0]) * f
}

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
    if (state.melodyClassicBuild42) {
        drawMelodyCoverAuraBuild42(
            state = state,
            accent = accent,
            albumTint = albumTint,
            round = round,
            cornerPx = cornerPx,
            safeReach = safeReach,
            vis = vis,
            silkPath = silkPath,
            ptX = ptX,
            ptY = ptY,
            sampleOut = sampleOut,
        )
        return
    }
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val halfMin = min(size.width, size.height) * 0.5f
    val rms = state.melodyHaloRms
    val bass = state.melodyBreath
    val midHigh = state.melodyShimmer
    val phase = state.silkPhase
    val bands = state.frame.bands

    // 1. 풍성하고 영롱한 듀얼 톤 후광(Halo) — 사비(rmsEnergy)에 맞춰 부유감 있게 피어오름
    val haloRadius = halfMin + safeReach * (1.15f + rms * 0.70f)
    val haloColor = lerp(accent, albumTint, 0.34f)
    val haloAlpha = (0.22f + rms * 0.22f + bass * 0.08f) * vis
    drawCircle(
        Brush.radialGradient(
            0.38f to haloColor.copy(alpha = haloAlpha),
            0.70f to accent.copy(alpha = haloAlpha * 0.46f),
            1.0f to Color.Transparent,
            center = Offset(cx, cy),
            radius = haloRadius,
        ),
        radius = haloRadius,
        center = Offset(cx, cy),
        blendMode = BlendMode.Screen,
    )

    // 2. 4겹 유려한 오로라 실크 베지어 웨이브 (널널한 한계 높이 + 소프트-니 압축 + 비정형 큰 파동, 별가루 입자 없음)
    val pearlAccent = lerp(accent, Color.White, 0.38f)
    val warmTint = lerp(albumTint, accent, 0.45f)
    val minTroughPx = (-3).dp.toPx()
    val softCap = safeReach * 1.22f

    for (layer in 3 downTo 0) {
        val layerFrac = layer / 3f
        val dir = if (layer % 2 == 0) 1f else -1f
        val lobesA = if (layer % 2 == 0) 2f else 3f
        val lobesB = if (layer % 2 == 0) 3f else 2f
        val layerPhase = phase * dir * (0.72f + layer * 0.16f) + layer * 1.72f
        val layerScale = 0.72f + layerFrac * 0.34f
        val dynamicAmp = safeReach * (0.42f + bass * 0.48f + rms * 0.24f) * layerScale
        val flutterAmp = safeReach * (0.04f + midHigh * 0.14f) * (0.75f + layerFrac * 0.25f)
        val baseFloor = (-1.5f + layer * 1.4f).dp.toPx()

        for (i in 0 until SILK_SAMPLES) {
            val u = i.toFloat() / SILK_SAMPLES
            contourPointAndNormal(u, size.width, size.height, round, cornerPx, sampleOut)
            val px = sampleOut[0]
            val py = sampleOut[1]
            val nx = sampleOut[2]
            val ny = sampleOut[3]

            // 표지 중심 기준 방사 방향을 혼합하고 모서리/변 비율을 유기적으로 보정해 사각형 테두리 느낌 제거
            val dx = px - cx
            val dy = py - cy
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val ux = dx / dist
            val uy = dy / dist
            val blendX = nx * 0.45f + ux * 0.55f
            val blendY = ny * 0.45f + uy * 0.55f
            val bLen = hypot(blendX, blendY).coerceAtLeast(0.001f)
            val dirX = blendX / bLen
            val dirY = blendY / bLen

            val cos2t = ux * ux - uy * uy
            val midWeight = cos2t * cos2t // 변 중앙 1.0, 45도 모서리 0.0
            val petalLift = if (round) 0f else midWeight * safeReach * (0.14f + rms * 0.12f) * layerScale
            val cornerScale = if (round) 1f else (0.70f + 0.30f * midWeight)

            val sym = if (u <= 0.5f) u * 2f else (1f - u) * 2f
            val bandVal = sampleSmoothBand(bands, sym * (bands.size - 1))

            val angle = u * (2.0 * PI).toFloat()
            val w1 = sin(angle * lobesA + layerPhase)
            val w2 = sin(angle * lobesB - layerPhase * 0.68f + layer * 2.05f)
            val billow = ((0.58f * w1 + 0.42f * w2) * 0.5f + 0.5f).coerceIn(0f, 1f)
            val billowCurve = billow.pow(1.22f)
            val flutter = sin(angle * (5f + layer) + layerPhase * 1.45f) * flutterAmp * (0.45f + 0.55f * billow)
            val bandLift = bandVal * safeReach * (0.22f + bass * 0.24f) * layerScale * (0.38f + 0.62f * billow)

            val bottomSoft = if (dirY > 0.35f) 1f - ((dirY - 0.35f) / 0.65f) * 0.32f else 1f
            val rawOutward = (baseFloor + (petalLift + billowCurve * dynamicAmp + bandLift + flutter) * cornerScale) * bottomSoft
            val outward = if (rawOutward <= 0f) rawOutward.coerceAtLeast(minTroughPx) else softWaveCeiling(rawOutward, softCap)

            ptX[i] = px + dirX * outward
            ptY[i] = py + dirY * outward
        }

        buildClosedCatmullRomPath(silkPath, ptX, ptY, SILK_SAMPLES)

        if (layer == 3) {
            // 최외곽 레이어: 가장자리로 갈수록 부드럽게 사라지는 반투명 오로라 실크 미스트 채움
            drawPath(
                path = silkPath,
                brush = Brush.radialGradient(
                    0.50f to warmTint.copy(alpha = (0.19f + rms * 0.13f) * vis),
                    0.82f to accent.copy(alpha = (0.10f + rms * 0.08f) * vis),
                    1.00f to Color.Transparent,
                    center = Offset(cx, cy),
                    radius = halfMin + softCap,
                ),
                blendMode = BlendMode.Screen,
            )
            drawPath(
                path = silkPath,
                color = warmTint.copy(alpha = (0.24f + midHigh * 0.12f) * vis),
                style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            continue
        }

        val shimmer = 0.80f + 0.20f * midHigh
        val strokeColor = when (layer) {
            0 -> lerp(accent, pearlAccent, 0.25f + midHigh * 0.50f)
            1 -> accent
            else -> warmTint
        }
        val strokeAlpha = (when (layer) {
            0 -> 0.64f
            1 -> 0.44f
            else -> 0.30f
        } * shimmer * vis).coerceIn(0f, 0.78f)

        val widthPx = (when (layer) {
            0 -> 2.1f + midHigh * 0.8f
            1 -> 1.65f + bass * 0.4f
            else -> 1.35f
        }).dp.toPx()

        // 안쪽 두 리본에 부드러운 글로우 패스 부여 -> 넓고 유려한 오로라 리본 광채
        if (layer <= 1) {
            drawPath(
                path = silkPath,
                color = strokeColor.copy(alpha = (if (layer == 0) 0.22f else 0.14f) * (0.75f + midHigh * 0.45f) * vis),
                style = Stroke(width = widthPx * 3.4f, cap = StrokeCap.Round, join = StrokeJoin.Round),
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

/** 빌드 42(클래식) 멜로디 표지 외곽: 간결하고 단정한 은은한 후광 + 3겹 반투명 실크 베지어 파동. */
private fun DrawScope.drawMelodyCoverAuraBuild42(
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

    val baseGap = min(safeReach * 0.12f, 3.dp.toPx())
    val maxAmp = (safeReach - baseGap).coerceAtLeast(5.dp.toPx())
    val pearlAccent = lerp(accent, Color.White, 0.30f)

    for (layer in 2 downTo 0) {
        val layerFrac = layer / 2f
        val layerOffset = baseGap + layer * min(safeReach * 0.13f, 3.2.dp.toPx())
        val layerPhase = phase * (1f + layer * 0.24f) + layer * 2.094f
        val layerAmp = maxAmp * (0.28f + bass * 0.48f) * (1f - layerFrac * 0.18f)
        val rippleAmp = maxAmp * (0.07f + midHigh * 0.28f) * (0.80f + layerFrac * 0.22f)

        for (i in 0 until SILK_SAMPLES_BUILD42) {
            val u = i.toFloat() / SILK_SAMPLES_BUILD42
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

        buildClosedCatmullRomPath(silkPath, ptX, ptY, SILK_SAMPLES_BUILD42)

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
 * 베이스 모드 통짜(Solid Seamless Filled) 밀착 스펙트럼:
 * - 선/막대 구분 없이 매끄러운 큐빅 베지어 실루엣으로 통째로 채워지며,
 *   사용자 기준선 오프셋(-16dp 표지 안쪽 매립 ~ +16dp 바깥쪽 돌출)에 따라
 *   하한선이 표지 안쪽에서 바깥쪽으로 자연스럽게 빠져나오거나 더 깊게 매립됩니다.
 */
private fun DrawScope.drawBassSolidSpectrum(
    state: ReactiveVisualizerState,
    accent: Color,
    round: Boolean,
    cornerPx: Float,
    safeReach: Float,
    vis: Float,
    crestPath: Path,
    fillPath: Path,
    echoPath: Path,
    ptX: FloatArray,
    ptY: FloatArray,
) {
    val w = size.width
    val h = size.height
    val deepAccent = lerp(accent, Color.Black, 0.24f)
    val brightAccent = lerp(accent, Color.White, 0.30f)
    val offsetPx = state.bassSpectrumOffsetDp.coerceIn(-16f, 16f).dp.toPx()

    // 표지 뒤쪽 화사하고 안정적인 강조색 아우라
    val coreR = min(w, h) * 0.58f + safeReach * 0.85f + offsetPx.coerceAtLeast(0f) * 0.35f
    drawCircle(
        Brush.radialGradient(
            0.48f to accent.copy(alpha = (0.22f + state.bassBounce * 0.22f) * vis),
            0.80f to accent.copy(alpha = (0.09f + state.bassBounce * 0.10f) * vis),
            1.0f to Color.Transparent,
            center = Offset(w * 0.5f, h * 0.5f),
            radius = coreR,
        ),
        radius = coreR,
        center = Offset(w * 0.5f, h * 0.5f),
        blendMode = BlendMode.Screen,
    )

    if (round) {
        val cx = w * 0.5f
        val cy = h * 0.5f
        val baseR = (min(w, h) * 0.5f + offsetPx).coerceAtLeast(min(w, h) * 0.25f)
        val count = ReactiveVisualizerState.BASS_ROUND_POINTS
        for (i in 0 until count) {
            val angle = (i.toFloat() / count) * (2.0 * PI).toFloat() - (PI * 0.5).toFloat()
            val nx = cos(angle); val ny = sin(angle)
            val bottomSoft = if (ny > 0.45f) 0.80f else 1f
            val len = state.roundWave[i] * safeReach * bottomSoft
            ptX[i] = cx + nx * (baseR + len)
            ptY[i] = cy + ny * (baseR + len)
        }
        buildClosedCatmullRomPath(fillPath, ptX, ptY, count)
        drawPath(
            path = fillPath,
            brush = Brush.radialGradient(
                0.65f to deepAccent.copy(alpha = 0.78f * vis),
                1.0f to brightAccent.copy(alpha = 0.92f * vis),
                center = Offset(cx, cy),
                radius = (baseR + safeReach).coerceAtLeast(min(w, h) * 0.5f + 4.dp.toPx()),
            ),
        )
        drawPath(
            path = fillPath,
            color = accent.copy(alpha = (0.26f + state.bassBounce * 0.20f) * vis),
            style = Stroke(width = 4.0.dp.toPx(), join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )
        drawPath(
            path = fillPath,
            color = brightAccent.copy(alpha = 0.62f * vis),
            style = Stroke(width = 1.3.dp.toPx(), join = StrokeJoin.Round),
        )
        return
    }

    // 사각형/둥근 사각형 표지 4면 통짜(Solid Seamless) 연속 웨이브:
    // - 양 끝점은 항상 라운드 안쪽(inset = cornerPx + 1.5dp) 표지 내부(-4.5dp 이하)에 고정해 모서리 돌출/단차 없음
    // - offsetPx가 음수면 표지 안쪽으로 더 깊게 매립, 0dp면 테두리 밀착, 양수면 바깥으로 부드럽게 빠져나옴
    val count = ReactiveVisualizerState.BASS_WAVE_POINTS
    val safeCorner = cornerPx.coerceIn(0f, min(w, h) * 0.42f)
    val inset = maxOf(safeCorner + 1.5.dp.toPx(), 3.dp.toPx()).coerceAtMost(min(w, h) * 0.44f)
    val spanX = (w - inset * 2f).coerceAtLeast(16f)
    val spanY = (h - inset * 2f).coerceAtLeast(16f)
    val minEndBurialPx = 4.5.dp.toPx()
    val tuck = (maxOf(minEndBurialPx, -offsetPx) + 5.dp.toPx()).coerceAtMost(min(w, h) * 0.28f)

    for (side in 0 until 4) {
        val wave = state.sideWave[side]
        val echo = state.sideEcho[side]
        val isHorizontal = side == 0 || side == 2
        val span = if (isHorizontal) spanX else spanY
        val reach = if (side == 2) safeReach * 0.78f else safeReach
        val sideOffsetPx = if (side == 2 && offsetPx > 0f) offsetPx * 0.80f else offsetPx

        // 1) 뒤쪽 잔상 에코 통짜 웨이브 (동일한 기준선 오프셋 적용)
        fillSideWaveCoords(side, echo, count, inset, span, w, h, reach * 1.05f, sideOffsetPx, minEndBurialPx, ptX, ptY)
        buildOpenSideSolidPaths(side, ptX, ptY, count, inset, w, h, tuck, echoPath, crestPath)
        drawPath(
            path = echoPath,
            color = accent.copy(alpha = (0.22f + state.bassBounce * 0.16f) * vis),
            blendMode = BlendMode.Screen,
        )

        // 2) 전면 주 통짜 웨이브 (선 구분 없이 표지 경계에서 외곽 봉우리까지 그라데이션 통짜 채움)
        fillSideWaveCoords(side, wave, count, inset, span, w, h, reach, sideOffsetPx, minEndBurialPx, ptX, ptY)
        buildOpenSideSolidPaths(side, ptX, ptY, count, inset, w, h, tuck, fillPath, crestPath)

        val gradReach = (reach + sideOffsetPx.coerceAtLeast(0f)).coerceAtLeast(6.dp.toPx())
        val gradBrush = when (side) {
            0 -> Brush.verticalGradient(
                listOf(brightAccent.copy(alpha = 0.94f * vis), accent.copy(alpha = 0.88f * vis), deepAccent.copy(alpha = 0.82f * vis)),
                startY = -gradReach,
                endY = 2.dp.toPx(),
            )
            1 -> Brush.horizontalGradient(
                listOf(deepAccent.copy(alpha = 0.82f * vis), accent.copy(alpha = 0.88f * vis), brightAccent.copy(alpha = 0.94f * vis)),
                startX = w - 2.dp.toPx(),
                endX = w + gradReach,
            )
            2 -> Brush.verticalGradient(
                listOf(deepAccent.copy(alpha = 0.82f * vis), accent.copy(alpha = 0.88f * vis), brightAccent.copy(alpha = 0.94f * vis)),
                startY = h - 2.dp.toPx(),
                endY = h + gradReach,
            )
            else -> Brush.horizontalGradient(
                listOf(brightAccent.copy(alpha = 0.94f * vis), accent.copy(alpha = 0.88f * vis), deepAccent.copy(alpha = 0.82f * vis)),
                startX = -gradReach,
                endX = 2.dp.toPx(),
            )
        }

        // 통짜 채움
        drawPath(path = fillPath, brush = gradBrush)

        // 외곽 네온 글로우 + 선명한 림 하이라이트 (모서리 양 끝점은 표지 안쪽 고정이라 돌출 없음)
        drawPath(
            path = crestPath,
            color = accent.copy(alpha = (0.26f + state.bassBounce * 0.22f) * vis),
            style = Stroke(width = 4.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )
        drawPath(
            path = crestPath,
            color = brightAccent.copy(alpha = (0.48f + state.bassBounce * 0.26f) * vis),
            style = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

private fun fillSideWaveCoords(
    side: Int,
    heights: FloatArray,
    count: Int,
    inset: Float,
    span: Float,
    w: Float,
    h: Float,
    reach: Float,
    offsetPx: Float,
    minEndBurialPx: Float,
    ptX: FloatArray,
    ptY: FloatArray,
) {
    val denom = (count - 1).coerceAtLeast(1)
    val endLen = -maxOf(minEndBurialPx, -offsetPx)
    for (i in 0 until count) {
        val t = i.toFloat() / denom
        val pos = inset + t * span
        val baseLen = if (i == 0 || i == count - 1) {
            endLen
        } else if (offsetPx > endLen) {
            // 양 끝 모서리에서 부드러운 어깨 곡선으로 빠져나와 수직 단차/모서리 잔여물 방지
            val shoulder = sin(t * PI).toFloat().coerceIn(0f, 1f).pow(0.32f)
            endLen + (offsetPx - endLen) * shoulder
        } else {
            offsetPx
        }
        val len = baseLen + heights[i] * reach
        when (side) {
            0 -> { ptX[i] = pos; ptY[i] = -len }
            1 -> { ptX[i] = w + len; ptY[i] = pos }
            2 -> { ptX[i] = pos; ptY[i] = h + len }
            else -> { ptX[i] = -len; ptY[i] = pos }
        }
    }
}

/**
 * 한 변의 웨이브 좌표 [ptX]/[ptY]를 부드러운 Catmull-Rom 큐빅 베지어 곡선으로 변환하여
 * [solidOut](표지 안쪽까지 닫힌 통짜 채움 경로)와 [crestOut](외곽 윤곽선 경로)를 생성합니다.
 */
private fun buildOpenSideSolidPaths(
    side: Int,
    ptX: FloatArray,
    ptY: FloatArray,
    count: Int,
    inset: Float,
    w: Float,
    h: Float,
    tuck: Float,
    solidOut: Path,
    crestOut: Path,
) {
    solidOut.rewind()
    crestOut.rewind()

    // 표지 경계 안쪽 시작점
    when (side) {
        0 -> solidOut.moveTo(inset, tuck)
        1 -> solidOut.moveTo(w - tuck, inset)
        2 -> solidOut.moveTo(inset, h - tuck)
        else -> solidOut.moveTo(tuck, inset)
    }
    solidOut.lineTo(ptX[0], ptY[0])
    crestOut.moveTo(ptX[0], ptY[0])

    for (i in 0 until count - 1) {
        val p0 = (i - 1).coerceAtLeast(0)
        val p1 = i
        val p2 = i + 1
        val p3 = (i + 2).coerceAtMost(count - 1)
        val c1x = ptX[p1] + (ptX[p2] - ptX[p0]) / 6f
        val c1y = ptY[p1] + (ptY[p2] - ptY[p0]) / 6f
        val c2x = ptX[p2] - (ptX[p3] - ptX[p1]) / 6f
        val c2y = ptY[p2] - (ptY[p3] - ptY[p1]) / 6f
        solidOut.cubicTo(c1x, c1y, c2x, c2y, ptX[p2], ptY[p2])
        crestOut.cubicTo(c1x, c1y, c2x, c2y, ptX[p2], ptY[p2])
    }

    when (side) {
        0 -> solidOut.lineTo(w - inset, tuck)
        1 -> solidOut.lineTo(w - tuck, h - inset)
        2 -> solidOut.lineTo(w - inset, h - tuck)
        else -> solidOut.lineTo(tuck, h - inset)
    }
    solidOut.close()
}

private fun DrawScope.drawSpatialBackdrop(
    state: ReactiveVisualizerState,
    albumColors: AlbumThreeColors,
    accent: Color,
    coverCenterYFraction: Float,
    vis: Float,
) {
    val w = size.width
    val h = size.height
    val cy = h * coverCenterYFraction.coerceIn(0.24f, 0.58f)
    val leftE = state.spatialLeft.coerceIn(0f, 1f)
    val centerE = state.spatialCenter.coerceIn(0f, 1f)
    val rightE = state.spatialRight.coerceIn(0f, 1f)

    val leftCol = lerp(albumColors.c1, Color(0xFF56CCF2), 0.28f)
    val centerCol = lerp(albumColors.c0, accent, 0.35f)
    val rightCol = lerp(albumColors.c2, Color(0xFFFF6B9D), 0.28f)

    // 1. 좌측 음장 글로우 (왼쪽 소리 강도에 비례해 화면 왼쪽에서 안쪽으로 확장)
    val leftR = w * (0.48f + leftE * 0.42f)
    val leftAlpha = ((0.06f + leftE * 0.34f) * vis).coerceIn(0f, 0.40f)
    if (leftAlpha > 0.008f) {
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to leftCol.copy(alpha = leftAlpha),
                0.55f to leftCol.copy(alpha = leftAlpha * 0.36f),
                1.00f to Color.Transparent,
                center = Offset(0f, cy),
                radius = leftR,
            ),
            radius = leftR,
            center = Offset(0f, cy),
            blendMode = BlendMode.Screen,
        )
    }

    // 2. 우측 음장 글로우 (오른쪽 소리 강도에 비례해 화면 오른쪽에서 안쪽으로 확장)
    val rightR = w * (0.48f + rightE * 0.42f)
    val rightAlpha = ((0.06f + rightE * 0.34f) * vis).coerceIn(0f, 0.40f)
    if (rightAlpha > 0.008f) {
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to rightCol.copy(alpha = rightAlpha),
                0.55f to rightCol.copy(alpha = rightAlpha * 0.36f),
                1.00f to Color.Transparent,
                center = Offset(w, cy),
                radius = rightR,
            ),
            radius = rightR,
            center = Offset(w, cy),
            blendMode = BlendMode.Screen,
        )
    }

    // 3. 중앙 음장 코어 글로우 (가운데 보컬·킥 강도에 비례해 커버 뒤에서 은은히 확산)
    val centerR = min(w, h) * (0.40f + centerE * 0.32f)
    val centerAlpha = ((0.05f + centerE * 0.28f) * vis).coerceIn(0f, 0.34f)
    if (centerAlpha > 0.008f) {
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to lerp(centerCol, Color.White, 0.16f).copy(alpha = centerAlpha),
                0.60f to centerCol.copy(alpha = centerAlpha * 0.32f),
                1.00f to Color.Transparent,
                center = Offset(w * 0.5f, cy),
                radius = centerR,
            ),
            radius = centerR,
            center = Offset(w * 0.5f, cy),
            blendMode = BlendMode.Screen,
        )
    }

    // 4. 방향성 발광 스파크 (소리 방향에 맞춰 좌->중, 우->중, 중앙->상 상승)
    for (sp in state.spatialSparks) {
        val zoneE = when (sp.zone) {
            -1 -> leftE
            +1 -> rightE
            else -> centerE
        }
        if (zoneE < 0.06f) continue
        val lifeT = (sp.life / sp.maxLife.coerceAtLeast(0.1f)).coerceIn(0f, 1f)
        val fade = sin(lifeT * PI).toFloat()
        val a = (fade * (0.20f + zoneE * 0.65f) * vis).coerceIn(0f, 0.72f)
        if (a <= 0.015f) continue
        val px = sp.x * w
        val py = sp.y * h
        val col = when (sp.zone) {
            -1 -> leftCol
            +1 -> rightCol
            else -> centerCol
        }
        val rPx = sp.sizeDp.dp.toPx() * (0.7f + zoneE * 0.65f)
        drawCircle(
            color = col.copy(alpha = a * 0.35f),
            radius = rPx * 2.5f,
            center = Offset(px, py),
            blendMode = BlendMode.Screen,
        )
        drawCircle(
            color = lerp(col, Color.White, 0.55f).copy(alpha = a),
            radius = rPx,
            center = Offset(px, py),
            blendMode = BlendMode.Screen,
        )
    }
}

private fun DrawScope.drawSpatialCoverAura(
    state: ReactiveVisualizerState,
    leftCol: Color,
    centerCol: Color,
    rightCol: Color,
    round: Boolean,
    cornerPx: Float,
    safeReach: Float,
    vis: Float,
    crestPath: Path,
    fillPath: Path,
    ptX: FloatArray,
    ptY: FloatArray,
) {
    val w = size.width
    val h = size.height
    val maxHeightPx = (safeReach * 0.92f).coerceIn(6.dp.toPx(), safeReach.coerceAtLeast(6.dp.toPx()))

    if (round) {
        val count = ReactiveVisualizerState.BASS_ROUND_POINTS
        val cx = w * 0.5f
        val cy = h * 0.5f
        val rBase = min(w, h) * 0.5f
        crestPath.rewind()
        for (i in 0 until count) {
            val u = i.toFloat() / count
            val theta = u * (2.0 * PI).toFloat() - (PI * 0.5).toFloat()
            val nx = cos(theta)
            val ny = sin(theta)
            val amp = (state.spatialRoundWave[i] * maxHeightPx).coerceIn(0f, maxHeightPx * 1.15f)
            val rad = rBase + amp
            ptX[i] = cx + nx * rad
            ptY[i] = cy + ny * rad
        }
        buildClosedCatmullRomPath(crestPath, ptX, ptY, count)
        val col = when {
            state.spatialLeft > state.spatialRight + 0.12f -> leftCol
            state.spatialRight > state.spatialLeft + 0.12f -> rightCol
            else -> centerCol
        }
        drawPath(
            path = crestPath,
            brush = Brush.radialGradient(
                0.56f to col.copy(alpha = 0.08f * vis),
                0.86f to col.copy(alpha = 0.42f * vis),
                1.00f to lerp(col, Color.White, 0.45f).copy(alpha = 0.62f * vis),
                center = Offset(cx, cy),
                radius = rBase + maxHeightPx,
            ),
            blendMode = BlendMode.Screen,
        )
        drawPath(
            path = crestPath,
            color = lerp(col, Color.White, 0.55f).copy(alpha = 0.68f * vis),
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )
        return
    }

    val count = ReactiveVisualizerState.BASS_WAVE_POINTS
    val safeCorner = cornerPx.coerceIn(0f, min(w, h) * 0.42f)
    val inset = maxOf(safeCorner + 1.5.dp.toPx(), 3.dp.toPx()).coerceAtMost(min(w, h) * 0.44f)
    val spanX = (w - inset * 2f).coerceAtLeast(16f)
    val spanY = (h - inset * 2f).coerceAtLeast(16f)
    val minEndBurialPx = 4.5.dp.toPx()
    val tuck = (minEndBurialPx + 5.dp.toPx()).coerceAtMost(min(w, h) * 0.28f)

    // 4면 독립 스테레오 색상: 0(상)=중앙, 1(우)=오른쪽, 2(하)=중앙, 3(좌)=왼쪽
    for (side in 0..3) {
        val wave = state.spatialSideWave[side]
        var peak = 0f
        for (v in wave) if (v > peak) peak = v
        if (peak <= 0.015f) continue

        val isHorizontal = side == 0 || side == 2
        val span = if (isHorizontal) spanX else spanY
        val reach = if (side == 2) maxHeightPx * 0.82f else maxHeightPx

        fillSideWaveCoords(
            side = side,
            heights = wave,
            count = count,
            inset = inset,
            span = span,
            w = w,
            h = h,
            reach = reach,
            offsetPx = 0f,
            minEndBurialPx = minEndBurialPx,
            ptX = ptX,
            ptY = ptY,
        )
        buildOpenSideSolidPaths(
            side = side,
            ptX = ptX,
            ptY = ptY,
            count = count,
            inset = inset,
            w = w,
            h = h,
            tuck = tuck,
            solidOut = fillPath,
            crestOut = crestPath,
        )

        val sideColor = when (side) {
            1 -> rightCol
            3 -> leftCol
            else -> centerCol
        }
        val crestColor = lerp(sideColor, Color.White, 0.48f)
        val bodyAlpha = (0.34f * vis).coerceIn(0f, 0.46f)
        val crestAlpha = (0.72f * vis).coerceIn(0f, 0.78f)
        val extent = (maxHeightPx * peak * 1.05f).coerceAtLeast(10.dp.toPx())

        val brush = when (side) {
            0 -> Brush.verticalGradient(
                listOf(crestColor.copy(alpha = bodyAlpha), sideColor.copy(alpha = bodyAlpha * 0.35f)),
                startY = -extent,
                endY = 2.dp.toPx(),
            )
            1 -> Brush.horizontalGradient(
                listOf(sideColor.copy(alpha = bodyAlpha * 0.35f), crestColor.copy(alpha = bodyAlpha)),
                startX = w - 2.dp.toPx(),
                endX = w + extent,
            )
            2 -> Brush.verticalGradient(
                listOf(sideColor.copy(alpha = bodyAlpha * 0.35f), crestColor.copy(alpha = bodyAlpha)),
                startY = h - 2.dp.toPx(),
                endY = h + extent,
            )
            else -> Brush.horizontalGradient(
                listOf(crestColor.copy(alpha = bodyAlpha), sideColor.copy(alpha = bodyAlpha * 0.35f)),
                startX = -extent,
                endX = 2.dp.toPx(),
            )
        }

        drawPath(path = fillPath, brush = brush, blendMode = BlendMode.Screen)
        drawPath(
            path = crestPath,
            color = crestColor.copy(alpha = crestAlpha),
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )
    }
}

private fun buildClosedCatmullRomPath(path: Path, ptX: FloatArray, ptY: FloatArray, count: Int) {
    path.rewind()
    path.moveTo(ptX[0], ptY[0])
    for (i in 0 until count) {
        val p0 = (i - 1 + count) % count
        val p1 = i
        val p2 = (i + 1) % count
        val p3 = (i + 2) % count
        val c1x = ptX[p1] + (ptX[p2] - ptX[p0]) / 6f
        val c1y = ptY[p1] + (ptY[p2] - ptY[p0]) / 6f
        val c2x = ptX[p2] - (ptX[p3] - ptX[p1]) / 6f
        val c2y = ptY[p2] - (ptY[p3] - ptY[p1]) / 6f
        path.cubicTo(c1x, c1y, c2x, c2y, ptX[p2], ptY[p2])
    }
    path.close()
}

// ---------------------------------------------------------------------------- 원형 / 둥근 사각형 정밀 외곽선 샘플러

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
