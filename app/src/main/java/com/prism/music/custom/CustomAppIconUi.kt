package com.prism.music.custom

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.ui.screens.settings.PickCardsRow

object CustomAppIconUi {

    /**
     * 안드로이드 적응형 아이콘(108dp 규격)의 레이어를 1.5배 스케일링하여
     * 72dp 세이프존을 squircle 형태로 미리보기 렌더링
     */
    @Composable
    fun AdaptiveIconPreview(
        preset: CustomAppIconPreset,
        size: Dp = 56.dp,
        modifier: Modifier = Modifier,
    ) {
        Box(
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(size / 3.8f))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(size / 3.8f),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(preset.backgroundRes),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.5f),
            )
            Image(
                painter = painterResource(preset.foregroundRes),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.5f),
            )
        }
    }

    /**
     * 설정 화면에 표시되는 앱 이름(Prism / YT Music) 및 앱 아이콘(2종) 선택 섹션
     */
    @Composable
    fun CustomAppIconSection(modifier: Modifier = Modifier) {
        val context = LocalContext.current
        val currentPreset by CustomAppIconHelper.currentPresetFlow.collectAsState()
        val currentBrand by CustomAppIconHelper.currentBrandFlow.collectAsState()

        LaunchedEffect(Unit) {
            CustomAppIconHelper.init(context)
        }

        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        ) {
            // 1. 앱 이름 선택 (Prism 기본 / YT Music)
            SectionHeader(
                title = "앱 이름",
                subtitle = "앱 이름과 앱 내 표시 문구를 선택하세요",
                badge = currentBrand.label,
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AppBrandName.entries.forEach { brand ->
                    val isSelected = brand == currentBrand
                    AppBrandCard(
                        brand = brand,
                        isSelected = isSelected,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (!isSelected) {
                                CustomAppIconHelper.setAppBrand(context, brand)
                            }
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 2. 앱 아이콘 선택 (기본 Prism / YT Music 2종)
            SectionHeader(
                title = "앱 아이콘",
                subtitle = "홈 화면 런처 아이콘을 선택하세요 (탭하여 즉시 적용)",
                badge = currentPreset.title,
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CustomAppIconPreset.entries.forEach { preset ->
                    val isSelected = preset == currentPreset
                    AppIconCard(
                        preset = preset,
                        isSelected = isSelected,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (!isSelected) {
                                CustomAppIconHelper.setAppIcon(context, preset)
                            }
                        },
                    )
                }
            }
        }
    }

    @Composable
    private fun SectionHeader(
        title: String,
        subtitle: String,
        badge: String,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Box(
                modifier = Modifier
                    .clip(com.prism.music.ui.theme.AppCorners.Pill)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }

    @Composable
    private fun AppBrandCard(
        brand: AppBrandName,
        isSelected: Boolean,
        modifier: Modifier = Modifier,
        onClick: () -> Unit,
    ) {
        val borderColor = if (isSelected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        }
        val cardBg = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
        }

        Column(
            modifier = modifier
                .clip(com.prism.music.ui.theme.AppCorners.MediumShape)
                .background(cardBg)
                .border(if (isSelected) 2.dp else 1.dp, borderColor, com.prism.music.ui.theme.AppCorners.MediumShape)
                .clickable(onClick = onClick)
                .padding(vertical = 12.dp, horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (brand == AppBrandName.PRISM) "${brand.label} (기본)" else brand.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "✓",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = if (isSelected) "적용됨" else "탭하여 변경",
                style = MaterialTheme.typography.labelSmall,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                fontSize = 10.sp,
                textAlign = TextAlign.Center,
            )
        }
    }

    @Composable
    private fun AppIconCard(
        preset: CustomAppIconPreset,
        isSelected: Boolean,
        modifier: Modifier = Modifier,
        onClick: () -> Unit,
    ) {
        val borderColor = if (isSelected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        }
        val cardBg = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
        }

        Column(
            modifier = modifier
                .clip(com.prism.music.ui.theme.AppCorners.MediumShape)
                .background(cardBg)
                .border(if (isSelected) 2.dp else 1.dp, borderColor, com.prism.music.ui.theme.AppCorners.MediumShape)
                .clickable(onClick = onClick)
                .padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                AdaptiveIconPreview(preset = preset, size = 58.dp)

                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "✓",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (preset == CustomAppIconPreset.DEFAULT) "${preset.title} (기본)" else preset.title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Text(
                text = if (isSelected) "적용됨" else "탭하여 변경",
                style = MaterialTheme.typography.labelSmall,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                fontSize = 10.sp,
                textAlign = TextAlign.Center,
            )
        }
    }

    /**
     * PickCardsRow 호환 버전 (모달 바텀시트 형태)
     */
    @Composable
    fun CustomAppIconPickCardsRow() {
        val context = LocalContext.current
        val currentPreset by CustomAppIconHelper.currentPresetFlow.collectAsState()

        LaunchedEffect(Unit) {
            CustomAppIconHelper.init(context)
        }

        PickCardsRow(
            title = "앱 아이콘 변경",
            options = CustomAppIconPreset.entries,
            selected = currentPreset,
            label = { it.title },
            info = "런처 홈 화면에 표시되는 앱 아이콘을 변경합니다. 런처에 따라 변경 반영에 수 초가 걸릴 수 있습니다.",
            columns = 2,
            thumbnail = { AdaptiveIconPreview(it, 30.dp) },
            onPick = { CustomAppIconHelper.setAppIcon(context, it) },
        ) { preset ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                AdaptiveIconPreview(preset, 60.dp)
            }
        }
    }
}
