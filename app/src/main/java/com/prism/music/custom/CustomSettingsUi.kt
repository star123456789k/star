package com.prism.music.custom

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.prism.music.ui.screens.settings.SliderRow
import com.prism.music.ui.screens.settings.SwitchRow
import kotlin.math.roundToInt

object CustomSettingsUi {

    @Composable
    fun StripTranslationSettingRow() {
        val context = LocalContext.current
        val enabled = CustomSettings.rememberStripTranslationEnabled()
        SwitchRow(
            title = "재생바 위 가사 번역 표시",
            checked = enabled,
            info = "플레이어 재생바 위 가사 바로 아래에 번역어를 함께 표시합니다",
            onChange = { CustomSettings.setStripTranslationEnabled(context, it) }
        )
    }

    @Composable
    fun StripLyricsScaleRow() {
        val context = LocalContext.current
        val scale = CustomSettings.rememberStripLyricsScale()
        SliderRow(
            title = "플레이어 가사 글자 크기",
            value = scale,
            range = 0.7f..1.5f,
            valueText = { "${(it * 100).roundToInt()}%" },
            info = "플레이어 재생바 위 원어 가사의 글자 크기를 조절합니다",
            onSave = { CustomSettings.setStripLyricsScale(context, it) }
        )
    }

    @Composable
    fun StripTranslationScaleRow() {
        val context = LocalContext.current
        val enabled = CustomSettings.rememberStripTranslationEnabled()
        if (enabled) {
            val scale = CustomSettings.rememberStripTransScale()
            SliderRow(
                title = "플레이어 번역 글자 크기",
                value = scale,
                range = 0.6f..1.3f,
                valueText = { "${(it * 100).roundToInt()}%" },
                info = "플레이어 재생바 위 번역어의 글자 크기를 조절합니다",
                onSave = { CustomSettings.setStripTransScale(context, it) }
            )
        }
    }

    @Composable
    fun StripTopGapRow() {
        val context = LocalContext.current
        val gapDp = CustomSettings.rememberStripTopGap()
        SliderRow(
            title = "앨범 표지-가사 간격",
            value = gapDp,
            range = 0f..24f,
            valueText = { "${it.roundToInt()}dp" },
            info = "플레이어에서 앨범 표지(제목)와 아래 가사 사이의 여백을 조절합니다",
            onSave = { CustomSettings.setStripTopGap(context, it) }
        )
    }
}
