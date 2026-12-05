package com.prism.music.custom

import android.content.Context
import com.prism.music.data.lyrics.LyricsTranslator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object AiLyricsTranslator {

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private const val CHUNK_SIZE = 40
    private const val CACHE_VERSION = "v3"

    private val memCache = object : LinkedHashMap<String, LyricsTranslator.Translation>(40, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsTranslator.Translation>?) = size > 50
    }
    private val inFlightLocks = ConcurrentHashMap<String, Mutex>()
    private val latinWordRegex = Regex("[a-zA-Z]{2,}")

    fun clearMemoryCache() {
        synchronized(memCache) { memCache.clear() }
    }

    fun hasCached(context: Context, songId: String, targetLang: String, config: AiConfig): Boolean {
        val key = cacheKey(songId, targetLang, config)
        return loadFromCache(context, key) != null
    }

    /** 해당 곡의 캐시가 AI 문학·음악적 번역 개선을 완료한 상태인지 확인합니다. */
    fun isRefinedCached(context: Context, songId: String, targetLang: String, config: AiConfig): Boolean {
        val key = cacheKey(songId, targetLang, config)
        val file = getCacheFile(context.applicationContext, key)
        if (!file.exists()) return false
        return runCatching {
            JSONObject(file.readText(Charsets.UTF_8)).optBoolean("refined", false)
        }.getOrDefault(false)
    }

    /** 특정 곡의 AI 가사 번역 메모리·디스크 캐시를 삭제해 강제 재번역을 유도합니다. */
    fun clearCacheForSong(context: Context, songId: String) {
        val safeSongId = md5(songId)
        val marker = "_${safeSongId}_"
        synchronized(memCache) {
            val keysToRemove = memCache.keys.filter { it.contains(marker) }
            keysToRemove.forEach { memCache.remove(it) }
        }
        runCatching {
            val dir = cacheDir(context.applicationContext)
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.contains(marker)) {
                    file.delete()
                }
            }
        }
    }

    @Volatile
    private var cachedAiHttp: Pair<OkHttpClient, OkHttpClient>? = null

    private fun aiClient(base: OkHttpClient): OkHttpClient {
        val current = cachedAiHttp
        if (current != null && current.first === base) return current.second
        val built = base.newBuilder()
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
        cachedAiHttp = base to built
        return built
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun cacheDir(context: Context): File {
        return File(context.filesDir, "ai_lyrics_cache").apply { mkdirs() }
    }

    private fun cacheKey(songId: String, targetLang: String, config: AiConfig): String {
        val promptHash = md5("${CACHE_VERSION}_${config.prompt}_${config.model}_${config.provider.name}_${config.endpoint}")
        val safeSongId = md5(songId)
        return "${CACHE_VERSION}_${safeSongId}_${targetLang}_${promptHash}"
    }

    private fun getCacheFile(context: Context, key: String): File {
        return File(cacheDir(context), "$key.json")
    }

    private fun loadFromCache(context: Context, key: String): LyricsTranslator.Translation? {
        synchronized(memCache) {
            memCache[key]?.let { return it }
        }

        val file = getCacheFile(context, key)
        if (!file.exists()) return null

        return runCatching {
            val text = file.readText(Charsets.UTF_8)
            val json = JSONObject(text)
            val from = json.optString("from", "auto")
            val to = json.optString("to", "")
            val arr = json.getJSONArray("translations")
            val list = mutableListOf<String?>()
            var nonEmpty = 0
            for (i in 0 until arr.length()) {
                val v = if (arr.isNull(i)) null else arr.getString(i).takeIf { it.isNotBlank() }
                if (v != null) nonEmpty++
                list.add(v)
            }
            if (nonEmpty == 0) return@runCatching null
            val translation = LyricsTranslator.Translation(from, to, list)
            synchronized(memCache) { memCache[key] = translation }
            translation
        }.getOrNull()
    }

    private fun saveToCache(
        context: Context,
        key: String,
        translation: LyricsTranslator.Translation,
        refined: Boolean = false,
    ) {
        synchronized(memCache) {
            memCache[key] = translation
        }

        runCatching {
            val json = JSONObject().apply {
                put("from", translation.from ?: "auto")
                put("to", translation.to)
                put("refined", refined)
                val arr = JSONArray()
                translation.translations.forEach { line ->
                    if (line == null) arr.put(JSONObject.NULL) else arr.put(line)
                }
                put("translations", arr)
            }
            val file = getCacheFile(context, key)
            file.writeText(json.toString(), Charsets.UTF_8)
        }
    }

    fun getReadableLang(tag: String): String = when (tag.lowercase().substringBefore('-')) {
        "ko" -> "Korean (한국어)"
        "en" -> "English"
        "ja" -> "Japanese (日本語)"
        "zh" -> "Chinese (中文)"
        "es" -> "Spanish"
        "fr" -> "French"
        "de" -> "German"
        "pt" -> "Portuguese"
        "ru" -> "Russian"
        else -> tag
    }

    private fun containsHangul(text: String): Boolean {
        return text.any { it in '\uAC00'..'\uD7A3' || it in '\u3131'..'\u318E' }
    }

    internal fun needsTargetRepair(orig: String, trans: String?, targetLang: String): Boolean {
        val targetCode = targetLang.lowercase().substringBefore('-')
        if (targetCode == "en") return false
        if (!latinWordRegex.containsMatchIn(orig)) return false

        // Skip simple pure interjections/vocalizations that often stay as-is
        val alphaOnly = orig.lowercase().replace(Regex("[^a-z\\s]"), "").trim()
        val trivialVocalizations = setOf(
            "oh", "ooh", "ah", "aah", "eh", "uh", "yeah", "yea", "yay", "hey", "hi",
            "la", "la la", "la la la", "na", "na na", "na na na", "da", "da da", "hm", "hmm",
            "woah", "whoa", "wow", "uh huh", "mm", "mmm"
        )
        if (alphaOnly in trivialVocalizations) return false

        if (trans.isNullOrBlank()) return true
        if (trans.equals(orig, ignoreCase = true)) return true
        if (targetCode == "ko" && !containsHangul(trans) && latinWordRegex.containsMatchIn(trans)) {
            return true
        }
        return false
    }

    /**
     * 전체 가사 라인을 지정된 AI API로 일괄 번역하여 싱크에 맞게 매핑
     */
    suspend fun translate(
        context: Context,
        http: OkHttpClient,
        songId: String,
        lines: List<String>,
        targetLang: String,
        config: AiConfig
    ): LyricsTranslator.Translation = withContext(Dispatchers.IO) {
        val key = cacheKey(songId, targetLang, config)
        loadFromCache(context, key)?.let { return@withContext it }

        val mutex = inFlightLocks.computeIfAbsent(key) { Mutex() }
        mutex.withLock {
            loadFromCache(context, key)?.let { return@withLock it }

            // 번역 대상 라인 추출 (빈 라인 및 메타데이터 제외)
            val wantedEntries = mutableListOf<Pair<Int, String>>()
            lines.forEachIndexed { index, line ->
                val trimmed = line.trim()
                if (trimmed.isNotBlank() && !(trimmed.startsWith("[") && trimmed.endsWith("]"))) {
                    wantedEntries.add(index to trimmed)
                }
            }

            if (wantedEntries.isEmpty()) {
                return@withLock LyricsTranslator.Translation("auto", targetLang, List(lines.size) { null })
            }

            val client = aiClient(http)
            val useIdObjects = config.prompt.contains("\"id\"")
            val resultMap = mutableMapOf<Int, String>()

            // 긴 곡(Rap/Medley 등)에서 출력 잘림이나 누락을 방지하기 위해 청크 분할
            val chunks = wantedEntries.chunked(CHUNK_SIZE)
            for (chunk in chunks) {
                val inputJsonArray = JSONArray()
                chunk.forEachIndexed { localId, (_, text) ->
                    if (useIdObjects) {
                        inputJsonArray.put(JSONObject().apply {
                            put("id", localId)
                            put("text", text)
                        })
                    } else {
                        inputJsonArray.put(text)
                    }
                }

                val raw = when (config.provider) {
                    AiProvider.OPENAI -> callOpenAi(client, config, config.prompt, inputJsonArray, targetLang)
                    AiProvider.GEMINI -> callGemini(client, config, config.prompt, inputJsonArray, targetLang)
                }

                val parsedMap = parseTranslatedLines(raw, chunk.size)
                for (localId in chunk.indices) {
                    val trans = parsedMap[localId]
                    if (!trans.isNullOrBlank()) {
                        resultMap[chunk[localId].first] = trans
                    }
                }
            }

            // 동일 원문 라인 중 누락된 항목이 있다면 이미 번역된 동일 원문 결과로 보완
            val textToTrans = mutableMapOf<String, String>()
            for ((origIndex, origText) in wantedEntries) {
                val t = resultMap[origIndex]
                if (!t.isNullOrBlank() && !needsTargetRepair(origText, t, targetLang)) {
                    textToTrans.putIfAbsent(origText.lowercase(), t)
                }
            }
            for ((origIndex, origText) in wantedEntries) {
                if (resultMap[origIndex].isNullOrBlank()) {
                    textToTrans[origText.lowercase()]?.let { resultMap[origIndex] = it }
                }
            }

            // 다국어 혼합곡(일본어+영어 등)에서 영어 등 외국어 라인이 원문 그대로 남았거나 누락된 경우 2차 집중 보완 번역
            val repairEntries = wantedEntries.filter { (origIndex, origText) ->
                needsTargetRepair(origText, resultMap[origIndex], targetLang)
            }
            if (repairEntries.isNotEmpty() && repairEntries.size <= CHUNK_SIZE) {
                val langName = getReadableLang(targetLang)
                val repairPrompt = """You are a music lyric translator.
Translate ALL of the following lines into $langName.
IMPORTANT: These lines are English or foreign phrases mixed into a song (for example in a Japanese+English or Korean+English song).
YOU MUST TRANSLATE EVERY SINGLE LINE INTO $langName. NEVER copy English lines back unchanged or leave them in English.
Return ONLY a JSON array of objects with "id" (number) and "t" (string translation in $langName): [{"id": 0, "t": "..."}]"""

                val repairArray = JSONArray()
                repairEntries.forEachIndexed { localId, (_, text) ->
                    repairArray.put(JSONObject().apply {
                        put("id", localId)
                        put("text", text)
                    })
                }
                runCatching {
                    val repairRaw = when (config.provider) {
                        AiProvider.OPENAI -> callOpenAi(client, config, repairPrompt, repairArray, targetLang)
                        AiProvider.GEMINI -> callGemini(client, config, repairPrompt, repairArray, targetLang)
                    }
                    val repairedMap = parseTranslatedLines(repairRaw, repairEntries.size)
                    for (localId in repairEntries.indices) {
                        val newTrans = repairedMap[localId]
                        if (!newTrans.isNullOrBlank()) {
                            resultMap[repairEntries[localId].first] = newTrans
                        }
                    }
                }
            }

            // 유효 번역 비율 검증: 과반수가 누락되거나 완전히 실패했다면 깨진 캐시를 저장하지 않고 재시도/폴백 유도
            val validCount = resultMap.count { !it.value.isNullOrBlank() }
            if (validCount == 0 || (wantedEntries.size >= 4 && validCount * 2 < wantedEntries.size)) {
                throw IOException("AI 번역 응답 매핑 실패 (번역된 줄: $validCount/${wantedEntries.size})")
            }

            val fullTranslations = lines.indices.map { resultMap[it] }
            val result = LyricsTranslator.Translation("auto", targetLang, fullTranslations)

            // 검증 통과 시 로컬 파일 캐시에 저장
            saveToCache(context, key, result)
            result
        }
    }

    /**
     * AI 가사 번역 개선 (음악적 리듬·운율 + 문학적 감성·시적 여운 강화).
     *
     * 기존 번역 캐시가 있다면 초안(`draft`)으로 함께 전달해 딱딱한 직역이나 번역투를
     * 노래 가사다운 유려한 시적 표현으로 승화시키며, 결과를 영구 캐시에 덮어써 즉시 반영합니다.
     */
    suspend fun refineLyrics(
        context: Context,
        http: OkHttpClient,
        songId: String,
        songTitle: String,
        artistName: String,
        lines: List<String>,
        targetLang: String,
        config: AiConfig,
    ): LyricsTranslator.Translation = withContext(Dispatchers.IO) {
        val key = cacheKey(songId, targetLang, config)
        val mutex = inFlightLocks.computeIfAbsent("refine_$key") { Mutex() }
        mutex.withLock {
            val existingDraft = loadFromCache(context, key)?.translations
            val wantedEntries = mutableListOf<Pair<Int, String>>()
            lines.forEachIndexed { index, line ->
                val trimmed = line.trim()
                if (trimmed.isNotBlank() && !(trimmed.startsWith("[") && trimmed.endsWith("]"))) {
                    wantedEntries.add(index to trimmed)
                }
            }
            if (wantedEntries.isEmpty()) {
                return@withLock LyricsTranslator.Translation("auto", targetLang, List(lines.size) { null })
            }

            val client = aiClient(http)
            val langName = getReadableLang(targetLang)
            val songMeta = buildString {
                if (songTitle.isNotBlank()) append("Song Title: $songTitle")
                if (artistName.isNotBlank()) {
                    if (isNotEmpty()) append(" | ")
                    append("Artist: $artistName")
                }
            }

            val refineSystemPrompt = """You are an acclaimed lyricist, literary translator, and music director specializing in translating song lyrics into $langName.
Your task is to REFINE and ELEVATE the translation of the following song lyrics beyond mere literal meaning transfer.

${if (songMeta.isNotBlank()) "Song Context: $songMeta\n" else ""}Guidelines for Musical & Literary Refinement:
1. Musicality & Rhythm (음악적 요소): Shape each line's cadence, syllable flow, breath phrasing, and natural rhythm so it feels lyrical and singable alongside the melody. Preserve subtle rhyme, assonance, and euphony where natural.
2. Literary Depth & Emotional Resonance (문학적 감성): Capture poetic metaphors, subtext, emotional nuance, speaker's voice, and lingering imagery. Replace stiff, robotic, or textbook literal translations with evocative, natural $langName poetic phrasing.
3. Chorus & Motif Consistency (후렴·반복미): When original lines repeat (such as the chorus or hook), refine them into a memorable, consistent, emotionally resonant refrain.
4. Faithful Essence (원곡 정서 보존): Never invent unrelated ideas or distort the core meaning/emotion of the original lyric.
5. Complete Translation (누락 금지): Translate ALL lines into natural $langName (including mixed English/foreign phrases). Never leave foreign lines untranslated unless it is a pure proper noun or vocalization like "Oh / La la".
6. Strict Line Alignment (1:1 줄 매칭): Each input item has an "id", "orig" (original lyric), and optionally "draft" (existing translation to critique and improve). Return ONLY a valid JSON array of objects with exact matching "id" and refined "t":
[{"id": 0, "t": "..."}, {"id": 1, "t": "..."}]
Do NOT include explanations, markdown fences, or extra keys."""

            // 일반 곡(65줄 이하)은 전체 정서·후렴 일관성을 위해 한 번에 개선, 매우 긴 곡만 45줄 단위 분할
            val chunkSize = if (wantedEntries.size <= 65) wantedEntries.size else 45
            val chunks = wantedEntries.chunked(chunkSize)
            val resultMap = mutableMapOf<Int, String>()

            for (chunk in chunks) {
                val inputArray = JSONArray()
                chunk.forEachIndexed { localId, (origIdx, origText) ->
                    inputArray.put(JSONObject().apply {
                        put("id", localId)
                        put("orig", origText)
                        val draft = existingDraft?.getOrNull(origIdx)?.trim()
                        if (!draft.isNullOrBlank()) {
                            put("draft", draft)
                        }
                    })
                }
                val userContent = "Refine ALL ${chunk.size} lines below into poetic, musical $langName lyrics (JSON Array):\n$inputArray"
                val raw = when (config.provider) {
                    AiProvider.OPENAI -> requestOpenAi(client, config, refineSystemPrompt, userContent, temperature = 0.55, maxTokens = 4096)
                    AiProvider.GEMINI -> requestGemini(client, config, refineSystemPrompt, userContent, temperature = 0.55, maxTokens = 8192, jsonOutput = true)
                }
                val parsedMap = parseTranslatedLines(raw, chunk.size)
                for (localId in chunk.indices) {
                    val refined = parsedMap[localId]
                    if (!refined.isNullOrBlank()) {
                        resultMap[chunk[localId].first] = refined
                    }
                }
            }

            // 동일 원문 라인 일관성 보완 및 미번역 보강
            val textToRefined = mutableMapOf<String, String>()
            for ((origIdx, origText) in wantedEntries) {
                val r = resultMap[origIdx]
                if (!r.isNullOrBlank() && !needsTargetRepair(origText, r, targetLang)) {
                    textToRefined.putIfAbsent(origText.lowercase(), r)
                }
            }
            for ((origIdx, origText) in wantedEntries) {
                if (resultMap[origIdx].isNullOrBlank()) {
                    textToRefined[origText.lowercase()]?.let { resultMap[origIdx] = it }
                        ?: existingDraft?.getOrNull(origIdx)?.takeIf { it.isNotBlank() }?.let { resultMap[origIdx] = it }
                }
            }

            val validCount = resultMap.count { !it.value.isNullOrBlank() }
            if (validCount == 0 || (wantedEntries.size >= 4 && validCount * 2 < wantedEntries.size)) {
                throw IOException("AI 번역 개선 응답 매핑 실패 (개선된 줄: $validCount/${wantedEntries.size})")
            }

            val fullTranslations = lines.indices.map { resultMap[it] }
            val result = LyricsTranslator.Translation("auto", targetLang, fullTranslations)
            saveToCache(context, key, result, refined = true)
            result
        }
    }

    /**
     * 범용 AI 텍스트 생성 요청 (댓글 요약, 가사/노래 해석 등에 공용 사용)
     */
    suspend fun generateText(
        http: OkHttpClient,
        config: AiConfig,
        systemPrompt: String,
        userContent: String,
        temperature: Double = 0.35,
        maxTokens: Int = 2048,
        jsonOutput: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        val client = aiClient(http)
        when (config.provider) {
            AiProvider.OPENAI -> requestOpenAi(client, config, systemPrompt, userContent, temperature, maxTokens)
            AiProvider.GEMINI -> requestGemini(client, config, systemPrompt, userContent, temperature, maxTokens, jsonOutput)
        }
    }

    /**
     * 설정 화면에서 API 연결 및 응답 확인 테스트
     */
    suspend fun testConnection(http: OkHttpClient, config: AiConfig): Result<String> = withContext(Dispatchers.IO) {
        try {
            val client = aiClient(http)
            val useIdObjects = config.prompt.contains("\"id\"")
            val sampleArray = JSONArray().apply {
                if (useIdObjects) {
                    put(JSONObject().apply {
                        put("id", 0)
                        put("text", "Hello, music is life")
                    })
                } else {
                    put("Hello, music is life")
                }
            }
            val raw = when (config.provider) {
                AiProvider.OPENAI -> callOpenAi(client, config, config.prompt, sampleArray, "ko")
                AiProvider.GEMINI -> callGemini(client, config, config.prompt, sampleArray, "ko")
            }
            val parsed = parseTranslatedLines(raw, 1)
            val sample = parsed[0] ?: raw.take(80)
            Result.success(sample)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Gemini API URL을 견고하게 정규화하여 생성
     * (사용자가 기본 URL, {model} 포함 URL, 또는 엔드포인트만 입력해도 404 없이 정상 작동)
     */
    fun buildGeminiUrl(endpoint: String, model: String, apiKey: String): String {
        val trimmedModel = model.trim().ifBlank { AiConfig.DEFAULT_GEMINI_MODEL }
        val base = endpoint.trim().ifBlank { AiConfig.DEFAULT_GEMINI_ENDPOINT }

        val resolvedUrl = if (base.contains("{model}")) {
            base.replace("{model}", trimmedModel)
        } else if (base.contains(":generateContent")) {
            base
        } else {
            val cleanBase = base.trimEnd('/')
            if (cleanBase.endsWith("/models")) {
                "$cleanBase/$trimmedModel:generateContent"
            } else {
                "$cleanBase/models/$trimmedModel:generateContent"
            }
        }

        return if (!resolvedUrl.contains("key=") && apiKey.isNotBlank()) {
            if (resolvedUrl.contains("?")) "$resolvedUrl&key=${apiKey.trim()}" else "$resolvedUrl?key=${apiKey.trim()}"
        } else {
            resolvedUrl
        }
    }

    /**
     * 지수 백오프(Exponential Backoff)를 적용하여 503 Service Unavailable 및
     * 일시적인 서버 오류(429, 500, 502, 504 등) 발생 시 자동 재시도
     */
    private suspend fun executeWithRetry(
        apiName: String,
        maxRetries: Int = 3,
        initialDelayMs: Long = 1000L,
        http: OkHttpClient,
        requestBuilder: () -> Request
    ): String {
        var currentDelay = initialDelayMs
        var lastException: Exception? = null

        for (attempt in 0..maxRetries) {
            var retryDelayMs: Long? = null
            try {
                val request = requestBuilder()
                http.newCall(request).execute().use { resp ->
                    val code = resp.code
                    val body = resp.body?.string().orEmpty()

                    if (resp.isSuccessful) {
                        return body
                    }

                    val isRetryable = code == 503 || code == 429 || code == 500 || code == 502 || code == 504
                    if (isRetryable && attempt < maxRetries) {
                        val retryAfterHeader = resp.header("Retry-After")
                        val retryAfterMs = retryAfterHeader?.toLongOrNull()?.times(1000L)
                        retryDelayMs = (retryAfterMs ?: currentDelay) + (0..250).random()
                        android.util.Log.w(
                            "AiLyricsTranslator",
                            "$apiName returned HTTP $code on attempt ${attempt + 1}/${maxRetries + 1}. Retrying in ${retryDelayMs}ms (Exponential Backoff)..."
                        )
                    } else {
                        throw IOException("$apiName API 실패 (HTTP $code): ${body.take(200)}")
                    }
                }
            } catch (e: Exception) {
                lastException = e
                if (e is IOException && attempt < maxRetries) {
                    val msg = e.message.orEmpty()
                    val isClientError = msg.contains("HTTP 400") || msg.contains("HTTP 401") ||
                        msg.contains("HTTP 403") || msg.contains("HTTP 404")
                    if (isClientError) {
                        throw e
                    }
                    retryDelayMs = currentDelay + (0..250).random()
                    android.util.Log.w(
                        "AiLyricsTranslator",
                        "$apiName threw ${e.javaClass.simpleName} on attempt ${attempt + 1}/${maxRetries + 1}. Retrying in ${retryDelayMs}ms...",
                        e
                    )
                } else {
                    throw e
                }
            }

            if (retryDelayMs != null) {
                delay(retryDelayMs)
                currentDelay *= 2
            }
        }
        throw lastException ?: IOException("$apiName 요청 실패 (최대 재시도 횟수 초과)")
    }

    private suspend fun callOpenAi(
        http: OkHttpClient,
        config: AiConfig,
        promptTemplate: String,
        inputJsonArray: JSONArray,
        targetLang: String
    ): String {
        val sysPrompt = promptTemplate
            .replace("{target_lang}", getReadableLang(targetLang))
            .replace("{count}", inputJsonArray.length().toString())
        return requestOpenAi(http, config, sysPrompt, inputJsonArray.toString(), temperature = 0.25, maxTokens = 4096)
    }

    private suspend fun requestOpenAi(
        http: OkHttpClient,
        config: AiConfig,
        systemPrompt: String,
        userContent: String,
        temperature: Double,
        maxTokens: Int
    ): String {
        val payload = JSONObject().apply {
            put("model", config.model.trim().ifBlank { AiConfig.DEFAULT_OPENAI_MODEL })
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userContent)
                })
            })
            put("temperature", temperature)
            put("max_tokens", maxTokens)
        }

        val endpoint = config.endpoint.trim().ifBlank { AiConfig.DEFAULT_OPENAI_ENDPOINT }
        val body = executeWithRetry("OpenAI", http = http) {
            Request.Builder()
                .url(endpoint)
                .addHeader("Authorization", "Bearer ${config.apiKey.trim()}")
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
        }

        val json = JSONObject(body)
        val choices = json.optJSONArray("choices")
            ?: throw IOException("응답에 choices 필드가 없습니다: ${body.take(150)}")
        if (choices.length() == 0) throw IOException("응답 choices가 비어 있습니다")
        return choices.getJSONObject(0).getJSONObject("message").getString("content")
    }

    private suspend fun callGemini(
        http: OkHttpClient,
        config: AiConfig,
        promptTemplate: String,
        inputJsonArray: JSONArray,
        targetLang: String
    ): String {
        val promptWithTarget = promptTemplate
            .replace("{target_lang}", getReadableLang(targetLang))
            .replace("{count}", inputJsonArray.length().toString())
        val userContent = "Input Lyrics (JSON Array):\n$inputJsonArray"
        return requestGemini(
            http = http,
            config = config,
            systemPrompt = promptWithTarget,
            userContent = userContent,
            temperature = 0.25,
            maxTokens = 8192,
            jsonOutput = true
        )
    }

    private suspend fun requestGemini(
        http: OkHttpClient,
        config: AiConfig,
        systemPrompt: String,
        userContent: String,
        temperature: Double,
        maxTokens: Int,
        jsonOutput: Boolean
    ): String {
        val fullPrompt = if (userContent.isBlank()) systemPrompt else "$systemPrompt\n\n$userContent"
        val url = buildGeminiUrl(config.endpoint, config.model, config.apiKey)

        val payload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply {
                            put("text", fullPrompt)
                        })
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("temperature", temperature)
                put("maxOutputTokens", maxTokens)
                if (jsonOutput) {
                    put("responseMimeType", "application/json")
                }
            })
            put("safetySettings", JSONArray().apply {
                listOf(
                    "HARM_CATEGORY_HARASSMENT",
                    "HARM_CATEGORY_HATE_SPEECH",
                    "HARM_CATEGORY_SEXUALLY_EXPLICIT",
                    "HARM_CATEGORY_DANGEROUS_CONTENT"
                ).forEach { cat ->
                    put(JSONObject().apply {
                        put("category", cat)
                        put("threshold", "BLOCK_NONE")
                    })
                }
            })
        }

        val body = executeWithRetry("Gemini", http = http) {
            Request.Builder()
                .url(url)
                .addHeader("x-goog-api-key", config.apiKey.trim())
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
        }

        val json = JSONObject(body)
        val candidates = json.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val blockReason = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            val detail = if (blockReason.isNotBlank()) "차단 사유: $blockReason" else body.take(150)
            throw IOException("Gemini 응답에 candidates가 없습니다 ($detail)")
        }

        val firstCandidate = candidates.getJSONObject(0)
        val finishReason = firstCandidate.optString("finishReason", "")
        val parts = firstCandidate.optJSONObject("content")?.optJSONArray("parts")
            ?: throw IOException("Gemini 응답에 content/parts가 없습니다 (finishReason: $finishReason)")

        // Gemini 2.5 / 3.5 모델의 사고(thought) 파트를 건너뛰고 실제 응답 텍스트만 결합
        val resultBuilder = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val text = part.optString("text", "")
            if (text.isNotEmpty()) {
                resultBuilder.append(text)
            }
        }

        val extracted = resultBuilder.toString().trim()
        if (extracted.isEmpty()) {
            throw IOException("Gemini 응답 텍스트가 비어 있습니다 (finishReason: $finishReason)")
        }
        return extracted
    }

    fun parseTranslatedLines(rawContent: String, wantedCount: Int): Map<Int, String> {
        var text = rawContent.trim()
        if (text.startsWith("```json")) text = text.removePrefix("```json").trim()
        else if (text.startsWith("```")) text = text.removePrefix("```").trim()
        if (text.endsWith("```")) text = text.removeSuffix("```").trim()

        val start = text.indexOf('[')
        val end = text.lastIndexOf(']')
        val jsonText = if (start != -1 && end != -1 && end > start) text.substring(start, end + 1) else text

        val resultMap = mutableMapOf<Int, String>()

        // 1. JSONArray 파싱 (객체 배열 또는 문자열 배열 모두 지원)
        val jsonArr = runCatching { JSONArray(jsonText) }.getOrNull()
        if (jsonArr != null) {
            for (i in 0 until jsonArr.length()) {
                when (val item = jsonArr.opt(i)) {
                    is JSONObject -> {
                        val id = item.optInt("id", i)
                        val trans = item.optString("t", "").ifBlank {
                            item.optString("trans", "").ifBlank {
                                item.optString("translation", "").ifBlank {
                                    item.optString("text", "")
                                }
                            }
                        }.trim()
                        if (trans.isNotBlank()) {
                            resultMap[id] = trans
                        }
                    }
                    is String -> {
                        val trans = item.trim()
                        if (trans.isNotBlank()) {
                            resultMap[i] = trans
                        }
                    }
                }
            }
            if (resultMap.isNotEmpty()) return resultMap
        }

        // 2. JSON 객체가 wrapped object(예: {"translations": [...]})인 경우 복구
        val objWrap = runCatching { JSONObject(text) }.getOrNull()
        if (objWrap != null) {
            val keys = objWrap.keys()
            while (keys.hasNext()) {
                val arr = objWrap.optJSONArray(keys.next())
                if (arr != null) {
                    val inner = parseTranslatedLines(arr.toString(), wantedCount)
                    if (inner.isNotEmpty()) return inner
                }
            }
        }

        // 3. 부분 손상된 JSON에서 {"id": N, "t": "..."} 정규식 추출 복구
        val pairRegex = Regex("""\{[^}]*?"id"\s*:\s*(\d+)[^}]*?"(?:t|trans|translation|text)"\s*:\s*"((?:[^"\\]|\\.)*)"[^}]*?\}""")
        val matches = pairRegex.findAll(text).toList()
        if (matches.isNotEmpty()) {
            for (m in matches) {
                val id = m.groupValues[1].toIntOrNull() ?: continue
                val t = m.groupValues[2]
                    .replace("\\\"", "\"")
                    .replace("\\n", " ")
                    .trim()
                if (t.isNotBlank()) {
                    resultMap[id] = t
                }
            }
            if (resultMap.isNotEmpty()) return resultMap
        }

        // 4. 최후의 수단: 라인 단위 파싱 (코드 펜스 및 괄호 제거)
        val fallbackLines = text.lines()
            .map { it.trim() }
            .filter {
                it.isNotEmpty() && !it.startsWith("```") &&
                    it != "[" && it != "]" && it != "{" && it != "}"
            }
            .map {
                it.removeSuffix(",")
                    .trim()
                    .removeSurrounding("\"", "\"")
                    .replace(Regex("^\\d+[:.)]\\s*"), "")
                    .removePrefix("- ")
                    .trim()
            }
            .filter { it.isNotEmpty() }

        fallbackLines.forEachIndexed { index, line ->
            if (index < wantedCount) {
                resultMap[index] = line
            }
        }
        return resultMap
    }
}
