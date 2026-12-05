package com.prism.music.custom

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.prism.music.data.lyrics.LyricsTranslator
import com.prism.music.ui.player.LyricsState
import com.prism.music.ui.player.defaultTranslateTarget
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * 플레이어 재생바 위 가사 스트립을 위한 번역 데이터 로딩 및 상태 관리
 */
object CustomLyricsTranslation {

    @Composable
    fun rememberStripTranslation(
        state: LyricsState,
        enabled: Boolean,
    ): LyricsTranslator.Translation? {
        if (!enabled) return null

        val c = LocalContainer.current
        val context = LocalContext.current
        val settings by c.settings.flow.collectAsState()
        val lines = state.lines
        val translateTo = settings.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
        val configKey = CustomTranslationManager.rememberConfigKey()
        val retranslateVer = CustomTranslationManager.rememberLyricsRetranslateVersion()
        var lastConfigKey by remember { mutableStateOf(configKey) }
        var translation by remember(state.song.id, lines, translateTo, enabled, configKey, retranslateVer) {
            mutableStateOf<LyricsTranslator.Translation?>(null)
        }

        LaunchedEffect(state.song.id, lines, translateTo, enabled, configKey, retranslateVer) {
            if (!enabled || lines.isEmpty() || state.song.isEpisode) return@LaunchedEffect

            val texts = lines.map { l ->
                if (l.isGap || (l.text.startsWith("[") && l.text.endsWith("]"))) "" else l.text
            }
            if (texts.all { it.isBlank() }) return@LaunchedEffect

            // 설정창에서 API 키나 모델명을 타이핑하는 도중 불필요한 호출을 막기 위한 짧은 디바운스
            val configChanged = lastConfigKey != configKey
            lastConfigKey = configKey
            if (configChanged) {
                delay(500)
            }

            // 최대 3회 시도 (캐시가 있으면 즉시 반환됨)
            for (attempt in 0 until 3) {
                val result = try {
                    if (CustomTranslationManager.isAiTranslationEnabled(context)) {
                        CustomTranslationManager.translate(
                            context = context,
                            http = c.http,
                            songId = state.song.id,
                            lines = texts,
                            targetLang = translateTo,
                            fallback = { CustomTranslationManager.translateWithGoogleRepair(c.translator, texts, translateTo) }
                        )
                    } else {
                        CustomTranslationManager.translateWithGoogleRepair(c.translator, texts, translateTo)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    delay(3000L * (attempt + 1))
                    continue
                }
                translation = result
                break
            }
        }

        return translation
    }
}
