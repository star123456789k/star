package com.prism.music

import android.os.PowerManager
import com.prism.music.custom.CustomLiquidGlass
import com.prism.music.custom.PlaylistAiPreprocessManager
import com.prism.music.data.db.ArtistPlays
import com.prism.music.data.db.MonthTotal
import com.prism.music.data.db.SongPlays
import com.prism.music.data.db.canonicalizeArtists
import com.prism.music.data.db.mergeByArtistId
import com.prism.music.ui.player.formatBandwidthEstimate
import com.prism.music.ui.player.formatStatsBitrateLine
import com.prism.music.ui.player.formatStatsBufferLine
import com.prism.music.ui.player.formatStatsLoudnessLine
import com.prism.music.ui.player.resolveAudioMimeType
import com.prism.music.ui.screens.padMonthlyChartSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdReviewUpgradesTest {

    @Test
    fun statsForNerds_resolvesAudioOnlyMimeAndFormatsReadableUnits() {
        // Audio-only YouTube Opus / WebM itags must never report video/webm
        assertEquals("audio/webm", resolveAudioMimeType(itag = 774, rawMime = "video/webm", hasVideoTrack = false))
        assertEquals("audio/webm", resolveAudioMimeType(itag = 251, rawMime = "video/webm", hasVideoTrack = false))
        assertEquals("audio/mp4", resolveAudioMimeType(itag = 140, rawMime = "video/mp4", hasVideoTrack = false))
        // Real video playback preserves video/webm
        assertEquals("video/webm", resolveAudioMimeType(itag = 251, rawMime = "video/webm", hasVideoTrack = true))

        // Bandwidth switches cleanly from kbps to Mbps above 1000 kbps
        assertEquals("약 850 kbps", formatBandwidthEstimate(850L))
        assertEquals("약 46.4 Mbps", formatBandwidthEstimate(46_415L))

        // Stats tile lines use middle-dot separators and clean spacing
        assertEquals("255 kbps · 7.13 MB", formatStatsBitrateLine(255, 7_476_347L))
        assertEquals("-7.2 LUFS · 게인 -0.8 dB", formatStatsLoudnessLine(-7.2f, measured = true, gainDb = -0.8f))
        assertEquals("117.1초 · 약 46.4 Mbps", formatStatsBufferLine(117_100L, 46_415L))
    }

    @Test
    fun replayStats_mergesLocalizedArtistDuplicatesByArtistIdAndPadsMonthlyChart() {
        val rawArtists = listOf(
            ArtistPlays(artistName = "Yorushika", plays = 32, ms = 6_400_000L, thumbnail = "t1", artistId = "UC_YORU"),
            ArtistPlays(artistName = "ヨルシカ", plays = 18, ms = 3_600_000L, thumbnail = "t2", artistId = "UC_YORU"),
            ArtistPlays(artistName = "ZUTOMAYO", plays = 25, ms = 5_000_000L, thumbnail = "t3", artistId = "UC_ZTMY"),
        )
        val merged = rawArtists.mergeByArtistId()
        assertEquals(2, merged.size)
        assertEquals("UC_YORU", merged[0].artistId)
        assertEquals("Yorushika", merged[0].artistName)
        assertEquals(50, merged[0].plays)
        assertEquals(10_000_000L, merged[0].ms)
        assertEquals("ZUTOMAYO", merged[1].artistName)

        val songs = listOf(
            SongPlays(
                songId = "s1",
                plays = 10,
                ms = 2_000_000L,
                title = "言って。",
                artistName = "ヨルシカ",
                thumbnail = null,
                albumTitle = null,
                durationSec = 240,
                artistId = "UC_YORU",
            ),
            SongPlays(
                songId = "s2",
                plays = 8,
                ms = 1_600_000L,
                title = "Mirror Tune",
                artistName = "ZUTOMAYO",
                thumbnail = null,
                albumTitle = null,
                durationSec = 250,
                artistId = "UC_ZTMY",
            ),
        )
        val canonicalSongs = songs.canonicalizeArtists(merged)
        assertEquals("Yorushika", canonicalSongs[0].artistName)
        assertEquals("ZUTOMAYO", canonicalSongs[1].artistName)

        // Sparse 2-month Replay history is padded to a 6-month continuous timeline ending at the latest month
        val sparse = listOf(
            MonthTotal(month = "2026-11", ms = 1_200_000L),
            MonthTotal(month = "2026-12", ms = 2_400_000L),
        )
        val padded = padMonthlyChartSlots(sparse, minSlots = 6)
        assertEquals(6, padded.size)
        assertEquals(listOf("2026-07", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12"), padded.map { it.month })
        assertEquals(0L, padded[0].ms)
        assertEquals(1_200_000L, padded[4].ms)
        assertEquals(2_400_000L, padded[5].ms)
    }

    @Test
    fun aiBatchGuardrails_detectRateLimitsComputeBackoffAndEstimateCalls() {
        assertTrue(PlaylistAiPreprocessManager.isRateLimitError(IllegalStateException("HTTP 429 Too Many Requests")))
        assertTrue(PlaylistAiPreprocessManager.isRateLimitError(RuntimeException("RESOURCE_EXHAUSTED: quota exceeded")))
        assertFalse(PlaylistAiPreprocessManager.isRateLimitError(IllegalStateException("HTTP 500 Internal Server Error")))

        // Exponential backoff schedule: 2s -> 4s -> 8s -> 16s -> 32s cap
        assertEquals(2_000L, PlaylistAiPreprocessManager.rateLimitBackoffMs(0))
        assertEquals(4_000L, PlaylistAiPreprocessManager.rateLimitBackoffMs(1))
        assertEquals(8_000L, PlaylistAiPreprocessManager.rateLimitBackoffMs(2))
        assertEquals(16_000L, PlaylistAiPreprocessManager.rateLimitBackoffMs(3))
        assertEquals(32_000L, PlaylistAiPreprocessManager.rateLimitBackoffMs(9))

        // API call estimation batches titles by 25 and counts per-song AI tasks
        val defaultOpts = PlaylistAiPreprocessManager.Options(
            fetchStats = true,
            translateTitle = true,
            fetchAndTranslateLyrics = true,
            classifyMoodEffect = true,
            analyzeSongMeaning = false,
        )
        assertEquals(
            2 + 30 + 30,
            PlaylistAiPreprocessManager.estimatePreprocessApiCalls(songCount = 30, options = defaultOpts, aiEnabled = true),
        )
        assertEquals(
            2,
            PlaylistAiPreprocessManager.estimatePreprocessApiCalls(songCount = 30, options = defaultOpts, aiEnabled = false),
        )
    }

    @Test
    fun liquidGlassGuardrail_stepsDownIntensityAndCrystalUnderPowerSaveOrThermalPressure() {
        // Normal conditions keep full intensity and Crystal dispersion
        assertEquals(
            1.32f,
            CustomLiquidGlass.effectiveGlassIntensityScale(1.32f, isPowerSaveMode = false, thermalStatus = PowerManager.THERMAL_STATUS_NONE),
            0.001f,
        )
        assertTrue(
            CustomLiquidGlass.shouldAllowCrystalDispersion(
                crystalEnabled = true,
                isPowerSaveMode = false,
                thermalStatus = PowerManager.THERMAL_STATUS_LIGHT,
            ),
        )
        assertFalse(
            CustomLiquidGlass.shouldThrottleBackdropSampling(
                isPowerSaveMode = false,
                thermalStatus = PowerManager.THERMAL_STATUS_MODERATE,
            ),
        )

        // Power Save mode steps down intensity, disables heavy Crystal dispersion, and throttles live backdrop sampling
        val powerSaveScale = CustomLiquidGlass.effectiveGlassIntensityScale(
            baseScale = 1.32f,
            isPowerSaveMode = true,
            thermalStatus = PowerManager.THERMAL_STATUS_NONE,
        )
        assertTrue("Expected power-save intensity to step down below 0.90, was $powerSaveScale", powerSaveScale <= 0.85f)
        assertFalse(
            CustomLiquidGlass.shouldAllowCrystalDispersion(
                crystalEnabled = true,
                isPowerSaveMode = true,
                thermalStatus = PowerManager.THERMAL_STATUS_NONE,
            ),
        )
        assertTrue(
            CustomLiquidGlass.shouldThrottleBackdropSampling(
                isPowerSaveMode = true,
                thermalStatus = PowerManager.THERMAL_STATUS_NONE,
            ),
        )

        // Severe thermal pressure steps down further and throttles live backdrop sampling
        val severeScale = CustomLiquidGlass.effectiveGlassIntensityScale(
            baseScale = 1.0f,
            isPowerSaveMode = false,
            thermalStatus = PowerManager.THERMAL_STATUS_SEVERE,
        )
        assertTrue("Expected severe thermal intensity <= 0.72, was $severeScale", severeScale <= 0.72f)
        assertTrue(
            CustomLiquidGlass.shouldThrottleBackdropSampling(
                isPowerSaveMode = false,
                thermalStatus = PowerManager.THERMAL_STATUS_SEVERE,
            ),
        )
    }
}
