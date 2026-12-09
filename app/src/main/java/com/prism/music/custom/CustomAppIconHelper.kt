package com.prism.music.custom

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.annotation.DrawableRes
import com.prism.music.R
import com.prism.music.Strings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 앱 표시 이름 선택지: 기본 Prism, 선택 시 YT Music (앱 내 문구 및 런처 라벨 모두 연동). */
enum class AppBrandName(
    val key: String,
    val label: String,
    val description: String,
) {
    PRISM(
        key = "prism",
        label = "Prism",
        description = "기본 앱 이름 · 앱 내 문구를 Prism으로 표시",
    ),
    YT_MUSIC(
        key = "yt_music",
        label = "YT Music",
        description = "앱 이름과 앱 내 문구를 YT Music으로 표시",
    );

    companion object {
        fun fromKey(key: String?): AppBrandName =
            entries.firstOrNull { it.key == key } ?: PRISM
    }
}

/** 앱 런처 아이콘 선택지: 기본 Prism 아이콘, YT Music 아이콘 2종. */
enum class CustomAppIconPreset(
    val key: String,
    val title: String,
    val alias: String,
    @DrawableRes val backgroundRes: Int,
    @DrawableRes val foregroundRes: Int,
    val description: String,
) {
    DEFAULT(
        key = "default",
        title = "Prism",
        alias = ".MainActivity",
        backgroundRes = R.drawable.ic_launcher_background,
        foregroundRes = R.drawable.ic_launcher_foreground,
        description = "기본 Prism 아이콘",
    ),
    YTM(
        key = "ytm",
        title = "YT Music",
        alias = ".IconCustomYtm",
        backgroundRes = R.drawable.ic_custom_bg_ytm,
        foregroundRes = R.drawable.ic_custom_fg_ytm,
        description = "YT Music 스타일 아이콘",
    );

    companion object {
        fun fromKey(key: String?): CustomAppIconPreset =
            entries.firstOrNull { it.key == key } ?: DEFAULT

        fun fromAlias(alias: String): CustomAppIconPreset = when (alias) {
            ".IconCustomYtm", ".IconYtmNamePrism" -> YTM
            else -> DEFAULT
        }
    }
}

object CustomAppIconHelper {
    private const val PREFS_NAME = "star_app_icon_prefs"
    private const val KEY_SELECTED_ICON = "selected_app_icon"
    private const val KEY_APP_BRAND = "selected_app_brand"

    val ALL_KNOWN_ALIASES = listOf(
        ".MainActivity",
        ".IconPrismNameYtm",
        ".IconYtmNamePrism",
        ".IconCustomYtm",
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
    )

    private val _currentPresetFlow = MutableStateFlow(CustomAppIconPreset.DEFAULT)
    val currentPresetFlow: StateFlow<CustomAppIconPreset> = _currentPresetFlow.asStateFlow()

    private val _currentBrandFlow = MutableStateFlow(AppBrandName.PRISM)
    val currentBrandFlow: StateFlow<AppBrandName> = _currentBrandFlow.asStateFlow()

    private fun component(context: Context, alias: String): ComponentName =
        ComponentName(context.packageName, "com.prism.music$alias")

    /** (아이콘, 앱 이름) 조합에 대응하는 단일 런처 activity-alias 이름. */
    fun aliasFor(preset: CustomAppIconPreset, brand: AppBrandName): String = when (preset) {
        CustomAppIconPreset.DEFAULT -> when (brand) {
            AppBrandName.PRISM -> ".MainActivity"
            AppBrandName.YT_MUSIC -> ".IconPrismNameYtm"
        }
        CustomAppIconPreset.YTM -> when (brand) {
            AppBrandName.PRISM -> ".IconYtmNamePrism"
            AppBrandName.YT_MUSIC -> ".IconCustomYtm"
        }
    }

    fun init(context: Context) {
        val brand = getCurrentBrand(context)
        val preset = getCurrentPreset(context)
        _currentBrandFlow.value = brand
        _currentPresetFlow.value = preset
        Strings.setBrand(brand)
    }

    fun getCurrentBrand(context: Context): AppBrandName {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_APP_BRAND, null)
        if (saved != null) return AppBrandName.fromKey(saved)
        // Check enabled launcher alias as fallback
        val pm = context.packageManager
        val ytmNameAliases = listOf(".IconPrismNameYtm", ".IconCustomYtm")
        for (alias in ytmNameAliases) {
            val state = runCatching { pm.getComponentEnabledSetting(component(context, alias)) }
                .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return AppBrandName.YT_MUSIC
            }
        }
        return AppBrandName.PRISM
    }

    fun getCurrentPreset(context: Context): CustomAppIconPreset {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedKey = prefs.getString(KEY_SELECTED_ICON, null)
        if (savedKey != null) return CustomAppIconPreset.fromKey(savedKey)
        val pm = context.packageManager
        for (alias in listOf(".IconYtmNamePrism", ".IconCustomYtm")) {
            val state = runCatching { pm.getComponentEnabledSetting(component(context, alias)) }
                .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                return CustomAppIconPreset.YTM
            }
        }
        return CustomAppIconPreset.DEFAULT
    }

    /**
     * 백업 복원 직후 저장된 앱 이름 및 커스텀 런처 아이콘 프리셋을 PackageManager alias와 문자열에 자동 재적용합니다.
     */
    fun applyRestoredIconIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedIcon = prefs.getString(KEY_SELECTED_ICON, null)
        val savedBrand = prefs.getString(KEY_APP_BRAND, null)
        val targetPreset = CustomAppIconPreset.fromKey(savedIcon)
        val targetBrand = AppBrandName.fromKey(savedBrand)
        Strings.setBrand(targetBrand)
        _currentBrandFlow.value = targetBrand
        _currentPresetFlow.value = targetPreset
        if (savedIcon != null || savedBrand != null) {
            applyLauncherAlias(context, targetPreset, targetBrand)
        }
    }

    fun setAppBrand(context: Context, brand: AppBrandName) {
        val preset = _currentPresetFlow.value
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_APP_BRAND, brand.key).apply()
        Strings.setBrand(brand)
        _currentBrandFlow.value = brand
        applyLauncherAlias(context, preset, brand)

        Toast.makeText(
            context,
            "앱 이름이 ${brand.label}(으)로 변경되었습니다\n(런처 반영에 잠시 시간이 걸릴 수 있습니다)",
            Toast.LENGTH_SHORT,
        ).show()
    }

    fun setAppIcon(context: Context, preset: CustomAppIconPreset) {
        val brand = _currentBrandFlow.value
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_ICON, preset.key).apply()
        _currentPresetFlow.value = preset
        applyLauncherAlias(context, preset, brand)

        Toast.makeText(
            context,
            "${preset.title} 아이콘으로 변경되었습니다\n(런처 반영에 잠시 시간이 걸릴 수 있습니다)",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun applyLauncherAlias(context: Context, preset: CustomAppIconPreset, brand: AppBrandName) {
        val pm = context.packageManager
        val targetAlias = aliasFor(preset, brand)
        val targetComponent = component(context, targetAlias)

        ALL_KNOWN_ALIASES.filter { it != targetAlias }.forEach { otherAlias ->
            runCatching {
                pm.setComponentEnabledSetting(
                    component(context, otherAlias),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }

        runCatching {
            pm.setComponentEnabledSetting(
                targetComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
    }
}
