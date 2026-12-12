package com.prism.music.custom

import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.Canvas as AndroidCanvas
import android.graphics.ColorMatrix as AndroidColorMatrix
import android.graphics.ColorMatrixColorFilter as AndroidColorMatrixColorFilter
import android.graphics.LinearGradient as AndroidLinearGradient
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient as AndroidRadialGradient
import android.graphics.Shader as AndroidShader
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** 공용 분위기 이펙트 파티클 슬롯 (사전 할당, GC 0). */
internal class MoodParticle(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    var size: Float,
    var phase: Float,
    var depth: Float,
    var rotDeg: Float,
    var rotSpeed: Float,
    var colorSlot: Int,
    var flutterPhase: Float = 0f,
    var flutterRate: Float = 2.4f,
)

/** 베이스 모드 전용 분위기 워프 파티클 슬롯 (사전 할당, 3D 원근 전진, GC 0). */
internal class MoodWarpParticle(
    var angle: Float,
    var radialSpread: Float,
    var z: Float,
    var prevZ: Float,
    var sizeScale: Float,
    var rotDeg: Float,
    var rotSpeed: Float,
    var brightness: Float,
    var colorSlot: Int,
)

internal const val MOOD_PARTICLE_COUNT = 64
internal const val MOOD_WARP_COUNT = 40

private val RAINBOW_RGBS = intArrayOf(
    0xF43F5E,
    0xF97316,
    0xFACC15,
    0x4ADE80,
    0x38BDF8,
    0xA855F7,
)

internal inline fun argb(rgb: Int, alpha: Float): Int {
    val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return (a shl 24) or (rgb and 0x00FFFFFF)
}

internal fun lerpRgb(rgbA: Int, rgbB: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val rA = (rgbA ushr 16) and 0xFF
    val gA = (rgbA ushr 8) and 0xFF
    val bA = rgbA and 0xFF
    val rB = (rgbB ushr 16) and 0xFF
    val gB = (rgbB ushr 8) and 0xFF
    val bB = rgbB and 0xFF
    val r = (rA + (rB - rA) * f + 0.5f).toInt().coerceIn(0, 255)
    val g = (gA + (gB - gA) * f + 0.5f).toInt().coerceIn(0, 255)
    val b = (bA + (bB - bA) * f + 0.5f).toInt().coerceIn(0, 255)
    return (r shl 16) or (g shl 8) or b
}

/**
 * 중앙 가사·재생 컨트롤 영역의 시각적 충돌을 줄이기 위한 부드러운 가독성 감쇠 계수(0.26..1.0).
 * 화면 가장자리는 선명하게 살리고, 중앙 텍스트·버튼 영역에서는 자연스럽게 배경으로 물러나게 합니다.
 */
internal fun centralReadabilityAttenuation(xNorm: Float, yNorm: Float): Float {
    val dx = (xNorm - 0.50f) / 0.42f
    val dy = (yNorm - 0.60f) / 0.34f
    val dist2 = dx * dx + dy * dy
    if (dist2 >= 1.45f) return 1.0f
    val t = ((dist2 - 0.18f) / (1.45f - 0.18f)).coerceIn(0f, 1f)
    val smooth = t * t * (3f - 2f * t)
    return 0.26f + 0.74f * smooth
}

private fun shaderKey(tag: Long, w: Int, h: Int, b0: Int, b1: Int = 0, extra: Int = 0): Long {
    var k = tag * -7046029254386353131L
    k = (k xor w.toLong()) * -7046029254386353131L
    k = (k xor h.toLong()) * -7046029254386353131L
    k = (k xor b0.toLong()) * -7046029254386353131L
    k = (k xor b1.toLong()) * -7046029254386353131L
    k = (k xor extra.toLong()) * -7046029254386353131L
    return k
}

/**
 * 분위기 이펙트 프레임당 메모리 할당 0 (Paint · Path · Shader 캐시).
 */
internal class MoodRenderCache {
    private fun makeAddPaint(style: AndroidPaint.Style): AndroidPaint =
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            this.style = style
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                blendMode = AndroidBlendMode.PLUS
            } else {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
            }
        }

    val addFillPaint: AndroidPaint = makeAddPaint(AndroidPaint.Style.FILL)
    val addStrokePaint: AndroidPaint = makeAddPaint(AndroidPaint.Style.STROKE)
    val srcFillPaint: AndroidPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        style = AndroidPaint.Style.FILL
    }
    val bgPaint: AndroidPaint = AndroidPaint().apply {
        style = AndroidPaint.Style.FILL
        isAntiAlias = false
    }

    private var configuredLightMode: Boolean = false
    private var configuredPrismSynthScreen: Boolean = false
    val isPrismSynth: Boolean get() = configuredPrismSynthScreen
    private val addXfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val screenXfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val lightSurfaceColorFilter = AndroidColorMatrixColorFilter(
        AndroidColorMatrix(
            floatArrayOf(
                0.84f, -0.05f, -0.05f, 0f, -12f,
                -0.05f, 0.84f, -0.05f, 0f, -12f,
                -0.05f, -0.05f, 0.84f, 0f, -12f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )

    /** 다크/라이트 배경 및 PRISM SYNTH(Screen 합성)에 맞춰 파티클 블렌드 모드를 0-할당으로 전환합니다. */
    fun setSurfaceBlendMode(light: Boolean, prismSynthScreen: Boolean) {
        if (configuredLightMode == light && configuredPrismSynthScreen == prismSynthScreen) return
        configuredLightMode = light
        configuredPrismSynthScreen = prismSynthScreen
        if (prismSynthScreen) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                addFillPaint.blendMode = AndroidBlendMode.SCREEN
                addStrokePaint.blendMode = AndroidBlendMode.SCREEN
            } else {
                addFillPaint.xfermode = screenXfermode
                addStrokePaint.xfermode = screenXfermode
            }
            addFillPaint.colorFilter = null
            addStrokePaint.colorFilter = null
        } else if (light) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                addFillPaint.blendMode = AndroidBlendMode.SRC_OVER
                addStrokePaint.blendMode = AndroidBlendMode.SRC_OVER
            } else {
                addFillPaint.xfermode = null
                addStrokePaint.xfermode = null
            }
            addFillPaint.colorFilter = lightSurfaceColorFilter
            addStrokePaint.colorFilter = lightSurfaceColorFilter
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                addFillPaint.blendMode = AndroidBlendMode.PLUS
                addStrokePaint.blendMode = AndroidBlendMode.PLUS
            } else {
                addFillPaint.xfermode = addXfermode
                addStrokePaint.xfermode = addXfermode
            }
            addFillPaint.colorFilter = null
            addStrokePaint.colorFilter = null
        }
    }

    /** 다크/라이트 배경 명도에 맞춰 파티클 블렌드 모드와 명도 보정 필터를 0-할당으로 전환합니다. */
    fun setLightSurface(light: Boolean) {
        setSurfaceBlendMode(light = light, prismSynthScreen = false)
    }

    var maxAmbientParticles: Int = MOOD_PARTICLE_COUNT

    val nativePath: AndroidPath = AndroidPath()
    val auxNativePath: AndroidPath = AndroidPath()

    private val tmpColors2 = IntArray(2)
    private val tmpColors3 = IntArray(3)
    private val tmpColors4 = IntArray(4)
    private val tmpStops3 = floatArrayOf(0f, 0.5f, 1f)
    private val tmpStops4 = floatArrayOf(0f, 0.38f, 0.76f, 1f)

    private var bgShaderKey: Long = 0L
    private var bgShader: AndroidShader? = null

    private var bgShader2Key: Long = 0L
    private var bgShader2: AndroidShader? = null

    private var accentSheenKey: Long = 0L
    private var accentSheenShader: AndroidShader? = null

    private var glassSheenKey: Long = 0L
    private var glassSheenShader: AndroidShader? = null

    private fun updateLinearSlot(
        slot: Int,
        key: Long,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        colors: IntArray,
        stops: FloatArray?,
    ): AndroidShader {
        val currentKey = when (slot) {
            1 -> bgShader2Key
            2 -> accentSheenKey
            3 -> glassSheenKey
            else -> bgShaderKey
        }
        val existing = when (slot) {
            1 -> bgShader2
            2 -> accentSheenShader
            3 -> glassSheenShader
            else -> bgShader
        }
        if (existing != null && currentKey == key) return existing
        val created = AndroidLinearGradient(x0, y0, x1, y1, colors.clone(), stops?.clone(), AndroidShader.TileMode.CLAMP)
        when (slot) {
            1 -> { bgShader2Key = key; bgShader2 = created }
            2 -> { accentSheenKey = key; accentSheenShader = created }
            3 -> { glassSheenKey = key; glassSheenShader = created }
            else -> { bgShaderKey = key; bgShader = created }
        }
        return created
    }

    private fun updateRadialSlot(
        slot: Int,
        key: Long,
        cx: Float,
        cy: Float,
        radius: Float,
        colors: IntArray,
        stops: FloatArray?,
    ): AndroidShader {
        val currentKey = if (slot == 1) bgShader2Key else bgShaderKey
        val existing = if (slot == 1) bgShader2 else bgShader
        if (existing != null && currentKey == key) return existing
        val created = AndroidRadialGradient(cx, cy, radius.coerceAtLeast(1f), colors.clone(), stops?.clone(), AndroidShader.TileMode.CLAMP)
        if (slot == 1) {
            bgShader2Key = key
            bgShader2 = created
        } else {
            bgShaderKey = key
            bgShader = created
        }
        return created
    }

    fun drawVertical2(
        nc: AndroidCanvas,
        tag: Long,
        w: Float,
        y0: Float,
        y1: Float,
        rgb0: Int,
        a0: Float,
        rgb1: Int,
        a1: Float,
        slot: Int = 0,
    ) {
        val b0 = (a0.coerceIn(0f, 1f) * 12f).roundToInt()
        val b1 = (a1.coerceIn(0f, 1f) * 12f).roundToInt()
        if (b0 == 0 && b1 == 0) return
        val wi = w.toInt()
        val hi = maxOf(y1, y0 + 1f).toInt()
        val key = shaderKey(tag, wi, hi, b0, b1, rgb0)
        tmpColors2[0] = argb(rgb0, b0 / 12f)
        tmpColors2[1] = argb(rgb1, b1 / 12f)
        bgPaint.shader = updateLinearSlot(slot, key, 0f, y0, 0f, maxOf(y1, y0 + 1f), tmpColors2, null)
        nc.drawRect(0f, y0, w, y1, bgPaint)
        bgPaint.shader = null
    }

    fun drawVertical3(
        nc: AndroidCanvas,
        tag: Long,
        w: Float,
        h: Float,
        rgb0: Int,
        a0: Float,
        stop1: Float,
        rgb1: Int,
        a1: Float,
        rgb2: Int,
        a2: Float,
    ) {
        val b0 = (a0.coerceIn(0f, 1f) * 12f).roundToInt()
        val b1 = (a1.coerceIn(0f, 1f) * 12f).roundToInt()
        val b2 = (a2.coerceIn(0f, 1f) * 12f).roundToInt()
        val key = shaderKey(tag, w.toInt(), h.toInt(), (b0 shl 6) or b1, b2)
        tmpColors3[0] = argb(rgb0, b0 / 12f)
        tmpColors3[1] = argb(rgb1, b1 / 12f)
        tmpColors3[2] = argb(rgb2, b2 / 12f)
        tmpStops3[0] = 0f
        tmpStops3[1] = stop1
        tmpStops3[2] = 1f
        bgPaint.shader = updateLinearSlot(0, key, 0f, 0f, 0f, h.coerceAtLeast(1f), tmpColors3, tmpStops3)
        nc.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null
    }

    fun drawVertical4(
        nc: AndroidCanvas,
        tag: Long,
        w: Float,
        h: Float,
        rgb0: Int,
        a0: Float,
        stop1: Float,
        rgb1: Int,
        a1: Float,
        stop2: Float,
        rgb2: Int,
        a2: Float,
        rgb3: Int,
        a3: Float,
    ) {
        val b0 = (a0.coerceIn(0f, 1f) * 12f).roundToInt()
        val b1 = (a1.coerceIn(0f, 1f) * 12f).roundToInt()
        val b2 = (a2.coerceIn(0f, 1f) * 12f).roundToInt()
        val b3 = (a3.coerceIn(0f, 1f) * 12f).roundToInt()
        val key = shaderKey(tag, w.toInt(), h.toInt(), (b0 shl 6) or b1, (b2 shl 6) or b3)
        tmpColors4[0] = argb(rgb0, b0 / 12f)
        tmpColors4[1] = argb(rgb1, b1 / 12f)
        tmpColors4[2] = argb(rgb2, b2 / 12f)
        tmpColors4[3] = argb(rgb3, b3 / 12f)
        tmpStops4[0] = 0f
        tmpStops4[1] = stop1
        tmpStops4[2] = stop2
        tmpStops4[3] = 1f
        bgPaint.shader = updateLinearSlot(0, key, 0f, 0f, 0f, h.coerceAtLeast(1f), tmpColors4, tmpStops4)
        nc.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null
    }

    fun drawRadial2(
        nc: AndroidCanvas,
        tag: Long,
        w: Float,
        h: Float,
        cx: Float,
        cy: Float,
        radius: Float,
        rgb0: Int,
        a0: Float,
        rgb1: Int = rgb0,
        slot: Int = 0,
        clipFullScreen: Boolean = false,
    ) {
        val r = radius.coerceAtLeast(1f)
        val aInt = (a0.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        if (aInt <= 2) return
        val key = shaderKey(tag, w.toInt(), h.toInt(), rgb0, rgb1, slot)
        tmpColors2[0] = argb(rgb0, 1f)
        tmpColors2[1] = rgb1 and 0x00FFFFFF
        bgPaint.shader = updateRadialSlot(slot, key, cx, cy, r, tmpColors2, null)
        bgPaint.alpha = aInt
        if (clipFullScreen) nc.drawRect(0f, 0f, w, h, bgPaint)
        else nc.drawCircle(cx, cy, r, bgPaint)
        bgPaint.shader = null
        bgPaint.alpha = 255
    }

    fun drawRadial3(
        nc: AndroidCanvas,
        tag: Long,
        w: Float,
        h: Float,
        cx: Float,
        cy: Float,
        radius: Float,
        rgb0: Int,
        a0: Float,
        stop1: Float,
        rgb1: Int,
        a1: Float,
        slot: Int = 0,
        clipFullScreen: Boolean = false,
    ) {
        val r = radius.coerceAtLeast(1f)
        val b0 = (a0.coerceIn(0f, 1f) * 12f).roundToInt()
        val b1 = (a1.coerceIn(0f, 1f) * 12f).roundToInt()
        if (b0 == 0 && b1 == 0) return
        val key = shaderKey(tag, w.toInt(), h.toInt(), (b0 shl 6) or b1, slot)
        tmpColors3[0] = argb(rgb0, b0 / 12f)
        tmpColors3[1] = argb(rgb1, b1 / 12f)
        tmpColors3[2] = rgb1 and 0x00FFFFFF
        tmpStops3[0] = 0f
        tmpStops3[1] = stop1
        tmpStops3[2] = 1f
        bgPaint.shader = updateRadialSlot(slot, key, cx, cy, r, tmpColors3, tmpStops3)
        if (clipFullScreen) nc.drawRect(0f, 0f, w, h, bgPaint)
        else nc.drawCircle(cx, cy, r, bgPaint)
        bgPaint.shader = null
    }

    fun drawDiagBand3(
        nc: AndroidCanvas,
        tag: Long,
        w: Float,
        h: Float,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        rgbMid: Int,
        aMid: Float,
        strokeWidth: Float,
    ) {
        val aInt = (aMid.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        if (aInt <= 2) return
        val key = shaderKey(tag, w.toInt(), h.toInt(), rgbMid, 1)
        tmpColors3[0] = rgbMid and 0x00FFFFFF
        tmpColors3[1] = argb(rgbMid, 1f)
        tmpColors3[2] = rgbMid and 0x00FFFFFF
        tmpStops3[0] = 0f
        tmpStops3[1] = 0.5f
        tmpStops3[2] = 1f
        val shader = updateLinearSlot(1, key, x0, y0, x1, y1, tmpColors3, tmpStops3)
        addStrokePaint.shader = shader
        addStrokePaint.color = argb(0xFFFFFF, 1f)
        addStrokePaint.alpha = aInt
        addStrokePaint.strokeWidth = strokeWidth
        nc.drawLine(x0, y0, x1, y1, addStrokePaint)
        addStrokePaint.shader = null
        addStrokePaint.alpha = 255
    }
}

/**
 * 사전 빌드된 불변(Immutable) 네이티브 Android 단위 기하 Path 캐시 (기준 반경/길이 = 100f).
 */
internal object MoodNativeShapeCache {
    const val SNOWFLAKE_STROKE_UNIT = 15f
    const val HEXAGON_STROKE_UNIT = 18f

    val sakuraPetalPath = AndroidPath().apply {
        val len = 100f
        val w = 54f
        moveTo(0f, -len * 0.34f)
        cubicTo(w * 0.45f, -len * 0.62f, w, -len * 0.05f, 0f, len * 0.52f)
        cubicTo(-w, -len * 0.05f, -w * 0.45f, -len * 0.62f, 0f, -len * 0.34f)
        close()
    }

    val rosePetalPath = AndroidPath().apply {
        val len = 100f
        val w = 64f
        moveTo(0f, -len * 0.48f)
        cubicTo(w * 1.05f, -len * 0.44f, w * 0.88f, len * 0.35f, 0f, len * 0.48f)
        cubicTo(-w * 0.88f, len * 0.35f, -w * 1.05f, -len * 0.44f, 0f, -len * 0.48f)
        close()
    }

    val mapleLeafPath = AndroidPath().apply {
        val s = 100f
        moveTo(0f, -s * 0.56f)
        lineTo(s * 0.16f, -s * 0.22f)
        lineTo(s * 0.54f, -s * 0.28f)
        lineTo(s * 0.28f, s * 0.04f)
        lineTo(s * 0.42f, s * 0.34f)
        lineTo(s * 0.08f, s * 0.24f)
        lineTo(0f, s * 0.54f)
        lineTo(-s * 0.08f, s * 0.24f)
        lineTo(-s * 0.42f, s * 0.34f)
        lineTo(-s * 0.28f, s * 0.04f)
        lineTo(-s * 0.54f, -s * 0.28f)
        lineTo(-s * 0.16f, -s * 0.22f)
        close()
    }

    val organicLeafPath = AndroidPath().apply {
        val len = 100f
        val w = 44f
        moveTo(0f, -len * 0.52f)
        cubicTo(w, -len * 0.18f, w, len * 0.24f, 0f, len * 0.52f)
        cubicTo(-w, len * 0.24f, -w, -len * 0.18f, 0f, -len * 0.52f)
        close()
    }

    val snowflakePath = AndroidPath().apply {
        val r = 100f
        for (k in 0 until 6) {
            val a = k * (PI.toFloat() / 3f)
            val ca = cos(a)
            val sa = sin(a)
            moveTo(0f, 0f)
            lineTo(ca * r, sa * r)
            val midX = ca * r * 0.58f
            val midY = sa * r * 0.58f
            val bLen = r * 0.28f
            val ba1 = a + 0.58f
            val ba2 = a - 0.58f
            moveTo(midX, midY)
            lineTo(midX + cos(ba1) * bLen, midY + sin(ba1) * bLen)
            moveTo(midX, midY)
            lineTo(midX + cos(ba2) * bLen, midY + sin(ba2) * bLen)
        }
    }

    val fourPointStarPath = AndroidPath().apply {
        val arm = 100f
        val inner = 24f
        moveTo(0f, -arm)
        lineTo(inner, -inner)
        lineTo(arm, 0f)
        lineTo(inner, inner)
        lineTo(0f, arm)
        lineTo(-inner, inner)
        lineTo(-arm, 0f)
        lineTo(-inner, -inner)
        close()
    }

    val heartPath = AndroidPath().apply {
        val sz = 100f
        moveTo(0f, sz * 0.42f)
        cubicTo(-sz * 0.96f, -sz * 0.18f, -sz * 0.48f, -sz * 0.94f, 0f, -sz * 0.30f)
        cubicTo(sz * 0.48f, -sz * 0.94f, sz * 0.96f, -sz * 0.18f, 0f, sz * 0.42f)
        close()
    }

    val hexagonPath = AndroidPath().apply {
        val r = 100f
        for (i in 0 until 6) {
            val a = i * (PI.toFloat() / 3f)
            val px = cos(a) * r
            val py = sin(a) * r
            if (i == 0) moveTo(px, py) else lineTo(px, py)
        }
        close()
    }

    val diamondPath = AndroidPath().apply {
        val r = 100f
        moveTo(0f, -r)
        lineTo(r * 0.68f, 0f)
        lineTo(0f, r)
        lineTo(-r * 0.68f, 0f)
        close()
    }

    val lanternPath = AndroidPath().apply {
        val w = 100f
        val h = 128f
        moveTo(-w * 0.46f, -h * 0.48f)
        cubicTo(-w * 0.56f, -h * 0.12f, -w * 0.34f, h * 0.36f, -w * 0.24f, h * 0.48f)
        lineTo(w * 0.24f, h * 0.48f)
        cubicTo(w * 0.34f, h * 0.36f, w * 0.56f, -h * 0.12f, w * 0.46f, -h * 0.48f)
        cubicTo(w * 0.22f, -h * 0.60f, -w * 0.22f, -h * 0.60f, -w * 0.46f, -h * 0.48f)
        close()
    }

    val butterflyPath = AndroidPath().apply {
        val wx = 100f
        val sz = 100f
        moveTo(0f, 0f)
        cubicTo(wx * 0.55f, -sz * 0.88f, wx * 1.15f, -sz * 0.25f, wx * 0.42f, sz * 0.12f)
        cubicTo(wx * 0.85f, sz * 0.45f, wx * 0.35f, sz * 0.76f, 0f, sz * 0.22f)
        cubicTo(-wx * 0.35f, sz * 0.76f, -wx * 0.85f, sz * 0.45f, -wx * 0.42f, sz * 0.12f)
        cubicTo(-wx * 1.15f, -sz * 0.25f, -wx * 0.55f, -sz * 0.88f, 0f, 0f)
        close()
    }
}

internal inline fun drawNativeFillShape(
    nc: AndroidCanvas,
    shape: AndroidPath,
    cx: Float,
    cy: Float,
    scaleX: Float,
    scaleY: Float,
    rotDeg: Float,
    colorArgb: Int,
    paint: AndroidPaint,
) {
    paint.color = colorArgb
    nc.save()
    nc.translate(cx, cy)
    if (rotDeg != 0f) nc.rotate(rotDeg)
    nc.scale(scaleX, scaleY)
    nc.drawPath(shape, paint)
    nc.restore()
}

internal fun drawNativeTaperedStreak(
    nc: AndroidCanvas,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    rgb: Int,
    alpha: Float,
    strokeWidth: Float,
    paint: AndroidPaint,
) {
    val a = (alpha * 0.88f).coerceIn(0f, 1f)
    if (a <= 0.008f) return
    val mx = (x0 + x1) * 0.5f
    val my = (y0 + y1) * 0.5f
    paint.color = argb(rgb, a * 0.34f)
    paint.strokeWidth = strokeWidth * 0.85f
    nc.drawLine(x0, y0, x1, y1, paint)
    paint.color = argb(rgb, a)
    paint.strokeWidth = strokeWidth
    nc.drawLine(mx, my, x1, y1, paint)
}

private val SOFT_ORB_GRADIENT by lazy {
    android.graphics.RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            0xFFFFFFFF.toInt(),
            0xD6FFFFFF.toInt(),
            0x6EFFFFFF.toInt(),
            0x1EFFFFFF.toInt(),
            0x00FFFFFF,
        ),
        floatArrayOf(0f, 0.24f, 0.52f, 0.78f, 1f),
        android.graphics.Shader.TileMode.CLAMP,
    )
}
private val SOFT_ORB_MATRIX = android.graphics.Matrix()
private val SOFT_ORB_FILTERS = HashMap<Int, android.graphics.ColorFilter>(32)

internal fun drawNativeSoftOrb(
    nc: AndroidCanvas,
    cx: Float,
    cy: Float,
    radius: Float,
    rgb: Int,
    alpha: Float,
    paint: AndroidPaint,
) {
    val a = (alpha * 0.92f).coerceIn(0f, 1f)
    if (a <= 0.006f || radius <= 0.5f) return
    SOFT_ORB_MATRIX.setScale(radius, radius)
    SOFT_ORB_MATRIX.postTranslate(cx, cy)
    SOFT_ORB_GRADIENT.setLocalMatrix(SOFT_ORB_MATRIX)
    val filter = SOFT_ORB_FILTERS.getOrPut(rgb and 0xFFFFFF) {
        android.graphics.PorterDuffColorFilter(argb(rgb, 1f), android.graphics.PorterDuff.Mode.SRC_IN)
    }
    val prevShader = paint.shader
    val prevFilter = paint.colorFilter
    val prevAlpha = paint.alpha
    val prevColor = paint.color
    paint.shader = SOFT_ORB_GRADIENT
    paint.colorFilter = filter
    paint.alpha = (a * 255f).toInt().coerceIn(1, 255)
    nc.drawCircle(cx, cy, radius, paint)
    paint.shader = prevShader
    paint.colorFilter = prevFilter
    paint.color = prevColor
    paint.alpha = prevAlpha
}

private var organicWindClock = 0f

/** 다중 조화파 유기적 기류장(Curl/Gust Wind Field) — 직선 반복 없이 자연스러운 바람 흐름 생성 */
private inline fun sampleOrganicWind(x: Float, y: Float, clock: Float): Float =
    (sin(clock * 0.48f + y * 3.1f) * 0.58f + cos(clock * 0.79f - x * 2.6f + y * 1.4f) * 0.42f)

internal fun stepMoodParticles(
    particles: Array<MoodParticle>,
    dt: Float,
    theme: MoodEffectTheme?,
) {
    organicWindClock = (organicWindClock + dt) % 10_000f
    val upward = when (theme) {
        null,
        MoodEffectTheme.LOVE,
        MoodEffectTheme.FIRE,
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
    val fastFall = when (theme) {
        MoodEffectTheme.RAIN,
        MoodEffectTheme.STORM,
        MoodEffectTheme.CYBER,
        MoodEffectTheme.CITY_RAIN,
        MoodEffectTheme.BLIZZARD,
        MoodEffectTheme.THUNDER_CLOUD -> true
        else -> false
    }
    val crossWind = when (theme) {
        MoodEffectTheme.DESERT,
        MoodEffectTheme.CLOUD_SKY,
        MoodEffectTheme.MIDNIGHT_DRIVE,
        MoodEffectTheme.MIST_FOG,
        MoodEffectTheme.PAPER_PLANE -> true
        else -> false
    }

    for (i in particles.indices) {
        val p = particles[i]
        val speedScale = p.vy.coerceIn(0.65f, 1.45f)
        val gust = sampleOrganicWind(p.x, p.y, organicWindClock)
        p.flutterPhase = (p.flutterPhase + p.flutterRate * dt) % 628.3185f

        when {
            crossWind -> {
                val vxMul = when (theme) {
                    MoodEffectTheme.MIDNIGHT_DRIVE -> 0.92f
                    MoodEffectTheme.PAPER_PLANE -> 0.34f
                    MoodEffectTheme.CLOUD_SKY, MoodEffectTheme.MIST_FOG -> 0.045f
                    else -> 0.30f
                }
                p.x += (vxMul + (if (theme == MoodEffectTheme.CLOUD_SKY || theme == MoodEffectTheme.MIST_FOG) 0.02f else 0.24f) * p.depth) * speedScale * dt
                p.y += (sin(p.phase + p.x * 6.8f) * 0.026f + gust * 0.018f + p.vx * 0.22f) * dt
                p.rotDeg = (p.rotDeg + p.rotSpeed * dt) % 360f
                if (p.x > 1.08f) {
                    val seq = ++particleRecycleSeq
                    p.x = -0.06f - moodHash01(seq * 1597 + i * 31) * 0.10f
                    p.y = 0.05f + moodHash01(seq * 4813 + i * 97) * 0.88f
                    p.phase = moodHash01(seq * 7121 + i * 53) * 6.2831853f
                    p.vy = 0.72f + moodHash01(seq * 3371 + i * 61) * 0.58f
                }
            }

            fastFall -> {
                val wind = when (theme) {
                    MoodEffectTheme.STORM -> -0.19f + gust * 0.045f
                    MoodEffectTheme.BLIZZARD -> -0.34f + gust * 0.09f
                    MoodEffectTheme.CYBER -> 0f
                    else -> -0.095f + gust * 0.028f
                }
                val speedY = when (theme) {
                    MoodEffectTheme.CYBER -> 0.34f + 0.28f * p.depth
                    MoodEffectTheme.STORM -> 1.08f + 0.65f * p.depth
                    MoodEffectTheme.BLIZZARD -> 0.42f + 0.34f * p.depth
                    MoodEffectTheme.THUNDER_CLOUD -> 0.52f + 0.36f * p.depth
                    else -> 0.88f + 0.56f * p.depth
                }
                val xDrift = if (theme == MoodEffectTheme.CYBER) 0f else (wind + p.vx * 0.45f) * p.depth
                p.x += xDrift * dt
                p.y += speedY * speedScale * dt
                if (theme == MoodEffectTheme.BLIZZARD) {
                    p.rotDeg = (p.rotDeg + p.rotSpeed * 1.4f * dt) % 360f
                }
            }

            upward -> {
                val swayAmp = when (theme) {
                    MoodEffectTheme.BUTTERFLY -> 0.088f
                    MoodEffectTheme.DANDELION -> 0.062f
                    else -> 0.036f
                }
                val swayFreq = 4.0f + p.depth * 2.4f
                val sway = sin(p.phase + p.y * swayFreq) * swayAmp * p.depth + gust * 0.028f * p.depth + p.vx * 0.42f
                p.x += sway * dt
                val speedY = when (theme) {
                    MoodEffectTheme.FIRE -> 0.24f + 0.18f * p.depth
                    MoodEffectTheme.FIRE_SPARKS -> 0.34f + 0.26f * p.depth
                    MoodEffectTheme.LANTERN -> 0.046f + 0.038f * p.depth
                    MoodEffectTheme.BUTTERFLY -> 0.055f + 0.042f * p.depth
                    MoodEffectTheme.DANDELION -> 0.042f + 0.034f * p.depth
                    MoodEffectTheme.COFFEE_CAFE, MoodEffectTheme.CANDLELIGHT -> 0.026f + 0.020f * p.depth
                    MoodEffectTheme.LOVE -> 0.072f + 0.058f * p.depth
                    MoodEffectTheme.FIREFLY -> 0.034f + 0.026f * p.depth
                    MoodEffectTheme.OCEAN, MoodEffectTheme.UNDERWATER -> 0.052f + 0.042f * p.depth
                    MoodEffectTheme.DAWN, MoodEffectTheme.SPRING, MoodEffectTheme.GOLD_LUXURY, MoodEffectTheme.GOLDEN_HOUR -> 0.036f + 0.028f * p.depth
                    MoodEffectTheme.PASTEL_CLOUDS -> 0.022f + 0.018f * p.depth
                    MoodEffectTheme.SUMMER -> 0.045f + 0.032f * p.depth
                    null -> 0.032f + 0.024f * p.depth
                    else -> 0.042f + 0.032f * p.depth
                }
                p.y -= speedY * speedScale * dt
                p.rotDeg = (p.rotDeg + p.rotSpeed * dt) % 360f
            }

            else -> {
                val swayFreq = 3.4f + p.depth * 1.9f
                val drift = when (theme) {
                    MoodEffectTheme.CHERRY_BLOSSOM,
                    MoodEffectTheme.AUTUMN,
                    MoodEffectTheme.ROSE,
                    MoodEffectTheme.FOREST,
                    MoodEffectTheme.SUNFLOWER,
                    MoodEffectTheme.WISTERIA,
                    MoodEffectTheme.BAMBOO_WIND -> 0.042f + sin(p.phase + p.y * swayFreq) * 0.048f + gust * 0.036f + p.vx * 0.50f
                    MoodEffectTheme.SPACE,
                    MoodEffectTheme.NIGHT_SKY,
                    MoodEffectTheme.AURORA,
                    MoodEffectTheme.MOONLIGHT,
                    MoodEffectTheme.BLOOD_MOON,
                    MoodEffectTheme.NOSTALGIA,
                    MoodEffectTheme.RAINBOW,
                    MoodEffectTheme.WATER_RIPPLE,
                    MoodEffectTheme.METEOR_SHOWER,
                    MoodEffectTheme.COSMIC_DUST,
                    MoodEffectTheme.SUN_GLINT,
                    MoodEffectTheme.CRYSTAL_PRISM,
                    MoodEffectTheme.VINYL_LOUNGE,
                    MoodEffectTheme.MIDNIGHT_OCEAN -> sin(p.phase + p.y * 2.8f) * 0.018f + gust * 0.014f + p.vx * 0.24f
                    else -> sin(p.phase + p.y * swayFreq) * 0.026f + gust * 0.024f + p.vx * 0.42f
                }
                val fallRate = when (theme) {
                    MoodEffectTheme.SNOW, MoodEffectTheme.WINTER, MoodEffectTheme.SNOWY_NIGHT -> 0.064f + 0.052f * p.depth
                    MoodEffectTheme.CHERRY_BLOSSOM,
                    MoodEffectTheme.AUTUMN,
                    MoodEffectTheme.ROSE,
                    MoodEffectTheme.FOREST,
                    MoodEffectTheme.SUNFLOWER,
                    MoodEffectTheme.WISTERIA,
                    MoodEffectTheme.BAMBOO_WIND -> 0.078f + 0.056f * p.depth
                    MoodEffectTheme.BREAKUP -> 0.15f + 0.11f * p.depth
                    MoodEffectTheme.SPACE,
                    MoodEffectTheme.NIGHT_SKY,
                    MoodEffectTheme.AURORA,
                    MoodEffectTheme.MOONLIGHT,
                    MoodEffectTheme.BLOOD_MOON,
                    MoodEffectTheme.NOSTALGIA,
                    MoodEffectTheme.RAINBOW,
                    MoodEffectTheme.WATER_RIPPLE,
                    MoodEffectTheme.METEOR_SHOWER,
                    MoodEffectTheme.COSMIC_DUST,
                    MoodEffectTheme.SUN_GLINT,
                    MoodEffectTheme.CRYSTAL_PRISM,
                    MoodEffectTheme.VINYL_LOUNGE,
                    MoodEffectTheme.MIDNIGHT_OCEAN -> 0.016f + 0.018f * p.depth
                    else -> 0.050f + 0.036f * p.depth
                }
                p.x += drift * p.depth * dt
                p.y += fallRate * speedScale * dt
                p.rotDeg = (p.rotDeg + p.rotSpeed * dt) % 360f
            }
        }

        if (!crossWind) {
            if (upward && p.y < -0.08f) {
                val seq = ++particleRecycleSeq
                p.y = 1.04f + moodHash01(seq * 2089 + i * 37) * 0.14f
                p.x = moodHash01(seq * 6311 + i * 83)
                p.phase = moodHash01(seq * 9431 + i * 47) * 6.2831853f
                p.vy = 0.72f + moodHash01(seq * 3371 + i * 61) * 0.58f
                p.vx = (moodHash01(seq * 5119 + i * 29) - 0.5f) * 0.055f
            } else if (!upward && p.y > 1.08f) {
                val seq = ++particleRecycleSeq
                p.y = -0.04f - moodHash01(seq * 2089 + i * 37) * 0.14f
                p.x = moodHash01(seq * 6311 + i * 83)
                p.phase = moodHash01(seq * 9431 + i * 47) * 6.2831853f
                p.vy = 0.72f + moodHash01(seq * 3371 + i * 61) * 0.58f
                p.vx = (moodHash01(seq * 5119 + i * 29) - 0.5f) * 0.055f
            }
            if (p.x < -0.08f) p.x += 1.12f
            else if (p.x > 1.08f) p.x -= 1.12f
        }
    }
}

private var particleRecycleSeq = 0

private var warpRecycleCounter = 0

internal fun stepMoodWarpParticles(
    warpParticles: Array<MoodWarpParticle>,
    dt: Float,
    bassBounce: Float,
    bassSpeedMultiplier: Float,
    theme: MoodEffectTheme?,
) {
    val themeMul = when (theme) {
        MoodEffectTheme.CHERRY_BLOSSOM,
        MoodEffectTheme.SNOW,
        MoodEffectTheme.SNOWY_NIGHT,
        MoodEffectTheme.MOONLIGHT,
        MoodEffectTheme.DREAM,
        MoodEffectTheme.NOSTALGIA,
        MoodEffectTheme.BREAKUP,
        MoodEffectTheme.LANTERN,
        MoodEffectTheme.COFFEE_CAFE -> 0.72f
        MoodEffectTheme.NEON_CITY,
        MoodEffectTheme.MIDNIGHT_DRIVE,
        MoodEffectTheme.CYBER,
        MoodEffectTheme.STORM,
        MoodEffectTheme.FIREWORKS,
        MoodEffectTheme.CLUB,
        MoodEffectTheme.RAINBOW -> 1.26f
        else -> 1.0f
    }
    val speedMul = (bassSpeedMultiplier * themeMul).coerceIn(0.25f, 3.4f)
    val speed = (0.34f + bassBounce * 0.78f) * speedMul
    val swirlRate = when (theme) {
        MoodEffectTheme.CHERRY_BLOSSOM,
        MoodEffectTheme.AUTUMN,
        MoodEffectTheme.ROSE,
        MoodEffectTheme.FOREST,
        MoodEffectTheme.SUNFLOWER,
        MoodEffectTheme.SNOW,
        MoodEffectTheme.SNOWY_NIGHT,
        MoodEffectTheme.OCEAN,
        MoodEffectTheme.BUTTERFLY,
        MoodEffectTheme.UNDERWATER -> 0.34f
        MoodEffectTheme.FIREFLY, MoodEffectTheme.AURORA, MoodEffectTheme.ANIME_MAGIC -> 0.22f
        else -> 0f
    }

    for (wp in warpParticles) {
        wp.prevZ = wp.z
        wp.z -= speed * (1.28f - wp.z * 0.56f) * dt
        wp.rotDeg = (wp.rotDeg + wp.rotSpeed * dt) % 360f
        if (swirlRate > 0f) {
            wp.angle += swirlRate * dt * (if (wp.colorSlot % 2 == 0) 1f else -1f)
        }
        if (wp.z <= 0.05f) {
            warpRecycleCounter++
            wp.z = 0.96f + ((warpRecycleCounter * 0.137f) % 0.06f)
            wp.prevZ = wp.z
            wp.angle = ((wp.angle + 2.3999632f + warpRecycleCounter * 0.07f) % (2.0 * PI).toFloat())
            wp.radialSpread = 0.34f + (((warpRecycleCounter * 0.618034f) % 1f) * 1.22f)
        }
    }
}

// ---------------------------------------------------------------------------- 일반 / 멜로디 / 오토 멀티레이어 분위기 렌더러 (42종, 0-GC Native Canvas)

internal fun DrawScope.drawMoodAmbientTheme(
    theme: MoodEffectTheme,
    particles: Array<MoodParticle>,
    cache: MoodRenderCache,
    t: Float,
    vis: Float,
    bassBounce: Float,
    rms: Float,
    midHigh: Float,
    accentColor: Color = Color.Unspecified,
    glassOptics: Float = 0f,
    crystalBoost: Float = 0f,
) {
    val w = size.width
    val h = size.height
    if (w <= 2f || h <= 2f) return

    val d = density
    val capped = vis.coerceIn(0f, 1.4f)
    val audioLift = 1f + rms * 0.24f + midHigh * 0.14f
    val pCount = min(particles.size, cache.maxAmbientParticles)
    val nc = drawContext.canvas.nativeCanvas
    val fillP = cache.addFillPaint
    val strokeP = cache.addStrokePaint
    val path = cache.nativePath
    val auxPath = cache.auxNativePath

    when (theme) {
        MoodEffectTheme.RAIN -> {
            cache.drawVertical3(
                nc, 101L, w, h,
                0x0F2942, (0.15f * capped).coerceAtMost(0.22f),
                0.5f, 0x0F2942, 0f,
                0x2B5876, (0.13f * capped).coerceAtMost(0.20f),
            )
            val prismTone = cache.isPrismSynth
            for (i in 0 until min(36, pCount)) {
                val p = particles[i]
                val x1 = p.x * w
                val y1 = p.y * h
                val readSafe = if (prismTone) centralReadabilityAttenuation(p.x, p.y) else 1f
                if (prismTone) {
                    // PRISM SYNTH: 날카로운 세로 빗줄기 대신 부드러운 원형 프리즘 더스트 + 극미세 짧은 물방울 톤으로 정제
                    val alpha = ((0.18f + 0.24f * p.depth) * capped * 0.52f * readSafe).coerceIn(0f, 0.22f)
                    val col = if (i % 4 == 0) 0xE0F2FE else 0x93C5FD
                    if (i % 3 != 0) {
                        drawNativeSoftOrb(nc, x1, y1, (3.2f + p.size * 2.8f) * d, col, alpha * 0.92f, fillP)
                    } else {
                        val shortStreak = (6.5f + 9.5f * p.depth) * d
                        val dx = -shortStreak * 0.14f
                        drawNativeTaperedStreak(nc, x1, y1, x1 + dx, y1 + shortStreak, col, alpha * 0.72f, (0.65f + 0.42f * p.depth) * d, strokeP)
                    }
                } else if (i % 7 == 0) {
                    fillP.color = argb(0x93C5FD, (0.10f * p.depth * capped).coerceAtMost(0.16f))
                    nc.drawCircle(x1, y1, (3.5f + p.size * 3.0f) * d, fillP)
                } else {
                    val streak = (17f + 28f * p.depth) * d
                    val dx = -streak * 0.15f
                    val alpha = ((0.18f + 0.24f * p.depth) * capped).coerceIn(0f, 0.46f)
                    val col = if (i % 4 == 0) 0xE0F2FE else 0x93C5FD
                    drawNativeTaperedStreak(nc, x1, y1, x1 + dx, y1 + streak, col, alpha, (0.85f + 0.65f * p.depth) * d, strokeP)
                }
            }
            strokeP.strokeWidth = 1.1f * d
            for (r in 0 until 4) {
                val cycle = (t * 0.58f + r * 0.24f) % 1f
                val rx = w * (0.12f + ((r * 0.22f) % 0.76f))
                val ry = h * (0.70f + (r % 3) * 0.08f)
                val rad = (5f + cycle * 28f) * d
                val ra = ((1f - cycle) * (1f - cycle) * 0.24f * capped).coerceIn(0f, 0.28f)
                strokeP.color = argb(0xBAE6FD, ra)
                nc.drawCircle(rx, ry, rad, strokeP)
            }
        }

        MoodEffectTheme.SNOW -> {
            cache.drawVertical3(
                nc, 102L, w, h,
                0xBAE6FD, (0.10f * capped).coerceAtMost(0.16f),
                0.5f, 0xBAE6FD, 0f,
                0xE0F2FE, (0.09f * capped).coerceAtMost(0.14f),
            )
            strokeP.strokeWidth = MoodNativeShapeCache.SNOWFLAKE_STROKE_UNIT
            for (i in 0 until min(36, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val alpha = ((0.24f + 0.34f * p.depth) * capped).coerceIn(0f, 0.64f)
                if (i % 4 == 0) {
                    val sc = ((4.5f + p.size * 3.6f) * d) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.snowflakePath, cx, cy, sc, sc, p.rotDeg, argb(0xFFFFFF, alpha * 0.88f), strokeP)
                } else {
                    val rad = (1.5f + p.size * 2.0f * p.depth) * d
                    fillP.color = argb(0xBAE6FD, alpha * 0.24f)
                    nc.drawCircle(cx, cy, rad * 2.4f, fillP)
                    fillP.color = argb(0xFFFFFF, alpha * 0.90f)
                    nc.drawCircle(cx, cy, rad, fillP)
                }
            }
        }

        MoodEffectTheme.NIGHT_SKY -> {
            cache.drawRadial3(
                nc, 103L, w, h,
                w * 0.5f, h * 0.28f, h * 0.78f,
                0x3730A3, (0.20f * capped).coerceAtMost(0.28f),
                0.65f, 0x1E1B4B, (0.10f * capped).coerceAtMost(0.18f),
            )
            cache.drawDiagBand3(
                nc, 104L, w, h,
                0f, h * 0.65f, w, h * 0.08f,
                0x6366F1, (0.10f * capped).coerceAtMost(0.15f),
                72f * d,
            )
            for (i in 0 until 34) {
                val sx = moodHash01(i * 2311 + 19) * w
                val sy = (moodHash01(i * 7547 + 89) * 0.78f + 0.03f) * h
                val twinkle = 0.35f + 0.65f * ((sin(t * (1.6f + (i % 5) * 0.55f) + i * 1.9f) + 1f) * 0.5f)
                val a = (twinkle * (0.45f + midHigh * 0.22f) * capped).coerceIn(0f, 0.68f)
                val starCol = when (i % 4) {
                    0 -> 0xC4B5FD
                    1 -> 0xBAE6FD
                    else -> 0xF8FAFC
                }
                if (i % 5 == 0) {
                    val sc = (((4.2f + (i % 3) * 1.8f) * d) * (0.85f + 0.3f * twinkle)) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, sx, sy, sc, sc, 0f, argb(starCol, a), fillP)
                } else {
                    val r = (0.85f + (i % 3) * 0.6f) * d
                    fillP.color = argb(starCol, a * 0.28f)
                    nc.drawCircle(sx, sy, r * 2.5f, fillP)
                    fillP.color = argb(starCol, a * 0.90f)
                    nc.drawCircle(sx, sy, r, fillP)
                }
            }
            for (m in 0 until 2) {
                val cycle = (t * 0.20f + m * 0.48f) % 1f
                if (cycle < 0.28f) {
                    val mt = cycle / 0.28f
                    val startX = w * (if (m == 0) 0.85f else 0.55f)
                    val sx = startX - mt * w * 0.52f
                    val sy = h * (0.06f + m * 0.10f + mt * 0.24f)
                    val ma = (sin(mt * PI.toFloat()) * 0.72f * capped).coerceIn(0f, 0.74f)
                    drawNativeTaperedStreak(nc, sx + 56f * d, sy - 26f * d, sx, sy, 0xE0E7FF, ma, 2.0f * d, strokeP)
                    fillP.color = argb(0xFFFFFF, ma)
                    nc.drawCircle(sx, sy, 2.1f * d, fillP)
                }
            }
        }

        MoodEffectTheme.CHERRY_BLOSSOM -> {
            cache.drawVertical3(
                nc, 105L, w, h,
                0xF472B6, (0.12f * capped).coerceAtMost(0.18f),
                0.55f, 0xF472B6, 0f,
                0xFBCFE8, (0.10f * capped).coerceAtMost(0.16f),
            )
            for (i in 0 until min(42, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val len = (4.8f + p.size * 4.4f * p.depth) * d
                val a = ((0.26f + 0.38f * p.depth) * capped).coerceIn(0f, 0.70f)
                if (p.depth < 0.44f || i % 6 == 0) {
                    // 원경 소프트 보케 꽃잎 빛망울
                    drawNativeSoftOrb(nc, cx, cy, (2.2f + p.size * 2.4f) * d, 0xFBCFE8, a * 0.65f, fillP)
                } else {
                    val col = when (i % 3) {
                        0 -> 0xFCE7F3
                        1 -> 0xF9A8D4
                        else -> 0xF472B6
                    }
                    // 3D 공중 나풀거림(Flutter Foreshortening)
                    val flutter = 0.28f + 0.72f * abs(cos(p.flutterPhase))
                    val sc = len / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.sakuraPetalPath, cx, cy, sc * flutter, sc, p.rotDeg, argb(col, a), fillP)
                }
            }
        }

        MoodEffectTheme.OCEAN -> {
            val rayAlpha = (0.11f * capped).coerceAtMost(0.16f)
            val rayWidth = 34f * d
            for (ray in 0 until 3) {
                val rx = w * (0.24f + ray * 0.26f + sin(t * 0.35f + ray) * 0.05f)
                drawNativeTaperedStreak(nc, rx - w * 0.14f, h * 0.62f, rx, 0f, 0xBAE6FD, rayAlpha, rayWidth, strokeP)
            }
            strokeP.strokeWidth = 1.3f * d
            for (layer in 0..2) {
                val baseY = h * (0.75f + layer * 0.06f)
                val amp = (9f + layer * 4.5f) * d * (1f + bassBounce * 0.25f)
                val speed = 0.95f + layer * 0.35f
                path.rewind()
                auxPath.rewind()
                path.moveTo(0f, h)
                path.lineTo(0f, baseY)
                var x = 0f
                val step = (w / 12f).coerceAtLeast(18f)
                var first = true
                while (x <= w + step) {
                    val u = x / w.coerceAtLeast(1f)
                    val y = baseY + sin(u * 2f * PI.toFloat() * (1.35f + layer * 0.28f) + t * speed + layer * 1.4f) * amp
                    path.lineTo(x, y)
                    if (first) { auxPath.moveTo(x, y); first = false } else auxPath.lineTo(x, y)
                    x += step
                }
                path.lineTo(w, h)
                path.close()
                val wa = ((0.14f - layer * 0.025f) * capped).coerceIn(0f, 0.22f)
                fillP.color = argb(0x38BDF8, wa * 0.68f)
                nc.drawPath(path, fillP)
                strokeP.color = argb(0xBAE6FD, wa * 1.3f)
                nc.drawPath(auxPath, strokeP)
            }
            strokeP.strokeWidth = 1.1f * d
            for (i in 0 until min(16, pCount)) {
                val p = particles[i]
                strokeP.color = argb(0xBAE6FD, (0.32f * p.depth * capped).coerceIn(0f, 0.44f))
                nc.drawCircle(p.x * w, p.y * h, (1.6f + p.size * 1.8f) * d, strokeP)
            }
        }

        MoodEffectTheme.SPRING -> {
            cache.drawRadial3(
                nc, 106L, w, h,
                w * 0.22f, h * 0.20f, w * 0.80f,
                0x86EFAC, (0.16f * capped).coerceAtMost(0.24f),
                0.65f, 0xFEF08A, (0.08f * capped).coerceAtMost(0.14f),
            )
            for (i in 0 until min(26, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val a = ((0.30f + 0.28f * p.depth) * capped).coerceIn(0f, 0.54f)
                when (i % 3) {
                    0 -> {
                        val sc = ((4.2f + p.size * 2.5f) * d) / 100f
                        drawNativeFillShape(nc, MoodNativeShapeCache.organicLeafPath, cx, cy, sc, sc, p.rotDeg, argb(0x86EFAC, a), fillP)
                    }
                    1 -> {
                        fillP.color = argb(0xFDE68A, a * 0.82f)
                        nc.drawCircle(cx, cy, (1.8f + p.size * 1.6f) * d, fillP)
                    }
                    else -> {
                        val sc = ((3.8f + p.size * 2.2f) * d) / 100f
                        drawNativeFillShape(nc, MoodNativeShapeCache.sakuraPetalPath, cx, cy, sc, sc, p.rotDeg, argb(0xFBCFE8, a), fillP)
                    }
                }
            }
        }

        MoodEffectTheme.SUMMER -> {
            val sunX = w * 0.88f
            val sunY = h * 0.61f
            val sunScale = 1f + sin(t * 0.8f) * 0.055f + rms * 0.07f
            nc.save()
            nc.scale(sunScale, sunScale, sunX, sunY)
            cache.drawRadial3(
                nc, 107L, w, h,
                sunX, sunY, w * 0.64f,
                0xFDE047, (0.26f * capped).coerceAtMost(0.34f),
                0.42f, 0xFB923C, (0.13f * capped).coerceAtMost(0.20f),
            )
            nc.restore()
            fillP.color = argb(0xFEF9C3, (0.44f * capped).coerceAtMost(0.52f))
            nc.drawCircle(sunX, sunY, 16f * d, fillP)
            for (g in 1..3) {
                val gf = g * 0.27f
                val gx = sunX + (w * 0.18f - sunX) * gf
                val gy = sunY + (h * 0.86f - sunY) * gf
                val sc = ((11f + g * 7f) * d) / 100f
                val col = if (g == 2) 0x38BDF8 else 0xFDE68A
                drawNativeFillShape(nc, MoodNativeShapeCache.hexagonPath, gx, gy, sc, sc, t * 8f + g * 20f, argb(col, (0.12f * capped).coerceAtMost(0.18f)), fillP)
            }
            for (i in 0 until min(18, pCount)) {
                val p = particles[i]
                fillP.color = argb(0xFEF08A, (0.24f * p.depth * capped).coerceIn(0f, 0.38f))
                nc.drawCircle(p.x * w, p.y * h, (1.8f + p.size * 2.0f) * d, fillP)
            }
        }

        MoodEffectTheme.AUTUMN -> {
            cache.drawVertical3(
                nc, 108L, w, h,
                0xEA580C, (0.12f * capped).coerceAtMost(0.18f),
                0.60f, 0xEA580C, 0f,
                0xB45309, (0.11f * capped).coerceAtMost(0.17f),
            )
            for (i in 0 until min(24, pCount)) {
                val p = particles[i]
                val col = when (i % 3) {
                    0 -> 0xFB923C
                    1 -> 0xFBBF24
                    else -> 0xEF4444
                }
                val a = ((0.36f + 0.28f * p.depth) * capped).coerceIn(0f, 0.64f)
                val sc = ((5.5f + p.size * 3.8f) * d) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.mapleLeafPath, p.x * w, p.y * h, sc, sc, p.rotDeg, argb(col, a), fillP)
            }
        }

        MoodEffectTheme.WINTER -> {
            cache.drawVertical3(
                nc, 109L, w, h,
                0x67E8F9, (0.12f * capped).coerceAtMost(0.18f),
                0.50f, 0x67E8F9, 0f,
                0xA5F3FC, (0.10f * capped).coerceAtMost(0.16f),
            )
            strokeP.strokeWidth = MoodNativeShapeCache.HEXAGON_STROKE_UNIT
            for (i in 0 until min(28, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val a = ((0.26f + 0.30f * p.depth) * capped).coerceIn(0f, 0.58f)
                if (i % 3 == 0) {
                    val sc = ((4.5f + p.size * 3.0f) * d) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.hexagonPath, cx, cy, sc, sc, p.rotDeg, argb(0xCFFAFE, a), strokeP)
                } else {
                    fillP.color = argb(0xFFFFFF, a * 0.80f)
                    nc.drawCircle(cx, cy, (1.3f + p.size * 1.5f) * d, fillP)
                }
            }
        }

        MoodEffectTheme.BREAKUP -> {
            cache.drawVertical3(
                nc, 110L, w, h,
                0x1E3A8A, (0.14f * capped).coerceAtMost(0.20f),
                0.50f, 0x1E3A8A, 0f,
                0x1D4ED8, (0.16f * capped).coerceAtMost(0.24f),
            )
            val prismTone = cache.isPrismSynth
            for (i in 0 until min(24, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val r = (1.8f + p.size * 1.6f) * d
                val readSafe = if (prismTone) centralReadabilityAttenuation(p.x, p.y) else 1f
                val a = ((0.22f + 0.28f * p.depth) * capped * (if (prismTone) 0.52f * readSafe else 1f)).coerceIn(0f, if (prismTone) 0.24f else 0.52f)
                if (prismTone) {
                    // PRISM SYNTH: 세로 막대+점(•|) 대신 은은한 원형 프리즘 광입자 톤으로 정제
                    val orbR = (if (i % 4 == 0) r * 3.8f else r * 2.1f)
                    val col = if (i % 3 == 0) 0xDBEAFE else 0x93C5FD
                    drawNativeSoftOrb(nc, cx, cy, orbR, col, a * 0.88f, fillP)
                } else if (i % 4 == 0) {
                    fillP.color = argb(0x60A5FA, a * 0.24f)
                    nc.drawCircle(cx, cy, r * 4.5f, fillP)
                } else {
                    drawNativeTaperedStreak(nc, cx, cy - r * 5f, cx, cy, 0x93C5FD, a * 0.72f, r * 0.8f, strokeP)
                    fillP.color = argb(0xDBEAFE, a * 0.90f)
                    nc.drawCircle(cx, cy, r, fillP)
                }
            }
        }

        MoodEffectTheme.LOVE -> {
            cache.drawRadial2(
                nc, 111L, w, h,
                w * 0.5f, h * 0.38f, w * 0.82f,
                0xF43F5E, (0.16f * capped * audioLift).coerceAtMost(0.24f),
            )
            for (i in 0 until min(24, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val a = ((0.28f + 0.28f * p.depth) * capped).coerceIn(0f, 0.58f)
                if (i % 4 == 0) {
                    val sc = ((4.0f + p.size * 2.2f) * d) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, cx, cy, sc, sc, 0f, argb(0xFDF2F8, a * 0.74f), fillP)
                } else {
                    val col = if (i % 2 == 0) 0xFB7185 else 0xF9A8D4
                    val sc = ((4.4f + p.size * 3.4f) * d) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.heartPath, cx, cy, sc, sc, p.rotDeg * 0.15f, argb(col, a), fillP)
                }
            }
        }

        MoodEffectTheme.FIRE -> {
            cache.drawVertical3(
                nc, 112L, w, h,
                0xEA580C, 0f,
                0.50f, 0xEA580C, (0.12f * capped).coerceAtMost(0.20f),
                0xDC2626, (0.24f * capped * audioLift).coerceAtMost(0.32f),
            )
            for (i in 0 until min(30, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val flicker = 0.55f + 0.45f * sin(t * 7.5f + p.phase)
                val r = (1.5f + p.size * 2.0f) * d
                val col = when (i % 3) {
                    0 -> 0xFDE047
                    1 -> 0xFB923C
                    else -> 0xEF4444
                }
                val a = (flicker * 0.64f * capped).coerceIn(0f, 0.70f)
                drawNativeTaperedStreak(nc, cx - p.vx * 80f, cy + r * 5.5f, cx, cy, col, a * 0.80f, r * 1.1f, strokeP)
                fillP.color = argb(col, a * 0.28f)
                nc.drawCircle(cx, cy, r * 2.5f, fillP)
                fillP.color = argb(col, a * 0.90f)
                nc.drawCircle(cx, cy, r, fillP)
            }
        }

        MoodEffectTheme.SUNSET -> {
            cache.drawVertical4(
                nc, 113L, w, h,
                0x6D28D9, (0.14f * capped).coerceAtMost(0.20f),
                0.38f, 0xEC4899, (0.14f * capped).coerceAtMost(0.20f),
                0.76f, 0xF97316, (0.18f * capped).coerceAtMost(0.24f),
                0xFACC15, (0.14f * capped).coerceAtMost(0.20f),
            )
            cache.drawRadial3(
                nc, 114L, w, h,
                w * 0.85f, h * 0.64f, w * 0.54f,
                0xFDE047, (0.22f * capped).coerceAtMost(0.28f),
                0.50f, 0xF97316, (0.11f * capped).coerceAtMost(0.17f),
                slot = 1,
            )
            for (i in 0 until min(16, pCount)) {
                val p = particles[i]
                fillP.color = argb(0xFED7AA, (0.22f * p.depth * capped).coerceIn(0f, 0.34f))
                nc.drawCircle(p.x * w, p.y * h, (1.5f + p.size * 1.4f) * d, fillP)
            }
        }

        MoodEffectTheme.FIREFLY -> {
            cache.drawVertical3(
                nc, 115L, w, h,
                0x064E3B, (0.11f * capped).coerceAtMost(0.16f),
                0.60f, 0x064E3B, 0f,
                0x14532D, (0.13f * capped).coerceAtMost(0.18f),
            )
            for (i in 0 until min(24, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val pulse = (sin(t * (2.0f + (i % 4) * 0.55f) + p.phase) + 1f) * 0.5f
                val r = (1.9f + p.size * 2.1f) * d
                val col = if (i % 3 == 0) 0xBEF264 else 0xFDE047
                val a = (pulse * 0.68f * capped).coerceIn(0f, 0.70f)
                if (a > 0.04f) {
                    val tx = cx - sin(p.phase + p.y * 5.2f) * 8f * d
                    val ty = cy + 9f * d
                    drawNativeTaperedStreak(nc, tx, ty, cx, cy, col, a * 0.45f, r * 1.1f, strokeP)
                    fillP.color = argb(col, a * 0.24f)
                    nc.drawCircle(cx, cy, r * 3.2f, fillP)
                    fillP.color = argb(0xFFFFFF, a * 0.85f)
                    nc.drawCircle(cx, cy, r * 0.65f, fillP)
                    fillP.color = argb(col, a * 0.90f)
                    nc.drawCircle(cx, cy, r, fillP)
                }
            }
        }

        MoodEffectTheme.NEON_CITY -> {
            cache.drawRadial2(nc, 116L, w, h, 0f, h * 0.30f, w * 0.74f, 0x06B6D4, (0.17f * capped).coerceAtMost(0.23f), slot = 0)
            cache.drawRadial2(nc, 117L, w, h, w, h * 0.68f, w * 0.74f, 0xEC4899, (0.17f * capped).coerceAtMost(0.23f), slot = 1)
            // 가장자리 위주로 은은하게 흐르는 네온 반사빛 (중앙 가사·컨트롤 영역에서는 자동 감쇠)
            val baseLineA = (0.095f * capped).coerceAtMost(0.14f)
            for (i in 0 until 6) {
                val xNorm = (i * 0.173f + t * 0.022f) % 1f
                val lx = xNorm * w
                val safe = centralReadabilityAttenuation(xNorm, 0.46f)
                val lineA = (baseLineA * safe).coerceIn(0f, 0.14f)
                if (lineA > 0.008f) {
                    val col = if (i % 2 == 0) 0x22D3EE else 0xF472B6
                    drawNativeTaperedStreak(nc, lx, h * 0.10f, lx, h * 0.62f, col, lineA, 2.2f * d, strokeP)
                }
            }
            // 선명한 외곽선(stroke) 없는 부드러운 라디얼 보케 오브
            for (i in 0 until 14) {
                val xNorm = (i * 0.618f + t * 0.015f) % 1f
                val yNorm = 0.54f + ((i * 0.382f) % 0.40f)
                val bx = xNorm * w
                val by = yNorm * h
                val r = (14f + (i % 4) * 9.5f) * d
                val col = when (i % 3) {
                    0 -> 0x38BDF8
                    1 -> 0xF472B6
                    else -> 0xFBBF24
                }
                val safe = centralReadabilityAttenuation(xNorm, yNorm)
                val pulse = 0.78f + 0.22f * sin(t * 1.15f + i * 1.3f)
                val ba = (0.115f * pulse * safe * capped).coerceIn(0f, 0.16f)
                if (ba > 0.008f) {
                    drawNativeSoftOrb(nc, bx, by, r, col, ba, fillP)
                }
            }
        }

        MoodEffectTheme.DREAM -> {
            val orbA = (0.22f * capped).coerceAtMost(0.30f)
            for (i in 0 until 7) {
                val cx = (((i * 0.618f) + t * 0.016f) % 1.24f - 0.12f) * w
                val cy = (0.12f + (i % 5) * 0.17f) * h
                val r = (52f + (i % 3) * 26f) * d
                val col = when (i % 3) {
                    0 -> 0xC4B5FD
                    1 -> 0xBAE6FD
                    else -> 0xFBCFE8
                }
                drawNativeSoftOrb(nc, cx, cy, r, col, orbA, fillP)
            }
            for (i in 0 until min(20, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val a = (0.34f * p.depth * capped).coerceIn(0f, 0.44f)
                if (i % 3 == 0) {
                    val sc = ((3.5f + p.size * 2f) * d) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, cx, cy, sc, sc, 0f, argb(0xF5F3FF, a), fillP)
                } else {
                    fillP.color = argb(0xE0E7FF, a)
                    nc.drawCircle(cx, cy, (1.6f + p.size) * d, fillP)
                }
            }
        }

        MoodEffectTheme.FIREWORKS -> {
            val launchStrokeW = 2.0f * d
            val rayStrokeW = 1.9f * d
            val tipR = 1.4f * d
            val sparkR = 1.2f * d
            for (b in 0 until 3) {
                val phase = t * 0.54f + b * 0.33f
                val cycle = phase % 1f
                val seed = floor(phase.toDouble()).toFloat()
                val cx = when (b) {
                    0 -> w * (0.74f + ((seed * 0.13f) % 0.18f))
                    1 -> w * (0.14f + ((seed * 0.29f) % 0.72f))
                    else -> w * (0.68f + ((seed * 0.19f) % 0.24f))
                }
                val cy = when (b) {
                    0 -> h * (0.60f + ((seed * 0.09f) % 0.14f))
                    1 -> h * (0.66f + ((seed * 0.11f) % 0.14f))
                    else -> h * (0.08f + ((seed * 0.05f) % 0.05f))
                }
                val col = when ((b + seed.toInt()) % 4) {
                    0 -> 0xFDE047
                    1 -> 0xFB7185
                    2 -> 0x38BDF8
                    else -> 0xC084FC
                }
                if (cycle < 0.20f) {
                    val lt = cycle / 0.20f
                    val startY = (cy + h * 0.26f).coerceAtMost(h * 0.96f)
                    val ry = startY + (cy - startY) * lt
                    drawNativeTaperedStreak(nc, cx, ry + 26f * d, cx, ry, col, 0.62f * capped, launchStrokeW, strokeP)
                } else {
                    val bt = (cycle - 0.20f) / 0.80f
                    val ease = 1f - (1f - bt) * (1f - bt)
                    val radius = (8f + ease * 72f) * d
                    val fade = (1f - bt).pow(1.4f)
                    val a = (fade * 0.72f * capped).coerceIn(0f, 0.72f)
                    val droop = bt * bt * 18f * d
                    if (a > 0.02f) {
                        strokeP.strokeWidth = rayStrokeW
                        strokeP.color = argb(col, a)
                        fillP.color = argb(0xFFFFFF, a * 0.82f)
                        for (ray in 0 until 12) {
                            val ang = ray * (2f * PI.toFloat() / 12f) + b * 0.2f
                            val ex = cx + cos(ang) * radius
                            val ey = cy + sin(ang) * radius + droop
                            val sx = cx + cos(ang) * (radius * 0.56f)
                            val sy = cy + sin(ang) * (radius * 0.56f) + droop * 0.5f
                            nc.drawLine(sx, sy, ex, ey, strokeP)
                            nc.drawCircle(ex, ey, tipR, fillP)
                        }
                        val innerR = radius * 0.45f
                        fillP.color = argb(0xFEF08A, a * 0.68f)
                        for (ir in 0 until 6) {
                            val ia = ir * (2f * PI.toFloat() / 6f) + 0.3f
                            nc.drawCircle(cx + cos(ia) * innerR, cy + sin(ia) * innerR + droop * 0.4f, sparkR, fillP)
                        }
                    }
                }
            }
        }

        MoodEffectTheme.STORM -> {
            val prismTone = cache.isPrismSynth
            strokeP.strokeWidth = (if (prismTone) 0.90f else 1.25f) * d
            for (i in 0 until min(32, pCount)) {
                val p = particles[i]
                val x1 = p.x * w
                val y1 = p.y * h
                if (prismTone) {
                    val readSafe = centralReadabilityAttenuation(p.x, p.y)
                    val a = ((0.20f + 0.24f * p.depth) * capped * 0.50f * readSafe).coerceIn(0f, 0.21f)
                    if (i % 2 == 0) {
                        drawNativeSoftOrb(nc, x1, y1, (2.6f + 2.2f * p.depth) * d, 0xCBD5E1, a, fillP)
                    } else {
                        val shortStreak = (9f + 11f * p.depth) * d
                        val dx = -shortStreak * 0.24f
                        drawNativeTaperedStreak(nc, x1, y1, x1 + dx, y1 + shortStreak, 0xCBD5E1, a * 0.85f, 0.85f * d, strokeP)
                    }
                } else {
                    val streak = (24f + 28f * p.depth) * d
                    val dx = -streak * 0.27f
                    strokeP.color = argb(0xCBD5E1, ((0.20f + 0.24f * p.depth) * capped).coerceIn(0f, 0.46f))
                    nc.drawLine(x1, y1, x1 + dx, y1 + streak, strokeP)
                }
            }
            val flashPhase = (t * 0.28f) % 1f
            if (flashPhase < 0.09f) {
                val pulse = exp((-flashPhase * 32.0)).toFloat()
                fillP.color = argb(0xE0F2FE, (pulse * 0.20f * capped).coerceIn(0f, 0.24f))
                nc.drawRect(0f, 0f, w, h, fillP)
                drawNativeLightning(nc, d, w * 0.89f, h * 0.04f, h * 0.74f, w * 0.055f, argb(0x38BDF8, (pulse * 0.52f * capped).coerceIn(0f, 0.58f)), path, strokeP, wide = true)
                drawNativeLightning(nc, d, w * 0.89f, h * 0.04f, h * 0.74f, w * 0.055f, argb(0xFFFFFF, (pulse * 0.72f * capped).coerceIn(0f, 0.76f)), path, strokeP, wide = false)
            }
        }

        MoodEffectTheme.FOREST -> {
            cache.drawRadial2(nc, 118L, w, h, w * 0.15f, h * 0.15f, w * 0.78f, 0x22C55E, (0.14f * capped).coerceAtMost(0.20f))
            val rayW = 34f * d
            val rayA = (0.12f * capped).coerceAtMost(0.17f)
            for (ray in 0 until 3) {
                val rx = w * (0.08f + ray * 0.22f + sin(t * 0.25f + ray) * 0.03f)
                drawNativeTaperedStreak(nc, rx + w * 0.25f, h * 0.68f, rx, 0f, 0xDCFCE7, rayA, rayW, strokeP)
            }
            for (i in 0 until min(24, pCount)) {
                val p = particles[i]
                val col = when (i % 3) {
                    0 -> 0x4ADE80
                    1 -> 0x86EFAC
                    else -> 0xD9F99D
                }
                val a = ((0.30f + 0.28f * p.depth) * capped).coerceIn(0f, 0.58f)
                if (i % 3 == 2) {
                    fillP.color = argb(col, a * 0.65f)
                    nc.drawCircle(p.x * w, p.y * h, (1.6f + p.size) * d, fillP)
                } else {
                    val sc = ((5.2f + p.size * 3.4f) * d) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.organicLeafPath, p.x * w, p.y * h, sc, sc, p.rotDeg, argb(col, a), fillP)
                }
            }
        }

        MoodEffectTheme.AURORA -> {
            for (band in 0 until 3) {
                val bandY = h * (0.15f + band * 0.12f)
                val bandH = (76f + band * 24f) * d
                val colA = when (band) {
                    0 -> 0x34D399
                    1 -> 0x2DD4BF
                    else -> 0xA78BFA
                }
                val a = ((0.16f - band * 0.02f) * capped * audioLift).coerceIn(0f, 0.24f)
                path.rewind()
                path.moveTo(0f, bandY)
                var x = 0f
                val step = (w / 10f).coerceAtLeast(20f)
                while (x <= w + step) {
                    val u = x / w.coerceAtLeast(1f)
                    val wave = sin(u * 4.5f + t * (0.55f + band * 0.18f) + band * 1.7f) * 26f * d +
                        cos(u * 7.2f - t * 0.42f) * 12f * d
                    path.lineTo(x, bandY + wave)
                    x += step
                }
                x = w
                while (x >= -step) {
                    val u = x / w.coerceAtLeast(1f)
                    val wave = sin(u * 4.5f + t * (0.55f + band * 0.18f) + band * 1.7f) * 26f * d +
                        cos(u * 7.2f - t * 0.42f) * 12f * d
                    path.lineTo(x, bandY + wave - bandH)
                    x -= step
                }
                path.close()
                fillP.color = argb(colA, a * 0.65f)
                nc.drawPath(path, fillP)
            }
            val starR = 1.4f * d
            for (i in 0 until 16) {
                val sx = ((i * 0.618f) % 1f) * w
                val sy = (((i * 0.382f) % 0.48f) + 0.04f) * h
                val tw = 0.4f + 0.6f * ((sin(t * 2.1f + i) + 1f) * 0.5f)
                fillP.color = argb(0xA7F3D0, (tw * 0.48f * capped).coerceAtMost(0.56f))
                nc.drawCircle(sx, sy, starR, fillP)
            }
        }

        MoodEffectTheme.SPACE -> {
            cache.drawRadial2(nc, 119L, w, h, w * 0.24f, h * 0.70f, w * 0.66f, 0x9333EA, (0.18f * capped).coerceAtMost(0.26f), slot = 0)
            cache.drawRadial2(nc, 120L, w, h, w * 0.85f, h * 0.63f, w * 0.56f, 0x06B6D4, (0.16f * capped).coerceAtMost(0.24f), slot = 1)
            // 앨범 커버 아래 우측 오픈 공간에 배치해 토성과 고리가 가려지지 않고 선명하게 보이도록 구성
            val px = w * 0.84f
            val py = h * 0.63f + sin(t * 0.65f) * 3.5f * d
            val pr = 19f * d
            drawNativeSoftOrb(nc, px, py, pr * 2.8f, 0xA855F7, (0.24f * capped).coerceAtMost(0.32f), fillP)
            fillP.color = argb(0xC084FC, (0.42f * capped).coerceAtMost(0.50f))
            nc.drawCircle(px, py, pr, fillP)
            fillP.color = argb(0x38BDF8, (0.24f * capped).coerceAtMost(0.32f))
            nc.drawCircle(px + pr * 0.20f, py + pr * 0.18f, pr * 0.80f, fillP)
            strokeP.strokeWidth = 2.0f * d
            strokeP.color = argb(0xE9D5FF, (0.46f * capped).coerceAtMost(0.54f))
            nc.save()
            nc.rotate(-22f, px, py)
            nc.drawOval(px - pr * 2.05f, py - pr * 0.44f, px + pr * 2.05f, py + pr * 0.44f, strokeP)
            strokeP.strokeWidth = 1.0f * d
            strokeP.color = argb(0x7DD3FC, (0.30f * capped).coerceAtMost(0.38f))
            nc.drawOval(px - pr * 2.35f, py - pr * 0.54f, px + pr * 2.35f, py + pr * 0.54f, strokeP)
            nc.restore()
            for (i in 0 until min(24, pCount)) {
                val p = particles[i]
                val col = when (i % 4) {
                    0 -> 0xE879F9
                    1 -> 0x38BDF8
                    2 -> 0xA78BFA
                    else -> 0xFDF4FF
                }
                val tw = 0.45f + 0.55f * ((sin(t * 2.3f + p.phase) + 1f) * 0.5f)
                val a = (tw * 0.58f * capped).coerceIn(0f, 0.64f)
                fillP.color = argb(col, a)
                nc.drawCircle(p.x * w, p.y * h, (1.1f + p.size * 0.9f) * d, fillP)
            }
        }

        MoodEffectTheme.MOONLIGHT -> {
            // 앨범 커버 아래 우측 여백에 보름달 배치 (가려지지 않고 은은한 달빛 후광 노출)
            val mx = w * 0.85f
            val my = h * 0.63f + sin(t * 0.55f) * 3.0f * d
            val mr = 25f * d
            cache.drawRadial3(
                nc, 121L, w, h, mx, my, mr * 5.0f,
                0xE0E7FF, (0.30f * capped).coerceAtMost(0.38f),
                0.45f, 0x6366F1, (0.12f * capped).coerceAtMost(0.18f),
            )
            fillP.color = argb(0xF8FAFC, (0.62f * capped).coerceAtMost(0.70f))
            nc.drawCircle(mx, my, mr, fillP)
            // 미세 달 표면 음영 포인트
            cache.srcFillPaint.color = argb(0x94A3B8, (0.16f * capped).coerceAtMost(0.22f))
            nc.drawCircle(mx - mr * 0.28f, my - mr * 0.16f, mr * 0.26f, cache.srcFillPaint)
            nc.drawCircle(mx + mr * 0.24f, my + mr * 0.22f, mr * 0.18f, cache.srcFillPaint)
            val cloudR = 64f * d
            val cloudA = (0.15f * capped).coerceAtMost(0.22f)
            for (c in 0 until 4) {
                val cx = (((c * 0.35f) + t * 0.015f) % 1.3f - 0.15f) * w
                val cy = h * (0.58f + c * 0.085f)
                drawNativeSoftOrb(nc, cx, cy, cloudR, 0xCBD5E1, cloudA, fillP)
            }
            for (i in 0 until min(20, pCount)) {
                val p = particles[i]
                fillP.color = argb(0xE2E8F0, (0.34f * p.depth * capped).coerceIn(0f, 0.48f))
                nc.drawCircle(p.x * w, p.y * h, (1.2f + p.size * 1.1f) * d, fillP)
            }
        }

        MoodEffectTheme.DAWN -> {
            cache.drawVertical4(
                nc, 122L, w, h,
                0x312E81, (0.13f * capped).coerceAtMost(0.18f),
                0.46f, 0xF472B6, (0.13f * capped).coerceAtMost(0.18f),
                0.82f, 0xFDBA74, (0.16f * capped).coerceAtMost(0.22f),
                0xFEF08A, (0.13f * capped).coerceAtMost(0.18f),
            )
            for (i in 0 until min(20, pCount)) {
                val p = particles[i]
                val a = (0.34f * p.depth * capped).coerceIn(0f, 0.48f)
                val col = if (i % 2 == 0) 0xFDE68A else 0xFBCFE8
                val sc = ((3.2f + p.size * 2f) * d) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, p.x * w, p.y * h, sc, sc, 0f, argb(col, a), fillP)
            }
        }

        MoodEffectTheme.NOSTALGIA -> {
            cache.drawRadial3(
                nc, 123L, w, h, 0f, h * 0.45f, w * 0.74f,
                0xF59E0B, (0.18f * capped).coerceAtMost(0.26f),
                0.50f, 0xEA580C, (0.08f * capped).coerceAtMost(0.13f),
            )
            strokeP.strokeWidth = 0.75f * d
            for (s in 0 until 4) {
                val jitter = (sin(t * 9.0f + s * 3.1f) + 1f) * 0.5f
                if (jitter > 0.66f) {
                    val sx = (((s * 0.29f) + floor((t * 4f).toDouble()).toFloat() * 0.17f) % 0.84f + 0.08f) * w
                    strokeP.color = argb(0xFDE68A, (0.10f * capped).coerceAtMost(0.15f))
                    nc.drawLine(sx, h * 0.10f, sx, h * 0.88f, strokeP)
                }
            }
            for (i in 0 until min(18, pCount)) {
                val p = particles[i]
                val col = if (i % 2 == 0) 0xFCD34D else 0xFED7AA
                fillP.color = argb(col, (0.26f * p.depth * capped).coerceIn(0f, 0.40f))
                nc.drawCircle(p.x * w, p.y * h, (1.5f + p.size * 1.8f) * d, fillP)
            }
        }

        MoodEffectTheme.CYBER -> {
            val prismTone = cache.isPrismSynth
            val cyberW = (if (prismTone) 1.15f else 2.0f) * d
            val dotR = 1.4f * d
            for (i in 0 until min(24, pCount)) {
                val p = particles[i]
                val col = if (i % 3 == 0) 0x00F5D4 else 0x22D3EE
                val xNorm = ((i * 0.618f) % 0.94f) + 0.03f
                val cx = xNorm * w
                val cy = p.y * h
                val readSafe = if (prismTone) centralReadabilityAttenuation(xNorm, p.y) else 1f
                if (prismTone) {
                    val a = ((0.22f + 0.28f * p.depth) * capped * 0.50f * readSafe).coerceIn(0f, 0.22f)
                    drawNativeSoftOrb(nc, cx, cy, (3.2f + 2.6f * p.depth) * d, col, a, fillP)
                } else {
                    val len = (14f + 18f * p.depth) * d
                    val a = ((0.22f + 0.28f * p.depth) * capped).coerceIn(0f, 0.50f)
                    drawNativeTaperedStreak(nc, cx, cy - len, cx, cy, col, a, cyberW, strokeP)
                    fillP.color = argb(0xFFFFFF, a)
                    nc.drawCircle(cx, cy, dotR, fillP)
                }
            }
            val glitchGate = (sin(t * 6.3f) + sin(t * 14.7f)) * 0.5f
            if (glitchGate > 0.65f || bassBounce > 0.72f) {
                val gy = ((t * 0.73f) % 0.85f + 0.07f) * h
                strokeP.strokeWidth = 2.5f * d
                strokeP.color = argb(0x00F5D4, (0.26f * capped).coerceAtMost(0.34f))
                nc.drawLine(0f, gy, w, gy, strokeP)
                strokeP.strokeWidth = 1.4f * d
                strokeP.color = argb(0xF43F5E, (0.18f * capped).coerceAtMost(0.26f))
                nc.drawLine(w * 0.1f, gy + 5f * d, w * 0.88f, gy + 5f * d, strokeP)
            }
        }

        MoodEffectTheme.CLUB -> {
            val angleA = sin(t * 1.6f) * 0.38f + 0.35f
            val angleB = -sin(t * 1.45f + 1.1f) * 0.38f - 0.35f
            val beamW = 46f * d
            val beamAlpha = ((0.15f + bassBounce * 0.11f) * capped).coerceAtMost(0.26f)
            drawNativeTaperedStreak(nc, w * 0.15f + sin(angleA) * h * 0.75f, h * 0.75f, w * 0.15f, 0f, 0xEC4899, beamAlpha, beamW, strokeP)
            drawNativeTaperedStreak(nc, w * 0.85f + sin(angleB) * h * 0.75f, h * 0.75f, w * 0.85f, 0f, 0x06B6D4, beamAlpha, beamW, strokeP)
            for (i in 0 until min(22, pCount)) {
                val p = particles[i]
                val glint = 0.35f + 0.65f * ((sin(t * 5.2f + p.phase) + 1f) * 0.5f)
                val col = when (i % 3) {
                    0 -> 0xF472B6
                    1 -> 0x38BDF8
                    else -> 0xFDE047
                }
                val sc = (((3.2f + p.size * 2.2f) * d) * glint) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, p.x * w, p.y * h, sc, sc, 0f, argb(col, (glint * 0.60f * capped).coerceAtMost(0.64f)), fillP)
            }
        }

        MoodEffectTheme.ROSE -> {
            cache.drawRadial2(nc, 124L, w, h, w * 0.5f, h * 0.42f, w * 0.82f, 0xBE123C, (0.16f * capped).coerceAtMost(0.24f))
            for (i in 0 until min(22, pCount)) {
                val p = particles[i]
                val col = if (i % 2 == 0) 0xF43F5E else 0xFB7185
                val sc = ((5.5f + p.size * 3.8f) * d) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.rosePetalPath, p.x * w, p.y * h, sc, sc, p.rotDeg, argb(col, ((0.36f + 0.30f * p.depth) * capped).coerceIn(0f, 0.66f)), fillP)
            }
        }

        MoodEffectTheme.DESERT -> {
            cache.drawVertical3(
                nc, 125L, w, h,
                0xF59E0B, (0.09f * capped).coerceAtMost(0.14f),
                0.60f, 0xF59E0B, 0f,
                0xEA580C, (0.16f * capped).coerceAtMost(0.22f),
            )
            for (dIdx in 0..1) {
                val baseY = h * (0.83f + dIdx * 0.06f)
                path.rewind()
                path.moveTo(0f, h)
                path.lineTo(0f, baseY)
                path.cubicTo(w * 0.30f, baseY - 24f * d, w * 0.66f, baseY + 18f * d, w, baseY - 8f * d)
                path.lineTo(w, h)
                path.close()
                fillP.color = argb(0xD97706, ((0.13f - dIdx * 0.03f) * capped).coerceAtMost(0.18f))
                nc.drawPath(path, fillP)
            }
            for (i in 0 until min(22, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val streak = (10f + p.size * 12f) * d
                val a = ((0.20f + 0.22f * p.depth) * capped).coerceIn(0f, 0.42f)
                drawNativeTaperedStreak(nc, cx - streak, cy, cx, cy, 0xFDE68A, a, (1.1f + p.size * 0.5f) * d, strokeP)
            }
        }

        // ---- 신규 14종 분위기 이펙트 ----
        MoodEffectTheme.LANTERN -> {
            cache.drawVertical3(
                nc, 126L, w, h,
                0x92400E, (0.11f * capped).coerceAtMost(0.16f),
                0.55f, 0x92400E, 0f,
                0xF59E0B, (0.16f * capped).coerceAtMost(0.24f),
            )
            for (i in 0 until min(16, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val lw = (8.0f + p.size * 7.5f * p.depth) * d
                val a = ((0.34f + 0.34f * p.depth) * capped).coerceIn(0f, 0.70f)
                val sc = lw / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.lanternPath, cx, cy, sc, sc, p.rotDeg * 0.06f, argb(0xF59E0B, a * 0.70f), fillP)
                fillP.color = argb(0xFEF08A, a * 0.92f)
                nc.drawCircle(cx, cy + (lw * 1.28f) * 0.24f, lw * 0.22f, fillP)
            }
            for (i in 16 until min(30, pCount)) {
                val p = particles[i]
                val flicker = 0.5f + 0.5f * sin(t * 5.2f + p.phase)
                fillP.color = argb(0xFEF08A, (flicker * 0.42f * capped).coerceIn(0f, 0.52f))
                nc.drawCircle(p.x * w, p.y * h, (1.1f + p.size * 0.9f) * d, fillP)
            }
        }

        MoodEffectTheme.BUTTERFLY -> {
            cache.drawRadial2(nc, 127L, w, h, w * 0.3f, h * 0.3f, w * 0.78f, 0x6366F1, (0.15f * capped).coerceAtMost(0.22f))
            for (i in 0 until min(15, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val flap = (0.35f + 0.65f * abs(sin(t * 7.8f + p.phase))).coerceIn(0.28f, 1.0f)
                val sz = (6.8f + p.size * 4.8f) * d
                val col = when (i % 3) {
                    0 -> 0x60A5FA
                    1 -> 0xC084FC
                    else -> 0x38BDF8
                }
                val a = ((0.36f + 0.32f * p.depth) * capped).coerceIn(0f, 0.68f)
                drawNativeFillShape(nc, MoodNativeShapeCache.butterflyPath, cx, cy, (sz * flap) / 100f, sz / 100f, p.rotDeg * 0.14f, argb(col, a), fillP)
            }
            for (i in 15 until min(30, pCount)) {
                val p = particles[i]
                fillP.color = argb(0xE0E7FF, (0.28f * p.depth * capped).coerceIn(0f, 0.40f))
                nc.drawCircle(p.x * w, p.y * h, (1.2f + p.size) * d, fillP)
            }
        }

        MoodEffectTheme.GOLD_LUXURY -> {
            cache.drawRadial3(
                nc, 128L, w, h, w * 0.5f, h * 0.35f, h * 0.75f,
                0xFBBF24, (0.15f * capped * audioLift).coerceAtMost(0.24f),
                0.65f, 0xB45309, (0.09f * capped).coerceAtMost(0.14f),
                clipFullScreen = true,
            )
            for (i in 0 until min(26, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val tw = 0.4f + 0.6f * ((sin(t * 4.2f + p.phase) + 1f) * 0.5f)
                val a = (tw * (0.40f + 0.28f * p.depth) * capped).coerceIn(0f, 0.70f)
                val col = if (i % 3 == 0) 0xFEF3C7 else 0xFBBF24
                if (i % 4 == 0) {
                    val sc = ((4.8f + p.size * 3.0f) * d) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.diamondPath, cx, cy, sc, sc, p.rotDeg * 0.25f, argb(col, a), fillP)
                } else if (i % 4 == 1) {
                    val sc = (((4.5f + p.size * 2.5f) * d) * tw) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, cx, cy, sc, sc, 0f, argb(0xFFFFFF, a), fillP)
                } else {
                    fillP.color = argb(col, a * 0.78f)
                    nc.drawCircle(cx, cy, (1.3f + p.size * 1.4f) * d, fillP)
                }
            }
        }

        MoodEffectTheme.RAINBOW -> {
            val archR = w * 0.66f
            val archCx = w * 0.92f
            val archCy = h * 0.72f
            val bandStep = 7.5f * d
            strokeP.strokeWidth = bandStep
            val archAlpha = (0.095f * capped * audioLift).coerceIn(0f, 0.16f)
            for (idx in RAINBOW_RGBS.indices) {
                strokeP.color = argb(RAINBOW_RGBS[idx], archAlpha)
                nc.drawCircle(archCx, archCy, archR - idx * bandStep, strokeP)
            }
            for (i in 0 until min(24, pCount)) {
                val p = particles[i]
                val col = RAINBOW_RGBS[i % RAINBOW_RGBS.size]
                val a = ((0.24f + 0.24f * p.depth) * capped).coerceIn(0f, 0.52f)
                fillP.color = argb(col, a * 0.42f)
                nc.drawCircle(p.x * w, p.y * h, (3.5f + p.size * 3.5f) * d, fillP)
                val sc = ((3.2f + p.size * 1.5f) * d) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, p.x * w, p.y * h, sc, sc, 0f, argb(0xFFFFFF, a * 0.76f), fillP)
            }
        }

        MoodEffectTheme.BLOOD_MOON -> {
            // 앨범 커버 아래 우측 오픈 공간에 붉은 개기월식 배치
            val mx = w * 0.85f
            val my = h * 0.63f + sin(t * 0.55f) * 3.0f * d
            val mr = 25f * d
            cache.drawRadial3(
                nc, 129L, w, h, mx, my, mr * 5.0f,
                0xDC2626, (0.32f * capped).coerceAtMost(0.40f),
                0.45f, 0x7F1D1D, (0.14f * capped).coerceAtMost(0.20f),
            )
            fillP.color = argb(0xEF4444, (0.62f * capped).coerceAtMost(0.70f))
            nc.drawCircle(mx, my, mr, fillP)
            cache.srcFillPaint.color = argb(0x18080D, (0.72f * capped).coerceAtMost(0.80f))
            nc.drawCircle(mx - mr * 0.18f, my - mr * 0.08f, mr * 0.80f, cache.srcFillPaint)
            for (i in 0 until min(22, pCount)) {
                val p = particles[i]
                val col = if (i % 2 == 0) 0xEF4444 else 0xFB7185
                val fl = 0.5f + 0.5f * sin(t * 4.0f + p.phase)
                fillP.color = argb(col, (fl * 0.50f * capped).coerceIn(0f, 0.58f))
                nc.drawCircle(p.x * w, p.y * h, (1.4f + p.size * 1.6f) * d, fillP)
            }
        }

        MoodEffectTheme.CLOUD_SKY -> {
            cache.drawVertical3(
                nc, 130L, w, h,
                0x0284C7, (0.16f * capped).coerceAtMost(0.22f),
                0.55f, 0x38BDF8, (0.09f * capped).coerceAtMost(0.15f),
                0x38BDF8, 0f,
            )
            val cloudA = (0.18f * capped).coerceAtMost(0.24f)
            for (c in 0 until 6) {
                val cx = (((c * 0.43f) + t * 0.015f) % 1.30f - 0.15f) * w
                val cy = h * (0.12f + (c % 4) * 0.16f)
                val r = (48f + (c % 3) * 26f) * d
                drawNativeSoftOrb(nc, cx, cy, r, 0xE0F2FE, cloudA, fillP)
            }
            val ct = (t * 0.10f) % 1f
            val ax = ct * w * 1.1f
            val ay = h * (0.28f - ct * 0.16f)
            drawNativeTaperedStreak(nc, ax - 88f * d, ay + 14f * d, ax, ay, 0xFFFFFF, (0.36f * capped).coerceAtMost(0.44f), 1.6f * d, strokeP)
        }

        MoodEffectTheme.COFFEE_CAFE -> {
            // 1) 상단 에디슨 전구 앰버 글로우 + 하단 로스팅 에스프레소 온기
            cache.drawRadial2(
                nc, 131L, w, h, w * 0.78f, h * 0.14f, w * 0.90f,
                0xF59E0B, ((0.14f + rms * 0.05f) * capped).coerceAtMost(0.22f), slot = 0,
            )
            cache.drawRadial2(
                nc, 1320L, w, h, w * 0.18f, h * 0.88f, w * 0.78f,
                0xB45309, (0.11f * capped).coerceAtMost(0.17f), slot = 1,
            )
            // 2) 카페 창가로 비스듬히 들어오는 오후 햇살 빛줄기 2줄기
            for (beam in 0..1) {
                val shift = sin(t * 0.22f + beam * 1.9f) * w * 0.035f
                val topX = w * (0.48f + beam * 0.30f) + shift
                val beamW = w * (0.16f + beam * 0.05f)
                val botX = topX - h * 0.42f
                val beamAlpha = ((0.030f + 0.012f * sin(t * 0.45f + beam * 2.1f) + rms * 0.012f) * capped).coerceIn(0f, 0.055f)
                fillP.color = argb(0xFDE68A, beamAlpha)
                path.rewind()
                path.moveTo(topX, 0f)
                path.lineTo(topX + beamW, 0f)
                path.lineTo(botX + beamW * 1.35f, h)
                path.lineTo(botX, h)
                path.close()
                nc.drawPath(path, fillP)
            }
            // 3) 35mm 빈티지 웜 카페 보케 오브 (외곽선 제거 + 중앙 텍스트 영역 부드러운 감쇠)
            for (k in 0 until 7) {
                val xNorm = 0.10f + ((k * 0.29f + 0.07f) % 0.82f)
                val yNorm = 0.14f + ((k * 0.37f + 0.05f) % 0.72f)
                val bx = w * xNorm + sin(t * 0.28f + k * 1.4f) * 14f * d
                val by = h * yNorm + cos(t * 0.23f + k * 1.1f) * 12f * d
                val br = (22f + (k % 3) * 14f) * d * (1f + midHigh * 0.08f)
                val col = when (k % 4) {
                    0 -> 0xFDE68A
                    1 -> 0xFBBF24
                    2 -> 0xFB923C
                    else -> 0xD97706
                }
                val safe = centralReadabilityAttenuation(xNorm, yNorm)
                val pulse = 0.75f + 0.25f * sin(t * 0.72f + k * 1.3f)
                val ba = (0.095f * pulse * safe * capped).coerceIn(0f, 0.15f)
                drawNativeSoftOrb(nc, bx, by, br, col, ba, fillP)
            }
            // 4) 따뜻한 빛 속을 천천히 유영하는 골든 더스트 모트 & 미세 렌즈 글린트
            val opticsLift = 1f + glassOptics * 0.18f
            for (i in 0 until min(26, pCount)) {
                val p = particles[i]
                val px = p.x * w
                val py = p.y * h
                val tw = 0.42f + 0.58f * ((sin(t * 1.55f + p.phase) + 1f) * 0.5f)
                val alpha = ((0.14f + 0.22f * p.depth) * tw * capped * opticsLift).coerceIn(0f, 0.42f)
                val col = if (i % 3 == 0) 0xFEF3C7 else if (i % 3 == 1) 0xFCD34D else 0xFDBA74
                val r = (1.5f + p.size * 1.7f) * d
                fillP.color = argb(col, alpha * 0.26f)
                nc.drawCircle(px, py, r * 2.1f, fillP)
                fillP.color = argb(col, alpha)
                nc.drawCircle(px, py, r * 0.85f, fillP)
                if (i % 7 == 0) {
                    val sc = ((3.0f + p.size * 1.4f) * d * opticsLift) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, px, py, sc, sc, 0f, argb(0xFFFBEB, alpha * 0.76f), fillP)
                }
            }
            // 5) 비 오는 카페 유리창 좌우 가장자리 미세 빗방울 이슬 글린트
            val cafePrismTone = cache.isPrismSynth
            for (r in 0 until 6) {
                val fracX = if (r % 2 == 0) 0.045f + (r / 2) * 0.038f else 0.955f - (r / 2) * 0.038f
                val cycle = (t * (0.045f + (r % 3) * 0.015f) + r * 0.19f) % 1.10f
                val dx = w * fracX + sin(t * 0.9f + r * 2.3f) * 2.5f * d
                val dy = (cycle - 0.05f) * h
                val dropA = ((0.14f + 0.08f * ((sin(t * 1.2f + r) + 1f) * 0.5f)) * capped * (if (cafePrismTone) 0.54f else 1f))
                    .coerceIn(0f, if (cafePrismTone) 0.14f else 0.26f)
                if (cafePrismTone) {
                    drawNativeSoftOrb(nc, dx, dy, (2.6f + (r % 3) * 0.9f) * d, 0xFEF3C7, dropA, fillP)
                } else {
                    val trail = (14f + (r % 3) * 7f) * d
                    drawNativeTaperedStreak(nc, dx, dy - trail, dx, dy, 0xFDE68A, dropA * 0.55f, 1.0f * d, strokeP)
                    fillP.color = argb(0xFEF3C7, dropA)
                    nc.drawCircle(dx, dy, 1.9f * d, fillP)
                }
            }
        }

        MoodEffectTheme.MIDNIGHT_DRIVE -> {
            cache.drawVertical3(
                nc, 132L, w, h,
                0xF59E0B, 0f,
                0.65f, 0xF59E0B, (0.09f * capped).coerceAtMost(0.15f),
                0xEF4444, (0.13f * capped).coerceAtMost(0.20f),
            )
            for (i in 0 until min(22, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val streak = (28f + 34f * p.depth) * d
                val col = when (i % 3) {
                    0 -> 0xFBBF24
                    1 -> 0xEF4444
                    else -> 0xE0F2FE
                }
                val a = ((0.20f + 0.26f * p.depth) * capped).coerceIn(0f, 0.52f)
                drawNativeTaperedStreak(nc, cx - streak, cy, cx, cy, col, a, (1.4f + p.size * 1.1f) * d, strokeP)
            }
        }

        MoodEffectTheme.ANIME_MAGIC -> {
            // 앨범 커버를 피해 우측 하단 오픈 공간에 회전 마법진 배치
            val mcx = w * 0.84f
            val mcy = h * 0.66f
            val mr = min(w, h) * 0.25f
            val ma = (0.16f * capped * audioLift).coerceIn(0f, 0.24f)
            val runeCol = argb(0xC084FC, ma)
            val manaCol = argb(0x22D3EE, ma)
            strokeP.strokeWidth = 1.3f * d
            strokeP.color = runeCol
            nc.drawCircle(mcx, mcy, mr, strokeP)
            strokeP.strokeWidth = 1.0f * d
            strokeP.color = manaCol
            nc.drawCircle(mcx, mcy, mr * 0.86f, strokeP)
            strokeP.strokeWidth = 1.1f * d
            strokeP.color = runeCol
            nc.save()
            nc.rotate((t * 14f) % 360f, mcx, mcy)
            for (tri in 0..1) {
                path.rewind()
                for (v in 0..2) {
                    val a = (v * 120f + tri * 60f) * (PI.toFloat() / 180f)
                    val vx = mcx + cos(a) * mr * 0.86f
                    val vy = mcy + sin(a) * mr * 0.86f
                    if (v == 0) path.moveTo(vx, vy) else path.lineTo(vx, vy)
                }
                path.close()
                nc.drawPath(path, strokeP)
            }
            nc.restore()
            for (i in 0 until min(20, pCount)) {
                val p = particles[i]
                val col = if (i % 2 == 0) 0xC084FC else 0x22D3EE
                val sc = ((3.4f + p.size * 2.2f) * d) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, p.x * w, p.y * h, sc, sc, 0f, argb(col, (0.44f * p.depth * capped).coerceIn(0f, 0.58f)), fillP)
            }
        }

        MoodEffectTheme.CHERRY_WINE -> {
            cache.drawVertical3(
                nc, 133L, w, h,
                0x881337, (0.14f * capped).coerceAtMost(0.22f),
                0.60f, 0x881337, 0f,
                0xFCD34D, (0.09f * capped).coerceAtMost(0.15f),
            )
            strokeP.strokeWidth = 1.1f * d
            for (i in 0 until min(22, pCount)) {
                val p = particles[i]
                val col = if (i % 3 == 0) 0xFCD34D else 0xFB7185
                strokeP.color = argb(col, ((0.28f + 0.26f * p.depth) * capped).coerceIn(0f, 0.52f))
                nc.drawCircle(p.x * w, p.y * h, (1.6f + p.size * 1.6f) * d, strokeP)
            }
        }

        MoodEffectTheme.WATER_RIPPLE -> {
            cache.drawVertical3(
                nc, 134L, w, h,
                0x0D9488, 0f,
                0.55f, 0x0D9488, (0.11f * capped).coerceAtMost(0.17f),
                0x0284C7, (0.14f * capped).coerceAtMost(0.20f),
            )
            for (r in 0 until 5) {
                val phase = (t * 0.34f + r * 0.20f) % 1f
                val seed = floor((t * 0.34f + r * 0.20f).toDouble()).toFloat()
                val rx = w * (0.14f + ((r * 0.23f + seed * 0.31f) % 0.72f))
                val ry = h * (0.26f + ((r * 0.19f + seed * 0.27f) % 0.60f))
                val rad = (8f + phase * 44f) * d
                val alpha = ((1f - phase) * (1f - phase) * 0.32f * capped).coerceIn(0f, 0.36f)
                strokeP.strokeWidth = 1.2f * d
                strokeP.color = argb(0x5EEAD4, alpha)
                nc.drawCircle(rx, ry, rad, strokeP)
                strokeP.strokeWidth = 0.9f * d
                strokeP.color = argb(0xBAE6FD, alpha * 0.65f)
                nc.drawCircle(rx, ry, rad * 0.62f, strokeP)
            }
        }

        MoodEffectTheme.UNDERWATER -> {
            cache.drawVertical3(
                nc, 135L, w, h,
                0x0369A1, (0.16f * capped).coerceAtMost(0.24f),
                0.50f, 0x0369A1, 0f,
                0x0C4A6E, (0.16f * capped).coerceAtMost(0.24f),
            )
            for (j in 0 until 5) {
                val p = particles[j]
                val pulse = sin(t * 2.6f + p.phase)
                val sz = (9f + p.size * 5.5f) * d
                val col = if (j % 2 == 0) 0x38BDF8 else 0xA78BFA
                drawNativeJellyfish(nc, d, p.x * w, p.y * h, sz, pulse, col, (0.34f * capped).coerceIn(0f, 0.42f), path, fillP, strokeP)
            }
            strokeP.strokeWidth = 1.0f * d
            for (i in 5 until min(22, pCount)) {
                val p = particles[i]
                strokeP.color = argb(0xBAE6FD, (0.28f * p.depth * capped).coerceIn(0f, 0.40f))
                nc.drawCircle(p.x * w, p.y * h, (1.2f + p.size * 1.4f) * d, strokeP)
            }
        }

        MoodEffectTheme.SUNFLOWER -> {
            cache.drawRadial3(
                nc, 136L, w, h, w * 0.86f, h * 0.62f, w * 0.72f,
                0xFDE047, (0.20f * capped).coerceAtMost(0.28f),
                0.50f, 0x84CC16, (0.08f * capped).coerceAtMost(0.14f),
            )
            for (i in 0 until min(24, pCount)) {
                val p = particles[i]
                val col = when (i % 3) {
                    0 -> 0xFACC15
                    1 -> 0xFDE047
                    else -> 0xBEF264
                }
                val a = ((0.32f + 0.28f * p.depth) * capped).coerceIn(0f, 0.60f)
                if (i % 3 == 2) {
                    fillP.color = argb(col, a)
                    nc.drawCircle(p.x * w, p.y * h, (1.5f + p.size * 1.2f) * d, fillP)
                } else {
                    val sc = ((4.8f + p.size * 3.0f) * d) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.organicLeafPath, p.x * w, p.y * h, sc, sc, p.rotDeg, argb(col, a), fillP)
                }
            }
        }

        MoodEffectTheme.SNOWY_NIGHT -> {
            for (b in 0 until 8) {
                val bx = ((b * 0.618f + 0.08f) % 0.92f + 0.04f) * w
                val by = (0.68f + ((b * 0.382f) % 0.28f)) * h
                val tw = 0.45f + 0.55f * ((sin(t * 2.4f + b * 1.3f) + 1f) * 0.5f)
                val col = when (b % 3) {
                    0 -> 0xF59E0B
                    1 -> 0xEF4444
                    else -> 0x22C55E
                }
                fillP.color = argb(col, (tw * 0.16f * capped).coerceIn(0f, 0.22f))
                nc.drawCircle(bx, by, (9f + (b % 4) * 4f) * d, fillP)
            }
            strokeP.strokeWidth = MoodNativeShapeCache.SNOWFLAKE_STROKE_UNIT
            for (i in 0 until min(28, pCount)) {
                val p = particles[i]
                val a = ((0.24f + 0.32f * p.depth) * capped).coerceIn(0f, 0.62f)
                if (i % 4 == 0) {
                    val sc = ((4.2f + p.size * 3.0f) * d) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.snowflakePath, p.x * w, p.y * h, sc, sc, p.rotDeg, argb(0xFFFFFF, a), strokeP)
                } else {
                    fillP.color = argb(0xFDE68A, a * 0.74f)
                    nc.drawCircle(p.x * w, p.y * h, (1.3f + p.size * 1.6f) * d, fillP)
                }
            }
        }

        MoodEffectTheme.METEOR_SHOWER,
        MoodEffectTheme.BLIZZARD,
        MoodEffectTheme.MIST_FOG,
        MoodEffectTheme.CANDLELIGHT,
        MoodEffectTheme.DANDELION,
        MoodEffectTheme.CITY_RAIN,
        MoodEffectTheme.SUN_GLINT,
        MoodEffectTheme.COSMIC_DUST,
        MoodEffectTheme.CRYSTAL_PRISM,
        MoodEffectTheme.GOLDEN_HOUR,
        MoodEffectTheme.PAPER_PLANE,
        MoodEffectTheme.VINYL_LOUNGE,
        MoodEffectTheme.THUNDER_CLOUD,
        MoodEffectTheme.WISTERIA,
        MoodEffectTheme.BAMBOO_WIND,
        MoodEffectTheme.FIRE_SPARKS,
        MoodEffectTheme.PASTEL_CLOUDS,
        MoodEffectTheme.MIDNIGHT_OCEAN -> {
            drawExtendedMoodAmbientTheme(theme, particles, cache, t, capped, bassBounce, rms, midHigh)
        }
    }

    if (accentColor != Color.Unspecified) {
        drawMoodCoverAccentPoints(particles, cache, t, capped, rms, midHigh, accentColor.toArgb())
    }
    if (glassOptics > 0.05f) {
        drawMoodLiquidGlassCaustics(theme, particles, cache, t, capped, rms, midHigh, accentColor, glassOptics, crystalBoost)
    }
}

private fun DrawScope.drawMoodLiquidGlassCaustics(
    theme: MoodEffectTheme,
    particles: Array<MoodParticle>,
    cache: MoodRenderCache,
    t: Float,
    capped: Float,
    rms: Float,
    midHigh: Float,
    accentColor: Color,
    glassOptics: Float,
    crystalBoost: Float,
) {
    val w = size.width
    val h = size.height
    val d = density
    val nc = drawContext.canvas.nativeCanvas
    val fillP = cache.addFillPaint
    val crystalOn = crystalBoost > 0.05f
    val sheenAlpha = ((if (crystalOn) 0.045f else 0.030f) + rms * 0.018f) * capped * glassOptics
    val sheenCap = sheenAlpha.coerceIn(0f, if (crystalOn) 0.088f else 0.060f)
    if (sheenCap > 0.004f) {
        val sheenRgb = if (crystalOn) 0xE0F2FE else 0xFFFFFF
        cache.drawVertical2(nc, 201L, w, 0f, h * 0.22f, sheenRgb, sheenCap, sheenRgb, 0f, slot = 3)
    }
    if (crystalOn) {
        val tintCrystal = if (accentColor != Color.Unspecified) lerpRgb(0x99F6FF, accentColor.toArgb(), 0.25f) else 0x99F6FF
        for (k in 0 until 5) {
            val p = particles[(k * 13 + 7) % particles.size]
            val tw = 0.25f + 0.75f * ((sin(t * 3.1f + p.phase) + 1f) * 0.5f)
            val a = ((0.14f + midHigh * 0.15f) * tw * capped * crystalBoost).coerceIn(0f, 0.32f)
            if (a <= 0.014f) continue
            val px = p.x * w
            val py = p.y * h
            val arm = (4.0f + p.size * 2.2f) * d
            fillP.color = argb(tintCrystal, a * 0.24f)
            nc.drawCircle(px, py, arm * 1.45f, fillP)
            val sc = arm / 100f
            drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, px, py, sc, sc, 0f, argb(0xFFFFFF, a * 0.85f), fillP)
        }
    }
    val hasDropletOptics = when (theme) {
        MoodEffectTheme.RAIN,
        MoodEffectTheme.STORM,
        MoodEffectTheme.OCEAN,
        MoodEffectTheme.WATER_RIPPLE,
        MoodEffectTheme.UNDERWATER,
        MoodEffectTheme.SNOW,
        MoodEffectTheme.WINTER,
        MoodEffectTheme.SNOWY_NIGHT,
        MoodEffectTheme.AURORA,
        MoodEffectTheme.NIGHT_SKY,
        MoodEffectTheme.CHERRY_WINE,
        MoodEffectTheme.DREAM,
        MoodEffectTheme.MOONLIGHT,
        MoodEffectTheme.RAINBOW,
        MoodEffectTheme.CLOUD_SKY,
        MoodEffectTheme.CITY_RAIN,
        MoodEffectTheme.SUN_GLINT,
        MoodEffectTheme.CRYSTAL_PRISM,
        MoodEffectTheme.MIDNIGHT_OCEAN,
        MoodEffectTheme.BLIZZARD,
        MoodEffectTheme.MIST_FOG,
        MoodEffectTheme.PASTEL_CLOUDS -> true
        else -> false
    }
    if (!hasDropletOptics) return

    val tintBase = if (accentColor != Color.Unspecified) lerpRgb(0xFFFFFF, accentColor.toArgb(), 0.22f) else 0xFFFFFF
    for (k in 0 until 6) {
        val p = particles[(k * 11 + 5) % particles.size]
        val tw = 0.30f + 0.70f * ((sin(t * 2.6f + p.phase) + 1f) * 0.5f)
        val a = ((0.15f + midHigh * 0.13f) * tw * capped * glassOptics).coerceIn(0f, 0.26f)
        if (a <= 0.012f) continue
        val px = p.x * w
        val py = p.y * h
        val r = (1.6f + p.size * 1.4f) * d
        fillP.color = argb(tintBase, a * 0.28f)
        nc.drawCircle(px, py, r * 2.2f, fillP)
        fillP.color = argb(0xFFFFFF, a * 0.80f)
        nc.drawCircle(px - r * 0.22f, py - r * 0.22f, r * 0.52f, fillP)
    }
}

private fun DrawScope.drawMoodCoverAccentPoints(
    particles: Array<MoodParticle>,
    cache: MoodRenderCache,
    t: Float,
    capped: Float,
    rms: Float,
    midHigh: Float,
    accentRgb: Int,
) {
    val w = size.width
    val h = size.height
    val d = density
    val nc = drawContext.canvas.nativeCanvas
    val fillP = cache.addFillPaint
    val sheenAlpha = ((0.042f + rms * 0.032f) * capped).coerceIn(0f, 0.10f)
    cache.drawVertical2(nc, 202L, w, 0f, h * 0.24f, accentRgb, sheenAlpha, accentRgb, 0f, slot = 2)
    val pointRgb = lerpRgb(accentRgb, 0xFFFFFF, 0.24f)
    for (k in 0 until 8) {
        val p = particles[(k * 7 + 3) % particles.size]
        val tw = 0.25f + 0.75f * ((sin(t * 3.0f + p.phase) + 1f) * 0.5f)
        val a = ((0.18f + midHigh * 0.16f) * tw * capped).coerceIn(0f, 0.42f)
        val px = p.x * w
        val py = p.y * h
        if (k % 3 == 0) {
            val sc = (((3.2f + p.size * 2.2f) * d) * tw) / 100f
            drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, px, py, sc, sc, 0f, argb(pointRgb, a), fillP)
        } else {
            val r = (1.3f + p.size * 1.4f) * d
            fillP.color = argb(accentRgb, a * 0.30f)
            nc.drawCircle(px, py, r * 2.1f, fillP)
            fillP.color = argb(pointRgb, a * 0.82f)
            nc.drawCircle(px, py, r, fillP)
        }
    }
}

private fun drawNativeJellyfish(
    nc: AndroidCanvas,
    d: Float,
    cx: Float,
    cy: Float,
    sz: Float,
    pulse: Float,
    rgb: Int,
    alpha: Float,
    path: AndroidPath,
    fillP: AndroidPaint,
    strokeP: AndroidPaint,
) {
    val bellW = sz * (1.0f + pulse * 0.14f)
    val bellH = sz * (0.72f - pulse * 0.08f)
    path.rewind()
    path.moveTo(cx - bellW * 0.5f, cy)
    path.cubicTo(cx - bellW * 0.48f, cy - bellH, cx + bellW * 0.48f, cy - bellH, cx + bellW * 0.5f, cy)
    path.close()
    fillP.color = argb(rgb, alpha)
    nc.drawPath(path, fillP)

    strokeP.strokeWidth = 1.2f * d
    strokeP.color = argb(rgb, alpha * 0.72f)
    for (tIdx in -1..1) {
        val tx = cx + tIdx * bellW * 0.24f
        path.rewind()
        path.moveTo(tx, cy)
        path.cubicTo(tx + sin(pulse + tIdx) * bellW * 0.25f, cy + sz * 0.48f, tx - sin(pulse + tIdx) * bellW * 0.25f, cy + sz * 0.92f, tx, cy + sz * 1.35f)
        nc.drawPath(path, strokeP)
    }
}

private fun drawNativeLightning(
    nc: AndroidCanvas,
    d: Float,
    startX: Float,
    startY: Float,
    endY: Float,
    spreadX: Float,
    colorArgb: Int,
    path: AndroidPath,
    strokeP: AndroidPaint,
    wide: Boolean,
) {
    path.rewind()
    path.moveTo(startX, startY)
    val mid1X = startX - spreadX * 1.1f
    val mid1Y = startY + (endY - startY) * 0.34f
    val mid2X = startX + spreadX * 0.55f
    val mid2Y = startY + (endY - startY) * 0.54f
    val endX = startX - spreadX * 0.75f
    path.lineTo(mid1X, mid1Y)
    path.lineTo(mid2X, mid2Y)
    path.lineTo(endX, endY)
    strokeP.strokeWidth = (if (wide) 5.0f else 1.8f) * d
    strokeP.color = colorArgb
    nc.drawPath(path, strokeP)

    path.rewind()
    path.moveTo(mid1X, mid1Y)
    path.lineTo(mid1X - spreadX * 0.85f, mid1Y + (endY - startY) * 0.24f)
    strokeP.strokeWidth = (if (wide) 3.0f else 1.1f) * d
    val baseA = ((colorArgb ushr 24) and 0xFF) / 255f
    strokeP.color = argb(colorArgb, baseA * 0.65f)
    nc.drawPath(path, strokeP)
}

// ---------------------------------------------------------------------------- 베이스 모드 전용 3D 원근 워프 이펙트 (42종, 0-GC Native Canvas)

internal fun DrawScope.drawMoodBassWarpTheme(
    theme: MoodEffectTheme,
    warpParticles: Array<MoodWarpParticle>,
    cache: MoodRenderCache,
    t: Float,
    vis: Float,
    bassWeight: Float,
    bassBounce: Float,
    @Suppress("UNUSED_PARAMETER") kickImpulse: Float,
    speedMul: Float,
    originX: Float,
    originY: Float,
    accentColor: Color = Color.Unspecified,
) {
    val bw = (vis * bassWeight).coerceIn(0f, 1.35f)
    if (bw <= 0.01f) return
    val w = size.width
    val h = size.height
    if (w <= 2f || h <= 2f) return

    val d = density
    val nc = drawContext.canvas.nativeCanvas
    val fillP = cache.addFillPaint
    val strokeP = cache.addStrokePaint
    val path = cache.nativePath
    val maxReach = hypot(w.toDouble(), h.toDouble()).toFloat() * 0.72f
    val streakBoost = (0.55f + bassBounce * 1.45f) * speedMul.pow(0.75f)
    val pRgb = theme.primaryColorInt and 0x00FFFFFF
    val sRgb = theme.secondaryColorInt and 0x00FFFFFF
    val hasAccent = accentColor != Color.Unspecified
    val accentRgb = if (hasAccent) accentColor.toArgb() else 0

    for (i in warpParticles.indices) {
        val wp = warpParticles[i]
        val z = wp.z
        if (z <= 0.05f || z >= 1.0f) continue

        val dirX = cos(wp.angle)
        val dirY = sin(wp.angle)
        val rNow = (wp.radialSpread / z) * maxReach * 0.13f
        val zTrail = (wp.prevZ + (wp.prevZ - z) * streakBoost).coerceAtMost(1.0f)
        val rPrev = (wp.radialSpread / zTrail) * maxReach * 0.13f

        val nx = originX + dirX * rNow
        val ny = originY + dirY * rNow
        val px = originX + dirX * rPrev
        val py = originY + dirY * rPrev

        if (px < -56f && nx < -56f) continue
        if (px > w + 56f && nx > w + 56f) continue
        if (py < -56f && ny < -56f) continue
        if (py > h + 56f && ny > h + 56f) continue

        val fadeIn = ((1f - z) / 0.24f).coerceIn(0f, 1f)
        val depthBoost = (1f - z).pow(0.85f)
        val alpha = (fadeIn * wp.brightness * (0.44f + 0.34f * depthBoost + 0.18f * bassBounce) * bw).coerceIn(0f, 0.82f)
        if (alpha <= 0.015f) continue

        val headSize = (1.2f + depthBoost * 3.8f) * wp.sizeScale * d
        val baseRgb = if (wp.colorSlot % 2 == 0) pRgb else sRgb
        val rgb = if (hasAccent && i % 5 == 0) lerpRgb(baseRgb, accentRgb, 0.36f) else baseRgb

        when (theme) {
            MoodEffectTheme.CHERRY_BLOSSOM -> {
                drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.45f, headSize * 0.65f, strokeP)
                val sc = (headSize * 1.65f) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.sakuraPetalPath, nx, ny, sc, sc, wp.rotDeg, argb(lerpRgb(rgb, 0xFFFFFF, 0.25f), alpha), fillP)
            }

            MoodEffectTheme.ROSE -> {
                drawNativeTaperedStreak(nc, px, py, nx, ny, 0x9F1239, alpha * 0.50f, headSize * 0.6f, strokeP)
                val sc = (headSize * 1.7f) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.rosePetalPath, nx, ny, sc, sc, wp.rotDeg, argb(rgb, alpha), fillP)
            }

            MoodEffectTheme.AUTUMN -> {
                val sc = (headSize * 1.75f) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.mapleLeafPath, nx, ny, sc, sc, wp.rotDeg, argb(rgb, alpha), fillP)
            }

            MoodEffectTheme.FOREST, MoodEffectTheme.SPRING, MoodEffectTheme.SUNFLOWER -> {
                val sc = (headSize * 1.65f) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.organicLeafPath, nx, ny, sc, sc, wp.rotDeg, argb(rgb, alpha), fillP)
            }

            MoodEffectTheme.BUTTERFLY -> {
                val flap = (0.35f + 0.65f * abs(sin(t * 9f + wp.angle))).coerceIn(0.28f, 1.0f)
                val sz = headSize * 1.55f
                drawNativeFillShape(nc, MoodNativeShapeCache.butterflyPath, nx, ny, (sz * flap) / 100f, sz / 100f, wp.rotDeg * 0.2f, argb(rgb, alpha), fillP)
            }

            MoodEffectTheme.LANTERN -> {
                val lw = headSize * 1.9f
                val sc = lw / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.lanternPath, nx, ny, sc, sc, wp.rotDeg * 0.08f, argb(0xF59E0B, alpha * 0.70f), fillP)
                fillP.color = argb(0xFEF08A, alpha * 0.92f)
                nc.drawCircle(nx, ny + (lw * 1.28f) * 0.24f, lw * 0.22f, fillP)
            }

            MoodEffectTheme.SNOW, MoodEffectTheme.WINTER, MoodEffectTheme.SNOWY_NIGHT -> {
                val c = when (theme) {
                    MoodEffectTheme.WINTER -> 0x67E8F9
                    MoodEffectTheme.SNOWY_NIGHT -> if (wp.colorSlot % 2 == 0) 0xFDE047 else 0xFFFFFF
                    else -> 0xBAE6FD
                }
                drawNativeTaperedStreak(nc, px, py, nx, ny, c, alpha * 0.45f, headSize * 0.55f, strokeP)
                if (wp.colorSlot % 2 == 0) {
                    strokeP.strokeWidth = MoodNativeShapeCache.SNOWFLAKE_STROKE_UNIT
                    val sc = (headSize * 1.6f) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.snowflakePath, nx, ny, sc, sc, wp.rotDeg, argb(0xFFFFFF, alpha), strokeP)
                } else {
                    strokeP.strokeWidth = MoodNativeShapeCache.HEXAGON_STROKE_UNIT
                    val sc = (headSize * 1.4f) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.hexagonPath, nx, ny, sc, sc, wp.rotDeg, argb(c, alpha), strokeP)
                }
            }

            MoodEffectTheme.LOVE -> {
                drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.42f, headSize * 0.55f, strokeP)
                val sc = (headSize * 1.55f) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.heartPath, nx, ny, sc, sc, wp.rotDeg * 0.1f, argb(rgb, alpha), fillP)
            }

            MoodEffectTheme.RAINBOW -> {
                val rCol = RAINBOW_RGBS[(wp.colorSlot + (wp.angle * 3f).toInt().coerceAtLeast(0)) % RAINBOW_RGBS.size]
                drawNativeTaperedStreak(nc, px, py, nx, ny, rCol, alpha * 0.85f, headSize * 0.72f, strokeP)
                val sc = (headSize * 1.4f) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, nx, ny, sc, sc, 0f, argb(lerpRgb(rCol, 0xFFFFFF, 0.35f), alpha), fillP)
            }

            MoodEffectTheme.GOLD_LUXURY, MoodEffectTheme.ANIME_MAGIC -> {
                drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.72f, headSize * 0.62f, strokeP)
                val sc = (headSize * 1.45f) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.diamondPath, nx, ny, sc, sc, wp.rotDeg * 0.3f, argb(lerpRgb(rgb, 0xFFFFFF, 0.30f), alpha), fillP)
            }

            MoodEffectTheme.NIGHT_SKY, MoodEffectTheme.SPACE, MoodEffectTheme.AURORA -> {
                drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.82f, headSize * 0.72f, strokeP)
                val sc = (headSize * 1.55f) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, nx, ny, sc, sc, 0f, argb(lerpRgb(rgb, 0xFFFFFF, 0.35f), alpha), fillP)
            }

            MoodEffectTheme.OCEAN, MoodEffectTheme.WATER_RIPPLE, MoodEffectTheme.UNDERWATER -> {
                drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.48f, headSize * 0.45f, strokeP)
                strokeP.strokeWidth = 1.3f * d
                strokeP.color = argb(lerpRgb(rgb, 0xFFFFFF, 0.35f), alpha)
                nc.drawCircle(nx, ny, headSize * 0.95f, strokeP)
            }

            MoodEffectTheme.FIRE, MoodEffectTheme.SUNSET, MoodEffectTheme.SUMMER, MoodEffectTheme.DESERT, MoodEffectTheme.BLOOD_MOON -> {
                drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.38f, headSize * 1.4f, strokeP)
                drawNativeTaperedStreak(nc, px, py, nx, ny, lerpRgb(rgb, 0xFEF08A, 0.35f), alpha * 0.88f, headSize * 0.58f, strokeP)
                fillP.color = argb(lerpRgb(rgb, 0xFFFFFF, 0.30f), alpha)
                nc.drawCircle(nx, ny, headSize * 0.65f, fillP)
            }

            MoodEffectTheme.CYBER, MoodEffectTheme.NEON_CITY, MoodEffectTheme.CLUB, MoodEffectTheme.MIDNIGHT_DRIVE -> {
                drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.34f, headSize * 1.55f, strokeP)
                drawNativeTaperedStreak(nc, px, py, nx, ny, lerpRgb(rgb, 0xFFFFFF, 0.45f), alpha * 0.90f, headSize * 0.55f, strokeP)
                val sc = (headSize * 1.15f) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.hexagonPath, nx, ny, sc, sc, wp.angle * 57.3f, argb(rgb, alpha), fillP)
            }

            MoodEffectTheme.STORM -> {
                val mx = (px + nx) * 0.5f + sin(t * 18f + wp.angle * 4f) * 5f * d
                val my = (py + ny) * 0.5f + cos(t * 18f + wp.angle * 4f) * 5f * d
                path.rewind(); path.moveTo(px, py); path.lineTo(mx, my); path.lineTo(nx, ny)
                strokeP.strokeWidth = headSize * 0.55f
                strokeP.color = argb(lerpRgb(rgb, 0xFFFFFF, 0.4f), alpha * 0.85f)
                nc.drawPath(path, strokeP)
            }

            MoodEffectTheme.RAIN, MoodEffectTheme.BREAKUP -> {
                if (cache.isPrismSynth) {
                    val safe = centralReadabilityAttenuation((nx / w).coerceIn(0f, 1f), (ny / h).coerceIn(0f, 1f))
                    drawNativeSoftOrb(nc, nx, ny, headSize * 1.45f, lerpRgb(rgb, 0xFFFFFF, 0.35f), alpha * 0.52f * safe, fillP)
                } else {
                    drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.82f, headSize * 0.55f, strokeP)
                    fillP.color = argb(lerpRgb(rgb, 0xFFFFFF, 0.45f), alpha)
                    nc.drawCircle(nx, ny, headSize * 0.5f, fillP)
                }
            }

            MoodEffectTheme.FIREWORKS -> {
                drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.85f, headSize * 0.65f, strokeP)
                val sc = (headSize * 1.4f) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, nx, ny, sc, sc, 0f, argb(0xFEF08A, alpha), fillP)
            }

            MoodEffectTheme.NOSTALGIA -> {
                // Warm vintage film bokeh orbs only — avoid harsh diagonal radial streaks near screen corners.
                fillP.color = argb(rgb, alpha * 0.26f)
                nc.drawCircle(nx, ny, headSize * 1.95f, fillP)
                fillP.color = argb(lerpRgb(rgb, 0xFFFFFF, 0.35f), alpha * 0.78f)
                nc.drawCircle(nx, ny, headSize * 0.70f, fillP)
            }

            MoodEffectTheme.FIREFLY,
            MoodEffectTheme.DREAM,
            MoodEffectTheme.MOONLIGHT,
            MoodEffectTheme.DAWN,
            MoodEffectTheme.CLOUD_SKY,
            MoodEffectTheme.COFFEE_CAFE,
            MoodEffectTheme.CHERRY_WINE -> {
                drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.58f, headSize * 0.7f, strokeP)
                fillP.color = argb(rgb, alpha * 0.30f)
                nc.drawCircle(nx, ny, headSize * 1.85f, fillP)
                fillP.color = argb(lerpRgb(rgb, 0xFFFFFF, 0.45f), alpha)
                nc.drawCircle(nx, ny, headSize * 0.65f, fillP)
            }

            MoodEffectTheme.METEOR_SHOWER,
            MoodEffectTheme.BLIZZARD,
            MoodEffectTheme.MIST_FOG,
            MoodEffectTheme.CANDLELIGHT,
            MoodEffectTheme.DANDELION,
            MoodEffectTheme.CITY_RAIN,
            MoodEffectTheme.SUN_GLINT,
            MoodEffectTheme.COSMIC_DUST,
            MoodEffectTheme.CRYSTAL_PRISM,
            MoodEffectTheme.GOLDEN_HOUR,
            MoodEffectTheme.PAPER_PLANE,
            MoodEffectTheme.VINYL_LOUNGE,
            MoodEffectTheme.THUNDER_CLOUD,
            MoodEffectTheme.WISTERIA,
            MoodEffectTheme.BAMBOO_WIND,
            MoodEffectTheme.FIRE_SPARKS,
            MoodEffectTheme.PASTEL_CLOUDS,
            MoodEffectTheme.MIDNIGHT_OCEAN -> {
                drawExtendedMoodBassWarpParticle(
                    theme, nc, d, t, wp, px, py, nx, ny, rgb, alpha, headSize, fillP, strokeP, path,
                    isPrismSynth = cache.isPrismSynth,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------- 가사 없는 곡 전용 앱 강조 색상(표지 색상) 이펙트

internal fun DrawScope.drawAccentAmbientEffect(
    particles: Array<MoodParticle>,
    cache: MoodRenderCache,
    t: Float,
    vis: Float,
    bassBounce: Float,
    rms: Float,
    midHigh: Float,
    accentA: Color,
    accentB: Color,
    accentC: Color,
) {
    if (vis <= 0.008f) return
    val w = size.width
    val h = size.height
    if (w <= 2f || h <= 2f) return

    val d = density
    val nc = drawContext.canvas.nativeCanvas
    val fillP = cache.addFillPaint
    val rgbA = accentA.toArgb()
    val rgbB = accentB.toArgb()
    val rgbC = accentC.toArgb()

    val vCap = vis.coerceIn(0f, 1.2f)
    cache.drawVertical3(
        nc, 301L, w, h,
        rgbA, (0.12f + rms * 0.07f) * vCap,
        0.38f, rgbB, 0.035f * vCap,
        rgbB, 0f,
    )

    val count = min(36, particles.size)
    for (i in 0 until count) {
        val p = particles[i]
        val col = when (p.colorSlot % 4) {
            0 -> rgbA
            1 -> rgbB
            2 -> rgbC
            else -> 0xFFFFFF
        }
        val tw = 0.35f + 0.65f * ((sin(t * 2.6f + p.phase) + 1f) * 0.5f)
        val a = ((0.26f + p.depth * 0.40f + midHigh * 0.20f + bassBounce * 0.12f) * tw * vis).coerceIn(0f, 0.78f)
        val cx = p.x * w
        val cy = p.y * h
        when (i % 5) {
            0 -> {
                val sc = (((4.2f + p.size * 3.4f) * d) * (0.75f + 0.35f * tw)) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, cx, cy, sc, sc, 0f, argb(col, a), fillP)
            }
            1 -> {
                val sc = ((3.6f + p.size * 2.2f) * d) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.diamondPath, cx, cy, sc, sc, p.rotDeg * 0.28f, argb(col, a * 0.82f), fillP)
            }
            else -> {
                val r = (1.6f + p.size * 2.8f) * d
                fillP.color = argb(col, a * 0.24f)
                nc.drawCircle(cx, cy, r * 2.2f, fillP)
                fillP.color = argb(lerpRgb(col, 0xFFFFFF, 0.28f), a * 0.84f)
                nc.drawCircle(cx, cy, r, fillP)
            }
        }
    }
}

internal fun DrawScope.drawAccentBassWarpEffect(
    warpParticles: Array<MoodWarpParticle>,
    cache: MoodRenderCache,
    @Suppress("UNUSED_PARAMETER") t: Float,
    vis: Float,
    bassWeight: Float,
    bassBounce: Float,
    @Suppress("UNUSED_PARAMETER") kickImpulse: Float,
    speedMul: Float,
    originX: Float,
    originY: Float,
    accentA: Color,
    accentB: Color,
    accentC: Color,
) {
    val bw = (vis * bassWeight).coerceIn(0f, 1.35f)
    if (bw <= 0.01f) return
    val w = size.width
    val h = size.height
    if (w <= 2f || h <= 2f) return

    val d = density
    val nc = drawContext.canvas.nativeCanvas
    val fillP = cache.addFillPaint
    val strokeP = cache.addStrokePaint
    val maxReach = hypot(w.toDouble(), h.toDouble()).toFloat() * 0.72f
    val streakBoost = (0.55f + bassBounce * 1.45f) * speedMul.pow(0.75f)
    val rgbA = accentA.toArgb()
    val rgbB = accentB.toArgb()
    val rgbC = accentC.toArgb()
    val rgbW = lerpRgb(rgbA, 0xFFFFFF, 0.38f)

    for (i in warpParticles.indices) {
        val wp = warpParticles[i]
        val z = wp.z
        if (z <= 0.05f || z >= 1.0f) continue

        val dirX = cos(wp.angle)
        val dirY = sin(wp.angle)
        val rNow = (wp.radialSpread / z) * maxReach * 0.13f
        val zTrail = (wp.prevZ + (wp.prevZ - z) * streakBoost).coerceAtMost(1.0f)
        val rPrev = (wp.radialSpread / zTrail) * maxReach * 0.13f

        val nx = originX + dirX * rNow
        val ny = originY + dirY * rNow
        val px = originX + dirX * rPrev
        val py = originY + dirY * rPrev

        if (px < -56f && nx < -56f) continue
        if (px > w + 56f && nx > w + 56f) continue
        if (py < -56f && ny < -56f) continue
        if (py > h + 56f && ny > h + 56f) continue

        val fadeIn = ((1f - z) / 0.24f).coerceIn(0f, 1f)
        val depthBoost = (1f - z).pow(0.85f)
        val alpha = (fadeIn * wp.brightness * (0.45f + 0.32f * depthBoost + 0.16f * bassBounce) * bw).coerceIn(0f, 0.82f)
        if (alpha <= 0.015f) continue

        val col = when (i % 4) {
            0 -> rgbA
            1 -> rgbB
            2 -> rgbC
            else -> rgbW
        }
        val headSize = (0.95f + depthBoost * 1.65f) * wp.sizeScale * d
        val dx = nx - px
        val dy = ny - py
        val lenSq = dx * dx + dy * dy

        if (lenSq > 2.2f) {
            drawNativeTaperedStreak(nc, px, py, nx, ny, col, alpha * 0.34f, (headSize * 2.8f).coerceAtLeast(3.0f * d), strokeP)
            drawNativeTaperedStreak(nc, px, py, nx, ny, lerpRgb(col, 0xFFFFFF, 0.42f), alpha * 0.84f, (headSize * 1.15f).coerceAtLeast(1.4f * d), strokeP)
        }
        if (i % 4 == 0) {
            val sc = (headSize * 1.55f) / 100f
            drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, nx, ny, sc, sc, 0f, argb(lerpRgb(col, 0xFFFFFF, 0.45f), alpha * 0.88f), fillP)
        } else {
            fillP.color = argb(col, alpha * 0.38f)
            nc.drawCircle(nx, ny, headSize * 1.9f, fillP)
            fillP.color = argb(lerpRgb(col, 0xFFFFFF, 0.45f), alpha * 0.92f)
            nc.drawCircle(nx, ny, headSize, fillP)
        }
    }
}
