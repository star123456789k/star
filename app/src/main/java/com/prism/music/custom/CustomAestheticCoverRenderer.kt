package com.prism.music.custom

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.prism.music.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Apple Music 스타일 에스테틱 플레이리스트 커버 그래픽 종류 (12종).
 */
enum class AestheticCoverStyle(val label: String, val desc: String) {
    AURA_MESH("오라 메쉬", "부드러운 다중 빛 그라데이션"),
    LIQUID_RIBBON("리퀴드 실크", "흐르는 3D 광택 리본"),
    GLASS_SPHERES("3D 스피어", "입체 유리·메탈릭 구체"),
    AURORA_WAVES("사운드 웨이브", "겹쳐진 어쿠스틱 웨이브"),
    VINYL_PRISM("바이닐 프리즘", "동심원 빛 반사 디스크"),
    GLASS_PRISM("리퀴드 글래스", "겹겹이 굴절된 유리 패널"),
    SILK_BLOOM("실크 블룸", "유기적 빛의 꽃잎"),
    BAUHAUS_ARCH("바우하우스", "모던 기하학 아치·반원"),
    COSMIC_ORBIT("코스믹 오빗", "행성 궤도와 별빛"),
    CHROMA_PILLS("크로마 필", "애플뮤직 에센셜 블록"),
    SONIC_BARS("소닉 펄스", "빛나는 이퀄라이저 바"),
    EDITORIAL_MINIMAL("에디토리얼", "미니멀 프리미엄 타이포"),
}

/**
 * 큐레이션된 4색 스튜디오 컬러 팔레트.
 */
data class AestheticPalette(
    val id: String,
    val name: String,
    val bgDeep: Int,
    val primary: Int,
    val secondary: Int,
    val accent: Int,
    val lightMode: Boolean = false,
)

/**
 * 표지 제목 배치 옵션.
 */
enum class CoverTitlePlacement(val label: String) {
    TOP_LEFT("좌측 상단"),
    BOTTOM_LEFT("좌측 하단"),
    CENTER("중앙"),
    NONE("텍스트 없음"),
}

/**
 * 에스테틱 커버 생성 설정 상태.
 */
data class AestheticCoverConfig(
    val style: AestheticCoverStyle = AestheticCoverStyle.AURA_MESH,
    val palette: AestheticPalette = AESTHETIC_PALETTES.first(),
    val customBgDeep: Int? = null,
    val customPrimary: Int? = null,
    val customSecondary: Int? = null,
    val customAccent: Int? = null,
    val title: String = "",
    val subtitle: String = "",
    val placement: CoverTitlePlacement = CoverTitlePlacement.TOP_LEFT,
    val grain: Boolean = true,
    val variantSeed: Int = 0,
) {
    val bgColor: Color get() = Color(customBgDeep ?: palette.bgDeep)
    val primaryColor: Color get() = Color(customPrimary ?: palette.primary)
    val secondaryColor: Color get() = Color(customSecondary ?: palette.secondary)
    val accentColor: Color get() = Color(customAccent ?: palette.accent)

    val isLightSurface: Boolean
        get() = if (customBgDeep != null) bgColor.luminance() > 0.56f else palette.lightMode

    val inkColor: Color
        get() = if (isLightSurface) Color(0xFF181420) else Color.White
}

/**
 * Apple Music 스타일 14종 큐레이션 컬러 팔레트 (다크 무드 + 파스텔 라이트 포함).
 */
val AESTHETIC_PALETTES: List<AestheticPalette> = listOf(
    AestheticPalette("apple_rose", "애플 로즈", 0xFF220512.toInt(), 0xFFFF2D55.toInt(), 0xFFFF6B8B.toInt(), 0xFFFFD6E0.toInt()),
    AestheticPalette("cobalt_ocean", "코발트 오션", 0xFF04142E.toInt(), 0xFF0A84FF.toInt(), 0xFF32ADE6.toInt(), 0xFFB8ECFF.toInt()),
    AestheticPalette("sunset_coral", "선셋 코랄", 0xFF280B14.toInt(), 0xFFFF5E3A.toInt(), 0xFFFF9500.toInt(), 0xFFFFE59E.toInt()),
    AestheticPalette("violet_dream", "바이올렛 드림", 0xFF12072B.toInt(), 0xFF7C4DFF.toInt(), 0xFFBF5AF2.toInt(), 0xFFEDD4FF.toInt()),
    AestheticPalette("emerald_mint", "에메랄드 민트", 0xFF04201A.toInt(), 0xFF10B981.toInt(), 0xFF34D399.toInt(), 0xFFB8F7DD.toInt()),
    AestheticPalette("golden_hour", "골든 아워", 0xFF1F1206.toInt(), 0xFFD97706.toInt(), 0xFFF59E0B.toInt(), 0xFFFEF0B3.toInt()),
    AestheticPalette("sakura_blush", "사쿠라 블러쉬", 0xFFFFF1F6.toInt(), 0xFFFF7AA2.toInt(), 0xFFFFB3C6.toInt(), 0xFFC77DFF.toInt(), lightMode = true),
    AestheticPalette("sky_breeze", "스카이 브리즈", 0xFFEEF6FF.toInt(), 0xFF4F8FF7.toInt(), 0xFF93C5FD.toInt(), 0xFF67E8F9.toInt(), lightMode = true),
    AestheticPalette("cyber_neon", "사이버 네온", 0xFF09061A.toInt(), 0xFFFF2E93.toInt(), 0xFF00E5FF.toInt(), 0xFFA855F7.toInt()),
    AestheticPalette("monochrome", "모노크롬", 0xFF0D0E12.toInt(), 0xFF3F434E.toInt(), 0xFF9399A8.toInt(), 0xFFF2F4F8.toInt()),
    AestheticPalette("crimson_velvet", "크림슨 벨벳", 0xFF1A0308.toInt(), 0xFFC81E45.toInt(), 0xFF881337.toInt(), 0xFFFDA4AF.toInt()),
    AestheticPalette("citrus_pop", "시트러스 팝", 0xFF062120.toInt(), 0xFF06B6D4.toInt(), 0xFF84CC16.toInt(), 0xFFFEF08A.toInt()),
    AestheticPalette("warm_mocha", "모카 라떼", 0xFF1E1410.toInt(), 0xFFB4654A.toInt(), 0xFFD4A373.toInt(), 0xFFFAEDCD.toInt()),
    AestheticPalette("aurora_prism", "오로라 프리즘", 0xFF071124.toInt(), 0xFF00D2B8.toInt(), 0xFF7C5CFF.toInt(), 0xFFFF5CA8.toInt()),
)

@OptIn(ExperimentalTextApi::class)
private val aestheticHeadlineFont = FontFamily(
    Font(
        R.font.outfit,
        FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700)),
    ),
    Font(
        R.font.outfit,
        FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600)),
    ),
    Font(
        R.font.outfit,
        FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500)),
    ),
)

// 미리 계산된 정규화 그레인 좌표(60fps 프리뷰 및 1200px 저장 공용, 할당 0)
private object GrainTable {
    private const val COUNT = 720
    val lightPoints: List<Pair<Float, Float>>
    val darkPoints: List<Pair<Float, Float>>

    init {
        val rng = Random(4207)
        val l = ArrayList<Pair<Float, Float>>(COUNT / 2)
        val d = ArrayList<Pair<Float, Float>>(COUNT / 2)
        repeat(COUNT) { i ->
            val p = rng.nextFloat() to rng.nextFloat()
            if (i % 2 == 0) l += p else d += p
        }
        lightPoints = l
        darkPoints = d
    }
}

/**
 * 실시간 프리뷰 Canvas와 1200×1200 저장용 Bitmap이 동일한 코드로 그려집니다.
 */
fun DrawScope.drawAestheticCover(
    config: AestheticCoverConfig,
    textMeasurer: TextMeasurer? = null,
    drawTypography: Boolean = true,
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return

    val bg = config.bgColor
    val c1 = config.primaryColor
    val c2 = config.secondaryColor
    val c3 = config.accentColor
    val seed = config.variantSeed

    // 1. 공통 베이스 톤 그라데이션
    val angleShift = (seed % 4) * 0.12f
    drawRect(
        brush = Brush.linearGradient(
            0f to bg,
            0.55f to blend(bg, c1, if (config.isLightSurface) 0.18f else 0.34f),
            1f to blend(bg, c2, if (config.isLightSurface) 0.25f else 0.24f),
            start = Offset(w * angleShift, 0f),
            end = Offset(w * (1f - angleShift), h),
        ),
    )

    // 2. 선택된 에스테틱 그래픽 스타일 드로잉
    when (config.style) {
        AestheticCoverStyle.AURA_MESH -> drawAuraMesh(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.LIQUID_RIBBON -> drawLiquidRibbon(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.GLASS_SPHERES -> drawGlassSpheres(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.AURORA_WAVES -> drawAuroraWaves(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.VINYL_PRISM -> drawVinylPrism(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.GLASS_PRISM -> drawGlassPrism(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.SILK_BLOOM -> drawSilkBloom(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.BAUHAUS_ARCH -> drawBauhausArch(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.COSMIC_ORBIT -> drawCosmicOrbit(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.CHROMA_PILLS -> drawChromaPills(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.SONIC_BARS -> drawSonicBars(bg, c1, c2, c3, config.isLightSurface, seed)
        AestheticCoverStyle.EDITORIAL_MINIMAL -> drawEditorialMinimal(bg, c1, c2, c3, config.isLightSurface, seed)
    }

    // 3. 미세한 필름 그레인 질감 (밴딩 방지 및 Apple Music 스튜디오 무광 감성)
    if (config.grain && w >= 120f) {
        val sx = ((seed * 37) % 100) / 100f
        val sy = ((seed * 53) % 100) / 100f
        val ptSize = (w / 420f).coerceIn(1f, 3.2f)
        val lightPts = GrainTable.lightPoints.map { (nx, ny) ->
            Offset(((nx + sx) % 1f) * w, ((ny + sy) % 1f) * h)
        }
        val darkPts = GrainTable.darkPoints.map { (nx, ny) ->
            Offset(((nx + sy) % 1f) * w, ((ny + sx) % 1f) * h)
        }
        drawPoints(lightPts, PointMode.Points, Color.White.copy(alpha = if (config.isLightSurface) 0.14f else 0.08f), strokeWidth = ptSize)
        drawPoints(darkPts, PointMode.Points, Color.Black.copy(alpha = if (config.isLightSurface) 0.06f else 0.09f), strokeWidth = ptSize)
    }

    // 4. 에디토리얼 타이포그래피 (제목 + 선택 서브 라벨)
    if (drawTypography && textMeasurer != null && config.placement != CoverTitlePlacement.NONE) {
        drawCoverTypography(config, textMeasurer)
    }
}

/**
 * 1200×1200 고해상도 Bitmap으로 렌더링합니다 (PlaylistCovers.useBitmap 저장용).
 */
fun renderAestheticCoverBitmap(
    context: Context,
    config: AestheticCoverConfig,
    px: Int = 1200,
): Bitmap {
    val image = ImageBitmap(px, px)
    val measurer = TextMeasurer(createFontFamilyResolver(context), Density(1f), LayoutDirection.Ltr)
    CanvasDrawScope().draw(
        density = Density(1f),
        layoutDirection = LayoutDirection.Ltr,
        canvas = androidx.compose.ui.graphics.Canvas(image),
        size = Size(px.toFloat(), px.toFloat()),
    ) {
        drawAestheticCover(config, measurer, drawTypography = true)
    }
    return image.asAndroidBitmap()
}

// =========================================================================
// 12종 에스테틱 그래픽 렌더러
// =========================================================================

/** 1. 오라 메쉬: Apple Music 시그니처 다중 빛 그라데이션 오브 */
private fun DrawScope.drawAuraMesh(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height
    val rng = Random(101 + seed * 19)
    fun j(base: Float, span: Float = 0.14f) = (base + (rng.nextFloat() - 0.5f) * span).coerceIn(0.05f, 0.95f)

    val orbs = listOf(
        Triple(Offset(w * j(0.78f), h * j(0.24f)), w * 0.78f, c1.copy(alpha = if (light) 0.65f else 0.88f)),
        Triple(Offset(w * j(0.20f), h * j(0.76f)), w * 0.82f, c2.copy(alpha = if (light) 0.62f else 0.82f)),
        Triple(Offset(w * j(0.72f), h * j(0.78f)), w * 0.64f, c3.copy(alpha = if (light) 0.55f else 0.66f)),
        Triple(Offset(w * j(0.32f), h * j(0.30f)), w * 0.56f, blend(c1, c3, 0.5f).copy(alpha = if (light) 0.42f else 0.50f)),
        Triple(Offset(w * j(0.54f), h * j(0.52f)), w * 0.44f, Color.White.copy(alpha = if (light) 0.45f else 0.18f)),
    )
    for ((center, radius, color) in orbs) {
        drawCircle(
            brush = Brush.radialGradient(
                0f to color,
                0.45f to color.copy(alpha = color.alpha * 0.52f),
                1f to Color.Transparent,
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )
    }
    // 깊은 가장자리 비네팅으로 중앙 발광감 강조
    drawRect(
        Brush.radialGradient(
            0.55f to Color.Transparent,
            1f to bg.copy(alpha = if (light) 0.15f else 0.42f),
            center = Offset(w * 0.5f, h * 0.5f),
            radius = w * 0.88f,
        ),
    )
}

/** 2. 리퀴드 실크: 대각선으로 우아하게 접히며 흐르는 3D 광택 리본 */
private fun DrawScope.drawLiquidRibbon(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height
    val phase = (seed % 5) * 0.08f

    // 배경 대기 글로우
    drawCircle(
        Brush.radialGradient(listOf(c1.copy(alpha = 0.55f), Color.Transparent), Offset(w * 0.75f, h * 0.3f), w * 0.72f),
        radius = w * 0.72f,
        center = Offset(w * 0.75f, h * 0.3f),
    )
    drawCircle(
        Brush.radialGradient(listOf(c2.copy(alpha = 0.45f), Color.Transparent), Offset(w * 0.25f, h * 0.75f), w * 0.68f),
        radius = w * 0.68f,
        center = Offset(w * 0.25f, h * 0.75f),
    )

    val layers = listOf(
        Triple(0.16f + phase, 0.22f, c1),
        Triple(0.38f - phase * 0.5f, 0.26f, c2),
        Triple(0.60f + phase * 0.4f, 0.20f, c3),
    )
    layers.forEachIndexed { idx, (yFrac, band, col) ->
        val y0 = h * (yFrac + 0.18f)
        val y1 = h * (yFrac - 0.16f)
        val thickness = h * band
        val p = Path().apply {
            moveTo(-w * 0.15f, y0)
            cubicTo(
                w * (0.28f + idx * 0.06f), y0 - h * (0.32f - idx * 0.04f),
                w * (0.64f - idx * 0.05f), y1 + h * (0.34f - idx * 0.03f),
                w * 1.15f, y1,
            )
            lineTo(w * 1.15f, y1 + thickness)
            cubicTo(
                w * (0.64f - idx * 0.05f), y1 + thickness + h * (0.26f - idx * 0.02f),
                w * (0.28f + idx * 0.06f), y0 + thickness - h * (0.26f - idx * 0.03f),
                -w * 0.15f, y0 + thickness,
            )
            close()
        }
        drawPath(
            path = p,
            brush = Brush.linearGradient(
                0f to col.copy(alpha = if (light) 0.55f else 0.78f),
                0.5f to blend(col, c3, 0.45f).copy(alpha = if (light) 0.70f else 0.90f),
                1f to blend(col, Color.White, 0.35f).copy(alpha = if (light) 0.45f else 0.62f),
                start = Offset(0f, y1),
                end = Offset(w, y0 + thickness),
            ),
        )
        // 실크 상단 하이라이트 실선
        val edge = Path().apply {
            moveTo(-w * 0.15f, y0)
            cubicTo(
                w * (0.28f + idx * 0.06f), y0 - h * (0.32f - idx * 0.04f),
                w * (0.64f - idx * 0.05f), y1 + h * (0.34f - idx * 0.03f),
                w * 1.15f, y1,
            )
        }
        drawPath(
            edge,
            brush = Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = if (light) 0.72f else 0.48f), Color.Transparent)),
            style = Stroke(width = w * 0.008f, cap = StrokeCap.Round),
        )
    }
    // subtle corner grounding
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, bg.copy(alpha = if (light) 0.10f else 0.28f)), startY = h * 0.72f, endY = h))
}

/** 3. 3D 스피어: Apple Music iOS 17 시그니처 입체 광택 유리 구체 */
private fun DrawScope.drawGlassSpheres(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height
    val rng = Random(307 + seed * 29)
    fun j(base: Float, span: Float = 0.10f) = (base + (rng.nextFloat() - 0.5f) * span).coerceIn(0.08f, 0.92f)

    // 스튜디오 백라이트 글로우
    drawCircle(
        Brush.radialGradient(listOf(c1.copy(alpha = 0.58f), Color.Transparent), Offset(w * 0.62f, h * 0.52f), w * 0.65f),
        radius = w * 0.65f,
        center = Offset(w * 0.62f, h * 0.52f),
    )

    fun draw3DSphere(center: Offset, radius: Float, base: Color, hi: Color, shadowTint: Color) {
        // 부드러운 바닥/뒤 그림자
        drawCircle(
            Brush.radialGradient(
                listOf(shadowTint.copy(alpha = if (light) 0.22f else 0.46f), Color.Transparent),
                center = Offset(center.x + radius * 0.14f, center.y + radius * 0.18f),
                radius = radius * 1.24f,
            ),
            radius = radius * 1.24f,
            center = Offset(center.x + radius * 0.14f, center.y + radius * 0.18f),
        )
        // 구체 본체 (비대칭 3D 구면 쉐이딩)
        drawCircle(
            brush = Brush.radialGradient(
                0f to blend(hi, Color.White, 0.55f),
                0.26f to hi,
                0.68f to base,
                1f to blend(base, bg, 0.65f),
                center = Offset(center.x - radius * 0.32f, center.y - radius * 0.34f),
                radius = radius * 1.38f,
            ),
            radius = radius,
            center = center,
        )
        // 하단 반사광 (Caustic bounce light)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(c3.copy(alpha = 0.42f), Color.Transparent),
                center = Offset(center.x + radius * 0.26f, center.y + radius * 0.32f),
                radius = radius * 0.72f,
            ),
            radius = radius,
            center = center,
        )
        // 좌상단 광택 스페큘러 하이라이트
        drawOval(
            brush = Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.78f), Color.Transparent),
                center = Offset(center.x - radius * 0.34f, center.y - radius * 0.38f),
                radius = radius * 0.42f,
            ),
            topLeft = Offset(center.x - radius * 0.62f, center.y - radius * 0.64f),
            size = Size(radius * 0.64f, radius * 0.44f),
        )
        // 프레넬 유리 림 테두리
        drawCircle(
            brush = Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.52f), Color.Transparent, c3.copy(alpha = 0.36f)),
                start = Offset(center.x - radius, center.y - radius),
                end = Offset(center.x + radius, center.y + radius),
            ),
            radius = radius - w * 0.003f,
            center = center,
            style = Stroke(width = w * 0.006f),
        )
    }

    // 배경 중형 구체
    draw3DSphere(Offset(w * j(0.24f), h * j(0.68f)), w * 0.25f, c2, c3, bg)
    // 메인 히어로 구체
    draw3DSphere(Offset(w * j(0.66f), h * j(0.54f)), w * 0.34f, c1, c2, bg)
    // 전경 소형 유리 구체
    draw3DSphere(Offset(w * j(0.36f), h * j(0.32f)), w * 0.13f, c3, Color.White, c1)
    // 보조 미니 액센트 구체
    draw3DSphere(Offset(w * j(0.82f), h * j(0.82f)), w * 0.095f, blend(c1, c3, 0.5f), Color.White, bg)
}

/** 4. 사운드 웨이브: 층층이 겹쳐진 반투명 어쿠스틱 웨이브 */
private fun DrawScope.drawAuroraWaves(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height
    val phaseBase = seed * 0.75f

    // 상단 광원
    drawCircle(
        Brush.radialGradient(listOf(c3.copy(alpha = if (light) 0.42f else 0.34f), Color.Transparent), Offset(w * 0.72f, h * 0.22f), w * 0.62f),
        radius = w * 0.62f,
        center = Offset(w * 0.72f, h * 0.22f),
    )

    val waveColors = listOf(c3, c2, c1, blend(c1, bg, 0.35f), blend(c2, bg, 0.45f))
    val steps = 48
    waveColors.forEachIndexed { idx, col ->
        val yBase = h * (0.34f + idx * 0.125f)
        val amp = h * (0.068f - idx * 0.006f)
        val freq = (1.45f + idx * 0.28f) * PI.toFloat()
        val ph = phaseBase + idx * 1.15f

        val fillPath = Path()
        val rimPath = Path()
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val x = t * w
            val y = yBase + sin(t * freq + ph) * amp + cos(t * freq * 0.6f - ph * 0.7f) * (amp * 0.45f)
            if (i == 0) {
                fillPath.moveTo(x, y)
                rimPath.moveTo(x, y)
            } else {
                fillPath.lineTo(x, y)
                rimPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.lineTo(0f, h)
        fillPath.close()

        val alpha = if (light) 0.46f + idx * 0.06f else 0.56f + idx * 0.07f
        drawPath(
            fillPath,
            brush = Brush.verticalGradient(
                listOf(col.copy(alpha = alpha.coerceAtMost(0.88f)), blend(col, bg, 0.6f).copy(alpha = 0.92f)),
                startY = yBase - amp,
                endY = h,
            ),
        )
        drawPath(
            rimPath,
            brush = Brush.horizontalGradient(
                listOf(Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = if (light) 0.75f else 0.45f), Color.White.copy(alpha = 0.08f)),
            ),
            style = Stroke(width = w * 0.0055f),
        )
    }
}

/** 5. 바이닐 프리즘: 동심원 음반 홈 + 홀로그램 빛 반사 디스크 */
private fun DrawScope.drawVinylPrism(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height
    val cx = w * (if (seed % 2 == 0) 0.56f else 0.50f)
    val cy = h * (if (seed % 3 == 0) 0.56f else 0.52f)
    val center = Offset(cx, cy)
    val maxR = w * 0.44f

    // 디스크 뒤 후광
    drawCircle(
        Brush.radialGradient(listOf(c1.copy(alpha = 0.62f), c2.copy(alpha = 0.24f), Color.Transparent), center, maxR * 1.45f),
        radius = maxR * 1.45f,
        center = center,
    )

    // 디스크 본체 (홀로그램 스윕 그라데이션)
    rotate(degrees = (seed * 35f) % 360f, pivot = center) {
        drawCircle(
            brush = Brush.sweepGradient(
                0.00f to blend(bg, c1, 0.65f),
                0.18f to c2,
                0.32f to blend(c3, Color.White, 0.35f),
                0.50f to blend(bg, c1, 0.45f),
                0.68f to c1,
                0.82f to c3,
                1.00f to blend(bg, c1, 0.65f),
                center = center,
            ),
            radius = maxR,
            center = center,
        )
    }

    // 음반 미세 동심원 트랙 그루브
    for (i in 1..14) {
        val r = maxR * (0.34f + i * 0.046f)
        drawCircle(
            color = if (i % 3 == 0) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = if (light) 0.08f else 0.18f),
            radius = r,
            center = center,
            style = Stroke(width = w * 0.0022f),
        )
    }

    // 센터 라벨
    drawCircle(
        brush = Brush.linearGradient(listOf(c1, c2, c3), Offset(cx - maxR * 0.3f, cy - maxR * 0.3f), Offset(cx + maxR * 0.3f, cy + maxR * 0.3f)),
        radius = maxR * 0.30f,
        center = center,
    )
    drawCircle(Color.White.copy(alpha = 0.42f), radius = maxR * 0.30f, center = center, style = Stroke(width = w * 0.005f))
    // 스핀들 홀
    drawCircle(bg, radius = maxR * 0.065f, center = center)
    drawCircle(Color.White.copy(alpha = 0.35f), radius = maxR * 0.065f, center = center, style = Stroke(width = w * 0.004f))
}

/** 6. 리퀴드 글래스: 겹겹이 굴절된 유리 패널 (iOS 26 감성) */
private fun DrawScope.drawGlassPrism(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height

    // 배후 선명한 컬러 빔
    drawCircle(Brush.radialGradient(listOf(c1.copy(alpha = 0.85f), Color.Transparent), Offset(w * 0.25f, h * 0.28f), w * 0.62f), w * 0.62f, Offset(w * 0.25f, h * 0.28f))
    drawCircle(Brush.radialGradient(listOf(c2.copy(alpha = 0.80f), Color.Transparent), Offset(w * 0.78f, h * 0.70f), w * 0.64f), w * 0.64f, Offset(w * 0.78f, h * 0.70f))
    drawCircle(Brush.radialGradient(listOf(c3.copy(alpha = 0.60f), Color.Transparent), Offset(w * 0.68f, h * 0.26f), w * 0.48f), w * 0.48f, Offset(w * 0.68f, h * 0.26f))

    val baseTilt = -16f + (seed % 5) * 7f
    val cards = listOf(
        Triple(Offset(w * 0.14f, h * 0.34f), Size(w * 0.56f, h * 0.54f), baseTilt),
        Triple(Offset(w * 0.36f, h * 0.24f), Size(w * 0.54f, h * 0.52f), baseTilt + 14f),
        Triple(Offset(w * 0.26f, h * 0.46f), Size(w * 0.50f, h * 0.44f), baseTilt - 9f),
    )
    cards.forEachIndexed { idx, (tl, sz, deg) ->
        val pivot = Offset(tl.x + sz.width / 2f, tl.y + sz.height / 2f)
        val radius = CornerRadius(w * 0.085f, w * 0.085f)
        rotate(deg, pivot) {
            // 유리 패널 반투명 본체
            val glassCol = when (idx) {
                0 -> c1
                1 -> c3
                else -> Color.White
            }
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = if (light) 0.52f else 0.24f),
                        glassCol.copy(alpha = if (light) 0.24f else 0.16f),
                        Color.White.copy(alpha = if (light) 0.32f else 0.08f),
                    ),
                    start = tl,
                    end = Offset(tl.x + sz.width, tl.y + sz.height),
                ),
                topLeft = tl,
                size = sz,
                cornerRadius = radius,
            )
            // 굴절 광택 테두리
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = if (light) 0.90f else 0.64f),
                        Color.White.copy(alpha = 0.08f),
                        c3.copy(alpha = 0.48f),
                    ),
                    start = tl,
                    end = Offset(tl.x + sz.width, tl.y + sz.height),
                ),
                topLeft = tl,
                size = sz,
                cornerRadius = radius,
                style = Stroke(width = w * 0.007f),
            )
        }
    }
    drawRect(Brush.verticalGradient(listOf(bg.copy(alpha = if (light) 0.05f else 0.16f), Color.Transparent), startY = 0f, endY = h * 0.3f))
}

/** 7. 실크 블룸: 유기적으로 피어나는 반투명 빛의 꽃잎 */
private fun DrawScope.drawSilkBloom(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height
    val cx = w * (0.56f - (seed % 3) * 0.06f)
    val cy = h * (0.58f - (seed % 2) * 0.07f)
    val center = Offset(cx, cy)

    drawCircle(
        Brush.radialGradient(listOf(c2.copy(alpha = 0.55f), Color.Transparent), center, w * 0.68f),
        radius = w * 0.68f,
        center = center,
    )

    val petalCount = 7 + (seed % 3)
    val baseRot = (seed * 23f) % 360f
    for (i in 0 until petalCount) {
        val deg = baseRot + i * (360f / petalCount)
        val col = when (i % 3) {
            0 -> c1
            1 -> c2
            else -> c3
        }
        val len = w * (0.42f + (i % 2) * 0.06f)
        val wid = w * 0.19f
        rotate(deg, pivot = center) {
            val petal = Path().apply {
                moveTo(cx, cy)
                cubicTo(cx - wid, cy - len * 0.35f, cx - wid * 0.72f, cy - len * 0.88f, cx, cy - len)
                cubicTo(cx + wid * 0.72f, cy - len * 0.88f, cx + wid, cy - len * 0.35f, cx, cy)
                close()
            }
            drawPath(
                petal,
                brush = Brush.linearGradient(
                    listOf(col.copy(alpha = if (light) 0.52f else 0.64f), blend(col, Color.White, 0.42f).copy(alpha = 0.24f)),
                    start = center,
                    end = Offset(cx, cy - len),
                ),
            )
            drawPath(
                petal,
                color = Color.White.copy(alpha = if (light) 0.55f else 0.26f),
                style = Stroke(width = w * 0.004f),
            )
        }
    }
    // 중앙 빛의 코어
    drawCircle(
        Brush.radialGradient(listOf(Color.White.copy(alpha = 0.85f), c3.copy(alpha = 0.55f), Color.Transparent), center, w * 0.14f),
        radius = w * 0.14f,
        center = center,
    )
    drawRect(Brush.verticalGradient(listOf(bg.copy(alpha = if (light) 0.06f else 0.18f), Color.Transparent), startY = 0f, endY = h * 0.28f))
}

/** 8. 바우하우스: Apple Music Chill/Indie 감성 모던 아치 & 반원 기하학 */
private fun DrawScope.drawBauhausArch(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height
    val flip = seed % 2 == 1

    // 대형 아치(배경)
    val archW = w * 0.62f
    val archLeft = if (flip) w * 0.06f else w * 0.32f
    val archTop = h * 0.26f
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(c1, blend(c1, bg, 0.45f)), startY = archTop, endY = h),
        topLeft = Offset(archLeft, archTop),
        size = Size(archW, h - archTop + w * 0.2f),
        cornerRadius = CornerRadius(archW / 2f, archW / 2f),
    )

    // 떠오르는 선/문 원형
    val sunCenter = Offset(if (flip) w * 0.72f else w * 0.28f, h * (0.42f + (seed % 3) * 0.04f))
    val sunR = w * 0.24f
    drawCircle(
        brush = Brush.linearGradient(listOf(c3, c2), Offset(sunCenter.x - sunR, sunCenter.y - sunR), Offset(sunCenter.x + sunR, sunCenter.y + sunR)),
        radius = sunR,
        center = sunCenter,
    )

    // 전경 교차 반투명 아치
    val frontW = w * 0.46f
    val frontLeft = if (flip) w * 0.44f else w * 0.10f
    val frontTop = h * 0.56f
    drawRoundRect(
        brush = Brush.linearGradient(
            listOf(c2.copy(alpha = 0.88f), c3.copy(alpha = 0.68f)),
            Offset(frontLeft, frontTop),
            Offset(frontLeft + frontW, h),
        ),
        topLeft = Offset(frontLeft, frontTop),
        size = Size(frontW, h - frontTop + w * 0.2f),
        cornerRadius = CornerRadius(frontW / 2f, frontW / 2f),
    )
    // 깔끔한 기하학 링 라인
    drawCircle(
        color = Color.White.copy(alpha = if (light) 0.72f else 0.36f),
        radius = sunR * 1.18f,
        center = sunCenter,
        style = Stroke(width = w * 0.006f),
    )
}

/** 9. 코스믹 오빗: 깊은 밤 행성, 기울어진 궤도 링, 반짝이는 4각 별빛 */
private fun DrawScope.drawCosmicOrbit(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height
    val cx = w * 0.55f
    val cy = h * 0.54f
    val center = Offset(cx, cy)

    // 성운 배경
    drawCircle(Brush.radialGradient(listOf(c1.copy(alpha = 0.52f), Color.Transparent), Offset(w * 0.3f, h * 0.3f), w * 0.70f), w * 0.70f, Offset(w * 0.3f, h * 0.3f))
    drawCircle(Brush.radialGradient(listOf(c2.copy(alpha = 0.46f), Color.Transparent), Offset(w * 0.78f, h * 0.75f), w * 0.66f), w * 0.66f, Offset(w * 0.78f, h * 0.75f))

    // 기울어진 타원형 궤도 링 2개
    val tilt = -24f + (seed % 4) * 11f
    rotate(tilt, center) {
        drawOval(
            brush = Brush.horizontalGradient(listOf(c3.copy(alpha = 0.15f), Color.White.copy(alpha = 0.78f), c2.copy(alpha = 0.55f), c3.copy(alpha = 0.12f))),
            topLeft = Offset(cx - w * 0.46f, cy - h * 0.14f),
            size = Size(w * 0.92f, h * 0.28f),
            style = Stroke(width = w * 0.008f),
        )
        drawOval(
            color = c3.copy(alpha = 0.32f),
            topLeft = Offset(cx - w * 0.38f, cy - h * 0.105f),
            size = Size(w * 0.76f, h * 0.21f),
            style = Stroke(width = w * 0.004f),
        )
    }

    // 빛나는 행성
    val r = w * 0.22f
    drawCircle(
        brush = Brush.radialGradient(
            0f to Color.White,
            0.24f to c3,
            0.65f to c1,
            1f to blend(c1, bg, 0.75f),
            center = Offset(cx - r * 0.35f, cy - r * 0.35f),
            radius = r * 1.4f,
        ),
        radius = r,
        center = center,
    )

    // 4각 반짝임 별 (Sparkles)
    val rng = Random(909 + seed * 41)
    val starColor = if (light) blend(c1, Color.White, 0.3f) else Color.White
    repeat(6) { idx ->
        val sx = w * (0.14f + rng.nextFloat() * 0.74f)
        val sy = h * (0.14f + rng.nextFloat() * 0.74f)
        val sr = w * (if (idx < 2) 0.036f else 0.020f)
        val star = Path().apply {
            moveTo(sx, sy - sr)
            quadraticTo(sx, sy, sx + sr, sy)
            quadraticTo(sx, sy, sx, sy + sr)
            quadraticTo(sx, sy, sx - sr, sy)
            quadraticTo(sx, sy, sx, sy - sr)
            close()
        }
        drawPath(star, starColor.copy(alpha = if (idx < 2) 0.92f else 0.62f))
    }
    // 작은 별 점들
    repeat(18) {
        val sx = w * rng.nextFloat()
        val sy = h * rng.nextFloat()
        drawCircle(starColor.copy(alpha = 0.25f + rng.nextFloat() * 0.45f), radius = w * (0.003f + rng.nextFloat() * 0.004f), center = Offset(sx, sy))
    }
}

/** 10. 크로마 필: Apple Music Essentials / Replay 스타일 대각선 컬러 알약 블록 */
private fun DrawScope.drawChromaPills(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height
    val angle = -28f + (seed % 4) * 14f
    val colors = listOf(c1, c2, c3, blend(c1, c3, 0.5f))

    rotate(angle, Offset(w * 0.5f, h * 0.5f)) {
        val rows = 5
        val pillH = h * 0.145f
        val gap = h * 0.042f
        val startY = -h * 0.05f
        for (r in 0 until rows) {
            val y = startY + r * (pillH + gap)
            val offsetX = ((r * 0.17f + (seed % 3) * 0.09f) % 0.34f - 0.17f) * w
            val colA = colors[(r + seed) % colors.size]
            val colB = colors[(r + seed + 1) % colors.size]
            val pillW = w * 0.88f
            val left = w * 0.06f + offsetX
            val corner = CornerRadius(pillH / 2f, pillH / 2f)
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    listOf(colA.copy(alpha = if (light) 0.72f else 0.86f), colB.copy(alpha = if (light) 0.62f else 0.78f)),
                    startX = left,
                    endX = left + pillW,
                ),
                topLeft = Offset(left, y),
                size = Size(pillW, pillH),
                cornerRadius = corner,
            )
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.42f), Color.Transparent), startY = y, endY = y + pillH),
                topLeft = Offset(left, y),
                size = Size(pillW, pillH),
                cornerRadius = corner,
                style = Stroke(width = w * 0.005f),
            )
        }
    }
    drawRect(Brush.radialGradient(listOf(Color.Transparent, bg.copy(alpha = if (light) 0.12f else 0.32f)), Offset(w * 0.5f, h * 0.5f), w * 0.85f))
}

/** 11. 소닉 펄스: 빛나는 라운드 이퀄라이저 바 */
private fun DrawScope.drawSonicBars(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height
    val count = 9
    val rng = Random(701 + seed * 31)

    // 중앙 백라이트
    drawCircle(
        Brush.radialGradient(listOf(c1.copy(alpha = 0.58f), c2.copy(alpha = 0.25f), Color.Transparent), Offset(w * 0.5f, h * 0.56f), w * 0.65f),
        radius = w * 0.65f,
        center = Offset(w * 0.5f, h * 0.56f),
    )

    val margin = w * 0.11f
    val totalW = w - margin * 2f
    val slot = totalW / count
    val barW = slot * 0.58f
    val midY = h * 0.58f

    for (i in 0 until count) {
        val bell = 1f - kotlin.math.abs((i - (count - 1) / 2f) / ((count - 1) / 2f)) * 0.55f
        val barH = h * (0.14f + bell * (0.28f + rng.nextFloat() * 0.24f))
        val left = margin + i * slot + (slot - barW) / 2f
        val top = midY - barH / 2f
        val t = i.toFloat() / (count - 1)
        val col = if (t < 0.5f) blend(c1, c2, t * 2f) else blend(c2, c3, (t - 0.5f) * 2f)
        val corner = CornerRadius(barW / 2f, barW / 2f)

        drawRoundRect(
            brush = Brush.verticalGradient(
                listOf(blend(col, Color.White, 0.35f), col, blend(col, bg, 0.35f)),
                startY = top,
                endY = top + barH,
            ),
            topLeft = Offset(left, top),
            size = Size(barW, barH),
            cornerRadius = corner,
        )
        drawRoundRect(
            color = Color.White.copy(alpha = if (light) 0.65f else 0.36f),
            topLeft = Offset(left, top),
            size = Size(barW, barH),
            cornerRadius = corner,
            style = Stroke(width = w * 0.004f),
        )
    }
}

/** 12. 에디토리얼: Apple Music 공식 큐레이션 스타일 클린 그라데이션 & 워터마크 링 */
private fun DrawScope.drawEditorialMinimal(bg: Color, c1: Color, c2: Color, c3: Color, light: Boolean, seed: Int) {
    val w = size.width
    val h = size.height

    // 부드럽고 깊이감 있는 스튜디오 스위프 그라데이션
    drawRect(
        Brush.linearGradient(
            0f to blend(c1, bg, if (light) 0.15f else 0.25f),
            0.52f to c1,
            1f to blend(c2, c3, 0.45f),
            start = Offset(0f, 0f),
            end = Offset(w, h),
        ),
    )

    // 우하단 미니멀 반투명 대형 아크 워터마크
    val cx = w * (0.86f - (seed % 3) * 0.08f)
    val cy = h * (0.86f - (seed % 2) * 0.08f)
    drawCircle(
        Brush.radialGradient(listOf(c3.copy(alpha = 0.48f), Color.Transparent), Offset(cx, cy), w * 0.58f),
        radius = w * 0.58f,
        center = Offset(cx, cy),
    )
    drawCircle(
        color = Color.White.copy(alpha = if (light) 0.55f else 0.22f),
        radius = w * 0.36f,
        center = Offset(cx, cy),
        style = Stroke(width = w * 0.022f),
    )
    drawCircle(
        color = Color.White.copy(alpha = if (light) 0.38f else 0.14f),
        radius = w * 0.22f,
        center = Offset(cx, cy),
        style = Stroke(width = w * 0.012f),
    )
}

// =========================================================================
// 에디토리얼 타이포그래피 & 가독성 스크림
// =========================================================================

private fun DrawScope.drawCoverTypography(config: AestheticCoverConfig, textMeasurer: TextMeasurer) {
    val w = size.width
    val h = size.height
    val name = config.title.trim()
    val sub = config.subtitle.trim()
    if (name.isEmpty() && sub.isEmpty()) return

    val ink = config.inkColor
    val light = config.isLightSurface
    val pad = w * 0.082f
    val maxW = (w - pad * 2f).toInt().coerceAtLeast(1)

    // 텍스트 위치별 미세한 국부 가독성 스크림
    val scrimColor = if (light) Color.White.copy(alpha = 0.32f) else Color.Black.copy(alpha = 0.34f)
    when (config.placement) {
        CoverTitlePlacement.TOP_LEFT -> drawRect(
            Brush.verticalGradient(listOf(scrimColor, Color.Transparent), startY = 0f, endY = h * 0.46f),
            size = Size(w, h * 0.46f),
        )
        CoverTitlePlacement.BOTTOM_LEFT -> drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, scrimColor), startY = h * 0.52f, endY = h),
            topLeft = Offset(0f, h * 0.52f),
            size = Size(w, h * 0.48f),
        )
        CoverTitlePlacement.CENTER -> drawRect(
            Brush.radialGradient(listOf(scrimColor.copy(alpha = 0.24f), Color.Transparent), Offset(w * 0.5f, h * 0.5f), w * 0.62f),
        )
        CoverTitlePlacement.NONE -> return
    }

    val shadow = if (light) null else Shadow(
        color = Color.Black.copy(alpha = 0.32f),
        offset = Offset(0f, w * 0.004f),
        blurRadius = w * 0.018f,
    )
    val align = if (config.placement == CoverTitlePlacement.CENTER) TextAlign.Center else TextAlign.Start

    val titleScale = when {
        name.length <= 8 -> 0.132f
        name.length <= 16 -> 0.108f
        name.length <= 28 -> 0.090f
        else -> 0.076f
    }
    val titlePx = w * titleScale
    val titleStyle = TextStyle(
        color = ink,
        fontFamily = aestheticHeadlineFont,
        fontWeight = FontWeight.Bold,
        fontSize = (titlePx / density).sp,
        lineHeight = (titlePx * 1.08f / density).sp,
        letterSpacing = (-0.02).em,
        textAlign = align,
        shadow = shadow,
    )
    val subPx = w * 0.036f
    val subStyle = TextStyle(
        color = ink.copy(alpha = 0.78f),
        fontFamily = aestheticHeadlineFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = (subPx / density).sp,
        lineHeight = (subPx * 1.2f / density).sp,
        letterSpacing = 0.12.em,
        textAlign = align,
        shadow = shadow,
    )

    val titleLayout = if (name.isNotEmpty()) {
        textMeasurer.measure(
            text = name,
            style = titleStyle,
            overflow = TextOverflow.Ellipsis,
            maxLines = 3,
            constraints = Constraints(maxWidth = maxW),
        )
    } else null

    val subLayout = if (sub.isNotEmpty()) {
        textMeasurer.measure(
            text = sub.uppercase(),
            style = subStyle,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = maxW),
        )
    } else null

    val gap = if (titleLayout != null && subLayout != null) w * 0.022f else 0f
    val totalH = (subLayout?.size?.height ?: 0) + gap + (titleLayout?.size?.height ?: 0)

    val startY = when (config.placement) {
        CoverTitlePlacement.TOP_LEFT -> pad
        CoverTitlePlacement.BOTTOM_LEFT -> h - pad - totalH
        CoverTitlePlacement.CENTER -> (h - totalH) / 2f
        CoverTitlePlacement.NONE -> 0f
    }

    var cursorY = startY
    if (subLayout != null) {
        val x = if (config.placement == CoverTitlePlacement.CENTER) (w - subLayout.size.width) / 2f else pad
        drawText(subLayout, topLeft = Offset(x, cursorY))
        cursorY += subLayout.size.height + gap
    }
    if (titleLayout != null) {
        val x = if (config.placement == CoverTitlePlacement.CENTER) (w - titleLayout.size.width) / 2f else pad
        drawText(titleLayout, topLeft = Offset(x, cursorY))
    }

    // 에디토리얼 스타일 전용 우아한 상단/하단 얇은 포인트 바
    if (config.style == AestheticCoverStyle.EDITORIAL_MINIMAL) {
        val barW = w * 0.12f
        val barH = w * 0.012f
        val barX = if (config.placement == CoverTitlePlacement.CENTER) (w - barW) / 2f else pad
        val barY = if (config.placement == CoverTitlePlacement.TOP_LEFT) h - pad - barH else pad
        drawRoundRect(
            color = ink.copy(alpha = 0.72f),
            topLeft = Offset(barX, barY),
            size = Size(barW, barH),
            cornerRadius = CornerRadius(barH / 2f, barH / 2f),
        )
    }
}

private fun blend(a: Color, b: Color, t: Float): Color {
    val k = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * k,
        green = a.green + (b.green - a.green) * k,
        blue = a.blue + (b.blue - a.blue) * k,
        alpha = a.alpha + (b.alpha - a.alpha) * k,
    )
}
