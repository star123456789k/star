package com.prism.music.custom

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.intl.LocaleList

/**
 * 한자(CJK Unified Ideographs) 글리프 렌더링 일관성 유틸리티.
 *
 * 한국어(ko-KR) 시스템 로케일에서 일본어 곡명·가사(예: 「不法侵入」「彷徨い酔い温度」「千鳥」)가
 * 한국식 한자체/중국어 간체 폴백 폰트로 깨져 보이는 현상을 방지하기 위해,
 * 일본어 스크립트(히라가나·가타카나 포함 또는 한글 없는 한자 표기)를 감지해 `LocaleList("ja")`를 적용합니다.
 */
object CustomScriptLocale {

    private val jaLocaleList = LocaleList("ja")

    /**
     * 텍스트의 스크립트를 분석해 적합한 BCP-47 언어 태그를 반환합니다.
     * - 히라가나/가타카나 또는 일본어 반복 기호(`々`, `〆`, `ヶ`)가 포함되면 `"ja"`
     * - 한글이 없고 CJK 통합 한자만 포함된 경우(일본 곡의 순수 한자 제목 등) `"ja"`
     * - 그 외(한글, 라틴, 키릴 등)에는 시스템 기본 로케일 유지를 위해 `null` 반환
     */
    fun detectScriptLanguageTag(text: String): String? {
        if (text.isBlank()) return null
        var hasKana = false
        var hasHan = false
        var hasHangul = false

        for (ch in text) {
            val code = ch.code
            when {
                code in 0x3040..0x309F || // Hiragana
                    code in 0x30A0..0x30FF || // Katakana
                    code in 0x31F0..0x31FF || // Katakana Phonetic Extensions
                    code in 0xFF65..0xFF9F || // Halfwidth Katakana
                    ch == '々' || ch == '〆' || ch == 'ヶ' -> {
                    hasKana = true
                }
                code in 0xAC00..0xD7A3 || // Hangul Syllables
                    code in 0x1100..0x11FF || // Hangul Jamo
                    code in 0x3130..0x318F -> { // Hangul Compatibility Jamo
                    hasHangul = true
                }
                code in 0x4E00..0x9FFF || // CJK Unified Ideographs
                    code in 0x3400..0x4DBF || // CJK Unified Ideographs Extension A
                    code in 0xF900..0xFAFF -> { // CJK Compatibility Ideographs
                    hasHan = true
                }
            }
        }

        return when {
            hasKana -> "ja"
            hasHan && !hasHangul -> "ja"
            else -> null
        }
    }

    fun applyScriptLocale(style: TextStyle, text: String): TextStyle {
        val tag = detectScriptLanguageTag(text) ?: return style
        return if (tag == "ja") style.copy(localeList = jaLocaleList) else style.copy(localeList = LocaleList(tag))
    }
}

fun TextStyle.withScriptLocale(text: String): TextStyle =
    CustomScriptLocale.applyScriptLocale(this, text)
