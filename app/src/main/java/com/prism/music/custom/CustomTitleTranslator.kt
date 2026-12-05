package com.prism.music.custom

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.prism.music.data.lyrics.LyricsTranslator
import com.prism.music.data.model.Song
import com.prism.music.ui.player.defaultTranslateTarget
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 곡명(제목) 자동 번역 + 영구 디스크 캐시 관리자.
 *
 * - 가사 번역과 동일한 번역 대상 언어(설정 → 번역 언어) 및 AI / Google 엔진 설정을 그대로 재사용합니다.
 * - 이미 대상 언어(예: 한국어)로 된 곡명은 불필요한 중복 번역을 건너뜁니다.
 * - 번역 결과는 `filesDir/ai_title_cache/titles.json`에 저장되어 백업·복원에도 자동 포함됩니다.
 */
object CustomTitleTranslator {

    private const val TAG = "CustomTitleTranslator"
    const val CACHE_DIR_NAME = "ai_title_cache"
    private const val CACHE_FILE = "titles.json"
    private const val MAX_PERSISTED_ENTRIES = 1000
    private const val SAME_LANG_SENTINEL = "\u0000"

    private val memoryCache = ConcurrentHashMap<String, String>()
    private val diskLock = Any()

    @Volatile
    private var diskLoaded = false

    private fun cacheDir(context: Context): File =
        File(context.applicationContext.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    private fun ensureLoaded(context: Context) {
        if (diskLoaded) return
        synchronized(diskLock) {
            if (diskLoaded) return
            loadFromDiskLocked(context.applicationContext)
            diskLoaded = true
        }
    }

    fun reloadFromDisk(context: Context) {
        synchronized(diskLock) {
            memoryCache.clear()
            loadFromDiskLocked(context.applicationContext)
            diskLoaded = true
        }
    }

    private fun loadFromDiskLocked(context: Context) {
        runCatching {
            val file = File(cacheDir(context), CACHE_FILE)
            if (!file.exists()) return
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (k.isNotBlank()) memoryCache[k] = v
            }
        }
    }

    private fun persistToDisk(context: Context) {
        synchronized(diskLock) {
            runCatching {
                val entries = memoryCache.entries.toList().takeLast(MAX_PERSISTED_ENTRIES)
                val obj = JSONObject()
                entries.forEach { (k, v) -> obj.put(k, v) }
                File(cacheDir(context.applicationContext), CACHE_FILE).writeText(obj.toString(), Charsets.UTF_8)
            }
        }
    }

    private fun buildKey(context: Context, song: Song, targetLang: String): String {
        val aiOn = CustomTranslationManager.isAiTranslationEnabled(context)
        val engine = if (aiOn) {
            val cfg = AiTranslationConfigStore.getConfig(context)
            "ai:${cfg.provider.name}:${cfg.model}"
        } else {
            "google"
        }
        return "${song.id}|$targetLang|$engine|${song.title.trim()}"
    }

    /** 이미 대상 언어인지 간단 휴리스틱으로 판별 (예: 한국어 대상일 때 한글 위주 제목은 스킵) */
    private fun alreadyInTargetLanguage(title: String, targetLang: String): Boolean {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return true
        val lang = targetLang.lowercase()
        var hangul = 0
        var cjkOrKana = 0
        var latin = 0
        var otherLetters = 0
        for (ch in trimmed) {
            when {
                ch in '\uAC00'..'\uD7A3' || ch in '\u1100'..'\u11FF' || ch in '\u3130'..'\u318F' -> hangul++
                ch in '\u3040'..'\u30FF' || ch in '\u4E00'..'\u9FFF' -> cjkOrKana++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
                ch.isLetter() -> otherLetters++
            }
        }
        val letters = hangul + cjkOrKana + latin + otherLetters
        if (letters == 0) return true
        return when {
            lang.startsWith("ko") -> hangul > 0 && cjkOrKana == 0 && hangul * 2 >= letters
            lang.startsWith("ja") -> cjkOrKana > 0 && hangul == 0 && latin == 0 && otherLetters == 0
            lang.startsWith("en") -> latin == letters
            else -> false
        }
    }

    fun getCached(context: Context, song: Song, targetLang: String): String? {
        ensureLoaded(context)
        val raw = memoryCache[buildKey(context, song, targetLang)] ?: return null
        return raw.takeIf { it.isNotBlank() && it != SAME_LANG_SENTINEL }
    }

    private fun hasCacheEntry(context: Context, song: Song, targetLang: String): Boolean {
        ensureLoaded(context)
        return memoryCache.containsKey(buildKey(context, song, targetLang))
    }

    suspend fun translateTitle(
        context: Context,
        http: OkHttpClient,
        translator: LyricsTranslator,
        song: Song,
        targetLang: String,
    ): String? = withContext(Dispatchers.IO) {
        val rawTitle = song.title.trim()
        if (rawTitle.isBlank()) return@withContext null
        if (alreadyInTargetLanguage(rawTitle, targetLang)) return@withContext null

        ensureLoaded(context)
        val key = buildKey(context, song, targetLang)
        memoryCache[key]?.let { cached ->
            return@withContext cached.takeIf { it.isNotBlank() && it != SAME_LANG_SENTINEL }
        }

        var translated: String? = null
        val aiEnabled = CustomTranslationManager.isAiTranslationEnabled(context)
        if (aiEnabled) {
            val aiCfg = AiTranslationConfigStore.getConfig(context)
            if (aiCfg.apiKey.isNotBlank()) {
                translated = runCatching {
                    val langName = targetLanguageName(targetLang)
                    val systemPrompt = """You translate song titles naturally into $langName.
Rules:
- Output ONLY the translated song title on a single line. No quotes, no explanations, no numbering, no parentheses unless part of the title.
- Keep natural music-title nuance and poetic meaning.
- If the title is already in $langName or is a pure proper noun with no meaningful translation, return the original title as-is."""
                    val userInput = buildString {
                        append("Title: ").append(rawTitle)
                        if (song.artistText.isNotBlank()) {
                            append("\nArtist: ").append(song.artistText)
                        }
                    }
                    val tokenLimit = if (aiCfg.provider == AiProvider.GEMINI) 1024 else 128
                    AiLyricsTranslator.generateText(
                        http = http,
                        config = aiCfg,
                        systemPrompt = systemPrompt,
                        userContent = userInput,
                        temperature = 0.2,
                        maxTokens = tokenLimit,
                        jsonOutput = false
                    ).lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                        ?.trim('"', '\'', '「', '」', '『', '』')
                        ?.trim()
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "AI title translation failed for ${song.id}: $e")
                }.getOrNull()
            }
        }

        // AI 미사용 또는 실패 시 Google 번역으로 폴백
        if (translated.isNullOrBlank()) {
            translated = runCatching {
                val res = translator.translate(listOf(rawTitle), targetLang)
                if (!res.sameLanguage) {
                    res.translations.firstOrNull()?.trim()
                } else {
                    null
                }
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "Google title translation failed for ${song.id}: $e")
            }.getOrNull()
        }

        val cleaned = translated?.trim()?.takeIf {
            it.isNotBlank() && !it.equals(rawTitle, ignoreCase = true)
        }
        memoryCache[key] = cleaned ?: SAME_LANG_SENTINEL
        persistToDisk(context)
        cleaned
    }

    private fun targetLanguageName(code: String): String = when (code.lowercase().substringBefore('-')) {
        "ko" -> "Korean"
        "en" -> "English"
        "ja" -> "Japanese"
        "zh" -> "Chinese"
        "es" -> "Spanish"
        "fr" -> "French"
        "de" -> "German"
        else -> code
    }

    @Composable
    fun rememberTranslatedTitle(song: Song): String? {
        val enabled = CustomSettings.rememberTitleTranslationEnabled()
        if (!enabled || song.title.isBlank()) return null

        val context = LocalContext.current
        val c = LocalContainer.current
        val settings = LocalAppSettings.current
        val targetLang = settings.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
        val configKey = CustomTranslationManager.rememberConfigKey()

        var translated by remember(song.id, song.title, targetLang, configKey) {
            mutableStateOf(getCached(context, song, targetLang))
        }

        LaunchedEffect(song.id, song.title, targetLang, configKey) {
            if (hasCacheEntry(context, song, targetLang)) {
                translated = getCached(context, song, targetLang)
                return@LaunchedEffect
            }
            translated = translateTitle(
                context = context,
                http = c.http,
                translator = c.translator,
                song = song,
                targetLang = targetLang,
            )
        }

        return translated
    }
}
