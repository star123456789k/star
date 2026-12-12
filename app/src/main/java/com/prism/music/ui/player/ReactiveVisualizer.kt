package com.prism.music.ui.player

import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.LinearGradient as AndroidLinearGradient
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient as AndroidRadialGradient
import android.graphics.RectF as AndroidRectF
import android.graphics.Shader as AndroidShader
import android.os.Build
import android.view.View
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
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
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * View.requestedFrameRate(120f) 참조 카운터 게이트 (API 35+).
 * 비주얼라이저와 분위기 이펙트 레이어가 독립적으로 켜지고 꺼져도 한쪽 해제 시 다른 쪽의 120Hz 요청이 덮어써지지 않습니다.
 */
internal object FrameRate120Gate {
    private class RefState(var count: Int = 0, var baseline: Float = 0f)
    private val owners = WeakHashMap<View, RefState>()

    fun acquire(view: View) {
        if (Build.VERSION.SDK_INT < 35) return
        val st = owners.getOrPut(view) { RefState(0, view.requestedFrameRate) }
        if (st.count == 0) {
            st.baseline = view.requestedFrameRate
            view.requestedFrameRate = 120f
        }
        st.count++
    }

    fun release(view: View) {
        if (Build.VERSION.SDK_INT < 35) return
        val st = owners[view] ?: return
        st.count--
        if (st.count <= 0) {
            view.requestedFrameRate = st.baseline
            owners.remove(view)
        }
    }
}

private inline fun withArgbAlpha(rgbInt: Int, alpha: Float): Int {
    val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return (a shl 24) or (rgbInt and 0x00FFFFFF)
}

/**
 * 120fps 비주얼라이저 제로-할당 네이티브 드로잉 캐시 (Paint · Path · Shader · Contour).
 */
internal class ReactiveDrawCache {
    private fun makeScreenPaint(style: AndroidPaint.Style): AndroidPaint =
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            this.style = style
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                blendMode = AndroidBlendMode.SCREEN
            } else {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            }
        }

    val screenFillPaint: AndroidPaint = makeScreenPaint(AndroidPaint.Style.FILL)
    val screenStrokePaint: AndroidPaint = makeScreenPaint(AndroidPaint.Style.STROKE)
    val srcFillPaint: AndroidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
    }
    val srcStrokePaint: AndroidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.STROKE
        strokeCap = AndroidPaint.Cap.ROUND
        strokeJoin = AndroidPaint.Join.ROUND
    }

    val nativeWavePath: AndroidPath = AndroidPath()
    val nativeFillPath: AndroidPath = AndroidPath()
    val nativeEchoPath: AndroidPath = AndroidPath()
    val tempRect: AndroidRectF = AndroidRectF()

    // 4면 통짜 웨이브 외곽선/노멀 정적 캐시
    var contourW = -1f
    var contourH = -1f
    var contourRound = false
    var contourCorner = -1f
    var contourCount = -1
    val basePx = FloatArray(MAX_PATH_PTS)
    val basePy = FloatArray(MAX_PATH_PTS)
    val rawNx = FloatArray(MAX_PATH_PTS)
    val rawNy = FloatArray(MAX_PATH_PTS)
    val dirX = FloatArray(MAX_PATH_PTS)
    val dirY = FloatArray(MAX_PATH_PTS)
    val midWeight = FloatArray(MAX_PATH_PTS)
    val cornerScale = FloatArray(MAX_PATH_PTS)
    val bottomSoft = FloatArray(MAX_PATH_PTS)
    val bottomSoftClassic = FloatArray(MAX_PATH_PTS)

    fun ensureContour(w: Float, h: Float, round: Boolean, cornerPx: Float, count: Int, sampleOut: FloatArray) {
        if (contourW == w && contourH == h && contourRound == round && contourCorner == cornerPx && contourCount == count) {
            return
        }
        contourW = w
        contourH = h
        contourRound = round
        contourCorner = cornerPx
        contourCount = count
        val cx = w * 0.5f
        val cy = h * 0.5f
        for (i in 0 until count) {
            val u = i.toFloat() / count
            contourPointAndNormal(u, w, h, round, cornerPx, sampleOut)
            val px = sampleOut[0]
            val py = sampleOut[1]
            val nx = sampleOut[2]
            val ny = sampleOut[3]
            basePx[i] = px
            basePy[i] = py
            rawNx[i] = nx
            rawNy[i] = ny

            val dx = px - cx
            val dy = py - cy
            val dist = hypot(dx, dy).coerceAtLeast(1f)
            val ux = dx / dist
            val uy = dy / dist
            val bx = nx * 0.45f + ux * 0.55f
            val by = ny * 0.45f + uy * 0.55f
            val bLen = hypot(bx, by).coerceAtLeast(0.001f)
            val dX = bx / bLen
            val dY = by / bLen
            dirX[i] = dX
            dirY[i] = dY

            val cos2t = ux * ux - uy * uy
            val mw = cos2t * cos2t
            midWeight[i] = mw
            cornerScale[i] = if (round) 1f else (0.70f + 0.30f * mw)
            bottomSoft[i] = if (dY > 0.35f) 1f - ((dY - 0.35f) / 0.65f) * 0.32f else 1f
            bottomSoftClassic[i] = if (ny > 0.35f) 1f - ((ny - 0.35f) / 0.65f) * 0.28f else 1f
        }
    }

    // 정규화 알파 비율 기반 RadialGradient 캐시 (paint.alpha로 매 프레임 투명도 조절 -> 할당 0)
    private val radialKeys = LongArray(4)
    private val radialShaders = arrayOfNulls<AndroidShader>(4)
    private val tmpColors3 = IntArray(3)
    private val tmpStops3 = floatArrayOf(0f, 0.5f, 1f)

    fun radial3(
        slot: Int,
        cx: Float,
        cy: Float,
        radius: Float,
        c0Argb: Int,
        stop1: Float,
        c1Argb: Int,
        c2Argb: Int,
        cxBucket: Int = (cx / 6f).toInt(),
        cyBucket: Int = (cy / 6f).toInt(),
    ): AndroidShader {
        val rSafe = radius.coerceAtLeast(1f)
        val rB = (rSafe / 4f).toInt()
        val sB = (stop1 * 100f).toInt()
        var k = (slot.toLong() + 17L) * -7046029254386353131L
        k = (k xor cxBucket.toLong()) * -7046029254386353131L
        k = (k xor cyBucket.toLong()) * -7046029254386353131L
        k = (k xor rB.toLong()) * -7046029254386353131L
        k = (k xor sB.toLong()) * -7046029254386353131L
        k = (k xor c0Argb.toLong()) * -7046029254386353131L
        k = (k xor c1Argb.toLong()) * -7046029254386353131L
        val existing = radialShaders[slot]
        if (existing != null && radialKeys[slot] == k) return existing
        tmpColors3[0] = c0Argb
        tmpColors3[1] = c1Argb
        tmpColors3[2] = c2Argb and 0x00FFFFFF
        tmpStops3[0] = 0f
        tmpStops3[1] = stop1
        tmpStops3[2] = 1f
        val created = AndroidRadialGradient(cx, cy, rSafe, tmpColors3.clone(), tmpStops3.clone(), AndroidShader.TileMode.CLAMP)
        radialKeys[slot] = k
        radialShaders[slot] = created
        return created
    }

    // 4면 통짜 스펙트럼 LinearGradient 캐시 (paint.alpha로 가시성 조절)
    private val sideKeys = LongArray(4)
    private val sideShaders = arrayOfNulls<AndroidShader>(4)

    fun bassSideGradient(
        side: Int,
        w: Float,
        h: Float,
        gradReach: Float,
        edgeInsetPx: Float,
        deepRgb: Int,
        midRgb: Int,
        brightRgb: Int,
    ): AndroidShader {
        var k = (side.toLong() + 31L) * -7046029254386353131L
        k = (k xor w.toInt().toLong()) * -7046029254386353131L
        k = (k xor h.toInt().toLong()) * -7046029254386353131L
        k = (k xor gradReach.toInt().toLong()) * -7046029254386353131L
        k = (k xor midRgb.toLong()) * -7046029254386353131L
        val existing = sideShaders[side]
        if (existing != null && sideKeys[side] == k) return existing
        val brightC = withArgbAlpha(brightRgb, 0.94f)
        val midC = withArgbAlpha(midRgb, 0.88f)
        val deepC = withArgbAlpha(deepRgb, 0.82f)
        val created = when (side) {
            0 -> AndroidLinearGradient(0f, -gradReach, 0f, edgeInsetPx, intArrayOf(brightC, midC, deepC), null, AndroidShader.TileMode.CLAMP)
            1 -> AndroidLinearGradient(w - edgeInsetPx, 0f, w + gradReach, 0f, intArrayOf(deepC, midC, brightC), null, AndroidShader.TileMode.CLAMP)
            2 -> AndroidLinearGradient(0f, h - edgeInsetPx, 0f, h + gradReach, intArrayOf(deepC, midC, brightC), null, AndroidShader.TileMode.CLAMP)
            else -> AndroidLinearGradient(-gradReach, 0f, edgeInsetPx, 0f, intArrayOf(brightC, midC, deepC), null, AndroidShader.TileMode.CLAMP)
        }
        sideKeys[side] = k
        sideShaders[side] = created
        return created
    }
}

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

/**
 * 120fps 비주얼라이저 실시간 상태 (Draw Phase 전용 읽기 -> 매 프레임 리컴포지션 0회).
 * - [presence] (0f..1f)로 재생 시작 시 부드럽게 페이드인, 일시정지 시 약 0.7초간 우아하게 페이드아웃됩니다.
 */
internal class ReactiveVisualizerState {
    val frameTick = mutableLongStateOf(0L)
    val presenceState = mutableFloatStateOf(0f)
    val drawCache = ReactiveDrawCache()
    val frame = ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT)

    /** 0f(완전 정지) ~ 1f(활성). 일시정지/재개 시 부드러운 페이드 전환 담당. */
    var presence: Float = 0f

    /** 베이스 모드 우주 여행 빛 파티클 속도 배율 (매우 느림 0.35x ~ 초고속 2.25x). */
    @Volatile var bassStarSpeedMultiplier: Float = 1.0f

    /** 베이스 모드 스펙트럼 기준선 오프셋 (-16dp 표지 안쪽 매립 ~ +16dp 바깥쪽 돌출). */
    @Volatile var bassSpectrumOffsetDp: Float = 0f

    /** 멜로디 모드 스타일 전환 (false: 와이드 오로라 / true: 간결한 클래식). */
    @Volatile var melodyClassicBuild42: Boolean = false

    /** AI 가사 심층 해석 감정선 실시간 트래커 (Draw/Animation 전용 읽기 -> 리컴포지션 0회). */
    @Volatile var emotionTracker: com.prism.music.custom.EmotionIntensityTracker? = null

    /** 오토 씬 크로스페이드 진행도 (0f: 멜로디 ↔ 1f: 베이스). */
    var sceneBlend: Float = 0f

    /** 오토 씬 사비/클라이맥스 융합도 (0f: 단독 씬 ↔ 1f: 멜로디+베이스 동시 융합 폭발). */
    var climaxFusion: Float = 0f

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
        val seed = com.prism.music.custom.moodHash01(i * 1973 + 23)
        val seed2 = com.prism.music.custom.moodHash01(i * 9277 + 271)
        val depth = if (isSpark) 0.65f + com.prism.music.custom.moodHash01(i * 5381 + 41) * 0.35f else 0.45f + com.prism.music.custom.moodHash01(i * 5381 + 41) * 0.55f
        BokehParticle(
            x = 0.04f + seed * 0.92f,
            y = 0.03f + seed2 * 0.94f,
            radiusFrac = if (isSpark) (0.0038f + (i % 3) * 0.0018f) else (0.011f + (i % 5) * 0.0065f) * depth,
            speedY = if (isSpark) (0.022f + (i % 4) * 0.009f) else (0.011f + (i % 4) * 0.006f) * depth,
            driftX = if (isSpark) (0.022f + (i % 4) * 0.006f) else (0.016f + (i % 5) * 0.005f),
            phase = com.prism.music.custom.moodHash01(i * 7919 + 67) * 6.2831853f,
            colorSlot = i % 4,
            depth = depth,
            isSpark = isSpark,
        )
    }

    // 멜로디 모드 (빌드 42 클래식): 간결하고 은은한 18개 몽환 보케 입자
    val classicBokeh: Array<BokehParticle> = Array(18) { i ->
        val seed = com.prism.music.custom.moodHash01(i * 2311 + 19)
        val seed2 = com.prism.music.custom.moodHash01(i * 7547 + 89)
        val depth = 0.45f + com.prism.music.custom.moodHash01(i * 4219 + 53) * 0.55f
        BokehParticle(
            x = 0.05f + seed * 0.90f,
            y = 0.04f + seed2 * 0.92f,
            radiusFrac = (0.008f + (i % 5) * 0.0052f) * depth,
            speedY = (0.010f + (i % 4) * 0.0065f) * depth,
            driftX = (0.015f + (i % 5) * 0.005f),
            phase = com.prism.music.custom.moodHash01(i * 6131 + 11) * 6.2831853f,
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
        presenceState.floatValue = 0f
        sceneBlend = 0f
        climaxFusion = 0f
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
                stepMelodyPhysics(dt, pEase, bass, midHigh, rms)
                clearBassMotion()
            }

            VisualizerStyle.BASS -> {
                sceneBlend = 1f
                climaxFusion = 0f
                val eSpeed = emotionTracker?.speedMultiplier() ?: 1f
                auroraTimeSec += dt * (0.85f + rms * 0.45f) * eSpeed * (0.20f + 0.80f * pEase)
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
                } else if (returnMelody) {
                    autoTargetBass = false
                    autoDwellSec = 0f
                }

                // 2) 멜로디(보컬·선율) + 저음(킥·베이스)이 함께 터지는 사비/클라이맥스 융합 판정!
                val bothHigh = autoMidHighAvg >= 0.40f && autoRmsAvg >= 0.44f && (autoKickDensity >= 0.30f || autoBassAvg >= 0.30f)
                val explosiveDrop = playing && midHigh >= 0.52f && bass >= 0.62f && rms >= 0.48f
                val exitClimax = autoMidHighAvg <= 0.29f || autoRmsAvg <= 0.33f || (autoKickDensity <= 0.18f && autoBassAvg <= 0.20f)
                if (!autoTargetClimax && (explosiveDrop || (bothHigh && autoClimaxDwellSec >= 1.5f))) {
                    autoTargetClimax = true
                    autoClimaxDwellSec = 0f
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

                val needMelody = sceneBlend < 0.995f || climaxFusion > 0.005f
                val needBass = sceneBlend > 0.005f || climaxFusion > 0.005f

                if (needMelody) {
                    stepMelodyPhysics(dt, pEase, bass, midHigh, rms)
                } else {
                    val eSpeed = emotionTracker?.speedMultiplier() ?: 1f
                    auroraTimeSec += dt * (0.85f + rms * 0.45f) * eSpeed * (0.20f + 0.80f * pEase)
                }
                if (needBass) {
                    stepBassPhysics(dt, pEase, bass, midHigh, rms, playing)
                } else {
                    clearBassMotion()
                }
            }

            VisualizerStyle.OFF -> {}
        }

        prevBass = bass
        if (abs(pEase - presenceState.floatValue) > 0.005f ||
            (pEase == 0f && presenceState.floatValue != 0f) ||
            (pEase == 1f && presenceState.floatValue != 1f)
        ) {
            presenceState.floatValue = pEase
        }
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
        val eSpeed = emotionTracker?.speedMultiplier() ?: 1f

        if (melodyClassicBuild42) {
            auroraTimeSec += dt * (0.72f + rms * 0.42f) * eSpeed * (0.25f + 0.75f * pEase)
            silkPhase += dt * (1.05f + midHigh * 1.90f + bass * 0.50f) * eSpeed * (0.20f + 0.80f * pEase)
            for (b in classicBokeh) {
                b.y -= b.speedY * dt * (0.58f + rms * 0.65f) * eSpeed * (0.25f + 0.75f * pEase)
                if (b.y < -0.06f) b.y = 1.06f
            }
        } else {
            auroraTimeSec += dt * (0.85f + rms * 0.55f) * eSpeed * (0.25f + 0.75f * pEase)
            silkPhase += dt * (1.35f + midHigh * 2.20f + bass * 0.65f) * eSpeed * (0.20f + 0.80f * pEase)
            for (b in bokeh) {
                b.y -= b.speedY * dt * (0.65f + rms * 0.80f + (if (b.isSpark) midHigh * 0.45f else 0f)) * eSpeed * (0.25f + 0.75f * pEase)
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

        // 우주 여행 흰색 빛 파티클(3D 원근 워프) — 사용자 선택 속도 배율 + 감정선 속도 배율 적용
        val eSpeed = emotionTracker?.speedMultiplier() ?: 1f
        val speedMul = (bassStarSpeedMultiplier * eSpeed).coerceIn(0.25f, 3.4f)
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
                val eAmp = emotionTracker?.auraAmplitudeMultiplier() ?: 1f
                val target = (spec * punch * mountainEnv * organic * pEase * eAmp).coerceIn(0f, 1f)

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
        val roundAmp = emotionTracker?.auraAmplitudeMultiplier() ?: 1f
        for (i in 0 until BASS_ROUND_POINTS) {
            val sym = if (i < half) i.toFloat() / half else (BASS_ROUND_POINTS - 1 - i).toFloat() / half
            val spec = sampleDynamicBand(sym.pow(1.15f) * 32f)
            val target = (spec * (0.62f + bass * 0.72f) * pEase * roundAmp).coerceIn(0f, 1f)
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
    emotionTracker: com.prism.music.custom.EmotionIntensityTracker? = null,
): ReactiveVisualizerState? {
    if (style == VisualizerStyle.OFF || reduceMotion) return null

    val pc = LocalContainer.current.player
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val audioSyncOffsetMs by com.prism.music.custom.AudioSyncPresetStore.observeActiveOffsetMs(context).collectAsState()
    val audioSyncOffsetRef = androidx.compose.runtime.rememberUpdatedState(audioSyncOffsetMs)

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

    val overlayPaused by com.prism.music.custom.CustomMoodEffects.overlayPausedFlow.collectAsState()
    val renderEligible = visible && lifecycleStarted && !overlayPaused
    val audioActive = renderEligible && isPlaying
    val state = remember { ReactiveVisualizerState() }
    state.bassStarSpeedMultiplier = bassStarSpeedMultiplier
    state.bassSpectrumOffsetDp = bassSpectrumOffsetDp
    state.melodyClassicBuild42 = melodyClassicBuild42
    state.emotionTracker = emotionTracker

    DisposableEffect(audioActive) {
        if (audioActive) {
            ReactiveAudioEngine.acquire()
            onDispose { ReactiveAudioEngine.release() }
        } else {
            onDispose { }
        }
    }

    DisposableEffect(renderEligible) {
        if (!renderEligible) state.resetToRest()
        onDispose { }
    }

    DisposableEffect(audioActive, view) {
        if (audioActive && Build.VERSION.SDK_INT >= 35) {
            FrameRate120Gate.acquire(view)
            onDispose { FrameRate120Gate.release(view) }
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

                val syncedPosMs = com.prism.music.custom.AudioSyncPresetStore.applySyncedPosition(
                    shownPosMs.toLong(),
                    audioSyncOffsetRef.value,
                )
                if (isPlaying) {
                    val matched = ReactiveAudioEngine.sampleAt(syncedPosMs, mediaIdHash, state.frame)
                    if (!matched) state.frame.decay(dtSec)
                } else {
                    state.frame.decay(dtSec * 1.15f)
                }
                val fallbackEnergy = (state.frame.rmsEnergy * 0.60f + state.frame.midHighEnergy * 0.40f).coerceIn(0f, 1f)
                state.emotionTracker?.stepAtFrame(nowNanos, syncedPosMs, dtSec, fallbackEnergy)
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
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val audioSyncOffsetMs by com.prism.music.custom.AudioSyncPresetStore.observeActiveOffsetMs(context).collectAsState()
    val audioSyncOffsetRef = androidx.compose.runtime.rememberUpdatedState(audioSyncOffsetMs)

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

    val overlayPaused by com.prism.music.custom.CustomMoodEffects.overlayPausedFlow.collectAsState()
    val running = active && isPlaying && lifecycleStarted && !overlayPaused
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

                val syncedPosMs = com.prism.music.custom.AudioSyncPresetStore.applySyncedPosition(
                    shownPosMs.toLong(),
                    audioSyncOffsetRef.value,
                )
                val matched = ReactiveAudioEngine.sampleAt(syncedPosMs, mediaIdHash, frame)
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
    val glassOptics = com.prism.music.custom.CustomLiquidGlass.visualizerOpticsStrength()
    val crystalBoost = com.prism.music.custom.CustomLiquidGlass.crystalVisualizerStrength()
    Canvas(modifier.fillMaxSize()) {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val eGlow = state.emotionTracker?.glowLuminanceMultiplier() ?: 1f
        val vis = (visibility().coerceIn(0f, 1f) * state.smoothPresence() * eGlow).coerceIn(0f, 1.32f)
        if (vis <= 0.005f) return@Canvas

        when (style) {
            VisualizerStyle.MELODY -> drawMelodyBackdrop(state, albumColors, accent, vis, glassOptics, crystalBoost)
            VisualizerStyle.BASS -> drawBassBackdrop(state, accent, coverCenterYFraction, vis, glassOptics = glassOptics, crystalBoost = crystalBoost)
            VisualizerStyle.AUTO -> {
                val b = state.smoothSceneBlend()
                val f = state.smoothClimaxFusion()
                // 클라이맥스 융합 시: 단일 AGSL 패스에 베이스 네온 림을 통합해 풀스크린 셰이더 중복 패스 제거
                val mVis = vis * maxOf(1f - b, f * 0.86f)
                val bStarVis = vis * maxOf(b, f)
                val bNebulaWeight = if (f > 0.01f) (b * (1f - f * 0.70f) + f * 0.28f).coerceIn(0f, 1f) else 1f
                val fusedBassMix = if (bStarVis > 0.008f) (bStarVis * bNebulaWeight).coerceIn(0f, 1f) else 0f
                if (mVis > 0.008f) {
                    drawMelodyBackdrop(
                        state = state,
                        albumColors = albumColors,
                        accent = accent,
                        vis = mVis,
                        glassOptics = glassOptics,
                        crystalBoost = crystalBoost,
                        bassMix = fusedBassMix,
                        bassPulse = state.bassBackdropPulse,
                    )
                    if (bStarVis > 0.008f) {
                        drawBassBackdrop(
                            state = state,
                            accent = accent,
                            coverCenterYFraction = coverCenterYFraction,
                            vis = bStarVis,
                            nebulaWeight = 0f,
                            glassOptics = glassOptics,
                            crystalBoost = crystalBoost,
                        )
                    }
                } else if (bStarVis > 0.008f) {
                    drawBassBackdrop(
                        state = state,
                        accent = accent,
                        coverCenterYFraction = coverCenterYFraction,
                        vis = bStarVis,
                        nebulaWeight = bNebulaWeight,
                        glassOptics = glassOptics,
                        crystalBoost = crystalBoost,
                    )
                }
            }
            VisualizerStyle.OFF -> {}
        }
    }
}

private fun DrawScope.drawMelodyBackdrop(
    state: ReactiveVisualizerState,
    albumColors: AlbumThreeColors,
    accent: Color,
    vis: Float,
    glassOptics: Float = 0f,
    crystalBoost: Float = 0f,
    bassMix: Float = 0f,
    bassPulse: Float = 0f,
) {
    if (state.melodyClassicBuild42) {
        drawMelodyBackdropBuild42(state, albumColors, accent, vis, glassOptics, crystalBoost, bassMix, bassPulse)
        return
    }
    val rms = state.melodyHaloRms
    val bass = state.melodyBreath
    val midHigh = state.melodyShimmer
    val t = state.auroraTimeSec
    val cache = state.drawCache
    val nc = drawContext.canvas.nativeCanvas
    val fillP = cache.screenFillPaint
    val strokeP = cache.screenStrokePaint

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
                glassOptics = glassOptics,
                crystal = crystalBoost,
                bassMix = bassMix,
                bassPulse = bassPulse,
            ),
        )
    } else {
        // API 26~32 폴백: 제로-할당 네이티브 캐시 방사형 블롭 + 4면 가장자리 글로우
        val w = size.width
        val h = size.height
        val minSide = min(w, h)
        val spread = 1.06f + rms * 0.22f
        val baseAlpha = (0.32f + rms * 0.18f + bass * 0.06f) * vis

        val c0Rgb = albumColors.c0.toArgb()
        val c1Rgb = albumColors.c1.toArgb()
        val c2Rgb = albumColors.c2.toArgb()
        val accRgb = accent.toArgb()

        val cx0 = w * (0.40f + sin(t * 0.25f) * 0.28f)
        val cy0 = h * (0.20f + cos(t * 0.18f) * 0.12f)
        val r0 = minSide * 0.88f * spread
        fillP.shader = cache.radial3(0, cx0, cy0, r0, withArgbAlpha(c0Rgb, 1f), 0.55f, withArgbAlpha(c0Rgb, 0.42f), c0Rgb)
        fillP.alpha = (baseAlpha * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx0, cy0, r0, fillP)

        val cx1 = w * (0.62f + cos(t * 0.20f + 1.8f) * 0.30f)
        val cy1 = h * (0.50f + sin(t * 0.16f + 1.1f) * 0.16f)
        val r1 = minSide * 0.86f * spread
        fillP.shader = cache.radial3(1, cx1, cy1, r1, withArgbAlpha(c1Rgb, 1f), 0.55f, withArgbAlpha(c1Rgb, 0.42f), c1Rgb)
        fillP.alpha = (baseAlpha * 0.94f * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx1, cy1, r1, fillP)

        val cx2 = w * (0.46f + sin(t * 0.17f + 4.1f) * 0.30f)
        val cy2 = h * (0.84f + cos(t * 0.20f + 2.4f) * 0.12f)
        val r2 = minSide * 0.90f * spread
        fillP.shader = cache.radial3(2, cx2, cy2, r2, withArgbAlpha(c2Rgb, 1f), 0.55f, withArgbAlpha(c2Rgb, 0.42f), c2Rgb)
        fillP.alpha = (baseAlpha * 0.90f * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx2, cy2, r2, fillP)

        val cx3 = w * (0.52f + cos(t * 0.15f + 0.7f) * 0.24f)
        val cy3 = h * (0.36f + sin(t * 0.21f + 3.2f) * 0.18f)
        val r3 = minSide * 0.72f * (1f + midHigh * 0.18f)
        fillP.shader = cache.radial3(3, cx3, cy3, r3, withArgbAlpha(accRgb, 1f), 0.55f, withArgbAlpha(accRgb, 0.42f), accRgb)
        fillP.alpha = ((0.22f + rms * 0.14f + midHigh * 0.10f) * vis * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx3, cy3, r3, fillP)

        fillP.shader = null
        fillP.alpha = 255

        val edgeAlpha = (0.22f + rms * 0.12f + midHigh * 0.06f + bassMix * (0.14f + bassPulse * 0.14f)) * vis
        drawSoftEdgeFrameGlow(accent, edgeAlpha)
    }

    // 분위기 자동 이펙트가 활성일 때는 보케 밀도·강도를 부드럽게 낮춰 GPU 필레이트 확보
    val moodPresence = com.prism.music.custom.CustomMoodEffects.activeVisualPresence.coerceIn(0f, 1f)
    val bokehMoodScale = 1f - moodPresence * 0.45f
    if (bokehMoodScale <= 0.05f) return

    val minSide = min(size.width, size.height)
    val accRgb = accent.toArgb()
    val whiteMixAccRgb = ColorUtils.blendARGB(accRgb, android.graphics.Color.WHITE, 0.38f)
    val sparkCoreRgb = ColorUtils.blendARGB(accRgb, android.graphics.Color.WHITE, 0.55f)
    val c0Rgb = albumColors.c0.toArgb()
    val c1Rgb = albumColors.c1.toArgb()
    val strokeW = 1.dp.toPx()

    fillP.shader = null
    strokeP.shader = null
    strokeP.strokeWidth = strokeW

    val eDensity = state.emotionTracker?.densityMultiplier() ?: 1f
    val activeBokehCount = (state.bokeh.size * eDensity).roundToInt().coerceIn(10, state.bokeh.size)
    for (idx in 0 until activeBokehCount) {
        val p = state.bokeh[idx]
        val twinkle = 0.48f + 0.52f * sin(t * (if (p.isSpark) 2.6f else 1.35f) + p.phase)
        val px = (p.x + sin(t * 0.34f + p.phase) * p.driftX) * size.width
        val py = p.y * size.height
        val colRgb = when (p.colorSlot) {
            0 -> accRgb
            1 -> whiteMixAccRgb
            2 -> c0Rgb
            else -> c1Rgb
        }

        if (p.isSpark) {
            val sparkAlpha = (0.14f + 0.22f * midHigh + 0.14f * rms) * twinkle * p.depth * vis * bokehMoodScale
            if (sparkAlpha <= 0.015f) continue
            val r = minSide * p.radiusFrac * (0.9f + 0.5f * midHigh)
            fillP.color = withArgbAlpha(colRgb, sparkAlpha * 0.24f)
            nc.drawCircle(px, py, r * 3.1f, fillP)
            fillP.color = withArgbAlpha(colRgb, sparkAlpha * 0.52f)
            nc.drawCircle(px, py, r * 1.85f, fillP)
            fillP.color = withArgbAlpha(sparkCoreRgb, (sparkAlpha * 1.15f).coerceAtMost(0.75f))
            nc.drawCircle(px, py, r, fillP)
        } else {
            val orbAlpha = (0.09f + 0.13f * rms + 0.09f * midHigh) * twinkle * p.depth * vis * bokehMoodScale
            if (orbAlpha <= 0.01f) continue
            val rad = minSide * p.radiusFrac * (0.95f + 0.34f * rms)
            fillP.shader = null
            fillP.color = withArgbAlpha(colRgb, orbAlpha * 0.28f)
            nc.drawCircle(px, py, rad * 1.95f, fillP)
            fillP.color = withArgbAlpha(colRgb, orbAlpha * 0.65f)
            nc.drawCircle(px, py, rad * 1.15f, fillP)
            if (p.depth > 0.72f) {
                strokeP.color = withArgbAlpha(ColorUtils.blendARGB(colRgb, android.graphics.Color.WHITE, 0.30f), orbAlpha * 0.45f)
                nc.drawCircle(px, py, rad * 1.15f, strokeP)
            }
        }
    }
    fillP.alpha = 255
    strokeP.alpha = 255
}

/** 빌드 42(클래식) 멜로디 배경: 간결하고 차분한 오로라 + 18개 은은한 보케 입자 (제로 할당). */
private fun DrawScope.drawMelodyBackdropBuild42(
    state: ReactiveVisualizerState,
    albumColors: AlbumThreeColors,
    accent: Color,
    vis: Float,
    glassOptics: Float = 0f,
    crystalBoost: Float = 0f,
    bassMix: Float = 0f,
    bassPulse: Float = 0f,
) {
    val rms = state.melodyHaloRms
    val bass = state.melodyBreath
    val midHigh = state.melodyShimmer
    val t = state.auroraTimeSec
    val cache = state.drawCache
    val nc = drawContext.canvas.nativeCanvas
    val fillP = cache.screenFillPaint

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
                glassOptics = glassOptics,
                crystal = crystalBoost,
                bassMix = bassMix,
                bassPulse = bassPulse,
            ),
        )
    } else {
        val w = size.width
        val h = size.height
        val minSide = min(w, h)
        val spread = 1.06f + rms * 0.16f
        val baseAlpha = (0.22f + rms * 0.10f + bass * 0.03f) * vis
        val c0Rgb = albumColors.c0.toArgb()
        val c1Rgb = albumColors.c1.toArgb()
        val c2Rgb = albumColors.c2.toArgb()

        val cx0 = w * (0.42f + sin(t * 0.22f) * 0.26f)
        val cy0 = h * (0.22f + cos(t * 0.16f) * 0.12f)
        val r0 = minSide * 0.85f * spread
        fillP.shader = cache.radial3(0, cx0, cy0, r0, withArgbAlpha(c0Rgb, 1f), 0.55f, withArgbAlpha(c0Rgb, 0.40f), c0Rgb)
        fillP.alpha = (baseAlpha * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx0, cy0, r0, fillP)

        val cx1 = w * (0.58f + cos(t * 0.18f + 1.8f) * 0.28f)
        val cy1 = h * (0.52f + sin(t * 0.14f + 1.1f) * 0.15f)
        val r1 = minSide * 0.82f * spread
        fillP.shader = cache.radial3(1, cx1, cy1, r1, withArgbAlpha(c1Rgb, 1f), 0.55f, withArgbAlpha(c1Rgb, 0.40f), c1Rgb)
        fillP.alpha = (baseAlpha * 0.92f * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx1, cy1, r1, fillP)

        val cx2 = w * (0.48f + sin(t * 0.15f + 4.1f) * 0.28f)
        val cy2 = h * (0.84f + cos(t * 0.18f + 2.4f) * 0.10f)
        val r2 = minSide * 0.88f * spread
        fillP.shader = cache.radial3(2, cx2, cy2, r2, withArgbAlpha(c2Rgb, 1f), 0.55f, withArgbAlpha(c2Rgb, 0.40f), c2Rgb)
        fillP.alpha = (baseAlpha * 0.88f * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx2, cy2, r2, fillP)

        fillP.shader = null
        fillP.alpha = 255

        drawSoftEdgeFrameGlow(accent, (0.14f + rms * 0.08f + bassMix * (0.12f + bassPulse * 0.12f)) * vis)
    }

    val moodPresence = com.prism.music.custom.CustomMoodEffects.activeVisualPresence.coerceIn(0f, 1f)
    val bokehMoodScale = 1f - moodPresence * 0.45f
    if (bokehMoodScale <= 0.05f) return

    val minSide = min(size.width, size.height)
    val accRgb = accent.toArgb()
    val whiteMixRgb = ColorUtils.blendARGB(accRgb, android.graphics.Color.WHITE, 0.28f)
    val c0Rgb = albumColors.c0.toArgb()
    val c1Rgb = albumColors.c1.toArgb()
    fillP.shader = null

    val eDensity = state.emotionTracker?.densityMultiplier() ?: 1f
    val activeClassicCount = (state.classicBokeh.size * eDensity).roundToInt().coerceIn(8, state.classicBokeh.size)
    for (idx in 0 until activeClassicCount) {
        val p = state.classicBokeh[idx]
        val twinkle = 0.55f + 0.45f * sin(t * 1.25f + p.phase)
        val alpha = (0.055f + 0.085f * rms + 0.085f * midHigh) * twinkle * p.depth * vis * bokehMoodScale
        if (alpha <= 0.008f) continue
        val px = (p.x + sin(t * 0.30f + p.phase) * p.driftX) * size.width
        val py = p.y * size.height
        val rad = minSide * p.radiusFrac * (0.95f + 0.28f * rms)
        val colRgb = when (p.colorSlot) {
            0 -> accRgb
            1 -> whiteMixRgb
            2 -> c0Rgb
            else -> c1Rgb
        }
        fillP.color = withArgbAlpha(colRgb, alpha * 0.32f)
        nc.drawCircle(px, py, rad * 2.15f, fillP)
        fillP.color = withArgbAlpha(colRgb, alpha * 0.72f)
        nc.drawCircle(px, py, rad * 1.15f, fillP)
    }
    fillP.alpha = 255
}

private fun DrawScope.drawBassBackdrop(
    state: ReactiveVisualizerState,
    accent: Color,
    coverCenterYFraction: Float,
    vis: Float,
    nebulaWeight: Float = 1f,
    glassOptics: Float = 0f,
    crystalBoost: Float = 0f,
) {
    val bass = state.bassBackdropPulse
    val midHigh = state.frame.midHighEnergy
    val rms = state.bassRmsSmooth
    val t = state.auroraTimeSec
    val nebVis = (vis * nebulaWeight).coerceIn(0f, 1f)
    val cache = state.drawCache
    val nc = drawContext.canvas.nativeCanvas
    val fillP = cache.screenFillPaint
    val strokeP = cache.screenStrokePaint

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
                    glassOptics = glassOptics,
                    crystal = crystalBoost,
                ),
            )
        } else {
            drawRect(Color.Black.copy(alpha = 0.26f * nebVis))
            drawSoftEdgeFrameGlow(accent, (0.28f + rms * 0.10f + bass * 0.18f) * nebVis)
            val minSide = min(size.width, size.height)
            val nebulaR = minSide * 0.98f
            val nCx = size.width * 0.5f
            val nCy = size.height * 0.50f
            val accRgb = accent.toArgb()
            fillP.shader = cache.radial3(0, nCx, nCy, nebulaR, withArgbAlpha(accRgb, 1f), 0.50f, withArgbAlpha(accRgb, 0.35f), accRgb, cxBucket = 1, cyBucket = 1)
            fillP.alpha = ((0.16f + bass * 0.18f + rms * 0.08f) * nebVis * 255f).roundToInt().coerceIn(0, 255)
            nc.drawCircle(nCx, nCy, nebulaR, fillP)
            fillP.shader = null
            fillP.alpha = 255
        }
    }

    // 2. 우주 여행(3D 원근 워프) 흰색 빛 파티클 — 분위기 자동 이펙트가 켜져 있으면 겹치지 않게 페이드아웃하고 분위기 전용 워프로 대체
    val moodReplace = com.prism.music.custom.CustomMoodEffects.activeVisualPresence.coerceIn(0f, 1f)
    val starVis = vis * (1f - moodReplace)
    if (starVis <= 0.01f) return

    val originX = size.width * 0.5f
    val originY = size.height * coverCenterYFraction
    val maxReach = hypot(size.width, size.height) * 0.72f
    val speedMul = state.bassStarSpeedMultiplier.coerceIn(0.25f, 3.0f)
    val streakBoost = (0.55f + state.bassBounce * 1.45f) * speedMul.pow(0.75f)
    val accRgb = accent.toArgb()
    val glowColRgb = ColorUtils.blendARGB(android.graphics.Color.WHITE, accRgb, 0.38f)
    val headGlowRgb = ColorUtils.blendARGB(android.graphics.Color.WHITE, accRgb, 0.25f)
    val dPx = density

    fillP.shader = null
    strokeP.shader = null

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
        val alpha = (fadeIn * star.brightness * (0.44f + 0.36f * depthBoost + 0.16f * state.bassBounce) * starVis)
            .coerceIn(0f, 0.84f)
        if (alpha <= 0.015f) continue

        val headRadius = ((0.75f + depthBoost * 1.45f) * star.sizeScale) * dPx
        val dx = nx - px
        val dy = ny - py
        val streakLenSq = dx * dx + dy * dy

        // 제로-할당 2-세그먼트 테이퍼드 워프 꼬리
        if (streakLenSq > 2.2f) {
            val mx = px + dx * 0.45f
            val my = py + dy * 0.45f
            strokeP.strokeWidth = headRadius * 2.1f
            strokeP.color = withArgbAlpha(glowColRgb, alpha * 0.26f)
            nc.drawLine(mx, my, nx, ny, strokeP)

            strokeP.strokeWidth = headRadius * 0.95f
            strokeP.color = withArgbAlpha(android.graphics.Color.WHITE, alpha * 0.72f)
            nc.drawLine(mx, my, nx, ny, strokeP)

            strokeP.strokeWidth = headRadius * 0.55f
            strokeP.color = withArgbAlpha(android.graphics.Color.WHITE, alpha * 0.24f)
            nc.drawLine(px, py, mx, my, strokeP)
        }

        fillP.color = withArgbAlpha(headGlowRgb, alpha * 0.28f)
        nc.drawCircle(nx, ny, headRadius * 2.4f, fillP)
        fillP.color = withArgbAlpha(android.graphics.Color.WHITE, (alpha * 0.94f).coerceAtMost(0.86f))
        nc.drawCircle(nx, ny, headRadius, fillP)
    }
    fillP.alpha = 255
    strokeP.alpha = 255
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
            .graphicsLayer {
                alpha = (visibility().coerceIn(0f, 1f) * state.presenceState.floatValue).coerceIn(0f, 1f)
            }
            .drawWithCache {
                val scrimBrush = Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.60f to Color.Transparent,
                    0.82f to Color.Black.copy(alpha = 0.09f),
                    1.0f to Color.Black.copy(alpha = 0.16f),
                )
                onDrawBehind {
                    drawRect(scrimBrush)
                }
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

internal fun Modifier.reactiveCoverChroma(
    state: ReactiveVisualizerState?,
    style: VisualizerStyle,
    visibility: () -> Float,
): Modifier = if (state == null || (style != VisualizerStyle.BASS && style != VisualizerStyle.AUTO)) {
    this
} else {
    this.drawWithContent {
        drawContent()
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val sceneMul = if (style == VisualizerStyle.AUTO) maxOf(state.smoothSceneBlend(), state.smoothClimaxFusion()) else 1f
        val pVis = visibility().coerceIn(0f, 1f) * state.smoothPresence() * sceneMul
        if (pVis > 0.02f && state.kickImpulse > 0.02f && state.chromaPx > 0.08f) {
            val shiftPx = (state.chromaPx * pVis * 1.35f).coerceIn(0.4f, 4.0f)
            val alpha = (state.kickImpulse * 0.34f * pVis).coerceIn(0f, 0.34f)
            if (alpha > 0.01f) {
                val w = size.width
                val h = size.height
                val corner = min(w, h) * 0.08f
                val paint = state.drawCache.screenStrokePaint
                val rect = state.drawCache.tempRect
                paint.shader = null
                paint.strokeWidth = 2.0.dp.toPx()
                paint.color = android.graphics.Color.argb((alpha * 255f).roundToInt().coerceIn(0, 255), 0x67, 0xE8, 0xF9)
                rect.set(shiftPx, 0f, w + shiftPx, h)
                drawContext.canvas.nativeCanvas.drawRoundRect(rect, corner, corner, paint)
                paint.color = android.graphics.Color.argb((alpha * 255f).roundToInt().coerceIn(0, 255), 0xFB, 0x71, 0x85)
                rect.set(-shiftPx, 0f, w - shiftPx, h)
                drawContext.canvas.nativeCanvas.drawRoundRect(rect, corner, corner, paint)
                paint.alpha = 255
            }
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
    val ptX = remember { FloatArray(MAX_PATH_PTS) }
    val ptY = remember { FloatArray(MAX_PATH_PTS) }
    val sampleOut = remember { FloatArray(4) }
    val glassOptics = com.prism.music.custom.CustomLiquidGlass.visualizerOpticsStrength()
    val prismTokens = com.prism.music.custom.LocalPrismDesignTokens.current
    val prismSynth = prismTokens.isPrismSynth
    val prismDispersion = prismTokens.prismDispersionScale
    val prismAuraGain = prismTokens.auraGlowScale

    Canvas(modifier) {
        @Suppress("UNUSED_VARIABLE")
        val tick = state.frameTick.longValue
        val eAmp = state.emotionTracker?.auraAmplitudeMultiplier() ?: 1f
        val eGlow = state.emotionTracker?.glowLuminanceMultiplier() ?: 1f
        val vis = (visibility().coerceIn(0f, 1f) * state.smoothPresence() * eGlow * prismAuraGain).coerceIn(0f, 1.38f)
        if (vis <= 0.005f || size.width <= 1f || size.height <= 1f) return@Canvas

        val safeMelodyReach = (maxOutwardPx * eAmp).coerceAtLeast(10.dp.toPx())
        val safeBassReach = (bassMaxOutwardPx * eAmp).coerceAtLeast(10.dp.toPx())
        when (style) {
            VisualizerStyle.MELODY -> drawMelodyCoverAura(
                state = state,
                accent = accent,
                albumTint = albumTint,
                round = round,
                cornerPx = cornerPx,
                safeReach = safeMelodyReach,
                vis = vis,
                ptX = ptX,
                ptY = ptY,
                sampleOut = sampleOut,
                glassOptics = glassOptics,
                prismSynth = prismSynth,
                prismDispersion = prismDispersion,
            )
            VisualizerStyle.BASS -> drawBassSolidSpectrum(
                state = state,
                accent = accent,
                round = round,
                cornerPx = cornerPx,
                safeReach = safeBassReach,
                vis = vis,
                ptX = ptX,
                ptY = ptY,
                glassOptics = glassOptics,
                prismSynth = prismSynth,
                prismDispersion = prismDispersion,
            )
            VisualizerStyle.AUTO -> {
                val b = state.smoothSceneBlend()
                val f = state.smoothClimaxFusion()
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
                        ptX = ptX,
                        ptY = ptY,
                        sampleOut = sampleOut,
                        glassOptics = glassOptics,
                        prismSynth = prismSynth,
                        prismDispersion = prismDispersion,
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
                        ptX = ptX,
                        ptY = ptY,
                        glassOptics = glassOptics,
                        prismSynth = prismSynth,
                        prismDispersion = prismDispersion,
                    )
                }
                // 클라이맥스 융합 시 표지 뒤쪽 은은한 듀얼 컬러 블룸 (캐시된 Shader 사용 -> 할당 0)
                if (f > 0.02f) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val burstR = min(size.width, size.height) * 0.58f + safeBassReach * (1.25f + state.bassBounce * 0.65f)
                    val burstA = ((0.14f + state.bassBounce * 0.14f + state.melodyHaloRms * 0.08f) * f * vis).coerceIn(0f, 0.34f)
                    if (burstA > 0.008f) {
                        val accRgb = accent.toArgb()
                        val albRgb = albumTint.toArgb()
                        val c0 = withArgbAlpha(ColorUtils.blendARGB(accRgb, albRgb, 0.35f), 1f)
                        val c1 = withArgbAlpha(ColorUtils.blendARGB(accRgb, android.graphics.Color.WHITE, 0.25f), 0.45f)
                        val fillP = state.drawCache.screenFillPaint
                        fillP.shader = state.drawCache.radial3(3, cx, cy, burstR, c0, 0.72f, c1, accRgb, cxBucket = 1, cyBucket = 1)
                        fillP.alpha = (burstA * 255f).roundToInt().coerceIn(0, 255)
                        drawContext.canvas.nativeCanvas.drawCircle(cx, cy, burstR, fillP)
                        fillP.shader = null
                        fillP.alpha = 255
                    }
                }
            }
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

private const val PRISM_AURA_CYAN_ARGB: Int = 0xFF28F3FF.toInt()
private const val PRISM_AURA_MAGENTA_ARGB: Int = 0xFFFF4FD8.toInt()

private fun DrawScope.drawMelodyCoverAura(
    state: ReactiveVisualizerState,
    accent: Color,
    albumTint: Color,
    round: Boolean,
    cornerPx: Float,
    safeReach: Float,
    vis: Float,
    ptX: FloatArray,
    ptY: FloatArray,
    sampleOut: FloatArray,
    glassOptics: Float = 0f,
    prismSynth: Boolean = false,
    prismDispersion: Float = 1f,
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
            ptX = ptX,
            ptY = ptY,
            sampleOut = sampleOut,
            glassOptics = glassOptics,
            prismSynth = prismSynth,
            prismDispersion = prismDispersion,
        )
        return
    }
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val cy = h * 0.5f
    val halfMin = min(w, h) * 0.5f
    val rms = state.melodyHaloRms
    val bass = state.melodyBreath
    val midHigh = state.melodyShimmer
    val phase = state.silkPhase
    val bands = state.frame.bands
    val cache = state.drawCache
    val silkPath = cache.nativeWavePath
    val nc = drawContext.canvas.nativeCanvas
    val screenFill = cache.screenFillPaint
    val screenStroke = cache.screenStrokePaint
    val srcStroke = cache.srcStrokePaint

    val accRgb = accent.toArgb()
    val albRgb = albumTint.toArgb()
    val brightDamp = if (accent.luminance() > 0.72f) 0.68f else 1f
    val effVis = vis * brightDamp

    // 1. 깊고 정제된 듀얼 톤 이너 후광(Halo) — 번짐을 정돈하고 표지 경계 광량 대비를 또렷하게
    val haloRadius = halfMin + safeReach * (1.12f + rms * 0.58f + bass * 0.14f)
    val haloRgb = ColorUtils.blendARGB(accRgb, albRgb, 0.36f)
    val haloEdgeRgb = if (prismSynth) {
        ColorUtils.blendARGB(accRgb, PRISM_AURA_CYAN_ARGB, (0.28f * prismDispersion).coerceIn(0.14f, 0.42f))
    } else {
        accRgb
    }
    val haloAlpha = (0.22f + rms * 0.22f + bass * 0.09f) * effVis
    if (haloAlpha > 0.008f) {
        screenFill.shader = cache.radial3(0, cx, cy, haloRadius, withArgbAlpha(haloRgb, 1f), 0.62f, withArgbAlpha(haloEdgeRgb, 0.44f), haloEdgeRgb, cxBucket = 1, cyBucket = 1)
        screenFill.alpha = (haloAlpha * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx, cy, haloRadius, screenFill)
        screenFill.shader = null
        screenFill.alpha = 255
    }

    // 2. 4겹 유려한 오로라 실크 베지어 웨이브 (ContourCache + 제로 할당)
    cache.ensureContour(w, h, round, cornerPx, SILK_SAMPLES, sampleOut)
    val pearlRgb = ColorUtils.blendARGB(accRgb, android.graphics.Color.WHITE, 0.46f)
    val iceRgb = ColorUtils.blendARGB(accRgb, android.graphics.Color.WHITE, 0.72f)
    val warmRgb = ColorUtils.blendARGB(albRgb, accRgb, 0.44f)
    val minTroughPx = -2.8.dp.toPx()
    val softCap = safeReach * 1.10f

    for (layer in 3 downTo 0) {
        val layerFrac = layer / 3f
        val dir = if (layer % 2 == 0) 1f else -1f
        val lobesA = if (layer % 2 == 0) 2f else 3f
        val lobesB = if (layer % 2 == 0) 3f else 2f
        val layerPhase = phase * dir * (0.72f + layer * 0.16f) + layer * 1.72f
        val layerScale = 0.72f + layerFrac * 0.35f
        val dynamicAmp = safeReach * (0.44f + bass * 0.50f + rms * 0.26f) * layerScale
        val flutterAmp = safeReach * (0.04f + midHigh * 0.15f) * (0.75f + layerFrac * 0.25f)
        val baseFloor = (-1.2f + layer * 1.45f).dp.toPx()

        for (i in 0 until SILK_SAMPLES) {
            val u = i.toFloat() / SILK_SAMPLES
            val mw = cache.midWeight[i]
            val petalLift = if (round) 0f else mw * safeReach * (0.14f + rms * 0.13f) * layerScale
            val cScale = cache.cornerScale[i]

            val sym = if (u <= 0.5f) u * 2f else (1f - u) * 2f
            val bandVal = sampleSmoothBand(bands, sym * (bands.size - 1))

            val angle = u * (2.0 * PI).toFloat()
            val w1 = sin(angle * lobesA + layerPhase)
            val w2 = sin(angle * lobesB - layerPhase * 0.68f + layer * 2.05f)
            val w3 = sin(angle * (lobesA + lobesB) + layerPhase * 0.42f) * 0.14f
            val billow = ((0.56f * w1 + 0.38f * w2 + w3) * 0.5f + 0.5f).coerceIn(0f, 1f)
            val billowCurve = billow.pow(1.18f)
            val flutter = sin(angle * (5f + layer) + layerPhase * 1.45f) * flutterAmp * (0.42f + 0.58f * billow)
            val bandLift = bandVal * safeReach * (0.24f + bass * 0.26f) * layerScale * (0.36f + 0.64f * billow)

            val rawOutward = (baseFloor + (petalLift + billowCurve * dynamicAmp + bandLift + flutter) * cScale) * cache.bottomSoft[i]
            val outward = if (rawOutward <= 0f) rawOutward.coerceAtLeast(minTroughPx) else softWaveCeiling(rawOutward, softCap)

            ptX[i] = cache.basePx[i] + cache.dirX[i] * outward
            ptY[i] = cache.basePy[i] + cache.dirY[i] * outward
        }

        buildClosedCatmullRomNativePath(silkPath, ptX, ptY, SILK_SAMPLES)

        if (layer == 3) {
            val mistA = ((0.19f + rms * 0.13f) * effVis).coerceIn(0f, 1f)
            if (mistA > 0.008f) {
                screenFill.shader = cache.radial3(1, cx, cy, halfMin + softCap, withArgbAlpha(warmRgb, 1f), 0.70f, withArgbAlpha(accRgb, 0.50f), accRgb, cxBucket = 1, cyBucket = 1)
                screenFill.alpha = (mistA * 255f).roundToInt().coerceIn(0, 255)
                nc.drawPath(silkPath, screenFill)
                screenFill.shader = null
                screenFill.alpha = 255
            }
            srcStroke.shader = null
            srcStroke.strokeWidth = 1.15.dp.toPx()
            srcStroke.color = withArgbAlpha(warmRgb, (0.24f + midHigh * 0.12f) * effVis)
            nc.drawPath(silkPath, srcStroke)
            continue
        }

        val shimmer = 0.82f + 0.18f * midHigh
        val strokeRgb = if (prismSynth) {
            val dispMix = (0.62f * prismDispersion).coerceIn(0.32f, 0.86f)
            when (layer) {
                0 -> ColorUtils.blendARGB(
                    ColorUtils.blendARGB(accRgb, PRISM_AURA_CYAN_ARGB, dispMix),
                    pearlRgb,
                    0.26f + midHigh * 0.42f,
                )
                1 -> ColorUtils.blendARGB(accRgb, pearlRgb, 0.12f + midHigh * 0.24f)
                else -> ColorUtils.blendARGB(accRgb, PRISM_AURA_MAGENTA_ARGB, dispMix)
            }
        } else {
            when (layer) {
                0 -> ColorUtils.blendARGB(accRgb, pearlRgb, 0.30f + midHigh * 0.46f)
                1 -> ColorUtils.blendARGB(accRgb, pearlRgb, 0.10f + midHigh * 0.14f)
                else -> warmRgb
            }
        }
        val strokeAlpha = (when (layer) {
            0 -> if (prismSynth) 0.70f else 0.64f
            1 -> if (prismSynth) 0.50f else 0.44f
            else -> if (prismSynth) 0.36f else 0.29f
        } * shimmer * effVis).coerceIn(0f, 0.84f)

        val widthPx = (when (layer) {
            0 -> (if (prismSynth) 1.70f else 1.95f) + midHigh * 0.72f
            1 -> (if (prismSynth) 1.40f else 1.55f) + bass * 0.36f
            else -> (if (prismSynth) 1.20f else 1.30f)
        }).dp.toPx()

        if (layer <= 1 || prismSynth) {
            screenStroke.shader = null
            screenStroke.strokeWidth = widthPx * (if (prismSynth) 3.8f else 3.4f)
            val glowA = when (layer) {
                0 -> if (prismSynth) 0.27f else 0.22f
                1 -> if (prismSynth) 0.17f else 0.13f
                else -> 0.14f * prismDispersion
            }
            screenStroke.color = withArgbAlpha(strokeRgb, glowA * (0.76f + midHigh * 0.46f) * effVis)
            nc.drawPath(silkPath, screenStroke)
        }
        srcStroke.shader = null
        srcStroke.strokeWidth = widthPx
        srcStroke.color = withArgbAlpha(strokeRgb, strokeAlpha)
        nc.drawPath(silkPath, srcStroke)

        // 정교한 광학 필라멘트 하이라이트: 0번 주 리본에 상시 미세 진주광 크레스트 + 1번 리본 보조 광선
        if (layer == 0) {
            val crestStrength = when {
                prismSynth -> maxOf(glassOptics, 0.78f * prismDispersion)
                glassOptics > 0.05f -> glassOptics
                else -> 0.52f
            }
            screenStroke.shader = null
            screenStroke.strokeWidth = (if (prismSynth) 0.95f else 0.82f).dp.toPx()
            screenStroke.color = withArgbAlpha(
                android.graphics.Color.WHITE,
                ((0.26f + midHigh * 0.26f + bass * 0.12f) * effVis * crestStrength).coerceIn(0f, 0.64f),
            )
            nc.drawPath(silkPath, screenStroke)

            // 주 실크 능선 위를 천천히 유영하는 미세 커스틱 광점 6개 (제로 할당, 과하지 않은 절제된 광택)
            val glintVis = ((0.22f + midHigh * 0.52f + rms * 0.26f) * effVis).coerceIn(0f, 0.78f)
            if (glintVis > 0.08f) {
                val glintCount = 6
                val stride = SILK_SAMPLES / glintCount
                val driftFloat = ((phase * 2.1f) % SILK_SAMPLES.toFloat() + SILK_SAMPLES.toFloat()) % SILK_SAMPLES.toFloat()
                val baseShift = driftFloat.toInt()
                val fracShift = driftFloat - baseShift
                val haloR = (3.4f + midHigh * 2.4f).dp.toPx()
                val coreR = (1.15f + midHigh * 0.65f).dp.toPx()
                screenFill.shader = null
                for (g in 0 until glintCount) {
                    val idx0 = (baseShift + g * stride) % SILK_SAMPLES
                    val idx1 = (idx0 + 1) % SILK_SAMPLES
                    val gx = ptX[idx0] + (ptX[idx1] - ptX[idx0]) * fracShift
                    val gy = ptY[idx0] + (ptY[idx1] - ptY[idx0]) * fracShift
                    val pulse = 0.52f + 0.48f * sin(phase * 1.85f + g * 1.18f)
                    val a = (glintVis * pulse).coerceIn(0f, 0.72f)
                    if (a <= 0.04f) continue
                    val glintTint = if (prismSynth && g % 2 == 1) PRISM_AURA_CYAN_ARGB else iceRgb
                    screenFill.color = withArgbAlpha(glintTint, a * 0.26f)
                    nc.drawCircle(gx, gy, haloR, screenFill)
                    screenFill.color = withArgbAlpha(android.graphics.Color.WHITE, (a * 0.82f).coerceAtMost(0.76f))
                    nc.drawCircle(gx, gy, coreR, screenFill)
                }
                screenFill.alpha = 255
            }
        } else if (layer == 1 && (midHigh > 0.14f || prismSynth)) {
            screenStroke.shader = null
            screenStroke.strokeWidth = 0.65.dp.toPx()
            screenStroke.color = withArgbAlpha(iceRgb, ((0.14f + midHigh * 0.18f) * effVis).coerceIn(0f, 0.34f))
            nc.drawPath(silkPath, screenStroke)
        }
    }
    screenStroke.alpha = 255
    srcStroke.alpha = 255
}

/** 빌드 42(클래식) 멜로디 표지 외곽: 제로 할당 네이티브 드로잉. */
private fun DrawScope.drawMelodyCoverAuraBuild42(
    state: ReactiveVisualizerState,
    accent: Color,
    albumTint: Color,
    round: Boolean,
    cornerPx: Float,
    safeReach: Float,
    vis: Float,
    ptX: FloatArray,
    ptY: FloatArray,
    sampleOut: FloatArray,
    glassOptics: Float = 0f,
    prismSynth: Boolean = false,
    prismDispersion: Float = 1f,
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val cy = h * 0.5f
    val halfMin = min(w, h) * 0.5f
    val rms = state.melodyHaloRms
    val bass = state.melodyBreath
    val midHigh = state.melodyShimmer
    val phase = state.silkPhase
    val bands = state.frame.bands
    val cache = state.drawCache
    val silkPath = cache.nativeWavePath
    val nc = drawContext.canvas.nativeCanvas
    val screenFill = cache.screenFillPaint
    val screenStroke = cache.screenStrokePaint
    val srcStroke = cache.srcStrokePaint

    val accRgb = accent.toArgb()
    val albRgb = albumTint.toArgb()

    val haloRadius = halfMin + safeReach * (1.22f + rms * 0.72f)
    val haloRgb = ColorUtils.blendARGB(accRgb, albRgb, 0.34f)
    val haloAlpha = (0.17f + rms * 0.16f + bass * 0.06f) * vis
    if (haloAlpha > 0.008f) {
        screenFill.shader = cache.radial3(0, cx, cy, haloRadius, withArgbAlpha(haloRgb, 1f), 0.68f, withArgbAlpha(accRgb, 0.44f), accRgb, cxBucket = 1, cyBucket = 1)
        screenFill.alpha = (haloAlpha * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx, cy, haloRadius, screenFill)
        screenFill.shader = null
        screenFill.alpha = 255
    }

    cache.ensureContour(w, h, round, cornerPx, SILK_SAMPLES_BUILD42, sampleOut)
    val baseGap = min(safeReach * 0.12f, 3.dp.toPx())
    val maxAmp = (safeReach - baseGap).coerceAtLeast(5.dp.toPx())
    val pearlRgb = ColorUtils.blendARGB(accRgb, android.graphics.Color.WHITE, 0.38f)

    for (layer in 2 downTo 0) {
        val layerFrac = layer / 2f
        val layerOffset = baseGap + layer * min(safeReach * 0.13f, 3.2.dp.toPx())
        val layerPhase = phase * (1f + layer * 0.24f) + layer * 2.094f
        val layerAmp = maxAmp * (0.30f + bass * 0.50f) * (1f - layerFrac * 0.18f)
        val rippleAmp = maxAmp * (0.07f + midHigh * 0.28f) * (0.80f + layerFrac * 0.22f)

        for (i in 0 until SILK_SAMPLES_BUILD42) {
            val u = i.toFloat() / SILK_SAMPLES_BUILD42
            val sym = if (u <= 0.5f) u * 2f else (1f - u) * 2f
            val bIdx = (sym * (bands.size - 1)).toInt().coerceIn(0, bands.size - 1)
            val bandVal = bands[bIdx]

            val angle = u * (2.0 * PI).toFloat()
            val macroWave = sin(angle * (3f + layer) + layerPhase) * 0.5f + 0.5f
            val microRipple = sin(angle * (10f + layer * 3f) - layerPhase * 1.6f) * rippleAmp
            val bandLift = bandVal * maxAmp * (0.26f + bass * 0.28f)

            val outward = ((layerOffset + macroWave * layerAmp + bandLift + microRipple) * cache.bottomSoftClassic[i])
                .coerceIn(1.5.dp.toPx(), safeReach)

            ptX[i] = cache.basePx[i] + cache.rawNx[i] * outward
            ptY[i] = cache.basePy[i] + cache.rawNy[i] * outward
        }

        buildClosedCatmullRomNativePath(silkPath, ptX, ptY, SILK_SAMPLES_BUILD42)

        val shimmer = 0.80f + 0.20f * midHigh
        val strokeRgb = if (prismSynth) {
            val dispMix = (0.62f * prismDispersion).coerceIn(0.32f, 0.86f)
            when (layer) {
                0 -> ColorUtils.blendARGB(ColorUtils.blendARGB(accRgb, PRISM_AURA_CYAN_ARGB, dispMix), pearlRgb, midHigh * 0.42f)
                1 -> accRgb
                else -> ColorUtils.blendARGB(accRgb, PRISM_AURA_MAGENTA_ARGB, dispMix)
            }
        } else {
            when (layer) {
                0 -> ColorUtils.blendARGB(accRgb, pearlRgb, 0.18f + midHigh * 0.45f)
                1 -> ColorUtils.blendARGB(accRgb, albRgb, 0.24f)
                else -> ColorUtils.blendARGB(accRgb, albRgb, 0.48f)
            }
        }
        val strokeAlpha = (when (layer) {
            0 -> if (prismSynth) 0.62f else 0.54f
            1 -> if (prismSynth) 0.40f else 0.34f
            else -> if (prismSynth) 0.28f else 0.21f
        } * shimmer * vis).coerceIn(0f, 0.78f)

        val widthPx = (if (layer == 0) (if (prismSynth) 1.65f else 1.85f) + midHigh * 0.68f else if (layer == 1) 1.35f else 1.15f).dp.toPx()

        if (layer == 0 || prismSynth) {
            screenStroke.shader = null
            screenStroke.strokeWidth = widthPx * (if (prismSynth) 3.6f else 3.2f)
            screenStroke.color = withArgbAlpha(strokeRgb, (if (layer == 0) (0.17f + midHigh * 0.15f) else 0.11f * prismDispersion) * vis)
            nc.drawPath(silkPath, screenStroke)
        }
        srcStroke.shader = null
        srcStroke.strokeWidth = widthPx
        srcStroke.color = withArgbAlpha(strokeRgb, strokeAlpha)
        nc.drawPath(silkPath, srcStroke)

        if (layer == 0) {
            val crestStrength = when {
                prismSynth -> maxOf(glassOptics, 0.76f * prismDispersion)
                glassOptics > 0.05f -> glassOptics
                else -> 0.48f
            }
            screenStroke.shader = null
            screenStroke.strokeWidth = 0.82.dp.toPx()
            screenStroke.color = withArgbAlpha(android.graphics.Color.WHITE, ((0.24f + midHigh * 0.22f) * vis * crestStrength).coerceIn(0f, 0.58f))
            nc.drawPath(silkPath, screenStroke)
        }
    }
    screenStroke.alpha = 255
    srcStroke.alpha = 255
}

/**
 * 베이스 모드 통짜(Solid Seamless Filled) 밀착 스펙트럼 (제로 할당 네이티브 드로잉 & 16-drawPath 패스 통합).
 */
private fun DrawScope.drawBassSolidSpectrum(
    state: ReactiveVisualizerState,
    accent: Color,
    round: Boolean,
    cornerPx: Float,
    safeReach: Float,
    vis: Float,
    ptX: FloatArray,
    ptY: FloatArray,
    glassOptics: Float = 0f,
    prismSynth: Boolean = false,
    prismDispersion: Float = 1f,
) {
    val w = size.width
    val h = size.height
    val accRgb = accent.toArgb()
    val brightDamp = if (accent.luminance() > 0.72f) 0.72f else 1f
    val effVis = vis * brightDamp
    val deepRgb = ColorUtils.blendARGB(accRgb, android.graphics.Color.BLACK, 0.28f)
    val brightRgb = ColorUtils.blendARGB(accRgb, android.graphics.Color.WHITE, 0.36f)
    val offsetPx = state.bassSpectrumOffsetDp.coerceIn(-16f, 16f).dp.toPx()

    val cache = state.drawCache
    val nc = drawContext.canvas.nativeCanvas
    val screenFill = cache.screenFillPaint
    val screenStroke = cache.screenStrokePaint
    val srcFill = cache.srcFillPaint
    val srcStroke = cache.srcStrokePaint
    val fillPath = cache.nativeFillPath
    val crestPath = cache.nativeWavePath
    val echoPath = cache.nativeEchoPath

    val coreR = min(w, h) * 0.58f + safeReach * 0.84f + offsetPx.coerceAtLeast(0f) * 0.35f
    val coreAlpha = ((0.22f + state.bassBounce * 0.22f) * effVis).coerceIn(0f, 1f)
    if (coreAlpha > 0.008f) {
        val c0 = withArgbAlpha(accRgb, 1f)
        val c1 = withArgbAlpha(accRgb, 0.44f)
        screenFill.shader = cache.radial3(2, w * 0.5f, h * 0.5f, coreR, c0, 0.68f, c1, accRgb, cxBucket = 1, cyBucket = 1)
        screenFill.alpha = (coreAlpha * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(w * 0.5f, h * 0.5f, coreR, screenFill)
        screenFill.shader = null
        screenFill.alpha = 255
    }

    // 유리 광학 하이라이트 + 킥 임펄스를 통합한 단일 림 스트로크 색상·두께 계산
    val adaptiveRimRgb = when {
        state.kickImpulse > 0.18f && (glassOptics > 0.05f || prismSynth) -> {
            val whiteMix = ColorUtils.blendARGB(brightRgb, android.graphics.Color.WHITE, (0.48f * maxOf(glassOptics, 0.7f)).coerceIn(0f, 0.60f))
            ColorUtils.blendARGB(whiteMix, 0xFF93C5FD.toInt(), (state.kickImpulse * 0.42f).coerceIn(0f, 0.45f))
        }
        glassOptics > 0.05f || prismSynth -> ColorUtils.blendARGB(brightRgb, android.graphics.Color.WHITE, (0.48f * maxOf(glassOptics, 0.65f)).coerceIn(0f, 0.60f))
        else -> ColorUtils.blendARGB(brightRgb, android.graphics.Color.WHITE, 0.24f)
    }
    val adaptiveRimAlpha = ((0.54f + state.bassBounce * 0.24f + glassOptics * 0.12f + state.kickImpulse * 0.14f) * effVis).coerceIn(0f, 0.90f)
    val adaptiveRimWidth = (1.35f + glassOptics * 0.22f + state.kickImpulse * 0.48f).dp.toPx()
    val crestSpecAlpha = ((0.20f + state.bassBounce * 0.18f + state.kickImpulse * 0.30f) * effVis).coerceIn(0f, 0.62f)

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
        buildClosedCatmullRomNativePath(fillPath, ptX, ptY, count)
        val roundR = (baseR + safeReach).coerceAtLeast(min(w, h) * 0.5f + 4.dp.toPx())
        srcFill.shader = cache.radial3(0, cx, cy, roundR, withArgbAlpha(deepRgb, 0.80f), 0.74f, withArgbAlpha(brightRgb, 0.94f), brightRgb, cxBucket = 1, cyBucket = 1)
        srcFill.alpha = (effVis * 255f).roundToInt().coerceIn(0, 255)
        nc.drawPath(fillPath, srcFill)
        srcFill.shader = null
        srcFill.alpha = 255

        val roundGlowRgb = if (prismSynth) {
            ColorUtils.blendARGB(accRgb, PRISM_AURA_CYAN_ARGB, (0.48f * prismDispersion).coerceIn(0.24f, 0.72f))
        } else {
            accRgb
        }
        screenStroke.shader = null
        screenStroke.strokeWidth = 4.2.dp.toPx()
        screenStroke.color = withArgbAlpha(roundGlowRgb, (0.28f + state.bassBounce * 0.22f) * effVis)
        nc.drawPath(fillPath, screenStroke)

        srcStroke.shader = null
        srcStroke.strokeWidth = adaptiveRimWidth
        srcStroke.color = withArgbAlpha(adaptiveRimRgb, adaptiveRimAlpha)
        nc.drawPath(fillPath, srcStroke)

        if (crestSpecAlpha > 0.04f) {
            screenStroke.shader = null
            screenStroke.strokeWidth = 0.85.dp.toPx()
            screenStroke.color = withArgbAlpha(android.graphics.Color.WHITE, crestSpecAlpha)
            nc.drawPath(fillPath, screenStroke)
        }
        return
    }

    val count = ReactiveVisualizerState.BASS_WAVE_POINTS
    val safeCorner = cornerPx.coerceIn(0f, min(w, h) * 0.42f)
    val inset = maxOf(safeCorner + 1.5.dp.toPx(), 3.dp.toPx()).coerceAtMost(min(w, h) * 0.44f)
    val spanX = (w - inset * 2f).coerceAtLeast(16f)
    val spanY = (h - inset * 2f).coerceAtLeast(16f)
    val minEndBurialPx = 4.5.dp.toPx()
    val tuck = (maxOf(minEndBurialPx, -offsetPx) + 5.dp.toPx()).coerceAtMost(min(w, h) * 0.28f)
    val edgeInsetPx = 2.dp.toPx()
    val glowStrokePx = 4.2.dp.toPx()

    for (side in 0 until 4) {
        val wave = state.sideWave[side]
        val echo = state.sideEcho[side]
        val isHorizontal = side == 0 || side == 2
        val span = if (isHorizontal) spanX else spanY
        val reach = if (side == 2) safeReach * 0.78f else safeReach
        val sideOffsetPx = if (side == 2 && offsetPx > 0f) offsetPx * 0.80f else offsetPx

        // 1) 뒤쪽 잔상 에코 통짜 웨이브 (반투명 광학 잔상)
        fillSideWaveCoords(side, echo, count, inset, span, w, h, reach * 1.08f, sideOffsetPx, minEndBurialPx, ptX, ptY)
        buildOpenSideSolidNativePaths(side, ptX, ptY, count, inset, w, h, tuck, echoPath, crestPath)
        val echoRgb = if (prismSynth) {
            val dispMix = (0.45f * prismDispersion).coerceIn(0.22f, 0.68f)
            if (side == 0 || side == 3) ColorUtils.blendARGB(accRgb, PRISM_AURA_CYAN_ARGB, dispMix)
            else ColorUtils.blendARGB(accRgb, PRISM_AURA_MAGENTA_ARGB, dispMix)
        } else {
            accRgb
        }
        screenFill.shader = null
        screenFill.color = withArgbAlpha(echoRgb, (0.16f + state.bassBounce * 0.14f) * effVis)
        nc.drawPath(echoPath, screenFill)

        // 2) 전면 주 통짜 웨이브 (캐시된 Shader + paint.alpha)
        fillSideWaveCoords(side, wave, count, inset, span, w, h, reach, sideOffsetPx, minEndBurialPx, ptX, ptY)
        buildOpenSideSolidNativePaths(side, ptX, ptY, count, inset, w, h, tuck, fillPath, crestPath)

        val gradReach = (reach + sideOffsetPx.coerceAtLeast(0f)).coerceAtLeast(6.dp.toPx())
        srcFill.shader = cache.bassSideGradient(side, w, h, gradReach, edgeInsetPx, deepRgb, accRgb, brightRgb)
        srcFill.alpha = (effVis * 255f).roundToInt().coerceIn(0, 255)
        nc.drawPath(fillPath, srcFill)
        srcFill.shader = null
        srcFill.alpha = 255

        // 3) 외곽 네온 글로우 + 통합 크레스트 림 하이라이트 + 미세 스펙큘러 엣지
        val spectralGlowRgb = if (prismSynth) {
            val dispMix = (0.58f * prismDispersion).coerceIn(0.30f, 0.84f)
            if (side == 0 || side == 3) {
                ColorUtils.blendARGB(accRgb, PRISM_AURA_CYAN_ARGB, dispMix)
            } else {
                ColorUtils.blendARGB(accRgb, PRISM_AURA_MAGENTA_ARGB, dispMix)
            }
        } else {
            accRgb
        }
        screenStroke.shader = null
        screenStroke.strokeWidth = if (prismSynth) glowStrokePx * 1.15f else glowStrokePx
        screenStroke.color = withArgbAlpha(spectralGlowRgb, (0.26f + state.bassBounce * 0.22f) * effVis)
        nc.drawPath(crestPath, screenStroke)

        srcStroke.shader = null
        srcStroke.strokeWidth = adaptiveRimWidth
        val sideRimRgb = if (prismSynth) {
            ColorUtils.blendARGB(adaptiveRimRgb, spectralGlowRgb, (0.36f * prismDispersion).coerceIn(0.18f, 0.54f))
        } else {
            adaptiveRimRgb
        }
        srcStroke.color = withArgbAlpha(sideRimRgb, adaptiveRimAlpha)
        nc.drawPath(crestPath, srcStroke)

        if (crestSpecAlpha > 0.04f) {
            screenStroke.shader = null
            screenStroke.strokeWidth = 0.82.dp.toPx()
            screenStroke.color = withArgbAlpha(android.graphics.Color.WHITE, crestSpecAlpha)
            nc.drawPath(crestPath, screenStroke)
        }
    }
    screenStroke.alpha = 255
    srcStroke.alpha = 255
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
private fun buildOpenSideSolidNativePaths(
    side: Int,
    ptX: FloatArray,
    ptY: FloatArray,
    count: Int,
    inset: Float,
    w: Float,
    h: Float,
    tuck: Float,
    solidOut: AndroidPath,
    crestOut: AndroidPath,
) {
    solidOut.rewind()
    crestOut.rewind()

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

private fun buildClosedCatmullRomNativePath(path: AndroidPath, ptX: FloatArray, ptY: FloatArray, count: Int) {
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
