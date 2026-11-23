package com.prism.music.custom

import android.content.Context
import android.widget.Toast
import com.prism.music.data.lyrics.LyricsTranslator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

object CustomTranslationManager {

    private val commentCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun getCachedCommentTranslation(commentId: String): String? = commentCache[commentId]

    fun isKorean(text: String): Boolean {
        var hangulCount = 0
        var totalLetters = 0
        for (ch in text) {
            if (ch in '\uAC00'..'\uD7A3') hangulCount++
            if (ch.isLetter()) totalLetters++
        }
        return hangulCount > 0 && (totalLetters == 0 || (hangulCount.toFloat() / totalLetters) >= 0.35f)
    }

    suspend fun translateComment(
        context: Context,
        http: OkHttpClient,
        commentId: String,
        text: String,
        targetLang: String = "ko"
    ): String = withContext(Dispatchers.IO) {
        commentCache[commentId]?.let { return@withContext it }

        val translated = if (isAiTranslationEnabled(context)) {
            try {
                val config = AiTranslationConfigStore.getConfig(context)
                val lines = listOf(text)
                val res = AiLyricsTranslator.translate(context, http, "comment_$commentId", lines, targetLang, config)
                res.translations.firstOrNull()?.takeIf { it.isNotBlank() } ?: text
            } catch (e: Exception) {
                try {
                    val res = LyricsTranslator(http).translate(listOf(text), targetLang)
                    res.translations.firstOrNull()?.takeIf { it.isNotBlank() } ?: text
                } catch (ex: Exception) {
                    text
                }
            }
        } else {
            try {
                val res = LyricsTranslator(http).translate(listOf(text), targetLang)
                res.translations.firstOrNull()?.takeIf { it.isNotBlank() } ?: text
            } catch (ex: Exception) {
                text
            }
        }

        commentCache[commentId] = translated
        translated
    }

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
