package com.prism.music.custom

import android.content.Context
import com.prism.music.data.lyrics.LyricsTranslator
import kotlinx.coroutines.Dispatchers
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

object AiLyricsTranslator {

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val memCache = object : LinkedHashMap<String, LyricsTranslator.Translation>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsTranslator.Translation>?) = size > 40
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun cacheDir(context: Context): File {
        return File(context.filesDir, "ai_lyrics_cache").apply { mkdirs() }
    }

    private fun getCacheFile(context: Context, songId: String, targetLang: String, config: AiConfig): File {
        val promptHash = md5("${config.prompt}_${config.model}_${config.provider.name}")
        val safeSongId = md5(songId)
        val key = "${safeSongId}_${targetLang}_${promptHash}"
        return File(cacheDir(context), "$key.json")
    }

    private fun loadFromCache(context: Context, songId: String, targetLang: String, config: AiConfig): LyricsTranslator.Translation? {
        val promptHash = md5("${config.prompt}_${config.model}_${config.provider.name}")
        val safeSongId = md5(songId)
        val key = "${safeSongId}_${targetLang}_${promptHash}"

        synchronized(memCache) {
            memCache[key]?.let { return it }
        }

        val file = getCacheFile(context, songId, targetLang, config)
        if (!file.exists()) return null

        return runCatching {
            val text = file.readText(Charsets.UTF_8)
            val json = JSONObject(text)
            val from = json.optString("from", "auto")
            val to = json.optString("to", targetLang)
            val arr = json.getJSONArray("translations")
            val list = mutableListOf<String?>()
            for (i in 0 until arr.length()) {
                list.add(if (arr.isNull(i)) null else arr.getString(i))
            }
            val translation = LyricsTranslator.Translation(from, to, list)
            synchronized(memCache) { memCache[key] = translation }
            translation
        }.getOrNull()
    }

    private fun saveToCache(context: Context, songId: String, targetLang: String, config: AiConfig, translation: LyricsTranslator.Translation) {
        val promptHash = md5("${config.prompt}_${config.model}_${config.provider.name}")
        val safeSongId = md5(songId)
        val key = "${safeSongId}_${targetLang}_${promptHash}"

        synchronized(memCache) {
            memCache[key] = translation
        }

        runCatching {
            val json = JSONObject().apply {
                put("from", translation.from ?: "auto")
                put("to", translation.to)
                val arr = JSONArray()
                translation.translations.forEach { line ->
                    if (line == null) arr.put(JSONObject.NULL) else arr.put(line)
                }
                put("translations", arr)
            }
            val file = getCacheFile(context, songId, targetLang, config)
            file.writeText(json.toString(), Charsets.UTF_8)
        }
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
        // 캐시 확인
        loadFromCache(context, songId, targetLang, config)?.let { return@withContext it }

        // 번역 대상 라인 추출 (빈 라인 및 메타데이터 제외)
        val wantedIndices = mutableListOf<Int>()
        val inputJsonArray = JSONArray()
        lines.forEachIndexed { index, line ->
            val trimmed = line.trim()
            if (trimmed.isNotBlank() && !(trimmed.startsWith("[") && trimmed.endsWith("]"))) {
                wantedIndices.add(index)
                inputJsonArray.put(trimmed)
            }
        }

        if (wantedIndices.isEmpty()) {
            val emptyList = arrayOfNulls<String>(lines.size).toList()
            return@withContext LyricsTranslator.Translation("auto", targetLang, emptyList)
        }

        // AI API 호출
        val rawResponse = when (config.provider) {
            AiProvider.OPENAI -> callOpenAi(http, config, inputJsonArray, targetLang)
            AiProvider.GEMINI -> callGemini(http, config, inputJsonArray, targetLang)
        }

        val parsedLines = parseTranslatedLines(rawResponse)

        // 원본 인덱스에 매핑
        val finalTranslations = arrayOfNulls<String>(lines.size)
        for (i in 0 until minOf(wantedIndices.size, parsedLines.size)) {
            val origIndex = wantedIndices[i]
            finalTranslations[origIndex] = parsedLines[i].takeIf { it.isNotBlank() }
        }

        val result = LyricsTranslator.Translation(
            from = "auto",
            to = targetLang,
            translations = finalTranslations.toList()
        )

        // 캐시 저장
        saveToCache(context, songId, targetLang, config, result)
        result
    }

    /**
     * 설정 화면에서 API 연결 및 응답 확인 테스트
     */
    suspend fun testConnection(http: OkHttpClient, config: AiConfig): Result<String> = withContext(Dispatchers.IO) {
        try {
            val sampleArray = JSONArray().apply {
                put("Hello, music is life")
            }
            val raw = when (config.provider) {
                AiProvider.OPENAI -> callOpenAi(http, config, sampleArray, "Korean")
                AiProvider.GEMINI -> callGemini(http, config, sampleArray, "Korean")
            }
            val parsed = parseTranslatedLines(raw)
            val sample = parsed.firstOrNull() ?: raw.take(80)
            Result.success(sample)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun callOpenAi(http: OkHttpClient, config: AiConfig, inputJsonArray: JSONArray, targetLang: String): String {
        val sysPrompt = config.prompt.replace("{target_lang}", targetLang)
        val payload = JSONObject().apply {
            put("model", config.model.trim())
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", sysPrompt)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", inputJsonArray.toString())
                })
            })
            put("temperature", 0.3)
        }

        val endpoint = config.endpoint.trim().ifBlank { AiConfig.DEFAULT_OPENAI_ENDPOINT }
        val request = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer ${config.apiKey.trim()}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("OpenAI API 실패 (HTTP ${response.code}): ${body.take(150)}")
            }
            val json = JSONObject(body)
            val choices = json.optJSONArray("choices")
                ?: throw IOException("응답에 choices 필드가 없습니다: ${body.take(150)}")
            if (choices.length() == 0) throw IOException("응답 choices가 비어 있습니다")
            return choices.getJSONObject(0).getJSONObject("message").getString("content")
        }
    }

    private fun callGemini(http: OkHttpClient, config: AiConfig, inputJsonArray: JSONArray, targetLang: String): String {
        val promptWithTarget = config.prompt.replace("{target_lang}", targetLang)
        val fullPrompt = "$promptWithTarget\n\nLyrics to translate (JSON Array):\n$inputJsonArray"

        var url = config.endpoint.trim().ifBlank { AiConfig.DEFAULT_GEMINI_ENDPOINT }
        url = url.replace("{model}", config.model.trim())
        if (!url.contains("key=") && config.apiKey.isNotBlank()) {
            url += if (url.contains("?")) "&key=${config.apiKey.trim()}" else "?key=${config.apiKey.trim()}"
        }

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
                put("temperature", 0.3)
            })
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", config.apiKey.trim())
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Gemini API 실패 (HTTP ${response.code}): ${body.take(150)}")
            }
            val json = JSONObject(body)
            val candidates = json.optJSONArray("candidates")
                ?: throw IOException("응답에 candidates 필드가 없습니다: ${body.take(150)}")
            if (candidates.length() == 0) throw IOException("응답 candidates가 비어 있습니다")
            val parts = candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            return parts.getJSONObject(0).getString("text")
        }
    }

    private fun parseTranslatedLines(rawContent: String): List<String> {
        var text = rawContent.trim()
        if (text.startsWith("```json")) text = text.removePrefix("```json").trim()
        else if (text.startsWith("```")) text = text.removePrefix("```").trim()
        if (text.endsWith("```")) text = text.removeSuffix("```").trim()

        val start = text.indexOf('[')
        val end = text.lastIndexOf(']')
        if (start != -1 && end != -1 && end > start) {
            val jsonSub = text.substring(start, end + 1)
            runCatching {
                val jsonArr = JSONArray(jsonSub)
                val list = mutableListOf<String>()
                for (i in 0 until jsonArr.length()) {
                    list.add(jsonArr.optString(i, "").trim())
                }
                return list
            }
        }

        // JSON 파싱 실패 시 라인 단위로 파싱
        val lines = mutableListOf<String>()
        text.lines().forEach { line ->
            val t = line.trim()
            if (t.isNotEmpty()) {
                val cleaned = t.removeSurrounding("\"", "\"")
                    .replace(Regex("^\\d+[:.]\\s*"), "")
                    .removePrefix("- ")
                    .trim()
                if (cleaned.isNotEmpty()) lines.add(cleaned)
            }
        }
        return lines
    }
}
