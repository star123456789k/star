package com.prism.music.custom

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.data.prefs.VisualizerStyle
import com.prism.music.ui.components.rememberResumeCount
import com.prism.music.ui.lockscreen.LockScreenGate
import com.prism.music.ui.screens.settings.ChoiceRow
import com.prism.music.ui.screens.settings.SliderRow
import com.prism.music.ui.screens.settings.SwitchRow
import com.prism.music.ui.theme.LocalAppSettings
import kotlin.math.roundToInt

object FloatingLyricsSettingsUi {

    @Composable
    fun FloatingLyricsSection() {
        val context = LocalContext.current
        val config = FloatingLyricsSettings.rememberConfig()
        val resumed = rememberResumeCount()
        val hasPermission = remember(resumed, config.enabled) {
            FloatingLyricsSettings.canDrawOverlays(context)
        }
        LaunchedEffect(hasPermission, config.enabled) {
            if (config.enabled && hasPermission) {
                FloatingLyricsSettings.notifyPermissionChanged()
            }
        }

        SwitchRow(
            title = "다이나믹 아일랜드 플로팅 가사",
            checked = config.enabled,
            value = when {
                !config.enabled -> null
                !hasPermission -> "다른 앱 위 표시 권한 필요"
                config.effectOnlyMode -> "이펙트 전용 모드"
                config.touchThrough -> "잠금(터치 통과) · ${config.style.label}"
                else -> config.style.label
            },
            info = "다른 앱을 사용할 때 화면 최상단 상태바에 연결된 다이나믹 아일랜드 가사 창 또는 전역 화면 가장자리 분위기 링 이펙트를 표시합니다",
            onChange = { enabled ->
                FloatingLyricsSettings.update(context) { it.copy(enabled = enabled) }
                if (enabled && !FloatingLyricsSettings.canDrawOverlays(context) && !LockScreenGate.mayBeRestricted) {
                    LockScreenGate.openPermissionPage(context)
                }
            }
        )

        SwitchRow(
            title = "미디어 알림창에 플로팅 가사 버튼 표시",
            checked = config.showMediaButton,
            info = "알림창·잠금화면의 미디어 재생 카드 좌측(이전 곡 왼쪽)에 플로팅 가사 ON/OFF 버튼을 배치하고 우측 셔플 버튼은 유지합니다",
            onChange = { show ->
                FloatingLyricsSettings.update(context) { it.copy(showMediaButton = show) }
            }
        )

        if (config.enabled) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
                        RoundedCornerShape(18.dp)
                    )
                    .padding(vertical = 12.dp)
            ) {
                // 권한 안내 배너 (미허용 시)
                if (!hasPermission) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
                                RoundedCornerShape(14.dp)
                            )
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "'다른 앱 위에 표시' 권한이 필요합니다",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (LockScreenGate.mayBeRestricted) {
                                "Android 13 이상에서는 설치된 APK에 권한이 잠겨 있을 수 있습니다. [앱 정보] → 우측 상단 ⋮ → '제한된 설정 허용' 후 권한을 켜주세요."
                            } else {
                                "아래 버튼을 눌러 YT Music의 '다른 앱 위에 표시' 권한을 허용해 주세요."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 17.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { LockScreenGate.openPermissionPage(context) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("권한 허용하기", fontSize = 12.sp)
                            }
                            if (LockScreenGate.mayBeRestricted) {
                                OutlinedButton(
                                    onClick = { LockScreenGate.openAppInfo(context) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("앱 정보 열기", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                // 실시간 미리보기
                DynamicIslandPreviewCard(
                    config = config,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                )

                Spacer(Modifier.height(10.dp))

                SwitchRow(
                    title = "가사 숨기고 이펙트만 표시",
                    checked = config.effectOnlyMode,
                    info = "켜면 상단 다이나믹 아일랜드 가사 창은 띄우지 않고 화면 전체 가장자리 라운드 링 이펙트만 전역으로 표시합니다",
                    onChange = { only ->
                        FloatingLyricsSettings.update(context) { cur ->
                            cur.copy(
                                effectOnlyMode = only,
                                edgeVisualizer = if (only) true else cur.edgeVisualizer,
                            )
                        }
                    }
                )

                val appSettings = LocalAppSettings.current
                if (!config.effectOnlyMode) {
                    ChoiceRow(
                    title = "아일랜드 스타일",
                    options = FloatingIslandStyle.entries,
                    selected = config.style,
                    label = { it.label },
                    info = if (config.style == FloatingIslandStyle.NOTCH_CONNECTED) {
                        "상단 상태바·펀치홀에 자연스럽게 이어지는 드롭다운 형태"
                    } else {
                        "상단 아래에 둥글게 떠 있는 캡슐 알약 형태"
                    },
                    onSelect = { style ->
                        FloatingLyricsSettings.update(context) { it.copy(style = style) }
                    }
                )

                SliderRow(
                    title = "배경 투명도",
                    value = config.opacity,
                    range = FloatingLyricsConfig.OPACITY_RANGE,
                    valueText = { "${(it * 100).roundToInt()}%" },
                    info = "아일랜드 배경의 불투명도를 조절합니다",
                    onSave = { v ->
                        FloatingLyricsSettings.update(context) { it.copy(opacity = v) }
                    }
                )

                SliderRow(
                    title = "아일랜드 프레임 크기 (여백 · 높이)",
                    value = config.scale,
                    range = FloatingLyricsConfig.SCALE_RANGE,
                    valueText = { "${(it * 100).roundToInt()}%" },
                    info = "아일랜드 캡슐의 여백과 앨범 아트, 파형 비율을 조절합니다",
                    onSave = { v ->
                        FloatingLyricsSettings.update(context) { it.copy(scale = v) }
                    }
                )

                SliderRow(
                    title = "플로팅 원문 가사 크기",
                    value = config.origTextScale,
                    range = FloatingLyricsConfig.ORIG_TEXT_SCALE_RANGE,
                    valueText = { "${(it * 100).roundToInt()}%" },
                    info = "번역문과 독립적으로 아일랜드 원문 가사의 글자 크기만 조절합니다",
                    onSave = { v ->
                        FloatingLyricsSettings.update(context) { it.copy(origTextScale = v) }
                    }
                )

                if (config.showTranslation) {
                    SliderRow(
                        title = "플로팅 번역 가사 크기",
                        value = config.transTextScale,
                        range = FloatingLyricsConfig.TRANS_TEXT_SCALE_RANGE,
                        valueText = { "${(it * 100).roundToInt()}%" },
                        info = "원문과 독립적으로 아일랜드 번역 가사의 글자 크기만 조절합니다",
                        onSave = { v ->
                            FloatingLyricsSettings.update(context) { it.copy(transTextScale = v) }
                        }
                    )
                }

                SliderRow(
                    title = "가로 너비",
                    value = config.widthPercent,
                    range = FloatingLyricsConfig.WIDTH_RANGE,
                    valueText = { "${(it * 100).roundToInt()}%" },
                    info = "화면 가로 폭 대비 아일랜드 너비를 조절합니다",
                    onSave = { v ->
                        FloatingLyricsSettings.update(context) { it.copy(widthPercent = v) }
                    }
                )

                SliderRow(
                    title = "상단 위치 미세 조절",
                    value = config.topOffsetDp,
                    range = FloatingLyricsConfig.TOP_OFFSET_RANGE,
                    valueText = {
                        val rounded = it.roundToInt()
                        if (rounded > 0) "+${rounded}dp" else "${rounded}dp"
                    },
                    info = "기종의 노치·카메라 펀치홀 위치에 맞게 상하 높이를 맞춥니다",
                    onSave = { v ->
                        FloatingLyricsSettings.update(context) { it.copy(topOffsetDp = v) }
                    }
                )

                SwitchRow(
                    title = "번역 가사 함께 표시",
                    checked = config.showTranslation,
                    info = "원문 가사 바로 아래에 AI 또는 Google 번역 가사를 함께 표시합니다",
                    onChange = { on ->
                        FloatingLyricsSettings.update(context) { it.copy(showTranslation = on) }
                    }
                )

                SwitchRow(
                    title = "미니 앨범 커버 표시",
                    checked = config.showAlbumArt,
                    info = "아일랜드 좌측에 현재 곡의 원형 앨범 커버를 표시합니다",
                    onChange = { on ->
                        FloatingLyricsSettings.update(context) { it.copy(showAlbumArt = on) }
                    }
                )

                SwitchRow(
                    title = "실시간 오디오 파형 (20Hz–20kHz)",
                    checked = config.audioReactiveBorder,
                    info = "아일랜드 하단에 20Hz 저음부터 20kHz 고음까지 노래에 맞춰 실시간으로 움직이는 32밴드 오디오 파형을 표시합니다",
                    onChange = { on ->
                        FloatingLyricsSettings.update(context) { it.copy(audioReactiveBorder = on) }
                    }
                )

                SwitchRow(
                    title = "터치 통과 모드 (위치 잠금)",
                    checked = config.touchThrough,
                    info = "켜면 아일랜드 영역을 눌러도 아래 앱이 그대로 터치됩니다 (끄면 탭해서 재생 컨트롤 열기 / 위로 쓸어 숨기기 가능)",
                    onChange = { on ->
                        FloatingLyricsSettings.update(context) { it.copy(touchThrough = on) }
                    }
                )
                } // end if (!config.effectOnlyMode)

                val edgeStatusInfo = when {
                    config.effectOnlyMode ->
                        "이펙트 전용 모드 활성화됨 · 화면 가장자리 라운드 전체를 감싸는 슬림한 링 이펙트(곡 분위기 자동 연동)만 표시합니다"
                    appSettings.visualizer == VisualizerStyle.OFF ->
                        "현재 재생 화면 비주얼라이저가 '끄기'로 되어 있습니다. (곡 분위기 이펙트가 켜져 있거나 오토 · 멜로디 · 베이스 선택 시 자동 연동)"
                    else ->
                        "아일랜드가 켜져 있을 때 화면 가장자리 라운드까지 둘러싸는 슬림한 링(${appSettings.visualizer.label} · 곡 분위기 연동)을 전역으로 표시합니다"
                }

                SwitchRow(
                    title = "전역 화면 가장자리 분위기 링",
                    checked = config.edgeVisualizer || config.effectOnlyMode,
                    value = if (config.edgeVisualizer || config.effectOnlyMode) {
                        if (appSettings.visualizer == VisualizerStyle.OFF) "분위기 연동" else "${appSettings.visualizer.label} · 분위기 연동"
                    } else null,
                    info = edgeStatusInfo,
                    onChange = { on ->
                        FloatingLyricsSettings.update(context) { cur ->
                            cur.copy(
                                edgeVisualizer = on,
                                effectOnlyMode = if (!on) false else cur.effectOnlyMode,
                            )
                        }
                    }
                )

                if (config.edgeVisualizer || config.effectOnlyMode) {
                    SliderRow(
                        title = "가장자리 링 밝기 · 두께",
                        value = config.edgeVisualizerIntensity,
                        range = FloatingLyricsConfig.EDGE_INTENSITY_RANGE,
                        valueText = { "${(it * 100).roundToInt()}%" },
                        info = "다른 작업에 방해되지 않는 슬림한 링의 밝기와 두께를 조절합니다",
                        onSave = { v ->
                            FloatingLyricsSettings.update(context) { it.copy(edgeVisualizerIntensity = v) }
                        }
                    )
                }

                SwitchRow(
                    title = "YT Music 앱 안에서도 표시",
                    checked = config.showInApp,
                    info = "끄면 다른 앱을 쓸 때만 자동으로 표시됩니다. 켜면 지금 이 화면에서도 바로 확인하며 조절할 수 있습니다",
                    onChange = { on ->
                        FloatingLyricsSettings.update(context) { it.copy(showInApp = on) }
                    }
                )

                SwitchRow(
                    title = "일시정지 시 자동 숨김",
                    checked = config.hideWhenPaused,
                    info = "음악을 일시정지하면 3초 뒤 아일랜드를 자동으로 숨깁니다",
                    onChange = { on ->
                        FloatingLyricsSettings.update(context) { it.copy(hideWhenPaused = on) }
                    }
                )

                SwitchRow(
                    title = "상단 알림바 별도 빠른 제어 알림",
                    checked = config.showNotificationControl,
                    info = "미디어 재생 카드 외에 별도의 조용한 상태 알림으로도 ON/OFF 제어합니다",
                    onChange = { show ->
                        FloatingLyricsSettings.update(context) { it.copy(showNotificationControl = show) }
                    }
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { FloatingLyricsSettings.resetAppearance(context) }) {
                        Text("모양 기본값으로 복원", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    @Composable
    private fun DynamicIslandPreviewCard(
        config: FloatingLyricsConfig,
        modifier: Modifier = Modifier
    ) {
        val s = config.scale.coerceIn(FloatingLyricsConfig.SCALE_RANGE)
        val origS = config.origTextScale.coerceIn(FloatingLyricsConfig.ORIG_TEXT_SCALE_RANGE)
        val transS = config.transTextScale.coerceIn(FloatingLyricsConfig.TRANS_TEXT_SCALE_RANGE)
        val connected = config.style == FloatingIslandStyle.NOTCH_CONNECTED
        val islandShape = if (connected) {
            RoundedCornerShape(bottomStart = (20 * s).dp, bottomEnd = (20 * s).dp)
        } else {
            RoundedCornerShape((22 * s).dp)
        }
        val topPreviewPad = if (connected) {
            config.topOffsetDp.coerceAtLeast(0f).times(0.35f).dp
        } else {
            (18f + config.topOffsetDp.coerceAtLeast(0f) * 0.35f).dp
        }

        Column(
            modifier = modifier
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF1F2437), Color(0xFF131622))
                    )
                )
                .border(
                    width = if (config.edgeVisualizer || config.effectOnlyMode) 2.2.dp else 1.dp,
                    brush = if (config.edgeVisualizer || config.effectOnlyMode) {
                        Brush.sweepGradient(
                            listOf(
                                Color(0xFFA78BFA).copy(alpha = 0.78f),
                                Color(0xFF38BDF8).copy(alpha = 0.78f),
                                Color(0xFFF472B6).copy(alpha = 0.78f),
                                Color(0xFFA78BFA).copy(alpha = 0.78f),
                            )
                        )
                    } else {
                        Brush.linearGradient(listOf(Color.White.copy(alpha = 0.1f), Color.White.copy(alpha = 0.1f)))
                    },
                    shape = RoundedCornerShape(16.dp),
                )
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                // 모의 상태바 (시간 / 배터리 아이콘 느낌)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("9:41", color = Color.White.copy(alpha = 0.55f), fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.85f))
                    )
                    Text("5G 100%", color = Color.White.copy(alpha = 0.55f), fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }

                if (config.effectOnlyMode) {
                    Text(
                        text = "✨ 이펙트 전용 모드\n화면 라운드 가장자리 분위기 링만 표시",
                        color = Color(0xFFD8D0FF).copy(alpha = 0.85f),
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(top = 26.dp, bottom = 10.dp),
                    )
                } else {
                // 미리보기 다이나믹 아일랜드 캡슐 (분위기 그라데이션 & 회전 테두리 림 반영)
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = topPreviewPad)
                        .fillMaxWidth(config.widthPercent.coerceIn(0.58f, 0.96f))
                        .clip(islandShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color(0xFF19152E).copy(alpha = config.opacity),
                                    Color(0xFF0A0B10).copy(alpha = config.opacity),
                                    Color(0xFF121C2E).copy(alpha = config.opacity),
                                )
                            )
                        )
                        .border(
                            1.3.dp,
                            Brush.sweepGradient(
                                listOf(
                                    Color(0xFFA78BFA).copy(alpha = (0.65f * config.opacity).coerceIn(0.24f, 0.72f)),
                                    Color(0xFF38BDF8).copy(alpha = (0.65f * config.opacity).coerceIn(0.24f, 0.72f)),
                                    Color(0xFFF472B6).copy(alpha = (0.65f * config.opacity).coerceIn(0.24f, 0.72f)),
                                    Color(0xFFA78BFA).copy(alpha = (0.65f * config.opacity).coerceIn(0.24f, 0.72f)),
                                )
                            ),
                            islandShape
                        )
                        .padding(
                            start = (11 * s).dp,
                            end = (11 * s).dp,
                            top = if (connected) 16.dp else (8 * s).dp,
                            bottom = if (config.audioReactiveBorder) (6 * s).dp else (8 * s).dp
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (config.showAlbumArt) {
                            Box(
                                modifier = Modifier
                                    .size((24 * s).dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(listOf(Color(0xFF7C4DFF), Color(0xFF00B8D4)))
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("♪", color = Color.White, fontSize = (11 * s).sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width((8 * s).dp))
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Shine bright like a diamond",
                                color = Color.White,
                                fontSize = (12.5f * origS).sp,
                                lineHeight = (15.5f * origS).sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (config.showTranslation) {
                                Text(
                                    text = "다이아몬드처럼 환하게 빛나",
                                    color = Color(0xFFCEE0FF).copy(alpha = 0.88f),
                                    fontSize = (12.5f * transS).sp,
                                    lineHeight = (15.5f * transS).sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (!config.audioReactiveBorder) {
                            Spacer(Modifier.width((7 * s).dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.width(2.dp).height((6 * s).dp).clip(CircleShape).background(Color(0xFFB298FF)))
                                Box(Modifier.width(2.dp).height((11 * s).dp).clip(CircleShape).background(Color(0xFFB298FF)))
                                Box(Modifier.width(2.dp).height((8 * s).dp).clip(CircleShape).background(Color(0xFFB298FF)))
                            }
                        }
                    }

                    if (config.audioReactiveBorder) {
                        Spacer(Modifier.height((5 * s).dp))
                        val previewBars = remember {
                            listOf(
                                0.62f, 0.88f, 0.74f, 0.55f, 0.42f, 0.50f, 0.72f, 0.94f,
                                0.82f, 0.64f, 0.58f, 0.78f, 0.96f, 0.85f, 0.66f, 0.48f,
                                0.60f, 0.75f, 0.52f, 0.38f, 0.46f, 0.34f, 0.28f, 0.22f
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((16 * s).dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            previewBars.forEach { frac ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(((2.5f + frac * 13.5f) * s).dp)
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(Color(0xFFE9DDFF), Color(0xFFA78BFA), Color(0x887C4DFF))
                                            )
                                        )
                                )
                            }
                        }
                    }
                }
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = if (config.effectOnlyMode) {
                    "미리보기 · 가사 없이 화면 가장자리 라운드 분위기 링만 전역 표시"
                } else {
                    "미리보기 · 탭: 미니 컨트롤 / 위로 쓸기: 잠시 숨김"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.5f),
                fontSize = 10.sp
            )
        }
    }
}
