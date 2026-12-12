package com.prism.music.custom

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import com.prism.music.ui.theme.AppFonts
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Top-level visual design language switch for Prism.
 *
 * - [LIQUID_GLASS]: Existing iOS 26 inspired Liquid Glass aesthetic (default).
 * - [PRISM_SYNTH]: Obsidian (`#04060A`) optical synth theme with spectral dispersion rims,
 *   clamped deep fluid aurora backdrops, optical-fiber highlights, and refined Screen-blended particles.
 */
enum class VisualThemeStyle(val label: String) {
    LIQUID_GLASS("리퀴드 글래스"),
    PRISM_SYNTH("✦ 프리즘 신스");

    companion object {
        val DEFAULT: VisualThemeStyle = LIQUID_GLASS

        fun fromStored(raw: String?): VisualThemeStyle =
            entries.firstOrNull { it.name == raw } ?: DEFAULT
    }
}

enum class PrismBackdropMode {
    STANDARD,
    OBSIDIAN_FLUID_AURORA,
}

enum class PrismSurfaceMaterial {
    LIQUID_GLASS,
    OBSIDIAN_OPTICAL_SLAB,
    CRYSTAL_CUT_GLASS,
}

enum class PrismRimStyle {
    SPECULAR_BEVEL,
    PRISM_DISPERSION_HAIRLINE,
}

enum class PrismRippleStyle {
    MATERIAL_STANDARD,
    OPTICAL_PULSE_RING,
}

enum class PrismDividerStyle {
    HAIRLINE_SUBTLE,
    SPECTRAL_FIBER,
}

/**
 * Typography tokens for tabular telemetry readouts and geometric Replay display numerals.
 * Uses only built-in [FontFamily.Monospace] and the already-bundled geometric sans-serif
 * (`res/font/outfit.ttf` via [AppFonts.prism]) — zero extra font assets required.
 */
@Immutable
data class PrismNumericStyle(
    val telemetryTextStyle: TextStyle,
    val replayDisplayFontFamily: FontFamily,
    val replayDisplayTextStyle: TextStyle,
) {
    companion object {
        fun resolve(isPrismSynth: Boolean): PrismNumericStyle {
            val geometricDisplay = runCatching { AppFonts.prism }.getOrDefault(FontFamily.SansSerif)
            val telemetry = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.04.em,
                fontFeatureSettings = "tnum",
            )
            val replayDisplay = TextStyle(
                fontFamily = geometricDisplay,
                fontWeight = if (isPrismSynth) FontWeight.SemiBold else FontWeight.Bold,
                letterSpacing = (-0.02).em,
                fontFeatureSettings = "tnum",
            )
            return PrismNumericStyle(
                telemetryTextStyle = telemetry,
                replayDisplayFontFamily = geometricDisplay,
                replayDisplayTextStyle = replayDisplay,
            )
        }
    }
}

/**
 * Global design-system tokens provided via [LocalPrismDesignTokens].
 *
 * Step 1 infrastructure: strictly declarative ON/OFF token layer that leaves every existing
 * screen layout intact while wiring intensity multipliers and mood-effect harmonization.
 */
@Immutable
data class PrismDesignTokens(
    val style: VisualThemeStyle,
    val isPrismSynth: Boolean,
    val isCrystalCut: Boolean,
    val obsidianBaseColor: Color,
    val intensityLevel: Int,
    val intensityScale: Float,
    val prismDispersionScale: Float,
    val auroraSaturationScale: Float,
    val lyricsHaloScale: Float,
    val auraGlowScale: Float,
    val backdropMode: PrismBackdropMode,
    val surfaceMaterial: PrismSurfaceMaterial,
    val rimStyle: PrismRimStyle,
    val rippleStyle: PrismRippleStyle,
    val numericStyle: PrismNumericStyle,
    val dividerStyle: PrismDividerStyle,
    val moodParticleAlphaMultiplier: Float,
    val moodParticleScreenBlend: Boolean,
) {
    companion object {
        val OBSIDIAN_BASE: Color = Color(0xFF04060A)
        const val PRISM_SYNTH_MOOD_ALPHA_MULTIPLIER: Float = 0.55f

        /**
         * Subtle dark drop shadow applied automatically to text on high-transparency Cut Crystal
         * surfaces (`isCrystalCut == true`) to guarantee crisp legibility over scrolling artwork.
         */
        val CRYSTAL_READABILITY_SHADOW: Shadow = Shadow(
            color = Color.Black.copy(alpha = 0.48f),
            offset = Offset(0f, 1.5f),
            blurRadius = 6f,
        )

        fun resolve(
            style: VisualThemeStyle,
            intensityLevel: Int = CustomSettings.DEFAULT_LIQUID_GLASS_TONE,
            performanceConstrained: Boolean = false,
            crystalCutEnabled: Boolean = false,
        ): PrismDesignTokens {
            val level = intensityLevel.coerceIn(0, 2)
            val isSynth = style == VisualThemeStyle.PRISM_SYNTH
            val isCrystalCut = isSynth && crystalCutEnabled
            val baseIntensity = CustomSettings.liquidGlassIntensityMultiplier(level)
            val effectiveIntensity = if (performanceConstrained) {
                (baseIntensity * 0.78f).coerceAtLeast(0.55f)
            } else {
                baseIntensity
            }

            // Intensity-linked PRISM SYNTH optical multipliers ('선명하게' [2] unlocks full headroom)
            val dispersion = when (level) {
                0 -> 0.65f
                2 -> 1.45f
                else -> 1.00f
            } * if (performanceConstrained) 0.78f else 1.0f

            val auroraSat = (when (level) {
                0 -> 0.80f
                2 -> 1.25f
                else -> 1.00f
            }) * if (isCrystalCut) PrismSynthPalette.CRYSTAL_AURORA_SATURATION_BOOST else 1.0f

            val lyricsHalo = when (level) {
                0 -> 0.68f
                2 -> 1.42f
                else -> 1.00f
            } * if (performanceConstrained) 0.80f else 1.0f

            val auraGlow = when (level) {
                0 -> 0.72f
                2 -> 1.40f
                else -> 1.00f
            } * if (performanceConstrained) 0.80f else 1.0f

            return PrismDesignTokens(
                style = style,
                isPrismSynth = isSynth,
                isCrystalCut = isCrystalCut,
                obsidianBaseColor = OBSIDIAN_BASE,
                intensityLevel = level,
                intensityScale = effectiveIntensity,
                prismDispersionScale = dispersion,
                auroraSaturationScale = auroraSat,
                lyricsHaloScale = lyricsHalo,
                auraGlowScale = auraGlow,
                backdropMode = if (isSynth) PrismBackdropMode.OBSIDIAN_FLUID_AURORA else PrismBackdropMode.STANDARD,
                surfaceMaterial = when {
                    isCrystalCut -> PrismSurfaceMaterial.CRYSTAL_CUT_GLASS
                    isSynth -> PrismSurfaceMaterial.OBSIDIAN_OPTICAL_SLAB
                    else -> PrismSurfaceMaterial.LIQUID_GLASS
                },
                rimStyle = if (isSynth) PrismRimStyle.PRISM_DISPERSION_HAIRLINE else PrismRimStyle.SPECULAR_BEVEL,
                rippleStyle = if (isSynth) PrismRippleStyle.OPTICAL_PULSE_RING else PrismRippleStyle.MATERIAL_STANDARD,
                numericStyle = PrismNumericStyle.resolve(isPrismSynth = isSynth),
                dividerStyle = if (isSynth) PrismDividerStyle.SPECTRAL_FIBER else PrismDividerStyle.HAIRLINE_SUBTLE,
                moodParticleAlphaMultiplier = if (isSynth) PRISM_SYNTH_MOOD_ALPHA_MULTIPLIER else 1.0f,
                moodParticleScreenBlend = isSynth,
            )
        }

        fun default(): PrismDesignTokens = resolve(
            style = VisualThemeStyle.DEFAULT,
            intensityLevel = CustomSettings.DEFAULT_LIQUID_GLASS_TONE,
        )
    }
}

val LocalPrismDesignTokens = compositionLocalOf { PrismDesignTokens.default() }

/**
 * Resolved obsidian-safe color set produced by [PrismSynthPalette] for a given album cover.
 */
@Immutable
data class PrismSynthColors(
    val obsidianBase: Color,
    val auroraPrimary: Color,
    val auroraSecondary: Color,
    val auroraTertiary: Color,
    val fiberAccent: Color,
)

/**
 * Album-extracted color HSL safety-clamping engine for PRISM SYNTH.
 *
 * Guarantees crisp readability and glowing contrast over the `#04060A` obsidian ground even
 * for extreme covers (pure `#FFFFFF`, neon `#FFFF00`, pure `#000000`, monochrome grey):
 * - 3 Fluid Aurora backdrop colors:
 *   - Lightness clamped strictly to `0.06f..0.22f`
 *   - Saturation clamped to `0.42f..0.76f` (`선명하게` expands upper ceiling to `0.88f`)
 * - 1 Optical-fiber / active glow accent color:
 *   - Lightness clamped strictly to `0.68f..0.86f`
 */
object PrismSynthPalette {
    val OBSIDIAN_BASE: Color = PrismDesignTokens.OBSIDIAN_BASE

    const val AURORA_LIGHTNESS_MIN = 0.06f
    const val AURORA_LIGHTNESS_MAX = 0.22f
    const val AURORA_SATURATION_MIN = 0.42f
    const val AURORA_SATURATION_MAX = 0.76f
    const val AURORA_SATURATION_MAX_VIVID = 0.88f

    // Cut Crystal ('크리스탈 톤 확장') sub-mode aurora boost: +10% saturation & +0.04 lightness
    const val CRYSTAL_AURORA_LIGHTNESS_LIFT = 0.04f
    const val CRYSTAL_AURORA_SATURATION_BOOST = 1.10f
    const val CRYSTAL_AURORA_SATURATION_MAX = 0.84f
    const val CRYSTAL_AURORA_SATURATION_MAX_VIVID = 0.94f

    const val FIBER_LIGHTNESS_MIN = 0.68f
    const val FIBER_LIGHTNESS_MAX = 0.86f
    const val FIBER_SATURATION_MIN = 0.48f
    const val FIBER_SATURATION_MAX = 0.86f
    const val FIBER_SATURATION_MAX_VIVID = 0.94f

    private const val ACHROMATIC_SAT_THRESHOLD = 0.08f
    private const val EXTREME_DARK_L_THRESHOLD = 0.04f
    private const val EXTREME_LIGHT_L_THRESHOLD = 0.96f

    private const val FALLBACK_AURORA_HUE_PRIMARY = 216f   // Deep obsidian indigo-cyan
    private const val FALLBACK_AURORA_HUE_SECONDARY = 272f // Prism violet
    private const val FALLBACK_AURORA_HUE_TERTIARY = 186f  // Synth optical teal
    private const val FALLBACK_FIBER_HUE = 196f            // Luminous cyan-ice fiber

    /**
     * Extracts `(hue in 0..360, saturation in 0..1, lightness in 0..1)` from an sRGB [Color].
     */
    fun toHsl(color: Color): Triple<Float, Float, Float> {
        val r = color.red.coerceIn(0f, 1f)
        val g = color.green.coerceIn(0f, 1f)
        val b = color.blue.coerceIn(0f, 1f)
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val l = (maxC + minC) * 0.5f
        val d = maxC - minC
        if (d < 1e-5f) return Triple(0f, 0f, l)
        val s = (d / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
        val rawHue = when (maxC) {
            r -> ((g - b) / d + if (g < b) 6f else 0f) * 60f
            g -> ((b - r) / d + 2f) * 60f
            else -> ((r - g) / d + 4f) * 60f
        }
        val h = ((rawHue % 360f) + 360f) % 360f
        return Triple(h, s, l)
    }

    /** Converts `(hue in 0..360, saturation in 0..1, lightness in 0..1)` back to an opaque [Color]. */
    fun fromHsl(hue: Float, saturation: Float, lightness: Float, alpha: Float = 1f): Color {
        val h = ((hue % 360f) + 360f) % 360f
        val s = saturation.coerceIn(0f, 1f)
        val l = lightness.coerceIn(0f, 1f)
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c * 0.5f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(
            red = (r1 + m).coerceIn(0f, 1f),
            green = (g1 + m).coerceIn(0f, 1f),
            blue = (b1 + m).coerceIn(0f, 1f),
            alpha = alpha.coerceIn(0f, 1f),
        )
    }

    /**
     * Clamps an extracted color into a deep obsidian-friendly aurora color:
     * - `Lightness`: `0.06f..0.22f`
     * - `Saturation`: `0.42f..0.76f` (`intensityLevel == 2` expands ceiling to `0.88f`)
     */
    fun clampAuroraColor(
        source: Color,
        intensityLevel: Int = CustomSettings.DEFAULT_LIQUID_GLASS_TONE,
        hueShiftDeg: Float = 0f,
        fallbackHueDeg: Float = FALLBACK_AURORA_HUE_PRIMARY,
        targetLightnessBias: Float = 0f,
        crystalCut: Boolean = false,
    ): Color {
        val level = intensityLevel.coerceIn(0, 2)
        val (rawH, rawS, rawL) = toHsl(source)
        val isExtremeAchromatic = rawS < ACHROMATIC_SAT_THRESHOLD ||
            rawL < EXTREME_DARK_L_THRESHOLD ||
            rawL > EXTREME_LIGHT_L_THRESHOLD

        val baseHue = if (isExtremeAchromatic) fallbackHueDeg else rawH
        val hue = ((baseHue + hueShiftDeg) % 360f + 360f) % 360f

        val satCeiling = when {
            crystalCut && level >= 2 -> CRYSTAL_AURORA_SATURATION_MAX_VIVID
            crystalCut -> CRYSTAL_AURORA_SATURATION_MAX
            level >= 2 -> AURORA_SATURATION_MAX_VIVID
            else -> AURORA_SATURATION_MAX
        }
        val satMin = if (crystalCut) {
            (AURORA_SATURATION_MIN * CRYSTAL_AURORA_SATURATION_BOOST).coerceAtMost(satCeiling)
        } else {
            AURORA_SATURATION_MIN
        }
        val satScale = when (level) {
            0 -> 0.86f
            2 -> 1.18f
            else -> 1.0f
        }
        val crystalSatMul = if (crystalCut) CRYSTAL_AURORA_SATURATION_BOOST else 1.0f
        val baseSat = (if (isExtremeAchromatic) 0.52f else rawS * satScale) * crystalSatMul
        // Soften harsh neon yellow/lime slightly inside the safe band so obsidian backdrops stay lush.
        val yellowGuard = if (hue in 45f..78f) 0.86f else 1.0f
        val clampedSat = (baseSat * yellowGuard).coerceIn(satMin, satCeiling)

        // Remap arbitrary album lightness smoothly into [0.06f..0.22f] (+0.04f in Cut Crystal mode).
        val lightnessLift = if (crystalCut) CRYSTAL_AURORA_LIGHTNESS_LIFT else 0f
        val minL = AURORA_LIGHTNESS_MIN + lightnessLift
        val maxL = AURORA_LIGHTNESS_MAX + lightnessLift
        val mappedL = if (isExtremeAchromatic) {
            0.13f + lightnessLift + targetLightnessBias
        } else {
            minL + (rawL.coerceIn(0.05f, 0.95f) * (AURORA_LIGHTNESS_MAX - AURORA_LIGHTNESS_MIN)) + targetLightnessBias
        }
        val clampedL = mappedL.coerceIn(minL, maxL)
        return fromHsl(hue, clampedSat, clampedL)
    }

    /**
     * Clamps an extracted color into a crisp optical-fiber / active glow highlight color:
     * - `Lightness`: `0.68f..0.86f`
     * - High readability and glow contrast over `#04060A` obsidian even for black/white/yellow covers.
     */
    fun clampFiberAccentColor(
        source: Color,
        intensityLevel: Int = CustomSettings.DEFAULT_LIQUID_GLASS_TONE,
        fallbackHueDeg: Float = FALLBACK_FIBER_HUE,
    ): Color {
        val level = intensityLevel.coerceIn(0, 2)
        val (rawH, rawS, rawL) = toHsl(source)
        val isExtremeAchromatic = rawS < ACHROMATIC_SAT_THRESHOLD ||
            rawL < EXTREME_DARK_L_THRESHOLD ||
            rawL > EXTREME_LIGHT_L_THRESHOLD

        val hue = if (isExtremeAchromatic) fallbackHueDeg else rawH
        val satCeiling = if (level >= 2) FIBER_SATURATION_MAX_VIVID else FIBER_SATURATION_MAX
        val satScale = when (level) {
            0 -> 0.88f
            2 -> 1.14f
            else -> 1.0f
        }
        val baseSat = if (isExtremeAchromatic) 0.56f else rawS * satScale
        val yellowGuard = if (hue in 45f..78f) 0.88f else 1.0f
        val clampedSat = (baseSat * yellowGuard).coerceIn(FIBER_SATURATION_MIN, satCeiling)

        val mappedL = if (isExtremeAchromatic) {
            0.78f
        } else {
            FIBER_LIGHTNESS_MIN + (rawL.coerceIn(0.10f, 0.92f) * (FIBER_LIGHTNESS_MAX - FIBER_LIGHTNESS_MIN))
        }
        // Keep neon yellow slightly below peak lightness so white/obsidian text contrast remains razor-sharp.
        val yellowCap = if (hue in 45f..78f) 0.78f else FIBER_LIGHTNESS_MAX
        val clampedL = mappedL.coerceIn(FIBER_LIGHTNESS_MIN, yellowCap)
        return fromHsl(hue, clampedSat, clampedL)
    }

    /**
     * Generates the full 3-color fluid aurora + 1 optical-fiber accent palette from album colors.
     * Automatically introduces subtle harmonic hue separation when secondary/tertiary inputs are
     * missing or nearly identical to the primary cover color.
     */
    fun fromAlbumColors(
        primary: Color,
        secondary: Color = primary,
        tertiary: Color = primary,
        intensityLevel: Int = CustomSettings.DEFAULT_LIQUID_GLASS_TONE,
        crystalCut: Boolean = false,
    ): PrismSynthColors {
        val (h1, s1, _) = toHsl(primary)
        val (h2, s2, _) = toHsl(secondary)
        val (h3, s3, _) = toHsl(tertiary)

        val secShift = if (s2 < ACHROMATIC_SAT_THRESHOLD || angularHueDiff(h1, h2) < 18f) 34f else 0f
        val terShift = if (s3 < ACHROMATIC_SAT_THRESHOLD || angularHueDiff(h1, h3) < 18f) -38f else 0f

        val aurora1 = clampAuroraColor(
            source = primary,
            intensityLevel = intensityLevel,
            hueShiftDeg = 0f,
            fallbackHueDeg = FALLBACK_AURORA_HUE_PRIMARY,
            targetLightnessBias = 0.01f,
            crystalCut = crystalCut,
        )
        val aurora2 = clampAuroraColor(
            source = if (s2 < ACHROMATIC_SAT_THRESHOLD && s1 >= ACHROMATIC_SAT_THRESHOLD) primary else secondary,
            intensityLevel = intensityLevel,
            hueShiftDeg = secShift,
            fallbackHueDeg = FALLBACK_AURORA_HUE_SECONDARY,
            targetLightnessBias = -0.02f,
            crystalCut = crystalCut,
        )
        val aurora3 = clampAuroraColor(
            source = if (s3 < ACHROMATIC_SAT_THRESHOLD && s1 >= ACHROMATIC_SAT_THRESHOLD) primary else tertiary,
            intensityLevel = intensityLevel,
            hueShiftDeg = terShift,
            fallbackHueDeg = FALLBACK_AURORA_HUE_TERTIARY,
            targetLightnessBias = 0.02f,
            crystalCut = crystalCut,
        )
        val fiber = clampFiberAccentColor(
            source = primary,
            intensityLevel = intensityLevel,
            fallbackHueDeg = FALLBACK_FIBER_HUE,
        )
        return PrismSynthColors(
            obsidianBase = OBSIDIAN_BASE,
            auroraPrimary = aurora1,
            auroraSecondary = aurora2,
            auroraTertiary = aurora3,
            fiberAccent = fiber,
        )
    }

    private fun angularHueDiff(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }
}
