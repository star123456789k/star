package com.prism.music.custom

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.prism.music.data.prefs.LightStyle
import com.prism.music.data.prefs.SurfaceTint
import com.prism.music.ui.player.AlbumThreeColors
import com.prism.music.ui.player.rememberAlbumThreeColors
import com.prism.music.ui.theme.Backdrop
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.drift
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * [ScreenBackdrop]과 [TopScrollEdge]가 동일한 애니메이션 위상을 공유하기 위한 위상 클럭 CompositionLocal.
 * 스크롤 시 상단 엣지와 배경 사이의 미세한 위상 어긋남(seam)을 0px로 제거합니다.
 */
val LocalBackdropClock = compositionLocalOf<State<Float>?> { null }

/**
 * 리퀴드 글래스 & 크리스탈 톤 전용 광학 배경 렌더링 엔진.
 *
 * 기존 96px 소프트웨어 박스 블러 + 바이너리 노이즈 그레인 대신,
 * API 33+ AGSL [RuntimeShader](및 API 26~32 다층 Canvas 폴백)로
 * 탁함·기하학 밴딩 없이 실크처럼 매끄러운 60/120fps 광학 그라디언트와 커스틱을 그립니다.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LiquidBackdropShader {
    private val shader = runCatching { RuntimeShader(LIQUID_BACKDROP_AGSL) }.getOrNull()
    private val cachedBrush = shader?.let { ShaderBrush(it) }
    private var cachedW = -1f
    private var cachedH = -1f

    fun brushOrNull(
        width: Float,
        height: Float,
        phase: Float,
        mode: Int,
        dark: Boolean,
        strength: Float,
        crystal: Float,
        base: Color,
        c0: Color,
        c1: Color,
        c2: Color,
    ): ShaderBrush? {
        val sh = shader ?: return null
        val br = cachedBrush ?: return null
        if (width != cachedW || height != cachedH) {
            cachedW = width
            cachedH = height
            sh.setFloatUniform("uRes", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        }
        sh.setFloatUniform("uPhase", phase)
        sh.setFloatUniform("uMode", mode.toFloat())
        sh.setFloatUniform("uDark", if (dark) 1f else 0f)
        sh.setFloatUniform("uStrength", strength)
        sh.setFloatUniform("uCrystal", crystal)
        sh.setFloatUniform("uBase", base.red, base.green, base.blue)
        sh.setFloatUniform("uC0", c0.red, c0.green, c0.blue)
        sh.setFloatUniform("uC1", c1.red, c1.green, c1.blue)
        sh.setFloatUniform("uC2", c2.red, c2.green, c2.blue)
        return br
    }

    companion object {
        private const val LIQUID_BACKDROP_AGSL = """
            uniform float2 uRes;
            uniform float uPhase;
            uniform float uMode;
            uniform float uDark;
            uniform float uStrength;
            uniform float uCrystal;
            uniform float3 uBase;
            uniform float3 uC0;
            uniform float3 uC1;
            uniform float3 uC2;

            float blob(float2 p, float2 c, float2 r) {
                float2 d = (p - c) / r;
                return exp(-dot(d, d) * 1.18);
            }

            float hash12(float2 p) {
                float3 p3 = fract(float3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / max(uRes, float2(1.0));
                float aspect = uRes.x / max(uRes.y, 1.0);
                float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.5);
                float a = uPhase * 6.2831853;

                // 부드러운 저주파 도메인 워프 (반복 격자·물방울 패턴 없이 실크처럼 유려한 흐름)
                float2 warp = float2(
                    sin(p.y * 1.85 + a) * 0.11 + cos(p.x * 1.45 - a) * 0.07,
                    cos(p.x * 1.75 + a) * 0.11 + sin(p.y * 1.35 - a) * 0.07
                );
                float2 q = p + warp;

                // 4개의 넓고 유기적인 광학 라이트 필드 (정수 고조파로 26초 루프 이음새 0)
                float2 o0 = float2(sin(a) * 0.28 - 0.16, cos(a) * 0.14 - 0.30);
                float2 o1 = float2(cos(a + 1.3) * 0.30 + 0.22, sin(a + 0.7) * 0.16 - 0.02);
                float2 o2 = float2(sin(a + 2.7) * 0.26 - 0.08, cos(a + 2.1) * 0.14 + 0.30);
                float2 o3 = float2(cos(a + 4.1) * 0.24 + 0.04, sin(a + 3.4) * 0.12 - 0.18);

                float b0 = blob(q, o0, float2(0.86, 0.68));
                float b1 = blob(q, o1, float2(0.82, 0.72));
                float b2 = blob(q, o2, float2(0.90, 0.66));
                float b3 = blob(q, o3, float2(0.78, 0.64));

                // 부드러운 실크 커튼 명암 (격자 없이 완만한 단일 흐름)
                float silkFold = smoothstep(0.05, 0.95, sin(q.x * 1.9 + q.y * 1.4 + a) * 0.5 + 0.5);

                // 모드별 광학 특징 (0:Silk, 1:CrystalPrism, 2:Caustics, 3:Aurora, 4:PearlNoir, 5:AlbumPrism)
                float sheen = 0.0;
                float3 prismTint = float3(0.0);

                if (uMode > 0.5 && uMode < 1.5) {
                    // 1: Crystal Prism — 부드러운 대각선 프리즘 스펙트럼 빔
                    float diagA = exp(-pow((q.x * 0.80 - q.y * 0.60) + sin(a) * 0.12, 2.0) * 6.5);
                    float diagB = exp(-pow((q.x * 0.52 + q.y * 0.85) - cos(a) * 0.12, 2.0) * 7.5);
                    sheen = (diagA * 0.42 + diagB * 0.30);
                    prismTint = uC0 * diagA * 0.24 + uC1 * diagB * 0.22 + uC2 * (diagA * diagB) * 0.30;
                } else if (uMode > 1.5 && uMode < 2.5) {
                    // 2: Glass Caustics — 유기적으로 일렁이는 부드러운 물결 굴절광
                    float waveA = exp(-pow(sin(q.x * 2.4 + q.y * 1.8 + a), 2.0) * 4.5);
                    float waveB = exp(-pow(cos(q.x * 1.9 - q.y * 2.3 - a), 2.0) * 4.5);
                    sheen = (waveA * 0.26 + waveB * 0.22) * (0.55 + 0.45 * b0);
                } else if (uMode > 2.5 && uMode < 3.5) {
                    // 3: Optical Aurora — 세로로 흐르는 오로라 커튼
                    float aurA = exp(-pow((q.x + 0.16) * 2.2 + sin(q.y * 1.8 + a) * 0.45, 2.0) * 1.8);
                    float aurB = exp(-pow((q.x - 0.18) * 2.0 - cos(q.y * 1.6 - a) * 0.42, 2.0) * 1.9);
                    silkFold = clamp(aurA * 0.55 + aurB * 0.45, 0.0, 1.0);
                    sheen = aurA * aurB * 0.24;
                } else if (uMode > 3.5 && uMode < 4.5) {
                    // 4: Pearl Noir — 미니멀 스튜디오 대각선 라이트 샤프트
                    float shaft = exp(-pow(q.x * 0.64 + q.y * 0.76 + 0.10 + sin(a) * 0.06, 2.0) * 5.2);
                    sheen = shaft * 0.32;
                    silkFold = shaft * 0.42 + silkFold * 0.22;
                } else if (uMode > 4.5) {
                    // 5: Album Prism — 앨범 색상이 부드럽게 번지는 광학 프리즘
                    float diagP = exp(-pow((q.x * 0.74 - q.y * 0.67) + sin(a) * 0.10, 2.0) * 5.8);
                    sheen = diagP * 0.30;
                    prismTint = mix(uC0, uC2, uv.y) * diagP * 0.22;
                } else {
                    // 0: Liquid Silk / Ambient — 순수하고 맑은 리퀴드 메쉬
                    float softVeil = exp(-pow((q.x * 0.60 - q.y * 0.80) + sin(a) * 0.08, 2.0) * 4.5);
                    sheen = softVeil * 0.14;
                }

                if (uCrystal > 0.02) {
                    float crystVeil = exp(-pow((q.x * 0.76 + q.y * 0.65) - cos(a) * 0.09, 2.0) * 6.5);
                    sheen += crystVeil * 0.14 * uCrystal;
                }

                float3 fieldCol = uC0 * (b0 * 0.52 + silkFold * 0.12)
                                + uC1 * (b1 * 0.48 + (1.0 - silkFold) * 0.10)
                                + uC2 * (b2 * 0.44 + b3 * 0.20)
                                + prismTint;

                // 가독성 보호: 하단으로 갈수록 베이스 톤에 자연스럽게 안착
                float readFade = mix(1.0, 0.52, smoothstep(0.14, 0.96, uv.y));
                float3 outCol;

                if (uDark > 0.5) {
                    float glowGain = (0.30 + 0.08 * uCrystal) * uStrength * readFade;
                    float3 sheenAdd = mix(uC1, float3(0.90, 0.96, 1.0), 0.42) * sheen * (0.14 + 0.08 * uCrystal) * uStrength * readFade;
                    outCol = uBase + fieldCol * glowGain + sheenAdd;
                    // 채널별 절단(색상 왜곡) 대신 휘도 보존 소프트 톤매핑으로 색 순도와 4.5:1 대비 동시 보장
                    float lum = dot(outCol, float3(0.2126, 0.7152, 0.0722));
                    float softLum = min(lum / (1.0 + lum * 1.35), 0.29);
                    outCol = (lum > 0.0001) ? outCol * (softLum / lum) : outCol;
                } else {
                    float tintGain = (0.26 + 0.06 * uCrystal) * uStrength * readFade;
                    float3 pastelField = mix(uBase, fieldCol * 0.84 + float3(0.16), 0.70);
                    outCol = mix(uBase, pastelField, clamp((b0 + b1 + b2) * 0.34 * tintGain + silkFold * 0.10 * uStrength, 0.0, 0.56));
                    outCol = min(outCol + float3(sheen * (0.07 + 0.05 * uCrystal) * uStrength), float3(1.0));
                    outCol = max(outCol, float3(0.78));
                }

                // 서브-LSB 디더링으로 8bit 그라디언트 밴딩 제거
                float dither = (hash12(fragCoord) - 0.5) / 255.0;
                outCol = clamp(outCol + dither, 0.0, 1.0);
                return half4(half3(outCol), 1.0);
            }
        """
    }
}

private fun tuneFieldColor(color: Color, dark: Boolean): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    if (dark) {
        hsl[1] = hsl[1].coerceIn(0.42f, 0.92f)
        hsl[2] = hsl[2].coerceIn(0.36f, 0.60f)
    } else {
        hsl[1] = hsl[1].coerceIn(0.38f, 0.86f)
        hsl[2] = hsl[2].coerceIn(0.58f, 0.80f)
    }
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun shiftHueColor(color: Color, deltaDeg: Float, dark: Boolean): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[0] = (hsl[0] + deltaDeg + 360f) % 360f
    if (dark) {
        hsl[1] = hsl[1].coerceIn(0.38f, 0.88f)
        hsl[2] = hsl[2].coerceIn(0.34f, 0.58f)
    } else {
        hsl[1] = hsl[1].coerceIn(0.34f, 0.82f)
        hsl[2] = hsl[2].coerceIn(0.60f, 0.82f)
    }
    return Color(ColorUtils.HSLToColor(hsl))
}

private fun neutralSilkPalette(dark: Boolean, pureBlack: Boolean): List<Color> = if (dark) {
    listOf(
        if (pureBlack) Color.Black else Color(0xFF0A0C10),
        Color(0xFF475569),
        Color(0xFF64748B),
        Color(0xFF334155),
    )
} else {
    listOf(
        Color(0xFFF6F7FA),
        Color(0xFFCBD5E1),
        Color(0xFFE2E8F0),
        Color(0xFFBAC6D6),
    )
}

/**
 * 앰비언트(`Backdrop.DEFAULT`) + 리퀴드 글래스 활성 시 그려지는 깔끔하고 입체적인 광학 배경.
 * - [SurfaceTint.AUTO]: 현재 재생 중(또는 최근) 곡의 앨범 아트 3색 조화 팔레트 (부드러운 900ms 전환)
 * - [SurfaceTint.NEUTRAL] / [LightStyle.WHITE]: 세련된 펄 누아르 모노크롬 실크
 * - [SurfaceTint.ACCENT] / [SurfaceTint.CUSTOM]: 강조색/사용자 색 기반 3색 광학 조화
 */
@Composable
fun LiquidAmbientBackdrop(modifier: Modifier = Modifier) {
    val c = LocalContainer.current
    val settings = LocalAppSettings.current
    val dark = LocalIsDark.current
    val pureBlack = dark && settings.pureBlack
    val motion = settings.backdropMotion && !settings.reduceMotion
    val current by c.player.currentSong.collectAsState()
    val recent by c.library.recent.collectAsState()
    val url = current?.thumbnail ?: recent.firstOrNull()?.thumbnail

    val fallbackAccent = MaterialTheme.colorScheme.primary
    val albumColors: AlbumThreeColors = rememberAlbumThreeColors(url, fallbackAccent)

    val plain = settings.surfaceTint == SurfaceTint.NEUTRAL || settings.lightStyle == LightStyle.WHITE
    val targetPalette = when {
        plain -> neutralSilkPalette(dark, pureBlack)
        settings.surfaceTint == SurfaceTint.ACCENT -> {
            val strength = settings.surfaceTintStrength.coerceIn(0.4f, 1.5f)
            val a = MaterialTheme.colorScheme.primary
            val base = if (pureBlack) Color.Black else if (dark) lerp(Color(0xFF080A10), a, 0.06f * strength) else lerp(Color(0xFFF5F7FB), a, 0.05f * strength)
            listOf(base, tuneFieldColor(a, dark), shiftHueColor(a, 38f, dark), shiftHueColor(a, -42f, dark))
        }
        settings.surfaceTint == SurfaceTint.CUSTOM -> {
            val custom = Color(settings.surfaceColor)
            val strength = settings.surfaceTintStrength.coerceIn(0.4f, 1.5f)
            val base = if (pureBlack) Color.Black else if (dark) lerp(Color(0xFF080A10), custom, 0.08f * strength) else lerp(Color(0xFFF6F7FB), custom, 0.07f * strength)
            listOf(base, tuneFieldColor(custom, dark), shiftHueColor(custom, 34f, dark), shiftHueColor(custom, -36f, dark))
        }
        else -> {
            val base = if (pureBlack) Color.Black else if (dark) lerp(Color(0xFF07090F), albumColors.c0, 0.055f) else lerp(Color(0xFFF5F8FC), albumColors.c0, 0.045f)
            listOf(
                base,
                tuneFieldColor(albumColors.c0, dark),
                tuneFieldColor(albumColors.c1, dark),
                tuneFieldColor(albumColors.c2, dark),
            )
        }
    }

    val animBase by animateColorAsState(targetPalette[0], tween(900, easing = FastOutSlowInEasing), label = "liqAmbBase")
    val animC0 by animateColorAsState(targetPalette[1], tween(900, easing = FastOutSlowInEasing), label = "liqAmbC0")
    val animC1 by animateColorAsState(targetPalette[2], tween(900, easing = FastOutSlowInEasing), label = "liqAmbC1")
    val animC2 by animateColorAsState(targetPalette[3], tween(900, easing = FastOutSlowInEasing), label = "liqAmbC2")

    val mode = if (plain) 4 else 0
    LiquidOpticsSurface(
        mode = mode,
        base = animBase,
        c0 = animC0,
        c1 = animC1,
        c2 = animC2,
        dark = dark,
        pureBlack = pureBlack,
        motion = motion,
        dim = settings.backdropDim,
        modifier = modifier,
    )
}

/**
 * 배경 선택기에서 선택 가능한 6종 리퀴드 글래스 전용 광학 배경 렌더러.
 */
@Composable
fun LiquidGlassBackdrop(
    style: Backdrop,
    palette: List<Color>,
    dark: Boolean,
    pureBlack: Boolean,
    motion: Boolean,
    dim: Float,
    modifier: Modifier = Modifier,
) {
    if (style == Backdrop.ALBUM_PRISM) {
        val c = LocalContainer.current
        val current by c.player.currentSong.collectAsState()
        val recent by c.library.recent.collectAsState()
        val url = current?.thumbnail ?: recent.firstOrNull()?.thumbnail
        val album = rememberAlbumThreeColors(url, MaterialTheme.colorScheme.primary)
        val targetBase = if (pureBlack) Color.Black else if (dark) lerp(Color(0xFF070910), album.c0, 0.06f) else lerp(Color(0xFFF4F8FC), album.c0, 0.05f)
        val animBase by animateColorAsState(targetBase, tween(900, easing = FastOutSlowInEasing), label = "albPrismBase")
        val animC0 by animateColorAsState(tuneFieldColor(album.c0, dark), tween(900, easing = FastOutSlowInEasing), label = "albPrism0")
        val animC1 by animateColorAsState(tuneFieldColor(album.c1, dark), tween(900, easing = FastOutSlowInEasing), label = "albPrism1")
        val animC2 by animateColorAsState(tuneFieldColor(album.c2, dark), tween(900, easing = FastOutSlowInEasing), label = "albPrism2")
        LiquidOpticsSurface(
            mode = 5,
            base = animBase,
            c0 = animC0,
            c1 = animC1,
            c2 = animC2,
            dark = dark,
            pureBlack = pureBlack,
            motion = motion,
            dim = dim,
            modifier = modifier,
        )
        return
    }

    val mode = when (style) {
        Backdrop.CRYSTAL_PRISM -> 1
        Backdrop.GLASS_CAUSTICS -> 2
        Backdrop.OPTICAL_AURORA -> 3
        Backdrop.PEARL_NOIR -> 4
        else -> 0
    }
    val fallback = neutralSilkPalette(dark, pureBlack)
    val base = if (pureBlack) Color.Black else palette.getOrElse(0) { fallback[0] }
    val c0 = palette.getOrElse(1) { fallback[1] }
    val c1 = palette.getOrElse(2) { fallback[2] }
    val c2 = palette.getOrElse(3) { fallback[3] }

    LiquidOpticsSurface(
        mode = mode,
        base = base,
        c0 = c0,
        c1 = c1,
        c2 = c2,
        dark = dark,
        pureBlack = pureBlack,
        motion = motion,
        dim = dim,
        modifier = modifier,
    )
}

@Composable
private fun LiquidOpticsSurface(
    mode: Int,
    base: Color,
    c0: Color,
    c1: Color,
    c2: Color,
    dark: Boolean,
    pureBlack: Boolean,
    motion: Boolean,
    dim: Float,
    modifier: Modifier,
) {
    val sharedClock = LocalBackdropClock.current
    val clock = sharedClock ?: if (motion) drift(true, 26_000, 0.18f) else remember { mutableFloatStateOf(0.18f) }
    val crystal = if (CustomLiquidGlass.isCrystalTone()) 1f else 0f
    // dim(0f..0.8f, default 0.35f)에 따라 필드 강도를 깨끗하게 조절 (탁한 회색 워시 없음)
    val dimFactor = (1.16f - dim.coerceIn(0f, 0.8f) * 0.68f).coerceIn(0.48f, 1.18f)
    val blackFactor = if (pureBlack) 0.50f else 1f
    val strength = dimFactor * blackFactor

    val shader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) LiquidBackdropShader() else null
    }

    Canvas(modifier.fillMaxSize().background(base)) {
        val phase = clock.value
        val br = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
            shader.brushOrNull(
                width = size.width,
                height = size.height,
                phase = phase,
                mode = mode,
                dark = dark,
                strength = strength,
                crystal = crystal,
                base = base,
                c0 = c0,
                c1 = c1,
                c2 = c2,
            )
        } else null

        if (br != null) {
            drawRect(brush = br)
        } else {
            drawLiquidBackdropCanvas(
                base = base,
                c0 = c0,
                c1 = c1,
                c2 = c2,
                phase = phase,
                dark = dark,
                strength = strength,
                crystal = crystal,
            )
        }
    }
}

private fun DrawScope.drawLiquidBackdropCanvas(
    base: Color,
    c0: Color,
    c1: Color,
    c2: Color,
    phase: Float,
    dark: Boolean,
    strength: Float,
    crystal: Float,
) {
    drawRect(base)
    val w = size.width
    val h = size.height
    val a = phase * (2f * PI.toFloat())
    val maxD = max(w, h)
    val minD = min(w, h)
    val baseA = ((if (dark) 0.28f else 0.24f) + 0.08f * crystal) * strength

    fun orb(col: Color, cx: Float, cy: Float, r: Float, alpha: Float) {
        drawCircle(
            brush = Brush.radialGradient(
                0f to col.copy(alpha = alpha.coerceIn(0f, 0.55f)),
                0.55f to col.copy(alpha = (alpha * 0.35f).coerceIn(0f, 0.30f)),
                1f to Color.Transparent,
                center = Offset(cx, cy),
                radius = r,
            ),
            radius = r,
            center = Offset(cx, cy),
            blendMode = if (dark) BlendMode.Screen else BlendMode.SrcOver,
        )
    }

    orb(c0, w * (0.20f + 0.18f * sin(a)), h * (0.16f + 0.08f * cos(a)), maxD * 0.62f, baseA)
    orb(c1, w * (0.82f + 0.14f * cos(a * 2f)), h * (0.44f + 0.10f * sin(a)), maxD * 0.58f, baseA * 0.88f)
    orb(c2, w * (0.36f + 0.16f * cos(a)), h * (0.84f + 0.06f * sin(a * 2f)), maxD * 0.55f, baseA * 0.72f)

    if (crystal > 0.05f) {
        drawRect(
            brush = Brush.linearGradient(
                0f to Color.Transparent,
                0.42f to c0.copy(alpha = (0.10f * strength * crystal).coerceIn(0f, 0.20f)),
                0.55f to Color.White.copy(alpha = ((if (dark) 0.05f else 0.14f) * strength * crystal).coerceIn(0f, 0.22f)),
                1f to Color.Transparent,
                start = Offset(0f, 0f),
                end = Offset(minD, minD),
            ),
            blendMode = if (dark) BlendMode.Screen else BlendMode.SrcOver,
        )
    }

    // 하단 가독성 정착 비네트
    drawRect(
        brush = Brush.verticalGradient(
            0f to Color.Transparent,
            0.55f to Color.Transparent,
            1f to base.copy(alpha = if (dark) 0.42f else 0.36f),
        ),
    )
}
