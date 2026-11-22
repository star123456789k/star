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
        var translation by remember(lines, translateTo, enabled) {
            mutableStateOf<LyricsTranslator.Translation?>(null)
        }

        LaunchedEffect(lines, translateTo, enabled) {
            if (!enabled || lines.isEmpty() || state.song.isEpisode) return@LaunchedEffect

            val texts = lines.map { l ->
                if (l.isGap || (l.text.startsWith("[") && l.text.endsWith("]"))) "" else l.text
            }
            if (texts.all { it.isBlank() }) return@LaunchedEffect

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
                            fallback = { c.translator.translate(texts, translateTo) }
                        )
                    } else {
                        c.translator.translate(texts, translateTo)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    delay(2000L * (attempt + 1))
                    continue
                }
                translation = result
                break
            }
        }

        return translation
    }
}
