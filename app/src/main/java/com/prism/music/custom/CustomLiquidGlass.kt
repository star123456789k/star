package com.prism.music.custom

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prism.music.ui.theme.GlassSurface
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalHazeState
import com.prism.music.ui.theme.LocalIsDark
import com.prism.music.ui.theme.glassSamplesThePage
import dev.chrisbanes.haze.HazeState

/**
 * 확장 리퀴드 글래스 전용 형제(Sibling) [HazeState].
 * MainActivity 루트의 [LocalHazeState](NavHost 자체를 hazeSource로 사용)와 분리하여,
 * 페이지 내부에서 자기 자신의 hazeSource를 샘플링해 투명해지는 문제를 원천 차단합니다.
 */
val LocalExtendedHazeState = compositionLocalOf<HazeState?> { null }

/**
 * 앱 전역 확장 리퀴드 글래스(Extended Liquid Glass) 유틸리티.
 *
 * 설정 → 모양 → 유리 효과 → "유리 효과 추가 적용"의 [리퀴드 글래스 확장] 토글이 켜져 있고,
 * 유리 효과(Liquid Glass 또는 Frosted Glass)가 활성화된 상태에서:
 * - 형제(Sibling) [LocalExtendedHazeState]가 제공된 영역에서는 Haze 2.0 실시간 굴절 [GlassSurface]를 적용하고,
 * - 리스트 내부 카드·칩·패널 등에서는 입체 상단 굴절 광택 테두리(Specular Rim)를 더해 일관된 유리 질감을 제공합니다.
 */
object CustomLiquidGlass {

    /** 리퀴드 글래스 확장 옵션이 켜져 있고 유리 효과 자체가 활성 상태인지 */
    @Composable
    fun isEnabled(): Boolean {
        val s = LocalAppSettings.current
        return CustomSettings.rememberExtendedLiquidGlass() && (s.liquidGlass || s.frostedGlass)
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
     * - [isHazeReady] == true: 실제 Haze 2.0 굴절 [GlassSurface] + 최상단 광택 림 오버레이
     * - false: 기존 반투명 폴백 배경 + 테두리
     */
    @Composable
    fun MediaGlassBox(
        modifier: Modifier = Modifier,
        shape: Shape = CircleShape,
        active: Boolean = false,
        elevation: Dp = 6.dp,
        fallbackBg: Color = Color.White.copy(alpha = if (active) 0.22f else 0.12f),
        fallbackBorder: Color = Color.White.copy(alpha = if (active) 0.24f else 0.16f),
        glassTint: Color = if (active) Color.White.copy(alpha = 0.16f) else Color.Unspecified,
        contentAlignment: Alignment = Alignment.Center,
        content: @Composable BoxScope.() -> Unit,
    ) {
        val haze = LocalExtendedHazeState.current
        if (shouldSampleBackdrop() && haze != null) {
            val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(20.dp)
            val rimBrush = Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (active) 0.48f else 0.34f),
                    Color.White.copy(alpha = if (active) 0.14f else 0.08f),
                    Color.White.copy(alpha = if (active) 0.28f else 0.18f),
                ),
            )
            CompositionLocalProvider(LocalHazeState provides haze) {
                GlassSurface(
                    modifier = modifier,
                    shape = rounded,
                    tint = glassTint,
                    onMedia = true,
                    elevation = elevation,
                ) {
                    Box(Modifier.align(contentAlignment), contentAlignment = contentAlignment, content = content)
                    Box(Modifier.matchParentSize().border(if (active) 1.dp else 0.85.dp, rimBrush, rounded))
                }
            }
        } else {
            Box(
                modifier = modifier
                    .clip(shape)
                    .background(fallbackBg)
                    .border(1.dp, fallbackBorder, shape),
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
        contentAlignment: Alignment = Alignment.Center,
        content: @Composable BoxScope.() -> Unit,
    ) {
        val haze = LocalExtendedHazeState.current
        val rounded = shape as? RoundedCornerShape ?: RoundedCornerShape(22.dp)
        val rimBrush = specularRimBrush(active = active)
        CompositionLocalProvider(LocalHazeState provides haze) {
            GlassSurface(
                modifier = modifier,
                shape = rounded,
                tint = tint,
                onMedia = false,
                elevation = elevation,
            ) {
                Box(Modifier.align(contentAlignment), contentAlignment = contentAlignment, content = content)
                Box(Modifier.matchParentSize().border(if (active) 1.dp else 0.85.dp, rimBrush, rounded))
            }
        }
    }

    /**
     * 페이지 내(다크/라이트 공용) 카드·칩·패널·액션 버튼용 입체 리퀴드 글래스 테두리 브러시.
     */
    @Composable
    fun specularRimBrush(
        dark: Boolean = LocalIsDark.current,
        active: Boolean = false,
    ): Brush = if (dark) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (active) 0.44f else 0.30f),
                Color.White.copy(alpha = if (active) 0.10f else 0.05f),
                Color.White.copy(alpha = if (active) 0.24f else 0.14f),
            ),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (active) 0.94f else 0.84f),
                Color.White.copy(alpha = if (active) 0.36f else 0.22f),
                Color.Black.copy(alpha = if (active) 0.10f else 0.06f),
            ),
        )
    }

    /** 확장 리퀴드 글래스 활성 시 표면에 입체 굴절 광택 테두리를 입힙니다. */
    @Composable
    fun Modifier.extendedGlassRim(
        shape: Shape,
        dark: Boolean = LocalIsDark.current,
        active: Boolean = false,
        width: Dp = 0.9.dp,
    ): Modifier = if (isEnabled()) {
        this.border(width, specularRimBrush(dark = dark, active = active), shape)
    } else {
        this
    }
}
