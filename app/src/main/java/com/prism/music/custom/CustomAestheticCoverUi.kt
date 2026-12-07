package com.prism.music.custom

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.music.custom.CustomLiquidGlass.extendedGlassRim
import com.prism.music.ui.components.ColorPickerSheet
import com.prism.music.ui.components.PrismButton
import com.prism.music.ui.components.PrismChip
import com.prism.music.ui.components.PrismSwitch
import com.prism.music.ui.components.PrismTextButton
import com.prism.music.ui.components.PrismTextField
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

private enum class CustomColorSlot(val label: String) {
    BG("배경"),
    PRIMARY("메인"),
    SECONDARY("보조"),
    ACCENT("포인트"),
}

private val SUBTITLE_PRESETS = listOf("", "PLAYLIST", "FAVORITES", "CHILL", "DRIVE", "NIGHT", "ESSENTIALS")

/**
 * Apple Music 스타일 에스테틱 플레이리스트 커버 스튜디오 시트.
 * 12종 그래픽 스타일 × 14종 큐레이션 팔레트(+ 4색 직접 커스텀) × 구도 변주 × 타이포그래피를
 * 실시간 미리보기로 조합해 1200×1200 고해상도 커버로 저장합니다.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AestheticCoverStudioSheet(
    key: String,
    initialTitle: String,
    onDismiss: () -> Unit,
) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var config by remember(key) {
        mutableStateOf(
            AestheticCoverConfig(
                style = AestheticCoverStyle.AURA_MESH,
                palette = AESTHETIC_PALETTES.first(),
                title = initialTitle.take(60),
                subtitle = "",
                placement = CoverTitlePlacement.TOP_LEFT,
                grain = true,
                variantSeed = kotlin.math.abs(key.hashCode()) % 12,
            ),
        )
    }
    var pickingSlot by remember { mutableStateOf<CustomColorSlot?>(null) }
    var saving by remember { mutableStateOf(false) }

    val hasCustomColors = config.customBgDeep != null ||
        config.customPrimary != null ||
        config.customSecondary != null ||
        config.customAccent != null

    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = sheetState,
        containerColor = CustomLiquidGlass.glassSheetContainerColor(MaterialTheme.colorScheme.surface),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { CustomLiquidGlass.GlassDragHandle() },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            // 상단 타이틀 + 랜덤 / 구도 변주 버튼
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "에스테틱 커버 스튜디오",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "${config.style.label} · ${config.style.desc}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StudioMiniPill(
                    icon = PrismIcons.Refresh,
                    label = "구도",
                ) {
                    config = config.copy(variantSeed = (config.variantSeed + 1) % 99)
                }
                Spacer(Modifier.width(6.dp))
                StudioMiniPill(
                    icon = PrismIcons.Shuffle,
                    label = "랜덤",
                ) {
                    val styles = AestheticCoverStyle.entries
                    val nextStyle = styles[Random.nextInt(styles.size)]
                    val nextPalette = AESTHETIC_PALETTES[Random.nextInt(AESTHETIC_PALETTES.size)]
                    config = config.copy(
                        style = nextStyle,
                        palette = nextPalette,
                        customBgDeep = null,
                        customPrimary = null,
                        customSecondary = null,
                        customAccent = null,
                        variantSeed = Random.nextInt(1, 99),
                    )
                }
            }

            // 실시간 대형 커버 미리보기
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                val shape = RoundedCornerShape(20.dp)
                Canvas(
                    Modifier
                        .size(228.dp)
                        .shadow(18.dp, shape, ambientColor = config.primaryColor.copy(alpha = 0.45f), spotColor = config.primaryColor.copy(alpha = 0.45f))
                        .clip(shape)
                        .extendedGlassRim(shape),
                ) {
                    drawAestheticCover(config, measurer, drawTypography = true)
                }
            }

            // 1. 그래픽 스타일 선택 (12종 실시간 썸네일)
            SectionLabel("그래픽 종류 (12종)")
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(AestheticCoverStyle.entries, key = { it.name }) { style ->
                    val selected = config.style == style
                    val thumbConfig = remember(style, config.palette, config.customBgDeep, config.customPrimary, config.customSecondary, config.customAccent, config.variantSeed) {
                        config.copy(style = style, grain = false, placement = CoverTitlePlacement.NONE)
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(78.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { config = config.copy(style = style) }
                            .padding(vertical = 2.dp),
                    ) {
                        val thumbShape = RoundedCornerShape(14.dp)
                        Box(
                            Modifier
                                .size(72.dp)
                                .clip(thumbShape)
                                .then(
                                    if (selected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, thumbShape)
                                    else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), thumbShape),
                                ),
                        ) {
                            Canvas(Modifier.fillMaxSize()) {
                                drawAestheticCover(thumbConfig, textMeasurer = null, drawTypography = false)
                            }
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            style.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            // 2. 색상 팔레트 선택 (14종 스튜디오 팔레트)
            SectionLabel("색상 테마 (14종)")
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(AESTHETIC_PALETTES, key = { it.id }) { pal ->
                    val selected = config.palette.id == pal.id && !hasCustomColors
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(64.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                config = config.copy(
                                    palette = pal,
                                    customBgDeep = null,
                                    customPrimary = null,
                                    customSecondary = null,
                                    customAccent = null,
                                )
                            }
                            .padding(vertical = 2.dp),
                    ) {
                        Box(
                            Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(pal.bgDeep), Color(pal.primary), Color(pal.secondary), Color(pal.accent)),
                                    ),
                                )
                                .then(
                                    if (selected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    else Modifier.border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    PrismIcons.Check,
                                    contentDescription = null,
                                    tint = if (pal.lightMode) Color(0xFF181420) else Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            pal.name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            // 3. 세부 색상 직접 지정
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "색상 미세 조정",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (hasCustomColors) {
                    Text(
                        "팔레트로 복원",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                config = config.copy(
                                    customBgDeep = null,
                                    customPrimary = null,
                                    customSecondary = null,
                                    customAccent = null,
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CustomColorChip(CustomColorSlot.BG.label, config.bgColor, Modifier.weight(1f)) { pickingSlot = CustomColorSlot.BG }
                CustomColorChip(CustomColorSlot.PRIMARY.label, config.primaryColor, Modifier.weight(1f)) { pickingSlot = CustomColorSlot.PRIMARY }
                CustomColorChip(CustomColorSlot.SECONDARY.label, config.secondaryColor, Modifier.weight(1f)) { pickingSlot = CustomColorSlot.SECONDARY }
                CustomColorChip(CustomColorSlot.ACCENT.label, config.accentColor, Modifier.weight(1f)) { pickingSlot = CustomColorSlot.ACCENT }
            }

            // 4. 제목 배치 & 텍스트
            SectionLabel("표지 텍스트 배치")
            FlowRow(
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CoverTitlePlacement.entries.forEach { p ->
                    PrismChip(
                        selected = config.placement == p,
                        onClick = { config = config.copy(placement = p) },
                        label = p.label,
                    )
                }
            }

            if (config.placement != CoverTitlePlacement.NONE) {
                PrismTextField(
                    value = config.title,
                    onValueChange = { config = config.copy(title = it.take(60)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    singleLine = true,
                    label = { Text("표지 제목") },
                )
                PrismTextField(
                    value = config.subtitle,
                    onValueChange = { config = config.copy(subtitle = it.take(28)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    singleLine = true,
                    label = { Text("보조 라벨 (선택 · 예: PLAYLIST, 2026)") },
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(SUBTITLE_PRESETS) { preset ->
                        val label = if (preset.isEmpty()) "없음" else preset
                        PrismChip(
                            selected = config.subtitle.equals(preset, ignoreCase = true),
                            onClick = { config = config.copy(subtitle = preset) },
                            label = label,
                        )
                    }
                }
            }

            // 5. 필름 그레인 질감 스위치
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { config = config.copy(grain = !config.grain) }
                    .padding(horizontal = 22.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("필름 그레인 질감", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "은은한 무광 질감을 더해 그라데이션을 부드럽게 표현합니다",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                PrismSwitch(
                    checked = config.grain,
                    onCheckedChange = { config = config.copy(grain = it) },
                )
            }

            // 6. 하단 적용 / 취소 버튼
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrismTextButton(onClick = onDismiss, enabled = !saving) {
                    Text("취소")
                }
                PrismButton(
                    onClick = {
                        if (saving) return@PrismButton
                        saving = true
                        val snapshot = config
                        scope.launch {
                            val ok = runCatching {
                                val bmp = withContext(Dispatchers.Default) {
                                    renderAestheticCoverBitmap(context, snapshot, px = 1200)
                                }
                                c.covers.useBitmap(key, bmp)
                            }.getOrDefault(false)
                            saving = false
                            if (ok) {
                                Toast.makeText(context, "에스테틱 커버가 적용되었습니다", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            } else {
                                Toast.makeText(context, "커버 저장에 실패했습니다", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !saving,
                ) {
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = androidx.compose.material3.LocalContentColor.current,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (saving) "생성 중..." else "이 커버 적용")
                }
            }
        }
    }

    // 개별 색상 커스텀 피커
    pickingSlot?.let { slot ->
        val initialInt = when (slot) {
            CustomColorSlot.BG -> config.bgColor.toArgb()
            CustomColorSlot.PRIMARY -> config.primaryColor.toArgb()
            CustomColorSlot.SECONDARY -> config.secondaryColor.toArgb()
            CustomColorSlot.ACCENT -> config.accentColor.toArgb()
        }
        ColorPickerSheet(
            title = "${slot.label} 색상 선택",
            initial = initialInt,
            onDismiss = { pickingSlot = null },
        ) { picked ->
            config = when (slot) {
                CustomColorSlot.BG -> config.copy(customBgDeep = picked)
                CustomColorSlot.PRIMARY -> config.copy(customPrimary = picked)
                CustomColorSlot.SECONDARY -> config.copy(customSecondary = picked)
                CustomColorSlot.ACCENT -> config.copy(customAccent = picked)
            }
            pickingSlot = null
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 22.dp, top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun StudioMiniPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f))
            .extendedGlassRim(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurface)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun CustomColorChip(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f))
            .extendedGlassRim(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(color)
                .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
        )
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}
