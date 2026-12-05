package com.prism.music.custom

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.annotation.DrawableRes
import com.prism.music.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CustomAppIconPreset(
    val key: String,
    val title: String,
    val alias: String,
    @DrawableRes val backgroundRes: Int,
    @DrawableRes val foregroundRes: Int,
    val description: String
) {
    DEFAULT(
        key = "default",
        title = "기본 (Classic)",
        alias = ".MainActivity",
        backgroundRes = R.drawable.ic_launcher_background,
        foregroundRes = R.drawable.ic_launcher_foreground,
        description = "YT Music 오리지널 스펙트럼 아이콘"
    ),
    DARK(
        key = "dark",
        title = "다크 (Dark)",
        alias = ".IconCustomDark",
        backgroundRes = R.drawable.ic_custom_bg_dark,
        foregroundRes = R.drawable.ic_custom_fg_dark,
        description = "심플하고 세련된 옵시디언 다크 테마"
    ),
    MINIMAL(
        key = "minimal",
        title = "미니멀 (Minimal)",
        alias = ".IconCustomMinimal",
        backgroundRes = R.drawable.ic_custom_bg_minimal,
        foregroundRes = R.drawable.ic_custom_fg_minimal,
        description = "깔끔한 화이트/슬레이트 미니멀리즘"
    ),
    MONO(
        key = "mono",
        title = "모노 (Monochrome)",
        alias = ".IconCustomMono",
        backgroundRes = R.drawable.ic_custom_bg_mono,
        foregroundRes = R.drawable.ic_custom_fg_mono,
        description = "선명한 고대비 블랙 & 화이트"
    ),
    COLORFUL(
        key = "colorful",
        title = "컬러풀 (Colorful)",
        alias = ".IconCustomColorful",
        backgroundRes = R.drawable.ic_custom_bg_colorful,
        foregroundRes = R.drawable.ic_custom_fg_colorful,
        description = "화려한 선셋 바이올렛 그라데이션"
    ),
    YTM(
        key = "ytm",
        title = "YouTube Music",
        alias = ".IconCustomYtm",
        backgroundRes = R.drawable.ic_custom_bg_ytm,
        foregroundRes = R.drawable.ic_custom_fg_ytm,
        description = "유튜브 뮤직 순정 레드 & 화이트 링"
    );

    companion object {
        fun fromKey(key: String): CustomAppIconPreset =
            entries.firstOrNull { it.key == key } ?: DEFAULT

        fun fromAlias(alias: String): CustomAppIconPreset =
            entries.firstOrNull { it.alias == alias } ?: DEFAULT
    }
}

object CustomAppIconHelper {
    private const val PREFS_NAME = "star_app_icon_prefs"
    private const val KEY_SELECTED_ICON = "selected_app_icon"

    val ALL_KNOWN_ALIASES = listOf(
        ".MainActivity",
        ".IconSpectrum",
        ".IconSolid",
        ".IconLight",
        ".IconWave",
        ".IconMidnight",
        ".IconDusk",
        ".IconPaper",
        ".IconNeon",
        ".IconPastel",
        ".IconLine",
        ".IconGold",
        ".IconCustomDark",
        ".IconCustomMinimal",
        ".IconCustomMono",
        ".IconCustomColorful",
        ".IconCustomYtm"
    )

    private val _currentPresetFlow = MutableStateFlow(CustomAppIconPreset.DEFAULT)
    val currentPresetFlow: StateFlow<CustomAppIconPreset> = _currentPresetFlow.asStateFlow()

    private var initialized = false

    private fun component(context: Context, alias: String): ComponentName =
        ComponentName(context.packageName, "com.prism.music$alias")

    fun init(context: Context) {
        _currentPresetFlow.value = getCurrentPreset(context)
        initialized = true
    }

    /**
     * 백업 복원 직후 저장된 커스텀 런처 아이콘 프리셋을 PackageManager alias에 자동 재적용합니다.
     */
    fun applyRestoredIconIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedKey = prefs.getString(KEY_SELECTED_ICON, null) ?: return
        val target = CustomAppIconPreset.fromKey(savedKey)
        val pm = context.packageManager
        val targetCn = component(context, target.alias)
        val alreadyEnabled = runCatching { pm.getComponentEnabledSetting(targetCn) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        if (!alreadyEnabled) {
            ALL_KNOWN_ALIASES.filter { it != target.alias }.forEach { otherAlias ->
                runCatching {
                    pm.setComponentEnabledSetting(
                        component(context, otherAlias),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }
            runCatching {
                pm.setComponentEnabledSetting(
                    targetCn,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
        _currentPresetFlow.value = target
    }

    fun getCurrentPreset(context: Context): CustomAppIconPreset {
        val pm = context.packageManager
        for (preset in CustomAppIconPreset.entries) {
            val cn = component(context, preset.alias)
            val state = runCatching { pm.getComponentEnabledSetting(cn) }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return preset
            }
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedKey = prefs.getString(KEY_SELECTED_ICON, null)
        return if (savedKey != null) CustomAppIconPreset.fromKey(savedKey) else CustomAppIconPreset.DEFAULT
    }

    fun setAppIcon(context: Context, preset: CustomAppIconPreset) {
        val pm = context.packageManager
        val targetComponent = component(context, preset.alias)

        // 1. 기존 활성 alias를 정확히 비활성화 (런처 아이콘 중복 방지)
        ALL_KNOWN_ALIASES.filter { it != preset.alias }.forEach { otherAlias ->
            val otherComponent = component(context, otherAlias)
            runCatching {
                pm.setComponentEnabledSetting(
                    otherComponent,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }

        // 2. 새 alias 활성화 (DONT_KILL_APP을 사용하여 앱 크래시/강제종료 방지)
        runCatching {
            pm.setComponentEnabledSetting(
                targetComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
        }

        // 3. 로컬 저장 및 상태 전파
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_ICON, preset.key).apply()
        _currentPresetFlow.value = preset

        Toast.makeText(
            context,
            "${preset.title} 아이콘으로 변경되었습니다\n(런처 반영에 잠시 시간이 걸릴 수 있습니다)",
            Toast.LENGTH_SHORT
        ).show()
    }
}
