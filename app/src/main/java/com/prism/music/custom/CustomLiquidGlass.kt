package com.prism.music.custom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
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
 * 앱 전역 확장 리퀴드 글래스 v2 (iOS 26 광학 유리 + 선명한 크리스탈 톤 확장) 유틸리티.
 *
 * - Tier 1: 형제 [LocalExtendedHazeState] 영역에서 Haze 2.0 실시간 굴절 + 곡면 렌즈 스페큘러 + 커스틱 반사
 * - Tier 2: 카드·표지·패널에 대각선 광원 5-stop 입체 베벨과 내부 커스틱 리플렉션 제공
 * - Tier 3: 크리스탈 톤 ON 시 프리즘 색분산 림(Cyan · Ice · Violet · Rose)과 커트 패싯 광택, 내측 더블 리프랙션 림 적용
 */
object CustomLiquidGlass {

    private val CrystalCyan = Color(0xFF99F6FF)
    private val CrystalIce = Color(0xFFE0F2FE)
    private val CrystalDiamond = Color(0xFFF8FAFC)
    private val CrystalViolet = Color(0xFFD8B4FE)
    private val CrystalRose = Color(0xFFFBCFE8)
    private val CrystalSapphire = Color(0xFF7DD3FC)

    /**
     * 절전 모드 / 기기 발열(THERMAL_STATUS_MODERATE 이상) 시 유리 강도를 자동으로 1단계 완화하는 순수 함수.
     * - 정상: [baseScale] 그대로 유지
     * - 절전 모드 또는 MODERATE(2): 0.72배 감쇠 (0.55f..0.85f)
     * - SEVERE(3) 이상: 0.55배 감쇠 (0.45f..0.72f)
     */
    fun effectiveGlassIntensityScale(
        baseScale: Float,
        isPowerSaveMode: Boolean,
        thermalStatus: Int,
    ): Float {
        if (baseScale <= 0f) return 0f
        return when {
            thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> (baseScale * 0.55f).coerceIn(0.45f, 0.72f)
            isPowerSaveMode || thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE ->
                (baseScale * 0.72f).coerceIn(0.55f, 0.85f)
            else -> baseScale
        }
    }

    /** 절전 모드 또는 기기 발열(MODERATE 이상) 시 고비용 크리스탈 색분산 패스를 자동 완화 */
    fun shouldAllowCrystalDispersion(
        crystalEnabled: Boolean,
        isPowerSaveMode: Boolean,
        thermalStatus: Int,
    ): Boolean = crystalEnabled && !isPowerSaveMode && thermalStatus < PowerManager.THERMAL_STATUS_MODERATE

    /** 절전 모드 또는 심각한 발열(SEVERE 이상) 시 실시간 백드롭 블러 샘플링을 경량 유리 폴백으로 전환 */
    fun shouldThrottleBackdropSampling(
        isPowerSaveMode: Boolean,
        thermalStatus: Int,
    ): Boolean = isPowerSaveMode || thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE

    @Composable
    private fun rememberPowerThermalGuardrail(): Pair<Boolean, Int> {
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
        return powerSave to thermal
    }

    /** 리퀴드 글래스 확장 옵션이 켜져 있고 유리 효과 자체가 활성 상태인지 */
    @Composable
    fun isEnabled(): Boolean {
        val s = LocalAppSettings.current
        return CustomSettings.rememberExtendedLiquidGlass() && (s.liquidGlass || s.frostedGlass)
    }

    /** 선명하고 화려한 크리스탈 톤 확장(ON/OFF)이 활성 상태인지 (절전/발열 시 자동 완화) */
    @Composable
    fun isCrystalTone(): Boolean {
        if (!isEnabled()) return false
        val (powerSave, thermal) = rememberPowerThermalGuardrail()
        return shouldAllowCrystalDispersion(
            crystalEnabled = CustomSettings.rememberLiquidGlassCrystal(),
            isPowerSaveMode = powerSave,
            thermalStatus = thermal,
        )
    }

    /** iOS 26 리퀴드 글래스 강도 배율 (은은하게 0.72 / 균형 1.00 / 선명하게 1.32, 절전/발열 시 자동 완화, 비활성 시 0f) */
    @Composable
    fun intensityScale(): Float {
        if (!isEnabled()) return 0f
        val (powerSave, thermal) = rememberPowerThermalGuardrail()
        val base = CustomSettings.liquidGlassIntensityMultiplier(CustomSettings.rememberLiquidGlassTone())
        return effectiveGlassIntensityScale(base, powerSave, thermal)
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

    /** 비주얼라이저·셰이더용 크리스탈 프리즘 부스트 강도 (비활성 시 0f) */
    @Composable
    fun crystalVisualizerStrength(): Float {
        if (visualizerOpticsStrength() <= 0f || !isCrystalTone()) return 0f
        return intensityScale()
    }

    /** 현재 기기/설정에서 형제 HazeSource 샘플링이 활성화되어야 하는지 (절전/고발열 시 경량 유리 폴백) */
    @Composable
    fun shouldSampleBackdrop(): Boolean {
        val s = LocalAppSettings.current
        val (powerSave, thermal) = rememberPowerThermalGuardrail()
        if (shouldThrottleBackdropSampling(powerSave, thermal)) return false
        return CustomSettings.rememberExtendedLiquidGlass() &&
            glassSamplesThePage(Build.VERSION.SDK_INT, s.liquidGlass, s.frostedGlass)
    }

    /** 현재 트리에서 안전하게 분리된 형제 [HazeState]로 실시간 굴절 유리([GlassSurface])를 그릴 수 있는지 */
    @Composable
    fun isHazeReady(): Boolean = shouldSampleBackdrop() && LocalExtendedHazeState.current != null

    /**
     * 플레이어/오버레이 위 버튼·캡슐용 리퀴드 글래스 v2 컨테이너.
     * - [isHazeReady] == true: 실제 Haze 2.0 굴절 [GlassSurface] + 입체 렌즈 광학 크롬([liquidGlassChrome])
     * - false: 반투명 유리 폴백 + 입체 렌즈 광학 크롬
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
        val crystal = isCrystalTone()
        val scale = intensityScale().let { if (it <= 0f) 1f else it }
        val effectiveActive = active || pressed

        if (shouldSampleBackdrop() && haze != null) {
            val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(20.dp)
            val tintResolved = when {
                pressed && glassTint.isSpecified -> lerp(glassTint, Color.White, if (crystal) 0.12f else 0.08f)
                pressed -> Color.White.copy(alpha = if (crystal) 0.20f else 0.17f)
                crystal && !glassTint.isSpecified -> Color.White.copy(alpha = 0.05f)
                else -> glassTint
            }
            val chromeMod = if (enabled) {
                Modifier.liquidGlassChrome(
                    shape = rounded,
                    dark = true,
                    active = active,
                    pressed = pressed,
                    accentTint = accentTint,
                    intensity = scale,
                    crystal = crystal,
                )
            } else Modifier
            CompositionLocalProvider(LocalHazeState provides haze) {
                GlassSurface(
                    modifier = modifier,
                    shape = rounded,
                    tint = tintResolved,
                    onMedia = true,
                    elevation = elevation,
                    enhancedOverlay = false,
                    contentAlignment = contentAlignment,
                    chromeOverlay = chromeMod,
                    content = content,
                )
            }
        } else {
            val bgResolved = if (crystal && !effectiveActive) lerp(fallbackBg, CrystalIce, 0.06f) else fallbackBg
            Box(
                modifier = modifier
                    .clip(shape)
                    .background(bgResolved)
                    .then(
                        if (enabled) {
                            Modifier.liquidGlassChrome(
                                shape = shape,
                                dark = true,
                                active = active,
                                pressed = pressed,
                                accentTint = accentTint,
                                intensity = scale,
                                crystal = crystal,
                            )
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
     * 일반 페이지/시트 위(다크·라이트 테마 공용) 실시간 굴절 리퀴드 글래스 v2 컨테이너.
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
        val enabled = isEnabled()
        val crystal = isCrystalTone()
        val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(22.dp)
        val scale = intensityScale().let { if (it <= 0f) 1f else it }
        val chromeMod = if (enabled) {
            Modifier.liquidGlassChrome(
                shape = rounded,
                dark = dark,
                active = active,
                pressed = pressed,
                accentTint = accentTint,
                intensity = scale,
                crystal = crystal,
            )
        } else Modifier
        CompositionLocalProvider(LocalHazeState provides haze) {
            GlassSurface(
                modifier = modifier,
                shape = rounded,
                tint = tint,
                onMedia = false,
                elevation = elevation,
                enhancedOverlay = false,
                contentAlignment = contentAlignment,
                chromeOverlay = chromeMod,
                content = content,
            )
        }
    }

    /**
     * iOS 26 리퀴드 글래스 v2 상단 곡면 유리 메니스커스 + 하단 내부 반사 브러시.
     * - 일반 리퀴드 v2: 상단 곡면 렌즈 광원(0.0~0.44)과 하단 은은한 바운스 광채(0.84~1.0)
     * - 크리스탈 톤 ON: 탁한 백색 워시 대신 면도날처럼 선명한 다이아몬드/아이스 엣지 광택
     */
    @Composable
    fun topMeniscusBrush(
        dark: Boolean,
        active: Boolean = false,
        pressed: Boolean = false,
        intensity: Float = 1f,
        crystal: Boolean = isCrystalTone(),
    ): Brush {
        val s = intensity.coerceIn(0.5f, 1.4f)
        if (crystal) {
            return if (dark) {
                val topA = ((if (pressed) 0.24f else if (active) 0.19f else 0.145f) * s).coerceIn(0f, 0.34f)
                val midA = ((if (pressed) 0.07f else 0.045f) * s).coerceIn(0f, 0.14f)
                val botA = ((if (pressed) 0.11f else if (active) 0.08f else 0.055f) * s).coerceIn(0f, 0.16f)
                Brush.verticalGradient(
                    0.0f to CrystalDiamond.copy(alpha = topA),
                    0.07f to CrystalIce.copy(alpha = topA * 0.52f),
                    0.22f to CrystalCyan.copy(alpha = midA),
                    0.44f to Color.Transparent,
                    0.82f to Color.Transparent,
                    1.0f to CrystalIce.copy(alpha = botA),
                )
            } else {
                val topA = ((if (pressed) 0.54f else if (active) 0.44f else 0.36f) * s).coerceIn(0f, 0.68f)
                val midA = ((if (pressed) 0.16f else 0.10f) * s).coerceIn(0f, 0.24f)
                val botA = ((if (pressed) 0.22f else 0.14f) * s).coerceIn(0f, 0.30f)
                Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = topA),
                    0.08f to CrystalIce.copy(alpha = topA * 0.65f),
                    0.26f to CrystalSapphire.copy(alpha = midA * 0.55f),
                    0.46f to Color.Transparent,
                    0.84f to Color.Transparent,
                    1.0f to Color.White.copy(alpha = botA),
                )
            }
        }
        return if (dark) {
            val topA = ((if (pressed) 0.18f else if (active) 0.145f else 0.105f) * s).coerceIn(0f, 0.26f)
            val midA = ((if (pressed) 0.055f else 0.035f) * s).coerceIn(0f, 0.11f)
            val botA = ((if (pressed) 0.065f else if (active) 0.045f else 0.028f) * s).coerceIn(0f, 0.10f)
            Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = topA),
                0.10f to Color.White.copy(alpha = topA * 0.52f),
                0.24f to Color.White.copy(alpha = midA),
                0.44f to Color.Transparent,
                0.84f to Color.Transparent,
                1.0f to CrystalIce.copy(alpha = botA),
            )
        } else {
            val topA = ((if (pressed) 0.44f else if (active) 0.36f else 0.28f) * s).coerceIn(0f, 0.58f)
            val midA = ((if (pressed) 0.16f else 0.11f) * s).coerceIn(0f, 0.25f)
            val botA = ((if (pressed) 0.16f else 0.10f) * s).coerceIn(0f, 0.22f)
            Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = topA),
                0.14f to Color.White.copy(alpha = midA),
                0.42f to Color.Transparent,
                0.85f to Color.Transparent,
                1.0f to Color.White.copy(alpha = botA),
            )
        }
    }

    /**
     * 5-stop 입체 스페큘러 베벨 림 브러시 (리퀴드 글래스 v2 + 크리스탈 프리즘 색분산 확장).
     * - 일반 리퀴드 v2: 좌상단 키라이트 → 측면 얇은 유리 허리 → 우하단 커스틱 바운스
     * - 크리스탈 톤 ON: Ice White · Crystal Cyan · Pure Diamond · Prism Violet · Rose Sparkle 분산 림
     */
    @Composable
    fun specularRimBrush(
        dark: Boolean = LocalIsDark.current,
        active: Boolean = false,
        accentTint: Color = Color.Unspecified,
        intensity: Float = 1f,
        crystal: Boolean = isCrystalTone(),
    ): Brush {
        val s = intensity.coerceIn(0.5f, 1.4f)
        if (crystal) {
            val topCol = if (accentTint.isSpecified) lerp(Color.White, accentTint, 0.14f) else Color.White
            val cyanCol = if (accentTint.isSpecified) lerp(CrystalCyan, accentTint, 0.22f) else CrystalCyan
            val violetCol = if (accentTint.isSpecified) lerp(CrystalViolet, accentTint, 0.25f) else CrystalViolet
            val roseCol = if (accentTint.isSpecified) lerp(CrystalRose, accentTint, 0.20f) else CrystalRose
            return if (dark) {
                val peak = ((if (active) 0.72f else 0.54f) * s).coerceIn(0f, 0.90f)
                val facet = ((if (active) 0.44f else 0.30f) * s).coerceIn(0f, 0.62f)
                val waist = ((if (active) 0.18f else 0.11f) * s).coerceIn(0f, 0.30f)
                val bounce = ((if (active) 0.48f else 0.34f) * s).coerceIn(0f, 0.66f)
                Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to topCol.copy(alpha = peak),
                        0.18f to cyanCol.copy(alpha = facet),
                        0.40f to CrystalDiamond.copy(alpha = waist),
                        0.66f to violetCol.copy(alpha = facet * 0.85f),
                        0.85f to roseCol.copy(alpha = facet * 0.72f),
                        1.0f to CrystalIce.copy(alpha = bounce),
                    ),
                    start = Offset.Zero,
                    end = Offset(420f, 420f),
                )
            } else {
                val peak = ((if (active) 0.98f else 0.92f) * s).coerceIn(0f, 1f)
                val prismA = ((if (active) 0.66f else 0.48f) * s).coerceIn(0f, 0.85f)
                val midA = ((if (active) 0.36f else 0.24f) * s).coerceIn(0f, 0.55f)
                Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to Color.White.copy(alpha = peak),
                        0.22f to CrystalSapphire.copy(alpha = prismA),
                        0.48f to Color.White.copy(alpha = midA),
                        0.76f to violetCol.copy(alpha = prismA * 0.80f),
                        1.0f to roseCol.copy(alpha = prismA * 0.75f),
                    ),
                    start = Offset.Zero,
                    end = Offset(420f, 420f),
                )
            }
        }
        val topHighlightColor = if (accentTint.isSpecified) lerp(Color.White, accentTint, 0.12f) else Color.White
        val botBounceColor = if (accentTint.isSpecified) lerp(CrystalIce, accentTint, 0.24f) else CrystalIce
        return if (dark) {
            Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to topHighlightColor.copy(alpha = ((if (active) 0.54f else 0.38f) * s).coerceIn(0f, 0.78f)),
                    0.22f to Color.White.copy(alpha = ((if (active) 0.18f else 0.105f) * s).coerceIn(0f, 0.32f)),
                    0.50f to Color.White.copy(alpha = ((if (active) 0.06f else 0.032f) * s).coerceIn(0f, 0.14f)),
                    0.78f to Color.White.copy(alpha = ((if (active) 0.14f else 0.08f) * s).coerceIn(0f, 0.24f)),
                    1.0f to botBounceColor.copy(alpha = ((if (active) 0.30f else 0.19f) * s).coerceIn(0f, 0.46f)),
                ),
                start = Offset.Zero,
                end = Offset(360f, 360f),
            )
        } else {
            Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to topHighlightColor.copy(alpha = ((if (active) 0.98f else 0.90f) * s).coerceIn(0f, 1f)),
                    0.26f to Color.White.copy(alpha = ((if (active) 0.50f else 0.34f) * s).coerceIn(0f, 0.78f)),
                    0.58f to Color.White.copy(alpha = ((if (active) 0.18f else 0.11f) * s).coerceIn(0f, 0.32f)),
                    0.82f to Color.White.copy(alpha = ((if (active) 0.28f else 0.18f) * s).coerceIn(0f, 0.40f)),
                    1.0f to Color.Black.copy(alpha = ((if (active) 0.12f else 0.075f) * s).coerceIn(0f, 0.22f)),
                ),
                start = Offset.Zero,
                end = Offset(360f, 360f),
            )
        }
    }

    /**
     * Shape-aware 고성능 리퀴드 글래스 v2 & 크리스탈 톤 광학 크롬 오버레이 (`drawWithCache` 사용, 0 할당).
     * 1) 상단 곡면 메니스커스 + 좌상단 볼록 렌즈 스페큘러 아크
     * 2) 하단 내부 커스틱 바운스 리플렉션
     * 3) 크리스탈 톤 ON 시 대각선 커트 프리즘 패싯 반사 리본 + 내측 더블 리프랙션 림
     * 4) 대각선 광원 방향 외곽 스페큘러 베벨 림
     */
    fun Modifier.liquidGlassChrome(
        shape: Shape,
        dark: Boolean,
        active: Boolean = false,
        pressed: Boolean = false,
        accentTint: Color = Color.Unspecified,
        intensity: Float = 1f,
        crystal: Boolean = false,
        borderWidth: Dp = if (active || pressed) 1.05.dp else 0.88.dp,
    ): Modifier = this.drawWithCache {
        val w = size.width
        val h = size.height
        val s = intensity.coerceIn(0.5f, 1.4f)
        val effectiveActive = active || pressed
        val outline = shape.createOutline(size, layoutDirection, this)
        val clipPath = Path().apply {
            when (outline) {
                is Outline.Rectangle -> addRect(outline.rect)
                is Outline.Rounded -> addRoundRect(outline.roundRect)
                is Outline.Generic -> addPath(outline.path)
            }
        }
        val strokePx = borderWidth.toPx()
        val meniscusBrush = if (crystal) {
            if (dark) {
                val topA = ((if (pressed) 0.24f else if (active) 0.19f else 0.14f) * s).coerceIn(0f, 0.34f)
                val midA = ((if (pressed) 0.07f else 0.04f) * s).coerceIn(0f, 0.13f)
                Brush.verticalGradient(
                    0.0f to CrystalDiamond.copy(alpha = topA),
                    0.09f to CrystalIce.copy(alpha = topA * 0.48f),
                    0.26f to CrystalCyan.copy(alpha = midA),
                    0.46f to Color.Transparent,
                    startY = 0f,
                    endY = h * 0.48f,
                )
            } else {
                val topA = ((if (pressed) 0.52f else if (active) 0.42f else 0.34f) * s).coerceIn(0f, 0.66f)
                Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = topA),
                    0.12f to CrystalIce.copy(alpha = topA * 0.55f),
                    0.42f to Color.Transparent,
                    startY = 0f,
                    endY = h * 0.46f,
                )
            }
        } else {
            if (dark) {
                val topA = ((if (pressed) 0.17f else if (active) 0.14f else 0.10f) * s).coerceIn(0f, 0.25f)
                Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = topA),
                    0.16f to Color.White.copy(alpha = topA * 0.34f),
                    0.45f to Color.Transparent,
                    startY = 0f,
                    endY = h * 0.46f,
                )
            } else {
                val topA = ((if (pressed) 0.44f else if (active) 0.35f else 0.27f) * s).coerceIn(0f, 0.56f)
                Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = topA),
                    0.20f to Color.White.copy(alpha = topA * 0.38f),
                    0.45f to Color.Transparent,
                    startY = 0f,
                    endY = h * 0.46f,
                )
            }
        }

        val lensRadius = (min(w, h) * 0.92f).coerceAtLeast(12f)
        val lensCenter = Offset(w * 0.18f, h * 0.10f)
        val lensAlpha = ((if (crystal) 0.14f else 0.085f) * (if (pressed) 1.35f else if (active) 1.15f else 1f) * s).coerceIn(0f, 0.24f)
        val lensBrush = Brush.radialGradient(
            0.0f to (if (crystal) CrystalDiamond else Color.White).copy(alpha = lensAlpha),
            0.48f to (if (crystal) CrystalIce else Color.White).copy(alpha = lensAlpha * 0.35f),
            1.0f to Color.Transparent,
            center = lensCenter,
            radius = lensRadius,
        )

        val bounceColor = when {
            accentTint.isSpecified -> lerp(if (crystal) CrystalCyan else Color.White, accentTint, 0.34f)
            crystal -> CrystalCyan
            else -> CrystalIce
        }
        val bounceAlpha = ((if (crystal) 0.115f else 0.055f) * (if (effectiveActive) 1.3f else 1f) * s).coerceIn(0f, 0.19f)
        val causticBounceBrush = Brush.verticalGradient(
            0.0f to Color.Transparent,
            0.65f to bounceColor.copy(alpha = bounceAlpha * 0.45f),
            1.0f to bounceColor.copy(alpha = bounceAlpha),
            startY = h * 0.72f,
            endY = h,
        )

        val facetBrush = if (crystal) {
            val fa = ((if (effectiveActive) 0.14f else 0.095f) * s).coerceIn(0f, 0.20f)
            Brush.linearGradient(
                0.0f to Color.Transparent,
                0.34f to CrystalCyan.copy(alpha = fa * 0.45f),
                0.48f to Color.White.copy(alpha = fa),
                0.62f to CrystalViolet.copy(alpha = fa * 0.48f),
                1.0f to Color.Transparent,
                start = Offset(w * 0.05f, 0f),
                end = Offset(w * 0.85f, h),
            )
        } else null

        val rimBrush = if (crystal) {
            val topCol = if (accentTint.isSpecified) lerp(Color.White, accentTint, 0.14f) else Color.White
            val cyanCol = if (accentTint.isSpecified) lerp(CrystalCyan, accentTint, 0.22f) else CrystalCyan
            val violetCol = if (accentTint.isSpecified) lerp(CrystalViolet, accentTint, 0.25f) else CrystalViolet
            val roseCol = if (accentTint.isSpecified) lerp(CrystalRose, accentTint, 0.20f) else CrystalRose
            if (dark) {
                val peak = ((if (effectiveActive) 0.74f else 0.56f) * s).coerceIn(0f, 0.92f)
                val facet = ((if (effectiveActive) 0.46f else 0.32f) * s).coerceIn(0f, 0.64f)
                val waist = ((if (effectiveActive) 0.18f else 0.11f) * s).coerceIn(0f, 0.30f)
                val bounce = ((if (effectiveActive) 0.50f else 0.36f) * s).coerceIn(0f, 0.68f)
                Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to topCol.copy(alpha = peak),
                        0.18f to cyanCol.copy(alpha = facet),
                        0.40f to CrystalDiamond.copy(alpha = waist),
                        0.66f to violetCol.copy(alpha = facet * 0.85f),
                        0.85f to roseCol.copy(alpha = facet * 0.72f),
                        1.0f to CrystalIce.copy(alpha = bounce),
                    ),
                    start = Offset.Zero,
                    end = Offset(w, h),
                )
            } else {
                val peak = ((if (effectiveActive) 0.98f else 0.92f) * s).coerceIn(0f, 1f)
                val prismA = ((if (effectiveActive) 0.68f else 0.50f) * s).coerceIn(0f, 0.86f)
                val midA = ((if (effectiveActive) 0.36f else 0.24f) * s).coerceIn(0f, 0.55f)
                Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to Color.White.copy(alpha = peak),
                        0.22f to CrystalSapphire.copy(alpha = prismA),
                        0.48f to Color.White.copy(alpha = midA),
                        0.76f to violetCol.copy(alpha = prismA * 0.80f),
                        1.0f to roseCol.copy(alpha = prismA * 0.75f),
                    ),
                    start = Offset.Zero,
                    end = Offset(w, h),
                )
            }
        } else {
            val topHighlightColor = if (accentTint.isSpecified) lerp(Color.White, accentTint, 0.12f) else Color.White
            val botBounceColor = if (accentTint.isSpecified) lerp(CrystalIce, accentTint, 0.24f) else CrystalIce
            if (dark) {
                Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to topHighlightColor.copy(alpha = ((if (effectiveActive) 0.56f else 0.38f) * s).coerceIn(0f, 0.78f)),
                        0.22f to Color.White.copy(alpha = ((if (effectiveActive) 0.18f else 0.105f) * s).coerceIn(0f, 0.32f)),
                        0.50f to Color.White.copy(alpha = ((if (effectiveActive) 0.06f else 0.032f) * s).coerceIn(0f, 0.14f)),
                        0.78f to Color.White.copy(alpha = ((if (effectiveActive) 0.14f else 0.08f) * s).coerceIn(0f, 0.24f)),
                        1.0f to botBounceColor.copy(alpha = ((if (effectiveActive) 0.32f else 0.20f) * s).coerceIn(0f, 0.48f)),
                    ),
                    start = Offset.Zero,
                    end = Offset(w, h),
                )
            } else {
                Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to topHighlightColor.copy(alpha = ((if (effectiveActive) 0.98f else 0.90f) * s).coerceIn(0f, 1f)),
                        0.26f to Color.White.copy(alpha = ((if (effectiveActive) 0.50f else 0.34f) * s).coerceIn(0f, 0.78f)),
                        0.58f to Color.White.copy(alpha = ((if (effectiveActive) 0.18f else 0.11f) * s).coerceIn(0f, 0.32f)),
                        0.82f to Color.White.copy(alpha = ((if (effectiveActive) 0.28f else 0.18f) * s).coerceIn(0f, 0.40f)),
                        1.0f to Color.Black.copy(alpha = ((if (effectiveActive) 0.12f else 0.075f) * s).coerceIn(0f, 0.22f)),
                    ),
                    start = Offset.Zero,
                    end = Offset(w, h),
                )
            }
        }

        val innerRefractionAlpha = if (crystal) ((if (dark) 0.24f else 0.48f) * s).coerceIn(0f, 0.60f) else 0f
        val innerRefractionWidth = (strokePx * 2.2f)
        val pressedGlowAlpha = if (pressed) (if (crystal) 0.09f else 0.06f) else 0f

        onDrawWithContent {
            if (w > 2f && h > 2f) {
                clipPath(clipPath) {
                    drawRect(meniscusBrush, size = Size(w, h * 0.50f))
                    drawRect(lensBrush, blendMode = BlendMode.Screen)
                    drawRect(causticBounceBrush)
                    if (facetBrush != null) {
                        drawRect(facetBrush, blendMode = BlendMode.Screen)
                    }
                    if (pressedGlowAlpha > 0f) {
                        drawRect(Color.White.copy(alpha = pressedGlowAlpha))
                    }
                }
            }
            drawContent()
            if (w > 2f && h > 2f) {
                if (innerRefractionAlpha > 0.01f) {
                    clipPath(clipPath) {
                        drawOutline(
                            outline = outline,
                            color = Color.White.copy(alpha = innerRefractionAlpha),
                            style = Stroke(width = innerRefractionWidth),
                        )
                    }
                }
                drawOutline(
                    outline = outline,
                    brush = rimBrush,
                    style = Stroke(width = strokePx),
                )
            }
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
        val crystal = isCrystalTone()
        return this.border(
            width = if (crystal) width + 0.1.dp else width,
            brush = specularRimBrush(dark = dark, active = active, accentTint = accentTint, intensity = scale, crystal = crystal),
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
     * 플레이어 메인 앨범 표지 전용 유리 케이스 오버레이 (리퀴드 v2 + 크리스탈 톤):
     * 1) 표지 외곽 스페큘러 베벨 림 (크리스탈 톤 시 프리즘 색분산 베벨)
     * 2) 좌상단 모서리 유리 글린트 + 크리스탈 톤 우하단 대각 크로스 광택
     * 3) 곡 전환 좌우 스와이프 각도에 따라 표면을 가로지르는 대각선 유리/프리즘 반사광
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
        val crystal = isCrystalTone()
        val reduceMotion = s.reduceMotion
        val rimBrush = specularRimBrush(
            dark = true,
            active = crystal,
            accentTint = accentTint,
            intensity = scale * (if (crystal) 0.95f else 0.80f),
            crystal = crystal,
        )
        return this
            .border(if (crystal) 1.15.dp else 1.dp, rimBrush, shape)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val minSide = min(w, h).coerceAtLeast(1f)
                val glintBrush = Brush.radialGradient(
                    0.0f to (if (crystal) CrystalIce else Color.White),
                    0.45f to (if (crystal) CrystalCyan else Color.White).copy(alpha = 0.38f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.14f, h * 0.08f),
                    radius = minSide * 0.58f,
                )
                val botCrystalBrush = if (crystal) {
                    Brush.radialGradient(
                        0.0f to CrystalViolet,
                        0.50f to CrystalCyan.copy(alpha = 0.32f),
                        1.0f to Color.Transparent,
                        center = Offset(w * 0.86f, h * 0.90f),
                        radius = minSide * 0.44f,
                    )
                } else null
                val topMeniscusBrush = Brush.verticalGradient(
                    0.0f to Color.White,
                    0.16f to Color.Transparent,
                )
                onDrawWithContent {
                    drawContent()
                    val vis = visibility().coerceIn(0f, 1f)
                    if (vis <= 0.01f || w <= 4f || h <= 4f) return@onDrawWithContent
                    val energy = energyProvider().coerceIn(0f, 1f)

                    // 1. 좌상단 모서리 유리 글린트
                    val glintAlpha = (((if (crystal) 0.095f else 0.070f) + energy * (if (crystal) 0.045f else 0.032f)) * scale * vis)
                        .coerceIn(0f, if (crystal) 0.165f else 0.120f)
                    if (glintAlpha > 0.005f) {
                        drawRect(brush = glintBrush, alpha = glintAlpha, blendMode = BlendMode.Screen)
                    }

                    // 1b. 크리스탈 톤 ON: 우하단 대각선 프리즘 보조 커스틱 글린트
                    if (botCrystalBrush != null) {
                        val botGlint = ((0.055f + energy * 0.032f) * scale * vis).coerceIn(0f, 0.105f)
                        if (botGlint > 0.005f) {
                            drawRect(brush = botCrystalBrush, alpha = botGlint, blendMode = BlendMode.Screen)
                        }
                    }

                    // 2. 상단 모서리 메니스커스 미세 광택
                    val topAlpha = ((if (crystal) 0.072f else 0.052f) * scale * vis).coerceIn(0f, if (crystal) 0.10f else 0.075f)
                    drawRect(brush = topMeniscusBrush, alpha = topAlpha, blendMode = BlendMode.Screen)

                    // 3. 좌우 스와이프 시 각도에 맞춰 표지를 스치는 대각선 유리/프리즘 반사 리본
                    if (!reduceMotion) {
                        val swipeFrac = swipeFractionProvider().coerceIn(-1f, 1f)
                        val swipeMag = abs(swipeFrac)
                        if (swipeMag > 0.015f) {
                            val centerFrac = 0.5f - swipeFrac * 0.42f
                            val bandHalf = 0.24f
                            val cx = w * centerFrac
                            val sheenAlpha = (min(1f, swipeMag * 1.45f) * (if (crystal) 0.16f else 0.125f) * scale * vis).coerceIn(0f, 0.21f)
                            val ribbonBrush = if (crystal) {
                                Brush.linearGradient(
                                    0.0f to Color.Transparent,
                                    0.30f to CrystalCyan.copy(alpha = sheenAlpha * 0.55f),
                                    0.50f to Color.White.copy(alpha = sheenAlpha),
                                    0.70f to CrystalViolet.copy(alpha = sheenAlpha * 0.55f),
                                    1.0f to Color.Transparent,
                                    start = Offset(cx - w * bandHalf, 0f),
                                    end = Offset(cx + w * bandHalf, h),
                                )
                            } else {
                                Brush.linearGradient(
                                    0.0f to Color.Transparent,
                                    0.35f to Color.White.copy(alpha = sheenAlpha * 0.45f),
                                    0.5f to Color.White.copy(alpha = sheenAlpha),
                                    0.65f to Color.White.copy(alpha = sheenAlpha * 0.45f),
                                    1.0f to Color.Transparent,
                                    start = Offset(cx - w * bandHalf, 0f),
                                    end = Offset(cx + w * bandHalf, h),
                                )
                            }
                            drawRect(brush = ribbonBrush, blendMode = BlendMode.Screen)
                        }
                    }
                }
            }
    }

    /** 시트 등 Z축 상위 레이어 뒤쪽 배경에 적용하는 광학 가우시안 블러 반경(dp) */
    internal const val MODAL_BACKDROP_BLUR_DP = 34f

    /** 바텀 시트용 iOS 26 반투명 유리 배경색 (Android 12+ 34dp 배경 블러와 결합해 맑은 유리감 유지) */
    @Composable
    fun glassSheetContainerColor(fallback: Color = MaterialTheme.colorScheme.surfaceContainerLow): Color {
        if (!isEnabled()) return fallback
        val dark = LocalIsDark.current
        val crystal = isCrystalTone()
        val scale = intensityScale().coerceIn(0.6f, 1.35f)
        val hasHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val base = when {
            crystal && dark -> Color(0xFF0E1522)
            crystal -> Color(0xFFF3F8FF)
            dark -> Color(0xFF151921)
            else -> Color(0xFFF6F8FC)
        }
        val tintMix = if (crystal) (if (dark) 0.16f else 0.14f) else (if (dark) 0.12f else 0.18f)
        val mixed = lerp(base, MaterialTheme.colorScheme.surfaceContainerHigh, tintMix)
        val alpha = if (hasHardwareBlur) {
            if (dark) {
                (if (crystal) 0.66f else 0.72f) - (scale - 1f) * 0.03f
            } else {
                (if (crystal) 0.76f else 0.82f) - (scale - 1f) * 0.03f
            }.coerceIn(0.60f, 0.86f)
        } else {
            if (dark) {
                (if (crystal) 0.90f else 0.92f) - (scale - 1f) * 0.02f
            } else {
                (if (crystal) 0.93f else 0.95f) - (scale - 1f) * 0.02f
            }.coerceIn(0.88f, 0.96f)
        }
        return mixed.copy(alpha = alpha)
    }

    /**
     * AI 가사 해석·댓글 등 읽기 중심 시트용 광학 리퀴드 글래스 배경색.
     * - Android 12+: 뒤쪽 레이어에 34dp 가우시안 블러가 적용되므로 탁한 불투명 회색 대신
     *   맑은 반투명 유리(0.64~0.72)로 앨범 아트 색감과 네온 빛을 은은하게 투과시키면서 가독성을 확보합니다.
     * - Android 11 이하: 블러 미지원 기기용 안전 고불투명 폴백 유지.
     */
    @Composable
    fun glassReadingSheetContainerColor(fallback: Color = MaterialTheme.colorScheme.surfaceContainerLow): Color {
        val dark = LocalIsDark.current
        if (!isEnabled()) return fallback
        val crystal = isCrystalTone()
        val hasHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val base = when {
            crystal && dark -> Color(0xFF0B1220)
            crystal -> Color(0xFFF5FAFF)
            dark -> Color(0xFF10141D)
            else -> Color(0xFFF7FAFE)
        }
        val tintMix = if (dark) 0.12f else 0.14f
        val mixed = lerp(base, MaterialTheme.colorScheme.surfaceContainerHigh, tintMix)
        val alpha = if (hasHardwareBlur) {
            if (dark) (if (crystal) 0.64f else 0.70f) else (if (crystal) 0.74f else 0.80f)
        } else {
            if (dark) 0.93f else 0.95f
        }
        return mixed.copy(alpha = alpha)
    }

    /** 읽기 시트 뒤쪽 스크림: Android 12+에서는 34dp 블러가 글자를 녹여주므로 맑은 틴트만 적용 */
    @Composable
    fun readingSheetScrimColor(): Color {
        val dark = LocalIsDark.current
        val hasHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isEnabled()
        return if (hasHardwareBlur) {
            Color.Black.copy(alpha = if (dark) 0.26f else 0.18f)
        } else {
            Color.Black.copy(alpha = if (dark) 0.64f else 0.48f)
        }
    }

    /** 바텀 시트 상단 iOS 26 유리 드래그 핸들 */
    @Composable
    fun GlassDragHandle(modifier: Modifier = Modifier) {
        val dark = LocalIsDark.current
        val scheme = MaterialTheme.colorScheme
        val glassOn = isEnabled()
        val crystal = isCrystalTone()
        val scale = intensityScale()
        val fill = if (glassOn) {
            when {
                crystal && dark -> CrystalIce.copy(alpha = (0.44f * scale).coerceIn(0.30f, 0.56f))
                crystal -> Color.White.copy(alpha = 0.72f)
                dark -> Color.White.copy(alpha = (0.34f * scale).coerceIn(0.24f, 0.44f))
                else -> Color.Black.copy(alpha = (0.20f * scale).coerceIn(0.14f, 0.28f))
            }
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
                            m.border(
                                if (crystal) 0.8.dp else 0.6.dp,
                                if (crystal) specularRimBrush(dark = dark, active = true, intensity = scale * 0.85f, crystal = true)
                                else Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.34f else 0.62f), Color.White.copy(alpha = 0.08f))),
                                CircleShape,
                            )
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
        val crystal = isCrystalTone()
        return this
            .background(topMeniscusBrush(dark = dark, active = false, pressed = false, intensity = scale * (if (crystal) 0.74f else 0.58f), crystal = crystal), shape)
            .border(if (crystal) 1.05.dp else 0.85.dp, specularRimBrush(dark = dark, active = crystal, intensity = scale * (if (crystal) 0.90f else 0.74f), crystal = crystal), shape)
    }
}
