package com.prism.music.custom

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.prism.music.data.lyrics.LyricsTranslator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

object CustomTranslationManager {

    private val commentCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile
    private var lastErrorToastAt = 0L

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

    @Composable
    fun rememberConfigKey(): String {
        val context = LocalContext.current
        remember(context) { AiTranslationConfigStore.getConfig(context) }
        val engine by AiTranslationConfigStore.engineFlow.collectAsState()
        val config by AiTranslationConfigStore.configFlow.collectAsState()
        return "${engine.name}_${config.provider.name}_${config.model}_${config.endpoint}_${config.apiKey.hashCode()}_${config.prompt.hashCode()}"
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                try {
                    val res = LyricsTranslator(http).translate(listOf(text), targetLang)
                    res.translations.firstOrNull()?.takeIf { it.isNotBlank() } ?: text
                } catch (ex: CancellationException) {
                    throw ex
                } catch (_: Exception) {
                    text
                }
            }
        } else {
            try {
                val res = LyricsTranslator(http).translate(listOf(text), targetLang)
                res.translations.firstOrNull()?.takeIf { it.isNotBlank() } ?: text
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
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

    /**
     * Google 번역 시 일본어+영어 등 다국어 혼합곡에서 영어 라인이 원문 그대로 반환되거나 누락되는 경우,
     * 해당 영어 라인들만 별도로 재번역해 결합합니다.
     */
    suspend fun translateWithGoogleRepair(
        translator: LyricsTranslator,
        lines: List<String>,
        targetLang: String
    ): LyricsTranslator.Translation {
        val res = translator.translate(lines, targetLang)
        if (res.sameLanguage || targetLang.lowercase().startsWith("en")) return res

        val repairIndices = mutableListOf<Int>()
        val repairTexts = mutableListOf<String>()
        lines.forEachIndexed { idx, orig ->
            val trimmed = orig.trim()
            if (trimmed.isNotBlank()) {
                val curTrans = res.translations.getOrNull(idx)
                if (AiLyricsTranslator.needsTargetRepair(trimmed, curTrans, targetLang)) {
                    repairIndices.add(idx)
                    repairTexts.add(trimmed)
                }
            }
        }

        if (repairTexts.isEmpty() || repairTexts.size == lines.count { it.isNotBlank() }) {
            return res
        }

        return try {
            val repaired = translator.translate(repairTexts, targetLang)
            val merged = res.translations.toMutableList()
            while (merged.size < lines.size) merged.add(null)
            repairIndices.forEachIndexed { rIdx, origIdx ->
                val newText = repaired.translations.getOrNull(rIdx)?.takeIf { it.isNotBlank() }
                if (newText != null) {
                    merged[origIdx] = newText
                }
            }
            LyricsTranslator.Translation(res.from, res.to, merged)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            res
        }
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
            val now = SystemClock.elapsedRealtime()
            if (now - lastErrorToastAt >= 30_000L) {
                lastErrorToastAt = now
                withContext(Dispatchers.Main) {
                    val msg = e.message?.take(60) ?: "오류"
                    Toast.makeText(context, "AI 번역 실패: Google 번역으로 대체합니다 ($msg)", Toast.LENGTH_SHORT).show()
                }
            }
            fallback()
        }
    }
}
