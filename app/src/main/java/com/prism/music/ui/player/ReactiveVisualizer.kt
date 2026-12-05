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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

// ---------------------------------------------------------------------------- 앨범 아트 3색 오로라 팔레트

@Immutable
internal data class AlbumThreeColors(val c0: Color, val c1: Color, val c2: Color)

private val albumThreeCache = object : LinkedHashMap<String, AlbumThreeColors>(0, 0.75f, true) {
    override fun removeEldestEntry(eldest: Map.Entry<String, AlbumThreeColors>) = size > 64
}

private fun tuneAuroraColor(rgb: Int, minLight: Float = 0.34f, maxLight: Float = 0.62f): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(rgb, hsl)
    hsl[1] = (hsl[1] * 1.18f).coerceIn(0.32f, 0.94f)
    hsl[2] = hsl[2].coerceIn(minLight, maxLight)
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun shiftHue(color: Color, degrees: Float, lightDelta: Float = 0f): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[0] = (hsl[0] + degrees + 360f) % 360f
    hsl[1] = hsl[1].coerceIn(0.40f, 0.90f)
    hsl[2] = (hsl[2] + lightDelta).coerceIn(0.30f, 0.65f)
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
            c0 = fallbackAccent,
            c1 = shiftHue(fallbackAccent, 38f, -0.05f),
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
                        kotlin.math.sqrt(sw.population.toFloat()) * (0.28f + hsl[1]) * lightWeight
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
                val c0 = tuneAuroraColor(first, 0.38f, 0.62f)
                val c1 = second?.let { tuneAuroraColor(it, 0.34f, 0.58f) } ?: shiftHue(c0, 36f, -0.04f)
                val c2 = third?.let { tuneAuroraColor(it, 0.32f, 0.56f) } ?: shiftHue(c0, -40f, -0.06f)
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

internal class ShockwaveSlot {
    var active: Boolean = false
    var progress: Float = 0f
    var strength: Float = 0f
}

internal class BokehParticle(
    var x: Float,
    var y: Float,
    val radiusFrac: Float,
    val speedY: Float,
    val driftX: Float,
    val phase: Float,
    val colorSlot: Int,
)

/**
 * 120fps 비주얼라이저 실시간 상태 (Draw Phase 전용 읽기 -> 매 프레임 리컴포지션 0회).
 * - [frameTick]은 오직 `graphicsLayer { ... }`와 `Canvas { ... }` 내부에서만 읽습니다.
 */
internal class ReactiveVisualizerState {
    val frameTick = mutableLongStateOf(0L)
    val frame = ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT)

    // 공통 시간·페이즈
    var auroraTimeSec: Float = 0f
    var silkPhase: Float = 0f

    // 멜로디 모드 (Melody / Bloom) 물리 상태
    var melodyBreath: Float = 0f
    var melodyHaloRms: Float = 0f
    var melodyShimmer: Float = 0f
    val bokeh: Array<BokehParticle> = Array(10) { i ->
        val seed = (i * 0.6180339887f) % 1f
        val seed2 = ((i * 0.3819660113f) + 0.17f) % 1f
        BokehParticle(
            x = (0.08f + seed * 0.84f),
            y = (0.06f + seed2 * 0.82f),
            radiusFrac = 0.012f + (i % 4) * 0.0065f,
            speedY = 0.014f + (i % 3) * 0.008f,
            driftX = 0.018f + (i % 5) * 0.005f,
            phase = i * 1.15f,
            colorSlot = i % 4,
        )
    }

    // 베이스 모드 (Bass / Pulse) 물리 상태
    var bassBounce: Float = 0f
    var bassBackdropPulse: Float = 0f
    var kickImpulse: Float = 0f
    var shakeXDp: Float = 0f
    var shakeYDp: Float = 0f
    var rotationDeg: Float = 0f
    var chromaPx: Float = 0f

    private var prevBass: Float = 0f
    private var kickDir: Float = 1f
    private var kickAngle: Float = 0f
    private var kickCooldownSec: Float = 0f
    private var shockCooldownSec: Float = 0f

    val shockwaves: Array<ShockwaveSlot> = Array(3) { ShockwaveSlot() }
    private var shockCursor: Int = 0

    // API 33+ AGSL 셰이더 캐시 (인스턴스당 1회 생성, API < 33에서는 null)
    val melodyShader: MelodyAuroraShader? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) MelodyAuroraShader() else null
    val bassShader: BassPulseBackdropShader? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) BassPulseBackdropShader() else null
    val chromaEffect: BassChromaEffect? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) BassChromaEffect() else null

    fun resetToRest() {
        frame.clear()
        melodyBreath = 0f
        melodyHaloRms = 0f
        melodyShimmer = 0f
        bassBounce = 0f
        bassBackdropPulse = 0f
        kickImpulse = 0f
        shakeXDp = 0f
        shakeYDp = 0f
        rotationDeg = 0f
        chromaPx = 0f
        prevBass = 0f
        kickCooldownSec = 0f
        shockCooldownSec = 0f
        for (sw in shockwaves) {
            sw.active = false
            sw.progress = 0f
            sw.strength = 0f
        }
        frameTick.longValue++
    }

    fun stepPhysics(dtSec: Float, style: VisualizerStyle) {
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        val bass = frame.bassImpact
        val midHigh = frame.midHighEnergy
        val rms = frame.rmsEnergy

        when (style) {
            VisualizerStyle.MELODY -> {
                // 절제된 표지 호흡(1.00 -> 1.03) + 부드러운 후광(Halo)
                val breathAlpha = 1f - exp((-dt / 0.055f).toDouble()).toFloat()
                melodyBreath += (bass - melodyBreath) * breathAlpha
                val rmsAlpha = 1f - exp((-dt / 0.18f).toDouble()).toFloat()
                melodyHaloRms += (rms - melodyHaloRms) * rmsAlpha
                val shimmerAlpha = 1f - exp((-dt / 0.075f).toDouble()).toFloat()
                melodyShimmer += (midHigh - melodyShimmer) * shimmerAlpha

                auroraTimeSec += dt * (0.80f + rms * 0.65f)
                silkPhase += dt * (1.25f + midHigh * 2.15f + bass * 0.60f)

                // 미세 빛 입자 보케 10개 저속 부유
                for (b in bokeh) {
                    b.y -= b.speedY * dt * (0.75f + rms * 0.75f)
                    if (b.y < -0.04f) b.y = 1.04f
                }

                // 멜로디 모드에서는 쉐이크/회전/색수차 완전 비활성
                kickImpulse = 0f
                shakeXDp = 0f
                shakeYDp = 0f
                rotationDeg = 0f
                chromaPx = 0f
                bassBounce = 0f
                bassBackdropPulse = 0f
            }

            VisualizerStyle.BASS -> {
                // bassImpact.pow(1.8f) 비선형 탄력 바운스 (1.00 -> 1.07)
                val targetBounce = bass.pow(1.8f)
                val bounceAlpha = if (targetBounce >= bassBounce) 1f else 1f - exp((-dt / 0.065f).toDouble()).toFloat()
                bassBounce += (targetBounce - bassBounce) * bounceAlpha

                val targetPulse = bass.pow(1.35f)
                val pulseAlpha = if (targetPulse >= bassBackdropPulse) 1f else 1f - exp((-dt / 0.085f).toDouble()).toFloat()
                bassBackdropPulse += (targetPulse - bassBackdropPulse) * pulseAlpha

                // 강한 킥(임계치 0.75 이상)에서만 짧은 미세 쉐이크(±2~3dp), 미세 회전(±0.8°), 쇼크웨이브, 색수차 발동
                kickCooldownSec = (kickCooldownSec - dt).coerceAtLeast(0f)
                shockCooldownSec = (shockCooldownSec - dt).coerceAtLeast(0f)
                val isHardKick = bass >= HARD_KICK_THRESHOLD && (prevBass < HARD_KICK_THRESHOLD || kickCooldownSec <= 0f)
                if (isHardKick) {
                    val over = ((bass - HARD_KICK_THRESHOLD) / (1f - HARD_KICK_THRESHOLD)).coerceIn(0f, 1f)
                    kickImpulse = (0.72f + 0.28f * over).coerceAtLeast(kickImpulse)
                    kickDir = -kickDir
                    kickAngle += 2.39996f // 황금각으로 매 타격 미세 방향 변화
                    kickCooldownSec = 0.115f

                    if (shockCooldownSec <= 0f) {
                        val slot = shockwaves[shockCursor % shockwaves.size]
                        shockCursor++
                        slot.active = true
                        slot.progress = 0f
                        slot.strength = 0.75f + 0.25f * over
                        shockCooldownSec = 0.15f
                    }
                }

                if (kickImpulse > 0.008f) {
                    // 아주 짧은 감쇠(~75ms 내 완료)로 미세 쉐이크·회전·색수차 적용
                    kickImpulse *= exp((-dt / 0.032f).toDouble()).toFloat()
                    val osc = sin(kickImpulse * 14f)
                    shakeXDp = 2.6f * kickImpulse * kickDir * cos(kickAngle)
                    shakeYDp = 2.2f * kickImpulse * sin(kickAngle) * (0.6f + 0.4f * osc)
                    rotationDeg = 0.8f * kickImpulse * kickDir
                    chromaPx = 1.9f * kickImpulse
                } else {
                    kickImpulse = 0f
                    shakeXDp = 0f
                    shakeYDp = 0f
                    rotationDeg = 0f
                    chromaPx = 0f
                }

                for (sw in shockwaves) {
                    if (!sw.active) continue
                    sw.progress += dt / 0.44f
                    if (sw.progress >= 1f) {
                        sw.active = false
                        sw.progress = 0f
                    }
                }
            }

            VisualizerStyle.OFF -> {}
        }

        prevBass = bass
        frameTick.longValue++
    }

    companion object {
        const val HARD_KICK_THRESHOLD = 0.75f
    }
}

/**
 * 실시간 오디오 반응형 비주얼라이저 120fps 생명주기 및 박자 자동 싱크 컨트롤러.
 * - `ExoPlayer.currentPosition`을 프레임 간 시간 보간(`withFrameNanos`, `rememberLyricClock`과 동일 방식)하여
 *   [ReactiveAudioEngine] 타임스탬프 링 버퍼에서 정확한 박자의 FFT 프레임을 꺼냅니다.
 * - `Off`, 미니 플레이어 축소, 시트 덮임, 가사/대기열 열림, 비디오 모드, 백그라운드/화면 꺼짐 시 즉시 FFT·렌더링 중단.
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

    val active = visible && isPlaying && lifecycleStarted
    val state = remember { ReactiveVisualizerState() }

    // 1. 백그라운드 FFT 엔진 획득/즉시 해제 (비활성 시 CPU 0%)
    DisposableEffect(active) {
        if (active) {
            ReactiveAudioEngine.acquire()
            onDispose { ReactiveAudioEngine.release() }
        } else {
            state.resetToRest()
            onDispose { }
        }
    }

    // 2. Android 15+(API 35+) 120Hz 패널 프레임레이트 요청 (일시정지/숨김 시 즉시 원복)
    DisposableEffect(active) {
        if (active && Build.VERSION.SDK_INT >= 35) {
            val before = view.requestedFrameRate
            view.requestedFrameRate = 120f
            onDispose { view.requestedFrameRate = before }
        } else {
            onDispose { }
        }
    }

    // 3. 120fps 프레임 루프: ExoPlayer.currentPosition 프레임 간 보간 + 타임스탬프 FFT 자동 동기화
    val jumps by pc.jumps.collectAsState()
    LaunchedEffect(active, style, songId, jumps) {
        if (!active) {
            state.resetToRest()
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
                    dtSec = 1f / 120f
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

                val matched = ReactiveAudioEngine.sampleAt(shownPosMs.toLong(), mediaIdHash, state.frame)
                if (!matched) {
                    state.frame.decay(dtSec)
                }
                state.stepPhysics(dtSec, style)
            }
        }
    }

    return state
}

// ---------------------------------------------------------------------------- 배경 블러/오로라/펄스 & 가독성 스크림

/**
 * 일반 재생 화면 배경 블러 레이어 (Draw Phase 전용).
 * - 멜로디 모드: 앨범 아트 3색 큰 오로라 블롭 유영 + 사비 구간(rmsEnergy) 채도·밝기 Bloom + 보케 입자 10개.
 * - 베이스 모드: 명도를 살짝 낮춘 고대비 딥 톤 배경 + bassImpact 중앙→외곽 고속 강조색 펄스 블러.
 * - API 33+ 경량 AGSL(RuntimeShader) 사용 + API 26~32 완전한 Canvas 폴백.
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
        // Draw Phase에서만 frameTick 읽기 -> Compose 리컴포지션 0회
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val vis = visibility().coerceIn(0f, 1f)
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
        // API 26~32 폴백: 앨범 아트 3색 + 강조색 대형 오로라 블롭 유영 + 사비 Bloom
        val minSide = min(size.width, size.height)
        val spread = 1f + rms * 0.28f + bass * 0.08f
        val bloomAlpha = (0.34f + rms * 0.36f) * vis

        val cx0 = size.width * (0.5f + sin(t * 0.22f) * 0.28f)
        val cy0 = size.height * (0.32f + cos(t * 0.16f) * 0.16f)
        val r0 = minSide * 0.72f * spread
        drawCircle(
            Brush.radialGradient(listOf(albumColors.c0.copy(alpha = bloomAlpha), Color.Transparent), Offset(cx0, cy0), r0),
            radius = r0,
            center = Offset(cx0, cy0),
            blendMode = BlendMode.Screen,
        )

        val cx1 = size.width * (0.5f + cos(t * 0.19f + 1.8f) * 0.30f)
        val cy1 = size.height * (0.48f + sin(t * 0.14f + 1.1f) * 0.18f)
        val r1 = minSide * 0.68f * spread
        drawCircle(
            Brush.radialGradient(listOf(albumColors.c1.copy(alpha = bloomAlpha * 0.90f), Color.Transparent), Offset(cx1, cy1), r1),
            radius = r1,
            center = Offset(cx1, cy1),
            blendMode = BlendMode.Screen,
        )

        val cx2 = size.width * (0.5f + sin(t * 0.15f + 4.1f) * 0.26f)
        val cy2 = size.height * (0.64f + cos(t * 0.20f + 2.5f) * 0.16f)
        val r2 = minSide * 0.74f * spread
        drawCircle(
            Brush.radialGradient(listOf(albumColors.c2.copy(alpha = bloomAlpha * 0.80f), Color.Transparent), Offset(cx2, cy2), r2),
            radius = r2,
            center = Offset(cx2, cy2),
            blendMode = BlendMode.Screen,
        )

        val cxA = size.width * (0.5f + cos(t * 0.13f + 0.7f) * 0.18f)
        val cyA = size.height * (0.38f + sin(t * 0.18f + 3.0f) * 0.12f)
        val rA = minSide * 0.54f * (0.95f + midHigh * 0.22f)
        drawCircle(
            Brush.radialGradient(listOf(accent.copy(alpha = (0.18f + rms * 0.22f + midHigh * 0.10f) * vis), Color.Transparent), Offset(cxA, cyA), rA),
            radius = rA,
            center = Offset(cxA, cyA),
            blendMode = BlendMode.Screen,
        )
    }

    // 미세한 빛 입자 보케 10개 (midHighEnergy & rmsEnergy에 은은하게 반짝임)
    val minSide = min(size.width, size.height)
    for (p in state.bokeh) {
        val twinkle = 0.55f + 0.45f * sin(t * 1.4f + p.phase)
        val alpha = (0.06f + 0.14f * rms + 0.12f * midHigh) * twinkle * vis
        if (alpha <= 0.01f) continue
        val px = (p.x + sin(t * 0.35f + p.phase) * p.driftX) * size.width
        val py = p.y * size.height
        val rad = minSide * p.radiusFrac * (0.9f + 0.4f * rms)
        val col = when (p.colorSlot) {
            0 -> accent
            1 -> lerp(accent, Color.White, 0.35f)
            2 -> albumColors.c0
            else -> albumColors.c1
        }
        drawCircle(
            Brush.radialGradient(listOf(col.copy(alpha = alpha), Color.Transparent), Offset(px, py), rad * 2.2f),
            radius = rad * 2.2f,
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
    val cx = size.width * 0.5f
    val cy = size.height * coverCenterYFraction

    val shader = state.bassShader
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
        drawRect(
            brush = shader.brush(
                width = size.width,
                height = size.height,
                centerX = cx,
                centerY = cy,
                bass = bass,
                midHigh = midHigh,
                accent = accent,
                alpha = vis,
            ),
        )
    } else {
        // API 26~32 폴백: 고대비 딥 톤 암전 베일 + 중앙→외곽 고속 강조색 블러 펄스
        drawRect(Color.Black.copy(alpha = (0.44f - bass * 0.08f) * vis))
        val minSide = min(size.width, size.height)
        val pulseR = minSide * (0.34f + bass * 0.72f)
        drawCircle(
            Brush.radialGradient(
                0f to accent.copy(alpha = (0.18f + bass * 0.52f) * vis),
                0.55f to accent.copy(alpha = (0.06f + bass * 0.24f) * vis),
                1f to Color.Transparent,
                center = Offset(cx, cy),
                radius = pulseR,
            ),
            radius = pulseR,
            center = Offset(cx, cy),
            blendMode = BlendMode.Screen,
        )
        if (bass > 0.12f) {
            val ringR = minSide * (0.24f + bass * 0.52f)
            drawCircle(
                color = accent.copy(alpha = (bass * 0.24f) * vis),
                radius = ringR,
                center = Offset(cx, cy),
                style = Stroke(width = minSide * 0.06f),
                blendMode = BlendMode.Screen,
            )
        }
    }
}

/**
 * 밝은 앨범 커버나 강한 비주얼라이저 블룸에서도 하단 제목·시크바·재생 컨트롤이 또렷하도록 유지하는 옅은 다크 스크림.
 */
@Composable
internal fun ReactiveControlLegibilityScrim(
    enabled: Boolean,
    inkLight: Boolean,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
) {
    if (!enabled || inkLight) return
    Box(
        modifier
            .fillMaxSize()
            .drawBehind {
                val vis = visibility().coerceIn(0f, 1f)
                if (vis <= 0.01f) return@drawBehind
                drawRect(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.44f to Color.Transparent,
                        0.66f to Color.Black.copy(alpha = 0.26f * vis),
                        0.84f to Color.Black.copy(alpha = 0.44f * vis),
                        1.0f to Color.Black.copy(alpha = 0.58f * vis),
                    ),
                )
            },
    )
}

// ---------------------------------------------------------------------------- 표지 변형 (graphicsLayer 전용)

/**
 * 앨범 표지 외곽 컨테이너 `graphicsLayer` 변형 (`renderEffect` 미적용 -> 외곽 스펙트럼/쇼크웨이브 클리핑 없음):
 * - 멜로디 모드: 쉐이크·회전 없이 `bassImpact`에 맞춘 절제된 호흡(`scale 1.00 -> 1.03`).
 * - 베이스 모드: `bassImpact.pow(1.8f)` 탄력 바운스(`1.00 -> 1.07`) + 강한 킥(>= 0.75) 미세 쉐이크(`±2~3dp`)·미세 회전(`±0.8°`).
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
        // Draw/Layer Phase에서만 frameTick 읽기
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        when (style) {
            VisualizerStyle.MELODY -> {
                extraScale = 1f + 0.03f * state.melodyBreath * vis
            }
            VisualizerStyle.BASS -> {
                extraScale = 1f + 0.07f * state.bassBounce * vis
                if (state.kickImpulse > 0.008f) {
                    shakeX = state.shakeXDp.dp.toPx() * vis
                    shakeY = state.shakeYDp.dp.toPx() * vis
                    rotZ = state.rotationDeg * vis
                }
            }
            VisualizerStyle.OFF -> {}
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
 * 표지 클립 내부에만 적용하므로 바깥쪽 캡슐 바·쇼크웨이브가 잘리지 않습니다.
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
        val vis = visibility().coerceIn(0f, 1f)
        val chroma = state.chromaEffect
        renderEffect = if (vis > 0.01f && chroma != null && state.kickImpulse > 0.008f && state.chromaPx > 0.08f) {
            chroma.renderEffectOrNull(size.width, size.height, state.chromaPx * vis)
        } else {
            null
        }
    }
}

// ---------------------------------------------------------------------------- 표지 외곽 스펙트럼 (Halo + Silk Wave / Capsule Bars + Shockwave)

/**
 * 표지 뒤쪽 외곽 반응형 비주얼라이저 (Canvas Draw Phase 전용, Zero Recomposition).
 * - [maxOutwardPx]: 화면 좌우 여백 및 하단 제목 간격을 고려해 클리핑/UI 가림 없이 안전하게 뻗어나갈 최대 반경.
 */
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
    // 사전 할당 경로/좌표 버퍼 (120fps 매 프레임 할당 0)
    val silkPath = remember { Path() }
    val ptX = remember { FloatArray(SILK_SAMPLES) }
    val ptY = remember { FloatArray(SILK_SAMPLES) }
    val sampleOut = remember { FloatArray(4) } // [px, py, nx, ny]

    Canvas(modifier) {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val vis = visibility().coerceIn(0f, 1f)
        if (vis <= 0.005f || size.width <= 1f || size.height <= 1f) return@Canvas

        val safeReach = maxOutwardPx.coerceAtLeast(8.dp.toPx())
        when (style) {
            VisualizerStyle.MELODY -> drawMelodyCoverAura(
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
            VisualizerStyle.BASS -> drawBassCoverAura(
                state = state,
                accent = accent,
                round = round,
                cornerPx = cornerPx,
                safeReach = safeReach,
                vis = vis,
                sampleOut = sampleOut,
            )
            VisualizerStyle.OFF -> {}
        }
    }
}

private const val SILK_SAMPLES = 48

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

    // 1. rmsEnergy에 따라 표지 뒤쪽으로 부드럽게 퍼지는 컬러 후광(Halo) — 부유감
    val haloRadius = halfMin + safeReach * (1.25f + rms * 1.15f)
    val haloColor = lerp(accent, albumTint, 0.25f)
    val haloAlpha = (0.16f + rms * 0.34f + bass * 0.08f) * vis
    drawCircle(
        Brush.radialGradient(
            0.42f to haloColor.copy(alpha = haloAlpha),
            0.74f to accent.copy(alpha = haloAlpha * 0.45f),
            1.0f to Color.Transparent,
            center = Offset(cx, cy),
            radius = haloRadius,
        ),
        radius = haloRadius,
        center = Offset(cx, cy),
        blendMode = BlendMode.Screen,
    )

    // 2. 3겹 반투명 얇은 베지어 곡선 파동(Silk Wave)
    //    - bassImpact -> 파동 진폭
    //    - midHighEnergy -> 파동 잔물결 및 반짝임
    val baseGap = min(safeReach * 0.16f, 4.dp.toPx())
    val maxAmp = (safeReach - baseGap).coerceAtLeast(4.dp.toPx())
    val highlightAccent = lerp(accent, Color.White, 0.38f)

    for (layer in 2 downTo 0) {
        val layerFrac = layer / 2f // 0 = 안쪽 주파동, 2 = 바깥쪽 여운 파동
        val layerOffset = baseGap + layer * min(safeReach * 0.14f, 3.5.dp.toPx())
        val layerPhase = phase * (1f + layer * 0.22f) + layer * 2.094f
        val layerAmp = maxAmp * (0.28f + bass * 0.52f) * (1f - layerFrac * 0.20f)
        val rippleAmp = maxAmp * (0.06f + midHigh * 0.28f) * (0.75f + layerFrac * 0.25f)

        for (i in 0 until SILK_SAMPLES) {
            val u = i.toFloat() / SILK_SAMPLES
            contourPointAndNormal(u, size.width, size.height, round, cornerPx, sampleOut)
            val px = sampleOut[0]
            val py = sampleOut[1]
            val nx = sampleOut[2]
            val ny = sampleOut[3]

            // 좌우 대칭 스펙트럼 인덱스 매핑
            val sym = if (u <= 0.5f) u * 2f else (1f - u) * 2f
            val bIdx = (sym * (bands.size - 1)).toInt().coerceIn(0, bands.size - 1)
            val bandVal = bands[bIdx]

            val angle = u * (2.0 * PI).toFloat()
            val macroWave = sin(angle * (3f + layer) + layerPhase) * 0.5f + 0.5f
            val microRipple = sin(angle * (9f + layer * 3f) - layerPhase * 1.65f) * rippleAmp
            val bandLift = bandVal * maxAmp * (0.22f + bass * 0.30f)

            // 하단 경계(ny > 0.45)에서는 제목을 가리지 않도록 돌출을 부드럽게 억제
            val bottomSoft = if (ny > 0.35f) 1f - ((ny - 0.35f) / 0.65f) * 0.35f else 1f
            val outward = ((layerOffset + macroWave * layerAmp + bandLift + microRipple) * bottomSoft)
                .coerceIn(1.5.dp.toPx(), safeReach)

            ptX[i] = px + nx * outward
            ptY[i] = py + ny * outward
        }

        // 닫힌 Catmull-Rom -> Cubic Bezier 스플라인 구성 (부드러운 실크 곡선)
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

        val shimmer = 0.72f + 0.28f * midHigh
        val strokeColor = when (layer) {
            0 -> lerp(accent, highlightAccent, midHigh * 0.55f)
            1 -> accent
            else -> lerp(accent, albumTint, 0.35f)
        }
        val strokeAlpha = (when (layer) {
            0 -> 0.56f
            1 -> 0.34f
            else -> 0.20f
        } * shimmer * vis).coerceIn(0f, 0.85f)

        val widthPx = (if (layer == 0) 2.0f + midHigh * 0.9f else if (layer == 1) 1.5f else 1.2f).dp.toPx()

        // 안쪽 주 파동에 은은한 광채 글로우 패스 추가
        if (layer == 0) {
            drawPath(
                path = silkPath,
                color = accent.copy(alpha = (0.18f + midHigh * 0.20f) * vis),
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

private fun DrawScope.drawBassCoverAura(
    state: ReactiveVisualizerState,
    accent: Color,
    round: Boolean,
    cornerPx: Float,
    safeReach: Float,
    vis: Float,
    sampleOut: FloatArray,
) {
    val bands = state.frame.bands
    val bass = state.bassBounce
    val barCount = bands.size // 40개 좌우 대칭 캡슐 바
    val baseGap = min(safeReach * 0.16f, 4.dp.toPx())
    val maxBarLen = (safeReach - baseGap).coerceAtLeast(4.dp.toPx())
    val minBarLen = min(maxBarLen * 0.14f, 2.5.dp.toPx())

    val glowStroke = 5.5.dp.toPx()
    val coreStroke = 2.2.dp.toPx()
    val hotAccent = lerp(accent, Color.White, 0.42f)

    // 1. 강한 킥 타격 시 표지 바깥으로 퍼지며 페이드아웃되는 얇은 반투명 빛의 링(Shockwave)
    for (sw in state.shockwaves) {
        if (!sw.active) continue
        val easeOut = 1f - (1f - sw.progress).pow(2.4f)
        val fade = (1f - sw.progress).pow(1.7f) * sw.strength * vis
        if (fade <= 0.01f) continue
        val expand = baseGap + easeOut * safeReach * 1.45f
        val ringStroke = (2.6f - 1.4f * easeOut).coerceAtLeast(0.8f).dp.toPx()
        val glowRingStroke = ringStroke * 3.0f
        if (round) {
            val r = min(size.width, size.height) * 0.5f + expand
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            drawCircle(
                color = accent.copy(alpha = fade * 0.24f),
                radius = r,
                center = center,
                style = Stroke(width = glowRingStroke),
                blendMode = BlendMode.Screen,
            )
            drawCircle(
                color = hotAccent.copy(alpha = fade * 0.68f),
                radius = r,
                center = center,
                style = Stroke(width = ringStroke),
                blendMode = BlendMode.Screen,
            )
        } else {
            val cr = CornerRadius(cornerPx + expand)
            val topLeft = Offset(-expand, -expand)
            val rectSize = Size(size.width + expand * 2f, size.height + expand * 2f)
            drawRoundRect(
                color = accent.copy(alpha = fade * 0.24f),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = cr,
                style = Stroke(width = glowRingStroke),
                blendMode = BlendMode.Screen,
            )
            drawRoundRect(
                color = hotAccent.copy(alpha = fade * 0.68f),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = cr,
                style = Stroke(width = ringStroke),
                blendMode = BlendMode.Screen,
            )
        }
    }

    // API 32 이하 강한 킥 순간 은은한 외곽 림 플래시 폴백
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && state.kickImpulse > 0.10f) {
        val rimAlpha = (state.kickImpulse * 0.45f * vis).coerceIn(0f, 0.55f)
        if (round) {
            drawCircle(
                color = hotAccent.copy(alpha = rimAlpha),
                radius = min(size.width, size.height) * 0.5f + 1.5.dp.toPx(),
                center = Offset(size.width * 0.5f, size.height * 0.5f),
                style = Stroke(width = 2.dp.toPx()),
                blendMode = BlendMode.Screen,
            )
        } else {
            val g = 1.5.dp.toPx()
            drawRoundRect(
                color = hotAccent.copy(alpha = rimAlpha),
                topLeft = Offset(-g, -g),
                size = Size(size.width + g * 2f, size.height + g * 2f),
                cornerRadius = CornerRadius(cornerPx + g),
                style = Stroke(width = 2.dp.toPx()),
                blendMode = BlendMode.Screen,
            )
        }
    }

    // 2. 좌우 대칭 얇은 캡슐 바 (StrokeCap.Round + 은은한 외곽 글로우)
    val halfBars = barCount / 2
    for (i in 0 until barCount) {
        val u = (i + 0.5f) / barCount
        contourPointAndNormal(u, size.width, size.height, round, cornerPx, sampleOut)
        val px = sampleOut[0]
        val py = sampleOut[1]
        val nx = sampleOut[2]
        val ny = sampleOut[3]

        // 좌우 완벽 대칭 매핑 (상단 중앙 -> 좌/우 -> 하단 중앙)
        val symIdx = if (i < halfBars) i else (barCount - 1 - i)
        val bandIdx = (symIdx * 2).coerceIn(0, bands.size - 1)
        val energy = (bands[bandIdx] * 0.78f + bands[(bandIdx + 1).coerceAtMost(bands.size - 1)] * 0.22f)
        val boosted = (energy.pow(1.2f) * (0.72f + bass * 0.55f)).coerceIn(0f, 1f)

        // 하단 제목 침범 방지를 위해 하향 법선 구간은 바 길이를 완만히 억제
        val bottomSoft = if (ny > 0.35f) 1f - ((ny - 0.35f) / 0.65f) * 0.38f else 1f
        val barLen = (minBarLen + boosted * (maxBarLen - minBarLen)) * bottomSoft

        val sx = px + nx * baseGap
        val sy = py + ny * baseGap
        val ex = sx + nx * barLen
        val ey = sy + ny * barLen

        val start = Offset(sx, sy)
        val end = Offset(ex, ey)

        // Pass 1: 은은한 외곽 글로우
        drawLine(
            color = accent.copy(alpha = (0.14f + boosted * 0.26f) * vis),
            start = start,
            end = end,
            strokeWidth = glowStroke,
            cap = StrokeCap.Round,
            blendMode = BlendMode.Screen,
        )
        // Pass 2: 선명한 캡슐 코어
        val barColor = if (boosted > 0.72f) lerp(accent, hotAccent, (boosted - 0.72f) / 0.28f) else accent
        drawLine(
            color = barColor.copy(alpha = (0.58f + boosted * 0.38f) * vis),
            start = start,
            end = end,
            strokeWidth = coreStroke,
            cap = StrokeCap.Round,
        )
    }
}

// ---------------------------------------------------------------------------- 원형 / 둥근 사각형 정밀 외곽선 샘플러

/**
 * 정규화 둘레 좌표 [u] ∈ [0, 1) (12시 정중앙에서 시계 방향)에 대해
 * 외곽선 점 `(px, py)`와 단위 외향 법선 `(nx, ny)`를 [out]에 기록합니다.
 */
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

    // 1) 상단 오른쪽 절반 (12시 -> 우상 코너 시작)
    if (d <= halfTop) {
        out[0] = cx + d; out[1] = 0f; out[2] = 0f; out[3] = -1f
        return
    }
    d -= halfTop

    // 2) 우상단 코너 호 (-90° -> 0°)
    if (d <= arcLen && r > 0f) {
        val a = -0.5f * PI.toFloat() + (d / arcLen) * (0.5f * PI.toFloat())
        val nx = cos(a); val ny = sin(a)
        out[0] = (w - r) + nx * r; out[1] = r + ny * r; out[2] = nx; out[3] = ny
        return
    }
    d -= arcLen

    // 3) 오른쪽 변 (위 -> 아래)
    if (d <= straightH) {
        out[0] = w; out[1] = r + d; out[2] = 1f; out[3] = 0f
        return
    }
    d -= straightH

    // 4) 우하단 코너 호 (0° -> 90°)
    if (d <= arcLen && r > 0f) {
        val a = (d / arcLen) * (0.5f * PI.toFloat())
        val nx = cos(a); val ny = sin(a)
        out[0] = (w - r) + nx * r; out[1] = (h - r) + ny * r; out[2] = nx; out[3] = ny
        return
    }
    d -= arcLen

    // 5) 하단 변 (오른쪽 -> 왼쪽)
    if (d <= straightW) {
        out[0] = (w - r) - d; out[1] = h; out[2] = 0f; out[3] = 1f
        return
    }
    d -= straightW

    // 6) 좌하단 코너 호 (90° -> 180°)
    if (d <= arcLen && r > 0f) {
        val a = 0.5f * PI.toFloat() + (d / arcLen) * (0.5f * PI.toFloat())
        val nx = cos(a); val ny = sin(a)
        out[0] = r + nx * r; out[1] = (h - r) + ny * r; out[2] = nx; out[3] = ny
        return
    }
    d -= arcLen

    // 7) 왼쪽 변 (아래 -> 위)
    if (d <= straightH) {
        out[0] = 0f; out[1] = (h - r) - d; out[2] = -1f; out[3] = 0f
        return
    }
    d -= straightH

    // 8) 좌상단 코너 호 (180° -> 270°)
    if (d <= arcLen && r > 0f) {
        val a = PI.toFloat() + (d / arcLen) * (0.5f * PI.toFloat())
        val nx = cos(a); val ny = sin(a)
        out[0] = r + nx * r; out[1] = r + ny * r; out[2] = nx; out[3] = ny
        return
    }
    d -= arcLen

    // 9) 상단 왼쪽 절반 (좌상 코너 끝 -> 12시)
    out[0] = (r + d).coerceAtMost(cx)
    out[1] = 0f
    out[2] = 0f
    out[3] = -1f
}
