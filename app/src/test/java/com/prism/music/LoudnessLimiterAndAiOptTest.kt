package com.prism.music

import com.prism.music.custom.AiJsonUtils
import com.prism.music.custom.AiLyricsTranslator
import com.prism.music.custom.AiSongAnalyzer
import com.prism.music.custom.CustomMoodEffects
import com.prism.music.custom.CustomTranslationManager
import com.prism.music.custom.YouTubeComment
import com.prism.music.playback.NormalizerProcessor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class LoudnessLimiterAndAiOptTest {

    // ---- 1. DSP Lookahead True-Peak Soft-Knee Limiter Tests ----

    @Test
    fun lookaheadLimiter_boostedLoudSineNeverClipsAndSettlesAtCeiling() {
        val sampleRate = 48_000
        val limiter = NormalizerProcessor.LookaheadLimiter()
        limiter.configure(sampleRate, 2)

        val boostGain = 4.0f // +12 dB boost applied to 0.9 amp signal -> peaks at 3.6 linear!
        val freq = 1000.0
        var overallMax = 0f
        var steadyStateMax = 0f

        for (i in 0 until sampleRate / 4) { // 250 ms
            val s = (0.9f * sin(2.0 * PI * freq * i / sampleRate)).toFloat() * boostGain
            limiter.processStereo(s, s)
            val peak = maxOf(abs(limiter.outL), abs(limiter.outR))
            if (peak > overallMax) overallMax = peak
            if (i >= sampleRate / 10 && peak > steadyStateMax) steadyStateMax = peak
        }

        // Mathematically impossible to hard-clip (>= 1.0f); strictly bounded by soft safety ceiling (~0.955)
        assertTrue("Expected zero clipping (<= 0.955), got $overallMax", overallMax <= NormalizerProcessor.LookaheadLimiter.SOFT_MAX_LINEAR + 1e-4f)
        // Steady-state peaks settle right around -1.0 dBTP (0.89125)
        assertTrue("Expected steady-state <= 0.91, got $steadyStateMax", steadyStateMax <= 0.91f)
        assertTrue("Expected audible signal preserved (>= 0.80), got $steadyStateMax", steadyStateMax >= 0.80f)
    }

    @Test
    fun lookaheadLimiter_catchesSudden18dBStepTransientWithoutHardClip() {
        val sampleRate = 48_000
        val limiter = NormalizerProcessor.LookaheadLimiter()
        limiter.configure(sampleRate, 2)

        // 20 ms of silence followed by sudden +18 dB (8.0 linear) full-scale transient burst
        val silenceFrames = sampleRate / 50
        val burstFrames = sampleRate / 20
        var maxOut = 0f
        for (i in 0 until silenceFrames + burstFrames) {
            val x = if (i < silenceFrames) 0f else (8.0f * sin(2.0 * PI * 440.0 * i / sampleRate)).toFloat()
            limiter.processStereo(x, x)
            val p = maxOf(abs(limiter.outL), abs(limiter.outR))
            if (p > maxOut) maxOut = p
        }

        assertTrue("Sudden +18 dB step must never hard-clip, got $maxOut", maxOut <= NormalizerProcessor.LookaheadLimiter.SOFT_MAX_LINEAR + 1e-4f)
    }

    @Test
    fun lookaheadLimiter_quietSignalPassesCompletelyTransparent() {
        val sampleRate = 48_000
        val limiter = NormalizerProcessor.LookaheadLimiter()
        limiter.configure(sampleRate, 2)

        val amp = 0.35f // Well below -3 dBFS knee start (0.708)
        val total = limiter.lookaheadFrames + 1000
        val inputs = FloatArray(total) { i -> (amp * sin(2.0 * PI * 1000.0 * i / sampleRate)).toFloat() }
        var maxErr = 0f

        for (i in 0 until total) {
            limiter.processStereo(inputs[i], inputs[i])
            if (i >= limiter.lookaheadFrames) {
                val expected = inputs[i - limiter.lookaheadFrames]
                val err = abs(limiter.outL - expected)
                if (err > maxErr) maxErr = err
            }
        }

        assertTrue("Quiet signal below knee must pass 1:1 transparent, maxErr=$maxErr", maxErr < 1e-5f)
    }

    @Test
    fun lookaheadLimiter_catchesInterSamplePeaksAboveSamplePeak() {
        val sampleRate = 48_000
        val limiter = NormalizerProcessor.LookaheadLimiter()
        limiter.configure(sampleRate, 2)

        // 12 kHz wave at 48 kHz phase-shifted 45 deg: discrete samples are +/-0.88 (just under -1 dBTP),
        // but Catmull-Rom 4x inter-sample peak is ~1.10 (> 0 dBFS!). Limiter must attenuate it below sample peak.
        val sampleVal = 0.88f
        val pattern = floatArrayOf(sampleVal, sampleVal, -sampleVal, -sampleVal)
        var steadyMax = 0f
        for (i in 0 until 4000) {
            val x = pattern[i and 3]
            limiter.processStereo(x, x)
            if (i > 1500) {
                steadyMax = maxOf(steadyMax, abs(limiter.outL))
            }
        }
        assertTrue("Inter-sample peak detector should attenuate discrete 0.88 peak down, got $steadyMax", steadyMax < 0.84f)
    }

    // ---- 2. AI JSON Recovery & Optimization Tests ----

    @Test
    fun aiJsonUtils_parsesFencedTrailingCommaAndTruncatedJson() {
        val fencedWithTrailing = """
            Here is your analysis:
            ```json
            {
              "oneLineSummary": "밤하늘 아래 {별빛}을 노래하는 곡",
              "moodKeywords": ["밤하늘", "그리움",],
              "sections": [
                {
                  "sectionTitle": "1절",
                  "lyricExcerpt": "Under the stars",
                  "interpretation": "고요한 밤의 독백입니다.",
                },
              ],
            }
            ```
        """.trimIndent()

        val unfenced = AiJsonUtils.stripCodeFences(fencedWithTrailing)
        val extracted = AiJsonUtils.extractBalancedJson(unfenced, '{', '}')
        assertNotNull(extracted)
        val cleaned = AiJsonUtils.removeTrailingCommas(extracted!!)
        val parsed = Json.parseToJsonElement(cleaned).jsonObject
        assertEquals("밤하늘 아래 {별빛}을 노래하는 곡", parsed["oneLineSummary"]!!.jsonPrimitive.content)
        assertEquals(2, parsed["moodKeywords"]!!.jsonArray.size)
        assertEquals(1, parsed["sections"]!!.jsonArray.size)

        // Simulated MAX_TOKENS cutoff mid-second section: repairTruncatedJson must produce valid parseable JSON
        val truncated = """
            {"oneLineSummary":"요약 문장","moodKeywords":["설렘","여름"],"backgroundAndTheme":"전반적 해석입니다.","sections":[{"sectionTitle":"1절","lyricExcerpt":"Hello summer","interpretation":"여름의 시작을 알립니다."},{"sectionTitle":"후렴","lyricExcerpt":"Shine bright","interpretation":"절정 구간에서 감정이 폭발
        """.trimIndent()

        val repaired = AiJsonUtils.repairTruncatedJson(truncated)
        val salvagedObj = Json.parseToJsonElement(repaired).jsonObject
        assertEquals("요약 문장", salvagedObj["oneLineSummary"]!!.jsonPrimitive.content)
        val sections = salvagedObj["sections"]!!.jsonArray
        assertTrue("Expected salvaged sections, got ${sections.size}", sections.isNotEmpty())
        assertEquals("1절", sections[0].jsonObject["sectionTitle"]!!.jsonPrimitive.content)
    }

    @Test
    fun aiLyricsTranslator_deduplicatesChorusSkipsVocalizationsAndDetectsMultilingualLeaks() {
        val lines = listOf(
            0 to "Oh, oh, oh!",
            1 to "♪ ♪",
            2 to "Hold my hand tonight",
            3 to "We will run into the light",
            4 to "Hold my hand tonight", // repeated chorus
            5 to "  hold   my hand tonight ", // repeated with extra spacing/case
            6 to "La-la-la",
        )

        val groups = AiLyricsTranslator.deduplicateWantedLines(lines)
        assertEquals(2, groups.size)
        assertEquals("Hold my hand tonight", groups[0].text)
        assertEquals(listOf(2, 4, 5), groups[0].indices)
        assertEquals("We will run into the light", groups[1].text)
        assertEquals(listOf(3), groups[1].indices)

        // Multilingual leak detection into Korean
        assertTrue("Untranslated English leak should trigger repair", AiLyricsTranslator.needsTargetRepair("Never let me go", "Never let me go", "ko"))
        assertTrue("Untranslated Japanese Kana leak should trigger repair", AiLyricsTranslator.needsTargetRepair("君の名前を呼ぶ", "君の名前を呼ぶ", "ko"))
        assertTrue("Untranslated Cyrillic leak should trigger repair", AiLyricsTranslator.needsTargetRepair("Ночной город спит", "Ночной город спит", "ko"))
        assertFalse("Valid Korean translation should not trigger repair", AiLyricsTranslator.needsTargetRepair("Never let me go", "절대 나를 놓지 마", "ko"))
        assertFalse("Already Korean lyric should not trigger repair", AiLyricsTranslator.needsTargetRepair("밤하늘의 별을 따서", null, "ko"))
        assertFalse("Pure vocalization should not trigger repair", AiLyricsTranslator.needsTargetRepair("Oh, oh, oh", null, "ko"))
    }

    @Test
    fun aiSongAnalyzer_andMoodEffects_preserveIntroMidAndOutroOnLongSongs() {
        val longLyrics = (1..220).map { i -> "Lyric line number $i with vivid poetic imagery" }

        val analysisPrompt = AiSongAnalyzer.buildBalancedLyricsPrompt(longLyrics, maxLines = 150, maxChars = 6500)
        assertTrue("Intro line 1 must be present", analysisPrompt.contains("1. Lyric line number 1"))
        assertTrue("Mid/Bridge lines must be present", analysisPrompt.contains("110. Lyric line number 110"))
        assertTrue("Outro final line 220 must be present", analysisPrompt.contains("220. Lyric line number 220"))
        assertTrue("Omission marker should appear between sampled ranges", analysisPrompt.contains("중략"))

        val moodSample = CustomMoodEffects.sampleRepresentativeLyrics(longLyrics, maxLines = 56, maxChars = 1800)
        assertTrue("Mood sample must contain Intro", moodSample.contains("1. Lyric line number 1"))
        assertTrue("Mood sample must contain Outro", moodSample.contains("220. Lyric line number 220") || moodSample.contains("215. Lyric line number 215"))
    }

    @Test
    fun rankCommentsForSummary_suppressesNearDuplicateSpamWhileKeepingHighLikes() {
        val comments = listOf(
            YouTubeComment(id = "c1", authorName = "UserA", authorAvatarUrl = null, text = "2026년에도 이 명곡 듣고 있는 사람 손 들어주세요!", publishedTime = "1일 전", likeCount = "1.5만", replyCountText = null),
            YouTubeComment(id = "c2", authorName = "UserB", authorAvatarUrl = null, text = "2026년에도 이 명곡 듣고 있는 사람 손 들어주세요?", publishedTime = "2일 전", likeCount = "12", replyCountText = null),
            YouTubeComment(id = "c3", authorName = "UserC", authorAvatarUrl = null, text = "2026년에도 이 명곡 듣고 있는 사람 손들어주세요!!", publishedTime = "3일 전", likeCount = "8", replyCountText = null),
            YouTubeComment(id = "c4", authorName = "UserD", authorAvatarUrl = null, text = "2:14 브릿지 전조 구간에서 소름이 쫙 돋네요 보컬 미쳤다", publishedTime = "4일 전", likeCount = "3.2천", replyCountText = "답글 12개"),
            YouTubeComment(id = "c5", authorName = "Artist", authorAvatarUrl = null, text = "2026년에도 이 명곡 듣고 있는 사람 손 들어주세요!", publishedTime = "5일 전", likeCount = "500", replyCountText = null, isArtist = true),
        )

        val sim = CustomTranslationManager.bigramJaccardSimilarity(comments[0].text, comments[2].text)
        assertTrue("Expected high bigram similarity >= 0.72, got $sim", sim >= 0.72)

        val ranked = CustomTranslationManager.rankCommentsForSummary(comments, maxCount = 10)
        val ids = ranked.map { it.id }
        assertTrue("Highest-liked meme version should be kept", "c1" in ids)
        assertTrue("Distinct musical review should be kept", "c4" in ids)
        assertFalse("Low-like near-duplicate c2 should be suppressed", "c2" in ids)
        assertFalse("Low-like near-duplicate c3 should be suppressed", "c3" in ids)
    }
}
