package com.prism.music.custom

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class FloatingIslandStyle(val label: String) {
    NOTCH_CONNECTED("상단바 연결형"),
    CAPSULE("플로팅 캡슐형"),
}

data class FloatingLyricsConfig(
    val enabled: Boolean = false,
    val style: FloatingIslandStyle = FloatingIslandStyle.NOTCH_CONNECTED,
    val opacity: Float = DEFAULT_OPACITY,
    val scale: Float = DEFAULT_SCALE,
    val widthPercent: Float = DEFAULT_WIDTH_PERCENT,
    val topOffsetDp: Float = DEFAULT_TOP_OFFSET_DP,
    val showTranslation: Boolean = true,
    val showAlbumArt: Boolean = true,
    val touchThrough: Boolean = false,
    val showInApp: Boolean = false,
    val hideWhenPaused: Boolean = true,
) {
    companion object {
        const val DEFAULT_OPACITY = 0.88f
        const val DEFAULT_SCALE = 1.0f
        const val DEFAULT_WIDTH_PERCENT = 0.84f
        const val DEFAULT_TOP_OFFSET_DP = 0f

        val OPACITY_RANGE = 0.35f..1.0f
        val SCALE_RANGE = 0.75f..1.40f
        val WIDTH_RANGE = 0.58f..0.96f
        val TOP_OFFSET_RANGE = -8f..48f
    }
}

/**
 * 다이나믹 아일랜드 스타일 플로팅 가사 설정 저장소
 */
object FloatingLyricsSettings {
    const val PREFS_NAME = "star_floating_lyrics_prefs"

    private const val KEY_ENABLED = "enabled"
    private const val KEY_STYLE = "style"
    private const val KEY_OPACITY = "opacity"
    private const val KEY_SCALE = "scale"
    private const val KEY_WIDTH_PERCENT = "width_percent"
    private const val KEY_TOP_OFFSET_DP = "top_offset_dp"
    private const val KEY_SHOW_TRANSLATION = "show_translation"
    private const val KEY_SHOW_ALBUM_ART = "show_album_art"
    private const val KEY_TOUCH_THROUGH = "touch_through"
    private const val KEY_SHOW_IN_APP = "show_in_app"
    private const val KEY_HIDE_WHEN_PAUSED = "hide_when_paused"

    @Volatile
    private var stateFlow: MutableStateFlow<FloatingLyricsConfig>? = null
    private val _permissionPulse = MutableStateFlow(0)
    val permissionPulse: StateFlow<Int> = _permissionPulse.asStateFlow()

    fun notifyPermissionChanged() {
        _permissionPulse.value = _permissionPulse.value + 1
    }

    fun canDrawOverlays(context: Context): Boolean {
        return runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
    }

    private fun readFromPrefs(context: Context): FloatingLyricsConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val styleName = prefs.getString(KEY_STYLE, FloatingIslandStyle.NOTCH_CONNECTED.name)
        val style = runCatching {
            FloatingIslandStyle.valueOf(styleName ?: FloatingIslandStyle.NOTCH_CONNECTED.name)
        }.getOrDefault(FloatingIslandStyle.NOTCH_CONNECTED)

        return FloatingLyricsConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            style = style,
            opacity = prefs.getFloat(KEY_OPACITY, FloatingLyricsConfig.DEFAULT_OPACITY)
                .coerceIn(FloatingLyricsConfig.OPACITY_RANGE),
            scale = prefs.getFloat(KEY_SCALE, FloatingLyricsConfig.DEFAULT_SCALE)
                .coerceIn(FloatingLyricsConfig.SCALE_RANGE),
            widthPercent = prefs.getFloat(KEY_WIDTH_PERCENT, FloatingLyricsConfig.DEFAULT_WIDTH_PERCENT)
                .coerceIn(FloatingLyricsConfig.WIDTH_RANGE),
            topOffsetDp = prefs.getFloat(KEY_TOP_OFFSET_DP, FloatingLyricsConfig.DEFAULT_TOP_OFFSET_DP)
                .coerceIn(FloatingLyricsConfig.TOP_OFFSET_RANGE),
            showTranslation = prefs.getBoolean(KEY_SHOW_TRANSLATION, true),
            showAlbumArt = prefs.getBoolean(KEY_SHOW_ALBUM_ART, true),
            touchThrough = prefs.getBoolean(KEY_TOUCH_THROUGH, false),
            showInApp = prefs.getBoolean(KEY_SHOW_IN_APP, false),
            hideWhenPaused = prefs.getBoolean(KEY_HIDE_WHEN_PAUSED, true),
        )
    }

    private fun getMutableFlow(context: Context): MutableStateFlow<FloatingLyricsConfig> {
        return stateFlow ?: synchronized(this) {
            stateFlow ?: MutableStateFlow(readFromPrefs(context.applicationContext)).also {
                stateFlow = it
            }
        }
    }

    fun observe(context: Context): StateFlow<FloatingLyricsConfig> {
        return getMutableFlow(context).asStateFlow()
    }

    fun get(context: Context): FloatingLyricsConfig {
        return getMutableFlow(context).value
    }

    fun save(context: Context, config: FloatingLyricsConfig) {
        val normalized = config.copy(
            opacity = config.opacity.coerceIn(FloatingLyricsConfig.OPACITY_RANGE),
            scale = config.scale.coerceIn(FloatingLyricsConfig.SCALE_RANGE),
            widthPercent = config.widthPercent.coerceIn(FloatingLyricsConfig.WIDTH_RANGE),
            topOffsetDp = config.topOffsetDp.coerceIn(FloatingLyricsConfig.TOP_OFFSET_RANGE),
        )
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, normalized.enabled)
            .putString(KEY_STYLE, normalized.style.name)
            .putFloat(KEY_OPACITY, normalized.opacity)
            .putFloat(KEY_SCALE, normalized.scale)
            .putFloat(KEY_WIDTH_PERCENT, normalized.widthPercent)
            .putFloat(KEY_TOP_OFFSET_DP, normalized.topOffsetDp)
            .putBoolean(KEY_SHOW_TRANSLATION, normalized.showTranslation)
            .putBoolean(KEY_SHOW_ALBUM_ART, normalized.showAlbumArt)
            .putBoolean(KEY_TOUCH_THROUGH, normalized.touchThrough)
            .putBoolean(KEY_SHOW_IN_APP, normalized.showInApp)
            .putBoolean(KEY_HIDE_WHEN_PAUSED, normalized.hideWhenPaused)
            .apply()
        getMutableFlow(context).value = normalized
    }

    fun update(context: Context, transform: (FloatingLyricsConfig) -> FloatingLyricsConfig) {
        val next = transform(get(context))
        save(context, next)
    }

    fun reload(context: Context) {
        getMutableFlow(context).value = readFromPrefs(context.applicationContext)
    }

    fun resetAppearance(context: Context) {
        update(context) { cur ->
            FloatingLyricsConfig(enabled = cur.enabled)
        }
    }

    @Composable
    fun rememberConfig(): FloatingLyricsConfig {
        val context = LocalContext.current
        val flow = remember(context) { observe(context) }
        val state by flow.collectAsState()
        return state
    }
}
