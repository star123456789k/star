package com.prism.music

import androidx.compose.animation.core.Spring
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.prism.music.custom.CustomLiquidGlass
import com.prism.music.custom.LiquidCapsuleMotion
import com.prism.music.data.prefs.ScrubberStyle
import com.prism.music.data.prefs.ScrubberThumb
import com.prism.music.ui.player.resolveDefaultScrubberThumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class LiquidGlassSystemTest {

    @Test
    fun concentricRadiusSubtractsPaddingAndClampsMinimum() {
        assertEquals(16.dp, CustomLiquidGlass.concentricRadius(24.dp, 8.dp))
        assertEquals(10.dp, CustomLiquidGlass.concentricRadius(20.dp, 10.dp))
        assertEquals(6.dp, CustomLiquidGlass.concentricRadius(12.dp, 14.dp))
        assertEquals(10.dp, CustomLiquidGlass.concentricRadius(20.dp, 14.dp, min = 10.dp))
    }

    @Test
    fun harmonizeAccentProtectsExtremeRedYellowWhiteBlackCoversWithoutForcingMint() {
        // 1. 순빨강 커버 → 과포화 완화하되 따뜻한 레드 계열 유지 (민트/시안으로 변질 금지)
        val red = CustomLiquidGlass.harmonizeAccentForGlass(Color(0xFFFF0000), isDark = true)
        assertTrue("Red cover must stay red-dominant, got $red", red.red > red.green && red.red > red.blue)
        assertTrue("Red cover saturation should be softened, got $red", saturationOf(red) <= 0.72f)

        // 2. 순노랑 커버 → 눈부심 완화하되 따뜻한 노랑 계열 유지
        val yellow = CustomLiquidGlass.harmonizeAccentForGlass(Color(0xFFFFFF00), isDark = true)
        assertTrue("Yellow cover must stay warm (R,G > B), got $yellow", yellow.red > yellow.blue && yellow.green > yellow.blue)
        assertTrue("Yellow cover luminance should stay restrained on dark glass", yellow.luminance() < 0.72f)

        // 3. 완전 흰색 / 완전 검은색 커버 → 인위적 민트 주입 없이 깨끗한 중립 실버 톤으로 수렴
        val white = CustomLiquidGlass.harmonizeAccentForGlass(Color.White, isDark = true)
        val black = CustomLiquidGlass.harmonizeAccentForGlass(Color.Black, isDark = true)
        assertTrue("White cover should remain neutral achromatic, got $white", saturationOf(white) < 0.08f)
        assertTrue("Black cover should lift to readable neutral silver on dark glass, got $black", saturationOf(black) < 0.08f && black.luminance() > 0.35f)
    }

    @Test
    fun clampCoverSurfaceForWhiteTextGuaranteesWcagContrastOnPureWhiteCover() {
        val clamped = CustomLiquidGlass.clampCoverSurfaceForWhiteText(Color.White)
        val contrastWithWhite = (1.0f + 0.05f) / (clamped.luminance() + 0.05f)
        assertTrue(
            "Pure white cover clamped surface must guarantee >= 4.5:1 contrast with white text (got $contrastWithWhite)",
            contrastWithWhite >= 4.5f,
        )
    }

    @Test
    fun recessedGlassFillAllowsSubtleTintBleedAndStaysTranslucent() {
        val darkFill = CustomLiquidGlass.recessedGlassFill(dark = true, surfaceHint = Color(0xFF4A2030))
        assertTrue("Dark recessed fill must be translucent, not solid opaque", darkFill.alpha in 0.28f..0.72f)
        assertTrue("Dark recessed fill should retain subtle reddish surface hint", darkFill.red > darkFill.green)
    }

    @Test
    fun defaultScrubberThumbRemovesCircularDotAndOnlyKeepsExplicitLine() {
        assertEquals(ScrubberThumb.NONE, resolveDefaultScrubberThumb(ScrubberThumb.AUTO, ScrubberStyle.THUMB))
        assertEquals(ScrubberThumb.NONE, resolveDefaultScrubberThumb(ScrubberThumb.AUTO, ScrubberStyle.RIBBONS))
        assertEquals(ScrubberThumb.NONE, resolveDefaultScrubberThumb(ScrubberThumb.DOT, ScrubberStyle.THUMB))
        assertEquals(ScrubberThumb.NONE, resolveDefaultScrubberThumb(ScrubberThumb.RING, ScrubberStyle.THUMB))
        assertEquals(ScrubberThumb.LINE, resolveDefaultScrubberThumb(ScrubberThumb.LINE, ScrubberStyle.THUMB))
    }

    @Test
    fun liquidCapsuleSpringUsesLowBouncyMediumLowSpec() {
        val spec = LiquidCapsuleMotion.capsuleSpringSpec()
        assertEquals(Spring.DampingRatioLowBouncy, spec.dampingRatio, 1e-4f)
        assertEquals(Spring.StiffnessMediumLow, spec.stiffness, 1e-4f)
        assertEquals(0.95f, LiquidCapsuleMotion.BUTTON_PRESS_SCALE, 1e-4f)
    }

    @Test
    fun liquidDropletScaleStretchesDuringTravelAndRestoresAtRest() {
        // At rest -> exact (1.0, 1.0)
        val (restX, restY) = LiquidCapsuleMotion.computeDropletScale(
            currentX = 120f,
            targetX = 120f,
            capsuleWidthPx = 200f,
        )
        assertEquals(1f, restX, 1e-4f)
        assertEquals(1f, restY, 1e-4f)

        // Mid-travel (half capsule width away) -> stretched horizontally, subtly squashed vertically
        val (midX, midY) = LiquidCapsuleMotion.computeDropletScale(
            currentX = 0f,
            targetX = 100f,
            capsuleWidthPx = 200f,
        )
        assertTrue("Expected scaleX in (1.0, 1.08), got $midX", midX > 1f && midX < 1.08f)
        assertTrue("Expected scaleY in (0.95, 1.0), got $midY", midY < 1f && midY > 0.95f)

        // Large jump across multiple tabs -> strictly clamped to max 1.08f / min 0.95f
        val (farX, farY) = LiquidCapsuleMotion.computeDropletScale(
            currentX = 0f,
            targetX = 800f,
            capsuleWidthPx = 200f,
        )
        assertEquals(1.08f, farX, 1e-4f)
        assertEquals(0.95f, farY, 1e-4f)

        // Reduce motion -> disabled stretch, always (1.0, 1.0)
        val (rmX, rmY) = LiquidCapsuleMotion.computeDropletScale(
            currentX = 0f,
            targetX = 800f,
            capsuleWidthPx = 200f,
            reduceMotion = true,
        )
        assertEquals(1f, rmX, 1e-4f)
        assertEquals(1f, rmY, 1e-4f)
    }

    private fun saturationOf(c: Color): Float {
        val maxC = max(c.red, max(c.green, c.blue))
        val minC = min(c.red, min(c.green, c.blue))
        val delta = maxC - minC
        if (delta < 1e-4f) return 0f
        val l = (maxC + minC) * 0.5f
        return delta / (1f - kotlin.math.abs(2f * l - 1f)).coerceAtLeast(1e-4f)
    }
}
