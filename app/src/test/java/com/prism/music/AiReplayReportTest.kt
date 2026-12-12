package com.prism.music

import com.prism.music.custom.AiReplayReportEngine
import com.prism.music.data.db.AlbumPlays
import com.prism.music.data.db.ArtistPlays
import com.prism.music.data.db.DayTotal
import com.prism.music.data.db.HourTotal
import com.prism.music.data.db.SongPlays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiReplayReportTest {

    private fun sampleSongs() = listOf(
        SongPlays("s1", 18, 60L * 60_000L, "밤편지", "아이유", null, "Palette", 253, "a1", "아이유"),
        SongPlays("s2", 12, 40L * 60_000L, "사건의 지평선", "윤하", null, "END THEORY", 300, "a2", "윤하"),
        SongPlays("s3", 10, 20L * 60_000L, "Ditto", "NewJeans", null, "OMG", 185, "a3", "NewJeans"),
    )

    private fun sampleArtists() = listOf(
        ArtistPlays("아이유", 18, 60L * 60_000L, null, "a1"),
        ArtistPlays("윤하", 12, 40L * 60_000L, null, "a2"),
        ArtistPlays("NewJeans", 10, 20L * 60_000L, null, "a3"),
    )

    @Test
    fun digestAggregatesRealHabitsAndSignalsAccurately() {
        val hours = listOf(
            HourTotal(weekday = 4, hour = 23, ms = 45L * 60_000L, plays = 14), // 금요일 밤 11시
            HourTotal(weekday = 5, hour = 1, ms = 35L * 60_000L, plays = 11),  // 토요일 새벽 1시
            HourTotal(weekday = 6, hour = 14, ms = 25L * 60_000L, plays = 9),  // 일요일 오후 2시
            HourTotal(weekday = 0, hour = 8, ms = 15L * 60_000L, plays = 6),   // 월요일 오전 8시
        )
        val days = listOf(
            DayTotal("2026-11-01", 20L * 60_000L, 6),
            DayTotal("2026-11-02", 30L * 60_000L, 10),
            DayTotal("2026-11-03", 50L * 60_000L, 16),
            DayTotal("2026-11-05", 20L * 60_000L, 8),
        )
        val digest = AiReplayReportEngine.buildDigestFromInputs(
            periodKey = "MONTH",
            periodLabel = "이번 달",
            countedScopeKey = "prism",
            totalMs = 120L * 60_000L,
            plays = 40,
            songCount = 10,
            artistCount = 6,
            activeDays = 4,
            songs = sampleSongs(),
            artists = sampleArtists(),
            albums = listOf(AlbumPlays("Palette", "아이유", 18, 60L * 60_000L, 4, null)),
            hours = hours,
            days = days,
            prevTotalMs = 100L * 60_000L,
            newArtists = listOf(ArtistPlays("윤하", 12, 40L * 60_000L, null, "a2")),
            genres = listOf("K-Pop" to 80L * 60_000L, "Ballad" to 40L * 60_000L),
            moodWeights = mapOf("밤하늘" to 70L * 60_000L, "비" to 30L * 60_000L),
            cachedLyricKeywords = listOf("그리움", "잔잔함"),
            userTags = listOf("새벽감성"),
            avgBpm = 96,
            avgEnergyPct = 42,
            measuredTraitsCount = 5,
        )

        assertTrue(digest.hasEnoughData)
        assertEquals(30, digest.avgMinutesPerActiveDay)
        assertEquals(4.0f, digest.repeatIntensity, 0.01f)
        assertEquals(50, digest.topArtistSharePct)
        assertEquals(100, digest.top3ArtistsSharePct)
        assertEquals(23, digest.peakHour)
        assertEquals(4, digest.topWeekday)
        assertEquals(67, digest.nightSharePct)
        assertEquals(13, digest.morningSharePct)
        assertEquals(50, digest.weekendSharePct)
        assertEquals(3, digest.longestStreakDays)
        assertEquals("11월 3일", digest.biggestDayLabel)
        assertEquals(50, digest.biggestDayMinutes)
        assertEquals(20, digest.prevPeriodDeltaPct)
        assertEquals(1, digest.newArtistCount)
        assertEquals("윤하", digest.topNewArtist)
        assertEquals("밤하늘", digest.topMoods.first().first)
        assertEquals(70, digest.topMoods.first().second)

        val prompt = AiReplayReportEngine.buildCompactPrompt(digest)
        assertTrue(prompt.contains("기간: 이번 달"))
        assertTrue(prompt.contains("직전 동기간 대비 감상 시간 변화: +20%"))
        assertTrue(prompt.contains("로컬 캐시 무드 분위기 비중: 밤하늘 70%, 비 30%"))
        assertTrue(prompt.contains("가사 해석 캐시 정서 키워드: 그리움, 잔잔함"))
        assertTrue(prompt.contains("사용자 직접 태그: 새벽감성"))
        assertTrue(prompt.contains("평균 BPM 96"))
    }

    @Test
    fun digestOmitsMissingOptionalSignalsAndChecksMinimumDataThreshold() {
        val lowData = AiReplayReportEngine.buildDigestFromInputs(
            periodKey = "TODAY",
            periodLabel = "오늘",
            countedScopeKey = "prism",
            totalMs = 3L * 60_000L,
            plays = 3,
            songCount = 2,
            artistCount = 1,
            activeDays = 1,
            songs = sampleSongs().take(1),
            artists = sampleArtists().take(1),
            albums = emptyList(),
            hours = emptyList(),
            days = emptyList(),
            prevTotalMs = null,
            newArtists = emptyList(),
            genres = emptyList(),
            moodWeights = emptyMap(),
            cachedLyricKeywords = emptyList(),
            userTags = emptyList(),
            avgBpm = null,
            avgEnergyPct = null,
            measuredTraitsCount = 0,
        )

        assertFalse(lowData.hasEnoughData)
        val prompt = AiReplayReportEngine.buildCompactPrompt(lowData)
        assertFalse(prompt.contains("로컬 캐시 장르"))
        assertFalse(prompt.contains("로컬 캐시 무드"))
        assertFalse(prompt.contains("가사 해석 캐시"))
        assertFalse(prompt.contains("사용자 직접 태그"))
        assertFalse(prompt.contains("측정된 음향 특성"))
    }

    @Test
    fun fingerprintIsDeterministicAndReflectsDataChanges() {
        fun make(plays: Int, totalMin: Long) = AiReplayReportEngine.buildDigestFromInputs(
            periodKey = "WEEK",
            periodLabel = "이번 주",
            countedScopeKey = "prism",
            totalMs = totalMin * 60_000L,
            plays = plays,
            songCount = 3,
            artistCount = 3,
            activeDays = 2,
            songs = sampleSongs(),
            artists = sampleArtists(),
            albums = emptyList(),
            hours = emptyList(),
            days = emptyList(),
            prevTotalMs = null,
            newArtists = emptyList(),
            genres = emptyList(),
            moodWeights = emptyMap(),
            cachedLyricKeywords = emptyList(),
            userTags = emptyList(),
            avgBpm = null,
            avgEnergyPct = null,
            measuredTraitsCount = 0,
        )

        val d1 = make(plays = 20, totalMin = 60)
        val d2 = make(plays = 20, totalMin = 60)
        val d3 = make(plays = 24, totalMin = 72)

        assertEquals(d1.dataFingerprint, d2.dataFingerprint)
        assertNotEquals(d1.dataFingerprint, d3.dataFingerprint)
    }

    @Test
    fun parseReportHandlesFencedJsonAndRejectsInvalidInput() {
        val raw = """
            ```json
            {
              "personaTitle": "밤 11시의 서정적 몰입가",
              "personaBadge": "심야 감성형",
              "headline": "이번 달은 아이유의 밤편지와 함께 깊은 밤 시간을 채우셨네요.",
              "listeningRhythmInsight": "밤 11시 전후로 감상이 집중되었고 3일 연속 음악과 함께했습니다.",
              "tasteAndMoodInsight": "밤하늘 무드와 K-Pop 발라드 중심의 잔잔한 취향이 뚜렷합니다.",
              "highlightMoments": [
                "11월 3일 하루에만 50분 동안 집중 감상했어요.",
                "아이유가 전체 감상 시간의 절반을 차지했습니다."
              ],
              "keywords": ["#밤하늘", "심야감성", "서정적"],
              "closingNote": "다음 주에도 잔잔한 밤 플레이리스트가 이어질 것 같네요."
            }
            ```
        """.trimIndent()

        val parsed = AiReplayReportEngine.parseReport(
            raw = raw,
            modelLabel = "Gemini · gemini-2.5-flash",
            periodKey = "MONTH",
            dataFingerprint = "abc123",
            now = 1_700_000_000_000L,
        )

        assertNotNull(parsed)
        assertEquals("밤 11시의 서정적 몰입가", parsed!!.personaTitle)
        assertEquals("심야 감성형", parsed.personaBadge)
        assertEquals(2, parsed.highlightMoments.size)
        assertEquals(listOf("밤하늘", "심야감성", "서정적"), parsed.keywords)
        assertEquals("abc123", parsed.dataFingerprint)

        assertNull(AiReplayReportEngine.parseReport("not json at all", "Gemini", "MONTH", "abc123"))
        assertNull(AiReplayReportEngine.parseReport("{}", "Gemini", "MONTH", "abc123"))
    }
}
