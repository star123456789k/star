package com.prism.music.custom

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draw-phase-only holder for normalized device tilt (`x`, `y` in `-1f..1f`).
 *
 * Performance invariant:
 * - Provided once via [LocalGlassTiltState] (`staticCompositionLocalOf`).
 * - Composables MUST NEVER call [currentTilt] during Composition; only read it
 *   inside `drawWithContent` / `drawBehind` / `graphicsLayer` so sensor updates
 *   incur strictly ZERO recompositions across the UI tree.
 */
@Stable
class GlassTiltState {
    private var _tilt by mutableStateOf(Offset.Zero)

    /** Read strictly inside draw/layer lambdas (never during composition). */
    fun currentTilt(): Offset = _tilt

    internal fun update(offset: Offset) {
        val cur = _tilt
        if (abs(offset.x - cur.x) < 0.002f && abs(offset.y - cur.y) < 0.002f) return
        _tilt = offset
    }

    internal fun resetToStatic() {
        if (_tilt != Offset.Zero) _tilt = Offset.Zero
    }
}

val LocalGlassTiltState = staticCompositionLocalOf { GlassTiltState() }

/**
 * Gimbal-lock-free relative tilt filter with exponential low-pass smoothing and
 * micro-tremor deadzone.
 *
 * - Anchors on the device orientation at screen entry / resume rather than
 *   absolute world angles, so viewing the phone while lying down or reclined
 *   still centers the specular highlight naturally.
 * - Supports both 3x3 rotation matrices (`TYPE_ROTATION_VECTOR`) and 3-axis
 *   gravity vectors (`TYPE_GRAVITY` fallback).
 */
class GlassTiltFilter(
    private val smoothingAlpha: Float = DEFAULT_SMOOTHING_ALPHA,
    private val maxTiltSin: Float = DEFAULT_MAX_TILT_SIN,
    private val tremorDeadzone: Float = DEFAULT_TREMOR_DEADZONE,
) {
    private val baseMatrix = FloatArray(9)
    private var hasRotationAnchor = false

    private var baseGx = 0f
    private var baseGy = 0f
    private var baseGz = 0f
    private var hasGravityAnchor = false

    private var smoothedX = 0f
    private var smoothedY = 0f

    fun current(): Offset = Offset(smoothedX, smoothedY)

    fun resetAnchor(snapToZero: Boolean = false) {
        hasRotationAnchor = false
        hasGravityAnchor = false
        if (snapToZero) {
            smoothedX = 0f
            smoothedY = 0f
        }
    }

    /**
     * Processes a 3x3 row-major rotation matrix from `SensorManager.getRotationMatrixFromVector`.
     * Projects the current screen normal onto the baseline device X/Y axes (`R_base^T * R_curr`),
     * avoiding Euler gimbal lock at any posture (including flat or upside-down).
     */
    fun onRotationMatrix(matrix: FloatArray, displayRotation: Int = Surface.ROTATION_0): Offset {
        if (matrix.size < 9) return current()
        if (!hasRotationAnchor) {
            for (i in 0 until 9) baseMatrix[i] = matrix[i]
            hasRotationAnchor = true
            return current()
        }
        // Baseline device +X = col 0 of R_base, +Y = col 1 of R_base; current screen normal (+Z) = col 2 of R_curr.
        val c2x = matrix[2]
        val c2y = matrix[5]
        val c2z = matrix[8]
        val relX = baseMatrix[0] * c2x + baseMatrix[3] * c2y + baseMatrix[6] * c2z
        val relY = baseMatrix[1] * c2x + baseMatrix[4] * c2y + baseMatrix[7] * c2z
        val (rx, ry) = remapForDisplayRotation(relX, relY, displayRotation)
        return filterRelative(rx, ry)
    }

    /**
     * Fallback processor for `Sensor.TYPE_GRAVITY` devices without a rotation-vector sensor.
     * Uses tangent cross-projection for pitch so vertical, angled, and flat postures all
     * yield linear `sin(delta)` response without discontinuity.
     */
    fun onGravityVector(
        gx: Float,
        gy: Float,
        gz: Float,
        displayRotation: Int = Surface.ROTATION_0,
    ): Offset {
        val mag = sqrt(gx * gx + gy * gy + gz * gz)
        if (mag < 1e-4f) return current()
        val nx = gx / mag
        val ny = gy / mag
        val nz = gz / mag
        if (!hasGravityAnchor) {
            baseGx = nx
            baseGy = ny
            baseGz = nz
            hasGravityAnchor = true
            return current()
        }
        val relX = nx - baseGx
        val relY = ny * baseGz - nz * baseGy
        val (rx, ry) = remapForDisplayRotation(relX, relY, displayRotation)
        return filterRelative(rx, ry)
    }

    private fun remapForDisplayRotation(x: Float, y: Float, displayRotation: Int): Pair<Float, Float> =
        when (displayRotation) {
            Surface.ROTATION_90 -> -y to x
            Surface.ROTATION_180 -> -x to -y
            Surface.ROTATION_270 -> y to -x
            else -> x to y
        }

    private fun filterRelative(relX: Float, relY: Float): Offset {
        val normX = (relX / maxTiltSin).coerceIn(-1f, 1f)
        val normY = (relY / maxTiltSin).coerceIn(-1f, 1f)
        val targetX = applyDeadzone(normX)
        val targetY = applyDeadzone(normY)

        smoothedX += (targetX - smoothedX) * smoothingAlpha
        smoothedY += (targetY - smoothedY) * smoothingAlpha

        if (targetX == 0f && abs(smoothedX) < 0.001f) smoothedX = 0f
        if (targetY == 0f && abs(smoothedY) < 0.001f) smoothedY = 0f
        return Offset(smoothedX.coerceIn(-1f, 1f), smoothedY.coerceIn(-1f, 1f))
    }

    private fun applyDeadzone(value: Float): Float {
        val mag = abs(value)
        if (mag <= tremorDeadzone) return 0f
        val rescaled = ((mag - tremorDeadzone) / (1f - tremorDeadzone)).coerceIn(0f, 1f)
        return if (value < 0f) -rescaled else rescaled
    }

    companion object {
        const val DEFAULT_SMOOTHING_ALPHA = 0.18f
        const val DEFAULT_MAX_TILT_SIN = 0.30f // ~17.5 deg relative tilt -> full deflection
        const val DEFAULT_TREMOR_DEADZONE = 0.018f
    }
}

/**
 * Pure optical & policy helpers for Prism's tilt-driven liquid glass specular reflection
 * and 3D holographic foil album cover.
 */
object GlassTiltReflection {
    private const val STATIC_EPSILON = 0.001f

    // 3D Holographic Foil Card constants for main player album cover
    const val COVER_MAX_TILT_DEG = 12f
    const val COVER_CAMERA_DISTANCE_MULTIPLIER = 9f
    const val COVER_TILT_SENSITIVITY = 2.6f
    const val COVER_FOIL_SWEEP_MIN = -0.40f
    const val COVER_FOIL_SWEEP_MAX = 1.40f
    const val COVER_FOIL_ALPHA_MIN = 0.10f
    const val COVER_FOIL_ALPHA_MAX = 0.18f
    const val COVER_SPOTLIGHT_MAX_ALPHA = 0.15f

    data class GlassTiltSheen(
        val sweepFrac: Float,
        val sheenAlpha: Float,
        val rimBoostAlpha: Float,
    )

    data class CoverSpotlightGlare(
        val center: Offset,
        val radius: Float,
        val centerAlpha: Float,
    )

    fun hasSupportedSensor(context: Context): Boolean {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return false
        return sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null ||
            sm.getDefaultSensor(Sensor.TYPE_GRAVITY) != null
    }

    fun resolvePreferredSensor(sensorManager: SensorManager?): Sensor? {
        if (sensorManager == null) return null
        return sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
    }

    fun shouldEnableTiltReflection(
        toggleEnabled: Boolean,
        glassEnabled: Boolean,
        performanceMode: Boolean,
        performancePaused: Boolean,
        reduceMotion: Boolean,
        hasSensor: Boolean,
    ): Boolean = toggleEnabled &&
        glassEnabled &&
        !performanceMode &&
        !performancePaused &&
        !reduceMotion &&
        hasSensor

    fun isStatic(tilt: Offset): Boolean =
        abs(tilt.x) < STATIC_EPSILON && abs(tilt.y) < STATIC_EPSILON

    /**
     * Computes 3D stereoscopic cover rotation angles `(rotationX, rotationY)` in degrees,
     * amplified by [sensitivity] (`2.6x` default) and clamped strictly within `±[maxDegrees]`
     * (`±12f` default). Returns `(0f, 0f)` at rest or when disabled/backgrounded.
     */
    fun computeCoverTiltAngles(
        tilt: Offset,
        weight: Float = 1f,
        maxDegrees: Float = COVER_MAX_TILT_DEG,
        sensitivity: Float = COVER_TILT_SENSITIVITY,
    ): Pair<Float, Float> {
        val w = weight.coerceIn(0f, 1f)
        if (w <= STATIC_EPSILON || isStatic(tilt)) return 0f to 0f
        val bx = (tilt.x * sensitivity).coerceIn(-1f, 1f)
        val by = (tilt.y * sensitivity).coerceIn(-1f, 1f)
        val rotX = (-by * maxDegrees * w).coerceIn(-maxDegrees, maxDegrees)
        val rotY = (bx * maxDegrees * w).coerceIn(-maxDegrees, maxDegrees)
        return rotX to rotY
    }

    /**
     * Computes end-to-end diagonal sweep position (`-0.40f..1.40f`, i.e. `-40% ~ 140%`) and
     * ColorDodge foil opacity (`0.28f..0.42f` at active tilt, modulated by [intensityScale])
     * for the 3D holographic rainbow foil layer on the album cover.
     */
    fun computeCoverHolographicSweep(
        tilt: Offset,
        visibility: Float = 1f,
        intensityScale: Float = 1f,
        sensitivity: Float = COVER_TILT_SENSITIVITY,
    ): Pair<Float, Float> {
        val vis = visibility.coerceIn(0f, 1f)
        if (vis <= 0.01f || isStatic(tilt)) return 0.5f to 0f
        val bx = (tilt.x * sensitivity).coerceIn(-1f, 1f)
        val by = (tilt.y * sensitivity).coerceIn(-1f, 1f)
        val magnitude = hypot(bx, by).coerceIn(0f, 1f)
        if (magnitude < 0.03f) return 0.5f to 0f
        val diagonal = (bx * 0.84f + by * 0.54f).coerceIn(-1f, 1f)
        val centerFrac = (0.5f + diagonal * 0.90f).coerceIn(COVER_FOIL_SWEEP_MIN, COVER_FOIL_SWEEP_MAX)
        val ramp = ((magnitude - 0.03f) / 0.22f).coerceIn(0f, 1f)
        val smooth = ramp * ramp * (3f - 2f * ramp)
        val intensityNorm = ((intensityScale - 0.5f) / 0.9f).coerceIn(0f, 1f)
        val peakAlpha = COVER_FOIL_ALPHA_MIN + (COVER_FOIL_ALPHA_MAX - COVER_FOIL_ALPHA_MIN) * intensityNorm
        val alpha = (smooth * peakAlpha * vis).coerceIn(0f, COVER_FOIL_ALPHA_MAX)
        return centerFrac to alpha
    }

    /**
     * Computes the moving white circular spotlight glare (`White 45% -> 0%`) that tracks the
     * tilt vector across the album cover like an overhead light source reflecting on foil.
     */
    fun computeCoverSpotlightGlare(
        width: Float,
        height: Float,
        tilt: Offset,
        visibility: Float = 1f,
        intensityScale: Float = 1f,
        sensitivity: Float = COVER_TILT_SENSITIVITY,
    ): CoverSpotlightGlare {
        val vis = visibility.coerceIn(0f, 1f)
        val radius = (kotlin.math.min(width, height) * 0.78f).coerceAtLeast(1f)
        if (width <= 0f || height <= 0f || vis <= 0.01f || isStatic(tilt)) {
            return CoverSpotlightGlare(Offset(width * 0.5f, height * 0.5f), radius, 0f)
        }
        val bx = (tilt.x * sensitivity).coerceIn(-1f, 1f)
        val by = (tilt.y * sensitivity).coerceIn(-1f, 1f)
        val magnitude = hypot(bx, by).coerceIn(0f, 1f)
        if (magnitude < 0.03f) {
            return CoverSpotlightGlare(Offset(width * 0.5f, height * 0.5f), radius, 0f)
        }
        val gx = (0.5f + bx * 0.68f).coerceIn(-0.20f, 1.20f)
        val gy = (0.5f + by * 0.68f).coerceIn(-0.20f, 1.20f)
        val ramp = ((magnitude - 0.03f) / 0.26f).coerceIn(0f, 1f)
        val smooth = ramp * ramp * (3f - 2f * ramp)
        val intensityFactor = intensityScale.coerceIn(0.65f, 1.25f)
        val centerAlpha = (COVER_SPOTLIGHT_MAX_ALPHA * smooth * intensityFactor * vis)
            .coerceIn(0f, COVER_SPOTLIGHT_MAX_ALPHA)
        return CoverSpotlightGlare(
            center = Offset(width * gx, height * gy),
            radius = radius,
            centerAlpha = centerAlpha,
        )
    }

    /**
     * Computes tilt-reactive diagonal specular sheen and facing-edge rim boost for all
     * Liquid Glass cards, pills, navigation bars, and sheets. Returns zero alpha at rest.
     */
    fun computeGlassTiltSheen(
        tilt: Offset,
        intensityScale: Float = 1f,
        dark: Boolean = true,
    ): GlassTiltSheen {
        if (isStatic(tilt)) return GlassTiltSheen(0.5f, 0f, 0f)
        val tx = tilt.x.coerceIn(-1f, 1f)
        val ty = tilt.y.coerceIn(-1f, 1f)
        val magnitude = hypot(tx, ty).coerceIn(0f, 1f)
        if (magnitude < 0.025f) return GlassTiltSheen(0.5f, 0f, 0f)
        val diagonal = (tx * 0.98f + ty * 0.56f).coerceIn(-1.25f, 1.25f)
        val sweepFrac = (0.5f + diagonal * 0.82f).coerceIn(-0.45f, 1.45f)
        val ramp = ((magnitude - 0.025f) / 0.34f).coerceIn(0f, 1f)
        val smooth = ramp * ramp * (3f - 2f * ramp)
        val s = intensityScale.coerceIn(0.6f, 1.35f)
        val maxSheen = if (dark) 0.21f else 0.32f
        val maxRimBoost = if (dark) 0.30f else 0.40f
        return GlassTiltSheen(
            sweepFrac = sweepFrac,
            sheenAlpha = (smooth * maxSheen * s).coerceIn(0f, maxSheen * 1.12f),
            rimBoostAlpha = (smooth * maxRimBoost * s).coerceIn(0f, maxRimBoost * 1.12f),
        )
    }

    /**
     * Computes dynamic specular rim linear-gradient start/end endpoints for a surface
     * of `[width] x [height]`. When [tilt] is zero, returns the exact static top-left
     * to bottom-right endpoints (`(0, 0) -> (width, height)`).
     */
    fun computeSpecularGradientEndpoints(
        width: Float,
        height: Float,
        tilt: Offset,
    ): Pair<Offset, Offset> {
        if (width <= 0f || height <= 0f || isStatic(tilt)) {
            return Offset.Zero to Offset(width, height)
        }
        val tx = tilt.x.coerceIn(-1f, 1f)
        val ty = tilt.y.coerceIn(-1f, 1f)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val halfDiag = hypot(width, height) * 0.5f
        val baseAngle = atan2(height, width)
        val deltaAngle = (tx * 2.15f + ty * 1.15f).coerceIn(-2.55f, 2.55f)
        val angle = baseAngle + deltaAngle
        val dx = cos(angle) * halfDiag
        val dy = sin(angle) * halfDiag
        val shiftX = tx * width * 0.42f
        val shiftY = ty * height * 0.34f
        return Offset(cx - dx + shiftX, cy - dy + shiftY) to Offset(cx + dx + shiftX, cy + dy + shiftY)
    }

    /**
     * Computes the convex top-edge lens highlight center shifted smoothly by [tilt].
     */
    fun computeLensHighlightCenter(
        width: Float,
        height: Float,
        tilt: Offset,
        baseXFrac: Float = 0.18f,
        baseYFrac: Float = 0.10f,
    ): Offset {
        if (isStatic(tilt)) {
            return Offset(width * baseXFrac, height * baseYFrac)
        }
        val tx = tilt.x.coerceIn(-1f, 1f)
        val ty = tilt.y.coerceIn(-1f, 1f)
        val xFrac = (baseXFrac + tx * 0.86f).coerceIn(-0.08f, 1.08f)
        val yFrac = (baseYFrac + ty * 0.58f).coerceIn(-0.05f, 0.92f)
        return Offset(width * xFrac, height * yFrac)
    }
}

/**
 * Lifecycle-aware sensor driver attached once at the app root.
 *
 * - Registers `TYPE_ROTATION_VECTOR` (or `TYPE_GRAVITY` fallback) at `SENSOR_DELAY_UI`
 *   only when [enabled] is true and the lifecycle is resumed.
 * - Immediately calls `unregisterListener` on `ON_PAUSE` / dispose (screen off or
 *   backgrounded) to eliminate background battery drain.
 * - Re-anchors the baseline tilt whenever [anchorResetKey] changes (screen navigation
 *   or opening/closing the full player).
 */
@Composable
fun GlassTiltSensorDriver(
    state: GlassTiltState,
    enabled: Boolean,
    anchorResetKey: Any? = null,
) {
    val context = LocalContext.current
    val sensorManager = remember(context) {
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    }
    val sensor = remember(sensorManager) {
        GlassTiltReflection.resolvePreferredSensor(sensorManager)
    }
    // 50Hz SENSOR_DELAY_GAME에서 미세 떨림 없이 실크처럼 따라오도록 저역통과 알파를 0.14로 미세 조율
    val filter = remember { GlassTiltFilter(smoothingAlpha = 0.14f) }

    LaunchedEffect(anchorResetKey, enabled) {
        if (enabled) {
            filter.resetAnchor(snapToZero = false)
        } else {
            filter.resetAnchor(snapToZero = true)
            state.resetToStatic()
        }
    }

    LifecycleResumeEffect(enabled, sensorManager, sensor) {
        if (!enabled || sensorManager == null || sensor == null) {
            filter.resetAnchor(snapToZero = true)
            state.resetToStatic()
            return@LifecycleResumeEffect onPauseOrDispose {
                state.resetToStatic()
            }
        }

        filter.resetAnchor(snapToZero = true)
        state.resetToStatic()

        val rotationMatrix = FloatArray(9)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rotation = currentDisplayRotation(context)
                val smoothed = when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                        filter.onRotationMatrix(rotationMatrix, rotation)
                    }
                    Sensor.TYPE_GRAVITY -> {
                        if (event.values.size >= 3) {
                            filter.onGravityVector(event.values[0], event.values[1], event.values[2], rotation)
                        } else {
                            filter.current()
                        }
                    }
                    else -> filter.current()
                }
                state.update(smoothed)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        val registered = runCatching {
            sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        }.getOrDefault(false)

        if (!registered) {
            state.resetToStatic()
        }

        onPauseOrDispose {
            runCatching { sensorManager.unregisterListener(listener) }
            filter.resetAnchor(snapToZero = true)
            state.resetToStatic()
        }
    }
}

private fun currentDisplayRotation(context: Context): Int = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.display?.rotation ?: Surface.ROTATION_0
    } else {
        @Suppress("DEPRECATION")
        (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation
            ?: Surface.ROTATION_0
    }
}.getOrDefault(Surface.ROTATION_0)
