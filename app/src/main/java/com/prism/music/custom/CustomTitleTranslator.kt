package com.prism.music.custom

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import java.util.Locale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.music.data.SongVersions
import com.prism.music.data.lyrics.LyricsTranslator
import com.prism.music.data.model.Song
import com.prism.music.ui.player.defaultTranslateTarget
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 곡명(제목) 자동 번역 + 영구 디스크 캐시 + 수동 번역 입력 + 개별/플레이리스트 다시 번역 관리자.
 *
 * - 한 번 번역된 제목은 `filesDir/ai_title_cache/titles.json`에 영구 저장되어 다음 실행 시 재요청 없이 즉시 표시됩니다.
 * - 사용자가 직접 입력한 번역 제목은 `filesDir/ai_title_cache/manual_titles.json`에 별도 저장되며
 *   항상 최우선으로 표시되고 자동/일괄 번역으로 덮어쓰이지 않습니다.
 * - `ai_title_cache` 폴더 전체가 백업·복원(`CustomBackupHelper`)에 자동 포함됩니다.
 */
object CustomTitleTranslator {

    private const val TAG = "CustomTitleTranslator"
    const val CACHE_DIR_NAME = "ai_title_cache"
    private const val CACHE_FILE = "titles.json"
    private const val MANUAL_FILE = "manual_titles.json"
    private const val MAX_PERSISTED_ENTRIES = 10_000
    private const val SAME_LANG_SENTINEL = "\u0000"
    internal const val LIST_BATCH_DELAY_MS = 280L
    internal const val LIST_BATCH_MAX_SIZE = 20

    private val memoryCache = ConcurrentHashMap<String, String>()
    private val manualCache = ConcurrentHashMap<String, String>()
    private val cacheVersion = MutableStateFlow(0)
    private val diskLock = Any()

    private val batchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    private data class PendingTitle(
        val songId: String,
        val baseKey: String,
        val rawTitle: String,
        val targetLang: String,
    )

    internal fun shouldPreserveManualOverride(hasManual: Boolean, clearManual: Boolean): Boolean =
        hasManual && !clearManual

    private val pendingQueue = LinkedHashMap<String, PendingTitle>()
    private val inFlightKeys = HashSet<String>()
    private var flushJob: Job? = null

    @Volatile
    private var diskLoaded = false

    private fun showToast(context: Context, message: String) {
        val appCtx = context.applicationContext
        mainHandler.post { Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show() }
    }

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
            manualCache.clear()
            loadFromDiskLocked(context.applicationContext)
            diskLoaded = true
        }
        cacheVersion.value += 1
    }

    private fun loadFromDiskLocked(context: Context) {
        runCatching {
            val file = File(cacheDir(context), CACHE_FILE)
            if (file.exists()) {
                val obj = JSONObject(file.readText(Charsets.UTF_8))
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank()) memoryCache[k] = v
                }
            }
        }
        runCatching {
            val manualFile = File(cacheDir(context), MANUAL_FILE)
            if (manualFile.exists()) {
                val obj = JSONObject(manualFile.readText(Charsets.UTF_8))
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "").trim()
                    if (k.isNotBlank() && v.isNotBlank()) manualCache[k] = v
                }
            }
        }
    }

    private fun persistAutoToDisk(context: Context) {
        synchronized(diskLock) {
            runCatching {
                val entries = memoryCache.entries.toList().takeLast(MAX_PERSISTED_ENTRIES)
                val obj = JSONObject()
                entries.forEach { (k, v) -> obj.put(k, v) }
                File(cacheDir(context.applicationContext), CACHE_FILE).writeText(obj.toString(), Charsets.UTF_8)
            }
        }
    }

    private fun persistManualToDisk(context: Context) {
        synchronized(diskLock) {
            runCatching {
                val obj = JSONObject()
                manualCache.entries.forEach { (k, v) -> obj.put(k, v) }
                File(cacheDir(context.applicationContext), MANUAL_FILE).writeText(obj.toString(), Charsets.UTF_8)
            }
        }
    }

    /** 백업 직전 메모리에 있는 자동·수동 곡명 번역 캐시를 디스크에 동기화합니다. */
    fun flushToDisk(context: Context) {
        if (!diskLoaded && memoryCache.isEmpty() && manualCache.isEmpty()) return
        ensureLoaded(context)
        if (memoryCache.isNotEmpty()) persistAutoToDisk(context)
        if (manualCache.isNotEmpty()) persistManualToDisk(context)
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

    private val nonLatinLetterRegex = Regex("[\\u3040-\\u30FF\\u4E00-\\u9FFF\\uAC00-\\uD7A3\\u0400-\\u04FF\\u0600-\\u06FF\\u0E00-\\u0E7F\\u0370-\\u03FF]")
    private val latinLetterRegex = Regex("[A-Za-z]")
    private val hangulRegex = Regex("[\\uAC00-\\uD7A3\\u1100-\\u11FF\\u3130-\\u318F]")
    private val kanaRegex = Regex("[\\u3040-\\u30FF]")
    private val cjkRegex = Regex("[\\u4E00-\\u9FFF]")
    // 공백이 양쪽에 포함된 하이픈(" - ")만 이중 언어 제목 구분자로 인식 ("Anti-Hero" 같은 공백 없는 "-"는 제외)
    private val bilingualSpacedDashRegex = Regex("""\s+[-–—]\s+""")

    /**
     * Returns true when the title is exclusively Latin/ASCII letters (e.g. "GO!", "Heavy Serenade", "NEON")
     * with no CJK, Kana, Hangul, Cyrillic, or other non-Latin scripts.
     */
    internal fun isPureLatinTitle(title: String): Boolean {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return false
        return latinLetterRegex.containsMatchIn(trimmed) && !nonLatinLetterRegex.containsMatchIn(trimmed)
    }

    private fun isBilingualPair(left: String, right: String): Boolean {
        val leftHasNonLatin = nonLatinLetterRegex.containsMatchIn(left)
        val rightHasNonLatin = nonLatinLetterRegex.containsMatchIn(right)
        val leftIsPureLatin = latinLetterRegex.containsMatchIn(left) && !leftHasNonLatin
        val rightIsPureLatin = latinLetterRegex.containsMatchIn(right) && !rightHasNonLatin
        if ((leftHasNonLatin && rightIsPureLatin) || (leftIsPureLatin && rightHasNonLatin)) {
            return true
        }
        if (leftHasNonLatin && rightHasNonLatin) {
            val leftHasHangul = hangulRegex.containsMatchIn(left)
            val rightHasHangul = hangulRegex.containsMatchIn(right)
            val leftHasKana = kanaRegex.containsMatchIn(left)
            val rightHasKana = kanaRegex.containsMatchIn(right)
            val leftHasCjk = cjkRegex.containsMatchIn(left)
            val rightHasCjk = cjkRegex.containsMatchIn(right)
            if (leftHasHangul != rightHasHangul || leftHasKana != rightHasKana || leftHasCjk != rightHasCjk) {
                return true
            }
        }
        return false
    }

    private fun normalizeTitleForCompare(text: String): String =
        text.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    private fun stripWrappingQuotes(text: String): String {
        var cur = text.trim()
        val pairs = listOf('"' to '"', '\'' to '\'', '「' to '」', '『' to '』')
        for ((open, close) in pairs) {
            if (cur.length >= 2 && cur.first() == open && cur.last() == close) {
                cur = cur.substring(1, cur.length - 1).trim()
            }
        }
        return cur
    }

    /**
     * 공백이 포함된 " - "로 두 언어가 병기된 제목(예: "サターン - Saturn", "ミラーチューン - MIRROR TUNE",
     * "Saturn - サターン")은 앞쪽 언어만 추출해 번역한다.
     * 공백 없는 "-"("Anti-Hero" 등)는 분할하지 않는다.
     */
    internal fun extractPrimaryTitleForTranslation(rawTitle: String): String {
        val trimmed = rawTitle.trim()
        if (trimmed.isEmpty()) return trimmed
        val match = bilingualSpacedDashRegex.find(trimmed) ?: return trimmed
        val left = trimmed.substring(0, match.range.first).trim()
        val right = trimmed.substring(match.range.last + 1).trim()
        if (left.isEmpty() || right.length < 2) return trimmed
        return if (isBilingualPair(left, right)) left else trimmed
    }

    /**
     * 캐시되거나 새로 번역된 제목을 후처리한다:
     * 1) 이중 언어 " - " 제목의 뒷부분이 번역 결과에 그대로 따라붙었으면 앞쪽 번역만 남긴다.
     * 2) 최종 번역 결과가 원제목(또는 추출된 주 제목)과 동일하면(대소문자/공백 무시) null을 반환해 숨긴다.
     */
    internal fun cleanTranslatedTitle(rawTitle: String, translated: String?): String? {
        val rawCandidate = translated?.let(::stripWrappingQuotes)?.takeIf { it.isNotBlank() } ?: return null
        val trimmedRaw = rawTitle.trim()
        val primaryRaw = extractPrimaryTitleForTranslation(trimmedRaw)
        var cleaned = rawCandidate

        val match = bilingualSpacedDashRegex.find(trimmedRaw)
        if (match != null) {
            val leftRaw = trimmedRaw.substring(0, match.range.first).trim()
            val rightRaw = trimmedRaw.substring(match.range.last + 1).trim()
            if (leftRaw.isNotEmpty() && rightRaw.length >= 2 && isBilingualPair(leftRaw, rightRaw)) {
                val transMatch = bilingualSpacedDashRegex.find(cleaned)
                if (transMatch != null) {
                    val transLeft = cleaned.substring(0, transMatch.range.first).trim()
                    val transRight = cleaned.substring(transMatch.range.last + 1).trim()
                    val rightIsLatinEcho = latinLetterRegex.containsMatchIn(rightRaw) &&
                        !nonLatinLetterRegex.containsMatchIn(rightRaw) &&
                        latinLetterRegex.containsMatchIn(transRight) &&
                        !nonLatinLetterRegex.containsMatchIn(transRight)
                    if (transLeft.isNotBlank() &&
                        (transRight.equals(rightRaw, ignoreCase = true) ||
                            transRight.equals(transLeft, ignoreCase = true) ||
                            rightIsLatinEcho)
                    ) {
                        cleaned = transLeft
                    }
                }
            }
        }

        val cleanedNorm = normalizeTitleForCompare(cleaned)
        if (cleanedNorm.isEmpty()) return null
        if (cleanedNorm == normalizeTitleForCompare(trimmedRaw)) return null
        if (cleanedNorm == normalizeTitleForCompare(primaryRaw)) return null
        return cleaned
    }

    private fun shouldSkipForLanguagePolicy(context: Context, rawTitle: String, targetLang: String): Boolean {
        if (alreadyInTargetLanguage(rawTitle, targetLang)) return true
        val primary = extractPrimaryTitleForTranslation(rawTitle)
        if (alreadyInTargetLanguage(primary, targetLang)) return true
        if (!CustomSettings.isTitleTranslateEnglishEnabled(context) && isPureLatinTitle(primary)) {
            return true
        }
        return false
    }

    /**
     * 이미 번역 대상 언어 문자가 포함된 제목인지 판별.
     * - 한국어(ko): 한글이 1글자라도 포함되면 스킵 (예: "팅팅(Ting Ting)")
     * - 일본어(ja): 가나가 포함되거나 순수 한자 제목이면 스킵
     * - 중국어(zh): 한자가 포함되고 한글/가나가 없으면 스킵
     * - 영어(en): 라틴 알파벳으로만 구성되면 스킵
     */
    internal fun alreadyInTargetLanguage(title: String, targetLang: String): Boolean {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return true
        val lang = targetLang.lowercase(Locale.ROOT)
        var hangul = 0
        var kana = 0
        var cjk = 0
        var latin = 0
        var otherLetters = 0
        for (ch in trimmed) {
            when {
                ch in '\uAC00'..'\uD7A3' || ch in '\u1100'..'\u11FF' || ch in '\u3130'..'\u318F' -> hangul++
                ch in '\u3040'..'\u30FF' -> kana++
                ch in '\u4E00'..'\u9FFF' -> cjk++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
                ch.isLetter() -> otherLetters++
            }
        }
        val letters = hangul + kana + cjk + latin + otherLetters
        if (letters == 0) return true
        return when {
            lang.startsWith("ko") -> hangul > 0
            lang.startsWith("ja") -> kana > 0 || (cjk > 0 && hangul == 0 && latin == 0 && otherLetters == 0)
            lang.startsWith("zh") -> cjk > 0 && hangul == 0 && kana == 0
            lang.startsWith("en") -> latin == letters
            else -> false
        }
    }

    private fun decodeCached(raw: String?): String? =
        raw?.takeIf { it.isNotBlank() && it != SAME_LANG_SENTINEL }

    fun getManualTranslation(context: Context, songId: String): String? {
        ensureLoaded(context)
        return manualCache[songId]?.takeIf { it.isNotBlank() }
    }

    fun setManualTranslation(context: Context, songId: String, value: String?) {
        ensureLoaded(context)
        val cleaned = value?.trim().orEmpty()
        if (cleaned.isBlank()) {
            manualCache.remove(songId)
        } else {
            manualCache[songId] = cleaned
        }
        persistManualToDisk(context)
        cacheVersion.value += 1
    }

    @Composable
    fun rememberCacheVersion(): Int = cacheVersion.collectAsState().value

    /** 재생화면/목록 공통: 수동 입력 → AI 캐시 → 공통 캐시 → 기존 Google 캐시 순으로 반환 */
    fun getBestCached(context: Context, song: Song, targetLang: String): String? {
        ensureLoaded(context)
        manualCache[song.id]?.takeIf { it.isNotBlank() }?.let { return it }
        if (shouldSkipForLanguagePolicy(context, song.title, targetLang)) return null
        val playerKey = buildPlayerKey(context, song, targetLang)
        memoryCache[playerKey]?.let { return cleanTranslatedTitle(song.title, decodeCached(it)) }
        memoryCache[baseKey(song, targetLang)]?.let { return cleanTranslatedTitle(song.title, decodeCached(it)) }
        memoryCache[legacyGoogleKey(song, targetLang)]?.let { return cleanTranslatedTitle(song.title, decodeCached(it)) }
        return null
    }

    private fun hasAnyCacheEntry(context: Context, song: Song, targetLang: String): Boolean {
        ensureLoaded(context)
        return manualCache.containsKey(song.id) ||
            memoryCache.containsKey(buildPlayerKey(context, song, targetLang)) ||
            memoryCache.containsKey(baseKey(song, targetLang)) ||
            memoryCache.containsKey(legacyGoogleKey(song, targetLang))
    }

    fun isPlayerTranslated(context: Context, song: Song, targetLang: String): Boolean {
        val rawTitle = song.title.trim()
        if (rawTitle.isBlank()) return true
        ensureLoaded(context)
        if (manualCache.containsKey(song.id)) return true
        if (shouldSkipForLanguagePolicy(context, rawTitle, targetLang)) return true
        return hasPlayerCacheEntry(context, song, targetLang)
    }

    private fun hasPlayerCacheEntry(context: Context, song: Song, targetLang: String): Boolean {
        ensureLoaded(context)
        if (manualCache.containsKey(song.id)) return true
        val playerKey = buildPlayerKey(context, song, targetLang)
        if (memoryCache.containsKey(playerKey)) return true
        if (!CustomTranslationManager.isAiTranslationEnabled(context)) {
            return memoryCache.containsKey(baseKey(song, targetLang))
        }
        return false
    }

    private fun clearAutoCacheForSong(songId: String) {
        val prefix = "$songId|"
        val toRemove = memoryCache.keys.filter { it.startsWith(prefix) }
        toRemove.forEach { memoryCache.remove(it) }
        synchronized(queueLock) {
            val qRemove = pendingQueue.keys.filter { it.startsWith(prefix) }
            qRemove.forEach { pendingQueue.remove(it) }
        }
    }

    /** LyricsTranslator 내부 캐시를 우회해 Google 번역 API에 직접 재요청 */
    private fun translateGoogleFresh(http: OkHttpClient, texts: List<String>, targetLang: String): List<String?> {
        if (texts.isEmpty()) return emptyList()
        val req = Request.Builder()
            .url("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t")
            .post(FormBody.Builder().add("q", texts.joinToString("\n")).build())
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val root = Json.parseToJsonElement(resp.body.string()).jsonArray
            val joined = (root.getOrNull(0) as? JsonArray).orEmpty().joinToString("") { seg ->
                ((seg as? JsonArray)?.getOrNull(0) as? JsonPrimitive)?.content.orEmpty()
            }
            val lines = joined.split('\n')
            if (lines.size == texts.size) return lines.map { it.trim().takeIf { s -> s.isNotEmpty() } }
        }
        // 줄 수가 어긋나면 개별 호출로 안전하게 폴백
        return texts.map { one ->
            runCatching {
                val req = Request.Builder()
                    .url("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t")
                    .post(FormBody.Builder().add("q", one).build())
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else {
                        val root = Json.parseToJsonElement(resp.body.string()).jsonArray
                        (root.getOrNull(0) as? JsonArray).orEmpty().joinToString("") { seg ->
                            ((seg as? JsonArray)?.getOrNull(0) as? JsonPrimitive)?.content.orEmpty()
                        }.trim().takeIf { it.isNotEmpty() }
                    }
                }
            }.getOrNull()
        }
    }

    private suspend fun translateSingleFresh(
        context: Context,
        http: OkHttpClient,
        translator: LyricsTranslator,
        song: Song,
        targetLang: String,
        useFreshGoogle: Boolean,
        temperature: Double = 0.2,
    ): Pair<String?, Boolean> {
        val rawTitle = song.title.trim()
        val queryTitle = extractPrimaryTitleForTranslation(rawTitle)
        var translated: String? = null
        var anySucceeded = false
        val aiEnabled = CustomTranslationManager.isAiTranslationEnabled(context)

        if (aiEnabled) {
            val aiCfg = AiTranslationConfigStore.getConfig(context)
            if (aiCfg.apiKey.isNotBlank()) {
                translated = runCatching {
                    val langName = targetLanguageName(targetLang)
                    val systemPrompt = """You translate song titles naturally into $langName.
Rules:
- Output ONLY the translated song title on a single line. No quotes, no explanations, no numbering, no duplicate English/Romanized subtitles.
- Keep natural music-title nuance and poetic meaning.
- If the title is already in $langName or is a pure proper noun with no meaningful translation, return the original title as-is."""
                    val userInput = buildString {
                        append("Title: ").append(queryTitle)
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
                        temperature = temperature,
                        maxTokens = tokenLimit,
                        jsonOutput = false,
                        thinkingBudget = 0,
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

        if (translated.isNullOrBlank()) {
            if (useFreshGoogle) {
                translated = runCatching {
                    translateGoogleFresh(http, listOf(queryTitle), targetLang).firstOrNull()?.trim()
                }.onSuccess {
                    anySucceeded = true
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "Fresh Google title translation failed for ${song.id}: $e")
                }.getOrNull()
            } else {
                val commonKey = baseKey(song, targetLang)
                val existingCommon = memoryCache[commonKey]
                if (existingCommon != null) {
                    anySucceeded = true
                    translated = decodeCached(existingCommon)
                } else {
                    translated = runCatching {
                        val res = translator.translate(listOf(queryTitle), targetLang)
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
        }

        val cleaned = cleanTranslatedTitle(rawTitle, translated)
        return cleaned to anySucceeded
    }

    suspend fun translateTitle(
        context: Context,
        http: OkHttpClient,
        translator: LyricsTranslator,
        song: Song,
        targetLang: String,
    ): String? = withContext(Dispatchers.IO) {
        ensureLoaded(context)
        manualCache[song.id]?.takeIf { it.isNotBlank() }?.let { return@withContext it }

        val rawTitle = song.title.trim()
        if (rawTitle.isBlank()) return@withContext null
        if (shouldSkipForLanguagePolicy(context, rawTitle, targetLang)) return@withContext null

        val playerKey = buildPlayerKey(context, song, targetLang)
        val commonKey = baseKey(song, targetLang)
        memoryCache[playerKey]?.let { cached ->
            return@withContext cleanTranslatedTitle(rawTitle, decodeCached(cached))
        }
        val aiEnabled = CustomTranslationManager.isAiTranslationEnabled(context)
        if (!aiEnabled) {
            memoryCache[commonKey]?.let { cached ->
                return@withContext cleanTranslatedTitle(rawTitle, decodeCached(cached))
            }
        }

        val (cleaned, anySucceeded) = translateSingleFresh(
            context = context,
            http = http,
            translator = translator,
            song = song,
            targetLang = targetLang,
            useFreshGoogle = false,
            temperature = 0.2,
        )
        if (anySucceeded) {
            val stored = cleaned ?: SAME_LANG_SENTINEL
            memoryCache[playerKey] = stored
            memoryCache[commonKey] = stored
            persistAutoToDisk(context)
            cacheVersion.value += 1
        }
        cleaned
    }

    /** 단일 곡 제목 강제 다시 번역 (기존 캐시 무효화 후 재요청) */
    suspend fun forceRetranslateSong(
        context: Context,
        http: OkHttpClient,
        translator: LyricsTranslator,
        song: Song,
        targetLang: String,
        clearManual: Boolean = true,
    ): String? = withContext(Dispatchers.IO) {
        val shown = SongVersions.shownOf(song)
        ensureLoaded(context)
        if (clearManual && manualCache.remove(shown.id) != null) {
            persistManualToDisk(context)
        }
        if (clearManual && song.id != shown.id && manualCache.remove(song.id) != null) {
            persistManualToDisk(context)
        }
        clearAutoCacheForSong(shown.id)
        if (song.id != shown.id) clearAutoCacheForSong(song.id)

        val rawTitle = shown.title.trim()
        if (rawTitle.isBlank()) return@withContext null

        val (cleaned, anySucceeded) = translateSingleFresh(
            context = context,
            http = http,
            translator = translator,
            song = shown,
            targetLang = targetLang,
            useFreshGoogle = true,
            temperature = 0.4,
        )
        if (anySucceeded) {
            val stored = cleaned ?: SAME_LANG_SENTINEL
            memoryCache[buildPlayerKey(context, shown, targetLang)] = stored
            memoryCache[baseKey(shown, targetLang)] = stored
            persistAutoToDisk(context)
        }
        cacheVersion.value += 1
        cleaned
    }

    /** 단일 곡 다시 번역을 백그라운드에서 실행하고 결과를 토스트로 안내 */
    fun launchSongRetranslate(
        context: Context,
        http: OkHttpClient,
        translator: LyricsTranslator,
        song: Song,
        targetLang: String,
    ) {
        val appCtx = context.applicationContext
        if (!CustomSettings.isTitleTranslationEnabled(appCtx)) {
            CustomSettings.setTitleTranslationEnabled(appCtx, true)
        }
        showToast(appCtx, "곡명을 다시 번역하는 중...")
        batchScope.launch {
            val res = runCatching {
                forceRetranslateSong(appCtx, http, translator, song, targetLang, clearManual = true)
            }.getOrNull()
            if (!res.isNullOrBlank()) {
                showToast(appCtx, "번역 완료: $res")
            } else {
                showToast(appCtx, "번역할 내용이 없거나 번역을 가져오지 못했습니다.")
            }
        }
    }

    /** AI 배치 곡명 번역 (최대 25곡을 JSON 1회 호출로 자연스럽게 번역) */
    private suspend fun translateChunkWithAi(
        context: Context,
        http: OkHttpClient,
        songs: List<Song>,
        targetLang: String,
    ): Map<Int, String?>? {
        if (!CustomTranslationManager.isAiTranslationEnabled(context)) return null
        val aiCfg = AiTranslationConfigStore.getConfig(context)
        if (aiCfg.apiKey.isBlank()) return null

        val langName = targetLanguageName(targetLang)
        val systemPrompt = """You translate song titles naturally into $langName.
Return ONLY a valid JSON object mapping each string index ("0", "1", ...) to its translated title in $langName.
Rules:
- Keep natural music-title nuance and poetic meaning.
- No explanations, no markdown, no extra keys.
- If a title is already in $langName or is a pure proper noun with no meaningful translation, return the original title as-is."""
        val inputObj = JSONObject()
        songs.forEachIndexed { idx, s ->
            val primaryTitle = extractPrimaryTitleForTranslation(s.title)
            val label = if (s.artistText.isNotBlank()) "$primaryTitle (${s.artistText.trim()})" else primaryTitle
            inputObj.put(idx.toString(), label)
        }
        return runCatching {
            val raw = AiLyricsTranslator.generateText(
                http = http,
                config = aiCfg,
                systemPrompt = systemPrompt,
                userContent = inputObj.toString(),
                temperature = 0.3,
                maxTokens = if (aiCfg.provider == AiProvider.GEMINI) 4096 else 2048,
                jsonOutput = true,
                thinkingBudget = 0,
                jsonObjectMode = true,
            )
            val json = AiJsonUtils.parseJsonObjectRobust(raw)
                ?: error("No JSON object in AI batch title response")
            val out = HashMap<Int, String?>(songs.size)
            songs.forEachIndexed { idx, s ->
                val rawTitle = s.title.trim()
                val tr = json.optString(idx.toString(), "")
                    .trim()
                    .trim('"', '\'', '「', '」', '『', '』')
                    .trim()
                out[idx] = cleanTranslatedTitle(rawTitle, tr)
            }
            out
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.w(TAG, "AI playlist batch title translation failed: $e")
        }.getOrNull()
    }

    /**
     * 플레이리스트 사전 처리용 미캐시 곡명 일괄 배치 번역 (최대 25곡당 1회 호출로 API 요청 수 대폭 절감).
     * 이미 번역·수동 입력·대상 언어인 곡은 자동으로 건너뛰며, 새로 처리된 곡 ID 집합을 반환합니다.
     */
    suspend fun translateTitlesBatchForPreprocess(
        context: Context,
        http: OkHttpClient,
        translator: LyricsTranslator,
        songs: List<Song>,
        targetLang: String,
    ): Set<String> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)

        val targets = songs
            .map { SongVersions.shownOf(it) }
            .distinctBy { it.id }
            .filter { !isPlayerTranslated(appCtx, it, targetLang) }

        if (targets.isEmpty()) return@withContext emptySet()

        val processedIds = HashSet<String>(targets.size)
        val chunks = targets.chunked(LIST_BATCH_MAX_SIZE)
        for (chunk in chunks) {
            val aiMap = translateChunkWithAi(appCtx, http, chunk, targetLang)
            if (aiMap != null) {
                chunk.forEachIndexed { idx, s ->
                    val cleaned = aiMap[idx]
                    val stored = cleaned ?: SAME_LANG_SENTINEL
                    memoryCache[buildPlayerKey(appCtx, s, targetLang)] = stored
                    memoryCache[baseKey(s, targetLang)] = stored
                    processedIds.add(s.id)
                }
                persistAutoToDisk(appCtx)
                cacheVersion.value += 1
            } else {
                val primaryByRaw = chunk.associate { s ->
                    val raw = s.title.trim()
                    raw to extractPrimaryTitleForTranslation(raw)
                }
                val uniqueQueries = primaryByRaw.values.distinct()
                val googleResult = runCatching {
                    translator.translate(uniqueQueries, targetLang)
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "Batch preprocess Google title translation failed: $e")
                }.getOrNull()

                if (googleResult != null) {
                    val map = HashMap<String, String?>(uniqueQueries.size)
                    uniqueQueries.forEachIndexed { i, q ->
                        val tr = if (googleResult.sameLanguage) null else googleResult.translations.getOrNull(i)?.trim()
                        map[q] = tr
                    }
                    chunk.forEach { s ->
                        val raw = s.title.trim()
                        val q = primaryByRaw[raw] ?: raw
                        val cleaned = cleanTranslatedTitle(raw, map[q])
                        val stored = cleaned ?: SAME_LANG_SENTINEL
                        memoryCache[buildPlayerKey(appCtx, s, targetLang)] = stored
                        memoryCache[baseKey(s, targetLang)] = stored
                        processedIds.add(s.id)
                    }
                    persistAutoToDisk(appCtx)
                    cacheVersion.value += 1
                }
            }
        }
        processedIds
    }

    /** 플레이리스트 전체 곡 제목 다시 번역 (수동 입력한 곡은 유지하고 나머지 곡을 배치 재번역) */
    fun launchPlaylistRetranslate(
        context: Context,
        http: OkHttpClient,
        translator: LyricsTranslator,
        songs: List<Song>,
        targetLang: String,
    ) {
        val appCtx = context.applicationContext
        if (!CustomSettings.isTitleTranslationEnabled(appCtx)) {
            CustomSettings.setTitleTranslationEnabled(appCtx, true)
        }
        val targets = songs
            .map { SongVersions.shownOf(it) }
            .distinctBy { it.id }
            .filter { s ->
                val raw = s.title.trim()
                raw.isNotBlank() &&
                    getManualTranslation(appCtx, s.id) == null &&
                    !shouldSkipForLanguagePolicy(appCtx, raw, targetLang)
            }
        if (targets.isEmpty()) {
            showToast(appCtx, "다시 번역할 외국어 곡 제목이 없습니다.")
            return
        }
        showToast(appCtx, "${targets.size}곡 제목을 다시 번역합니다...")

        batchScope.launch {
            ensureLoaded(appCtx)
            targets.forEach { clearAutoCacheForSong(it.id) }
            cacheVersion.value += 1

            var translatedCount = 0
            val chunks = targets.chunked(LIST_BATCH_MAX_SIZE)
            for (chunk in chunks) {
                val aiMap = translateChunkWithAi(appCtx, http, chunk, targetLang)
                if (aiMap != null) {
                    chunk.forEachIndexed { idx, s ->
                        val cleaned = aiMap[idx]
                        val stored = cleaned ?: SAME_LANG_SENTINEL
                        memoryCache[buildPlayerKey(appCtx, s, targetLang)] = stored
                        memoryCache[baseKey(s, targetLang)] = stored
                        if (cleaned != null) translatedCount++
                    }
                    persistAutoToDisk(appCtx)
                    cacheVersion.value += 1
                } else {
                    val primaryByRaw = chunk.associate { s ->
                        val raw = s.title.trim()
                        raw to extractPrimaryTitleForTranslation(raw)
                    }
                    val uniqueQueries = primaryByRaw.values.distinct()
                    val googleLines = runCatching {
                        translateGoogleFresh(http, uniqueQueries, targetLang)
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                        Log.w(TAG, "Playlist Google retranslate chunk failed: $e")
                    }.getOrNull()

                    if (googleLines != null) {
                        val map = HashMap<String, String?>(uniqueQueries.size)
                        uniqueQueries.forEachIndexed { i, q ->
                            map[q] = googleLines.getOrNull(i)?.trim()
                        }
                        chunk.forEach { s ->
                            val raw = s.title.trim()
                            val q = primaryByRaw[raw] ?: raw
                            val cleaned = cleanTranslatedTitle(raw, map[q])
                            val stored = cleaned ?: SAME_LANG_SENTINEL
                            memoryCache[buildPlayerKey(appCtx, s, targetLang)] = stored
                            memoryCache[baseKey(s, targetLang)] = stored
                            if (cleaned != null) translatedCount++
                        }
                        persistAutoToDisk(appCtx)
                        cacheVersion.value += 1
                    }
                }
            }
            showToast(appCtx, "${translatedCount}곡 제목 다시 번역 완료")
        }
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
            if (manualCache.containsKey(song.id) || memoryCache.containsKey(key) || key in inFlightKeys || pendingQueue.containsKey(key)) return
            pendingQueue[key] = PendingTitle(song.id, key, rawTitle, targetLang)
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

            val uniqueTitles = batch.map { extractPrimaryTitleForTranslation(it.rawTitle) }.distinct()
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
                    if (shouldPreserveManualOverride(manualCache.containsKey(item.songId), clearManual = false)) continue
                    val primary = extractPrimaryTitleForTranslation(item.rawTitle)
                    val cleaned = cleanTranslatedTitle(item.rawTitle, titleToTranslated[primary])
                    memoryCache[item.baseKey] = cleaned ?: SAME_LANG_SENTINEL
                }
                persistAutoToDisk(appContext)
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

    /** 재생화면용 곡명 번역 (수동 입력 최우선, 저장된 캐시 즉시 표시, 변경 시 실시간 반영) */
    @Composable
    fun rememberTranslatedTitle(song: Song): String? {
        val enabled = CustomSettings.rememberTitleTranslationEnabled()
        if (!enabled || song.title.isBlank()) return null

        val context = LocalContext.current
        val c = LocalContainer.current
        val settings = LocalAppSettings.current
        val targetLang = settings.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
        val translateEnglish = CustomSettings.rememberTitleTranslateEnglishEnabled()
        val configKey = CustomTranslationManager.rememberConfigKey()

        var translated by remember(song.id, song.title, targetLang, translateEnglish, configKey) {
            mutableStateOf(getBestCached(context, song, targetLang))
        }

        LaunchedEffect(song.id, song.title, targetLang, translateEnglish, configKey) {
            ensureLoaded(context)
            if (hasPlayerCacheEntry(context, song, targetLang) || shouldSkipForLanguagePolicy(context, song.title, targetLang)) {
                translated = getBestCached(context, song, targetLang)
            } else {
                translated = translateTitle(
                    context = context,
                    http = c.http,
                    translator = c.translator,
                    song = song,
                    targetLang = targetLang,
                )
            }
            cacheVersion.collect {
                val updated = getBestCached(context, song, targetLang)
                if (updated != translated) translated = updated
            }
        }

        return translated
    }

    /** 플레이리스트·곡 목록용 고속 배치 곡명 번역 (수동 입력/저장 캐시 0ms 표시 + 120ms 배치 Google 번역) */
    @Composable
    fun rememberListTranslatedTitle(song: Song): String? {
        val enabled = CustomSettings.rememberTitleTranslationEnabled()
        if (!enabled || song.title.isBlank()) return null

        val context = LocalContext.current
        val c = LocalContainer.current
        val settings = LocalAppSettings.current
        val targetLang = settings.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
        val translateEnglish = CustomSettings.rememberTitleTranslateEnglishEnabled()
        val rawTitle = song.title.trim()

        var translated by remember(song.id, rawTitle, targetLang, translateEnglish) {
            mutableStateOf(getBestCached(context, song, targetLang))
        }

        LaunchedEffect(song.id, rawTitle, targetLang, translateEnglish) {
            ensureLoaded(context)
            val cached = getBestCached(context, song, targetLang)
            if (cached != translated) translated = cached
            val hasManual = manualCache.containsKey(song.id)
            if (!hasManual && !shouldSkipForLanguagePolicy(context, rawTitle, targetLang) && !hasAnyCacheEntry(context, song, targetLang)) {
                enqueueListTranslation(context, c.translator, song, rawTitle, targetLang)
            }
            cacheVersion.collect {
                val updated = getBestCached(context, song, targetLang)
                if (updated != translated) translated = updated
            }
        }

        return translated
    }

    /** 앨범/신보/카드 등 Song 객체가 없는 항목용 경량 고속 배치 제목 번역 */
    @Composable
    fun rememberListTranslatedLabel(id: String, title: String, artist: String = ""): String? {
        val enabled = CustomSettings.rememberTitleTranslationEnabled()
        if (!enabled || title.isBlank()) return null
        val syntheticSong = remember(id, title, artist) {
            Song(
                id = id,
                title = title,
                artists = if (artist.isNotBlank()) listOf(com.prism.music.data.model.ArtistRef(artist)) else emptyList(),
            )
        }
        return rememberListTranslatedTitle(syntheticSong)
    }
}

/**
 * 곡별 번역 제목 직접 입력 및 다시 번역 바텀시트.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslatedTitleEditSheet(
    song: Song,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val c = LocalContainer.current
    val settings = LocalAppSettings.current
    val targetLang = settings.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
    val shown = remember(song) { SongVersions.shownOf(song) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    val existingManual = remember(shown.id) { CustomTitleTranslator.getManualTranslation(context, shown.id) }
    val initialText = remember(shown.id, targetLang) {
        existingManual ?: CustomTitleTranslator.getBestCached(context, shown, targetLang).orEmpty()
    }
    var text by remember(shown.id) { mutableStateOf(initialText) }
    var retranslating by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CustomLiquidGlass.glassSheetContainerColor(MaterialTheme.colorScheme.surface),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { CustomLiquidGlass.GlassDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "번역 제목 편집",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = shown.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (shown.artistText.isNotBlank()) {
                    Text(
                        text = shown.artistText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "직접 입력한 제목은 영구 저장되어 재생화면과 플레이리스트에 우선 표시됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("번역 제목") },
                placeholder = { Text("원하는 번역 제목을 직접 입력하세요") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    enabled = !retranslating,
                    onClick = {
                        retranslating = true
                        scope.launch {
                            if (!CustomSettings.isTitleTranslationEnabled(context)) {
                                CustomSettings.setTitleTranslationEnabled(context, true)
                            }
                            val fresh = runCatching {
                                CustomTitleTranslator.forceRetranslateSong(
                                    context = context,
                                    http = c.http,
                                    translator = c.translator,
                                    song = shown,
                                    targetLang = targetLang,
                                    clearManual = true,
                                )
                            }.getOrNull()
                            retranslating = false
                            if (!fresh.isNullOrBlank()) {
                                text = fresh
                                Toast.makeText(context, "다시 번역 완료: $fresh", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "다시 번역을 가져오지 못했습니다.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                ) {
                    if (retranslating) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(PrismIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("다시 번역")
                }

                if (existingManual != null) {
                    TextButton(
                        enabled = !retranslating,
                        onClick = {
                            CustomTitleTranslator.setManualTranslation(context, shown.id, null)
                            Toast.makeText(context, "직접 입력을 초기화했습니다.", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        },
                    ) {
                        Text("초기화")
                    }
                }

                Spacer(Modifier.weight(1f))

                Button(
                    enabled = !retranslating,
                    onClick = {
                        if (!CustomSettings.isTitleTranslationEnabled(context)) {
                            CustomSettings.setTitleTranslationEnabled(context, true)
                        }
                        val trimmed = text.trim()
                        CustomTitleTranslator.setManualTranslation(context, shown.id, trimmed.ifBlank { null })
                        Toast.makeText(
                            context,
                            if (trimmed.isNotBlank()) "번역 제목을 저장했습니다." else "직접 입력을 해제했습니다.",
                            Toast.LENGTH_SHORT,
                        ).show()
                        onDismiss()
                    },
                ) {
                    Text("저장")
                }
            }
        }
    }
}
