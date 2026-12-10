package com.prism.music

import com.prism.music.custom.CustomAppleMusicCharts
import com.prism.music.custom.CustomScriptLocale
import com.prism.music.custom.CustomTitleTranslator
import com.prism.music.custom.EmotionArcPoint
import com.prism.music.custom.LyricSectionAnalysis
import com.prism.music.custom.SongAnalysisResult
import com.prism.music.custom.computeEffectiveHapticDelayMs
import com.prism.music.custom.parseCommentLikesCount
import com.prism.music.ui.screens.cleanRecentArtistSubtitle
import com.prism.music.ui.screens.genreBarFraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondReviewUpgradesTest {

    @Test
    fun songAnalysis_resolvedEmotionArcUsesUnifiedSectionsAndFallsBackToLegacyV2() {
        val unified = SongAnalysisResult(
            oneLineSummary = "감정이 서서히 고조되는 곡",
            moodKeywords = listOf("여운"),
            backgroundAndTheme = "테마",
            emotionArc = listOf(
                EmotionArcPoint("구버전 도입", "잔잔함", 1),
                EmotionArcPoint("구버전 절정", "폭발", 5),
            ),
            sections = listOf(
                LyricSectionAnalysis(
                    sectionTitle = "도입부",
                    lyricExcerpt = "조용히 시작해",
                    emotionTag = "담담함",
                    interpretation = "해석1",
                    phase = "도입",
                    intensity = 2,
                ),
                LyricSectionAnalysis(
                    sectionTitle = "후렴",
                    lyricExcerpt = "터져 나오는 마음",
                    emotionTag = "고조",
                    interpretation = "해석2",
                    phase = "절정",
                    intensity = 5,
                ),
                LyricSectionAnalysis(
                    sectionTitle = "아웃트로",
                    lyricExcerpt = "남겨진 숨결",
                    emotionTag = "여운",
                    interpretation = "해석3",
                    phase = "여운",
                    intensity = 3,
                ),
            ),
        )

        val resolved = unified.resolvedEmotionArc()
        assertEquals(3, resolved.size)
        assertEquals("도입", resolved[0].stage)
        assertEquals(2, resolved[0].intensity)
        assertEquals("절정", resolved[1].stage)
        assertEquals(5, resolved[1].intensity)
        assertEquals("여운", resolved[2].stage)
        assertEquals(3, resolved[2].intensity)

        // Legacy v2 cache (no per-section intensity) falls back cleanly to emotionArc
        val legacy = SongAnalysisResult(
            oneLineSummary = "구버전",
            moodKeywords = emptyList(),
            backgroundAndTheme = "테마",
            emotionArc = listOf(
                EmotionArcPoint("기", "차분함", 2),
                EmotionArcPoint("전", "격정", 5),
            ),
            sections = listOf(
                LyricSectionAnalysis("1절", "가사1", interpretation = "해석1", intensity = 0),
                LyricSectionAnalysis("후렴", "가사2", interpretation = "해석2", intensity = 0),
            ),
        )
        val legacyResolved = legacy.resolvedEmotionArc()
        assertEquals(2, legacyResolved.size)
        assertEquals("기", legacyResolved[0].stage)
        assertEquals("전", legacyResolved[1].stage)
    }

    @Test
    fun customScriptLocale_tagsJapaneseKanjiAndKanaWhileLeavingKoreanAndLatinUntagged() {
        assertEquals("ja", CustomScriptLocale.detectScriptLanguageTag("不法侵入"))
        assertEquals("ja", CustomScriptLocale.detectScriptLanguageTag("彷徨い酔い温度"))
        assertEquals("ja", CustomScriptLocale.detectScriptLanguageTag("ミラーチューン"))
        assertEquals("ja", CustomScriptLocale.detectScriptLanguageTag("不法侵入 - Intrusion"))

        assertNull(CustomScriptLocale.detectScriptLanguageTag("밤양갱"))
        assertNull(CustomScriptLocale.detectScriptLanguageTag("Heavy Serenade"))
        assertNull(CustomScriptLocale.detectScriptLanguageTag("사랑의 불시착 (愛)"))
        assertNull(CustomScriptLocale.detectScriptLanguageTag(""))
    }

    @Test
    fun searchAndReplayHelpers_cleanArtistPrefixAndLiftSmallGenreBars() {
        assertEquals("구독자 120만명", cleanRecentArtistSubtitle("Artist • 구독자 120만명"))
        assertEquals("구독자 85만명", cleanRecentArtistSubtitle("아티스트 • 구독자 85만명"))
        assertEquals("구독자 12만명", cleanRecentArtistSubtitle("아티스트 · 구독자 12만명"))
        assertEquals("구독자 5만명", cleanRecentArtistSubtitle("구독자 5만명"))

        // Genre bar floor ensures <1% genres still render visibly while keeping ordering
        val tiny = genreBarFraction(ms = 1_000L, maxMs = 1_000_000L)
        val mid = genreBarFraction(ms = 250_000L, maxMs = 1_000_000L)
        val top = genreBarFraction(ms = 1_000_000L, maxMs = 1_000_000L)
        assertTrue("Tiny genre bar should be >= 0.08f, was $tiny", tiny >= 0.08f)
        assertTrue("Ordering must be preserved", tiny < mid && mid < top)
        assertEquals(1.0f, top, 0.001f)
    }

    @Test
    fun commentLikesParser_parsesPlainKoreanAndEnglishCompactCounts() {
        assertEquals(42L, parseCommentLikesCount("42"))
        assertEquals(1_234L, parseCommentLikesCount("1,234"))
        assertEquals(1_500L, parseCommentLikesCount("1.5천"))
        assertEquals(23_000L, parseCommentLikesCount("2.3만"))
        assertEquals(1_200_000L, parseCommentLikesCount("1.2M"))
        assertEquals(8_400L, parseCommentLikesCount("8.4K"))
        assertEquals(0L, parseCommentLikesCount(null))
        assertEquals(0L, parseCommentLikesCount(""))
    }

    @Test
    fun bluetoothHapticLatency_appliesAutoDelayOnlyWhenBtConnectedAndEnabled() {
        assertEquals(
            0,
            computeEffectiveHapticDelayMs(
                baseSyncMs = 0,
                isBluetoothConnected = false,
                btAutoEnabled = true,
                btDelayMs = 180,
            ),
        )
        assertEquals(
            180,
            computeEffectiveHapticDelayMs(
                baseSyncMs = 0,
                isBluetoothConnected = true,
                btAutoEnabled = true,
                btDelayMs = 180,
            ),
        )
        assertEquals(
            20,
            computeEffectiveHapticDelayMs(
                baseSyncMs = 20,
                isBluetoothConnected = true,
                btAutoEnabled = false,
                btDelayMs = 180,
            ),
        )
        // Clamps extreme values safely
        assertEquals(
            350,
            computeEffectiveHapticDelayMs(
                baseSyncMs = 0,
                isBluetoothConnected = true,
                btAutoEnabled = true,
                btDelayMs = 999,
            ),
        )
    }

    @Test
    fun titleTranslator_batchSettingsAndManualOverrideProtection() {
        assertEquals(280L, CustomTitleTranslator.LIST_BATCH_DELAY_MS)
        assertEquals(20, CustomTitleTranslator.LIST_BATCH_MAX_SIZE)
        assertTrue(CustomTitleTranslator.shouldPreserveManualOverride(hasManual = true, clearManual = false))
        assertFalse(CustomTitleTranslator.shouldPreserveManualOverride(hasManual = true, clearManual = true))
        assertFalse(CustomTitleTranslator.shouldPreserveManualOverride(hasManual = false, clearManual = false))
    }

    @Test
    fun appleMusicMatcher_prefersOfficialAudioOverCoverKaraokeLiveAndAllowsExplicitVariants() {
        val official = CustomAppleMusicCharts.scoreYouTubeMatchCandidate(
            targetTitle = "Supernova",
            targetArtist = "aespa",
            targetDurationSec = 179,
            candidateTitle = "Supernova",
            candidateArtist = "aespa - Topic",
            candidateDurationSec = 179,
            candidateIsVideo = false,
            candidateHasAlbum = true,
            candidatePlays = 50_000_000L,
            rankIndex = 1,
        )
        val cover = CustomAppleMusicCharts.scoreYouTubeMatchCandidate(
            targetTitle = "Supernova",
            targetArtist = "aespa",
            targetDurationSec = 179,
            candidateTitle = "Supernova (Piano Cover)",
            candidateArtist = "aespa Piano Cover",
            candidateDurationSec = 180,
            candidateIsVideo = true,
            candidateHasAlbum = false,
            rankIndex = 0,
        )
        val nightcoreWrongDuration = CustomAppleMusicCharts.scoreYouTubeMatchCandidate(
            targetTitle = "Supernova",
            targetArtist = "aespa",
            targetDurationSec = 179,
            candidateTitle = "Supernova (Sped Up / Nightcore)",
            candidateArtist = "aespa",
            candidateDurationSec = 135,
            candidateIsVideo = true,
            rankIndex = 0,
        )
        assertTrue("Official Topic audio ($official) must beat cover ($cover)", official > cover + 60)
        assertTrue("Official Topic audio ($official) must beat nightcore ($nightcoreWrongDuration)", official > nightcoreWrongDuration + 80)

        // When target explicitly asks for Live version, Live candidate should outscore non-live
        val liveMatch = CustomAppleMusicCharts.scoreYouTubeMatchCandidate(
            targetTitle = "Supernova (Live)",
            targetArtist = "aespa",
            targetDurationSec = 205,
            candidateTitle = "Supernova (Live)",
            candidateArtist = "aespa",
            candidateDurationSec = 204,
            candidateIsVideo = false,
            candidateHasAlbum = true,
            rankIndex = 0,
        )
        val studioWhenLiveRequested = CustomAppleMusicCharts.scoreYouTubeMatchCandidate(
            targetTitle = "Supernova (Live)",
            targetArtist = "aespa",
            targetDurationSec = 205,
            candidateTitle = "Supernova",
            candidateArtist = "aespa",
            candidateDurationSec = 179,
            candidateIsVideo = false,
            candidateHasAlbum = true,
            rankIndex = 0,
        )
        assertTrue("Live match ($liveMatch) should beat studio ($studioWhenLiveRequested) when target is Live", liveMatch > studioWhenLiveRequested)

        // Normal word containing 'live' substring ('Alive') must NOT be falsely penalized
        val aliveSong = CustomAppleMusicCharts.scoreYouTubeMatchCandidate(
            targetTitle = "Stay Alive",
            targetArtist = "Jung Kook",
            targetDurationSec = 210,
            candidateTitle = "Stay Alive",
            candidateArtist = "Jung Kook",
            candidateDurationSec = 210,
            candidateIsVideo = false,
            candidateHasAlbum = true,
        )
        assertTrue("Normal word 'Alive' should keep high score, was $aliveSong", aliveSong >= 160)
    }

    @Test
    fun commentsSort_unpinsTopCommentInNewestModeAndSortsLocalFallbackAccurately() {
        assertEquals(0L, com.prism.music.custom.parseCommentAgeMinutes("방금 전"))
        assertEquals(5L, com.prism.music.custom.parseCommentAgeMinutes("5분 전"))
        assertEquals(120L, com.prism.music.custom.parseCommentAgeMinutes("2 hours ago"))
        assertEquals(1_440L, com.prism.music.custom.parseCommentAgeMinutes("1日前"))
        assertEquals(525_600L, com.prism.music.custom.parseCommentAgeMinutes("1년 전"))

        val pinnedOld = com.prism.music.custom.YouTubeComment(
            id = "c0",
            authorName = "Creator",
            authorAvatarUrl = null,
            text = "고정 공지",
            publishedTime = "1년 전",
            likeCount = "500",
            replyCountText = null,
            isPinned = true,
        )
        val newest = com.prism.music.custom.YouTubeComment(
            id = "c1",
            authorName = "ListenerA",
            authorAvatarUrl = null,
            text = "방금 들었어요",
            publishedTime = "3분 전",
            likeCount = "2",
            replyCountText = null,
        )
        val popular = com.prism.music.custom.YouTubeComment(
            id = "c2",
            authorName = "ListenerB",
            authorAvatarUrl = null,
            text = "명곡입니다",
            publishedTime = "2주 전",
            likeCount = "1.2만",
            replyCountText = null,
        )

        // Server Newest response with YouTube's sticky pinned comment at index 0 -> unpinned to chronological slot
        val serverNewest = com.prism.music.custom.reorderCommentsForSort(
            comments = listOf(pinnedOld, newest, popular),
            isNewestMode = true,
            fromServerSort = true,
        )
        assertEquals("c1", serverNewest.first().id)
        assertEquals("c0", serverNewest.last().id)

        // Even when isPinned flag wasn't detected by YouTube schema, old comment before 3-min-old comment gets unpinned
        val undetectedPinned = pinnedOld.copy(isPinned = false)
        val serverNewestFallback = com.prism.music.custom.reorderCommentsForSort(
            comments = listOf(undetectedPinned, newest, popular),
            isNewestMode = true,
            fromServerSort = true,
        )
        assertEquals("c1", serverNewestFallback.first().id)

        // Local fallback: Top sorts strictly by likes, Newest sorts strictly by recency
        val localTop = com.prism.music.custom.reorderCommentsForSort(
            comments = listOf(pinnedOld, newest, popular),
            isNewestMode = false,
            fromServerSort = false,
        )
        assertEquals("c2", localTop.first().id)

        val localNewest = com.prism.music.custom.reorderCommentsForSort(
            comments = listOf(pinnedOld, newest, popular),
            isNewestMode = true,
            fromServerSort = false,
        )
        assertEquals("c1", localNewest.first().id)

        // Optical backdrop blur radius stays in the 28..40dp sweet spot
        assertTrue(com.prism.music.custom.CustomLiquidGlass.MODAL_BACKDROP_BLUR_DP in 28f..40f)
    }
}
