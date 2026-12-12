package com.prism.music

import com.prism.music.custom.EmotionIntensityCurve
import com.prism.music.custom.EmotionIntensityTracker
import com.prism.music.custom.LyricSectionAnalysis
import com.prism.music.custom.SongAnalysisResult
import com.prism.music.data.lyrics.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EmotionIntensityTrackerTest {

    private fun sampleLyrics(): List<LyricLine> = listOf(
        LyricLine(timeMs = 10_000L, text = "Quiet dawn outside my window", endMs = 18_000L),
        LyricLine(timeMs = 20_000L, text = "Soft footsteps in the hallway", endMs = 30_000L),
        LyricLine(timeMs = 42_000L, text = "Heartbeats racing faster now", endMs = 55_000L),
        LyricLine(timeMs = 60_000L, text = "Rising higher into the sky", endMs = 74_000L),
        LyricLine(timeMs = 80_000L, text = "Exploding light across the night", endMs = 95_000L),
        LyricLine(timeMs = 100_000L, text = "Singing out our final chorus", endMs = 122_000L),
        LyricLine(timeMs = 140_000L, text = "Fading echoes into silence", endMs = 165_000L),
    )

    private fun sampleAnalysis(): SongAnalysisResult = SongAnalysisResult(
        oneLineSummary = "고요한 새벽에서 폭발적인 절정을 거쳐 여운으로 마무리되는 서사",
        moodKeywords = listOf("새벽", "고조", "여운"),
        backgroundAndTheme = "감정의 기승전결을 그린 곡",
        sections = listOf(
            LyricSectionAnalysis(
                sectionTitle = "1절",
                phase = "도입",
                intensity = 1,
                startTimeSec = 10,
                endTimeSec = 40,
                emotionTag = "고요함",
                lyricExcerpt = "Quiet dawn outside my window",
                interpretation = "잔잔한 시작",
            ),
            LyricSectionAnalysis(
                sectionTitle = "프리코러스",
                phase = "전개",
                intensity = 3,
                startTimeSec = 42,
                endTimeSec = 78,
                emotionTag = "설렘",
                lyricExcerpt = "Heartbeats racing faster now",
                interpretation = "감정이 서서히 고조됨",
            ),
            LyricSectionAnalysis(
                sectionTitle = "후렴",
                phase = "절정",
                intensity = 5,
                startTimeSec = 80,
                endTimeSec = 135,
                emotionTag = "폭발",
                lyricExcerpt = "Exploding light across the night",
                interpretation = "클라이맥스 구간",
            ),
            LyricSectionAnalysis(
                sectionTitle = "아웃트로",
                phase = "여운",
                intensity = 2,
                startTimeSec = 140,
                endTimeSec = 175,
                emotionTag = "아련함",
                lyricExcerpt = "Fading echoes into silence",
                interpretation = "잔잔한 마무리",
            ),
        ),
    )

    @Test
    fun curveMatchesLyricTimelineSustainsClimaxAndTransitionsSmoothly() {
        val curve = EmotionIntensityCurve.fromAnalysis(
            analysis = sampleAnalysis(),
            lyricsLines = sampleLyrics(),
            songDurationMs = 185_000L,
        )
        assertNotNull(curve)
        curve!!

        val intro = curve.evaluate(12_000L)
        val build = curve.evaluate(60_000L)
        val chorusEarly = curve.evaluate(93_000L)
        val chorusLate = curve.evaluate(120_000L)
        val outro = curve.evaluate(178_000L)

        assertTrue("Intro should be calm (< 0.30), got $intro", intro < 0.30f)
        assertTrue("Build should rise above intro, got build=$build intro=$intro", build > intro + 0.15f)
        assertTrue("Chorus early should reach high climax (> 0.82), got $chorusEarly", chorusEarly > 0.82f)
        assertTrue("Chorus late should sustain climax (> 0.78), got $chorusLate", chorusLate > 0.78f)
        assertTrue("Outro should taper well below chorus, got outro=$outro chorus=$chorusLate", outro < chorusLate - 0.35f)

        // Verify continuous smooth progression across the entire track (no step jumps or out-of-range overshoot)
        var prev = curve.evaluate(0L)
        for (ms in 500L..185_000L step 500L) {
            val cur = curve.evaluate(ms)
            assertTrue("Intensity must stay in [0, 1], got $cur at $ms", cur in 0f..1f)
            assertTrue("Curve must not jump abruptly across 500ms (delta=${abs(cur - prev)} at $ms)", abs(cur - prev) < 0.12f)
            prev = cur
        }
    }

    @Test
    fun unanalyzedSongFallsBackCleanlyToNeutralMultipliers() {
        val emptyAnalysis = SongAnalysisResult(
            oneLineSummary = "",
            moodKeywords = emptyList(),
            backgroundAndTheme = "",
            sections = emptyList(),
        )
        assertNull(EmotionIntensityCurve.fromAnalysis(emptyAnalysis, sampleLyrics(), 180_000L))

        val tracker = EmotionIntensityTracker()
        tracker.updateCurve(null)
        repeat(60) {
            tracker.step(positionMs = it * 16L, dtSec = 1f / 60f, fallbackAudioEnergy = 0.7f)
        }
        assertEquals(0f, tracker.activeWeight, 1e-4f)
        assertEquals(1f, tracker.speedMultiplier(), 1e-4f)
        assertEquals(1f, tracker.densityMultiplier(), 1e-4f)
        assertEquals(1f, tracker.auraAmplitudeMultiplier(), 1e-4f)
        assertEquals(1f, tracker.glowLuminanceMultiplier(), 1e-4f)
    }

    @Test
    fun trackerSmoothsAbruptSeeksDeduplicatesSameFrameAndModulatesIntroVsClimax() {
        val curve = EmotionIntensityCurve.fromAnalysis(
            analysis = sampleAnalysis(),
            lyricsLines = sampleLyrics(),
            songDurationMs = 185_000L,
        )!!
        val tracker = EmotionIntensityTracker()
        tracker.updateCurve(curve)

        // Settle at calm intro
        var nanos = 1_000_000_000L
        repeat(180) {
            nanos += 16_666_667L
            tracker.stepAtFrame(nanos, positionMs = 12_000L, dtSec = 1f / 60f)
        }
        val introIntensity = tracker.smoothedIntensity
        val introSpeed = tracker.speedMultiplier()
        val introDensity = tracker.densityMultiplier()
        val introAmp = tracker.auraAmplitudeMultiplier()
        val introGlow = tracker.glowLuminanceMultiplier()

        assertTrue("Intro speed should be slower (< 0.85x), got $introSpeed", introSpeed < 0.85f)
        assertTrue("Intro density should be lighter (< 0.85x), got $introDensity", introDensity < 0.85f)
        assertTrue("Intro aura amp should be calmer (< 0.88x), got $introAmp", introAmp < 0.88f)
        assertTrue("Intro glow should be softer (< 0.88x), got $introGlow", introGlow < 0.88f)

        // Abrupt seek to climax -> single frame must NOT snap instantaneously
        nanos += 16_666_667L
        val afterOneFrame = tracker.stepAtFrame(nanos, positionMs = 105_000L, dtSec = 1f / 60f)
        assertTrue(
            "Single frame after seek should smooth gradually (intro=$introIntensity, after1=$afterOneFrame)",
            afterOneFrame > introIntensity && afterOneFrame < introIntensity + 0.15f,
        )

        // Calling stepAtFrame again on the SAME frame nanos must be a no-op
        val duplicateCall = tracker.stepAtFrame(nanos, positionMs = 105_000L, dtSec = 1f / 60f)
        assertEquals(afterOneFrame, duplicateCall, 1e-6f)

        // After settling in chorus/climax -> speed, density, aura amplitude, and glow should all surge
        repeat(180) {
            nanos += 16_666_667L
            tracker.stepAtFrame(nanos, positionMs = 105_000L, dtSec = 1f / 60f)
        }
        assertTrue("Climax speed should surge (> 1.35x), got ${tracker.speedMultiplier()}", tracker.speedMultiplier() > 1.35f)
        assertTrue("Climax density should surge (> 1.18x), got ${tracker.densityMultiplier()}", tracker.densityMultiplier() > 1.18f)
        assertTrue("Climax aura amp should surge (> 1.22x), got ${tracker.auraAmplitudeMultiplier()}", tracker.auraAmplitudeMultiplier() > 1.22f)
        assertTrue("Climax glow should surge (> 1.20x), got ${tracker.glowLuminanceMultiplier()}", tracker.glowLuminanceMultiplier() > 1.20f)
    }

    @Test
    fun instrumentalBreakDoesNotCutOffEmotionTimelineBeforeSongEnd() {
        // 35초짜리 중간 간주(01:15 ~ 01:50)와 반복 후렴이 있는 곡
        val lyricsWithRest = listOf(
            LyricLine(timeMs = 8_000L, text = "First quiet verse begins here", endMs = 24_000L),
            LyricLine(timeMs = 26_000L, text = "Soft winds move through the night", endMs = 42_000L),
            LyricLine(timeMs = 45_000L, text = "Hold on to the shining sky", endMs = 60_000L),
            LyricLine(timeMs = 62_000L, text = "We run into the light tonight", endMs = 75_000L),
            // 35초 간주/휴식 구간 (75s -> 110s)
            LyricLine(timeMs = 75_000L, text = "", isGap = true, endMs = 110_000L),
            LyricLine(timeMs = 110_000L, text = "After silence we rise again", endMs = 132_000L),
            LyricLine(timeMs = 135_000L, text = "Carrying the fire forward", endMs = 146_000L),
            LyricLine(timeMs = 148_000L, text = "Hold on to the shining sky", endMs = 166_000L),
            LyricLine(timeMs = 175_000L, text = "Soft echoes remain at dawn", endMs = 195_000L),
        )

        val breaks = com.prism.music.custom.AiSongAnalyzer.detectInstrumentalBreaks(lyricsWithRest)
        assertEquals("Should detect exactly one >=12s instrumental break", 1, breaks.size)
        assertEquals(75_000L to 110_000L, breaks.first())

        val analysis = SongAnalysisResult(
            oneLineSummary = "간주 이후에도 끝까지 이어지는 서사",
            moodKeywords = listOf("여운", "고조"),
            backgroundAndTheme = "긴 간주를 사이에 둔 구성",
            sections = listOf(
                LyricSectionAnalysis(
                    sectionTitle = "1절",
                    phase = "도입",
                    intensity = 2,
                    startTimeSec = 8,
                    endTimeSec = 42,
                    emotionTag = "고요함",
                    lyricExcerpt = "First quiet verse begins here",
                    interpretation = "도입부",
                ),
                LyricSectionAnalysis(
                    sectionTitle = "1절 후렴",
                    phase = "전개",
                    intensity = 4,
                    startTimeSec = 45,
                    endTimeSec = 75,
                    emotionTag = "고조",
                    lyricExcerpt = "Hold on to the shining sky",
                    interpretation = "첫 번째 후렴",
                ),
                LyricSectionAnalysis(
                    sectionTitle = "2절 브릿지",
                    phase = "전환",
                    intensity = 3,
                    startTimeSec = 110,
                    endTimeSec = 145,
                    emotionTag = "재도약",
                    lyricExcerpt = "After silence we rise again",
                    interpretation = "간주 이후 재전개",
                ),
                LyricSectionAnalysis(
                    sectionTitle = "최종 후렴 & 아웃트로",
                    phase = "절정",
                    intensity = 5,
                    startTimeSec = 148,
                    endTimeSec = 175, // 의도적으로 곡 끝(215초)보다 일찍 종료된 AI 응답 시뮬레이션
                    emotionTag = "벅참",
                    lyricExcerpt = "Hold on to the shining sky",
                    interpretation = "후반부 절정과 여운",
                ),
            ),
        )

        val durationMs = 215_000L
        val timeline = com.prism.music.custom.LyricSectionTimelineMatcher.match(
            analysis = analysis,
            lyricsLines = lyricsWithRest,
            songDurationMs = durationMs,
        )
        assertEquals(4, timeline.sections.size)
        // 마지막 구간은 AI endTimeSec이 일찍 끝나더라도 곡 전체 길이(durationMs)까지 이어져야 함
        assertEquals(durationMs, timeline.sections.last().endMs)
        // 간주 뒤 섹션도 역전 없이 순방향 배치
        assertTrue(timeline.sections[2].startMs >= 100_000L)
        assertTrue(timeline.sections[3].startMs >= 140_000L)

        val curve = EmotionIntensityCurve.fromAnalysis(analysis, lyricsWithRest, durationMs)
        assertNotNull(curve)
        curve!!
        assertEquals(durationMs, curve.knots.last().timeMs)
        val atEnd = curve.evaluate(durationMs)
        assertTrue("End intensity should stay valid in [0, 1], got $atEnd", atEnd in 0f..1f)
    }
}
