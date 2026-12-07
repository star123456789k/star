package com.prism.music.custom

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prism.music.data.prefs.PerformancePart
import com.prism.music.ui.theme.GlassSurface
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalHazeState
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.glassSamplesThePage
import dev.chrisbanes.haze.HazeState
import kotlin.math.abs
import kotlin.math.min

/**
 * 확장 리퀴드 글래스 전용 형제(Sibling) [HazeState].
 * MainActivity 루트의 [LocalHazeState](NavHost 자체를 hazeSource로 사용)와 분리하여,
 * 페이지 내부에서 자기 자신의 hazeSource를 샘플링해 투명해지는 문제를 원천 차단합니다.
 */
val LocalExtendedHazeState = compositionLocalOf<HazeState?> { null }

/**
 * 앱 전역 확장 리퀴드 글래스(Extended Liquid Glass — iOS 26 세련된 광학 톤) 유틸리티.
 *
 * - Tier 1: 형제 [LocalExtendedHazeState] 영역에서 Haze 2.0 실시간 굴절 + 곡면 메니스커스 + 스페큘러 림 적용
 * - Tier 2: 카드·표지·패널에 과하지 않은 4-stop 크리스탈 베벨과 미세 반사광 제공
 * - Tier 3: 버튼·스크러버·비주얼라이저·아일랜드에 탄성 프레스 및 광학 커스틱 하이라이트 제공
 */
object CustomLiquidGlass {

    /** 리퀴드 글래스 확장 옵션이 켜져 있고 유리 효과 자체가 활성 상태인지 */
    @Composable
    fun isEnabled(): Boolean {
        val s = LocalAppSettings.current
        return CustomSettings.rememberExtendedLiquidGlass() && (s.liquidGlass || s.frostedGlass)
    }

    /** iOS 26 리퀴드 글래스 강도 배율 (은은하게 0.72 / 균형 1.00 / 선명하게 1.32, 비활성 시 0f) */
    @Composable
    fun intensityScale(): Float {
        if (!isEnabled()) return 0f
        return CustomSettings.liquidGlassIntensityMultiplier(CustomSettings.rememberLiquidGlassTone())
    }

    /** 비주얼라이저 및 분위기 이펙트용 광학 유리 질감 강도 (성능 모드/개별 토글 반영) */
    @Composable
    fun visualizerOpticsStrength(): Float {
        val s = LocalAppSettings.current
        if (!isEnabled() || !CustomSettings.rememberGlassVisualizerOptics() || s.performancePauses(PerformancePart.GLASS)) {
            return 0f
        }
        return intensityScale()
    }

    /** 현재 기기/설정에서 형제 HazeSource 샘플링이 활성화되어야 하는지 */
    @Composable
    fun shouldSampleBackdrop(): Boolean {
        val s = LocalAppSettings.current
        return CustomSettings.rememberExtendedLiquidGlass() &&
            glassSamplesThePage(Build.VERSION.SDK_INT, s.liquidGlass, s.frostedGlass)
    }

    /** 현재 트리에서 안전하게 분리된 형제 [HazeState]로 실시간 굴절 유리([GlassSurface])를 그릴 수 있는지 */
    @Composable
    fun isHazeReady(): Boolean = shouldSampleBackdrop() && LocalExtendedHazeState.current != null

    /**
     * 플레이어/오버레이 위 버튼·캡슐용 리퀴드 글래스 컨테이너.
     * - [isHazeReady] == true: 실제 Haze 2.0 굴절 [GlassSurface] + 곡면 상단 메니스커스 + 4-stop 광택 림
     * - false: 반투명 유리 폴백 + iOS 26 메니스커스/베벨
     */
    @Composable
    fun MediaGlassBox(
        modifier: Modifier = Modifier,
        shape: Shape = CircleShape,
        active: Boolean = false,
        pressed: Boolean = false,
        elevation: Dp = 6.dp,
        fallbackBg: Color = Color.White.copy(alpha = if (active) 0.22f else 0.12f),
        fallbackBorder: Color = Color.White.copy(alpha = if (active) 0.24f else 0.16f),
        glassTint: Color = if (active) Color.White.copy(alpha = 0.16f) else Color.Unspecified,
        accentTint: Color = Color.Unspecified,
        contentAlignment: Alignment = Alignment.Center,
        content: @Composable BoxScope.() -> Unit,
    ) {
        val haze = LocalExtendedHazeState.current
        val enabled = isEnabled()
        val scale = intensityScale().let { if (it <= 0f) 1f else it }
        val effectiveActive = active || pressed
        val meniscus = topMeniscusBrush(dark = true, active = active, pressed = pressed, intensity = scale)
        val rimBrush = specularRimBrush(dark = true, active = effectiveActive, accentTint = accentTint, intensity = scale)

        if (shouldSampleBackdrop() && haze != null) {
            val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(20.dp)
            val tintResolved = when {
                pressed && glassTint.isSpecified -> lerp(glassTint, Color.White, 0.08f)
                pressed -> Color.White.copy(alpha = 0.18f)
                else -> glassTint
            }
            CompositionLocalProvider(LocalHazeState provides haze) {
                GlassSurface(
                    modifier = modifier,
                    shape = rounded,
                    tint = tintResolved,
                    onMedia = true,
                    elevation = elevation,
                ) {
                    if (enabled) {
                        Box(Modifier.matchParentSize().background(meniscus, rounded))
                        if (pressed) {
                            Box(Modifier.matchParentSize().background(Color.White.copy(alpha = 0.06f), rounded))
                        }
                    }
                    Box(Modifier.align(contentAlignment), contentAlignment = contentAlignment, content = content)
                    Box(Modifier.matchParentSize().border(if (effectiveActive) 1.05.dp else 0.85.dp, rimBrush, rounded))
                }
            }
        } else {
            Box(
                modifier = modifier
                    .clip(shape)
                    .background(fallbackBg)
                    .then(
                        if (enabled) {
                            Modifier
                                .background(meniscus)
                                .then(if (pressed) Modifier.background(Color.White.copy(alpha = 0.06f)) else Modifier)
                                .border(if (effectiveActive) 1.0.dp else 0.85.dp, rimBrush, shape)
                        } else {
                            Modifier.border(1.dp, fallbackBorder, shape)
                        },
                    ),
                contentAlignment = contentAlignment,
                content = content,
            )
        }
    }

    /**
     * 일반 페이지/시트 위(다크·라이트 테마 공용) 실시간 굴절 리퀴드 글래스 컨테이너.
     */
    @Composable
    fun SurfaceGlassBox(
        modifier: Modifier = Modifier,
        shape: Shape = RoundedCornerShape(22.dp),
        tint: Color = Color.Unspecified,
        elevation: Dp = 8.dp,
        active: Boolean = false,
        pressed: Boolean = false,
        accentTint: Color = Color.Unspecified,
        contentAlignment: Alignment = Alignment.Center,
        content: @Composable BoxScope.() -> Unit,
    ) {
        val haze = LocalExtendedHazeState.current
        val dark = LocalIsDark.current
        val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(22.dp)
        val scale = intensityScale().let { if (it <= 0f) 1f else it }
        val meniscus = topMeniscusBrush(dark = dark, active = active, pressed = pressed, intensity = scale)
        val rimBrush = specularRimBrush(dark = dark, active = active || pressed, accentTint = accentTint, intensity = scale)
        CompositionLocalProvider(LocalHazeState provides haze) {
            GlassSurface(
                modifier = modifier,
                shape = rounded,
                tint = tint,
                onMedia = false,
                elevation = elevation,
            ) {
                if (isEnabled()) {
                    Box(Modifier.matchParentSize().background(meniscus, rounded))
                }
                Box(Modifier.align(contentAlignment), contentAlignment = contentAlignment, content = content)
                Box(Modifier.matchParentSize().border(if (active || pressed) 1.0.dp else 0.85.dp, rimBrush, rounded))
            }
        }
    }

    /**
     * iOS 26 스타일 상단 곡면 유리 메니스커스(Inner Top Sheen) 브러시.
     * 상단 38% 영역에 얇은 내부 광원을 얹어 평면 반투명 박스가 아닌 두께감 있는 렌즈 느낌을 줍니다.
     */
    fun topMeniscusBrush(
        dark: Boolean,
        active: Boolean = false,
        pressed: Boolean = false,
        intensity: Float = 1f,
    ): Brush {
        val s = intensity.coerceIn(0.5f, 1.4f)
        return if (dark) {
            val topA = ((if (pressed) 0.16f else if (active) 0.13f else 0.095f) * s).coerceIn(0f, 0.24f)
            val midA = ((if (pressed) 0.05f else 0.03f) * s).coerceIn(0f, 0.10f)
            Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = topA),
                0.16f to Color.White.copy(alpha = midA),
                0.42f to Color.Transparent,
                1.0f to Color.Transparent,
            )
        } else {
            val topA = ((if (pressed) 0.42f else if (active) 0.34f else 0.26f) * s).coerceIn(0f, 0.56f)
            val midA = ((if (pressed) 0.16f else 0.10f) * s).coerceIn(0f, 0.24f)
            Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = topA),
                0.18f to Color.White.copy(alpha = midA),
                0.42f to Color.Transparent,
                1.0f to Color.Transparent,
            )
        }
    }

    /**
     * 4-stop 정밀 입체 스페큘러 베벨 림 브러시 (iOS 26 톤).
     * 상단 엣지에 선명한 굴절 하이라이트(선택적으로 강조색 10% 미세 포함)를 배치하고,
     * 측면 허리를 얇게 비운 뒤 하단에 은은한 바운스 반사광을 남깁니다.
     */
    @Composable
    fun specularRimBrush(
        dark: Boolean = LocalIsDark.current,
        active: Boolean = false,
        accentTint: Color = Color.Unspecified,
        intensity: Float = 1f,
    ): Brush {
        val s = intensity.coerceIn(0.5f, 1.4f)
        val topHighlightColor = if (accentTint.isSpecified) lerp(Color.White, accentTint, 0.10f) else Color.White
        val botBounceColor = if (accentTint.isSpecified) lerp(Color.White, accentTint, 0.18f) else Color.White
        return if (dark) {
            Brush.verticalGradient(
                0.0f to topHighlightColor.copy(alpha = ((if (active) 0.48f else 0.32f) * s).coerceIn(0f, 0.72f)),
                0.24f to Color.White.copy(alpha = ((if (active) 0.15f else 0.08f) * s).coerceIn(0f, 0.28f)),
                0.60f to Color.White.copy(alpha = ((if (active) 0.07f else 0.035f) * s).coerceIn(0f, 0.15f)),
                1.0f to botBounceColor.copy(alpha = ((if (active) 0.26f else 0.15f) * s).coerceIn(0f, 0.42f)),
            )
        } else {
            Brush.verticalGradient(
                0.0f to topHighlightColor.copy(alpha = ((if (active) 0.96f else 0.86f) * s).coerceIn(0f, 1f)),
                0.26f to Color.White.copy(alpha = ((if (active) 0.46f else 0.30f) * s).coerceIn(0f, 0.75f)),
                0.62f to Color.White.copy(alpha = ((if (active) 0.16f else 0.10f) * s).coerceIn(0f, 0.30f)),
                1.0f to Color.Black.copy(alpha = ((if (active) 0.11f else 0.065f) * s).coerceIn(0f, 0.20f)),
            )
        }
    }

    /** 확장 리퀴드 글래스 활성 시 표면에 입체 굴절 광택 테두리를 입힙니다. */
    @Composable
    fun Modifier.extendedGlassRim(
        shape: Shape,
        dark: Boolean = LocalIsDark.current,
        active: Boolean = false,
        width: Dp = 0.9.dp,
        accentTint: Color = Color.Unspecified,
    ): Modifier {
        if (!isEnabled()) return this
        val scale = intensityScale()
        return this.border(
            width = width,
            brush = specularRimBrush(dark = dark, active = active, accentTint = accentTint, intensity = scale),
            shape = shape,
        )
    }

    /**
     * 터치 시 물방울처럼 살짝 눌리며 탄성 있게 복원되는 iOS 26 리퀴드 프레스 모디파이어.
     */
    @Composable
    fun Modifier.liquidGlassPress(
        interactionSource: MutableInteractionSource,
        enabled: Boolean = true,
        scaleDown: Float = 0.96f,
    ): Modifier {
        val reduceMotion = LocalAppSettings.current.reduceMotion
        if (!enabled || reduceMotion || !isEnabled()) return this
        val pressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed) scaleDown else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
            label = "liquidGlassPress",
        )
        return this.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    }

    /**
     * 플레이어 메인 앨범 표지 전용 절제된 유리 케이스 오버레이:
     * 1) 표지 외곽 1dp 미세 스페큘러 베벨 림 (모든 CoverShape 자동 추종)
     * 2) 좌상단 모서리 은은한 글린트 (오디오 에너지에 맞춰 6~11% 수준으로 호흡)
     * 3) 곡 전환 좌우 스와이프 각도에 따라 표면을 가로지르는 대각선 유리 반사광
     */
    @Composable
    fun Modifier.coverGlassOverlay(
        shape: Shape,
        energyProvider: () -> Float,
        swipeFractionProvider: () -> Float,
        accentTint: Color = Color.Unspecified,
        visibility: () -> Float = { 1f },
    ): Modifier {
        if (!isEnabled() || !CustomSettings.rememberGlassCoverSheen()) return this
        val s = LocalAppSettings.current
        if (s.performancePauses(PerformancePart.GLASS)) return this
        val scale = intensityScale().coerceIn(0.5f, 1.35f)
        val reduceMotion = s.reduceMotion
        val rimBrush = specularRimBrush(
            dark = true,
            active = false,
            accentTint = accentTint,
            intensity = scale * 0.78f,
        )
        return this
            .border(1.dp, rimBrush, shape)
            .drawWithContent {
                drawContent()
                val vis = visibility().coerceIn(0f, 1f)
                if (vis <= 0.01f || size.width <= 4f || size.height <= 4f) return@drawWithContent
                val w = size.width
                val h = size.height
                val minSide = min(w, h)
                val energy = energyProvider().coerceIn(0f, 1f)

                // 1. 좌상단 모서리 극미세 유리 글린트 (아트워크 선명도 침해 없이 유리 두께감만 전달)
                val glintAlpha = ((0.068f + energy * 0.032f) * scale * vis).coerceIn(0f, 0.115f)
                if (glintAlpha > 0.005f) {
                    drawRect(
                        brush = Brush.radialGradient(
                            0.0f to Color.White.copy(alpha = glintAlpha),
                            0.48f to Color.White.copy(alpha = glintAlpha * 0.35f),
                            1.0f to Color.Transparent,
                            center = Offset(w * 0.14f, h * 0.08f),
                            radius = minSide * 0.58f,
                        ),
                        blendMode = BlendMode.Screen,
                    )
                }

                // 2. 상단 모서리 메니스커스 미세 광택
                val topAlpha = (0.052f * scale * vis).coerceIn(0f, 0.075f)
                drawRect(
                    brush = Brush.verticalGradient(
                        0.0f to Color.White.copy(alpha = topAlpha),
                        0.15f to Color.Transparent,
                    ),
                    blendMode = BlendMode.Screen,
                )

                // 3. 좌우 스와이프 시 각도에 맞춰 표지를 스치는 대각선 유리 반사 리본
                if (!reduceMotion) {
                    val swipeFrac = swipeFractionProvider().coerceIn(-1f, 1f)
                    val swipeMag = abs(swipeFrac)
                    if (swipeMag > 0.015f) {
                        val centerFrac = 0.5f - swipeFrac * 0.42f
                        val bandHalf = 0.24f
                        val cx = w * centerFrac
                        val sheenAlpha = (min(1f, swipeMag * 1.45f) * 0.125f * scale * vis).coerceIn(0f, 0.16f)
                        drawRect(
                            brush = Brush.linearGradient(
                                0.0f to Color.Transparent,
                                0.35f to Color.White.copy(alpha = sheenAlpha * 0.45f),
                                0.5f to Color.White.copy(alpha = sheenAlpha),
                                0.65f to Color.White.copy(alpha = sheenAlpha * 0.45f),
                                1.0f to Color.Transparent,
                                start = Offset(cx - w * bandHalf, 0f),
                                end = Offset(cx + w * bandHalf, h),
                            ),
                            blendMode = BlendMode.Screen,
                        )
                    }
                }
            }
    }

    /**
     * iOS 26 스타일 상단 상태바 페더 스크림:
     * ScrollEdge(블러+마스킹으로 뒤에 지나가는 콘텐츠를 뿌옇게 지우던 효과) 대신
     * 상태바 아이콘 가독성만 부드럽게 확보하고 스크롤 콘텐츠는 그대로 살려 플로팅 유리 버튼과 자연스럽게 어우러지게 합니다.
     */
    @Composable
    fun TopStatusFeatherScrim(
        alphaProvider: () -> Float,
        height: Dp,
        surfaceColor: Color = MaterialTheme.colorScheme.surface,
    ) {
        val scale = intensityScale().takeIf { it > 0f } ?: 1f
        val topAlpha = (0.34f * min(1.1f, scale * 0.9f)).coerceIn(0.22f, 0.42f)
        val midAlpha = topAlpha * 0.40f
        Box(
            Modifier
                .fillMaxWidth()
                .height(height)
                .graphicsLayer { alpha = alphaProvider().coerceIn(0f, 1f) }
                .background(
                    Brush.verticalGradient(
                        0.0f to surfaceColor.copy(alpha = topAlpha),
                        0.55f to surfaceColor.copy(alpha = midAlpha),
                        1.0f to Color.Transparent,
                    ),
                ),
        )
    }

    /**
     * 상단 플로팅 타이틀 글래스 필(Pill):
     * 스크롤되어 타이틀이 올라오면 유리 버튼과 톤을 맞춘 반투명 굴절 캡슐 안에 타이틀을 담아 일체감을 줍니다.
     */
    @Composable
    fun FloatingTitlePill(
        title: String,
        alphaProvider: () -> Float,
        modifier: Modifier = Modifier,
    ) {
        val shape = RoundedCornerShape(999.dp)
        val dark = LocalIsDark.current
        val pillTint = if (isHazeReady()) {
            if (dark) Color(0xFF140E16).copy(alpha = 0.28f) else Color.White.copy(alpha = 0.44f)
        } else {
            if (dark) Color(0xFF140E16).copy(alpha = 0.62f) else Color.White.copy(alpha = 0.80f)
        }
        val ink = if (dark) Color.White else Color(0xFF1C1418)
        SurfaceGlassBox(
            shape = shape,
            modifier = modifier.graphicsLayer { alpha = alphaProvider().coerceIn(0f, 1f) },
            tint = pillTint,
            elevation = 6.dp,
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
    }

    /** 바텀 시트용 iOS 26 반투명 유리 배경색 */
    @Composable
    fun glassSheetContainerColor(fallback: Color = MaterialTheme.colorScheme.surfaceContainerLow): Color {
        if (!isEnabled()) return fallback
        val dark = LocalIsDark.current
        val scale = intensityScale().coerceIn(0.6f, 1.35f)
        val base = if (dark) Color(0xFF151921) else Color(0xFFF6F8FC)
        val tintMix = if (dark) 0.12f else 0.18f
        val mixed = lerp(base, MaterialTheme.colorScheme.surfaceContainerHigh, tintMix)
        val alpha = if (dark) (0.86f - (scale - 1f) * 0.04f).coerceIn(0.78f, 0.90f)
        else (0.91f - (scale - 1f) * 0.04f).coerceIn(0.84f, 0.94f)
        return mixed.copy(alpha = alpha)
    }

    /** 바텀 시트 상단 iOS 26 유리 드래그 핸들 */
    @Composable
    fun GlassDragHandle(modifier: Modifier = Modifier) {
        val dark = LocalIsDark.current
        val scheme = MaterialTheme.colorScheme
        val glassOn = isEnabled()
        val scale = intensityScale()
        val fill = if (glassOn) {
            if (dark) Color.White.copy(alpha = (0.34f * scale).coerceIn(0.24f, 0.44f))
            else Color.Black.copy(alpha = (0.20f * scale).coerceIn(0.14f, 0.28f))
        } else {
            scheme.onSurfaceVariant.copy(alpha = 0.4f)
        }
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(width = 38.dp, height = 4.5.dp)
                    .clip(CircleShape)
                    .background(fill)
                    .let { m ->
                        if (glassOn) {
                            m.border(0.6.dp, Color.White.copy(alpha = if (dark) 0.28f else 0.55f), CircleShape)
                        } else {
                            m
                        }
                    },
            )
        }
    }

    /** 바텀 시트 내부 최상단 유리 베벨 & 메니스커스 장식 Modifier */
    @Composable
    fun Modifier.glassSheetSurface(shape: Shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)): Modifier {
        if (!isEnabled()) return this
        val dark = LocalIsDark.current
        val scale = intensityScale()
        return this
            .background(topMeniscusBrush(dark = dark, active = false, pressed = false, intensity = scale * 0.58f), shape)
            .border(0.85.dp, specularRimBrush(dark = dark, active = false, intensity = scale * 0.72f), shape)
    }
}
