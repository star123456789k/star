package com.prism.music.custom

import org.json.JSONArray
import org.json.JSONObject

/**
 * Robust, string-literal-aware JSON extraction and recovery helpers for LLM outputs.
 *
 * Handles:
 * - Markdown code fences (```json ... ```) and surrounding conversational prose.
 * - Braces/brackets appearing inside JSON string values (escaped quotes aware).
 * - Trailing commas before `}` or `]` (common LLM slip-up).
 * - Truncated JSON responses (MAX_TOKENS cutoffs): automatically closes open strings,
 *   strips dangling partial keys/colons/commas, and balances open `[` / `{` so already-completed
 *   fields and sections can still be salvaged cleanly.
 */
object AiJsonUtils {

    private val leadingFenceRegex = Regex("^```(?:json|JSON)?\\s*")
    private val trailingFenceRegex = Regex("\\s*```\\s*$")

    fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.contains("```")) return trimmed
        val fenceStart = trimmed.indexOf("```")
        val afterStart = trimmed.substring(fenceStart)
        val withoutLead = afterStart.replaceFirst(leadingFenceRegex, "")
        val fenceEnd = withoutLead.lastIndexOf("```")
        return if (fenceEnd >= 0) {
            withoutLead.substring(0, fenceEnd).trim()
        } else {
            withoutLead.replaceFirst(trailingFenceRegex, "").trim()
        }
    }

    /**
     * Extracts the first balanced `{...}` or `[...]` block from [raw], respecting JSON strings
     * and escape sequences so braces/brackets inside translated text never break extraction.
     * If the JSON is truncated (unclosed at EOF), returns from the first [openChar] to the end
     * so downstream repair can close it.
     */
    fun extractBalancedJson(raw: String, openChar: Char, closeChar: Char): String? {
        val start = raw.indexOf(openChar)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until raw.length) {
            val ch = raw[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                openChar -> depth++
                closeChar -> {
                    depth--
                    if (depth == 0) {
                        return raw.substring(start, i + 1)
                    }
                }
            }
        }
        // Unclosed (likely truncated due to MAX_TOKENS) — return suffix from start for recovery.
        return raw.substring(start)
    }

    /**
     * Removes trailing commas immediately before `}` or `]` outside of JSON string literals.
     */
    fun removeTrailingCommas(json: String): String {
        val sb = StringBuilder(json.length)
        var inString = false
        var escaped = false
        var i = 0
        while (i < json.length) {
            val ch = json[i]
            if (inString) {
                sb.append(ch)
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                i++
                continue
            }
            if (ch == '"') {
                inString = true
                sb.append(ch)
                i++
                continue
            }
            if (ch == ',') {
                var j = i + 1
                while (j < json.length && json[j].isWhitespace()) j++
                if (j < json.length && (json[j] == '}' || json[j] == ']')) {
                    // Skip the trailing comma
                    i++
                    continue
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    /**
     * Repairs a truncated JSON object or array by closing any open string literal,
     * trimming dangling incomplete key/colon/comma tokens, and appending missing `]` / `}`.
     */
    fun repairTruncatedJson(fragment: String): String {
        val cleaned = removeTrailingCommas(fragment.trim())
        if (cleaned.isEmpty()) return cleaned

        val stack = ArrayList<Char>(16)
        var inString = false
        var escaped = false

        for (i in cleaned.indices) {
            val ch = cleaned[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> stack.add('}')
                '[' -> stack.add(']')
                '}', ']' -> if (stack.isNotEmpty() && stack.last() == ch) {
                    stack.removeAt(stack.lastIndex)
                }
            }
        }

        if (!inString && stack.isEmpty()) return cleaned

        var repaired = cleaned
        if (inString) {
            // Strip trailing lone backslash before closing quote
            if (escaped && repaired.endsWith("\\")) {
                repaired = repaired.dropLast(1)
            }
            repaired += "\""
        }

        // Remove dangling trailing punctuation or incomplete object key-without-value.
        repaired = repaired.trimEnd()
        // Case 1: ends with a dangling comma, e.g. `{"a": 1,`
        while (repaired.endsWith(",")) {
            repaired = repaired.dropLast(1).trimEnd()
        }
        // Case 2: ends with a colon (key present, value missing), e.g. `{"a": 1, "b":`
        if (repaired.endsWith(":")) {
            repaired += " null"
        } else if (stack.lastOrNull() == '}') {
            // Case 3: inside an object, ends with an orphan key string `"partialKey"` right after `{` or `,`
            val orphanKeyMatch = Regex("([,{])\\s*\"(?:[^\"\\\\]|\\\\.)*\"\\s*$").find(repaired)
            if (orphanKeyMatch != null) {
                val sep = orphanKeyMatch.groupValues[1]
                val prefix = repaired.substring(0, orphanKeyMatch.range.first)
                repaired = if (sep == "{") "$prefix{" else prefix
            }
        }

        // Strip any newly exposed trailing comma before closing containers
        repaired = removeTrailingCommas(repaired).trimEnd()
        while (repaired.endsWith(",")) {
            repaired = repaired.dropLast(1).trimEnd()
        }

        val sb = StringBuilder(repaired.length + stack.size)
        sb.append(repaired)
        for (i in stack.lastIndex downTo 0) {
            sb.append(stack[i])
        }
        return sb.toString()
    }

    /**
     * Parses a [JSONObject] robustly from raw LLM output, handling markdown fences,
     * surrounding prose, trailing commas, and truncated MAX_TOKENS responses.
     */
    fun parseJsonObjectRobust(raw: String): JSONObject? {
        val unfenced = stripCodeFences(raw)
        if (unfenced.isBlank()) return null

        // 1. Direct parse
        runCatching { JSONObject(unfenced) }.getOrNull()?.let { return it }

        // 2. Balanced extraction
        val extracted = extractBalancedJson(unfenced, '{', '}') ?: return null
        runCatching { JSONObject(extracted) }.getOrNull()?.let { return it }

        // 3. Trailing-comma removal
        val noTrailing = removeTrailingCommas(extracted)
        runCatching { JSONObject(noTrailing) }.getOrNull()?.let { return it }

        // 4. Truncated JSON auto-repair (salvages completed fields/sections)
        val repaired = repairTruncatedJson(noTrailing)
        runCatching { JSONObject(repaired) }.getOrNull()?.let { return it }

        // 5. Progressive truncation fallback: trim back to last comma/brace boundary if mid-token broke
        var cursor = noTrailing.length
        repeat(6) {
            val cut = maxOf(
                noTrailing.lastIndexOf(',', cursor - 1),
                noTrailing.lastIndexOf('}', cursor - 1),
                noTrailing.lastIndexOf(']', cursor - 1),
            )
            if (cut <= 0) return@repeat
            val candidate = repairTruncatedJson(noTrailing.substring(0, cut + 1))
            runCatching { JSONObject(candidate) }.getOrNull()?.let { return it }
            cursor = cut
        }
        return null
    }

    /**
     * Parses a [JSONArray] robustly from raw LLM output, handling markdown fences,
     * surrounding prose, trailing commas, and truncated MAX_TOKENS responses.
     */
    fun parseJsonArrayRobust(raw: String): JSONArray? {
        val unfenced = stripCodeFences(raw)
        if (unfenced.isBlank()) return null

        runCatching { JSONArray(unfenced) }.getOrNull()?.let { return it }

        val extracted = extractBalancedJson(unfenced, '[', ']') ?: return null
        runCatching { JSONArray(extracted) }.getOrNull()?.let { return it }

        val noTrailing = removeTrailingCommas(extracted)
        runCatching { JSONArray(noTrailing) }.getOrNull()?.let { return it }

        val repaired = repairTruncatedJson(noTrailing)
        runCatching { JSONArray(repaired) }.getOrNull()?.let { return it }

        var cursor = noTrailing.length
        repeat(6) {
            val cut = maxOf(
                noTrailing.lastIndexOf(',', cursor - 1),
                noTrailing.lastIndexOf('}', cursor - 1),
            )
            if (cut <= 0) return@repeat
            val candidate = repairTruncatedJson(noTrailing.substring(0, cut + 1))
            runCatching { JSONArray(candidate) }.getOrNull()?.let { return it }
            cursor = cut
        }
        return null
    }
}
