package com.prism.music.custom

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 가사 표시 모드 (가사 화면 및 미니 가사 카드 공통 적용).
 */
enum class LyricsDisplayMode(
    val label: String,
    val subtitle: String,
) {
    ORIGINAL_ONLY("원문만", "원문 가사만 표시"),
    TRANSLATION("번역", "원문 + 번역"),
    PRONUNCIATION_AND_TRANSLATION("발음+번역", "원문 + 한글 독음 + 번역");

    val showsTranslation: Boolean get() = this != ORIGINAL_ONLY
    val showsPronunciation: Boolean get() = this == PRONUNCIATION_AND_TRANSLATION

    companion object {
        val DEFAULT: LyricsDisplayMode = TRANSLATION

        fun fromStored(raw: String?): LyricsDisplayMode =
            entries.firstOrNull { it.name == raw } ?: DEFAULT
    }
}

/**
 * 커스텀 설정값 관리 및 SharedPreferences 영속화
 */
object CustomSettings {
    private const val PREFS_NAME = "star_custom_prefs"
    private const val KEY_LYRICS_DISPLAY_MODE = "lyrics_display_mode"
    private const val KEY_STRIP_TRANSLATION = "strip_lyrics_translation"
    private const val KEY_STRIP_LYRICS_SCALE = "strip_lyrics_scale"
    private const val KEY_STRIP_TRANS_SCALE = "strip_trans_scale"
    private const val KEY_STRIP_TOP_GAP = "strip_top_gap_dp"
    private const val KEY_FS_VIDEO_LYRICS = "fs_video_lyrics_enabled"
    private const val KEY_FS_VIDEO_TRANSLATION = "fs_video_translation_enabled"
    private const val KEY_FS_VIDEO_TRANSLATION_ONLY = "fs_video_translation_only"
    private const val KEY_FS_VIDEO_ORIG_SCALE = "fs_video_orig_scale"
    private const val KEY_FS_VIDEO_TRANS_SCALE = "fs_video_trans_scale"
    private const val KEY_TITLE_TRANSLATION_ENABLED = "title_translation_enabled"
    private const val KEY_TITLE_TRANSLATE_ENGLISH = "title_translate_english"
    private const val KEY_TITLE_TRANSLATION_SCALE = "title_translation_scale"
    private const val KEY_EXTENDED_LIQUID_GLASS = "extended_liquid_glass"
    private const val KEY_BASS_STAR_SPEED_LEVEL = "bass_star_speed_level"
    private const val KEY_BASS_SPECTRUM_OFFSET_DP = "bass_spectrum_offset_dp"
    private const val KEY_MELODY_VARIANT = "melody_visualizer_variant"
    private const val KEY_BASS_HAPTIC_LEVEL = "bass_haptic_level"
    private const val KEY_BASS_HAPTIC_SYNC_MS = "bass_haptic_sync_ms"
    private const val KEY_BASS_HAPTIC_BT_AUTO = "bass_haptic_bt_auto_delay"
    private const val KEY_BASS_HAPTIC_BT_DELAY_MS = "bass_haptic_bt_delay_ms"
    private const val KEY_VOCAL_REACTIVE_LYRICS = "vocal_reactive_lyrics"
    private const val KEY_SCRUBBER_HEATMAP_ENABLED = "scrubber_heatmap_enabled"
    private const val KEY_SCRUBBER_HIGHLIGHT_ENABLED = "scrubber_highlight_enabled"
    private const val KEY_MOOD_EFFECT_ENABLED = "mood_effect_enabled"
    private const val KEY_MOOD_EFFECT_GLOBAL = "mood_effect_global"
    private const val KEY_MOOD_EFFECT_INTENSITY = "mood_effect_intensity"
    private const val KEY_MOOD_EFFECT_OVERRIDE = "mood_effect_override"
    private const val KEY_LIQUID_GLASS_TONE = "liquid_glass_tone"
    private const val KEY_GLASS_COVER_SHEEN = "glass_cover_sheen"
    private const val KEY_GLASS_VISUALIZER_OPTICS = "glass_visualizer_optics"
    private const val KEY_GLASS_ISLAND_BLUR = "glass_island_blur"
    private const val KEY_LIQUID_GLASS_CRYSTAL = "liquid_glass_crystal"
    private const val KEY_LIQUID_AMBIENT_BACKDROP = "liquid_ambient_backdrop"
    private const val KEY_GLASS_TILT_REFLECTION = "glass_tilt_reflection"
    private const val KEY_LYRICS_TRANS_BRIGHTNESS = "lyrics_trans_brightness"
    private const val KEY_DISABLE_DRC = "disable_drc"
    private const val KEY_VISUAL_THEME_STYLE = "visual_theme_style"

    const val MIN_LYRICS_TRANS_BRIGHTNESS = 0.45f
    const val MAX_LYRICS_TRANS_BRIGHTNESS = 1.00f
    const val DEFAULT_LYRICS_TRANS_BRIGHTNESS = 0.80f

    const val DEFAULT_LIQUID_GLASS_TONE = 1 // 0: 은은하게, 1: 균형 (권장), 2: 선명하게
    val LIQUID_GLASS_TONE_LABELS = listOf("은은하게", "균형 (권장)", "선명하게")

    fun liquidGlassIntensityMultiplier(tone: Int): Float = when (tone) {
        0 -> 0.72f
        2 -> 1.32f
        else -> 1.0f
    }

    const val DEFAULT_BASS_STAR_SPEED_LEVEL = 1 // 고정: 느림 (0.65x)
    val BASS_STAR_SPEED_LABELS = listOf("매우 느림", "느림", "보통", "빠름", "초고속")
    val BASS_STAR_SPEED_MULTIPLIERS = floatArrayOf(0.35f, 0.65f, 1.0f, 1.55f, 2.25f)

    fun bassStarSpeedMultiplier(level: Int): Float =
        BASS_STAR_SPEED_MULTIPLIERS[DEFAULT_BASS_STAR_SPEED_LEVEL]

    const val MIN_BASS_SPECTRUM_OFFSET_DP = -16f
    const val MAX_BASS_SPECTRUM_OFFSET_DP = 16f
    const val DEFAULT_BASS_SPECTRUM_OFFSET_DP = 0f

    const val MELODY_VARIANT_CURRENT = 0
    const val MELODY_VARIANT_BUILD42 = 1
    const val DEFAULT_MELODY_VARIANT = MELODY_VARIANT_BUILD42
    val MELODY_VARIANT_LABELS = listOf("와이드 오로라", "간결한 클래식")

    const val DEFAULT_BASS_HAPTIC_LEVEL = 0 // 0: 끄기, 1: 초미세, 2: 미세, 3: 보통, 4: 강함
    val BASS_HAPTIC_LABELS = listOf("끄기", "초미세", "미세", "보통", "강함")

    const val MIN_BASS_HAPTIC_SYNC_MS = -200
    const val MAX_BASS_HAPTIC_SYNC_MS = 250
    const val DEFAULT_BASS_HAPTIC_SYNC_MS = 0

    const val MIN_BASS_HAPTIC_BT_DELAY_MS = 0
    const val MAX_BASS_HAPTIC_BT_DELAY_MS = 350
    const val DEFAULT_BASS_HAPTIC_BT_DELAY_MS = 180

    const val DEFAULT_MOOD_EFFECT_INTENSITY = 1 // 0: 은은하게, 1: 보통, 2: 화려하게
    val MOOD_EFFECT_INTENSITY_LABELS = listOf("은은하게", "보통", "화려하게")

    const val DEFAULT_STRIP_SCALE = 1.0f
    const val DEFAULT_STRIP_TRANS_SCALE = 0.85f
    const val DEFAULT_STRIP_TOP_GAP = 4.0f
    const val DEFAULT_FS_VIDEO_ORIG_SCALE = 1.0f
    const val DEFAULT_FS_VIDEO_TRANS_SCALE = 0.85f
    const val DEFAULT_TITLE_TRANS_SCALE = 1.0f

    private var _stripTranslationFlow: MutableStateFlow<Boolean>? = null
    private var _stripLyricsScaleFlow: MutableStateFlow<Float>? = null
    private var _stripTransScaleFlow: MutableStateFlow<Float>? = null
    private var _stripTopGapFlow: MutableStateFlow<Float>? = null
    private var _fsVideoLyricsFlow: MutableStateFlow<Boolean>? = null
    private var _fsVideoTranslationFlow: MutableStateFlow<Boolean>? = null
    private var _fsVideoTranslationOnlyFlow: MutableStateFlow<Boolean>? = null
    private var _fsVideoOrigScaleFlow: MutableStateFlow<Float>? = null
    private var _fsVideoTransScaleFlow: MutableStateFlow<Float>? = null
    private var _titleTranslationFlow: MutableStateFlow<Boolean>? = null
    private var _titleTranslateEnglishFlow: MutableStateFlow<Boolean>? = null
    private var _titleTranslationScaleFlow: MutableStateFlow<Float>? = null
    private var _extendedLiquidGlassFlow: MutableStateFlow<Boolean>? = null
    private var _bassStarSpeedLevelFlow: MutableStateFlow<Int>? = null
    private var _bassSpectrumOffsetDpFlow: MutableStateFlow<Float>? = null
    private var _melodyVariantFlow: MutableStateFlow<Int>? = null
    private var _bassHapticLevelFlow: MutableStateFlow<Int>? = null
    private var _bassHapticSyncMsFlow: MutableStateFlow<Int>? = null
    private var _bassHapticBtAutoFlow: MutableStateFlow<Boolean>? = null
    private var _bassHapticBtDelayMsFlow: MutableStateFlow<Int>? = null
    private var _vocalReactiveLyricsFlow: MutableStateFlow<Boolean>? = null
    private var _scrubberHeatmapFlow: MutableStateFlow<Boolean>? = null
    private var _scrubberHighlightFlow: MutableStateFlow<Boolean>? = null
    private var _moodEffectEnabledFlow: MutableStateFlow<Boolean>? = null
    private var _moodEffectGlobalFlow: MutableStateFlow<Boolean>? = null
    private var _moodEffectIntensityFlow: MutableStateFlow<Int>? = null
    private var _moodEffectOverrideFlow: MutableStateFlow<String>? = null
    private var _liquidGlassToneFlow: MutableStateFlow<Int>? = null
    private var _glassCoverSheenFlow: MutableStateFlow<Boolean>? = null
    private var _glassVisualizerOpticsFlow: MutableStateFlow<Boolean>? = null
    private var _glassIslandBlurFlow: MutableStateFlow<Boolean>? = null
    private var _liquidGlassCrystalFlow: MutableStateFlow<Boolean>? = null
    private var _liquidAmbientBackdropFlow: MutableStateFlow<Boolean>? = null
    private var _glassTiltReflectionFlow: MutableStateFlow<Boolean>? = null
    private var _lyricsTransBrightnessFlow: MutableStateFlow<Float>? = null
    private var _disableDrcFlow: MutableStateFlow<Boolean>? = null
    private var _lyricsDisplayModeFlow: MutableStateFlow<LyricsDisplayMode>? = null
    private var _visualThemeStyleFlow: MutableStateFlow<VisualThemeStyle>? = null

    private fun getVisualThemeStyleFlow(context: Context): MutableStateFlow<VisualThemeStyle> {
        return _visualThemeStyleFlow ?: synchronized(this) {
            _visualThemeStyleFlow ?: MutableStateFlow(getVisualThemeStyle(context)).also {
                _visualThemeStyleFlow = it
            }
        }
    }

    fun observeVisualThemeStyle(context: Context): kotlinx.coroutines.flow.StateFlow<VisualThemeStyle> =
        getVisualThemeStyleFlow(context.applicationContext)

    fun getVisualThemeStyle(context: Context): VisualThemeStyle {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return VisualThemeStyle.fromStored(prefs.getString(KEY_VISUAL_THEME_STYLE, null))
    }

    fun setVisualThemeStyle(context: Context, style: VisualThemeStyle) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_VISUAL_THEME_STYLE, style.name).commit()
        getVisualThemeStyleFlow(context).value = style
    }

    private fun getLyricsDisplayModeFlow(context: Context): MutableStateFlow<LyricsDisplayMode> {
        return _lyricsDisplayModeFlow ?: synchronized(this) {
            _lyricsDisplayModeFlow ?: MutableStateFlow(getLyricsDisplayMode(context)).also {
                _lyricsDisplayModeFlow = it
            }
        }
    }

    fun observeLyricsDisplayMode(context: Context): kotlinx.coroutines.flow.StateFlow<LyricsDisplayMode> =
        getLyricsDisplayModeFlow(context.applicationContext)

    fun getLyricsDisplayMode(context: Context): LyricsDisplayMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return LyricsDisplayMode.fromStored(prefs.getString(KEY_LYRICS_DISPLAY_MODE, null))
    }

    fun setLyricsDisplayMode(context: Context, mode: LyricsDisplayMode) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LYRICS_DISPLAY_MODE, mode.name).commit()
        getLyricsDisplayModeFlow(context).value = mode
    }

    private fun getDisableDrcFlow(context: Context): MutableStateFlow<Boolean> {
        return _disableDrcFlow ?: synchronized(this) {
            _disableDrcFlow ?: MutableStateFlow(isDisableDrcEnabled(context)).also {
                _disableDrcFlow = it
            }
        }
    }

    fun observeDisableDrc(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getDisableDrcFlow(context.applicationContext)

    fun isDisableDrcEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_DISABLE_DRC, false)
    }

    fun setDisableDrcEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_DISABLE_DRC, enabled).commit()
        getDisableDrcFlow(context).value = enabled
    }

    private fun getLyricsTransBrightnessFlow(context: Context): MutableStateFlow<Float> {
        return _lyricsTransBrightnessFlow ?: synchronized(this) {
            _lyricsTransBrightnessFlow ?: MutableStateFlow(getLyricsTransBrightness(context)).also {
                _lyricsTransBrightnessFlow = it
            }
        }
    }

    fun observeLyricsTransBrightness(context: Context): kotlinx.coroutines.flow.StateFlow<Float> =
        getLyricsTransBrightnessFlow(context.applicationContext)

    fun getLyricsTransBrightness(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_LYRICS_TRANS_BRIGHTNESS, DEFAULT_LYRICS_TRANS_BRIGHTNESS)
            .coerceIn(MIN_LYRICS_TRANS_BRIGHTNESS, MAX_LYRICS_TRANS_BRIGHTNESS)
    }

    fun setLyricsTransBrightness(context: Context, brightness: Float) {
        val clamped = brightness.coerceIn(MIN_LYRICS_TRANS_BRIGHTNESS, MAX_LYRICS_TRANS_BRIGHTNESS)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_LYRICS_TRANS_BRIGHTNESS, clamped).commit()
        getLyricsTransBrightnessFlow(context).value = clamped
    }

    private fun getTranslationFlow(context: Context): MutableStateFlow<Boolean> {
        return _stripTranslationFlow ?: synchronized(this) {
            _stripTranslationFlow ?: MutableStateFlow(isStripTranslationEnabled(context)).also {
                _stripTranslationFlow = it
            }
        }
    }

    private fun getLyricsScaleFlow(context: Context): MutableStateFlow<Float> {
        return _stripLyricsScaleFlow ?: synchronized(this) {
            _stripLyricsScaleFlow ?: MutableStateFlow(getStripLyricsScale(context)).also {
                _stripLyricsScaleFlow = it
            }
        }
    }

    private fun getTransScaleFlow(context: Context): MutableStateFlow<Float> {
        return _stripTransScaleFlow ?: synchronized(this) {
            _stripTransScaleFlow ?: MutableStateFlow(getStripTransScale(context)).also {
                _stripTransScaleFlow = it
            }
        }
    }

    private fun getTopGapFlow(context: Context): MutableStateFlow<Float> {
        return _stripTopGapFlow ?: synchronized(this) {
            _stripTopGapFlow ?: MutableStateFlow(getStripTopGap(context)).also {
                _stripTopGapFlow = it
            }
        }
    }

    private fun getFsVideoLyricsFlow(context: Context): MutableStateFlow<Boolean> {
        return _fsVideoLyricsFlow ?: synchronized(this) {
            _fsVideoLyricsFlow ?: MutableStateFlow(isFullscreenVideoLyricsEnabled(context)).also {
                _fsVideoLyricsFlow = it
            }
        }
    }

    private fun getFsVideoTranslationFlow(context: Context): MutableStateFlow<Boolean> {
        return _fsVideoTranslationFlow ?: synchronized(this) {
            _fsVideoTranslationFlow ?: MutableStateFlow(isFullscreenVideoTranslationEnabled(context)).also {
                _fsVideoTranslationFlow = it
            }
        }
    }

    private fun getFsVideoOrigScaleFlow(context: Context): MutableStateFlow<Float> {
        return _fsVideoOrigScaleFlow ?: synchronized(this) {
            _fsVideoOrigScaleFlow ?: MutableStateFlow(getFullscreenVideoOrigScale(context)).also {
                _fsVideoOrigScaleFlow = it
            }
        }
    }

    private fun getFsVideoTransScaleFlow(context: Context): MutableStateFlow<Float> {
        return _fsVideoTransScaleFlow ?: synchronized(this) {
            _fsVideoTransScaleFlow ?: MutableStateFlow(getFullscreenVideoTransScale(context)).also {
                _fsVideoTransScaleFlow = it
            }
        }
    }

    private fun getTitleTranslationFlow(context: Context): MutableStateFlow<Boolean> {
        return _titleTranslationFlow ?: synchronized(this) {
            _titleTranslationFlow ?: MutableStateFlow(isTitleTranslationEnabled(context)).also {
                _titleTranslationFlow = it
            }
        }
    }

    private fun getTitleTranslateEnglishFlow(context: Context): MutableStateFlow<Boolean> {
        return _titleTranslateEnglishFlow ?: synchronized(this) {
            _titleTranslateEnglishFlow ?: MutableStateFlow(isTitleTranslateEnglishEnabled(context)).also {
                _titleTranslateEnglishFlow = it
            }
        }
    }

    private fun getTitleTranslationScaleFlow(context: Context): MutableStateFlow<Float> {
        return _titleTranslationScaleFlow ?: synchronized(this) {
            _titleTranslationScaleFlow ?: MutableStateFlow(getTitleTranslationScale(context)).also {
                _titleTranslationScaleFlow = it
            }
        }
    }

    private fun getExtendedLiquidGlassFlow(context: Context): MutableStateFlow<Boolean> {
        return _extendedLiquidGlassFlow ?: synchronized(this) {
            _extendedLiquidGlassFlow ?: MutableStateFlow(isExtendedLiquidGlassEnabled(context)).also {
                _extendedLiquidGlassFlow = it
            }
        }
    }

    fun isStripTranslationEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_STRIP_TRANSLATION, true) // 기본값: 켜짐 (true)
    }

    fun setStripTranslationEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_STRIP_TRANSLATION, enabled).apply()
        getTranslationFlow(context).value = enabled
    }

    fun getStripLyricsScale(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_STRIP_LYRICS_SCALE, DEFAULT_STRIP_SCALE)
    }

    fun setStripLyricsScale(context: Context, scale: Float) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_STRIP_LYRICS_SCALE, scale).apply()
        getLyricsScaleFlow(context).value = scale
    }

    fun getStripTransScale(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_STRIP_TRANS_SCALE, DEFAULT_STRIP_TRANS_SCALE)
    }

    fun setStripTransScale(context: Context, scale: Float) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_STRIP_TRANS_SCALE, scale).apply()
        getTransScaleFlow(context).value = scale
    }

    fun getStripTopGap(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_STRIP_TOP_GAP, DEFAULT_STRIP_TOP_GAP)
    }

    fun setStripTopGap(context: Context, gapDp: Float) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_STRIP_TOP_GAP, gapDp).apply()
        getTopGapFlow(context).value = gapDp
    }

    fun isFullscreenVideoLyricsEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_FS_VIDEO_LYRICS, true)
    }

    fun setFullscreenVideoLyricsEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_FS_VIDEO_LYRICS, enabled).apply()
        getFsVideoLyricsFlow(context).value = enabled
    }

    fun isFullscreenVideoTranslationEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_FS_VIDEO_TRANSLATION, isStripTranslationEnabled(context))
    }

    fun setFullscreenVideoTranslationEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_FS_VIDEO_TRANSLATION, enabled).apply()
        getFsVideoTranslationFlow(context).value = enabled
    }

    private fun getFsVideoTranslationOnlyFlow(context: Context): MutableStateFlow<Boolean> =
        _fsVideoTranslationOnlyFlow ?: synchronized(this) {
            _fsVideoTranslationOnlyFlow ?: MutableStateFlow(isFullscreenVideoTranslationOnly(context)).also {
                _fsVideoTranslationOnlyFlow = it
            }
        }

    fun isFullscreenVideoTranslationOnly(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_FS_VIDEO_TRANSLATION_ONLY, false)
    }

    fun setFullscreenVideoTranslationOnly(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_FS_VIDEO_TRANSLATION_ONLY, enabled).apply()
        getFsVideoTranslationOnlyFlow(context).value = enabled
    }

    private fun getBassHapticBtAutoFlow(context: Context): MutableStateFlow<Boolean> =
        _bassHapticBtAutoFlow ?: synchronized(this) {
            _bassHapticBtAutoFlow ?: MutableStateFlow(isBassHapticBtAutoDelayEnabled(context)).also {
                _bassHapticBtAutoFlow = it
            }
        }

    fun observeBassHapticBtAutoDelayEnabled(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getBassHapticBtAutoFlow(context.applicationContext)

    fun isBassHapticBtAutoDelayEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_BASS_HAPTIC_BT_AUTO, true)
    }

    fun setBassHapticBtAutoDelayEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_BASS_HAPTIC_BT_AUTO, enabled).apply()
        getBassHapticBtAutoFlow(context).value = enabled
    }

    private fun getBassHapticBtDelayMsFlow(context: Context): MutableStateFlow<Int> =
        _bassHapticBtDelayMsFlow ?: synchronized(this) {
            _bassHapticBtDelayMsFlow ?: MutableStateFlow(getBassHapticBtDelayMs(context)).also {
                _bassHapticBtDelayMsFlow = it
            }
        }

    fun observeBassHapticBtDelayMs(context: Context): kotlinx.coroutines.flow.StateFlow<Int> =
        getBassHapticBtDelayMsFlow(context.applicationContext)

    fun getBassHapticBtDelayMs(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_BASS_HAPTIC_BT_DELAY_MS, DEFAULT_BASS_HAPTIC_BT_DELAY_MS)
            .coerceIn(MIN_BASS_HAPTIC_BT_DELAY_MS, MAX_BASS_HAPTIC_BT_DELAY_MS)
    }

    fun setBassHapticBtDelayMs(context: Context, delayMs: Int) {
        val clamped = delayMs.coerceIn(MIN_BASS_HAPTIC_BT_DELAY_MS, MAX_BASS_HAPTIC_BT_DELAY_MS)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_BASS_HAPTIC_BT_DELAY_MS, clamped).apply()
        getBassHapticBtDelayMsFlow(context).value = clamped
    }

    fun getFullscreenVideoOrigScale(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_FS_VIDEO_ORIG_SCALE, DEFAULT_FS_VIDEO_ORIG_SCALE).coerceIn(0.65f, 1.60f)
    }

    fun setFullscreenVideoOrigScale(context: Context, scale: Float) {
        val clamped = scale.coerceIn(0.65f, 1.60f)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_FS_VIDEO_ORIG_SCALE, clamped).apply()
        getFsVideoOrigScaleFlow(context).value = clamped
    }

    fun getFullscreenVideoTransScale(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_FS_VIDEO_TRANS_SCALE, DEFAULT_FS_VIDEO_TRANS_SCALE).coerceIn(0.55f, 1.50f)
    }

    fun setFullscreenVideoTransScale(context: Context, scale: Float) {
        val clamped = scale.coerceIn(0.55f, 1.50f)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_FS_VIDEO_TRANS_SCALE, clamped).apply()
        getFsVideoTransScaleFlow(context).value = clamped
    }

    fun isTitleTranslationEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_TITLE_TRANSLATION_ENABLED, true)
    }

    fun setTitleTranslationEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_TITLE_TRANSLATION_ENABLED, enabled).apply()
        getTitleTranslationFlow(context).value = enabled
    }

    fun isTitleTranslateEnglishEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_TITLE_TRANSLATE_ENGLISH, false)
    }

    fun setTitleTranslateEnglishEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_TITLE_TRANSLATE_ENGLISH, enabled).apply()
        getTitleTranslateEnglishFlow(context).value = enabled
    }

    fun getTitleTranslationScale(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(KEY_TITLE_TRANSLATION_SCALE, DEFAULT_TITLE_TRANS_SCALE).coerceIn(0.65f, 1.60f)
    }

    fun setTitleTranslationScale(context: Context, scale: Float) {
        val clamped = scale.coerceIn(0.65f, 1.60f)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat(KEY_TITLE_TRANSLATION_SCALE, clamped).apply()
        getTitleTranslationScaleFlow(context).value = clamped
    }

    fun observeExtendedLiquidGlass(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getExtendedLiquidGlassFlow(context.applicationContext)

    fun isExtendedLiquidGlassEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_EXTENDED_LIQUID_GLASS, true)
    }

    fun setExtendedLiquidGlassEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_EXTENDED_LIQUID_GLASS, enabled).commit()
        getExtendedLiquidGlassFlow(context).value = enabled
    }

    private fun getLiquidGlassToneFlow(context: Context): MutableStateFlow<Int> {
        return _liquidGlassToneFlow ?: synchronized(this) {
            _liquidGlassToneFlow ?: MutableStateFlow(getLiquidGlassTone(context)).also {
                _liquidGlassToneFlow = it
            }
        }
    }

    fun observeLiquidGlassTone(context: Context): kotlinx.coroutines.flow.StateFlow<Int> =
        getLiquidGlassToneFlow(context.applicationContext)

    fun getLiquidGlassTone(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_LIQUID_GLASS_TONE, DEFAULT_LIQUID_GLASS_TONE).coerceIn(0, 2)
    }

    fun setLiquidGlassTone(context: Context, tone: Int) {
        val clamped = tone.coerceIn(0, 2)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_LIQUID_GLASS_TONE, clamped).commit()
        getLiquidGlassToneFlow(context).value = clamped
    }

    private fun getGlassCoverSheenFlow(context: Context): MutableStateFlow<Boolean> {
        return _glassCoverSheenFlow ?: synchronized(this) {
            _glassCoverSheenFlow ?: MutableStateFlow(isGlassCoverSheenEnabled(context)).also {
                _glassCoverSheenFlow = it
            }
        }
    }

    fun isGlassCoverSheenEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_GLASS_COVER_SHEEN, true)
    }

    fun setGlassCoverSheenEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_GLASS_COVER_SHEEN, enabled).commit()
        getGlassCoverSheenFlow(context).value = enabled
    }

    private fun getGlassVisualizerOpticsFlow(context: Context): MutableStateFlow<Boolean> {
        return _glassVisualizerOpticsFlow ?: synchronized(this) {
            _glassVisualizerOpticsFlow ?: MutableStateFlow(isGlassVisualizerOpticsEnabled(context)).also {
                _glassVisualizerOpticsFlow = it
            }
        }
    }

    fun isGlassVisualizerOpticsEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_GLASS_VISUALIZER_OPTICS, true)
    }

    fun setGlassVisualizerOpticsEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_GLASS_VISUALIZER_OPTICS, enabled).commit()
        getGlassVisualizerOpticsFlow(context).value = enabled
    }

    private fun getGlassIslandBlurFlow(context: Context): MutableStateFlow<Boolean> {
        return _glassIslandBlurFlow ?: synchronized(this) {
            _glassIslandBlurFlow ?: MutableStateFlow(isGlassIslandBlurEnabled(context)).also {
                _glassIslandBlurFlow = it
            }
        }
    }

    fun observeGlassIslandBlur(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getGlassIslandBlurFlow(context.applicationContext)

    fun isGlassIslandBlurEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_GLASS_ISLAND_BLUR, true)
    }

    fun setGlassIslandBlurEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_GLASS_ISLAND_BLUR, enabled).commit()
        getGlassIslandBlurFlow(context).value = enabled
    }

    private fun getGlassTiltReflectionFlow(context: Context): MutableStateFlow<Boolean> {
        return _glassTiltReflectionFlow ?: synchronized(this) {
            _glassTiltReflectionFlow ?: MutableStateFlow(isGlassTiltReflectionEnabled(context)).also {
                _glassTiltReflectionFlow = it
            }
        }
    }

    fun isGlassTiltReflectionEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_GLASS_TILT_REFLECTION, false)
    }

    fun setGlassTiltReflectionEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_GLASS_TILT_REFLECTION, enabled).commit()
        getGlassTiltReflectionFlow(context).value = enabled
    }

    private fun getLiquidGlassCrystalFlow(context: Context): MutableStateFlow<Boolean> {
        return _liquidGlassCrystalFlow ?: synchronized(this) {
            _liquidGlassCrystalFlow ?: MutableStateFlow(isLiquidGlassCrystalEnabled(context)).also {
                _liquidGlassCrystalFlow = it
            }
        }
    }

    fun observeLiquidGlassCrystal(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getLiquidGlassCrystalFlow(context.applicationContext)

    fun isLiquidGlassCrystalEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_LIQUID_GLASS_CRYSTAL, false)
    }

    fun setLiquidGlassCrystalEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_LIQUID_GLASS_CRYSTAL, enabled).commit()
        getLiquidGlassCrystalFlow(context).value = enabled
    }

    private fun getLiquidAmbientBackdropFlow(context: Context): MutableStateFlow<Boolean> {
        return _liquidAmbientBackdropFlow ?: synchronized(this) {
            _liquidAmbientBackdropFlow ?: MutableStateFlow(isLiquidAmbientBackdropEnabled(context)).also {
                _liquidAmbientBackdropFlow = it
            }
        }
    }

    fun isLiquidAmbientBackdropEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_LIQUID_AMBIENT_BACKDROP, false)
    }

    fun setLiquidAmbientBackdropEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_LIQUID_AMBIENT_BACKDROP, enabled).commit()
        getLiquidAmbientBackdropFlow(context).value = enabled
    }

    private fun getBassStarSpeedLevelFlow(context: Context): MutableStateFlow<Int> {
        return _bassStarSpeedLevelFlow ?: synchronized(this) {
            _bassStarSpeedLevelFlow ?: MutableStateFlow(getBassStarSpeedLevel(context)).also {
                _bassStarSpeedLevelFlow = it
            }
        }
    }

    fun getBassStarSpeedLevel(context: Context): Int = DEFAULT_BASS_STAR_SPEED_LEVEL

    fun setBassStarSpeedLevel(context: Context, level: Int) {
        getBassStarSpeedLevelFlow(context).value = DEFAULT_BASS_STAR_SPEED_LEVEL
    }

    private fun getBassSpectrumOffsetDpFlow(context: Context): MutableStateFlow<Float> {
        return _bassSpectrumOffsetDpFlow ?: synchronized(this) {
            _bassSpectrumOffsetDpFlow ?: MutableStateFlow(getBassSpectrumOffsetDp(context)).also {
                _bassSpectrumOffsetDpFlow = it
            }
        }
    }

    fun getBassSpectrumOffsetDp(context: Context): Float = DEFAULT_BASS_SPECTRUM_OFFSET_DP

    fun setBassSpectrumOffsetDp(context: Context, offsetDp: Float) {
        getBassSpectrumOffsetDpFlow(context).value = DEFAULT_BASS_SPECTRUM_OFFSET_DP
    }

    private fun getMelodyVariantFlow(context: Context): MutableStateFlow<Int> {
        return _melodyVariantFlow ?: synchronized(this) {
            _melodyVariantFlow ?: MutableStateFlow(getMelodyVariant(context)).also {
                _melodyVariantFlow = it
            }
        }
    }

    fun observeMelodyVariant(context: Context): kotlinx.coroutines.flow.StateFlow<Int> =
        getMelodyVariantFlow(context.applicationContext)

    fun getMelodyVariant(context: Context): Int = MELODY_VARIANT_BUILD42

    fun setMelodyVariant(context: Context, variant: Int) {
        getMelodyVariantFlow(context).value = MELODY_VARIANT_BUILD42
    }

    private fun getBassHapticLevelFlow(context: Context): MutableStateFlow<Int> {
        return _bassHapticLevelFlow ?: synchronized(this) {
            _bassHapticLevelFlow ?: MutableStateFlow(getBassHapticLevel(context)).also {
                _bassHapticLevelFlow = it
            }
        }
    }

    fun observeBassHapticLevel(context: Context): kotlinx.coroutines.flow.StateFlow<Int> =
        getBassHapticLevelFlow(context.applicationContext)

    fun getBassHapticLevel(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_BASS_HAPTIC_LEVEL, DEFAULT_BASS_HAPTIC_LEVEL)
            .coerceIn(0, BASS_HAPTIC_LABELS.lastIndex)
    }

    fun setBassHapticLevel(context: Context, level: Int) {
        val clamped = level.coerceIn(0, BASS_HAPTIC_LABELS.lastIndex)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_BASS_HAPTIC_LEVEL, clamped).commit()
        getBassHapticLevelFlow(context).value = clamped
    }

    private fun getBassHapticSyncMsFlow(context: Context): MutableStateFlow<Int> {
        return _bassHapticSyncMsFlow ?: synchronized(this) {
            _bassHapticSyncMsFlow ?: MutableStateFlow(getBassHapticSyncMs(context)).also {
                _bassHapticSyncMsFlow = it
            }
        }
    }

    fun observeBassHapticSyncMs(context: Context): kotlinx.coroutines.flow.StateFlow<Int> =
        getBassHapticSyncMsFlow(context.applicationContext)

    fun getBassHapticSyncMs(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_BASS_HAPTIC_SYNC_MS, DEFAULT_BASS_HAPTIC_SYNC_MS)
            .coerceIn(MIN_BASS_HAPTIC_SYNC_MS, MAX_BASS_HAPTIC_SYNC_MS)
    }

    fun setBassHapticSyncMs(context: Context, offsetMs: Int) {
        val clamped = offsetMs.coerceIn(MIN_BASS_HAPTIC_SYNC_MS, MAX_BASS_HAPTIC_SYNC_MS)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_BASS_HAPTIC_SYNC_MS, clamped).commit()
        getBassHapticSyncMsFlow(context).value = clamped
    }

    private fun getScrubberHeatmapFlow(context: Context): MutableStateFlow<Boolean> {
        return _scrubberHeatmapFlow ?: synchronized(this) {
            _scrubberHeatmapFlow ?: MutableStateFlow(isScrubberHeatmapEnabled(context)).also {
                _scrubberHeatmapFlow = it
            }
        }
    }

    fun isScrubberHeatmapEnabled(context: Context): Boolean = false

    fun setScrubberHeatmapEnabled(context: Context, enabled: Boolean) {
        getScrubberHeatmapFlow(context).value = false
    }

    private fun getScrubberHighlightFlow(context: Context): MutableStateFlow<Boolean> {
        return _scrubberHighlightFlow ?: synchronized(this) {
            _scrubberHighlightFlow ?: MutableStateFlow(false).also {
                _scrubberHighlightFlow = it
            }
        }
    }

    fun isScrubberHighlightEnabled(context: Context): Boolean = false

    fun setScrubberHighlightEnabled(context: Context, enabled: Boolean) {
        getScrubberHighlightFlow(context).value = false
    }

    private fun getVocalReactiveLyricsFlow(context: Context): MutableStateFlow<Boolean> {
        return _vocalReactiveLyricsFlow ?: synchronized(this) {
            _vocalReactiveLyricsFlow ?: MutableStateFlow(isVocalReactiveLyricsEnabled(context)).also {
                _vocalReactiveLyricsFlow = it
            }
        }
    }

    fun isVocalReactiveLyricsEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_VOCAL_REACTIVE_LYRICS, true)
    }

    fun setVocalReactiveLyricsEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_VOCAL_REACTIVE_LYRICS, enabled).commit()
        getVocalReactiveLyricsFlow(context).value = enabled
    }

    private fun getMoodEffectEnabledFlow(context: Context): MutableStateFlow<Boolean> {
        return _moodEffectEnabledFlow ?: synchronized(this) {
            _moodEffectEnabledFlow ?: MutableStateFlow(isMoodEffectEnabled(context)).also {
                _moodEffectEnabledFlow = it
            }
        }
    }

    fun observeMoodEffectEnabled(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        getMoodEffectEnabledFlow(context.applicationContext)

    fun isMoodEffectEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_MOOD_EFFECT_ENABLED, true)
    }

    fun setMoodEffectEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_MOOD_EFFECT_ENABLED, enabled).commit()
        getMoodEffectEnabledFlow(context).value = enabled
    }

    private fun getMoodEffectGlobalFlow(context: Context): MutableStateFlow<Boolean> {
        return _moodEffectGlobalFlow ?: synchronized(this) {
            _moodEffectGlobalFlow ?: MutableStateFlow(isMoodEffectGlobal(context)).also {
                _moodEffectGlobalFlow = it
            }
        }
    }

    /** 켜져 있으면 곡 분위기 이펙트가 홈·플레이리스트 등 앱 전역 배경에도, 꺼져 있으면 재생 화면에만 나타납니다. */
    fun isMoodEffectGlobal(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_MOOD_EFFECT_GLOBAL, true)
    }

    fun setMoodEffectGlobal(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_MOOD_EFFECT_GLOBAL, enabled).commit()
        getMoodEffectGlobalFlow(context).value = enabled
    }

    @Composable
    fun rememberMoodEffectGlobal(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getMoodEffectGlobalFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    private fun getMoodEffectIntensityFlow(context: Context): MutableStateFlow<Int> {
        return _moodEffectIntensityFlow ?: synchronized(this) {
            _moodEffectIntensityFlow ?: MutableStateFlow(getMoodEffectIntensity(context)).also {
                _moodEffectIntensityFlow = it
            }
        }
    }

    fun getMoodEffectIntensity(context: Context): Int = DEFAULT_MOOD_EFFECT_INTENSITY

    fun setMoodEffectIntensity(context: Context, level: Int) {
        getMoodEffectIntensityFlow(context).value = DEFAULT_MOOD_EFFECT_INTENSITY
    }

    private fun getMoodEffectOverrideFlow(context: Context): MutableStateFlow<String> {
        return _moodEffectOverrideFlow ?: synchronized(this) {
            _moodEffectOverrideFlow ?: MutableStateFlow(getMoodEffectOverride(context)).also {
                _moodEffectOverrideFlow = it
            }
        }
    }

    fun observeMoodEffectOverride(context: Context): kotlinx.coroutines.flow.StateFlow<String> =
        getMoodEffectOverrideFlow(context.applicationContext)

    fun getMoodEffectOverride(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_MOOD_EFFECT_OVERRIDE, "") ?: ""
    }

    fun setMoodEffectOverride(context: Context, themeName: String) {
        val clean = themeName.trim()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_MOOD_EFFECT_OVERRIDE, clean).commit()
        getMoodEffectOverrideFlow(context).value = clean
    }

    fun reload(context: Context) {
        _stripTranslationFlow?.value = isStripTranslationEnabled(context)
        _stripLyricsScaleFlow?.value = getStripLyricsScale(context)
        _stripTransScaleFlow?.value = getStripTransScale(context)
        _stripTopGapFlow?.value = getStripTopGap(context)
        _fsVideoLyricsFlow?.value = isFullscreenVideoLyricsEnabled(context)
        _fsVideoTranslationFlow?.value = isFullscreenVideoTranslationEnabled(context)
        _fsVideoTranslationOnlyFlow?.value = isFullscreenVideoTranslationOnly(context)
        _fsVideoOrigScaleFlow?.value = getFullscreenVideoOrigScale(context)
        _fsVideoTransScaleFlow?.value = getFullscreenVideoTransScale(context)
        _titleTranslationFlow?.value = isTitleTranslationEnabled(context)
        _titleTranslateEnglishFlow?.value = isTitleTranslateEnglishEnabled(context)
        _titleTranslationScaleFlow?.value = getTitleTranslationScale(context)
        _extendedLiquidGlassFlow?.value = isExtendedLiquidGlassEnabled(context)
        _bassStarSpeedLevelFlow?.value = getBassStarSpeedLevel(context)
        _bassSpectrumOffsetDpFlow?.value = getBassSpectrumOffsetDp(context)
        _melodyVariantFlow?.value = getMelodyVariant(context)
        _bassHapticLevelFlow?.value = getBassHapticLevel(context)
        _bassHapticSyncMsFlow?.value = getBassHapticSyncMs(context)
        _bassHapticBtAutoFlow?.value = isBassHapticBtAutoDelayEnabled(context)
        _bassHapticBtDelayMsFlow?.value = getBassHapticBtDelayMs(context)
        _vocalReactiveLyricsFlow?.value = isVocalReactiveLyricsEnabled(context)
        _scrubberHeatmapFlow?.value = isScrubberHeatmapEnabled(context)
        _scrubberHighlightFlow?.value = isScrubberHighlightEnabled(context)
        _moodEffectEnabledFlow?.value = isMoodEffectEnabled(context)
        _moodEffectGlobalFlow?.value = isMoodEffectGlobal(context)
        _moodEffectIntensityFlow?.value = getMoodEffectIntensity(context)
        _moodEffectOverrideFlow?.value = getMoodEffectOverride(context)
        _liquidGlassToneFlow?.value = getLiquidGlassTone(context)
        _glassCoverSheenFlow?.value = isGlassCoverSheenEnabled(context)
        _glassVisualizerOpticsFlow?.value = isGlassVisualizerOpticsEnabled(context)
        _glassIslandBlurFlow?.value = isGlassIslandBlurEnabled(context)
        _liquidGlassCrystalFlow?.value = isLiquidGlassCrystalEnabled(context)
        _liquidAmbientBackdropFlow?.value = isLiquidAmbientBackdropEnabled(context)
        _glassTiltReflectionFlow?.value = isGlassTiltReflectionEnabled(context)
        _lyricsTransBrightnessFlow?.value = getLyricsTransBrightness(context)
        _disableDrcFlow?.value = isDisableDrcEnabled(context)
        _lyricsDisplayModeFlow?.value = getLyricsDisplayMode(context)
        _visualThemeStyleFlow?.value = getVisualThemeStyle(context)
    }

    @Composable
    fun rememberStripTranslationEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getTranslationFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberStripLyricsScale(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getLyricsScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberStripTransScale(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getTransScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberStripTopGap(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getTopGapFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberFullscreenVideoLyricsEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getFsVideoLyricsFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberFullscreenVideoTranslationEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getFsVideoTranslationFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberFullscreenVideoTranslationOnly(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getFsVideoTranslationOnlyFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberBassHapticBtAutoDelayEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getBassHapticBtAutoFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberBassHapticBtDelayMs(): Int {
        val context = LocalContext.current
        val flow = remember(context) { getBassHapticBtDelayMsFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberFullscreenVideoOrigScale(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getFsVideoOrigScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberFullscreenVideoTransScale(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getFsVideoTransScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberTitleTranslationEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getTitleTranslationFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberTitleTranslateEnglishEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getTitleTranslateEnglishFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberTitleTranslationScale(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getTitleTranslationScaleFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberExtendedLiquidGlass(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getExtendedLiquidGlassFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberLiquidGlassTone(): Int {
        val context = LocalContext.current
        val flow = remember(context) { getLiquidGlassToneFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberGlassCoverSheen(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getGlassCoverSheenFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberGlassVisualizerOptics(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getGlassVisualizerOpticsFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberGlassIslandBlur(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getGlassIslandBlurFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberGlassTiltReflection(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getGlassTiltReflectionFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberLiquidGlassCrystal(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getLiquidGlassCrystalFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberLiquidAmbientBackdrop(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getLiquidAmbientBackdropFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberBassStarSpeedLevel(): Int {
        val context = LocalContext.current
        val flow = remember(context) { getBassStarSpeedLevelFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberBassSpectrumOffsetDp(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getBassSpectrumOffsetDpFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberMelodyVariant(): Int {
        val context = LocalContext.current
        val flow = remember(context) { getMelodyVariantFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberBassHapticLevel(): Int {
        val context = LocalContext.current
        val flow = remember(context) { getBassHapticLevelFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberBassHapticSyncMs(): Int {
        val context = LocalContext.current
        val flow = remember(context) { getBassHapticSyncMsFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberScrubberHeatmapEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getScrubberHeatmapFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberScrubberHighlightEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getScrubberHighlightFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberVocalReactiveLyricsEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getVocalReactiveLyricsFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberMoodEffectEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getMoodEffectEnabledFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberMoodEffectIntensity(): Int {
        val context = LocalContext.current
        val flow = remember(context) { getMoodEffectIntensityFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberMoodEffectOverride(): String {
        val context = LocalContext.current
        val flow = remember(context) { getMoodEffectOverrideFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberLyricsTransBrightness(): Float {
        val context = LocalContext.current
        val flow = remember(context) { getLyricsTransBrightnessFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberDisableDrc(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getDisableDrcFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberLyricsDisplayMode(): LyricsDisplayMode {
        val context = LocalContext.current
        val flow = remember(context) { getLyricsDisplayModeFlow(context) }
        val state by flow.collectAsState()
        return state
    }

    @Composable
    fun rememberVisualThemeStyle(): VisualThemeStyle {
        val context = LocalContext.current
        val flow = remember(context) { getVisualThemeStyleFlow(context) }
        val state by flow.collectAsState()
        return state
    }
}
