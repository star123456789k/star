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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 곡명(제목) 자동 번역 + 영구 디스크 캐시 + 플레이리스트 고속 배치 번역 관리자.
 *
 * - 재생화면: 설정된 AI 엔진(또는 Google 번역)으로 자연스럽게 번역하며 결과를 공통 캐시에 승격합니다.
 * - 플레이리스트/곡 목록: 화면에 보이는 곡들을 120ms 단위로 묶어 Google 번역 1회 요청으로 일괄 처리해
 *   AI API 토큰 소모 없이 즉각적으로 번역 제목을 표시합니다. 이미 재생화면에서 AI 번역된 캐시가 있으면 우선 재사용합니다.
 * - 캐시는 `filesDir/ai_title_cache/titles.json`에 저장되어 백업·복원에도 자동 포함됩니다.
 */
object CustomTitleTranslator {

    private const val TAG = "CustomTitleTranslator"
    const val CACHE_DIR_NAME = "ai_title_cache"
    private const val CACHE_FILE = "titles.json"
    private const val MAX_PERSISTED_ENTRIES = 3000
    private const val SAME_LANG_SENTINEL = "\u0000"
    private const val LIST_BATCH_DELAY_MS = 120L
    private const val LIST_BATCH_MAX_SIZE = 25

    private val memoryCache = ConcurrentHashMap<String, String>()
    private val cacheVersion = MutableStateFlow(0)
    private val diskLock = Any()

    private val batchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueLock = Any()

    private data class PendingTitle(
        val baseKey: String,
        val rawTitle: String,
        val targetLang: String,
    )

    private val pendingQueue = LinkedHashMap<String, PendingTitle>()
    private val inFlightKeys = HashSet<String>()
    private var flushJob: Job? = null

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
        cacheVersion.value += 1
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

    private fun baseKey(song: Song, targetLang: String): String =
        "${song.id}|$targetLang|${song.title.trim()}"

    private fun legacyGoogleKey(song: Song, targetLang: String): String =
        "${song.id}|$targetLang|google|${song.title.trim()}"

    private fun buildPlayerKey(context: Context, song: Song, targetLang: String): String {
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

    private fun decodeCached(raw: String?): String? =
        raw?.takeIf { it.isNotBlank() && it != SAME_LANG_SENTINEL }

    /** 재생화면/목록 공통: AI 캐시 → 공통 캐시 → 기존 Google 캐시 순으로 가장 좋은 캐시 반환 */
    fun getBestCached(context: Context, song: Song, targetLang: String): String? {
        ensureLoaded(context)
        val playerKey = buildPlayerKey(context, song, targetLang)
        memoryCache[playerKey]?.let { return decodeCached(it) }
        memoryCache[baseKey(song, targetLang)]?.let { return decodeCached(it) }
        memoryCache[legacyGoogleKey(song, targetLang)]?.let { return decodeCached(it) }
        return null
    }

    private fun hasAnyCacheEntry(context: Context, song: Song, targetLang: String): Boolean {
        ensureLoaded(context)
        return memoryCache.containsKey(buildPlayerKey(context, song, targetLang)) ||
            memoryCache.containsKey(baseKey(song, targetLang)) ||
            memoryCache.containsKey(legacyGoogleKey(song, targetLang))
    }

    private fun hasPlayerCacheEntry(context: Context, song: Song, targetLang: String): Boolean {
        ensureLoaded(context)
        val playerKey = buildPlayerKey(context, song, targetLang)
        if (memoryCache.containsKey(playerKey)) return true
        if (!CustomTranslationManager.isAiTranslationEnabled(context)) {
            return memoryCache.containsKey(baseKey(song, targetLang))
        }
        return false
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
        val playerKey = buildPlayerKey(context, song, targetLang)
        val commonKey = baseKey(song, targetLang)
        memoryCache[playerKey]?.let { cached ->
            return@withContext decodeCached(cached)
        }
        val aiEnabled = CustomTranslationManager.isAiTranslationEnabled(context)
        if (!aiEnabled) {
            memoryCache[commonKey]?.let { cached ->
                return@withContext decodeCached(cached)
            }
        }

        var translated: String? = null
        var anySucceeded = false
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
                }.onSuccess {
                    anySucceeded = true
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "AI title translation failed for ${song.id}: $e")
                }.getOrNull()
            }
        }

        // AI 미사용 또는 실패 시 기존 공통 캐시 또는 Google 번역으로 폴백
        if (translated.isNullOrBlank()) {
            val existingCommon = memoryCache[commonKey]
            if (existingCommon != null) {
                anySucceeded = true
                translated = decodeCached(existingCommon)
            } else {
                translated = runCatching {
                    val res = translator.translate(listOf(rawTitle), targetLang)
                    if (!res.sameLanguage) {
                        res.translations.firstOrNull()?.trim()
                    } else {
                        null
                    }
                }.onSuccess {
                    anySucceeded = true
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "Google title translation failed for ${song.id}: $e")
                }.getOrNull()
            }
        }

        val cleaned = translated?.trim()?.takeIf {
            it.isNotBlank() && !it.equals(rawTitle, ignoreCase = true)
        }
        if (anySucceeded) {
            val stored = cleaned ?: SAME_LANG_SENTINEL
            memoryCache[playerKey] = stored
            // AI 번역 결과가 나오면 공통 캐시에도 반영해 플레이리스트에서도 고품질 번역 재사용
            memoryCache[commonKey] = stored
            persistToDisk(context)
            cacheVersion.value += 1
        }
        cleaned
    }

    /** 플레이리스트/곡 목록용 고속 배치 번역 큐 등록 */
    private fun enqueueListTranslation(
        context: Context,
        translator: LyricsTranslator,
        song: Song,
        rawTitle: String,
        targetLang: String,
    ) {
        val key = baseKey(song, targetLang)
        val appContext = context.applicationContext
        synchronized(queueLock) {
            if (memoryCache.containsKey(key) || key in inFlightKeys || pendingQueue.containsKey(key)) return
            pendingQueue[key] = PendingTitle(key, rawTitle, targetLang)
            if (flushJob == null || flushJob?.isActive != true) {
                flushJob = batchScope.launch {
                    drainBatchLoop(appContext, translator)
                }
            }
        }
    }

    private suspend fun drainBatchLoop(appContext: Context, translator: LyricsTranslator) {
        while (true) {
            delay(LIST_BATCH_DELAY_MS)
            val batch: List<PendingTitle>
            val lang: String
            synchronized(queueLock) {
                if (pendingQueue.isEmpty()) {
                    flushJob = null
                    return
                }
                lang = pendingQueue.values.first().targetLang
                val picked = ArrayList<PendingTitle>(LIST_BATCH_MAX_SIZE)
                val it = pendingQueue.entries.iterator()
                while (it.hasNext() && picked.size < LIST_BATCH_MAX_SIZE) {
                    val entry = it.next()
                    if (entry.value.targetLang == lang) {
                        picked.add(entry.value)
                        inFlightKeys.add(entry.key)
                        it.remove()
                    }
                }
                batch = picked
            }
            if (batch.isEmpty()) continue

            val uniqueTitles = batch.map { it.rawTitle }.distinct()
            val result = runCatching {
                translator.translate(uniqueTitles, lang)
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "List batch title translation failed (${batch.size} items): $e")
            }.getOrNull()

            if (result != null) {
                val titleToTranslated = HashMap<String, String?>(uniqueTitles.size)
                uniqueTitles.forEachIndexed { i, orig ->
                    val tr = if (result.sameLanguage) null else result.translations.getOrNull(i)?.trim()
                    val cleaned = tr?.takeIf { it.isNotBlank() && !it.equals(orig, ignoreCase = true) }
                    titleToTranslated[orig] = cleaned
                }
                for (item in batch) {
                    val cleaned = titleToTranslated[item.rawTitle]
                    memoryCache[item.baseKey] = cleaned ?: SAME_LANG_SENTINEL
                }
                persistToDisk(appContext)
                synchronized(queueLock) {
                    batch.forEach { inFlightKeys.remove(it.baseKey) }
                }
                cacheVersion.value += 1
            } else {
                // 네트워크 오류 / 일시 차단 시에는 센티넬을 저장하지 않고 대기 후 다음 요청을 위해 해제
                synchronized(queueLock) {
                    batch.forEach { inFlightKeys.remove(it.baseKey) }
                }
                delay(1500L)
            }
        }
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

    /** 재생화면용 곡명 번역 (AI 설정 시 AI 우선, 즉시 캐시 선표시 후 업그레이드) */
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
            mutableStateOf(getBestCached(context, song, targetLang))
        }

        LaunchedEffect(song.id, song.title, targetLang, configKey) {
            if (hasPlayerCacheEntry(context, song, targetLang)) {
                translated = getBestCached(context, song, targetLang)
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

    /** 플레이리스트·곡 목록용 고속 배치 곡명 번역 (0ms 캐시 히트 + 120ms 배치 Google 번역) */
    @Composable
    fun rememberListTranslatedTitle(song: Song): String? {
        val enabled = CustomSettings.rememberTitleTranslationEnabled()
        if (!enabled || song.title.isBlank()) return null

        val context = LocalContext.current
        val c = LocalContainer.current
        val settings = LocalAppSettings.current
        val targetLang = settings.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
        val rawTitle = song.title.trim()
        if (alreadyInTargetLanguage(rawTitle, targetLang)) return null

        var translated by remember(song.id, rawTitle, targetLang) {
            mutableStateOf(getBestCached(context, song, targetLang))
        }

        LaunchedEffect(song.id, rawTitle, targetLang) {
            ensureLoaded(context)
            val cached = getBestCached(context, song, targetLang)
            if (cached != translated) translated = cached
            if (!hasAnyCacheEntry(context, song, targetLang)) {
                enqueueListTranslation(context, c.translator, song, rawTitle, targetLang)
            }
            cacheVersion.collect {
                val updated = getBestCached(context, song, targetLang)
                if (updated != translated) translated = updated
            }
        }

        return translated
    }
}
