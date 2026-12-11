package com.prism.music.custom

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class TranslationEngine(val label: String) {
    GOOGLE("Google 번역"),
    AI("AI 번역");
}

enum class AiProvider(val label: String) {
    OPENAI("OpenAI 호환"),
    GEMINI("Google Gemini");
}

data class AiConfig(
    val provider: AiProvider = AiProvider.GEMINI,
    val endpoint: String = DEFAULT_GEMINI_ENDPOINT,
    val apiKey: String = "",
    val model: String = DEFAULT_GEMINI_MODEL,
    val prompt: String = DEFAULT_PROMPT
) {
    companion object {
        const val DEFAULT_OPENAI_ENDPOINT = "https://api.openai.com/v1/chat/completions"
        const val DEFAULT_GEMINI_ENDPOINT = "https://generativanguage.googleapis.com/v1beta/models/{model}:generateContent"
        const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"
        const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_PROMPT = """You are a professional music lyric translator and phonetic transcriber.
Translate EVERY line of the song lyrics into {target_lang}, AND provide a natural Korean Hangul pronunciation guide ("reading_ko") in the SAME JSON response.

CRITICAL RULES:
1. MULTILINGUAL SONGS: In songs mixing multiple languages (e.g., Japanese and English, Korean and English), YOU MUST TRANSLATE ALL ENGLISH AND OTHER FOREIGN LINES INTO {target_lang}. NEVER leave English or any foreign lines untranslated. Every line in the output MUST be translated into {target_lang}.
2. KOREAN PHONETIC READING ("reading_ko"):
   - For foreign lines (English, Japanese Kanji/Hiragana/Katakana, Chinese, Spanish, French, etc.), write how the lyrics are actually sung/pronounced in natural Korean Hangul (e.g., Japanese Kanji using its actual song reading in Hangul, English using natural Korean pronunciation).
   - If a lyric line is ALREADY in Korean (Hangul only), "reading_ko" MUST be "" (empty string) or null. NEVER copy Korean lyrics into "reading_ko".
3. 1-TO-1 MATCH: The output JSON array MUST contain EXACTLY {count} objects, corresponding to each input line by its "id".
4. PRESERVE MEANING & RHYTHM: Preserve the emotional tone, poetic nuance, and musical rhythm.
5. JSON OUTPUT ONLY: Output MUST be a valid JSON array of objects with "id" (number), "t" (string translation in {target_lang}), and "reading_ko" (string or empty string).
Format: [{"id": 0, "t": "translation of line 0", "reading_ko": "한글 발음 또는 빈 문자열"}, {"id": 1, "t": "translation of line 1", "reading_ko": ""}]"""
    }
}

/**
 * Android Keystore(AES-256-GCM) 기반 AI API 키 암호화 래퍼.
 * - 기존 평문 저장 키는 최초 읽기 시 자동으로 암호화 마이그레이션됩니다.
 * - Keystore가 없는 로컬 JVM 테스트 환경에서도 안전하게 동작합니다.
 */
internal object AiSecretCipher {
    private const val TAG = "AiSecretCipher"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "prism_ai_api_key_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val PREFIX = "enc_v1:"

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return@runCatching it }
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        keyGen.generateKey()
    }.onFailure { e ->
        Log.w(TAG, "AndroidKeyStore unavailable, falling back: ${e.message}")
    }.getOrNull()

    fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    fun encrypt(plainText: String): String {
        if (plainText.isBlank()) return ""
        val key = getOrCreateKey() ?: return plainText
        return runCatching { encryptWithKey(plainText, key) }
            .onFailure { Log.w(TAG, "API key encryption failed: ${it.message}") }
            .getOrDefault(plainText)
    }

    fun decrypt(stored: String): String {
        if (stored.isBlank()) return ""
        if (!isEncrypted(stored)) return stored
        val key = getOrCreateKey() ?: return ""
        return runCatching { decryptWithKey(stored, key) }
            .onFailure { Log.w(TAG, "API key decryption failed: ${it.message}") }
            .getOrNull()
            .orEmpty()
    }

    internal fun encryptWithKey(plainText: String, key: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(1 + iv.size + cipherBytes.size)
        payload[0] = iv.size.toByte()
        System.arraycopy(iv, 0, payload, 1, iv.size)
        System.arraycopy(cipherBytes, 0, payload, 1 + iv.size, cipherBytes.size)
        return PREFIX + Base64.getEncoder().encodeToString(payload)
    }

    internal fun decryptWithKey(stored: String, key: SecretKey): String? {
        if (!isEncrypted(stored)) return stored
        val encoded = stored.removePrefix(PREFIX)
        val payload = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return null
        if (payload.size < 2) return null
        val ivLen = payload[0].toInt() and 0xFF
        if (ivLen < 8 || payload.size <= 1 + ivLen) return null
        val iv = payload.copyOfRange(1, 1 + ivLen)
        val cipherBytes = payload.copyOfRange(1 + ivLen, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, Charsets.UTF_8)
    }

    /** 테스트용 임의 256-bit AES 키 생성기 */
    internal fun generateTestKey(): SecretKey {
        val keyGen = KeyGenerator.getInstance("AES")
        keyGen.init(256, SecureRandom())
        return keyGen.generateKey()
    }
}

object AiTranslationConfigStore {
    private const val PREFS_NAME = "star_ai_translation_prefs"
    private const val KEY_ENGINE = "translation_engine"
    private const val KEY_PROVIDER = "ai_provider"
    private const val KEY_ENDPOINT = "ai_endpoint"
    private const val KEY_API_KEY = "ai_api_key"
    private const val KEY_MODEL = "ai_model"
    private const val KEY_PROMPT = "ai_prompt"

    val engineFlow = MutableStateFlow(TranslationEngine.GOOGLE)
    val configFlow = MutableStateFlow(AiConfig())

    private var initialized = false

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val engineName = prefs.getString(KEY_ENGINE, TranslationEngine.GOOGLE.name)
        val engine = try {
            TranslationEngine.valueOf(engineName ?: TranslationEngine.GOOGLE.name)
        } catch (_: Exception) {
            TranslationEngine.GOOGLE
        }
        engineFlow.value = engine

        val providerName = prefs.getString(KEY_PROVIDER, AiProvider.GEMINI.name)
        val provider = try {
            AiProvider.valueOf(providerName ?: AiProvider.GEMINI.name)
        } catch (_: Exception) {
            AiProvider.GEMINI
        }
        val defaultEndpoint = if (provider == AiProvider.OPENAI) AiConfig.DEFAULT_OPENAI_ENDPOINT else AiConfig.DEFAULT_GEMINI_ENDPOINT
        val defaultModel = if (provider == AiProvider.OPENAI) AiConfig.DEFAULT_OPENAI_MODEL else AiConfig.DEFAULT_GEMINI_MODEL

        val savedEndpoint = prefs.getString(KEY_ENDPOINT, null)
        val endpoint = if (savedEndpoint.isNullOrBlank() ||
            (provider == AiProvider.GEMINI && (!savedEndpoint.contains("{model}") && !savedEndpoint.contains(":generateContent")))) {
            defaultEndpoint
        } else {
            savedEndpoint
        }

        val savedModel = prefs.getString(KEY_MODEL, null)
        val model = if (savedModel.isNullOrBlank() || savedModel == "gemini-2.5-flash") {
            defaultModel
        } else {
            savedModel
        }

        val savedPrompt = prefs.getString(KEY_PROMPT, null)
        val prompt = if (savedPrompt.isNullOrBlank() ||
            (!savedPrompt.contains("reading_ko") && savedPrompt.contains("You are a professional music lyric translator"))) {
            AiConfig.DEFAULT_PROMPT
        } else {
            savedPrompt
        }

        val rawStoredKey = prefs.getString(KEY_API_KEY, "") ?: ""
        val decryptedKey = AiSecretCipher.decrypt(rawStoredKey)
        // 기존 평문으로 저장된 키가 있으면 Android Keystore AES-256-GCM 암호화 형식으로 자동 마이그레이션
        if (rawStoredKey.isNotBlank() && !AiSecretCipher.isEncrypted(rawStoredKey)) {
            val migrated = AiSecretCipher.encrypt(rawStoredKey)
            if (AiSecretCipher.isEncrypted(migrated)) {
                prefs.edit().putString(KEY_API_KEY, migrated).apply()
            }
        }

        configFlow.value = AiConfig(
            provider = provider,
            endpoint = endpoint,
            apiKey = decryptedKey,
            model = model,
            prompt = prompt
        )
        initialized = true
    }

    fun setEngine(context: Context, engine: TranslationEngine) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_ENGINE, engine.name).apply()
        engineFlow.value = engine
    }

    fun saveConfig(context: Context, config: AiConfig) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val encryptedKey = AiSecretCipher.encrypt(config.apiKey)
        prefs.edit()
            .putString(KEY_PROVIDER, config.provider.name)
            .putString(KEY_ENDPOINT, config.endpoint)
            .putString(KEY_API_KEY, encryptedKey)
            .putString(KEY_MODEL, config.model)
            .putString(KEY_PROMPT, config.prompt)
            .apply()
        configFlow.value = config
    }

    fun getEngine(context: Context): TranslationEngine {
        if (!initialized) init(context)
        return engineFlow.value
    }

    fun getConfig(context: Context): AiConfig {
        if (!initialized) init(context)
        return configFlow.value
    }
}
