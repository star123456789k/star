package com.prism.music.custom

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max

// =================================================================================================
// 1. OpticalFiberDivider
// =================================================================================================

/**
 * `0.6.dp` optical-fiber hairline divider: brightest at center and vanishing smoothly at both ends.
 * Gradient: `Transparent → Accent 40% → White 65% → Accent 40% → Transparent`.
 */
@Composable
fun OpticalFiberDivider(
    modifier: Modifier = Modifier,
    accentColor: Color = Color.Unspecified,
    thickness: Dp = 0.6.dp,
    horizontalPadding: Dp = 0.dp,
) {
    val tokens = LocalPrismDesignTokens.current
    val schemePrimary = MaterialTheme.colorScheme.primary
    val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
        val raw = if (accentColor.isSpecified) accentColor else schemePrimary
        PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .height(thickness)
            .drawBehind {
                val brush = opticalFiberDividerBrush(resolvedAccent, size.width)
                drawRect(brush = brush)
            },
    )
}

/**
 * Bottom optical-fiber hairline modifier (`0.6.dp`) that draws without altering layout height.
 */
fun Modifier.opticalFiberBottomDivider(
    accentColor: Color = Color.Unspecified,
    thickness: Dp = 0.6.dp,
    horizontalInset: Dp = 0.dp,
): Modifier = composed {
    val tokens = LocalPrismDesignTokens.current
    val schemePrimary = MaterialTheme.colorScheme.primary
    val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
        val raw = if (accentColor.isSpecified) accentColor else schemePrimary
        PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
    }
    this.drawWithCache {
        val strokePx = thickness.toPx().coerceAtLeast(1f)
        val insetPx = horizontalInset.toPx()
        val drawWidth = (size.width - insetPx * 2f).coerceAtLeast(1f)
        val brush = opticalFiberDividerBrush(resolvedAccent, drawWidth, startX = insetPx)
        onDrawWithContent {
            drawContent()
            val y = size.height - strokePx * 0.5f
            drawLine(
                brush = brush,
                start = Offset(insetPx, y),
                end = Offset(size.width - insetPx, y),
                strokeWidth = strokePx,
            )
        }
    }
}

internal fun opticalFiberDividerBrush(
    accent: Color,
    width: Float,
    startX: Float = 0f,
): Brush = Brush.horizontalGradient(
    0.00f to Color.Transparent,
    0.24f to accent.copy(alpha = 0.40f),
    0.50f to Color.White.copy(alpha = 0.65f),
    0.76f to accent.copy(alpha = 0.40f),
    1.00f to Color.Transparent,
    startX = startX,
    endX = startX + width.coerceAtLeast(1f),
)

// =================================================================================================
// 2. CrystalTileBezel
// =================================================================================================

/**
 * Zero-blur ultra-lightweight glass bezel modifier for thumbnails & album covers:
 * - `0.75.dp` diagonal glass bezel outline
 * - Thin top-left lens specular sheen line (`LinearGradient`)
 */
fun Modifier.crystalTileBezel(
    shape: Shape,
    accentTint: Color = Color.Unspecified,
    bezelWidth: Dp = 0.75.dp,
    enabled: Boolean = true,
): Modifier {
    if (!enabled) return this
    return composed {
        val tokens = LocalPrismDesignTokens.current
        val schemePrimary = MaterialTheme.colorScheme.primary
        val resolvedAccent = remember(accentTint, schemePrimary, tokens.intensityLevel) {
            val raw = if (accentTint.isSpecified) accentTint else schemePrimary
            PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
        }
        val intensity = tokens.prismDispersionScale.coerceIn(0.65f, 1.45f)

        this.drawWithCache {
            val w = size.width
            val h = size.height
            val outline = shape.createOutline(size, layoutDirection, this)
            val clipShapePath = Path().apply { addOutlineToPath(outline) }
            val strokePx = bezelWidth.toPx()

            val bezelBrush = Brush.linearGradient(
                0.00f to Color.White.copy(alpha = (0.42f * intensity).coerceAtMost(0.64f)),
                0.28f to resolvedAccent.copy(alpha = (0.24f * intensity).coerceAtMost(0.40f)),
                0.62f to Color.White.copy(alpha = 0.09f),
                1.00f to Color.White.copy(alpha = (0.24f * intensity).coerceAtMost(0.38f)),
                start = Offset.Zero,
                end = Offset(w.coerceAtLeast(1f), h.coerceAtLeast(1f)),
            )

            // Crisp top-left diagonal crystal lens sheen line (no blur)
            val sheenLen = max(w, h) * 0.52f
            val sheenBrush = Brush.linearGradient(
                0.00f to Color.White.copy(alpha = (0.26f * intensity).coerceAtMost(0.38f)),
                0.18f to Color.White.copy(alpha = (0.11f * intensity).coerceAtMost(0.18f)),
                0.42f to Color.Transparent,
                1.00f to Color.Transparent,
                start = Offset(0f, 0f),
                end = Offset(sheenLen.coerceAtLeast(1f), sheenLen.coerceAtLeast(1f)),
            )
            val hairlineEnd = Offset(w * 0.44f, 0f)
            val hairlineDown = Offset(0f, h * 0.44f)
            val topEdgeGlint = Brush.linearGradient(
                0.0f to Color.White.copy(alpha = 0.45f),
                1.0f to Color.Transparent,
                start = Offset.Zero,
                end = hairlineEnd,
            )
            val leftEdgeGlint = Brush.linearGradient(
                0.0f to Color.White.copy(alpha = 0.36f),
                1.0f to Color.Transparent,
                start = Offset.Zero,
                end = hairlineDown,
            )

            onDrawWithContent {
                drawContent()
                if (w <= 2f || h <= 2f) return@onDrawWithContent

                clipPath(clipShapePath) {
                    drawRect(brush = sheenBrush)
                    drawLine(
                        brush = topEdgeGlint,
                        start = Offset(strokePx * 0.5f, strokePx * 0.5f),
                        end = Offset(w * 0.44f, strokePx * 0.5f),
                        strokeWidth = strokePx,
                    )
                    drawLine(
                        brush = leftEdgeGlint,
                        start = Offset(strokePx * 0.5f, strokePx * 0.5f),
                        end = Offset(strokePx * 0.5f, h * 0.44f),
                        strokeWidth = strokePx,
                    )
                }
                drawOutline(
                    outline = outline,
                    brush = bezelBrush,
                    style = Stroke(width = strokePx),
                )
            }
        }
    }
}

// =================================================================================================
// 3. RefractiveRippleIndication (Modern IndicationNodeFactory + DrawModifierNode — zero deprecated APIs)
// =================================================================================================

/**
 * Specular light-ring touch feedback + subtle spring press (`0.97f`) built strictly with
 * modern Compose [IndicationNodeFactory] and [DrawModifierNode] (no deprecated ripple APIs).
 */
data class RefractiveRippleIndication(
    val bounded: Boolean = true,
    val accentColor: Color = Color(0xFF7DD3FC),
    val pressScale: Float = DEFAULT_PRESS_SCALE,
    val ringWidthDp: Dp = 1.6.dp,
) : IndicationNodeFactory {

    override fun create(interactionSource: InteractionSource): DelegatableNode =
        RefractiveRippleNode(
            interactionSource = interactionSource,
            bounded = bounded,
            accentColor = accentColor,
            pressScale = pressScale.coerceIn(0.90f, 1.0f),
            ringWidthDp = ringWidthDp,
        )

    companion object {
        const val DEFAULT_PRESS_SCALE = 0.97f
    }
}

@Composable
fun rememberRefractiveRipple(
    bounded: Boolean = true,
    accentColor: Color = Color.Unspecified,
    pressScale: Float = RefractiveRippleIndication.DEFAULT_PRESS_SCALE,
): IndicationNodeFactory {
    val tokens = LocalPrismDesignTokens.current
    val schemePrimary = MaterialTheme.colorScheme.primary
    val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
        val raw = if (accentColor.isSpecified) accentColor else schemePrimary
        PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
    }
    return remember(bounded, resolvedAccent, pressScale) {
        RefractiveRippleIndication(
            bounded = bounded,
            accentColor = resolvedAccent,
            pressScale = pressScale,
        )
    }
}

private class RefractiveRippleNode(
    private val interactionSource: InteractionSource,
    private val bounded: Boolean,
    private val accentColor: Color,
    private val pressScale: Float,
    private val ringWidthDp: Dp,
) : Modifier.Node(), DrawModifierNode {

    private val pressScaleAnim = Animatable(1f)
    private val ringProgressAnim = Animatable(0f)
    private val ringAlphaAnim = Animatable(0f)
    private var lastPressPosition: Offset = Offset.Unspecified
    private var ringJob: Job? = null
    private var scaleJob: Job? = null

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        lastPressPosition = interaction.pressPosition
                        animatePressScale(pressScale)
                        triggerSpecularRing()
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        animatePressScale(1f)
                    }
                }
            }
        }
    }

    private fun animatePressScale(target: Float) {
        scaleJob?.cancel()
        scaleJob = coroutineScope.launch {
            pressScaleAnim.animateTo(
                targetValue = target,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = if (target < 1f) Spring.StiffnessMedium else Spring.StiffnessMediumLow,
                ),
            ) {
                invalidateDraw()
            }
        }
    }

    private fun triggerSpecularRing() {
        ringJob?.cancel()
        ringJob = coroutineScope.launch {
            ringProgressAnim.snapTo(0.06f)
            ringAlphaAnim.snapTo(0.88f)
            invalidateDraw()
            launch {
                ringProgressAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
                ) {
                    invalidateDraw()
                }
            }
            launch {
                ringAlphaAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
                ) {
                    invalidateDraw()
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val currentScale = pressScaleAnim.value
        val ringAlpha = ringAlphaAnim.value
        val ringProgress = ringProgressAnim.value

        if (currentScale != 1f) {
            scale(scaleX = currentScale, scaleY = currentScale, pivot = center) {
                this@draw.drawContent()
            }
        } else {
            drawContent()
        }

        if (ringAlpha > 0.005f && size.width > 0f && size.height > 0f) {
            val origin = if (lastPressPosition != Offset.Unspecified) lastPressPosition else center
            val maxRadius = max(
                hypot(origin.x, origin.y),
                max(
                    hypot(size.width - origin.x, origin.y),
                    max(
                        hypot(origin.x, size.height - origin.y),
                        hypot(size.width - origin.x, size.height - origin.y),
                    ),
                ),
            ).coerceAtLeast(1f)
            val radius = (maxRadius * (0.14f + 0.92f * ringProgress)).coerceAtLeast(1f)
            val strokePx = ringWidthDp.toPx() * (1.25f - 0.55f * ringProgress).coerceAtLeast(0.55f)

            val drawRing: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
                // Soft inner optical glow halo
                drawCircle(
                    brush = Brush.radialGradient(
                        0.00f to Color.Transparent,
                        0.68f to accentColor.copy(alpha = ringAlpha * 0.22f),
                        0.92f to Color.White.copy(alpha = ringAlpha * 0.36f),
                        1.00f to Color.Transparent,
                        center = origin,
                        radius = radius,
                    ),
                    radius = radius,
                    center = origin,
                    blendMode = BlendMode.Screen,
                )
                // Crisp specular refracted ring edge
                drawCircle(
                    brush = Brush.linearGradient(
                        0.0f to Color.White.copy(alpha = ringAlpha * 0.92f),
                        0.5f to accentColor.copy(alpha = ringAlpha * 0.78f),
                        1.0f to Color.White.copy(alpha = ringAlpha * 0.65f),
                        start = Offset(origin.x - radius, origin.y - radius),
                        end = Offset(origin.x + radius, origin.y + radius),
                    ),
                    radius = radius,
                    center = origin,
                    style = Stroke(width = strokePx),
                    blendMode = BlendMode.Screen,
                )
            }

            if (bounded) {
                clipRect { drawRing() }
            } else {
                drawRing()
            }
        }
    }
}

// =================================================================================================
// 4. 120Hz List Row Press Capsule · Single Now-Playing Spotlight · Thumbnail Underglow
// =================================================================================================

/**
 * Zero-blur high-gloss glass capsule lit immediately while a list row is pressed in PRISM SYNTH.
 * Completely no-op when [pressed] is false to keep 120Hz list scrolling untouched.
 */
fun Modifier.prismListRowPressCapsule(
    pressed: Boolean,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    accentColor: Color = Color.Unspecified,
): Modifier {
    if (!pressed) return this
    return composed {
        val tokens = LocalPrismDesignTokens.current
        if (!tokens.isPrismSynth) return@composed this
        val isCrystalCut = tokens.isCrystalCut
        val schemePrimary = MaterialTheme.colorScheme.primary
        val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
            val raw = if (accentColor.isSpecified) accentColor else schemePrimary
            PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
        }
        val disp = tokens.prismDispersionScale.coerceIn(0.75f, 1.40f)
        this.drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val clipShapePath = Path().apply { addOutlineToPath(outline) }
            val strokePx = (if (isCrystalCut) 1.8.dp else 1.15.dp).toPx()
            val innerBevelPx = 0.5.dp.toPx().coerceAtLeast(1f)
            val innerInsetPx = strokePx + 1.0.dp.toPx()
            val topGloss = if (isCrystalCut) {
                val diag = max(size.width, size.height).coerceAtLeast(1f)
                Brush.linearGradient(
                    0.00f to Color.Transparent,
                    0.38f to Color.White.copy(alpha = 0.22f),
                    0.42f to Color.White.copy(alpha = 0.04f),
                    0.48f to Color.Transparent,
                    1.00f to Color.Transparent,
                    start = Offset.Zero,
                    end = Offset(diag, diag),
                )
            } else {
                Brush.verticalGradient(
                    0.00f to Color.White.copy(alpha = (0.16f * disp).coerceAtMost(0.24f)),
                    0.38f to Color.White.copy(alpha = 0.04f),
                    1.00f to Color.Transparent,
                    startY = 0f,
                    endY = size.height.coerceAtLeast(1f),
                )
            }
            val rimAlpha = if (isCrystalCut) PrismShaderGuardrail.crystalPrismRimAlpha(1f, disp) else (0.52f * disp).coerceAtMost(0.72f)
            val rimBrush = Brush.linearGradient(
                0.00f to Color(0xFF28F3FF).copy(alpha = rimAlpha),
                0.35f to Color.White.copy(alpha = (rimAlpha * 1.04f).coerceAtMost(0.84f)),
                0.68f to resolvedAccent.copy(alpha = (rimAlpha * 0.92f).coerceAtMost(0.80f)),
                1.00f to Color(0xFFB388FF).copy(alpha = (rimAlpha * 0.88f).coerceAtMost(0.78f)),
                start = Offset.Zero,
                end = Offset(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f)),
            )
            val innerBevelBrush = Brush.linearGradient(
                0.0f to Color.White.copy(alpha = 0.54f),
                1.0f to Color.White.copy(alpha = 0.22f),
                start = Offset.Zero,
                end = Offset(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f)),
            )
            onDrawWithContent {
                clipPath(clipShapePath) {
                    if (isCrystalCut) {
                        drawRect(color = Color.Black.copy(alpha = PrismShaderGuardrail.crystalClearDarkAlpha(active = true, pressed = true)))
                        drawRect(color = Color.White.copy(alpha = PrismShaderGuardrail.crystalClearWhiteWashAlpha(active = true, pressed = true)))
                    } else {
                        drawRect(color = tokens.obsidianBaseColor.copy(alpha = 0.44f))
                    }
                    drawRect(brush = topGloss)
                    if (isCrystalCut && size.width > innerInsetPx * 2.5f && size.height > innerInsetPx * 2.5f) {
                        val sx = ((size.width - innerInsetPx * 2f) / size.width).coerceIn(0.62f, 0.99f)
                        val sy = ((size.height - innerInsetPx * 2f) / size.height).coerceIn(0.62f, 0.99f)
                        scale(scaleX = sx, scaleY = sy, pivot = center) {
                            drawOutline(outline = outline, brush = innerBevelBrush, style = Stroke(width = innerBevelPx))
                        }
                    }
                }
                drawContent()
                drawOutline(outline = outline, brush = rimBrush, style = Stroke(width = strokePx))
            }
        }
    }
}

/**
 * Zero-allocation draw-phase dark drop shadow behind white icons when `PRISM_SYNTH` Cut Crystal
 * mode (`isCrystalCut == true`) is active, keeping icons razor-sharp over bright scrolling media.
 */
fun Modifier.crystalReadabilityIconShadow(): Modifier = composed {
    val isCrystal = LocalPrismDesignTokens.current.isCrystalCut || CustomLiquidGlass.isCrystalTone()
    if (!isCrystal) return@composed this
    this.drawWithCache {
        val radius = (max(size.width, size.height) * 0.72f).coerceAtLeast(1f)
        val shadowCenter = Offset(size.width * 0.5f, size.height * 0.5f + 1.dp.toPx())
        val shadowBrush = Brush.radialGradient(
            0.00f to Color.Black.copy(alpha = 0.50f),
            0.54f to Color.Black.copy(alpha = 0.24f),
            1.00f to Color.Transparent,
            center = shadowCenter,
            radius = radius,
        )
        onDrawBehind {
            drawCircle(
                brush = shadowBrush,
                radius = radius,
                center = shadowCenter,
            )
        }
    }
}

/**
 * Spotlight treatment reserved EXCLUSIVELY for the single currently playing row in a list/queue:
 * - Floating high-gloss obsidian prism glass capsule (`ChromaticPrismOverlay`)
 * - Left `2.dp` luminous optical filament bar (`Transparent -> Accent -> White -> Accent -> Transparent`)
 */
fun Modifier.prismNowPlayingSpotlight(
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    accentColor: Color = Color.Unspecified,
): Modifier = composed {
    val tokens = LocalPrismDesignTokens.current
    if (!tokens.isPrismSynth) return@composed this
    val schemePrimary = MaterialTheme.colorScheme.primary
    val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
        val raw = if (accentColor.isSpecified) accentColor else schemePrimary
        PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
    }
    val disp = tokens.prismDispersionScale.coerceIn(0.75f, 1.45f)
    this
        .chromaticPrismOverlay(
            shape = shape,
            accentColor = resolvedAccent,
            active = true,
            rimWidth = 1.4.dp,
            obsidianAlpha = 0.54f,
        )
        .drawWithCache {
            val filamentW = 2.4.dp.toPx()
            val barH = (size.height * 0.48f).coerceIn(14.dp.toPx(), size.height * 0.50f)
            val startY = (size.height - barH) * 0.5f
            val endY = startY + barH
            val capR = filamentW * 0.5f
            val centerX = 3.5.dp.toPx() + capR
            val centerY = size.height * 0.5f
            // 앨범 강조색 60% + 시안 프리즘 40% 블렌딩으로 따뜻한 커버와 홈 미니 플레이어 바 색감 통일
            val blendedPrism = lerp(resolvedAccent, Color(0xFF28F3FF), 0.40f)
            val filamentBrush = Brush.verticalGradient(
                0.00f to blendedPrism.copy(alpha = (0.76f * disp).coerceIn(0.45f, 0.92f)),
                0.35f to Color.White.copy(alpha = (0.94f * disp).coerceIn(0.75f, 1.0f)),
                0.65f to resolvedAccent.copy(alpha = (0.92f * disp).coerceIn(0.68f, 1.0f)),
                1.00f to blendedPrism.copy(alpha = (0.78f * disp).coerceIn(0.48f, 0.94f)),
                startY = startY,
                endY = endY,
            )
            val glowRadius = (barH * 0.68f).coerceAtLeast(14.dp.toPx())
            val glowBrush = Brush.radialGradient(
                0.0f to resolvedAccent.copy(alpha = (0.34f * disp).coerceAtMost(0.50f)),
                0.55f to blendedPrism.copy(alpha = (0.16f * disp).coerceAtMost(0.26f)),
                1.0f to Color.Transparent,
                center = Offset(centerX, centerY),
                radius = glowRadius,
            )
            onDrawWithContent {
                drawContent()
                if (size.width > 12f && size.height > 12f) {
                    drawCircle(
                        brush = glowBrush,
                        radius = glowRadius,
                        center = Offset(centerX, centerY),
                        blendMode = BlendMode.Screen,
                    )
                    drawLine(
                        brush = filamentBrush,
                        start = Offset(centerX, (startY + capR).coerceAtMost(centerY)),
                        end = Offset(centerX, (endY - capR).coerceAtLeast(centerY)),
                        strokeWidth = filamentW,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
}

/**
 * Full-power radial color underglow reserved EXCLUSIVELY for the 1 currently playing row's thumbnail.
 */
fun Modifier.prismThumbnailUnderglow(
    accentColor: Color = Color.Unspecified,
): Modifier = composed {
    val tokens = LocalPrismDesignTokens.current
    if (!tokens.isPrismSynth) return@composed this
    val schemePrimary = MaterialTheme.colorScheme.primary
    val resolvedAccent = remember(accentColor, schemePrimary, tokens.intensityLevel) {
        val raw = if (accentColor.isSpecified) accentColor else schemePrimary
        PrismSynthPalette.clampFiberAccentColor(raw, intensityLevel = tokens.intensityLevel)
    }
    val glowGain = tokens.auraGlowScale.coerceIn(0.75f, 1.45f)
    this.drawBehind {
        if (size.width <= 1f || size.height <= 1f) return@drawBehind
        val radius = max(size.width, size.height) * 0.96f
        val glowBrush = Brush.radialGradient(
            0.00f to resolvedAccent.copy(alpha = (0.58f * glowGain).coerceAtMost(0.80f)),
            0.46f to Color(0xFF28F3FF).copy(alpha = (0.28f * glowGain).coerceAtMost(0.42f)),
            0.78f to Color(0xFFFF4FD8).copy(alpha = (0.12f * glowGain).coerceAtMost(0.22f)),
            1.00f to Color.Transparent,
            center = center,
            radius = radius,
        )
        drawCircle(
            brush = glowBrush,
            radius = radius,
            center = center,
            blendMode = BlendMode.Screen,
        )
    }
}

