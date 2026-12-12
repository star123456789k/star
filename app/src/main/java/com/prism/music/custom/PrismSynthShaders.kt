package com.prism.music.custom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.RuntimeShader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.prism.music.ui.theme.LocalAppSettings
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Performance & thermal guardrail policy for PRISM SYNTH procedural AGSL shaders.
 *
 * - Normal state: full 60fps uncapped vsync, 100% dispersion, all 3 domain-warp layers.
 * - System Power Save (`isPowerSaveMode`) or `THERMAL_STATUS_MODERATE`: 30fps, 65% dispersion, 2 warp layers.
 * - `THERMAL_STATUS_SEVERE` or higher: 24fps, 45% dispersion, 1 warp layer.
 * - Accessibility Reduce Motion: static frozen frame (`targetFps = 0`), smooth dispersion preserved.
 */
object PrismShaderGuardrail {
    @Immutable
    data class Budget(
        val targetFps: Int,
        val dispersionScale: Float,
        val warpLayers: Int,
    )

    fun resolveBudget(
        isPowerSaveMode: Boolean,
        thermalStatus: Int,
        reduceMotion: Boolean,
    ): Budget = when {
        reduceMotion -> Budget(targetFps = 0, dispersionScale = 0.85f, warpLayers = 2)
        thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE ->
            Budget(targetFps = 24, dispersionScale = 0.45f, warpLayers = 1)
        isPowerSaveMode || thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE ->
            Budget(targetFps = 30, dispersionScale = 0.65f, warpLayers = 2)
        else -> Budget(targetFps = 60, dispersionScale = 1.0f, warpLayers = 3)
    }

    fun minFrameIntervalNanos(targetFps: Int): Long = when {
        targetFps <= 0 -> Long.MAX_VALUE
        targetFps >= 60 -> 0L
        else -> 1_000_000_000L / targetFps.toLong()
    }

    /**
     * Resolves obsidian glass surface opacity strictly inside `0.50f..0.60f`
     * so high-gloss depth stays rich over live Haze blur without obscuring content.
     */
    fun obsidianOverlayAlpha(active: Boolean, pressed: Boolean): Float = when {
        pressed -> 0.60f
        active -> 0.56f
        else -> 0.52f
    }

    /**
     * Resolves ultra-transparent Cut Crystal dark scrim alpha:
     * - Standard surfaces: strictly `Black 12%..18%` (`0.13f..0.18f`)
     * - Bottom floating nav bar / mini player (`scrimFloor = true`): strictly `Black 24%..28%`
     */
    fun crystalClearDarkAlpha(
        active: Boolean,
        pressed: Boolean,
        scrimFloor: Boolean = false,
    ): Float = if (scrimFloor) {
        when {
            pressed -> 0.28f
            active -> 0.27f
            else -> 0.25f
        }
    } else {
        when {
            pressed -> 0.18f
            active -> 0.16f
            else -> 0.13f
        }
    }

    /**
     * Resolves Cut Crystal clear glass white wash alpha strictly inside `White 8%..14%`.
     */
    fun crystalClearWhiteWashAlpha(active: Boolean, pressed: Boolean): Float = when {
        pressed -> 0.14f
        active -> 0.11f
        else -> 0.09f
    }

    /**
     * Resolves jewelry-grade Cut Crystal prism rim dispersion alpha strictly inside `0.65f..0.80f`.
     */
    fun crystalPrismRimAlpha(active: Float, intensity: Float): Float {
        val base = (0.64f + 0.10f * active.coerceIn(0f, 1f)) *
            (0.92f + 0.12f * intensity.coerceIn(0.45f, 1.50f))
        return base.coerceIn(0.65f, 0.80f)
    }
}

/**
 * Draw-phase-only shader clock holder.
 *
 * Performance invariant:
 * - Composables MUST NEVER read [timeSeconds] during Composition.
 * - Reading [timeSeconds] strictly inside `onDrawBehind` / `onDrawWithContent`
 *   triggers ONLY draw invalidation with ZERO recompositions across the UI tree.
 */
@Stable
class PrismShaderClock(initialSeconds: Float = 0f) {
    private var _timeSeconds by mutableFloatStateOf(initialSeconds)

    /** Read strictly inside draw lambdas. */
    val timeSeconds: Float get() = _timeSeconds

    internal fun advance(deltaSeconds: Float) {
        if (deltaSeconds <= 0f) return
        val next = _timeSeconds + deltaSeconds.coerceAtMost(0.05f)
        // Wrap seamlessly at a large period to avoid float precision drift over hours.
        _timeSeconds = if (next > 10_000f) next - 10_000f else next
    }
}

@Composable
internal fun rememberPrismShaderBudget(reduceMotion: Boolean): PrismShaderGuardrail.Budget {
    val context = LocalContext.current
    val pm = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    var powerSave by remember(pm) { mutableStateOf(pm?.isPowerSaveMode == true) }
    var thermal by remember(pm) {
        mutableIntStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE }
                    .getOrDefault(PowerManager.THERMAL_STATUS_NONE)
            } else {
                PowerManager.THERMAL_STATUS_NONE
            },
        )
    }
    DisposableEffect(context, pm) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                powerSave = pm?.isPowerSaveMode == true
            }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter)
            }
        }
        val thermalListener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            PowerManager.OnThermalStatusChangedListener { status -> thermal = status }.also { listener ->
                runCatching { pm.addThermalStatusListener(listener) }
            }
        } else {
            null
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null && thermalListener != null) {
                runCatching { pm.removeThermalStatusListener(thermalListener) }
            }
        }
    }
    return remember(powerSave, thermal, reduceMotion) {
        PrismShaderGuardrail.resolveBudget(
            isPowerSaveMode = powerSave,
            thermalStatus = thermal,
            reduceMotion = reduceMotion,
        )
    }
}

/**
 * Lifecycle-bound shader clock:
 * - Runs continuously while started (including during scroll!).
 * - Stops ONLY when the app moves to background (`ON_STOP`) or when `targetFps == 0`.
 */
@Composable
internal fun rememberPrismShaderClock(targetFps: Int): PrismShaderClock {
    val clock = remember { PrismShaderClock(initialSeconds = 1.8f) }
    var isStarted by remember { mutableStateOf(true) }

    LifecycleStartEffect(Unit) {
        isStarted = true
        onStopOrDispose {
            isStarted = false
        }
    }

    LaunchedEffect(isStarted, targetFps) {
        if (!isStarted || targetFps <= 0) return@LaunchedEffect
        val minIntervalNs = PrismShaderGuardrail.minFrameIntervalNanos(targetFps)
        var lastFrameNs = 0L
        var lastTickNs = 0L
        while (true) {
            withFrameNanos { frameNs ->
                if (lastFrameNs == 0L) {
                    lastFrameNs = frameNs
                    lastTickNs = frameNs
                } else if (minIntervalNs == 0L || (frameNs - lastTickNs) >= minIntervalNs) {
                    val dt = (frameNs - lastFrameNs) * 1e-9f
                    lastFrameNs = frameNs
                    lastTickNs = frameNs
                    clock.advance(dt)
                }
            }
        }
    }
    return clock
}

// =================================================================================================
// AGSL Shaders (100% procedural — zero backdrop pixel sampling)
// =================================================================================================

internal const val FLUID_AURORA_AGSL = """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float uSaturation;
uniform float uWarpLayers;
uniform float3 uBase;
uniform float3 uColor0;
uniform float3 uColor1;
uniform float3 uColor2;

float2 rot2(float2 p, float a) {
    float c = cos(a);
    float s = sin(a);
    return float2(p.x * c - p.y * s, p.x * s + p.y * c);
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0, 1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / res.y;

    // Aspect-corrected centered space + gentle clamped gyro parallax (no abrupt sloshing)
    float2 p = (uv - 0.5) * float2(aspect, 1.0);
    float2 safeTilt = clamp(uTilt, -1.0, 1.0);
    p += safeTilt * float2(0.015, 0.012);

    float t = uTime * 0.11;

    // Domain warp layer 1: broad slow obsidian silk drift
    float2 q = float2(
        sin(p.y * 2.15 + t * 0.72 + cos(p.x * 1.65 - t * 0.42)),
        cos(p.x * 1.95 - t * 0.58 + sin(p.y * 1.75 + t * 0.46))
    );

    // Domain warp layer 2: counter-flowing silk ribbon fold
    float2 r = q;
    if (uWarpLayers >= 1.5) {
        float2 p2 = p * 1.25 + q * 0.28;
        r = float2(
            sin(p2.x * 2.35 - p2.y * 1.45 + t * 0.54),
            cos(p2.y * 2.20 + p2.x * 1.30 - t * 0.62)
        );
    }

    // Domain warp layer 3: fine luminous silk filament caustics
    float filament = 0.0;
    if (uWarpLayers >= 2.5) {
        float2 p3 = rot2(p + r * 0.24, 0.42);
        float wA = sin(p3.x * 3.8 + r.y * 1.6 - t * 0.72);
        float wB = cos(p3.y * 3.4 - q.x * 1.5 + t * 0.58);
        filament = pow(clamp(0.5 + 0.5 * sin(wA * 1.45 + wB * 1.20), 0.0, 1.0), 2.6);
    }

    // Smooth silk ribbon masks blending 3 clamped aurora hues
    float band0 = smoothstep(-0.35, 0.88, sin(p.x * 1.80 + q.y * 0.95 - t * 0.46) * 0.62 + cos(p.y * 1.45 + r.x * 0.75) * 0.38);
    float band1 = smoothstep(-0.25, 0.92, cos(p.y * 1.95 - r.x * 1.00 + t * 0.40) * 0.58 + sin(p.x * 1.60 - q.y * 0.85) * 0.42);
    float band2 = smoothstep(-0.15, 0.96, sin((p.x - p.y) * 1.85 + r.y * 1.10 + t * 0.50) * 0.55 + 0.45 * filament);

    // Spatial organic anchors keeping aurora calm and balanced across the player
    float anchor0 = exp(-dot(p - float2(-0.22, -0.26) - q * 0.07, p - float2(-0.22, -0.26) - q * 0.07) * 1.65);
    float anchor1 = exp(-dot(p - float2(0.28, -0.02) - r * 0.08, p - float2(0.28, -0.02) - r * 0.08) * 1.55);
    float anchor2 = exp(-dot(p - float2(-0.08, 0.30) + q * 0.06, p - float2(-0.08, 0.30) + q * 0.06) * 1.75);

    float w0 = clamp(band0 * 0.68 + anchor0 * 0.58, 0.0, 1.0);
    float w1 = clamp(band1 * 0.64 + anchor1 * 0.54, 0.0, 1.0);
    float w2 = clamp(band2 * 0.56 + anchor2 * 0.48, 0.0, 1.0);

    float satGain = clamp(uSaturation, 0.65, 1.45);
    float3 aurora = uBase;
    aurora += (uColor0 - uBase) * (w0 * 0.82 * satGain);
    aurora += (uColor1 - uBase) * (w1 * 0.76 * satGain);
    aurora += (uColor2 - uBase) * (w2 * 0.68 * satGain);

    // Subtle luminous silk ridge highlight along ribbon crests
    float3 crestTint = mix(uColor0, uColor2, 0.5) * 1.45 + float3(0.04, 0.05, 0.07);
    aurora += crestTint * (filament * 0.18 * satGain);

    // Soft obsidian depth vignette keeping edges serene & OLED-deep
    float dist = length((uv - float2(0.5, 0.44)) * float2(1.05, 1.12));
    float vig = 1.0 - smoothstep(0.42, 1.08, dist) * 0.42;
    float3 col = mix(uBase, aurora, vig);

    // Micro triangular-like dither to prevent 8-bit OLED banding
    float dither = fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453) - 0.5;
    col = clamp(col + dither * (1.0 / 255.0), 0.0, 1.0);
    return half4(half3(col), 1.0);
}
"""

internal const val CHROMATIC_PRISM_RIM_AGSL = """
uniform float2 uResolution;
uniform float2 uTilt;
uniform float uActive;
uniform float uIntensity;
uniform float3 uAccent;
uniform float uCrystal;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0, 1.0));
    float2 uv = fragCoord / res;
    float2 centered = (uv - 0.5) * 2.0;
    float2 tilt = clamp(uTilt, -1.0, 1.0);
    float crystal = clamp(uCrystal, 0.0, 1.0);

    // Aspect-compensated perimeter vector so wide pills & cards keep smooth corner falloff
    float aspectX = clamp(res.x / res.y, 0.5, 2.2);
    float2 rimVec = centered * float2(aspectX, 1.0);
    float2 rimDir = normalize(rimVec + float2(1e-4, 1e-4));

    // Angle around perimeter shifted smoothly by gyro tilt across the full perimeter
    float angle = atan(rimDir.y, rimDir.x);
    float tiltPhase = tilt.x * 3.15 + tilt.y * 1.90;
    float specPhase = angle + tiltPhase;

    // Spectral dispersion waves: Cyan · Accent · Violet · Gold · Rose · Ice White
    float3 cCyan   = float3(0.36, 0.92, 1.00);
    float3 cViolet = float3(0.71, 0.53, 1.00);
    float3 cGold   = float3(1.00, 0.82, 0.50);
    float3 cRose   = float3(1.00, 0.44, 0.86);
    float3 cIce    = float3(0.97, 0.99, 1.00);

    float freq = mix(2.0, 3.0, crystal);
    float s0 = 0.5 + 0.5 * sin(specPhase * freq - 0.9);
    float s1 = 0.5 + 0.5 * sin(specPhase * freq + 1.15);
    float s2 = 0.5 + 0.5 * sin(specPhase * freq + 3.25);
    float s3 = 0.5 + 0.5 * sin(specPhase * 4.0 - 1.4);

    float3 prism = mix(cCyan, uAccent, s0 * 0.65);
    prism = mix(prism, cViolet, s1 * mix(0.55, 0.68, crystal));
    prism = mix(prism, cGold, s2 * mix(0.34, 0.46, crystal));
    prism = mix(prism, cRose, s3 * 0.28 * crystal);

    // Singularity-free unit light vector rotating smoothly across the full rim perimeter
    float lightAngle = -2.06 + tilt.x * 2.60 + tilt.y * 1.60;
    float2 lightDir = float2(cos(lightAngle), sin(lightAngle));
    float dTop = clamp(dot(rimDir, lightDir) * 0.5 + 0.5, 0.0, 1.0);
    float dBot = clamp(dot(rimDir, -lightDir) * 0.5 + 0.5, 0.0, 1.0);
    float topLobe = smoothstep(0.06, 0.98, dTop);
    topLobe = pow(topLobe, 1.55);
    float bounceLobe = smoothstep(0.18, 1.0, dBot);
    bounceLobe = pow(bounceLobe, 1.65) * mix(0.46, 0.62, crystal);
    float lobe = clamp(topLobe + bounceLobe, 0.16, 0.98);

    // Silky diamond crest on incident facet edge with wide smoothstep roll-off
    float crest = smoothstep(mix(0.42, 0.34, crystal), 0.98, topLobe);
    float3 finalRgb = mix(prism, cIce, crest * (mix(0.42, 0.56, crystal) + 0.20 * clamp(uActive, 0.0, 1.0)));

    float baseAlpha = (0.22 + 0.28 * clamp(uActive, 0.0, 1.0)) * clamp(uIntensity, 0.35, 1.55);
    float standardAlpha = clamp(baseAlpha * (0.34 + 0.76 * lobe), 0.08, 0.84);
    float crystalAlpha = clamp(
        (0.63 + 0.11 * clamp(uActive, 0.0, 1.0)) *
        clamp(0.90 + 0.14 * uIntensity, 0.88, 1.16) *
        (0.88 + 0.16 * lobe),
        0.65,
        0.80
    );
    float alpha = mix(standardAlpha, crystalAlpha, crystal);

    // Return premultiplied alpha for AGSL RuntimeShader
    return half4(half3(finalRgb * alpha), half(alpha));
}
"""

// =================================================================================================
// 1. FluidAuroraBackground
// =================================================================================================

/**
 * Home-screen convenience wrapper for [FluidAuroraBackground] that tracks the currently playing
 * (or most recent) song's extracted 3-color album palette and feeds it into the 60fps obsidian
 * domain-warping fluid aurora shader with 1200ms smooth color morphing.
 */
@Composable
fun HomeFluidAuroraBackground(modifier: Modifier = Modifier) {
    val c = com.prism.music.ui.theme.LocalContainer.current
    val current by c.player.currentSong.collectAsState()
    val recent by c.library.recent.collectAsState()
    val url = current?.thumbnail ?: recent.firstOrNull()?.thumbnail
    val fallback = MaterialTheme.colorScheme.primary
    val albumColors = com.prism.music.ui.player.rememberAlbumThreeColors(url, fallback)
    FluidAuroraBackground(
        primary = albumColors.c0,
        secondary = albumColors.c1,
        tertiary = albumColors.c2,
        modifier = modifier,
    )
}

/**
 * Procedural 60fps obsidian domain-warping fluid aurora backdrop (`#04060A` base + 3 clamped
 * [PrismSynthPalette] aurora colors).
 *
 * - Smooth `1200ms` color morphing on track transitions via [animateColorAsState].
 * - Reads [LocalGlassTiltState] and [PrismShaderClock] strictly in `onDrawBehind` (0% recomposition).
 * - Runs continuously during scroll; pauses timer ONLY on `ON_STOP` (background).
 * - API >= 33: cached `RuntimeShader` (`FLUID_AURORA_AGSL`); API < 33: smooth Compose `Brush` fallback.
 */
@Composable
fun FluidAuroraBackground(
    primary: Color,
    secondary: Color = primary,
    tertiary: Color = primary,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalPrismDesignTokens.current
    val settings = LocalAppSettings.current
    val tiltState = LocalGlassTiltState.current

    val budget = rememberPrismShaderBudget(reduceMotion = settings.reduceMotion)
    val clock = rememberPrismShaderClock(targetFps = budget.targetFps)

    val synthTarget = remember(primary, secondary, tertiary, tokens.intensityLevel, tokens.isCrystalCut) {
        PrismSynthPalette.fromAlbumColors(
            primary = primary,
            secondary = secondary,
            tertiary = tertiary,
            intensityLevel = tokens.intensityLevel,
            crystalCut = tokens.isCrystalCut,
        )
    }

    val morphSpec = remember { tween<Color>(durationMillis = 1200, easing = FastOutSlowInEasing) }
    val animC0 by animateColorAsState(synthTarget.auroraPrimary, morphSpec, label = "prismAuroraC0")
    val animC1 by animateColorAsState(synthTarget.auroraSecondary, morphSpec, label = "prismAuroraC1")
    val animC2 by animateColorAsState(synthTarget.auroraTertiary, morphSpec, label = "prismAuroraC2")

    // Capture latest morphed colors in a draw-phase-read holder so color morphing doesn't recreate RuntimeShader.
    val colorHolder = remember { AuroraColorHolder(synthTarget.obsidianBase, animC0, animC1, animC2) }
    colorHolder.base = synthTarget.obsidianBase
    colorHolder.c0 = animC0
    colorHolder.c1 = animC1
    colorHolder.c2 = animC2

    val saturationScale = tokens.auroraSaturationScale
    val warpLayers = budget.warpLayers

    Box(
        modifier
            .fillMaxSize()
            .drawWithCache {
                val runtimeShader: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    createFluidAuroraShaderOrNull()
                } else {
                    null
                }
                val shaderPaint: AndroidPaint? = if (runtimeShader != null) {
                    AndroidPaint().apply {
                        isAntiAlias = false
                        isDither = true
                    }
                } else {
                    null
                }

                onDrawBehind {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@onDrawBehind

                    val time = clock.timeSeconds
                    val tilt = tiltState.currentTilt()
                    val base = colorHolder.base
                    val c0 = colorHolder.c0
                    val c1 = colorHolder.c1
                    val c2 = colorHolder.c2

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        runtimeShader is RuntimeShader &&
                        shaderPaint != null
                    ) {
                        drawFluidAuroraAgsl(
                            shader = runtimeShader,
                            paint = shaderPaint,
                            width = w,
                            height = h,
                            time = time,
                            tilt = tilt,
                            saturation = saturationScale,
                            warpLayers = warpLayers,
                            base = base,
                            c0 = c0,
                            c1 = c1,
                            c2 = c2,
                        )
                    } else {
                        drawFluidAuroraFallback(
                            base = base,
                            c0 = c0,
                            c1 = c1,
                            c2 = c2,
                            time = time,
                            tilt = tilt,
                            saturation = saturationScale,
                        )
                    }
                }
            },
    )
}

@Stable
private class AuroraColorHolder(
    var base: Color,
    var c0: Color,
    var c1: Color,
    var c2: Color,
)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createFluidAuroraShaderOrNull(): RuntimeShader? =
    runCatching { RuntimeShader(FLUID_AURORA_AGSL) }.getOrNull()

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun DrawScope.drawFluidAuroraAgsl(
    shader: RuntimeShader,
    paint: AndroidPaint,
    width: Float,
    height: Float,
    time: Float,
    tilt: Offset,
    saturation: Float,
    warpLayers: Int,
    base: Color,
    c0: Color,
    c1: Color,
    c2: Color,
) {
    shader.setFloatUniform("uResolution", width, height)
    shader.setFloatUniform("uTime", time)
    shader.setFloatUniform("uTilt", tilt.x, tilt.y)
    shader.setFloatUniform("uSaturation", saturation)
    shader.setFloatUniform("uWarpLayers", warpLayers.toFloat())
    shader.setFloatUniform("uBase", base.red, base.green, base.blue)
    shader.setFloatUniform("uColor0", c0.red, c0.green, c0.blue)
    shader.setFloatUniform("uColor1", c1.red, c1.green, c1.blue)
    shader.setFloatUniform("uColor2", c2.red, c2.green, c2.blue)
    paint.shader = shader
    drawIntoCanvas { canvas ->
        canvas.nativeCanvas.drawRect(0f, 0f, width, height, paint)
    }
}

private fun DrawScope.drawFluidAuroraFallback(
    base: Color,
    c0: Color,
    c1: Color,
    c2: Color,
    time: Float,
    tilt: Offset,
    saturation: Float,
) {
    drawRect(base)
    val w = size.width
    val h = size.height
    val maxD = max(w, h)
    val t = time * 0.14f
    val px = tilt.x * w * 0.012f
    val py = tilt.y * h * 0.012f
    val gain = saturation.coerceIn(0.75f, 1.30f)

    fun ribbon(color: Color, cx: Float, cy: Float, radius: Float, alpha: Float) {
        val a = (alpha * gain).coerceIn(0f, 0.85f)
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to color.copy(alpha = a),
                0.48f to color.copy(alpha = a * 0.46f),
                1.00f to Color.Transparent,
                center = Offset(cx, cy),
                radius = radius,
            ),
            radius = radius,
            center = Offset(cx, cy),
            blendMode = BlendMode.Screen,
        )
    }

    ribbon(c0, w * (0.24f + 0.06f * sin(t)) + px, h * (0.20f + 0.05f * cos(t * 0.8f)) + py, maxD * 0.68f, 0.72f)
    ribbon(c1, w * (0.78f + 0.05f * cos(t * 1.1f)) - px * 0.7f, h * (0.46f + 0.05f * sin(t * 0.9f)) + py, maxD * 0.64f, 0.66f)
    ribbon(c2, w * (0.42f + 0.06f * cos(t * 0.7f)) + px * 0.5f, h * (0.80f + 0.04f * sin(t * 1.2f)) - py * 0.6f, maxD * 0.60f, 0.60f)

    // Subtle silk sheen band
    val sheenOffset = (sin(t * 0.45f) * 0.08f) * w
    drawRect(
        brush = Brush.linearGradient(
            0.0f to Color.Transparent,
            0.46f to c0.copy(alpha = (0.14f * gain).coerceAtMost(0.22f)),
            0.54f to c2.copy(alpha = (0.12f * gain).coerceAtMost(0.20f)),
            1.0f to Color.Transparent,
            start = Offset(sheenOffset, 0f),
            end = Offset(w + sheenOffset, h),
        ),
        blendMode = BlendMode.Screen,
    )
}

// =================================================================================================
// 2. ChromaticPrismOverlay
// =================================================================================================

/**
 * Procedural PRISM SYNTH surface overlay modifier layered over the existing Liquid Glass blur engine.
 *
 * - Never samples backdrop pixels (100% procedural).
 * - Obsidian high-gloss surface (`#04060A`, alpha `0.50..0.60`) drawn behind child content.
 * - Always-on sleek top 35% curved glass reflection (`White 12% → 0%`).
 * - Edge `1.5.dp` procedural prism dispersion rim (`RuntimeShader` on API >= 33, `Brush` fallback on API < 33)
 *   responding in draw-phase to gyro tilt, active/pressed state, and user intensity setting.
 */
fun Modifier.chromaticPrismOverlay(
    shape: Shape,
    active: Boolean = false,
    pressed: Boolean = false,
    accentTint: Color = Color.Unspecified,
    accentColor: Color = Color.Unspecified,
    rimWidth: Dp = 1.5.dp,
    obsidianAlpha: Float? = null,
    scrimFloor: Boolean = false,
): Modifier = composed {
    val tokens = LocalPrismDesignTokens.current
    val settings = LocalAppSettings.current
    val tiltState = LocalGlassTiltState.current
    val schemePrimary = MaterialTheme.colorScheme.primary
    val budget = rememberPrismShaderBudget(reduceMotion = settings.reduceMotion)

    val effectiveAccentInput = when {
        accentColor.isSpecified -> accentColor
        accentTint.isSpecified -> accentTint
        else -> schemePrimary
    }
    val resolvedAccent = remember(effectiveAccentInput, tokens.intensityLevel) {
        PrismSynthPalette.clampFiberAccentColor(effectiveAccentInput, intensityLevel = tokens.intensityLevel)
    }

    val isCrystalCut = tokens.isCrystalCut
    val obsidianColor = tokens.obsidianBaseColor
    val resolvedObsidianAlpha = (obsidianAlpha ?: PrismShaderGuardrail.obsidianOverlayAlpha(active = active, pressed = pressed))
        .coerceIn(0f, 0.85f)
    val effectiveRimWidth = if (isCrystalCut) maxOf(rimWidth, 1.8.dp) else rimWidth
    val activeWeight = when {
        pressed -> 1.0f
        active -> 0.82f
        else -> 0.22f
    }
    val dispersionIntensity = tokens.prismDispersionScale * budget.dispersionScale

    this.drawWithCache {
        val w = size.width
        val h = size.height
        val outline = shape.createOutline(size, layoutDirection, this)
        val clipShapePath = Path().apply { addOutlineToPath(outline) }
        val androidOutlinePath = AndroidPath(clipShapePath.asAndroidPath())
        val rimStrokePx = effectiveRimWidth.toPx()
        val innerBevelStrokePx = 0.5.dp.toPx().coerceAtLeast(1f)
        val innerBevelInsetPx = rimStrokePx + 1.15.dp.toPx()

        val rimShader: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            createChromaticRimShaderOrNull()
        } else {
            null
        }
        val rimPaint: AndroidPaint? = if (rimShader != null) {
            AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                style = AndroidPaint.Style.STROKE
                strokeWidth = rimStrokePx
                strokeJoin = AndroidPaint.Join.ROUND
                strokeCap = AndroidPaint.Cap.ROUND
            }
        } else {
            null
        }

        // Standard PRISM SYNTH: always-on sleek top 35% curved glass reflection (White 12% -> 0%)
        val glossHeight = (h * 0.35f).coerceAtLeast(1f)
        val topCurvedGlossBrush = Brush.verticalGradient(
            0.00f to Color.White.copy(alpha = 0.12f),
            0.42f to Color.White.copy(alpha = 0.048f),
            1.00f to Color.Transparent,
            startY = 0f,
            endY = glossHeight,
        )

        val obsidianFill = obsidianColor.copy(alpha = resolvedObsidianAlpha)

        // Cut Crystal ('크리스탈 톤 확장'): ultra-transparent clear crystal fill + 0.5dp inner double bevel
        val crystalDarkFill = Color.Black.copy(
            alpha = PrismShaderGuardrail.crystalClearDarkAlpha(
                active = active,
                pressed = pressed,
                scrimFloor = scrimFloor,
            ),
        )
        val crystalWhiteFill = Color.White.copy(
            alpha = PrismShaderGuardrail.crystalClearWhiteWashAlpha(
                active = active,
                pressed = pressed,
            ),
        )
        val innerBevelBrush = Brush.linearGradient(
            0.00f to Color.White.copy(alpha = (0.62f * dispersionIntensity.coerceIn(0.75f, 1.25f)).coerceAtMost(0.78f)),
            0.28f to Color(0xFF9BF2FF).copy(alpha = 0.36f),
            0.55f to Color.White.copy(alpha = 0.10f),
            0.84f to resolvedAccent.copy(alpha = 0.28f),
            1.00f to Color.White.copy(alpha = 0.48f),
            start = Offset.Zero,
            end = Offset(w.coerceAtLeast(1f), h.coerceAtLeast(1f)),
        )

        onDrawWithContent {
            if (w <= 2f || h <= 2f) {
                drawContent()
                return@onDrawWithContent
            }

            val rawTilt = tiltState.currentTilt()
            val tx = rawTilt.x.coerceIn(-1f, 1f)
            val ty = rawTilt.y.coerceIn(-1f, 1f)
            val tilt = Offset(tx, ty)

            // 1. Interior fill + Cut Crystal facet sheen BEHIND child icons/text so foreground stays razor-sharp
            if (isCrystalCut) {
                // High-transparency clear crystal transmission (Black 12~18% [24~28% scrim floor] + White 8~14%)
                drawOutline(outline = outline, color = crystalDarkFill)
                drawOutline(outline = outline, color = crystalWhiteFill)
                clipPath(clipShapePath) {
                    val diag = kotlin.math.hypot(w, h).coerceAtLeast(1f)
                    val facetStrength = (0.78f + 0.18f * dispersionIntensity).coerceIn(0.65f, 1.10f)
                    val normX = (tx * 0.92f + ty * 0.34f).coerceIn(-1.20f, 1.20f)
                    val normY = (ty * 0.78f + tx * 0.24f).coerceIn(-1.15f, 1.15f)
                    val centerX = w * (0.50f + normX * 0.68f)
                    val centerY = h * (0.50f + normY * 0.58f)
                    val bandHalf = max(diag * 0.64f, kotlin.math.min(w, h) * 0.92f)
                    val proj = bandHalf * 0.7071f
                    val facetStart = Offset(centerX - proj, centerY - proj)
                    val facetEnd = Offset(centerX + proj, centerY + proj)
                    val peak = (0.16f * facetStrength).coerceAtMost(0.20f)
                    val cyanTint = Color(0xFF94F6FF)
                    val cutFacetBrush = Brush.linearGradient(
                        0.00f to Color.Transparent,
                        0.12f to Color.White.copy(alpha = peak * 0.08f),
                        0.26f to Color.White.copy(alpha = peak * 0.28f),
                        0.39f to cyanTint.copy(alpha = peak * 0.58f),
                        0.50f to Color.White.copy(alpha = peak),
                        0.61f to resolvedAccent.copy(alpha = peak * 0.44f),
                        0.74f to Color.White.copy(alpha = peak * 0.24f),
                        0.88f to Color.White.copy(alpha = peak * 0.06f),
                        1.00f to Color.Transparent,
                        start = facetStart,
                        end = facetEnd,
                    )
                    drawRect(
                        brush = cutFacetBrush,
                        topLeft = Offset.Zero,
                        size = size,
                        blendMode = BlendMode.Screen,
                    )
                }
            } else if (resolvedObsidianAlpha > 0.005f) {
                // High-gloss obsidian tint (#04060A @ 0.50..0.60 default, or custom alpha)
                drawOutline(outline = outline, color = obsidianFill)
            }

            // 2. Child content (icons, labels, capsules) — drawn cleanly above facet sheen
            drawContent()

            // 3. Perimeter inner bevel (Cut Crystal) or subtle top gloss (Obsidian)
            clipPath(clipShapePath) {
                if (isCrystalCut) {
                    // Crisp 0.5.dp inner double bevel inset inside the outer 1.8.dp prism rim (glides with tilt)
                    if (w > innerBevelInsetPx * 2.6f && h > innerBevelInsetPx * 2.6f) {
                        val sx = ((w - innerBevelInsetPx * 2f) / w).coerceIn(0.62f, 0.99f)
                        val sy = ((h - innerBevelInsetPx * 2f) / h).coerceIn(0.62f, 0.99f)
                        val activeInnerBrush = if (GlassTiltReflection.isStatic(tilt)) {
                            innerBevelBrush
                        } else {
                            val (bStart, bEnd) = GlassTiltReflection.computeSpecularGradientEndpoints(w, h, tilt)
                            Brush.linearGradient(
                                0.00f to Color.White.copy(alpha = (0.62f * dispersionIntensity.coerceIn(0.75f, 1.25f)).coerceAtMost(0.78f)),
                                0.28f to Color(0xFF9BF2FF).copy(alpha = 0.36f),
                                0.55f to Color.White.copy(alpha = 0.10f),
                                0.84f to resolvedAccent.copy(alpha = 0.28f),
                                1.00f to Color.White.copy(alpha = 0.48f),
                                start = bStart,
                                end = bEnd,
                            )
                        }
                        scale(scaleX = sx, scaleY = sy, pivot = center) {
                            drawOutline(
                                outline = outline,
                                brush = activeInnerBrush,
                                style = Stroke(width = innerBevelStrokePx),
                            )
                        }
                    }
                } else {
                    drawRect(
                        brush = topCurvedGlossBrush,
                        topLeft = Offset.Zero,
                        size = androidx.compose.ui.geometry.Size(w, glossHeight),
                    )
                    val tiltMag = kotlin.math.hypot(tx, ty).coerceIn(0f, 1.4f)
                    val ramp = ((tiltMag - 0.015f) / 0.24f).coerceIn(0f, 1f)
                    val tiltFade = ramp * ramp * (3f - 2f * ramp)
                    if (tiltFade > 0.005f) {
                        val sweepNorm = (tx * 0.92f + ty * 0.36f).coerceIn(-1.20f, 1.20f)
                        val centerFrac = (0.50f + sweepNorm * 0.72f).coerceIn(-0.25f, 1.25f)
                        val edgeIn = ((centerFrac + 0.32f) / 0.46f).coerceIn(0f, 1f)
                        val edgeOut = ((1.32f - centerFrac) / 0.46f).coerceIn(0f, 1f)
                        val edgeFade = (edgeIn * edgeIn * (3f - 2f * edgeIn)) * (edgeOut * edgeOut * (3f - 2f * edgeOut))
                        val glintAlpha = (0.14f * dispersionIntensity * tiltFade * (0.42f + 0.58f * edgeFade)).coerceIn(0f, 0.20f)
                        if (glintAlpha > 0.004f) {
                            val glossCenterX = w * centerFrac
                            val glossCenterY = h * (0.42f + ty * 0.46f).coerceIn(0.02f, 0.92f)
                            val bandHalf = max(w * 0.58f, h * 0.82f)
                            // Silky full-span diagonal sheen band
                            drawRect(
                                brush = Brush.linearGradient(
                                    0.00f to Color.Transparent,
                                    0.15f to Color.White.copy(alpha = glintAlpha * 0.12f),
                                    0.30f to Color.White.copy(alpha = glintAlpha * 0.42f),
                                    0.50f to Color.White.copy(alpha = glintAlpha),
                                    0.70f to resolvedAccent.copy(alpha = glintAlpha * 0.38f),
                                    0.85f to Color.White.copy(alpha = glintAlpha * 0.10f),
                                    1.00f to Color.Transparent,
                                    start = Offset(glossCenterX - bandHalf, glossCenterY - h * 0.65f),
                                    end = Offset(glossCenterX + bandHalf, glossCenterY + h * 0.65f),
                                ),
                                topLeft = Offset.Zero,
                                size = size,
                                blendMode = BlendMode.Screen,
                            )
                        }
                    }
                }
            }

            // 4. Edge procedural prism dispersion rim (1.5.dp standard / 1.8.dp jewelry Cut Crystal)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                rimShader is RuntimeShader &&
                rimPaint != null
            ) {
                drawChromaticRimAgsl(
                    shader = rimShader,
                    paint = rimPaint,
                    path = androidOutlinePath,
                    width = w,
                    height = h,
                    tilt = tilt,
                    active = activeWeight,
                    intensity = dispersionIntensity,
                    accent = resolvedAccent,
                    crystalCut = isCrystalCut,
                )
            } else {
                drawChromaticRimFallback(
                    outline = outline,
                    width = w,
                    height = h,
                    strokePx = rimStrokePx,
                    tilt = tilt,
                    active = activeWeight,
                    intensity = dispersionIntensity,
                    accent = resolvedAccent,
                    crystalCut = isCrystalCut,
                )
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createChromaticRimShaderOrNull(): RuntimeShader? =
    runCatching { RuntimeShader(CHROMATIC_PRISM_RIM_AGSL) }.getOrNull()

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun DrawScope.drawChromaticRimAgsl(
    shader: RuntimeShader,
    paint: AndroidPaint,
    path: AndroidPath,
    width: Float,
    height: Float,
    tilt: Offset,
    active: Float,
    intensity: Float,
    accent: Color,
    crystalCut: Boolean,
) {
    shader.setFloatUniform("uResolution", width, height)
    shader.setFloatUniform("uTilt", tilt.x.coerceIn(-1f, 1f), tilt.y.coerceIn(-1f, 1f))
    shader.setFloatUniform("uActive", active.coerceIn(0f, 1f))
    shader.setFloatUniform("uIntensity", intensity.coerceIn(0.35f, 1.55f))
    shader.setFloatUniform("uAccent", accent.red, accent.green, accent.blue)
    shader.setFloatUniform("uCrystal", if (crystalCut) 1f else 0f)
    paint.shader = shader
    drawIntoCanvas { canvas ->
        canvas.nativeCanvas.drawPath(path, paint)
    }
}

private fun DrawScope.drawChromaticRimFallback(
    outline: Outline,
    width: Float,
    height: Float,
    strokePx: Float,
    tilt: Offset,
    active: Float,
    intensity: Float,
    accent: Color,
    crystalCut: Boolean,
) {
    val safeTilt = Offset(tilt.x.coerceIn(-1f, 1f), tilt.y.coerceIn(-1f, 1f))
    val (start, end) = GlassTiltReflection.computeSpecularGradientEndpoints(width, height, safeTilt)
    val baseA = if (crystalCut) {
        PrismShaderGuardrail.crystalPrismRimAlpha(active = active, intensity = intensity)
    } else {
        ((0.25f + 0.28f * active.coerceIn(0f, 1f)) * intensity.coerceIn(0.35f, 1.55f)).coerceIn(0.12f, 0.84f)
    }
    val rimBrush = if (crystalCut) {
        Brush.linearGradient(
            0.00f to Color(0xFF5CEBFF).copy(alpha = baseA),
            0.20f to Color.White.copy(alpha = (baseA * 1.06f).coerceAtMost(0.84f)),
            0.44f to accent.copy(alpha = (baseA * 0.96f).coerceAtMost(0.80f)),
            0.66f to Color(0xFFB388FF).copy(alpha = (baseA * 0.94f).coerceAtMost(0.80f)),
            0.84f to Color(0xFFFF70DC).copy(alpha = (baseA * 0.88f).coerceAtMost(0.78f)),
            1.00f to Color(0xFFFFD180).copy(alpha = (baseA * 0.90f).coerceAtMost(0.78f)),
            start = start,
            end = end,
        )
    } else {
        Brush.linearGradient(
            0.00f to Color(0xFF5CEBFF).copy(alpha = baseA),
            0.24f to Color.White.copy(alpha = (baseA * 1.05f).coerceAtMost(0.86f)),
            0.52f to accent.copy(alpha = baseA * 0.76f),
            0.78f to Color(0xFFB388FF).copy(alpha = baseA * 0.70f),
            1.00f to Color(0xFFFFD180).copy(alpha = baseA * 0.58f),
            start = start,
            end = end,
        )
    }
    drawOutline(
        outline = outline,
        brush = rimBrush,
        style = Stroke(width = strokePx),
    )
}

internal fun Path.addOutlineToPath(outline: Outline) {
    when (outline) {
        is Outline.Rectangle -> addRect(outline.rect)
        is Outline.Rounded -> addRoundRect(outline.roundRect)
        is Outline.Generic -> addPath(outline.path)
    }
}
