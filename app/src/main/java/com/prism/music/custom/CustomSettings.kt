package com.prism.music.custom

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 커스텀 설정값 관리 및 SharedPreferences 영속화
 */
object CustomSettings {
    private const val PREFS_NAME = "star_custom_prefs"
    private const val KEY_STRIP_TRANSLATION = "strip_lyrics_translation"

    private var _stripTranslationFlow: MutableStateFlow<Boolean>? = null

    private fun getFlow(context: Context): MutableStateFlow<Boolean> {
        return _stripTranslationFlow ?: synchronized(this) {
            _stripTranslationFlow ?: MutableStateFlow(isStripTranslationEnabled(context)).also {
                _stripTranslationFlow = it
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
        getFlow(context).value = enabled
    }

    @Composable
    fun rememberStripTranslationEnabled(): Boolean {
        val context = LocalContext.current
        val flow = remember(context) { getFlow(context) }
        val state by flow.collectAsState()
        return state
    }
}
