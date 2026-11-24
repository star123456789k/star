package com.prism.music.custom

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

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
        const val DEFAULT_GEMINI_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
        const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"
        const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_PROMPT = """You are a professional music lyric translator.
Translate each line of the song lyrics into {target_lang}.
Preserve the rhythm, emotional tone, and poetic nuance of the song.
Return ONLY a valid JSON array of strings containing the translations in exact order.
Do not add any markdown formatting, explanations, or line numbers.
Format: ["line 1", "line 2", ...]"""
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

        configFlow.value = AiConfig(
            provider = provider,
            endpoint = endpoint,
            apiKey = prefs.getString(KEY_API_KEY, "") ?: "",
            model = model,
            prompt = prefs.getString(KEY_PROMPT, null) ?: AiConfig.DEFAULT_PROMPT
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
        prefs.edit()
            .putString(KEY_PROVIDER, config.provider.name)
            .putString(KEY_ENDPOINT, config.endpoint)
            .putString(KEY_API_KEY, config.apiKey)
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
