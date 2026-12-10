package com.prism.music

import com.prism.music.custom.CustomTranslationManager
import com.prism.music.custom.SponsorBlockCategory
import com.prism.music.custom.SponsorBlockManager
import com.prism.music.custom.SponsorSegment
import com.prism.music.custom.YouTubeComment
import com.prism.music.data.prefs.AudioQuality
import com.prism.music.data.stream.AudioPick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomFeaturesBatchTest {

    // ---- Comment Summary Ranking & Metric Parsing ----

    @Test
    fun parseCommentMetricCount_handlesKoreanEnglishJapaneseAndReplyStrings() {
        assertEquals(0L, CustomTranslationManager.parseCommentMetricCount(null))
        assertEquals(0L, CustomTranslationManager.parseCommentMetricCount(""))
        assertEquals(1234L, CustomTranslationManager.parseCommentMetricCount("1,234"))
        assertEquals(12_000L, CustomTranslationManager.parseCommentMetricCount("1.2만"))
        assertEquals(3_400L, CustomTranslationManager.parseCommentMetricCount("3.4천"))
        assertEquals(15_000L, CustomTranslationManager.parseCommentMetricCount("15K"))
        assertEquals(2_500_000L, CustomTranslationManager.parseCommentMetricCount("2.5M"))
        assertEquals(42L, CustomTranslationManager.parseCommentMetricCount("답글 42개"))
        assertEquals(10_000L, CustomTranslationManager.parseCommentMetricCount("1万"))
    }

    @Test
    fun rankCommentsForSummary_prioritizesHighLikesPinnedAndCreatorAndCapsAt100() {
        val list = mutableListOf<YouTubeComment>()
        // Low-engagement noise first
        for (i in 1..120) {
            list += YouTubeComment(
                id = "low_$i",
                authorName = "User$i",
                authorAvatarUrl = null,
                text = "일반 댓글 번호 $i 입니다 좋은 노래네요",
                publishedTime = "1일 전",
                likeCount = if (i % 10 == 0) "5" else "0",
                replyCountText = null,
            )
        }
        // High-like & pinned & creator comments at the end
        list += YouTubeComment(
            id = "top_likes",
            authorName = "TopFan",
            authorAvatarUrl = null,
            text = "2:15 후렴구 전조 부분에서 진짜 소름 돋아요",
            publishedTime = "2주 전",
            likeCount = "2.4만",
            replyCountText = "답글 180개",
        )
        list += YouTubeComment(
            id = "pinned_artist",
            authorName = "ArtistOfficial",
            authorAvatarUrl = null,
            text = "이번 앨범 들어주셔서 정말 감사합니다!",
            publishedTime = "1개월 전",
            likeCount = "8.5천",
            replyCountText = "답글 320개",
            isCreator = true,
            isArtist = true,
            isPinned = true,
        )
        // Duplicate text should be deduplicated
        list += YouTubeComment(
            id = "top_likes_dup",
            authorName = "Copycat",
            authorAvatarUrl = null,
            text = "2:15 후렴구 전조 부분에서 진짜 소름 돋아요",
            publishedTime = "1일 전",
            likeCount = "1",
            replyCountText = null,
        )

        val ranked = CustomTranslationManager.rankCommentsForSummary(list, maxCount = 100)
        assertEquals(100, ranked.size)
        val topTwoIds = ranked.take(2).map { it.id }.toSet()
        assertTrue("Pinned artist and 2.4만 like comment should be in top 2", "top_likes" in topTwoIds && "pinned_artist" in topTwoIds)
        assertFalse("Duplicate comment text should be filtered out", ranked.any { it.id == "top_likes_dup" })
    }

    // ---- DRC Detection & AudioPick Deprioritization ----

    @Test
    fun isDrcTrack_detectsAllDrcIndicators() {
        assertTrue(AudioPick.isDrcTrack(isDrcField = true))
        assertTrue(AudioPick.isDrcTrack(xtags = "acont=original:drc=1"))
        assertTrue(AudioPick.isDrcTrack(xtags = "drc%3D1"))
        assertTrue(AudioPick.isDrcTrack(audioTrackId = "en.4.drc"))
        assertTrue(AudioPick.isDrcTrack(urlOrCipher = "https://rr1.googlevideo.com/videoplayback?itag=251&xtags=drc%3D1"))
        assertTrue(AudioPick.isDrcTrack(urlOrCipher = "https://rr1.googlevideo.com/videoplayback?itag=140&drc=1"))

        assertFalse(AudioPick.isDrcTrack(xtags = "acont=original"))
        assertFalse(AudioPick.isDrcTrack(audioTrackId = "ko.4"))
        assertFalse(AudioPick.isDrcTrack(urlOrCipher = "https://rr1.googlevideo.com/videoplayback?itag=251&clen=4000000"))
    }

    @Test
    fun audioPick_deprioritizesDrcWhenEnabledAndFallsBackIfOnlyDrcExists() {
        val streams = listOf(
            AudioPick.Choice(mime = "audio/webm", codec = "opus", kbps = 140, original = true, drc = true),
            AudioPick.Choice(mime = "audio/webm", codec = "opus", kbps = 128, original = true, drc = false),
            AudioPick.Choice(mime = "audio/mp4", codec = "mp4a.40.2", kbps = 130, original = true, drc = false),
        )
        // With DRC disable OFF: higher bitrate DRC Opus (140 kbps) wins on HIGH
        assertEquals(0, AudioPick.pick(streams, AudioQuality.HIGH, preferNonDrc = false))
        // With DRC disable ON: non-DRC Opus (128 kbps, index 1) wins over DRC Opus (140 kbps, index 0)
        assertEquals(1, AudioPick.pick(streams, AudioQuality.HIGH, preferNonDrc = true))

        // Fallback when ONLY DRC tracks exist: still returns the best DRC stream rather than null
        val onlyDrc = listOf(
            AudioPick.Choice(mime = "audio/webm", codec = "opus", kbps = 128, original = true, drc = true),
            AudioPick.Choice(mime = "audio/mp4", codec = "mp4a.40.2", kbps = 128, original = true, drc = true),
        )
        assertEquals(0, AudioPick.pick(onlyDrc, AudioQuality.HIGH, preferNonDrc = true))
    }

    // ---- SponsorBlock Module ----

    @Test
    fun sponsorBlock_sha256PrefixAndUrlBuild() {
        // Known SHA-256 of "dQw4w9WgXcQ" starts with "9e16"
        val prefix = SponsorBlockManager.sha256Prefix("dQw4w9WgXcQ")
        assertEquals(4, prefix.length)
        assertTrue(prefix.all { it in '0'..'9' || it in 'a'..'f' })

        val url = SponsorBlockManager.buildSkipSegmentsUrl(
            "dQw4w9WgXcQ",
            listOf(SponsorBlockCategory.MUSIC_OFFTOPIC, SponsorBlockCategory.SPONSOR),
        )
        assertTrue(url.startsWith("https://sponsor.ajay.app/api/skipSegments/$prefix?"))
        assertTrue(url.contains("music_offtopic"))
        assertTrue(url.contains("sponsor"))
        assertTrue(url.contains("actionTypes="))
    }

    @Test
    fun sponsorBlock_parseAndSkipMatching() {
        val sampleResponse = """
            [
              {
                "videoID": "otherVideo",
                "segments": [
                  { "UUID": "u0", "segment": [0.0, 20.0], "category": "sponsor", "actionType": "skip" }
                ]
              },
              {
                "videoID": "targetVid12",
                "segments": [
                  { "UUID": "u_outro", "segment": [180.5, 205.0], "category": "music_offtopic", "actionType": "skip" },
                  { "UUID": "u_intro", "segment": [0.0, 12.4], "category": "intro", "actionType": "skip" },
                  { "UUID": "u_mute", "segment": [30.0, 40.0], "category": "sponsor", "actionType": "mute" },
                  { "UUID": "u_filler", "segment": [50.0, 65.0], "category": "filler", "actionType": "skip" },
                  { "UUID": "u_short", "segment": [70.0, 70.1], "category": "sponsor", "actionType": "skip" }
                ]
              }
            ]
        """.trimIndent()

        val segments = SponsorBlockManager.parseSkipSegmentsResponse(
            jsonText = sampleResponse,
            videoId = "targetVid12",
            allowedCategories = setOf(
                SponsorBlockCategory.MUSIC_OFFTOPIC,
                SponsorBlockCategory.INTRO,
                SponsorBlockCategory.SPONSOR,
            ),
        )
        assertEquals(2, segments.size)
        assertEquals("u_intro", segments[0].uuid)
        assertEquals(0L, segments[0].startMs)
        assertEquals(12_400L, segments[0].endMs)
        assertEquals("u_outro", segments[1].uuid)
        assertEquals(180_500L, segments[1].startMs)
        assertEquals(205_000L, segments[1].endMs)

        // Active segment detection inside intro
        val hit = SponsorBlockManager.findActiveSkipSegment(segments, positionMs = 3_000L, skippedUuids = emptySet())
        assertNotNull(hit)
        assertEquals("u_intro", hit?.uuid)

        // Already skipped UUID should not trigger again (user manually sought back)
        val alreadySkipped = SponsorBlockManager.findActiveSkipSegment(segments, positionMs = 3_000L, skippedUuids = setOf("u_intro"))
        assertNull(alreadySkipped)

        // Position near the very end of segment (within margin) should not re-trigger
        val nearEnd = SponsorBlockManager.findActiveSkipSegment(segments, positionMs = 12_200L, skippedUuids = emptySet())
        assertNull(nearEnd)

        // Position outside all segments returns null
        assertNull(SponsorBlockManager.findActiveSkipSegment(segments, positionMs = 60_000L, skippedUuids = emptySet()))
    }
}
