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
    val origTextScale: Float = DEFAULT_ORIG_TEXT_SCALE,
    val transTextScale: Float = DEFAULT_TRANS_TEXT_SCALE,
    val widthPercent: Float = DEFAULT_WIDTH_PERCENT,
    val topOffsetDp: Float = DEFAULT_TOP_OFFSET_DP,
    val showTranslation: Boolean = true,
    val showAlbumArt: Boolean = true,
    val touchThrough: Boolean = false,
    val showInApp: Boolean = false,
    val hideWhenPaused: Boolean = true,
    val showMediaButton: Boolean = true,
    val showNotificationControl: Boolean = false,
    val audioReactiveBorder: Boolean = true,
    val edgeVisualizer: Boolean = true,
    val edgeVisualizerIntensity: Float = DEFAULT_EDGE_INTENSITY,
    val effectOnlyMode: Boolean = false,
) {
    companion object {
        const val DEFAULT_OPACITY = 0.88f
        const val DEFAULT_SCALE = 1.0f
        const val DEFAULT_ORIG_TEXT_SCALE = 1.0f
        const val DEFAULT_TRANS_TEXT_SCALE = 0.85f
        const val DEFAULT_WIDTH_PERCENT = 0.84f
        const val DEFAULT_TOP_OFFSET_DP = 0f
        const val DEFAULT_EDGE_INTENSITY = 0.85f

        val OPACITY_RANGE = 0.35f..1.0f
        val SCALE_RANGE = 0.75f..1.40f
        val ORIG_TEXT_SCALE_RANGE = 0.65f..1.60f
        val TRANS_TEXT_SCALE_RANGE = 0.55f..1.50f
        val WIDTH_RANGE = 0.58f..0.96f
        val TOP_OFFSET_RANGE = -8f..48f
        val EDGE_INTENSITY_RANGE = 0.35f..1.40f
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
    private const val KEY_ORIG_TEXT_SCALE = "orig_text_scale"
    private const val KEY_TRANS_TEXT_SCALE = "trans_text_scale"
    private const val KEY_WIDTH_PERCENT = "width_percent"
    private const val KEY_TOP_OFFSET_DP = "top_offset_dp"
    private const val KEY_SHOW_TRANSLATION = "show_translation"
    private const val KEY_SHOW_ALBUM_ART = "show_album_art"
    private const val KEY_TOUCH_THROUGH = "touch_through"
    private const val KEY_SHOW_IN_APP = "show_in_app"
    private const val KEY_HIDE_WHEN_PAUSED = "hide_when_paused"
    private const val KEY_SHOW_MEDIA_BUTTON = "show_media_button"
    private const val KEY_SHOW_NOTIFICATION_CONTROL = "show_notification_control"
    private const val KEY_AUDIO_REACTIVE_BORDER = "audio_reactive_border"
    private const val KEY_EDGE_VISUALIZER = "edge_visualizer"
    private const val KEY_EDGE_VISUALIZER_INTENSITY = "edge_visualizer_intensity"
    private const val KEY_EFFECT_ONLY_MODE = "effect_only_mode"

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
            origTextScale = prefs.getFloat(KEY_ORIG_TEXT_SCALE, FloatingLyricsConfig.DEFAULT_ORIG_TEXT_SCALE)
                .coerceIn(FloatingLyricsConfig.ORIG_TEXT_SCALE_RANGE),
            transTextScale = prefs.getFloat(KEY_TRANS_TEXT_SCALE, FloatingLyricsConfig.DEFAULT_TRANS_TEXT_SCALE)
                .coerceIn(FloatingLyricsConfig.TRANS_TEXT_SCALE_RANGE),
            widthPercent = prefs.getFloat(KEY_WIDTH_PERCENT, FloatingLyricsConfig.DEFAULT_WIDTH_PERCENT)
                .coerceIn(FloatingLyricsConfig.WIDTH_RANGE),
            topOffsetDp = prefs.getFloat(KEY_TOP_OFFSET_DP, FloatingLyricsConfig.DEFAULT_TOP_OFFSET_DP)
                .coerceIn(FloatingLyricsConfig.TOP_OFFSET_RANGE),
            showTranslation = prefs.getBoolean(KEY_SHOW_TRANSLATION, true),
            showAlbumArt = prefs.getBoolean(KEY_SHOW_ALBUM_ART, true),
            touchThrough = prefs.getBoolean(KEY_TOUCH_THROUGH, false),
            showInApp = prefs.getBoolean(KEY_SHOW_IN_APP, false),
            hideWhenPaused = prefs.getBoolean(KEY_HIDE_WHEN_PAUSED, true),
            showMediaButton = prefs.getBoolean(KEY_SHOW_MEDIA_BUTTON, true),
            showNotificationControl = prefs.getBoolean(KEY_SHOW_NOTIFICATION_CONTROL, false),
            audioReactiveBorder = prefs.getBoolean(KEY_AUDIO_REACTIVE_BORDER, true),
            edgeVisualizer = prefs.getBoolean(KEY_EDGE_VISUALIZER, true),
            edgeVisualizerIntensity = prefs.getFloat(KEY_EDGE_VISUALIZER_INTENSITY, FloatingLyricsConfig.DEFAULT_EDGE_INTENSITY)
                .coerceIn(FloatingLyricsConfig.EDGE_INTENSITY_RANGE),
            effectOnlyMode = prefs.getBoolean(KEY_EFFECT_ONLY_MODE, false),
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
            origTextScale = config.origTextScale.coerceIn(FloatingLyricsConfig.ORIG_TEXT_SCALE_RANGE),
            transTextScale = config.transTextScale.coerceIn(FloatingLyricsConfig.TRANS_TEXT_SCALE_RANGE),
            widthPercent = config.widthPercent.coerceIn(FloatingLyricsConfig.WIDTH_RANGE),
            topOffsetDp = config.topOffsetDp.coerceIn(FloatingLyricsConfig.TOP_OFFSET_RANGE),
            edgeVisualizerIntensity = config.edgeVisualizerIntensity.coerceIn(FloatingLyricsConfig.EDGE_INTENSITY_RANGE),
        )
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, normalized.enabled)
            .putString(KEY_STYLE, normalized.style.name)
            .putFloat(KEY_OPACITY, normalized.opacity)
            .putFloat(KEY_SCALE, normalized.scale)
            .putFloat(KEY_ORIG_TEXT_SCALE, normalized.origTextScale)
            .putFloat(KEY_TRANS_TEXT_SCALE, normalized.transTextScale)
            .putFloat(KEY_WIDTH_PERCENT, normalized.widthPercent)
            .putFloat(KEY_TOP_OFFSET_DP, normalized.topOffsetDp)
            .putBoolean(KEY_SHOW_TRANSLATION, normalized.showTranslation)
            .putBoolean(KEY_SHOW_ALBUM_ART, normalized.showAlbumArt)
            .putBoolean(KEY_TOUCH_THROUGH, normalized.touchThrough)
            .putBoolean(KEY_SHOW_IN_APP, normalized.showInApp)
            .putBoolean(KEY_HIDE_WHEN_PAUSED, normalized.hideWhenPaused)
            .putBoolean(KEY_SHOW_MEDIA_BUTTON, normalized.showMediaButton)
            .putBoolean(KEY_SHOW_NOTIFICATION_CONTROL, normalized.showNotificationControl)
            .putBoolean(KEY_AUDIO_REACTIVE_BORDER, normalized.audioReactiveBorder)
            .putBoolean(KEY_EDGE_VISUALIZER, normalized.edgeVisualizer)
            .putFloat(KEY_EDGE_VISUALIZER_INTENSITY, normalized.edgeVisualizerIntensity)
            .putBoolean(KEY_EFFECT_ONLY_MODE, normalized.effectOnlyMode)
            .apply()
        getMutableFlow(context).value = normalized
        FloatingLyricsTileService.update(context.applicationContext)
    }

    fun update(context: Context, transform: (FloatingLyricsConfig) -> FloatingLyricsConfig) {
        val next = transform(get(context))
        save(context, next)
    }

    fun reload(context: Context) {
        getMutableFlow(context).value = readFromPrefs(context.applicationContext)
        FloatingLyricsTileService.update(context.applicationContext)
    }

    fun resetAppearance(context: Context) {
        update(context) { cur ->
            FloatingLyricsConfig(
                enabled = cur.enabled,
                showMediaButton = cur.showMediaButton,
                showNotificationControl = cur.showNotificationControl,
            )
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
