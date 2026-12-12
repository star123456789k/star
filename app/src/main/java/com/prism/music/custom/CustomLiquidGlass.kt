package com.prism.music.custom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RuntimeShader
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
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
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
import kotlin.math.max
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
     * 동심원 곡률(Concentric Corner Radius) 계산: `내부 반지름 = 외부 반지름 - 패딩`.
     * 카드 내부의 인용 박스·썸네일·배지 모서리가 외곽 카드와 평행하게 맞물리도록 보장합니다.
     */
    fun concentricRadius(outer: Dp, padding: Dp, min: Dp = 6.dp): Dp =
        (outer - padding).coerceAtLeast(min)

    /**
     * 앨범 커버 추출 색상을 다크/라이트 리퀴드 글래스 위에서 조화롭게 보정하는 순수 함수.
     * - 극단적 원색(고채도 빨강/노랑/초록)이 다크 유리 위에서 촌스럽게 튀지 않도록 채도를 완화합니다.
     * - 완전 검은색·완전 흰색 커버에서는 임의의 민트/시안을 섞지 않고 중립적 실버/화이트 톤으로 안전하게 수렴합니다.
     */
    fun harmonizeAccentForGlass(accent: Color, isDark: Boolean = true): Color {
        if (!accent.isSpecified) return if (isDark) Color(0xFFDDE3EE) else Color(0xFF3A4458)
        val r = accent.red.coerceIn(0f, 1f)
        val g = accent.green.coerceIn(0f, 1f)
        val b = accent.blue.coerceIn(0f, 1f)
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val l = (maxC + minC) * 0.5f
        val s = if (delta < 1e-4f) 0f else delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-4f)
        val h = when {
            delta < 1e-4f -> 0f
            maxC == r -> (((g - b) / delta) % 6f + 6f) % 6f * 60f
            maxC == g -> (((b - r) / delta) + 2f) * 60f
            else -> (((r - g) / delta) + 4f) * 60f
        }
        // 무채색(완전 흰색/검은색/회색 커버)은 인위적인 색상을 입히지 않고 깨끗한 중립 글래스 톤 유지
        if (s < 0.08f) {
            val neutralL = if (isDark) 0.78f else 0.36f
            return hslToColor(0f, 0.03f, neutralL, accent.alpha)
        }
        val harmonizedS = if (isDark) s.coerceIn(0.24f, 0.70f) else s.coerceIn(0.28f, 0.74f)
        // 노랑~연두(45°..115°)는 다크 모드에서 너무 눈부시지 않게 명도 상한을 살짝 눌러줍니다.
        val warmHighlightCap = if (h in 40f..115f) 0.70f else 0.75f
        val harmonizedL = if (isDark) {
            l.coerceIn(0.56f, warmHighlightCap)
        } else {
            l.coerceIn(0.32f, 0.52f)
        }
        return hslToColor(h, harmonizedS, harmonizedL, accent.alpha)
    }

    /**
     * 완전 흰색(100% 화이트) 등 고명도 커버 위에 흰색 텍스트/아이콘이 얹힐 때
     * WCAG AA 4.5:1 이상 대비를 보장하도록 배경 표면 색상의 상대 휘도(Relative Luminance)를 상한 클램핑합니다.
     */
    fun clampCoverSurfaceForWhiteText(coverColor: Color, maxLuminance: Float = 0.175f): Color {
        if (!coverColor.isSpecified) return Color(0xFF141820)
        val currentLum = coverColor.luminance()
        if (currentLum <= maxLuminance) return coverColor
        val darkAnchor = Color(0xFF10131A)
        var lo = 0f
        var hi = 1f
        repeat(10) {
            val mid = (lo + hi) * 0.5f
            val candidate = lerp(coverColor, darkAnchor, mid)
            if (candidate.luminance() > maxLuminance) lo = mid else hi = mid
        }
        return lerp(coverColor, darkAnchor, hi).copy(alpha = coverColor.alpha)
    }

    /**
     * 음각 다크 반투명 유리 채우기 (시트 내부 리스트 카드 · 가사 인용 박스 · 시크바 홈 공용).
     * 완전히 불투명한 검은 상자를 없애고 뒤쪽 배경/앨범 커버 색상이 5~10% 은은하게 비쳐 나오게 합니다.
     */
    fun recessedGlassFill(
        dark: Boolean,
        surfaceHint: Color = Color.Unspecified,
        alpha: Float = if (dark) 0.46f else 0.70f,
    ): Color {
        return if (dark) {
            val safeHint = if (surfaceHint.isSpecified) clampCoverSurfaceForWhiteText(surfaceHint, 0.16f) else Color(0xFF171C26)
            lerp(Color(0xFF0A0D13), safeHint, 0.22f).copy(alpha = alpha.coerceIn(0.28f, 0.72f))
        } else {
            val safeHint = if (surfaceHint.isSpecified) lerp(Color.White, surfaceHint, 0.08f) else Color(0xFFF3F5FA)
            safeHint.copy(alpha = alpha.coerceIn(0.55f, 0.88f))
        }
    }

    private fun specularGlassBorderStops(
        dark: Boolean,
        accentTint: Color = Color.Unspecified,
        elevated: Boolean = false,
    ): Array<Pair<Float, Color>> {
        val harmonized = if (accentTint.isSpecified) harmonizeAccentForGlass(accentTint, dark) else Color.Unspecified
        val topTint = if (harmonized.isSpecified) lerp(Color.White, harmonized, 0.22f) else Color.White
        val botTint = if (harmonized.isSpecified) lerp(Color.White, harmonized, 0.34f) else Color.White
        return if (dark) {
            val topA = if (elevated) 0.30f else if (harmonized.isSpecified) 0.32f else 0.25f
            val midA = if (elevated) 0.09f else if (harmonized.isSpecified) 0.12f else 0.07f
            val botA = if (elevated) 0.17f else if (harmonized.isSpecified) 0.20f else 0.14f
            arrayOf(
                0.0f to topTint.copy(alpha = topA),
                0.30f to Color.White.copy(alpha = midA * 1.35f),
                0.58f to Color.White.copy(alpha = midA),
                1.0f to botTint.copy(alpha = botA),
            )
        } else {
            val topA = if (elevated) 0.90f else 0.78f
            val midA = if (elevated) 0.28f else 0.20f
            val botA = if (elevated) 0.14f else 0.10f
            arrayOf(
                0.0f to topTint.copy(alpha = topA),
                0.42f to Color.White.copy(alpha = midA),
                1.0f to (if (harmonized.isSpecified) harmonized else Color.Black).copy(alpha = botA),
            )
        }
    }

    /**
     * 통일된 광원 방향(좌상단/상단 밝음 → 중간 은은함 → 하단 미세 바운스) 스페큘러 유리 테두리 브러시.
     * 균일한 1px 단색 테두리 대신 모든 카드·칩·시트·팝업에 동일한 빛의 방향감을 부여합니다.
     */
    fun specularGlassBorderBrush(
        dark: Boolean,
        accentTint: Color = Color.Unspecified,
        elevated: Boolean = false,
    ): Brush = Brush.linearGradient(
        colorStops = specularGlassBorderStops(dark = dark, accentTint = accentTint, elevated = elevated),
        start = Offset(0f, 0f),
        end = Offset(320f, 380f),
    )

    /**
     * 카드·칩·팝업·시트에 방향성 상단 스페큘러 그라데이션 테두리를 적용하는 공용 모디파이어.
     * 기울기 빛 반사 활성 시 Draw 단계(`onDrawWithContent`)에서만 기울기 값을 읽어 리컴포지션 0회를 보장합니다.
     */
    @Composable
    fun Modifier.specularGlassBorder(
        shape: Shape,
        dark: Boolean = LocalIsDark.current,
        width: Dp = 1.dp,
        accentTint: Color = Color.Unspecified,
        elevated: Boolean = false,
    ): Modifier {
        val tiltState = LocalGlassTiltState.current
        val stops = remember(dark, accentTint, elevated) {
            specularGlassBorderStops(dark = dark, accentTint = accentTint, elevated = elevated)
        }
        return this.drawWithCache {
            val w = size.width
            val h = size.height
            val strokePx = width.toPx()
            val outline = shape.createOutline(size, layoutDirection, this)
            val staticBrush = Brush.linearGradient(
                colorStops = stops,
                start = Offset.Zero,
                end = Offset(w.coerceAtLeast(1f), h.coerceAtLeast(1f)),
            )
            onDrawWithContent {
                drawContent()
                if (w > 2f && h > 2f) {
                    val tilt = tiltState.currentTilt()
                    if (GlassTiltReflection.isStatic(tilt)) {
                        drawOutline(
                            outline = outline,
                            brush = staticBrush,
                            style = Stroke(width = strokePx),
                        )
                    } else {
                        val (start, end) = GlassTiltReflection.computeSpecularGradientEndpoints(w, h, tilt)
                        val brush = Brush.linearGradient(colorStops = stops, start = start, end = end)
                        drawOutline(
                            outline = outline,
                            brush = brush,
                            style = Stroke(width = strokePx),
                        )
                        val sheen = GlassTiltReflection.computeGlassTiltSheen(tilt = tilt, dark = dark)
                        if (sheen.rimBoostAlpha > 0.01f) {
                            val glintBrush = Brush.linearGradient(
                                0.00f to Color.White.copy(alpha = sheen.rimBoostAlpha),
                                0.34f to Color.White.copy(alpha = sheen.rimBoostAlpha * 0.25f),
                                0.72f to Color.Transparent,
                                1.00f to Color.White.copy(alpha = sheen.rimBoostAlpha * 0.42f),
                                start = start,
                                end = end,
                            )
                            drawOutline(
                                outline = outline,
                                brush = glintBrush,
                                style = Stroke(width = strokePx * 1.15f),
                                blendMode = BlendMode.Screen,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun hslToColor(h: Float, s: Float, l: Float, alpha: Float): Color {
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
            alpha = alpha,
        )
    }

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
        return (CustomSettings.rememberExtendedLiquidGlass() || LocalPrismDesignTokens.current.isPrismSynth) &&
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
        val prismTokens = LocalPrismDesignTokens.current
        val isCrystalAny = prismTokens.isCrystalCut || (enabled && crystal)
        val crystalContent: @Composable BoxScope.() -> Unit = if (isCrystalAny) {
            {
                val baseStyle = androidx.compose.material3.LocalTextStyle.current
                CompositionLocalProvider(
                    androidx.compose.material3.LocalTextStyle provides baseStyle.copy(
                        shadow = PrismDesignTokens.CRYSTAL_READABILITY_SHADOW,
                    ),
                ) {
                    content()
                }
            }
        } else {
            content
        }

        if (prismTokens.isPrismSynth) {
            val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(20.dp)
            val isCrystalCut = prismTokens.isCrystalCut
            val synthChrome = Modifier.chromaticPrismOverlay(
                shape = rounded,
                active = active,
                pressed = pressed,
                accentTint = accentTint,
                scrimFloor = false,
            )
            val iconShadowMod = if (isCrystalCut && shape == CircleShape) {
                Modifier.crystalReadabilityIconShadow()
            } else {
                Modifier
            }
            if (shouldSampleBackdrop() && haze != null) {
                CompositionLocalProvider(LocalHazeState provides haze) {
                    GlassSurface(
                        modifier = modifier.then(iconShadowMod),
                        shape = rounded,
                        tint = Color.Transparent,
                        onMedia = true,
                        elevation = elevation,
                        enhancedOverlay = false,
                        scrimFloor = false,
                        contentAlignment = contentAlignment,
                        chromeOverlay = synthChrome,
                        content = crystalContent,
                    )
                }
            } else {
                Box(
                    modifier = modifier
                        .clip(shape)
                        .then(iconShadowMod)
                        .chromaticPrismOverlay(
                            shape = shape,
                            active = active,
                            pressed = pressed,
                            accentTint = accentTint,
                            scrimFloor = false,
                        ),
                    contentAlignment = contentAlignment,
                    content = crystalContent,
                )
            }
            return
        }

        if (shouldSampleBackdrop() && haze != null) {
            val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(20.dp)
            val tintResolved = when {
                crystal -> Color.Transparent
                pressed && glassTint.isSpecified -> lerp(glassTint, Color.White, 0.08f)
                pressed -> Color.White.copy(alpha = 0.17f)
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
                    scrimFloor = crystal,
                    contentAlignment = contentAlignment,
                    chromeOverlay = chromeMod,
                    content = crystalContent,
                )
            }
        } else {
            val bgResolved = when {
                !enabled -> Color.Black.copy(alpha = if (effectiveActive) 0.42f else 0.24f)
                crystal -> Color.Black.copy(alpha = if (effectiveActive) 0.28f else 0.24f)
                else -> fallbackBg
            }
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
                            Modifier
                        },
                    ),
                contentAlignment = contentAlignment,
                content = crystalContent,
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
        val prismSynth = LocalPrismDesignTokens.current.isPrismSynth
        val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(22.dp)
        val scale = intensityScale().let { if (it <= 0f) 1f else it }
        val chromeMod = when {
            prismSynth -> Modifier.chromaticPrismOverlay(
                shape = rounded,
                accentColor = accentTint,
                active = active,
                pressed = pressed,
            )
            enabled -> Modifier.liquidGlassChrome(
                shape = rounded,
                dark = dark,
                active = active,
                pressed = pressed,
                accentTint = accentTint,
                intensity = scale,
                crystal = crystal,
            )
            else -> Modifier
        }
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
        val scheme = MaterialTheme.colorScheme
        val dynAccent = harmonizeAccentForGlass(scheme.primary, dark)
        if (crystal) {
            return if (dark) {
                val topA = ((if (pressed) 0.24f else if (active) 0.19f else 0.145f) * s).coerceIn(0f, 0.34f)
                val midA = ((if (pressed) 0.065f else 0.04f) * s).coerceIn(0f, 0.13f)
                val botA = ((if (pressed) 0.105f else if (active) 0.075f else 0.05f) * s).coerceIn(0f, 0.15f)
                Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = topA),
                    0.08f to lerp(Color.White, dynAccent, 0.22f).copy(alpha = topA * 0.50f),
                    0.22f to dynAccent.copy(alpha = midA),
                    0.44f to Color.Transparent,
                    0.82f to Color.Transparent,
                    1.0f to lerp(Color.White, dynAccent, 0.30f).copy(alpha = botA),
                )
            } else {
                val topA = ((if (pressed) 0.54f else if (active) 0.44f else 0.36f) * s).coerceIn(0f, 0.68f)
                val midA = ((if (pressed) 0.14f else 0.09f) * s).coerceIn(0f, 0.22f)
                val botA = ((if (pressed) 0.22f else 0.14f) * s).coerceIn(0f, 0.30f)
                Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = topA),
                    0.08f to lerp(Color.White, dynAccent, 0.14f).copy(alpha = topA * 0.65f),
                    0.26f to dynAccent.copy(alpha = midA * 0.45f),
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
                1.0f to lerp(Color.White, dynAccent, 0.18f).copy(alpha = botA),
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

    private fun specularRimStops(
        dark: Boolean,
        active: Boolean,
        accentTint: Color,
        intensity: Float,
        crystal: Boolean,
        schemePrimary: Color,
        schemeSecondary: Color,
        schemeTertiary: Color,
    ): Array<Pair<Float, Color>> {
        val s = intensity.coerceIn(0.5f, 1.4f)
        val dynPrimary = harmonizeAccentForGlass(if (accentTint.isSpecified) accentTint else schemePrimary, dark)
        val dynSecondary = harmonizeAccentForGlass(schemeSecondary, dark)
        val dynTertiary = harmonizeAccentForGlass(schemeTertiary, dark)
        if (crystal) {
            val topCol = lerp(Color.White, dynPrimary, 0.16f)
            val prismA = lerp(dynPrimary, Color.White, 0.24f)
            val prismB = lerp(dynSecondary, Color.White, 0.22f)
            val prismC = lerp(dynTertiary, Color.White, 0.26f)
            return if (dark) {
                val peak = ((if (active) 0.68f else 0.50f) * s).coerceIn(0f, 0.88f)
                val facet = ((if (active) 0.40f else 0.26f) * s).coerceIn(0f, 0.58f)
                val waist = ((if (active) 0.16f else 0.10f) * s).coerceIn(0f, 0.28f)
                val bounce = ((if (active) 0.42f else 0.30f) * s).coerceIn(0f, 0.62f)
                arrayOf(
                    0.0f to topCol.copy(alpha = peak),
                    0.18f to prismA.copy(alpha = facet),
                    0.42f to Color.White.copy(alpha = waist),
                    0.68f to prismB.copy(alpha = facet * 0.84f),
                    0.86f to prismC.copy(alpha = facet * 0.72f),
                    1.0f to lerp(Color.White, dynPrimary, 0.22f).copy(alpha = bounce),
                )
            } else {
                val peak = ((if (active) 0.98f else 0.90f) * s).coerceIn(0f, 1f)
                val facet = ((if (active) 0.58f else 0.42f) * s).coerceIn(0f, 0.80f)
                val midA = ((if (active) 0.34f else 0.22f) * s).coerceIn(0f, 0.52f)
                arrayOf(
                    0.0f to Color.White.copy(alpha = peak),
                    0.22f to prismA.copy(alpha = facet),
                    0.48f to Color.White.copy(alpha = midA),
                    0.76f to prismB.copy(alpha = facet * 0.78f),
                    1.0f to prismC.copy(alpha = facet * 0.70f),
                )
            }
        }
        val topHighlightColor = if (accentTint.isSpecified) lerp(Color.White, dynPrimary, 0.16f) else Color.White
        val botBounceColor = if (accentTint.isSpecified) lerp(Color.White, dynPrimary, 0.28f) else lerp(Color.White, dynSecondary, 0.14f)
        return if (dark) {
            arrayOf(
                0.0f to topHighlightColor.copy(alpha = ((if (active) 0.52f else 0.36f) * s).coerceIn(0f, 0.76f)),
                0.22f to Color.White.copy(alpha = ((if (active) 0.18f else 0.105f) * s).coerceIn(0f, 0.32f)),
                0.50f to Color.White.copy(alpha = ((if (active) 0.06f else 0.036f) * s).coerceIn(0f, 0.14f)),
                0.78f to Color.White.copy(alpha = ((if (active) 0.14f else 0.08f) * s).coerceIn(0f, 0.24f)),
                1.0f to botBounceColor.copy(alpha = ((if (active) 0.28f else 0.18f) * s).coerceIn(0f, 0.44f)),
            )
        } else {
            arrayOf(
                0.0f to topHighlightColor.copy(alpha = ((if (active) 0.98f else 0.88f) * s).coerceIn(0f, 1f)),
                0.26f to Color.White.copy(alpha = ((if (active) 0.48f else 0.32f) * s).coerceIn(0f, 0.74f)),
                0.58f to Color.White.copy(alpha = ((if (active) 0.18f else 0.11f) * s).coerceIn(0f, 0.32f)),
                0.82f to Color.White.copy(alpha = ((if (active) 0.26f else 0.16f) * s).coerceIn(0f, 0.38f)),
                1.0f to Color.Black.copy(alpha = ((if (active) 0.12f else 0.075f) * s).coerceIn(0f, 0.22f)),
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
        val scheme = MaterialTheme.colorScheme
        val stops = specularRimStops(
            dark = dark,
            active = active,
            accentTint = accentTint,
            intensity = intensity,
            crystal = crystal,
            schemePrimary = scheme.primary,
            schemeSecondary = scheme.secondary,
            schemeTertiary = scheme.tertiary,
        )
        val endCoord = if (crystal) 420f else 360f
        return Brush.linearGradient(
            colorStops = stops,
            start = Offset.Zero,
            end = Offset(endCoord, endCoord),
        )
    }

    /**
     * Shape-aware 고성능 리퀴드 글래스 v2 & 크리스탈 톤 광학 크롬 오버레이 (`drawWithCache` 사용).
     * 1) 상단 곡면 메니스커스 + 좌상단 볼록 렌즈 스페큘러 아크 (기울기 빛 반사 시 Draw 단계에서만 부드럽게 이동)
     * 2) 하단 내부 커스틱 바운스 리플렉션
     * 3) 크리스탈 톤 ON 시 대각선 커트 프리즘 패싯 반사 리본 + 내측 더블 리프랙션 림
     * 4) 대각선 광원 방향 외곽 스페큘러 베벨 림 (기울기 빛 반사 시 Draw 단계에서만 각도 이동, 리컴포지션 0회)
     */
    @Composable
    fun Modifier.liquidGlassChrome(
        shape: Shape,
        dark: Boolean,
        active: Boolean = false,
        pressed: Boolean = false,
        accentTint: Color = Color.Unspecified,
        intensity: Float = 1f,
        crystal: Boolean = false,
        borderWidth: Dp = if (active || pressed) 1.05.dp else 0.88.dp,
    ): Modifier {
        val tiltState = LocalGlassTiltState.current
        return this.drawWithCache {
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
                    val topA = ((if (pressed) 0.14f else if (active) 0.11f else 0.08f) * s).coerceIn(0f, 0.19f)
                    val midA = ((if (pressed) 0.04f else 0.022f) * s).coerceIn(0f, 0.07f)
                    Brush.verticalGradient(
                        0.0f to CrystalDiamond.copy(alpha = topA),
                        0.09f to CrystalIce.copy(alpha = topA * 0.45f),
                        0.26f to CrystalCyan.copy(alpha = midA),
                        0.46f to Color.Transparent,
                        startY = 0f,
                        endY = h * 0.48f,
                    )
                } else {
                    val topA = ((if (pressed) 0.42f else if (active) 0.34f else 0.26f) * s).coerceIn(0f, 0.54f)
                    Brush.verticalGradient(
                        0.0f to Color.White.copy(alpha = topA),
                        0.12f to CrystalIce.copy(alpha = topA * 0.50f),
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
            val lensBase = if (crystal && dark) 0.065f else if (crystal) 0.10f else 0.085f
            val lensAlpha = (lensBase * (if (pressed) 1.30f else if (active) 1.12f else 1f) * s).coerceIn(0f, if (crystal && dark) 0.11f else 0.20f)
            val lensBrush = Brush.radialGradient(
                0.0f to (if (crystal) CrystalDiamond else Color.White).copy(alpha = lensAlpha),
                0.48f to (if (crystal) CrystalIce else Color.White).copy(alpha = lensAlpha * 0.35f),
                1.0f to Color.Transparent,
                center = lensCenter,
                radius = lensRadius,
            )

            val harmonizedAccent = if (accentTint.isSpecified) harmonizeAccentForGlass(accentTint, dark) else Color.Unspecified
            val bounceColor = when {
                harmonizedAccent.isSpecified -> lerp(Color.White, harmonizedAccent, 0.38f)
                crystal -> CrystalDiamond
                else -> Color.White
            }
            val bounceBase = if (crystal && dark) 0.055f else if (crystal) 0.085f else 0.055f
            val bounceAlpha = (bounceBase * (if (effectiveActive) 1.25f else 1f) * s).coerceIn(0f, if (crystal && dark) 0.09f else 0.16f)
            val causticBounceBrush = Brush.verticalGradient(
                0.0f to Color.Transparent,
                0.65f to bounceColor.copy(alpha = bounceAlpha * 0.45f),
                1.0f to bounceColor.copy(alpha = bounceAlpha),
                startY = h * 0.72f,
                endY = h,
            )

            val facetBrush = if (crystal) {
                val fa = ((if (dark) { if (effectiveActive) 0.070f else 0.045f } else { if (effectiveActive) 0.11f else 0.075f }) * s)
                    .coerceIn(0f, if (dark) 0.10f else 0.16f)
                val facetLeft = if (harmonizedAccent.isSpecified) harmonizedAccent else CrystalDiamond
                val facetRight = if (harmonizedAccent.isSpecified) lerp(harmonizedAccent, Color.White, 0.35f) else CrystalIce
                Brush.linearGradient(
                    0.0f to Color.Transparent,
                    0.34f to facetLeft.copy(alpha = fa * 0.45f),
                    0.48f to Color.White.copy(alpha = fa),
                    0.62f to facetRight.copy(alpha = fa * 0.48f),
                    1.0f to Color.Transparent,
                    start = Offset(w * 0.05f, 0f),
                    end = Offset(w * 0.85f, h),
                )
            } else null

            val rimStops: Array<Pair<Float, Color>> = if (crystal) {
                val topCol = if (harmonizedAccent.isSpecified) lerp(Color.White, harmonizedAccent, 0.16f) else Color.White
                val accentCol = if (harmonizedAccent.isSpecified) harmonizedAccent else CrystalDiamond
                val softAccentCol = if (harmonizedAccent.isSpecified) lerp(harmonizedAccent, Color.White, 0.38f) else CrystalIce
                if (dark) {
                    val peak = ((if (effectiveActive) 0.70f else 0.52f) * s).coerceIn(0f, 0.88f)
                    val facet = ((if (effectiveActive) 0.42f else 0.28f) * s).coerceIn(0f, 0.60f)
                    val waist = ((if (effectiveActive) 0.16f else 0.10f) * s).coerceIn(0f, 0.28f)
                    val bounce = ((if (effectiveActive) 0.44f else 0.30f) * s).coerceIn(0f, 0.62f)
                    arrayOf(
                        0.0f to topCol.copy(alpha = peak),
                        0.20f to accentCol.copy(alpha = facet),
                        0.45f to Color.White.copy(alpha = waist),
                        0.76f to softAccentCol.copy(alpha = facet * 0.80f),
                        1.0f to Color.White.copy(alpha = bounce),
                    )
                } else {
                    val peak = ((if (effectiveActive) 0.98f else 0.92f) * s).coerceIn(0f, 1f)
                    val prismA = ((if (effectiveActive) 0.60f else 0.44f) * s).coerceIn(0f, 0.82f)
                    val midA = ((if (effectiveActive) 0.34f else 0.22f) * s).coerceIn(0f, 0.52f)
                    arrayOf(
                        0.0f to Color.White.copy(alpha = peak),
                        0.24f to accentCol.copy(alpha = prismA * 0.70f),
                        0.50f to Color.White.copy(alpha = midA),
                        0.82f to softAccentCol.copy(alpha = prismA * 0.62f),
                        1.0f to Color.Black.copy(alpha = 0.10f),
                    )
                }
            } else {
                val topHighlightColor = if (harmonizedAccent.isSpecified) lerp(Color.White, harmonizedAccent, 0.14f) else Color.White
                val botBounceColor = if (harmonizedAccent.isSpecified) lerp(Color.White, harmonizedAccent, 0.28f) else Color.White
                if (dark) {
                    arrayOf(
                        0.0f to topHighlightColor.copy(alpha = ((if (effectiveActive) 0.54f else 0.36f) * s).coerceIn(0f, 0.76f)),
                        0.22f to Color.White.copy(alpha = ((if (effectiveActive) 0.18f else 0.105f) * s).coerceIn(0f, 0.32f)),
                        0.50f to Color.White.copy(alpha = ((if (effectiveActive) 0.06f else 0.036f) * s).coerceIn(0f, 0.14f)),
                        0.78f to Color.White.copy(alpha = ((if (effectiveActive) 0.14f else 0.08f) * s).coerceIn(0f, 0.24f)),
                        1.0f to botBounceColor.copy(alpha = ((if (effectiveActive) 0.28f else 0.18f) * s).coerceIn(0f, 0.44f)),
                    )
                } else {
                    arrayOf(
                        0.0f to topHighlightColor.copy(alpha = ((if (effectiveActive) 0.98f else 0.90f) * s).coerceIn(0f, 1f)),
                        0.26f to Color.White.copy(alpha = ((if (effectiveActive) 0.48f else 0.32f) * s).coerceIn(0f, 0.76f)),
                        0.58f to Color.White.copy(alpha = ((if (effectiveActive) 0.18f else 0.11f) * s).coerceIn(0f, 0.32f)),
                        0.82f to Color.White.copy(alpha = ((if (effectiveActive) 0.28f else 0.18f) * s).coerceIn(0f, 0.40f)),
                        1.0f to Color.Black.copy(alpha = ((if (effectiveActive) 0.12f else 0.075f) * s).coerceIn(0f, 0.22f)),
                    )
                }
            }
            val staticRimBrush = Brush.linearGradient(
                colorStops = rimStops,
                start = Offset.Zero,
                end = Offset(w, h),
            )

            val innerRefractionAlpha = if (crystal) ((if (dark) 0.24f else 0.48f) * s).coerceIn(0f, 0.60f) else 0f
            val innerRefractionWidth = (strokePx * 2.2f)
            val pressedGlowAlpha = if (pressed) (if (crystal) 0.09f else 0.06f) else 0f

            val sheenTint = when {
                harmonizedAccent.isSpecified -> lerp(Color.White, harmonizedAccent, 0.32f)
                crystal -> CrystalIce
                else -> Color.White
            }

            onDrawWithContent {
                val tilt = tiltState.currentTilt()
                val staticTilt = GlassTiltReflection.isStatic(tilt)
                val tiltSheen = if (staticTilt) null else GlassTiltReflection.computeGlassTiltSheen(
                    tilt = tilt,
                    intensityScale = s,
                    dark = dark,
                )
                if (w > 2f && h > 2f) {
                    clipPath(clipPath) {
                        drawRect(meniscusBrush, size = Size(w, h * 0.50f))
                        if (staticTilt) {
                            drawRect(lensBrush, blendMode = BlendMode.Screen)
                        } else {
                            val shifted = GlassTiltReflection.computeLensHighlightCenter(w, h, tilt)
                            val dx = shifted.x - lensCenter.x
                            val dy = shifted.y - lensCenter.y
                            translate(left = dx, top = dy) {
                                drawRect(
                                    brush = lensBrush,
                                    topLeft = Offset(-dx, -dy),
                                    size = Size(w, h),
                                    blendMode = BlendMode.Screen,
                                )
                            }
                            if (tiltSheen != null && tiltSheen.sheenAlpha > 0.008f) {
                                val sf = tiltSheen.sweepFrac
                                val edgeL = ((sf + 0.45f) / 0.55f).coerceIn(0f, 1f)
                                val edgeR = ((1.45f - sf) / 0.55f).coerceIn(0f, 1f)
                                val edgeAtten = (edgeL * edgeL * (3f - 2f * edgeL)) * (edgeR * edgeR * (3f - 2f * edgeR))
                                val sa = (tiltSheen.sheenAlpha * (0.38f + 0.62f * edgeAtten)).coerceIn(0f, 0.26f)
                                if (sa > 0.006f) {
                                    val cx = w * sf
                                    val bandHalf = max(w * 0.52f, min(w, h) * 0.78f)
                                    val sweepBrush = Brush.linearGradient(
                                        0.00f to Color.Transparent,
                                        0.14f to sheenTint.copy(alpha = sa * 0.10f),
                                        0.28f to sheenTint.copy(alpha = sa * 0.34f),
                                        0.40f to Color.White.copy(alpha = sa * 0.72f),
                                        0.50f to Color.White.copy(alpha = sa),
                                        0.60f to Color.White.copy(alpha = sa * 0.70f),
                                        0.72f to sheenTint.copy(alpha = sa * 0.32f),
                                        0.86f to sheenTint.copy(alpha = sa * 0.09f),
                                        1.00f to Color.Transparent,
                                        start = Offset(cx - bandHalf, -h * 0.12f),
                                        end = Offset(cx + bandHalf, h * 1.12f),
                                    )
                                    drawRect(brush = sweepBrush, blendMode = BlendMode.Screen)
                                }
                            }
                        }
                        drawRect(causticBounceBrush)
                        if (facetBrush != null) {
                            if (staticTilt) {
                                drawRect(facetBrush, blendMode = BlendMode.Screen)
                            } else {
                                val fdx = tilt.x * w * 0.64f
                                val fdy = tilt.y * h * 0.38f
                                translate(left = fdx, top = fdy) {
                                    drawRect(
                                        brush = facetBrush,
                                        topLeft = Offset(-fdx, -fdy),
                                        size = Size(w, h),
                                        blendMode = BlendMode.Screen,
                                    )
                                }
                            }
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
                    if (staticTilt) {
                        drawOutline(
                            outline = outline,
                            brush = staticRimBrush,
                            style = Stroke(width = strokePx),
                        )
                    } else {
                        val (start, end) = GlassTiltReflection.computeSpecularGradientEndpoints(w, h, tilt)
                        val activeRimBrush = Brush.linearGradient(colorStops = rimStops, start = start, end = end)
                        drawOutline(
                            outline = outline,
                            brush = activeRimBrush,
                            style = Stroke(width = strokePx),
                        )
                        if (tiltSheen != null && tiltSheen.rimBoostAlpha > 0.01f) {
                            val boost = tiltSheen.rimBoostAlpha
                            val edgeGlint = Brush.linearGradient(
                                0.00f to Color.White.copy(alpha = boost),
                                0.30f to sheenTint.copy(alpha = boost * 0.32f),
                                0.72f to Color.Transparent,
                                1.00f to sheenTint.copy(alpha = boost * 0.45f),
                                start = start,
                                end = end,
                            )
                            drawOutline(
                                outline = outline,
                                brush = edgeGlint,
                                style = Stroke(width = strokePx * 1.15f),
                                blendMode = BlendMode.Screen,
                            )
                        }
                    }
                }
            }
        }
    }

    /** 확장 리퀴드 글래스 활성 시 표면에 입체 굴절 광택 테두리를 입힙니다 (기울기 빛 반사 Draw 단계 전용). */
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
        val scheme = MaterialTheme.colorScheme
        val tiltState = LocalGlassTiltState.current
        val stops = remember(dark, active, accentTint, scale, crystal, scheme.primary, scheme.secondary, scheme.tertiary) {
            specularRimStops(
                dark = dark,
                active = active,
                accentTint = accentTint,
                intensity = scale,
                crystal = crystal,
                schemePrimary = scheme.primary,
                schemeSecondary = scheme.secondary,
                schemeTertiary = scheme.tertiary,
            )
        }
        val strokeDp = if (crystal) width + 0.1.dp else width
        return this.drawWithCache {
            val w = size.width
            val h = size.height
            val strokePx = strokeDp.toPx()
            val outline = shape.createOutline(size, layoutDirection, this)
            val staticBrush = Brush.linearGradient(
                colorStops = stops,
                start = Offset.Zero,
                end = Offset(w.coerceAtLeast(1f), h.coerceAtLeast(1f)),
            )
            onDrawWithContent {
                drawContent()
                if (w > 2f && h > 2f) {
                    val tilt = tiltState.currentTilt()
                    if (GlassTiltReflection.isStatic(tilt)) {
                        drawOutline(
                            outline = outline,
                            brush = staticBrush,
                            style = Stroke(width = strokePx),
                        )
                    } else {
                        val (start, end) = GlassTiltReflection.computeSpecularGradientEndpoints(w, h, tilt)
                        val brush = Brush.linearGradient(colorStops = stops, start = start, end = end)
                        drawOutline(
                            outline = outline,
                            brush = brush,
                            style = Stroke(width = strokePx),
                        )
                        val sheen = GlassTiltReflection.computeGlassTiltSheen(tilt = tilt, intensityScale = scale, dark = dark)
                        if (sheen.rimBoostAlpha > 0.01f) {
                            val edgeGlint = Brush.linearGradient(
                                0.00f to Color.White.copy(alpha = sheen.rimBoostAlpha),
                                0.34f to Color.White.copy(alpha = sheen.rimBoostAlpha * 0.25f),
                                0.72f to Color.Transparent,
                                1.00f to Color.White.copy(alpha = sheen.rimBoostAlpha * 0.42f),
                                start = start,
                                end = end,
                            )
                            drawOutline(
                                outline = outline,
                                brush = edgeGlint,
                                style = Stroke(width = strokePx * 1.15f),
                                blendMode = BlendMode.Screen,
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * 터치 시 물방울처럼 살짝 눌리며 탄성 있게 복원되는 iOS 26 리퀴드 프레스 모디파이어.
     */
    @Composable
    fun Modifier.liquidGlassPress(
        interactionSource: MutableInteractionSource,
        enabled: Boolean = true,
        scaleDown: Float = LiquidCapsuleMotion.BUTTON_PRESS_SCALE,
    ): Modifier {
        val reduceMotion = LocalAppSettings.current.reduceMotion
        if (!enabled || reduceMotion || !isEnabled()) return this
        val pressed by interactionSource.collectIsPressedAsState()
        val scaleState = animateFloatAsState(
            targetValue = if (pressed) scaleDown else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
            label = "liquidGlassPress",
        )
        return this.graphicsLayer {
            val s = scaleState.value
            scaleX = s
            scaleY = s
        }
    }

    /**
     * 메인 플레이어 앨범 커버 전용 3D 홀로그래픽 포일 카드 틸트 모디파이어:
     * - '기울기 빛 반사'의 [LocalGlassTiltState] 상대 기울기 홀더를 추가 센서 등록 없이 재사용
     * - 오직 `graphicsLayer` 드로우 단계에서만 기울기 값을 읽어 상위 리컴포지션 0회 유지
     * - `rotationX`/`rotationY` 최대 `±12f`도 (민감도 2.6배), `cameraDistance = 9f * density`로 선명한 3D 원근감 구현
     * - 토글 OFF, 성능 모드 ON, 모션 줄이기 ON, 백그라운드 전환 시 즉시 0도 복귀
     */
    @Composable
    fun Modifier.coverHolographicTilt(
        enabled: Boolean = true,
        weightProvider: () -> Float = { 1f },
    ): Modifier {
        if (!enabled || !isEnabled() || !CustomSettings.rememberGlassTiltReflection()) return this
        val s = LocalAppSettings.current
        if (s.performanceMode || s.performancePauses(PerformancePart.GLASS) || s.reduceMotion) return this
        val tiltState = LocalGlassTiltState.current
        return this.graphicsLayer {
            val (rotX, rotY) = GlassTiltReflection.computeCoverTiltAngles(
                tilt = tiltState.currentTilt(),
                weight = weightProvider(),
            )
            rotationX = rotX
            rotationY = rotY
            cameraDistance = GlassTiltReflection.COVER_CAMERA_DISTANCE_MULTIPLIER * density
        }
    }

    /**
     * 플레이어 메인 앨범 표지 전용 3D 홀로그래픽 포일 카드 + 유리 케이스 오버레이:
     * 1) 표지 외곽 스페큘러 베벨 림 (기울기 빛 반사 시 Draw 단계에서만 회전 + 엣지 글린트)
     * 2) 좌상단 모서리 유리 글린트 + 크리스탈 톤 우하단 대각 크로스 광택
     * 3) 기울기 연동 2중 홀로그래픽 포일 오버레이 (`-40% ~ 140%` 풀 스윕):
     *    - 레이어 1 (무지개 포일): 청록·테마색·마젠타·골드 대각선 프리즘 그라데이션 + `BlendMode.ColorDodge` (0.28f~0.42f, 강도 연동)
     *    - 레이어 2 (스포트라이트 글레어): 기울기를 따라 이동하는 원형 흰 조명 (`White 45% -> 0%`, `BlendMode.Screen`)
     */
    @Composable
    fun Modifier.coverGlassOverlay(
        shape: Shape,
        energyProvider: () -> Float,
        swipeFractionProvider: () -> Float,
        accentTint: Color = Color.Unspecified,
        visibility: () -> Float = { 1f },
    ): Modifier {
        val coverSheenOn = CustomSettings.rememberGlassCoverSheen()
        val tiltReflectionOn = CustomSettings.rememberGlassTiltReflection()
        if (!isEnabled() || (!coverSheenOn && !tiltReflectionOn)) return this
        val s = LocalAppSettings.current
        if (s.performanceMode || s.performancePauses(PerformancePart.GLASS)) return this
        val scale = intensityScale().coerceIn(0.5f, 1.4f)
        val crystal = isCrystalTone()
        val reduceMotion = s.reduceMotion
        val scheme = MaterialTheme.colorScheme
        val tiltState = LocalGlassTiltState.current
        val prismTokens = LocalPrismDesignTokens.current
        val prismSynthOn = prismTokens.isPrismSynth
        val prismDisp = prismTokens.prismDispersionScale
        val foilThemeColor = remember(accentTint, scheme.primary) {
            val base = if (accentTint.isSpecified) accentTint else scheme.primary
            harmonizeAccentForGlass(base, isDark = true)
        }
        val rimStops = remember(crystal, accentTint, scale, scheme.primary, scheme.secondary, scheme.tertiary) {
            specularRimStops(
                dark = true,
                active = crystal,
                accentTint = accentTint,
                intensity = scale * (if (crystal) 0.95f else 0.80f),
                crystal = crystal,
                schemePrimary = scheme.primary,
                schemeSecondary = scheme.secondary,
                schemeTertiary = scheme.tertiary,
            )
        }
        val rimStrokeDp = if (crystal) 1.15.dp else 1.dp
        val foilCyan = Color(0xFF28F3FF)
        val foilMagenta = Color(0xFFFF4FD8)
        val foilGold = Color(0xFFFFD85A)
        return this.drawWithCache {
            val w = size.width
            val h = size.height
            val minSide = min(w, h).coerceAtLeast(1f)
            val strokePx = rimStrokeDp.toPx()
            val outline = shape.createOutline(size, layoutDirection, this)
            val clipPath = Path().apply {
                when (outline) {
                    is Outline.Rectangle -> addRect(outline.rect)
                    is Outline.Rounded -> addRoundRect(outline.roundRect)
                    is Outline.Generic -> addPath(outline.path)
                }
            }
            val staticRimBrush = Brush.linearGradient(
                colorStops = rimStops,
                start = Offset.Zero,
                end = Offset(w.coerceAtLeast(1f), h.coerceAtLeast(1f)),
            )
            val glintBaseCenter = Offset(w * 0.14f, h * 0.08f)
            val glintBrush = Brush.radialGradient(
                0.0f to (if (crystal) CrystalIce else Color.White),
                0.45f to (if (crystal) CrystalCyan else Color.White).copy(alpha = 0.38f),
                1.0f to Color.Transparent,
                center = glintBaseCenter,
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
            val warpedShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { RuntimeShader(COVER_WARPED_SHEEN_AGSL) }.getOrNull()
            } else null
            val warpedRibbonPath = Path()
            onDrawWithContent {
                drawContent()
                val vis = visibility().coerceIn(0f, 1f)
                if (vis <= 0.01f || w <= 4f || h <= 4f) return@onDrawWithContent
                val energy = energyProvider().coerceIn(0f, 1f)
                val tilt = tiltState.currentTilt()
                val staticTilt = GlassTiltReflection.isStatic(tilt)

                clipPath(clipPath) {
                    if (coverSheenOn) {
                        // 1. 좌상단 모서리 은은한 곡면 글린트 (덜 밝고 자연스러운 반사)
                        val glintAlpha = (((if (crystal) 0.056f else 0.042f) + energy * (if (crystal) 0.026f else 0.018f)) * scale * vis)
                            .coerceIn(0f, if (crystal) 0.095f else 0.072f)
                        if (glintAlpha > 0.005f) {
                            if (staticTilt) {
                                drawRect(brush = glintBrush, alpha = glintAlpha, blendMode = BlendMode.Screen)
                            } else {
                                val shifted = GlassTiltReflection.computeLensHighlightCenter(w, h, tilt, baseXFrac = 0.14f, baseYFrac = 0.08f)
                                val dx = shifted.x - glintBaseCenter.x
                                val dy = shifted.y - glintBaseCenter.y
                                translate(left = dx, top = dy) {
                                    drawRect(
                                        brush = glintBrush,
                                        topLeft = Offset(-dx, -dy),
                                        size = Size(w, h),
                                        alpha = glintAlpha,
                                        blendMode = BlendMode.Screen,
                                    )
                                }
                            }
                        }

                        // 1b. 크리스탈 톤 ON: 우하단 보조 프리즘 글린트
                        if (botCrystalBrush != null) {
                            val botGlint = ((0.032f + energy * 0.018f) * scale * vis).coerceIn(0f, 0.060f)
                            if (botGlint > 0.005f) {
                                drawRect(brush = botCrystalBrush, alpha = botGlint, blendMode = BlendMode.Screen)
                            }
                        }

                        // 2. 상단 모서리 미세 메니스커스
                        val topAlpha = ((if (crystal) 0.044f else 0.032f) * scale * vis).coerceIn(0f, if (crystal) 0.060f else 0.045f)
                        drawRect(brush = topMeniscusBrush, alpha = topAlpha, blendMode = BlendMode.Screen)
                    }

                    // 3. 스와이프 반사 리본 또는 곡면 왜곡 2.5D 광학 광택 (Draw 단계 전용)
                    if (!reduceMotion) {
                        val swipeFrac = swipeFractionProvider().coerceIn(-1f, 1f)
                        val swipeMag = abs(swipeFrac)
                        if (swipeMag > 0.015f && coverSheenOn) {
                            val centerFrac = 0.5f - swipeFrac * 0.42f
                            val bandHalf = 0.24f
                            val cx = w * centerFrac
                            val sheenAlpha = (min(1f, swipeMag * 1.35f) * (if (crystal || prismSynthOn) 0.11f else 0.08f) * scale * vis).coerceIn(0f, 0.15f)
                            val ribbonBrush = if (crystal || prismSynthOn) {
                                Brush.linearGradient(
                                    0.0f to Color.Transparent,
                                    0.26f to CrystalCyan.copy(alpha = sheenAlpha * 0.65f),
                                    0.50f to Color.White.copy(alpha = sheenAlpha),
                                    0.74f to (if (prismSynthOn) foilMagenta else CrystalViolet).copy(alpha = sheenAlpha * 0.65f),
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
                        } else if (!staticTilt && tiltReflectionOn) {
                            // 레이어 1: 곡면 렌즈·유리 물결 왜곡 광학 광택 (덜 밝고 유기적으로 휘어지는 반사)
                            val (centerFrac, baseFoilAlpha) = GlassTiltReflection.computeCoverHolographicSweep(
                                tilt = tilt,
                                visibility = vis,
                                intensityScale = scale,
                            )
                            val warpedStrength = if (prismSynthOn) {
                                (baseFoilAlpha * (1.08f + 0.12f * prismDisp)).coerceIn(0f, 0.20f)
                            } else {
                                baseFoilAlpha.coerceIn(0f, 0.17f)
                            }
                            if (warpedStrength > 0.004f) {
                                if (warpedShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    warpedShader.setFloatUniform("uResolution", w, h)
                                    warpedShader.setFloatUniform(
                                        "uTilt",
                                        (tilt.x * 1.45f).coerceIn(-1f, 1f),
                                        (tilt.y * 1.45f).coerceIn(-1f, 1f),
                                    )
                                    warpedShader.setFloatUniform("uStrength", warpedStrength)
                                    warpedShader.setFloatUniform(
                                        "uPrism",
                                        if (prismSynthOn) prismDisp else if (crystal) 1.0f else 0.55f,
                                    )
                                    warpedShader.setFloatUniform(
                                        "uAccent",
                                        foilThemeColor.red,
                                        foilThemeColor.green,
                                        foilThemeColor.blue,
                                    )
                                    drawRect(
                                        brush = ShaderBrush(warpedShader),
                                        blendMode = BlendMode.Screen,
                                    )
                                } else {
                                    // API < 33 fallback: 곡선 S-웨이브 왜곡 유리 리본 + 미세 색분산
                                    val cx = w * centerFrac
                                    val bend = (tilt.x - tilt.y) * w * 0.24f
                                    val ribbonW = w * 0.34f
                                    warpedRibbonPath.reset()
                                    warpedRibbonPath.moveTo(cx - ribbonW * 0.65f, -h * 0.12f)
                                    warpedRibbonPath.cubicTo(
                                        cx + bend - ribbonW * 0.2f, h * 0.32f,
                                        cx - bend + ribbonW * 0.3f, h * 0.68f,
                                        cx + ribbonW * 0.65f, h * 1.12f,
                                    )
                                    warpedRibbonPath.lineTo(cx + ribbonW * 1.25f, h * 1.12f)
                                    warpedRibbonPath.cubicTo(
                                        cx - bend + ribbonW * 0.9f, h * 0.66f,
                                        cx + bend + ribbonW * 0.45f, h * 0.30f,
                                        cx + ribbonW * 0.15f, -h * 0.12f,
                                    )
                                    warpedRibbonPath.close()
                                    val warpedBrush = Brush.linearGradient(
                                        0.00f to Color.Transparent,
                                        0.22f to foilCyan.copy(alpha = warpedStrength * 0.52f),
                                        0.48f to Color.White.copy(alpha = warpedStrength * 0.85f),
                                        0.74f to foilMagenta.copy(alpha = warpedStrength * 0.50f),
                                        1.00f to Color.Transparent,
                                        start = Offset(cx - ribbonW, 0f),
                                        end = Offset(cx + ribbonW, h),
                                    )
                                    drawPath(
                                        path = warpedRibbonPath,
                                        brush = warpedBrush,
                                        blendMode = BlendMode.Screen,
                                    )
                                }
                            }

                            // 레이어 2: 은은하고 약간 왜곡된 타원형 반사 하이라이트 (최대 15% 이하로 부드럽게 억제)
                            val spot = GlassTiltReflection.computeCoverSpotlightGlare(
                                width = w,
                                height = h,
                                tilt = tilt,
                                visibility = vis,
                                intensityScale = scale,
                            )
                            val subduedSpot = (spot.centerAlpha * 0.62f).coerceIn(0f, 0.10f)
                            if (subduedSpot > 0.004f) {
                                val spotBrush = Brush.radialGradient(
                                    0.00f to Color.White.copy(alpha = subduedSpot),
                                    0.40f to foilThemeColor.copy(alpha = subduedSpot * 0.34f),
                                    0.78f to Color.Transparent,
                                    1.00f to Color.Transparent,
                                    center = spot.center,
                                    radius = spot.radius * 1.12f,
                                )
                                drawRect(brush = spotBrush, blendMode = BlendMode.Screen)
                            }
                        } else if (prismSynthOn) {
                            // PRISM SYNTH 정적 상태: 과하지 않은 곡면 유리 반사 힌트
                            val restAlpha = (0.055f * prismDisp * vis).coerceIn(0.02f, 0.09f)
                            if (warpedShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                warpedShader.setFloatUniform("uResolution", w, h)
                                warpedShader.setFloatUniform("uTilt", -0.22f, -0.14f)
                                warpedShader.setFloatUniform("uStrength", restAlpha)
                                warpedShader.setFloatUniform("uPrism", prismDisp * 0.75f)
                                warpedShader.setFloatUniform("uAccent", foilThemeColor.red, foilThemeColor.green, foilThemeColor.blue)
                                drawRect(brush = ShaderBrush(warpedShader), blendMode = BlendMode.Screen)
                            } else {
                                val restSweep = Brush.linearGradient(
                                    0.00f to Color.Transparent,
                                    0.32f to foilCyan.copy(alpha = restAlpha * 0.42f),
                                    0.48f to Color.White.copy(alpha = restAlpha * 0.85f),
                                    0.64f to foilMagenta.copy(alpha = restAlpha * 0.40f),
                                    1.00f to Color.Transparent,
                                    start = Offset(w * 0.06f, 0f),
                                    end = Offset(w * 0.62f, h * 0.85f),
                                )
                                drawRect(brush = restSweep, blendMode = BlendMode.Screen)
                            }
                        }
                    }
                }

                // 4. 표지 외곽 스페큘러 베벨 림 (기울기 빛 반사 시 Draw 단계에서만 회전 + 은은한 엣지 광택)
                if (coverSheenOn || tiltReflectionOn) {
                    if (staticTilt) {
                        if (coverSheenOn) {
                            drawOutline(
                                outline = outline,
                                brush = staticRimBrush,
                                alpha = vis * 0.82f,
                                style = Stroke(width = strokePx),
                            )
                        }
                    } else {
                        val (start, end) = GlassTiltReflection.computeSpecularGradientEndpoints(w, h, tilt)
                        val activeRimBrush = Brush.linearGradient(colorStops = rimStops, start = start, end = end)
                        drawOutline(
                            outline = outline,
                            brush = activeRimBrush,
                            alpha = vis * 0.85f,
                            style = Stroke(width = strokePx),
                        )
                        val sheen = GlassTiltReflection.computeGlassTiltSheen(tilt = tilt, intensityScale = scale, dark = true)
                        val rimA = (sheen.rimBoostAlpha * 0.58f * vis).coerceIn(0f, 0.22f)
                        if (rimA > 0.008f) {
                            val rimGlint = Brush.linearGradient(
                                0.00f to Color.White.copy(alpha = rimA),
                                0.35f to foilCyan.copy(alpha = rimA * 0.40f),
                                0.72f to Color.Transparent,
                                1.00f to foilGold.copy(alpha = rimA * 0.42f),
                                start = start,
                                end = end,
                            )
                            drawOutline(
                                outline = outline,
                                brush = rimGlint,
                                style = Stroke(width = strokePx * 1.1f),
                                blendMode = BlendMode.Screen,
                            )
                        }
                    }
                }
            }
        }
    }

    private const val COVER_WARPED_SHEEN_AGSL = """
uniform float2 uResolution;
uniform float2 uTilt;
uniform float uStrength;
uniform float uPrism;
uniform float3 uAccent;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0, 1.0));
    float2 uv = fragCoord / res;
    float2 q = uv * 2.0 - 1.0;

    float r2 = dot(q, q);
    float2 curved = q * (1.0 + 0.30 * r2);
    float2 tilt = clamp(uTilt, -1.0, 1.0);
    float warpX = sin(curved.y * 3.8 + tilt.x * 2.8) * 0.14 + cos(curved.x * 2.7 - tilt.y * 2.2) * 0.08;
    float warpY = cos(curved.x * 3.5 - tilt.y * 2.6) * 0.12 + sin(curved.y * 2.4 + tilt.x * 1.9) * 0.06;
    float2 w = curved + float2(warpX, warpY);

    float sweep = tilt.x * 0.92 + tilt.y * 0.58;
    float diag1 = (w.x * 0.78 + w.y * 0.54) - sweep * 1.15;
    float diag2 = (w.x * 0.42 - w.y * 0.86) + sweep * 0.65 + sin(w.x * 2.6) * 0.18;

    float spread = 0.032 + 0.024 * clamp(uPrism, 0.0, 1.4);
    float bR = exp(-pow((diag1 - spread) * 2.85, 2.0));
    float bG = exp(-pow(diag1 * 2.85, 2.0));
    float bB = exp(-pow((diag1 + spread) * 2.85, 2.0));
    float ripple = exp(-pow((diag2 - 0.12) * 3.4, 2.0)) * 0.42;

    float edge = 1.0 - smoothstep(0.68, 1.18, length(q));
    float3 prismCol = float3(bR, bG, bB);
    float3 tinted = mix(prismCol, prismCol * (uAccent * 0.55 + 0.65), 0.34);
    float3 col = (tinted * 0.82 + float3(0.75, 0.92, 1.0) * ripple * 0.45) * edge;

    float alpha = clamp(max(max(col.r, col.g), col.b) * uStrength, 0.0, 0.24);
    return half4(half3(col * uStrength), half(alpha));
}
"""

    /** 시트 등 Z축 상위 레이어 뒤쪽 배경에 적용하는 광학 가우시안 블러 반경(dp) */
    internal const val MODAL_BACKDROP_BLUR_DP = 34f

    /** 바텀 시트용 iOS 26 반투명 유리 배경색 (Android 12+ 34dp 배경 블러와 결합해 맑은 유리감 유지) */
    @Composable
    fun glassSheetContainerColor(fallback: Color = MaterialTheme.colorScheme.surfaceContainerLow): Color {
        val prismTokens = LocalPrismDesignTokens.current
        if (prismTokens.isPrismSynth) {
            val hasHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            return prismTokens.obsidianBaseColor.copy(alpha = if (hasHardwareBlur) 0.78f else 0.94f)
        }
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
        val prismTokens = LocalPrismDesignTokens.current
        if (prismTokens.isPrismSynth) {
            val hasHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            return prismTokens.obsidianBaseColor.copy(alpha = if (hasHardwareBlur) 0.76f else 0.94f)
        }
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
            .extendedGlassRim(shape = shape, dark = dark, active = crystal, width = if (crystal) 0.95.dp else 0.85.dp)
    }
}
