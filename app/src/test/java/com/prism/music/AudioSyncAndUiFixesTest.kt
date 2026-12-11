package com.prism.music

import com.prism.music.custom.AudioSyncPresetStore
import com.prism.music.custom.CalibrationMetronomeEngine
import com.prism.music.custom.HapticDelayQueue
import com.prism.music.data.prefs.DeckPart
import com.prism.music.ui.player.deckSpacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 오디오 싱크 캘리브레이션, 기기별 자동 프리셋, 햅틱 지연 큐, 플레이어 덱 수직 앵커 고정 검증 테스트.
 */
class AudioSyncAndUiFixesTest {

    @Test
    fun calibrationDropsWarmupAndOutliersThenComputesMedian() {
        // 처음 2회 워밍업(120, 490) + 극단치(40, 480)를 제외하고 중앙값(340ms)을 산출해야 함
        val taps = listOf(120L, 490L, 40L, 336L, 340L, 344L, 338L, 480L)
        val result = AudioSyncPresetStore.computeCalibratedOffsetMs(taps)
        assertEquals(339, result)
    }

    @Test
    fun calibrationClampsToValidRange0To1200Ms() {
        assertEquals(0, AudioSyncPresetStore.clampOffsetMs(-150))
        assertEquals(340, AudioSyncPresetStore.clampOffsetMs(340))
        assertEquals(1200, AudioSyncPresetStore.clampOffsetMs(2400))
    }

    @Test
    fun calibrationHandlesZeroBoundaryAnticipationOnBuiltInSpeaker() {
        // 0ms 내장 스피커에서 사용자가 약간 빠르게 탭(488ms)하거나 약간 늦게 탭(12ms)하는 경우
        val taps = listOf(200L, 300L, 488L, 8L, 492L, 12L, 4L, 10L)
        val result = AudioSyncPresetStore.computeCalibratedOffsetMs(taps)
        assertTrue("Expected near-zero offset for built-in speaker taps, got $result", result in 0..15)
    }

    @Test
    fun applySyncedPositionNeverGoesNegative() {
        assertEquals(0L, AudioSyncPresetStore.applySyncedPosition(200L, 340))
        assertEquals(660L, AudioSyncPresetStore.applySyncedPosition(1000L, 340))
        assertEquals(1000L, AudioSyncPresetStore.applySyncedPosition(1000L, 0))
    }

    @Test
    fun resolveAndPrioritizeAudioOutputDevices() {
        val speaker = AudioSyncPresetStore.resolveDeviceInfo(AudioSyncPresetStore.TYPE_BUILTIN_SPEAKER, null)
        val wired = AudioSyncPresetStore.resolveDeviceInfo(AudioSyncPresetStore.TYPE_WIRED_HEADPHONES, null)
        val buds = AudioSyncPresetStore.resolveDeviceInfo(AudioSyncPresetStore.TYPE_BLUETOOTH_A2DP, "Galaxy Buds")

        assertEquals("내장 스피커", speaker.name)
        assertFalse(speaker.isWireless)
        assertEquals("유선 이어폰", wired.name)
        assertFalse(wired.isWireless)
        assertEquals("Galaxy Buds", buds.name)
        assertTrue(buds.isWireless)
        assertEquals("Galaxy Buds · 340ms", AudioSyncPresetStore.formatDeviceSummary(buds, 340))

        // 블루투스 A2DP > 유선 이어폰 > 내장 스피커 우선순위
        assertEquals(buds, AudioSyncPresetStore.selectPrimaryOutputDevice(listOf(speaker, wired, buds)))
        assertEquals(wired, AudioSyncPresetStore.selectPrimaryOutputDevice(listOf(speaker, wired)))
        assertEquals(speaker, AudioSyncPresetStore.selectPrimaryOutputDevice(listOf(speaker)))
    }

    @Test
    fun metronomeSynthesizes500MsSineBurstWithTrailingSilence() {
        val pcm = CalibrationMetronomeEngine.generate120BpmClickFrame()
        // 44.1kHz * 0.5s = 22,050 samples (120 BPM)
        assertEquals(22_050, pcm.size)
        val peakHead = pcm.take(1000).maxOf { kotlin.math.abs(it.toInt()) }
        val peakTail = pcm.drop(1500).maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("Expected audible sine burst in click head, peak=$peakHead", peakHead > 5000)
        assertEquals("Expected digital silence after click burst", 0, peakTail)
    }

    @Test
    fun hapticDelayQueueDelaysAndCancelsImmediatelyOnClear() {
        val queue = HapticDelayQueue()
        queue.enqueue(nowMs = 1000L, delayMs = 340L, bassImpact = 0.85f, subBassEnergy = 0.70f, level = 2)
        // 아직 340ms가 지나지 않아 트리거되지 않음
        assertNull(queue.pollDue(1339L))
        // 340ms 도달 시 정상 발화
        val due = queue.pollDue(1340L)
        assertNotNull(due)
        assertEquals(0.85f, due!!.bassImpact, 0.0001f)

        // 곡 변경·일시정지 시 clear() 호출하면 예약된 햅틱 즉시 취소
        queue.enqueue(nowMs = 2000L, delayMs = 340L, bassImpact = 0.90f, subBassEnergy = 0.80f, level = 2)
        queue.clear()
        assertEquals(0, queue.size)
        assertNull(queue.pollDue(5000L))
    }

    @Test
    fun deckSpacingAnchorsScrubberAndTransportWhenStripHidesForLyricsOrQueue() {
        val coverParts = listOf(DeckPart.STRIP, DeckPart.SCRUBBER, DeckPart.TRANSPORT, DeckPart.VOLUME, DeckPart.BUTTONS)
        val panelParts = listOf(DeckPart.SCRUBBER, DeckPart.TRANSPORT, DeckPart.VOLUME, DeckPart.BUTTONS)

        val coverSpacing = deckSpacing(coverParts, volumeShown = false, small = false, tight = false)
        val panelSpacing = deckSpacing(panelParts, volumeShown = false, small = false, tight = false)

        val coverScrubberIdx = coverSpacing.parts.indexOf(DeckPart.SCRUBBER)
        val coverTransportIdx = coverSpacing.parts.indexOf(DeckPart.TRANSPORT)
        val panelScrubberIdx = panelSpacing.parts.indexOf(DeckPart.SCRUBBER)
        val panelTransportIdx = panelSpacing.parts.indexOf(DeckPart.TRANSPORT)

        // 가사·대기열 패널이 열려 STRIP이 숨겨져도 SCRUBBER→TRANSPORT, TRANSPORT→BUTTONS 간격은 완전히 동일해야 함
        assertEquals(coverSpacing.gaps[coverScrubberIdx], panelSpacing.gaps[panelScrubberIdx])
        assertEquals(coverSpacing.gaps[coverTransportIdx], panelSpacing.gaps[panelTransportIdx])
        assertEquals(coverSpacing.below, panelSpacing.below)
    }

    @Test
    fun quickPickSubtitleFormatsTranslatedAndUntranslatedSongs() {
        assertEquals(
            "ZUTOMAYO · 미러 튠",
            com.prism.music.ui.components.formatQuickPickSubtitle("미러 튠", "ZUTOMAYO"),
        )
        assertEquals(
            "NMIXX",
            com.prism.music.ui.components.formatQuickPickSubtitle(null, "NMIXX"),
        )
        assertEquals(
            "NMIXX",
            com.prism.music.ui.components.formatQuickPickSubtitle("   ", "NMIXX"),
        )
    }

    @Test
    fun titleTranslatorSkipsTitlesAlreadyContainingTargetLanguage() {
        // 한국어 대상일 때 한글이 일부라도 들어가면 번역 제외 ("팅팅(Ting Ting)")
        assertTrue(com.prism.music.custom.CustomTitleTranslator.alreadyInTargetLanguage("팅팅(Ting Ting)", "ko"))
        assertTrue(com.prism.music.custom.CustomTitleTranslator.alreadyInTargetLanguage("밤양갱 (Bam Yang Gang)", "ko"))
        assertFalse(com.prism.music.custom.CustomTitleTranslator.alreadyInTargetLanguage("サターン - Saturn", "ko"))
        assertFalse(com.prism.music.custom.CustomTitleTranslator.alreadyInTargetLanguage("Anti-Hero", "ko"))
        assertFalse(com.prism.music.custom.CustomTitleTranslator.alreadyInTargetLanguage("Tide", "ko"))
    }

    @Test
    fun titleTranslatorSplitsOnlyBilingualSpacedDashAndNotHyphenatedWords() {
        assertEquals(
            "サターン",
            com.prism.music.custom.CustomTitleTranslator.extractPrimaryTitleForTranslation("サターン - Saturn"),
        )
        assertEquals(
            "Saturn",
            com.prism.music.custom.CustomTitleTranslator.extractPrimaryTitleForTranslation("Saturn - サターン"),
        )
        // 공백 없는 하이픈("-")은 분할 기준이 아님
        assertEquals(
            "Anti-Hero",
            com.prism.music.custom.CustomTitleTranslator.extractPrimaryTitleForTranslation("Anti-Hero"),
        )
        // 양쪽 모두 같은 언어(영어)면 분할하지 않음
        assertEquals(
            "Part 1 - Finale",
            com.prism.music.custom.CustomTitleTranslator.extractPrimaryTitleForTranslation("Part 1 - Finale"),
        )
    }

    @Test
    fun titleTranslatorHidesTranslationsIdenticalToOriginalTitle() {
        assertNull(com.prism.music.custom.CustomTitleTranslator.cleanTranslatedTitle("Tide", "Tide"))
        assertNull(com.prism.music.custom.CustomTitleTranslator.cleanTranslatedTitle("Tide", "  tide  "))
        assertNull(com.prism.music.custom.CustomTitleTranslator.cleanTranslatedTitle("サターン - Saturn", "サターン"))
        assertNull(com.prism.music.custom.CustomTitleTranslator.cleanTranslatedTitle("Anti-Hero", "Anti-Hero"))
        assertEquals(
            "토성",
            com.prism.music.custom.CustomTitleTranslator.cleanTranslatedTitle("サターン - Saturn", "토성 - Saturn"),
        )
        assertEquals(
            "안티 히어로",
            com.prism.music.custom.CustomTitleTranslator.cleanTranslatedTitle("Anti-Hero", "안티 히어로"),
        )
    }

    @Test
    fun playlistHeaderSubtitleRemovesDuplicatePrivacyToken() {
        assertEquals(
            "재생목록 • 2026",
            com.prism.music.ui.screens.cleanPlaylistHeaderSubtitle("재생목록 • 비공개 • 2026", "비공개"),
        )
        assertEquals(
            "2026",
            com.prism.music.ui.screens.cleanPlaylistHeaderSubtitle("Playlist • Private • 2026", "Private"),
        )
        assertEquals(
            "",
            com.prism.music.ui.screens.cleanPlaylistHeaderSubtitle("비공개", "비공개"),
        )
        assertEquals(
            "재생목록 • 2026",
            com.prism.music.ui.screens.cleanPlaylistHeaderSubtitle("재생목록 • 2026", null),
        )
    }

    @Test
    fun playlistTrackCountNormalizesKoreanTrackUnitToGok() {
        assertEquals("321곡", com.prism.music.data.model.normalizeKoreanTrackCount("트랙 321개"))
        assertEquals("12곡", com.prism.music.data.model.normalizeKoreanTrackCount("트랙12개"))
        assertEquals("1,234곡", com.prism.music.data.model.normalizeKoreanTrackCount("트랙 1,234개"))
        assertEquals("18곡", com.prism.music.data.model.normalizeKoreanTrackCount("18개의 트랙"))
        assertEquals(
            "321곡 · 18시간 42분",
            com.prism.music.ui.screens.cleanPlaylistHeaderSubtitle(
                "트랙 321개 • 18시간 42분",
                "비공개",
                separator = " · ",
            ),
        )
    }

    @Test
    fun lyricsDisplayModeFlagsAndStoredFallback() {
        val orig = com.prism.music.custom.LyricsDisplayMode.ORIGINAL_ONLY
        val trans = com.prism.music.custom.LyricsDisplayMode.TRANSLATION
        val both = com.prism.music.custom.LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION

        assertFalse(orig.showsTranslation)
        assertFalse(orig.showsPronunciation)
        assertTrue(trans.showsTranslation)
        assertFalse(trans.showsPronunciation)
        assertTrue(both.showsTranslation)
        assertTrue(both.showsPronunciation)

        assertEquals(orig, com.prism.music.custom.LyricsDisplayMode.fromStored("ORIGINAL_ONLY"))
        assertEquals(both, com.prism.music.custom.LyricsDisplayMode.fromStored("PRONUNCIATION_AND_TRANSLATION"))
        assertEquals(trans, com.prism.music.custom.LyricsDisplayMode.fromStored("UNKNOWN_VALUE"))
        assertEquals(trans, com.prism.music.custom.LyricsDisplayMode.fromStored(null))
    }

    @Test
    fun aiLyricsTranslatorParsesReadingKoAndLegacyJson() {
        val withReadings = """
            [
              {"id": 0, "t": "너의 눈동자", "reading_ko": "키미노 히토미"},
              {"id": 1, "t": "달빛 아래 춤춰", "reading_ko": "댄싱 인 더 문라이트"},
              {"id": 2, "t": "사랑해", "reading_ko": ""},
              {"id": 3, "t": "오늘도 안녕", "reading_ko": null}
            ]
        """.trimIndent()
        val parsed = com.prism.music.custom.AiLyricsTranslator.parseTranslatedEntries(withReadings, 4)
        assertEquals("너의 눈동자", parsed[0]?.translation)
        assertEquals("키미노 히토미", parsed[0]?.readingKo)
        assertEquals("달빛 아래 춤춰", parsed[1]?.translation)
        assertEquals("댄싱 인 더 문라이트", parsed[1]?.readingKo)
        assertEquals("사랑해", parsed[2]?.translation)
        assertNull(parsed[2]?.readingKo)
        assertEquals("오늘도 안녕", parsed[3]?.translation)
        assertNull(parsed[3]?.readingKo)

        // Legacy response without reading_ko
        val legacyJson = """[{"id": 0, "t": "미러 튠"}]"""
        val legacyParsed = com.prism.music.custom.AiLyricsTranslator.parseTranslatedEntries(legacyJson, 1)
        assertEquals("미러 튠", legacyParsed[0]?.translation)
        assertNull(legacyParsed[0]?.readingKo)
    }

    @Test
    fun sanitizeReadingKoSuppressesPureKoreanLinesAndKeepsForeignLines() {
        assertNull(com.prism.music.custom.AiLyricsTranslator.sanitizeReadingKo("사랑해", "사랑해"))
        assertNull(com.prism.music.custom.AiLyricsTranslator.sanitizeReadingKo("오늘도 좋은 하루!", "오늘도 조은 하루"))
        assertNull(com.prism.music.custom.AiLyricsTranslator.sanitizeReadingKo("3, 2, 1 시작해", "삼 이 일 시작해"))
        assertNull(com.prism.music.custom.AiLyricsTranslator.sanitizeReadingKo("Hello", "null"))
        assertNull(com.prism.music.custom.AiLyricsTranslator.sanitizeReadingKo("Hello", "   "))
        assertEquals(
            "키미노 히토미",
            com.prism.music.custom.AiLyricsTranslator.sanitizeReadingKo("君の瞳", " 키미노 히토미 "),
        )
        assertEquals(
            "댄싱 인 더 문라이트",
            com.prism.music.custom.AiLyricsTranslator.sanitizeReadingKo("Dancing in the moonlight", "댄싱 인 더 문라이트"),
        )
    }

    @Test
    fun cachedTranslationJsonIsBackwardCompatibleAndRoundTripsReadings() {
        // Legacy cached JSON without readings_ko
        val legacyCache = """{"from":"ja","to":"ko","refined":false,"translations":["너의 눈동자",null]}"""
        val parsedLegacy = com.prism.music.custom.AiLyricsTranslator.parseCachedTranslationJson(legacyCache)
        assertNotNull(parsedLegacy)
        assertEquals("너의 눈동자", parsedLegacy!!.translations[0])
        assertNull(parsedLegacy.translations[1])
        assertFalse(parsedLegacy.hasReadings)
        assertTrue(parsedLegacy.readings.isEmpty())

        // New cache with readings_ko round-trips cleanly
        val modern = com.prism.music.data.lyrics.LyricsTranslator.Translation(
            from = "auto",
            to = "ko",
            translations = listOf("너의 눈동자", "사랑해"),
            readings = listOf("키미노 히토미", null),
        )
        val serialized = com.prism.music.custom.AiLyricsTranslator.serializeCachedTranslationJson(modern, refined = true)
        val roundTripped = com.prism.music.custom.AiLyricsTranslator.parseCachedTranslationJson(serialized)
        assertNotNull(roundTripped)
        assertTrue(roundTripped!!.hasReadings)
        assertEquals("키미노 히토미", roundTripped.readings[0])
        assertNull(roundTripped.readings[1])
    }

    @Test
    fun readingLineUsesAiReadingAndQuietlyFallsBackToRomanizerOnlyWhenMissing() {
        val aiWithReadings = com.prism.music.data.lyrics.LyricsTranslator.Translation(
            from = "auto",
            to = "ko",
            translations = listOf("너의 눈동자", "사랑해"),
            readings = listOf("키미노 히토미", null),
        )
        // AI reading_ko takes priority over fallback Romanizer
        assertEquals(
            "키미노 히토미",
            com.prism.music.ui.player.readingLine(aiWithReadings, 0, "君の瞳", fallbackRoman = "kimi no hitomi"),
        )
        // Pure Korean line never shows reading even if fallbackRoman is passed
        assertNull(
            com.prism.music.ui.player.readingLine(aiWithReadings, 1, "사랑해", fallbackRoman = "saranghae"),
        )

        // Legacy cache without readings_ko silently falls back to Romanizer for foreign lines
        val legacyWithoutReadings = com.prism.music.data.lyrics.LyricsTranslator.Translation(
            from = "ja",
            to = "ko",
            translations = listOf("너의 눈동자"),
        )
        assertEquals(
            "kimi no hitomi",
            com.prism.music.ui.player.readingLine(legacyWithoutReadings, 0, "君の瞳", fallbackRoman = "kimi no hitomi"),
        )
        // Before AI translation arrives (translation == null), silently falls back for foreign lines, omits Korean
        assertEquals(
            "kimi no hitomi",
            com.prism.music.ui.player.readingLine(null, 0, "君の瞳", fallbackRoman = "kimi no hitomi"),
        )
        assertNull(
            com.prism.music.ui.player.readingLine(null, 0, "사랑해", fallbackRoman = "saranghae"),
        )
    }
}
