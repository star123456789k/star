package com.prism.music.custom

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared physics engine for Prism's sliding liquid-glass capsule indicators.
 *
 * Scope:
 * - Bottom floating / minimal navigation bar active glass capsule.
 * - Segmented tab / switcher controls sharing a single sliding indicator.
 * - Standalone / single pill buttons must NOT use horizontal stretch; use
 *   [BUTTON_PRESS_SCALE] (`0.95f`) press spring only.
 *
 * Performance:
 * - Animated X position, width, and droplet stretch are read exclusively inside
 *   `layout { ... }`, `offset { ... }`, and `graphicsLayer { ... }` lambdas so
 *   surrounding composables incur zero recompositions per animation frame.
 */
object LiquidCapsuleMotion {
    const val MAX_STRETCH_X: Float = 1.08f
    const val MIN_SQUASH_Y: Float = 0.95f
    const val BUTTON_PRESS_SCALE: Float = 0.95f

    private const val REST_EPSILON_PX: Float = 0.5f

    fun capsuleSpringSpec(): SpringSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioLowBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    /**
     * Computes horizontal liquid stretch (`scaleX` in `1.0f..1.08f`) and subtle
     * vertical squash (`scaleY` in `0.95f..1.0f`) from the remaining travel gap
     * between [currentX] and [targetX]. Restores cleanly to `(1f, 1f)` at rest
     * or when [reduceMotion] is enabled.
     */
    fun computeDropletScale(
        currentX: Float,
        targetX: Float,
        capsuleWidthPx: Float,
        reduceMotion: Boolean = false
    ): Pair<Float, Float> {
        if (reduceMotion || capsuleWidthPx <= 1f) return 1f to 1f
        val distance = abs(targetX - currentX)
        if (distance <= REST_EPSILON_PX) return 1f to 1f

        val normalized = (distance / capsuleWidthPx).coerceIn(0f, 1f)
        val factor = sin(normalized * (PI / 2.0)).toFloat().coerceIn(0f, 1f)
        val scaleX = (1f + (MAX_STRETCH_X - 1f) * factor).coerceIn(1f, MAX_STRETCH_X)
        val scaleY = (1f - (1f - MIN_SQUASH_Y) * factor).coerceIn(MIN_SQUASH_Y, 1f)
        return scaleX to scaleY
    }

    /**
     * Computes momentary chromatic prism dispersion afterimage intensity (`0f..1f`)
     * and signed travel direction (`-1f` moving left, `+1f` moving right, `0f` at rest)
     * while the sliding glass capsule travels between tabs.
     */
    fun computeTravelDispersion(
        currentX: Float,
        targetX: Float,
        capsuleWidthPx: Float,
        reduceMotion: Boolean = false,
    ): Pair<Float, Float> {
        if (reduceMotion || capsuleWidthPx <= 1f) return 0f to 0f
        val delta = targetX - currentX
        val distance = abs(delta)
        if (distance <= REST_EPSILON_PX) return 0f to 0f
        val normalized = (distance / (capsuleWidthPx * 0.85f)).coerceIn(0f, 1f)
        val intensity = sin(normalized * (PI / 2.0)).toFloat().coerceIn(0f, 1f)
        val direction = if (delta >= 0f) 1f else -1f
        return intensity to direction
    }

    /**
     * Resolves `(childWidth, childHeight, layoutWidth, layoutHeight)` for the sliding
     * capsule under arbitrary parent constraints (including `matchParentSize()` fixed
     * constraints) so Compose never applies a silent centering `apparentToRealOffset`.
     */
    internal fun computeCapsuleLayoutDimensions(
        constraints: Constraints,
        hasPlaced: Boolean,
        animatedWidthPx: Float,
    ): IntArray {
        val childWidth = if (hasPlaced) {
            animatedWidthPx.roundToInt().coerceIn(0, constraints.maxWidth)
        } else {
            0
        }
        val childHeight = (if (constraints.hasBoundedHeight) {
            constraints.maxHeight
        } else {
            constraints.minHeight
        }).coerceAtLeast(0)
        val layoutWidth = constraints.constrainWidth(childWidth)
        val layoutHeight = constraints.constrainHeight(childHeight)
        return intArrayOf(childWidth, childHeight, layoutWidth, layoutHeight)
    }
}

internal data class TabSlotBounds(
    val xPx: Float,
    val widthPx: Float
)

@Stable
class LiquidCapsuleState {
    private val slotBounds = HashMap<Int, TabSlotBounds>()
    private val slotCoords = HashMap<Int, LayoutCoordinates>()
    private var containerCoords: LayoutCoordinates? = null

    internal val offsetX: Animatable<Float, AnimationVector1D> = Animatable(0f)
    internal val widthPx: Animatable<Float, AnimationVector1D> = Animatable(0f)

    // Read ONLY inside graphicsLayer { ... } (never in composition).
    internal var targetX: Float by mutableFloatStateOf(0f)
    internal var hasPlaced: Boolean by mutableStateOf(false)

    // Incremented only when measured slot geometry actually changes (> 0.5px).
    internal var measuredVersion: Int by mutableIntStateOf(0)
    internal var lastAnimatedIndex: Int = -1

    internal fun reportContainer(coords: LayoutCoordinates) {
        if (!coords.isAttached) return
        containerCoords = coords
        var changed = false
        for ((index, childCoords) in slotCoords) {
            if (childCoords.isAttached && updateBounds(index, childCoords)) {
                changed = true
            }
        }
        if (changed) measuredVersion++
    }

    internal fun reportSlot(index: Int, coords: LayoutCoordinates) {
        if (!coords.isAttached) return
        slotCoords[index] = coords
        if (updateBounds(index, coords)) {
            measuredVersion++
        }
    }

    internal fun boundsFor(index: Int): TabSlotBounds? = slotBounds[index]

    private fun updateBounds(index: Int, coords: LayoutCoordinates): Boolean {
        val parent = containerCoords
        val x = if (parent != null && parent.isAttached) {
            runCatching { parent.localPositionOf(coords, Offset.Zero).x }
                .getOrElse { coords.positionInParent().x }
        } else {
            coords.positionInParent().x
        }
        val w = coords.size.width.toFloat()
        if (w <= 0f) return false

        val prev = slotBounds[index]
        if (prev != null && abs(prev.xPx - x) <= 0.5f && abs(prev.widthPx - w) <= 0.5f) {
            return false
        }
        slotBounds[index] = TabSlotBounds(xPx = x, widthPx = w)
        return true
    }
}

@Composable
fun rememberLiquidCapsuleState(
    selectedIndex: Int,
    slotCount: Int,
    reduceMotion: Boolean
): LiquidCapsuleState {
    val state = remember(slotCount) { LiquidCapsuleState() }
    val spec = remember { LiquidCapsuleMotion.capsuleSpringSpec() }

    LaunchedEffect(selectedIndex, state.measuredVersion, reduceMotion) {
        if (selectedIndex !in 0 until slotCount) return@LaunchedEffect
        val target = state.boundsFor(selectedIndex) ?: return@LaunchedEffect

        val isInitialPlacement = !state.hasPlaced || state.lastAnimatedIndex < 0
        val selectionChanged = selectedIndex != state.lastAnimatedIndex
        val shouldSnap = reduceMotion ||
            isInitialPlacement ||
            (!selectionChanged && !state.offsetX.isRunning && !state.widthPx.isRunning)

        state.lastAnimatedIndex = selectedIndex

        if (shouldSnap) {
            state.targetX = target.xPx
            state.offsetX.snapTo(target.xPx)
            state.widthPx.snapTo(target.widthPx)
            state.hasPlaced = true
        } else {
            state.targetX = target.xPx
            state.hasPlaced = true
            launch { state.offsetX.animateTo(target.xPx, spec) }
            launch { state.widthPx.animateTo(target.widthPx, spec) }
        }
    }

    return state
}

/** Marks the shared coordinate container holding both the sliding capsule and tab slots. */
fun Modifier.liquidCapsuleContainer(state: LiquidCapsuleState): Modifier =
    this.onGloballyPositioned { coords ->
        state.reportContainer(coords)
    }

/** Registers a tab / segment item's real X position and width with [state]. */
fun Modifier.liquidCapsuleSlot(state: LiquidCapsuleState, index: Int): Modifier =
    this.onGloballyPositioned { coords ->
        state.reportSlot(index, coords)
    }

/**
 * Positions, sizes, and applies liquid-droplet stretch to the shared sliding glass
 * capsule strictly inside layout, placement, and draw phases (zero recompositions).
 */
fun Modifier.liquidSlidingCapsule(
    state: LiquidCapsuleState,
    reduceMotion: Boolean,
    alphaProvider: () -> Float = { 1f }
): Modifier = this
    .layout { measurable, constraints ->
        val dims = LiquidCapsuleMotion.computeCapsuleLayoutDimensions(
            constraints = constraints,
            hasPlaced = state.hasPlaced,
            animatedWidthPx = state.widthPx.value,
        )
        val placeable = measurable.measure(
            Constraints.fixed(
                width = dims[0],
                height = dims[1],
            )
        )
        layout(dims[2], dims[3]) {
            placeable.place(state.offsetX.value.roundToInt(), 0)
        }
    }
    .graphicsLayer {
        val visibleAlpha = if (state.hasPlaced) alphaProvider().coerceIn(0f, 1f) else 0f
        alpha = visibleAlpha
        if (visibleAlpha > 0.001f) {
            val (sx, sy) = LiquidCapsuleMotion.computeDropletScale(
                currentX = state.offsetX.value,
                targetX = state.targetX,
                capsuleWidthPx = state.widthPx.value,
                reduceMotion = reduceMotion
            )
            scaleX = sx
            scaleY = sy
            transformOrigin = TransformOrigin.Center
        } else {
            scaleX = 1f
            scaleY = 1f
        }
    }

/**
 * Draw-phase-only momentary chromatic prism dispersion afterimage on the sliding glass
 * capsule's leading/trailing lens edges while traveling between tabs in PRISM SYNTH.
 * Completely vanishes at rest and incurs zero recompositions.
 */
fun Modifier.prismCapsuleTravelDispersion(
    state: LiquidCapsuleState,
    shape: Shape,
    reduceMotion: Boolean = false,
): Modifier = composed {
    val tokens = LocalPrismDesignTokens.current
    if (!tokens.isPrismSynth || reduceMotion) return@composed this
    val dispScale = tokens.prismDispersionScale.coerceIn(0.75f, 1.45f)
    this.drawWithContent {
        drawContent()
        if (!state.hasPlaced || size.width <= 2f || size.height <= 2f) return@drawWithContent
        val (intensity, dir) = LiquidCapsuleMotion.computeTravelDispersion(
            currentX = state.offsetX.value,
            targetX = state.targetX,
            capsuleWidthPx = state.widthPx.value,
            reduceMotion = reduceMotion,
        )
        if (intensity <= 0.02f) return@drawWithContent
        val outline = shape.createOutline(size, layoutDirection, this)
        val a = (intensity * 0.72f * dispScale).coerceIn(0f, 0.92f)
        val leadingColor = Color(0xFF28F3FF)
        val trailingColor = Color(0xFFFF4FD8)
        val leftColor = if (dir >= 0f) trailingColor else leadingColor
        val rightColor = if (dir >= 0f) leadingColor else trailingColor
        val afterimageRim = Brush.horizontalGradient(
            0.00f to leftColor.copy(alpha = a),
            0.26f to leftColor.copy(alpha = a * 0.25f),
            0.50f to Color.White.copy(alpha = a * 0.35f),
            0.74f to rightColor.copy(alpha = a * 0.25f),
            1.00f to rightColor.copy(alpha = a),
            startX = 0f,
            endX = size.width,
        )
        drawOutline(
            outline = outline,
            brush = afterimageRim,
            style = Stroke(width = (1.8f + 1.2f * intensity).dp.toPx()),
            blendMode = BlendMode.Screen,
        )
    }
}

