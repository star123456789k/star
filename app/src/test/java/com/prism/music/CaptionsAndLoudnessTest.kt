package com.prism.music

import com.prism.music.data.lyrics.Ttml
import com.prism.music.data.lyrics.WordTiming
import com.prism.music.data.lyrics.YouTubeCaptions
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import com.prism.music.playback.NormalizerProcessor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class CaptionsAndLoudnessTest {

    private fun testSong(title: String, artist: String) = Song(
        id = "dQw4w9WgXcQ",
        title = title,
        artists = listOf(ArtistRef(name = artist)),
        album = null,
        durationSec = 210,
        thumbnail = null,
    )

    @Test
    fun extractAndSelectTracks_skipsAsrAndPrefersOriginalLanguage() {
        val playerJson = Json.parseToJsonElement(
            """
            {
              "captions": {
                "playerCaptionsTracklistRenderer": {
                  "captionTracks": [
                    {
                      "baseUrl": "https://www.youtube.com/api/timedtext?v=test&lang=ja&kind=asr",
                      "name": { "simpleText": "Japanese (auto-generated)" },
                      "vssId": "a.ja",
                      "languageCode": "ja",
                      "kind": "asr"
                    },
                    {
                      "baseUrl": "https://www.youtube.com/api/timedtext?v=test&lang=ko",
                      "name": { "simpleText": "Korean" },
                      "vssId": ".ko",
                      "languageCode": "ko"
                    },
                    {
                      "baseUrl": "https://www.youtube.com/api/timedtext?v=test&lang=ja",
                      "name": { "simpleText": "Japanese" },
                      "vssId": ".ja",
                      "languageCode": "ja"
                    }
                  ],
                  "audioTracks": [
                    { "defaultCaptionTrackIndex": 2 }
                  ]
                }
              }
            }
            """.trimIndent(),
        ).jsonObject

        val tracks = YouTubeCaptions.extractTracks(playerJson)
        assertEquals(3, tracks.size)
        assertTrue(tracks[0].isAsr)
        assertFalse(tracks[1].isAsr)
        assertTrue(tracks[2].isDefaultAudioTrack)

        val selected = YouTubeCaptions.selectTracks(tracks, testSong("夜に駆ける", "YOASOBI"))
        assertEquals(2, selected.size)
        assertTrue(selected.none { it.isAsr })
        assertEquals("ja", selected.first().languageCode)
    }

    @Test
    fun parseJson3ToTtml_createsKaraokeWordTimedLyricsAndSkipsNonLyrics() {
        val json3 = """
            {
              "events": [
                {
                  "tStartMs": 1000,
                  "dDurationMs": 2000,
                  "segs": [ { "utf8": "[Music]" } ]
                },
                {
                  "tStartMs": 5000,
                  "dDurationMs": 3200,
                  "segs": [
                    { "utf8": "♪ Never " },
                    { "utf8": "gonna ", "tOffsetMs": 700 },
                    { "utf8": "give ", "tOffsetMs": 1400 },
                    { "utf8": "you ", "tOffsetMs": 2000 },
                    { "utf8": "up ♪", "tOffsetMs": 2500 }
                  ]
                },
                {
                  "tStartMs": 9000,
                  "dDurationMs": 2800,
                  "segs": [
                    { "utf8": "Never gonna let you down" }
                  ]
                },
                {
                  "tStartMs": 12500,
                  "dDurationMs": 2500,
                  "segs": [
                    { "utf8": "Never gonna run around and desert you" }
                  ]
                }
              ]
            }
        """.trimIndent()

        val ttml = YouTubeCaptions.parseJson3ToTtml(json3)
        assertNotNull(ttml)
        assertTrue(ttml!!.contains("itunes:timing=\"Word\""))

        val parsed = Ttml.parse(ttml)
        val checked = WordTiming.checked(parsed)
        assertTrue("Expected word-synced karaoke lyrics", checked.any { it.isWordSynced })
        val lyricLines = checked.filter { !it.isGap }
        assertEquals(3, lyricLines.size)
        assertEquals("Never gonna give you up", lyricLines[0].text)
        assertEquals(5000L, lyricLines[0].timeMs)
        assertTrue(lyricLines[0].words.size >= 5)
        // Second line had no per-word offsets, so karaoke words should be synthesized
        assertEquals("Never gonna let you down", lyricLines[1].text)
        assertEquals(5, lyricLines[1].words.size)
        assertTrue(lyricLines[1].words.first().startMs < lyricLines[1].words.last().startMs)
    }

    @Test
    fun parseXmlToTtml_convertsTimedTextXmlToWordTimedKaraoke() {
        val xml = """
            <?xml version="1.0" encoding="utf-8" ?>
            <transcript>
              <text start="0.5" dur="2.0">[간주]</text>
              <text start="4.0" dur="3.0">沈むように溶けてゆくように</text>
              <text start="7.5" dur="3.2">二人だけの空が広がる夜に</text>
              <text start="11.2" dur="2.6">さよならだけだった</text>
            </transcript>
        """.trimIndent()

        val ttml = YouTubeCaptions.parseXmlToTtml(xml)
        assertNotNull(ttml)
        val parsed = Ttml.parse(ttml!!)
        val checked = WordTiming.checked(parsed)
        assertTrue(checked.any { it.isWordSynced })
        val lyricLines = checked.filter { !it.isGap }
        assertEquals(3, lyricLines.size)
        assertEquals(4000L, lyricLines[0].timeMs)
        assertTrue("Expected synthesized CJK karaoke spans", lyricLines[0].words.size >= 3)
    }

    @Test
    fun liveLoudnessMeter_measuresBs1770StereoSineAndCheckpointsAccurately() {
        val sampleRate = 48_000
        val meter = NormalizerProcessor.LiveLoudnessMeter()
        meter.configure(sampleRate, 2)

        val emitted = mutableListOf<Triple<Float, Float?, Boolean>>()
        val freq = 1000.0
        val amp = 0.1f // -20 dBFS per channel -> stereo K-weighted ≈ -20.0 LUFS
        val totalFrames = sampleRate * 16 // 16 seconds -> should hit 2s, 6s, and 15s (isFinal=true)
        for (i in 0 until totalFrames) {
            val s = (amp * sin(2.0 * PI * freq * i / sampleRate)).toFloat()
            meter.feedStereo(s, s, "song-1") { _, lufs, peakDb, isFinal ->
                emitted += Triple(lufs, peakDb, isFinal)
            }
        }

        assertTrue("Expected at least 3 progressive checkpoints (2s, 6s, 15s)", emitted.size >= 3)
        assertFalse(emitted[0].third)
        assertTrue("15s checkpoint should be final", emitted[2].third)

        val lufs = meter.computeGatedLufs()
        assertNotNull(lufs)
        // BS.1770 stereo 1kHz @ 0.1 amplitude: -0.691 + 10*log10(0.01) + ~0.72 dB K-weighting ≈ -19.97 LUFS
        assertTrue("Expected ~-20.0 LUFS, got $lufs", abs(lufs!! - (-20.0f)) < 0.8f)

        // Verify louder signal measures proportionally higher (linearity)
        val loudMeter = NormalizerProcessor.LiveLoudnessMeter()
        loudMeter.configure(sampleRate, 2)
        val loudAmp = 0.5f // +13.98 dB over 0.1f
        for (i in 0 until sampleRate * 4) {
            val s = (loudAmp * sin(2.0 * PI * freq * i / sampleRate)).toFloat()
            loudMeter.feedStereo(s, s, "song-2", null)
        }
        val loudLufs = loudMeter.computeGatedLufs()
        assertNotNull(loudLufs)
        val delta = loudLufs!! - lufs
        assertTrue("Expected ~+13.98 LU difference, got $delta", abs(delta - 13.98f) < 0.3f)
    }

    @Test
    fun gainFor_liftsQuietTracksWithHeadroomAndCutsLoudTracks() {
        // Quiet track (-22 LUFS, -8 dBFS peak) targeting -14 LUFS -> +8 dB lift cleanly within headroom (-1 - (-8) + 6 = +13 dB)
        assertEquals(8f, NormalizerProcessor.gainFor(-14f, -22f, -8f), 0.01f)
        // Hot/loud track (-7 LUFS, -0.2 dBFS peak) targeting -14 LUFS -> -7 dB cut
        assertEquals(-7f, NormalizerProcessor.gainFor(-14f, -7f, -0.2f), 0.01f)
        // Very quiet track with loud transient (-24 LUFS, -1 dBFS peak) -> capped by peak-safe limiter room (2 dB)
        assertEquals(2f, NormalizerProcessor.gainFor(-14f, -24f, -1f), 0.01f)
        // Unknown peakDb before live BS.1770 completes -> conservatively capped at +2.5 dB to prevent hot-track clipping
        assertEquals(2.5f, NormalizerProcessor.gainFor(-14f, -24f, null), 0.01f)
    }
}
