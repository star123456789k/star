package com.prism.music.custom

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.prism.music.ui.screens.settings.SwitchRow

object CustomSettingsUi {
    @Composable
    fun StripTranslationSettingRow() {
        val context = LocalContext.current
        val enabled = CustomSettings.rememberStripTranslationEnabled()
        SwitchRow(
            title = "재생바 위 가사 번역 표시",
            checked = enabled,
            info = "플레이어 재생바 위 한 줄 가사 바로 아래에 번역어를 함께 표시합니다",
            onChange = { CustomSettings.setStripTranslationEnabled(context, it) }
        )
    }
}
