package com.prism.music

import com.prism.music.playback.ReactiveAudioEngine
import com.prism.music.playback.ReactiveAudioFrame
import com.prism.music.playback.ReactiveSpectralAnalyzer
import com.prism.music.playback.TimestampedFftRingBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * 실시간 오디오 반응형 비주얼라이저 DSP([ReactiveSpectralAnalyzer]) 및
 * 타임스탬프 자동 싱크 링 버퍼([TimestampedFftRingBuffer]) 단위 테스트.
 */
class ReactiveAudioEngineTest {

    private fun runSineStream(
        analyzer: ReactiveSpectralAnalyzer,
        sampleRate: Int,
        freqHz: Double,
        amplitude: Float,
        hops: Int,
    ): ReactiveAudioFrame {
        val ring = FloatArray(ReactiveSpectralAnalyzer.FFT_SIZE)
        val mask = ReactiveSpectralAnalyzer.FFT_SIZE - 1
        val out = ReactiveAudioFrame()
        var sampleIdx = 0
        for (h in 0 until hops) {
            val samplesToFeed = if (h == 0) ReactiveSpectralAnalyzer.FFT_SIZE else ReactiveSpectralAnalyzer.HOP_SIZE
            for (i in 0 until samplesToFeed) {
                ring[sampleIdx and mask] = (sin(2.0 * PI * freqHz * sampleIdx / sampleRate) * amplitude).toFloat()
                sampleIdx++
            }
            val start = (sampleIdx - ReactiveSpectralAnalyzer.FFT_SIZE) and mask
            val tsMs = (sampleIdx * 1000L) / sampleRate
            analyzer.processCircularWindow(ring, mask, start, sampleRate, ReactiveSpectralAnalyzer.HOP_SIZE, tsMs, out)
        }
        return out
    }

    @Test
    fun bassKickTransientProducesHighBassImpactThenDecays() {
        val sr = 48_000
        val analyzer = ReactiveSpectralAnalyzer()
        val ring = FloatArray(ReactiveSpectralAnalyzer.FFT_SIZE)
        val mask = ReactiveSpectralAnalyzer.FFT_SIZE - 1
        val out = ReactiveAudioFrame()
        var sampleIdx = 0

        // 1. 조용한 구간(0.5초)으로 이동 평균 안정화
        repeat(45) {
            repeat(ReactiveSpectralAnalyzer.HOP_SIZE) {
                ring[sampleIdx and mask] = (sin(2.0 * PI * 65.0 * sampleIdx / sr) * 0.04f).toFloat()
                sampleIdx++
            }
            analyzer.processCircularWindow(ring, mask, (sampleIdx - 1024) and mask, sr, 512, sampleIdx * 1000L / sr, out)
        }
        val quietBass = out.bassImpact
        assertTrue("조용한 지속음에서는 bassImpact가 낮아야 함: $quietBass", quietBass < 0.25f)

        // 2. 65Hz 강한 킥 타격 투입 -> Instant Attack으로 급상승
        repeat(2) {
            repeat(ReactiveSpectralAnalyzer.HOP_SIZE) {
                ring[sampleIdx and mask] = (sin(2.0 * PI * 65.0 * sampleIdx / sr) * 0.90f).toFloat()
                sampleIdx++
            }
            analyzer.processCircularWindow(ring, mask, (sampleIdx - 1024) and mask, sr, 512, sampleIdx * 1000L / sr, out)
        }
        val kickPeak = out.bassImpact
        assertTrue("강한 저음 킥 타격 시 bassImpact가 급상승해야 함: $kickPeak", kickPeak > 0.65f)

        // 3. 무음으로 전환 후 Exponential Decay 검증
        repeat(15) {
            repeat(ReactiveSpectralAnalyzer.HOP_SIZE) {
                ring[sampleIdx and mask] = 0f
                sampleIdx++
            }
            analyzer.processCircularWindow(ring, mask, (sampleIdx - 1024) and mask, sr, 512, sampleIdx * 1000L / sr, out)
        }
        assertTrue("타격 후 bassImpact가 지수적으로 감쇠해야 함: ${out.bassImpact} < $kickPeak", out.bassImpact < kickPeak * 0.5f)
    }

    @Test
    fun midHighToneDrivesMidHighEnergyAndUpperBands() {
        val analyzer = ReactiveSpectralAnalyzer()
        val out = runSineStream(analyzer, sampleRate = 48_000, freqHz = 3_200.0, amplitude = 0.65f, hops = 25)
        assertTrue("3.2kHz 톤은 midHighEnergy를 높여야 함: ${out.midHighEnergy}", out.midHighEnergy > 0.35f)
        assertTrue("rmsEnergy도 유의미해야 함: ${out.rmsEnergy}", out.rmsEnergy > 0.25f)
        assertEquals(ReactiveAudioEngine.BAND_COUNT, out.bands.size)
        val upperPeak = out.bands.drop(ReactiveAudioEngine.BAND_COUNT / 2).maxOrNull() ?: 0f
        val lowAvg = out.bands.take(6).average().toFloat()
        assertTrue("고음 밴드가 저음 밴드보다 강해야 함: upper=$upperPeak, low=$lowAvg", upperPeak > lowAvg + 0.2f)
    }

    @Test
    fun timestampedRingBufferInterpolatesBetweenBracketingFrames() {
        val ring = TimestampedFftRingBuffer(capacity = 32)
        val f1 = ReactiveAudioFrame().apply {
            timestampMs = 1_000L
            bassImpact = 0.2f
            midHighEnergy = 0.4f
            rmsEnergy = 0.3f
            bands.fill(0.2f)
        }
        val f2 = ReactiveAudioFrame().apply {
            timestampMs = 1_020L
            bassImpact = 0.8f
            midHighEnergy = 0.6f
            rmsEnergy = 0.7f
            bands.fill(0.6f)
        }
        val songHash = "song-A".hashCode()
        ring.publish(f1, mediaIdHash = songHash, flushGen = 1)
        ring.publish(f2, mediaIdHash = songHash, flushGen = 1)

        val sampled = ReactiveAudioFrame()
        assertTrue(ring.sampleAt(playheadMs = 1_010L, mediaIdHash = songHash, expectedFlushGen = 1, out = sampled))
        assertEquals(0.5f, sampled.bassImpact, 0.01f)
        assertEquals(0.5f, sampled.midHighEnergy, 0.01f)
        assertEquals(0.5f, sampled.rmsEnergy, 0.01f)
        assertEquals(0.4f, sampled.bands[0], 0.01f)

        // 탐색(flushGen 변경) 시 이전 프레임은 즉시 무효화되어야 함
        assertFalse(ring.sampleAt(playheadMs = 1_010L, mediaIdHash = songHash, expectedFlushGen = 2, out = sampled))

        // 갭리스 다음 곡(song-B)이 같은 버퍼에 공존해도 song-A/song-B 각각 정확히 조회됨
        val songBHash = "song-B".hashCode()
        val fB = ReactiveAudioFrame().apply {
            timestampMs = 20L
            bassImpact = 0.9f
            midHighEnergy = 0.1f
            rmsEnergy = 0.5f
            bands.fill(0.9f)
        }
        ring.publish(fB, mediaIdHash = songBHash, flushGen = 1)
        assertTrue(ring.sampleAt(playheadMs = 20L, mediaIdHash = songBHash, expectedFlushGen = 1, out = sampled))
        assertEquals(0.9f, sampled.bassImpact, 0.01f)
        assertTrue(ring.sampleAt(playheadMs = 1_010L, mediaIdHash = songHash, expectedFlushGen = 1, out = sampled))
        assertEquals(0.5f, sampled.bassImpact, 0.01f)
    }
}
