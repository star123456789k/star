package com.prism.music.custom

import android.content.Context
import android.widget.Toast
import com.prism.music.data.lyrics.LyricsTranslator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

object CustomTranslationManager {

    fun isAiTranslationEnabled(context: Context): Boolean {
        val engine = AiTranslationConfigStore.getEngine(context)
        val config = AiTranslationConfigStore.getConfig(context)
        return engine == TranslationEngine.AI && config.apiKey.isNotBlank()
    }

    suspend fun translate(
        context: Context,
        http: OkHttpClient,
        songId: String,
        lines: List<String>,
        targetLang: String,
        fallback: suspend () -> LyricsTranslator.Translation
    ): LyricsTranslator.Translation {
        if (!isAiTranslationEnabled(context)) {
            return fallback()
        }

        val config = AiTranslationConfigStore.getConfig(context)
        return try {
            AiLyricsTranslator.translate(
                context = context,
                http = http,
                songId = songId,
                lines = lines,
                targetLang = targetLang,
                config = config
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PrismAiTranslate", "AI translation failed for $songId: $e, falling back to Google Translate")
            withContext(Dispatchers.Main) {
                val msg = e.message?.take(60) ?: "오류"
                Toast.makeText(context, "AI 번역 실패: Google 번역으로 대체합니다 ($msg)", Toast.LENGTH_SHORT).show()
            }
            fallback()
        }
    }
}
