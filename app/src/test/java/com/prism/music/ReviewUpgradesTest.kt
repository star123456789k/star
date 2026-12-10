package com.prism.music

import com.prism.music.custom.AiSecretCipher
import com.prism.music.custom.AiSongAnalyzer
import com.prism.music.custom.CustomTitleTranslator
import com.prism.music.custom.ExpressionNoteCard
import com.prism.music.custom.LyricSectionAnalysis
import com.prism.music.custom.LyricSectionTimelineMatcher
import com.prism.music.custom.SongAnalysisResult
import com.prism.music.custom.centralReadabilityAttenuation
import com.prism.music.data.lyrics.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewUpgradesTest {

    @Test
    fun titleTranslator_detectsPureLatinTitlesAndStripsRedundantSubtitles() {
        assertTrue(CustomTitleTranslator.isPureLatinTitle("GO!"))
        assertTrue(CustomTitleTranslator.isPureLatinTitle("Heavy Serenade"))
        assertTrue(CustomTitleTranslator.isPureLatinTitle("MIRROR TUNE (Remix)"))
        assertFalse(CustomTitleTranslator.isPureLatinTitle("不法侵入 - Intrusion"))
        assertFalse(CustomTitleTranslator.isPureLatinTitle("夜に駆ける"))
        assertFalse(CustomTitleTranslator.isPureLatinTitle("밤양갱"))

        assertEquals(
            "不法侵入",
            CustomTitleTranslator.extractPrimaryTitleForTranslation("不法侵入 - Intrusion"),
        )
        assertEquals(
            "勘冴えて悔しいわ",
            CustomTitleTranslator.extractPrimaryTitleForTranslation("勘冴えて悔しいわ - Kan Saete Kuyashiiwa"),
        )
        assertEquals(
            "ミラーチューン",
            CustomTitleTranslator.extractPrimaryTitleForTranslation("ミラーチューン - MIRROR TUNE"),
        )
        assertEquals(
            "Heavy Serenade",
            CustomTitleTranslator.extractPrimaryTitleForTranslation("Heavy Serenade"),
        )

        assertEquals(
            "불법 침입",
            CustomTitleTranslator.cleanTranslatedTitle("不法侵入 - Intrusion", "불법 침입 - Intrusion"),
        )
        assertEquals(
            "미러 튠",
            CustomTitleTranslator.cleanTranslatedTitle("ミラーチューン - MIRROR TUNE", "미러 튠 - MIRROR TUNE"),
        )
    }

    @Test
    fun moodEffects_attenuatesCenterReadabilityZoneAndPreservesEdges() {
        val center = centralReadabilityAttenuation(0.50f, 0.60f)
        val corner = centralReadabilityAttenuation(0.05f, 0.05f)
        val topRight = centralReadabilityAttenuation(0.95f, 0.08f)

        assertTrue("Center should be softly attenuated, was $center", center in 0.20f..0.35f)
        assertEquals(1.0f, corner, 0.001f)
        assertEquals(1.0f, topRight, 0.001f)
    }

    @Test
    fun expressionNoteCard_displayReadingPrefersSplitFieldsWithLegacyFallback() {
        val newCard = ExpressionNoteCard(
            expression = "ミラーチューン",
            readingNative = "ミラーチューン",
            readingKo = "미러 튠",
            literalMeaning = "거울 조율",
            nuance = "타인의 시선에 자신을 맞추는 감각",
        )
        assertEquals("미러 튠 (ミラーチューン)", newCard.displayReading())

        val sameKoAndNative = ExpressionNoteCard(
            expression = "mirror",
            readingNative = "미러",
            readingKo = "미러",
        )
        assertEquals("미러", sameKoAndNative.displayReading())

        val legacyV2Card = ExpressionNoteCard(
            expression = "不法侵入",
            reading = "ふほうしんにゅう · 후호신뉴",
        )
        assertEquals("ふほうしんにゅう · 후호신뉴", legacyV2Card.displayReading())
    }

    @Test
    fun aiSongAnalyzer_formatsSyncedLyricsWithTimestampsAndOmitsForUnsynced() {
        val synced = listOf(
            LyricLine(timeMs = 12_000L, text = "ミラーチューン 響かせて"),
            LyricLine(timeMs = 34_000L, text = "夜の街を駆けていく"),
        )
        val formattedSynced = AiSongAnalyzer.formatLyricsLinesWithOptionalTimestamps(synced)
        assertEquals(listOf("[00:12] ミラーチューン 響かせて", "[00:34] 夜の街を駆けていく"), formattedSynced)

        val unsynced = listOf(
            LyricLine(timeMs = -1L, text = "First line"),
            LyricLine(timeMs = -1L, text = "Second line"),
        )
        val formattedUnsynced = AiSongAnalyzer.formatLyricsLinesWithOptionalTimestamps(unsynced)
        assertEquals(listOf("First line", "Second line"), formattedUnsynced)
    }

    @Test
    fun timelineMatcher_snapsAiStartAndEndSecondsWithoutSectionOverlap() {
        val lyrics = listOf(
            LyricLine(timeMs = 10_000L, text = "Line A intro start"),
            LyricLine(timeMs = 25_000L, text = "Line B verse continue"),
            LyricLine(timeMs = 42_000L, text = "Line C chorus burst"),
            LyricLine(timeMs = 68_000L, text = "Line D chorus end"),
            LyricLine(timeMs = 95_000L, text = "Line E bridge quiet"),
            LyricLine(timeMs = 130_000L, text = "Line F final outro"),
        )
        val analysis = SongAnalysisResult(
            oneLineSummary = "요약",
            moodKeywords = listOf("감성"),
            backgroundAndTheme = "테마",
            sections = listOf(
                LyricSectionAnalysis(
                    sectionTitle = "도입부",
                    lyricExcerpt = "non matching paraphrase intro",
                    interpretation = "도입 해석",
                    startTimeSec = 11,
                    endTimeSec = 40,
                ),
                LyricSectionAnalysis(
                    sectionTitle = "후렴",
                    lyricExcerpt = "Line C chorus burst",
                    interpretation = "후렴 해석",
                    startTimeSec = 42,
                    endTimeSec = 70,
                ),
                LyricSectionAnalysis(
                    sectionTitle = "브릿지",
                    lyricExcerpt = "Line E bridge quiet",
                    interpretation = "브릿지 해석",
                    startTimeSec = 95,
                    endTimeSec = 128,
                ),
            ),
        )

        val timeline = LyricSectionTimelineMatcher.match(
            analysis = analysis,
            lyricsLines = lyrics,
            songDurationMs = 150_000L,
        )

        assertTrue(timeline.hasSyncedLyrics)
        assertEquals(3, timeline.sections.size)
        // First section snaps via startTimeSec=11s -> 10_000L line
        assertEquals(10_000L, timeline.sections[0].startMs)
        assertTrue(timeline.sections[0].matched)
        // End of section 0 must never exceed start of section 1 (42_000L)
        assertTrue(timeline.sections[0].endMs <= timeline.sections[1].startMs)
        // Section 1 starts at 42_000L and snaps/clamps end near 68s–70s (well before 95s)
        assertEquals(42_000L, timeline.sections[1].startMs)
        assertTrue(timeline.sections[1].endMs in 68_000L..82_000L)
        // Section 2 starts at 95_000L
        assertEquals(95_000L, timeline.sections[2].startMs)
    }

    @Test
    fun aiSecretCipher_encryptsAndDecryptsRoundTripAndRejectsWrongKey() {
        val key = AiSecretCipher.generateTestKey()
        val wrongKey = AiSecretCipher.generateTestKey()
        val secret = "AIzaSyExampleKey1234567890_secret"

        val encrypted = AiSecretCipher.encryptWithKey(secret, key)
        assertTrue(AiSecretCipher.isEncrypted(encrypted))
        assertFalse(encrypted.contains(secret))

        val encryptedAgain = AiSecretCipher.encryptWithKey(secret, key)
        assertNotEquals("Fresh GCM IV should produce different ciphertext", encrypted, encryptedAgain)

        assertEquals(secret, AiSecretCipher.decryptWithKey(encrypted, key))

        val wrongKeyResult = runCatching { AiSecretCipher.decryptWithKey(encrypted, wrongKey) }
        assertTrue("Decryption with wrong key must fail", wrongKeyResult.isFailure)
    }
}
