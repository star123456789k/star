package com.prism.music.playback

import android.os.Process
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 실시간 오디오 반응형 비주얼라이저용 분석 프레임 스냅샷.
 * UI 120fps 렌더 루프에서 사전 할당된 인스턴스를 재사용하여 GC 할당을 0으로 유지합니다.
 */
class ReactiveAudioFrame(
    bandCount: Int = ReactiveAudioEngine.BAND_COUNT,
) {
    /** 20~120Hz Spectral Flux + 0.4s 이동 평균 대비 급상승량 (Instant Attack / Exponential Decay, 0f..1f). */
    var bassImpact: Float = 0f

    /** 20~150Hz 극저음·저음 절대 지속 에너지 (서브우퍼 연속 햅틱용, 0f..1f). */
    var subBassEnergy: Float = 0f

    /** 중·고음(300Hz~10kHz, 보컬·기타·피아노·심벌) 대역 스무딩 에너지 (0f..1f). */
    var midHighEnergy: Float = 0f

    /** 곡 전체 성량 에너지 (사비/잔잔한 구간 구분용 느린 스무딩, 0f..1f). */
    var rmsEnergy: Float = 0f

    /** 좌·중앙·우 스테레오 분리 에너지 및 패닝 (-1f=좌 ↔ +1f=우). */
    var leftEnergy: Float = 0f
    var centerEnergy: Float = 0f
    var rightEnergy: Float = 0f
    var stereoPan: Float = 0f

    /** 좌우 대칭 스펙트럼 렌더링용 로그 스케일 주파수 밴드 배열 (40개, 각 0f..1f). */
    val bands: FloatArray = FloatArray(bandCount)

    /** 공간 스테레오 분리 스펙트럼 (좌 · 중앙 · 우 각 16밴드, 각 0f..1f). */
    val leftBands: FloatArray = FloatArray(ReactiveAudioEngine.SPATIAL_BAND_COUNT)
    val centerBands: FloatArray = FloatArray(ReactiveAudioEngine.SPATIAL_BAND_COUNT)
    val rightBands: FloatArray = FloatArray(ReactiveAudioEngine.SPATIAL_BAND_COUNT)

    /** 이 프레임이 대응하는 곡 미디어 타임스탬프 (ms). */
    var timestampMs: Long = 0L

    fun clear() {
        bassImpact = 0f
        subBassEnergy = 0f
        midHighEnergy = 0f
        rmsEnergy = 0f
        leftEnergy = 0f
        centerEnergy = 0f
        rightEnergy = 0f
        stereoPan = 0f
        bands.fill(0f)
        leftBands.fill(0f)
        centerBands.fill(0f)
        rightBands.fill(0f)
        timestampMs = 0L
    }

    fun decay(dtSec: Float) {
        val bassDecay = exp((-dtSec / 0.14f).toDouble()).toFloat()
        val subDecay = exp((-dtSec / 0.10f).toDouble()).toFloat()
        val midDecay = exp((-dtSec / 0.16f).toDouble()).toFloat()
        val rmsDecay = exp((-dtSec / 0.35f).toDouble()).toFloat()
        bassImpact = (bassImpact * bassDecay).let { if (it < 0.002f) 0f else it }
        subBassEnergy = (subBassEnergy * subDecay).let { if (it < 0.002f) 0f else it }
        midHighEnergy = (midHighEnergy * midDecay).let { if (it < 0.002f) 0f else it }
        rmsEnergy = (rmsEnergy * rmsDecay).let { if (it < 0.002f) 0f else it }
        leftEnergy = (leftEnergy * midDecay).let { if (it < 0.002f) 0f else it }
        centerEnergy = (centerEnergy * midDecay).let { if (it < 0.002f) 0f else it }
        rightEnergy = (rightEnergy * midDecay).let { if (it < 0.002f) 0f else it }
        stereoPan = (stereoPan * midDecay).let { if (it in -0.002f..0.002f) 0f else it }
        for (i in bands.indices) {
            val v = bands[i] * midDecay
            bands[i] = if (v < 0.002f) 0f else v
        }
        for (i in leftBands.indices) {
            leftBands[i] = (leftBands[i] * midDecay).let { if (it < 0.002f) 0f else it }
            centerBands[i] = (centerBands[i] * midDecay).let { if (it < 0.002f) 0f else it }
            rightBands[i] = (rightBands[i] * midDecay).let { if (it < 0.002f) 0f else it }
        }
    }

    fun isNearZero(): Boolean {
        if (bassImpact > 0.002f || subBassEnergy > 0.002f || midHighEnergy > 0.002f || rmsEnergy > 0.002f) return false
        if (leftEnergy > 0.002f || centerEnergy > 0.002f || rightEnergy > 0.002f) return false
        for (i in bands.indices) {
            if (bands[i] > 0.002f) return false
        }
        for (i in leftBands.indices) {
            if (leftBands[i] > 0.002f || centerBands[i] > 0.002f || rightBands[i] > 0.002f) return false
        }
        return true
    }
}

/**
 * 순수 Kotlin 실시간 오디오 DSP 분석기 (Hann 1024-샘플 제자리 Radix-2 FFT + 512-샘플 Hop).
 * Android 런타임에 의존하지 않아 단위 테스트에서 결정적으로 검증할 수 있습니다.
 */
class ReactiveSpectralAnalyzer(
    private val bandCount: Int = ReactiveAudioEngine.BAND_COUNT,
) {
    private val re = FloatArray(FFT_SIZE)
    private val im = FloatArray(FFT_SIZE)
    private val reS = FloatArray(FFT_SIZE)
    private val imS = FloatArray(FFT_SIZE)
    private val mag = FloatArray(HALF_FFT + 1)
    private val magL = FloatArray(HALF_FFT + 1)
    private val magC = FloatArray(HALF_FFT + 1)
    private val magR = FloatArray(HALF_FFT + 1)
    private val prevMag = FloatArray(HALF_FFT + 1)
    private val smoothBands = FloatArray(bandCount)

    private val spatialCount = ReactiveAudioEngine.SPATIAL_BAND_COUNT
    private val spatialLowBin = FloatArray(spatialCount)
    private val spatialHighBin = FloatArray(spatialCount)
    private val smoothLeftBands = FloatArray(spatialCount)
    private val smoothCenterBands = FloatArray(spatialCount)
    private val smoothRightBands = FloatArray(spatialCount)

    private var emaBass = 0f
    private var emaFlux = 0f
    private var bassEnv = 0f
    private var smoothSubBass = 0f
    private var smoothMidHigh = 0f
    private var smoothRms = 0f
    private var smoothLeftE = 0f
    private var smoothCenterE = 0f
    private var smoothRightE = 0f
    private var hasPrevMag = false

    private var cachedSampleRate = 0
    private val bandLowBin = FloatArray(bandCount)
    private val bandHighBin = FloatArray(bandCount)

    fun reset() {
        prevMag.fill(0f)
        smoothBands.fill(0f)
        smoothLeftBands.fill(0f)
        smoothCenterBands.fill(0f)
        smoothRightBands.fill(0f)
        emaBass = 0f
        emaFlux = 0f
        bassEnv = 0f
        smoothSubBass = 0f
        smoothMidHigh = 0f
        smoothRms = 0f
        smoothLeftE = 0f
        smoothCenterE = 0f
        smoothRightE = 0f
        hasPrevMag = false
    }

    private fun ensureBandTable(sampleRate: Int) {
        if (cachedSampleRate == sampleRate && sampleRate > 0) return
        val sr = sampleRate.coerceAtLeast(8_000)
        cachedSampleRate = sr
        val binHz = sr.toDouble() / FFT_SIZE

        val fMin = 32.0
        val fMax = min(15_000.0, sr * 0.46)
        val ratio = (fMax / fMin).pow(1.0 / bandCount)
        var f = fMin
        for (i in 0 until bandCount) {
            val next = f * ratio
            bandLowBin[i] = (f / binHz).toFloat().coerceIn(1f, HALF_FFT.toFloat())
            bandHighBin[i] = (next / binHz).toFloat().coerceIn(bandLowBin[i], HALF_FFT.toFloat())
            f = next
        }

        val sfMin = 35.0
        val sfMax = min(14_000.0, sr * 0.45)
        val sRatio = (sfMax / sfMin).pow(1.0 / spatialCount)
        var sf = sfMin
        for (i in 0 until spatialCount) {
            val next = sf * sRatio
            spatialLowBin[i] = (sf / binHz).toFloat().coerceIn(1f, HALF_FFT.toFloat())
            spatialHighBin[i] = (next / binHz).toFloat().coerceIn(spatialLowBin[i], HALF_FFT.toFloat())
            sf = next
        }
    }

    private fun runInPlaceFft(reArr: FloatArray, imArr: FloatArray) {
        var halfSize = 1
        var tableStep = FFT_SIZE shr 1
        while (halfSize < FFT_SIZE) {
            val step = halfSize shl 1
            var i = 0
            while (i < FFT_SIZE) {
                var t = 0
                for (j in 0 until halfSize) {
                    val a = i + j
                    val b = a + halfSize
                    val wr = COS_TAB[t]
                    val wi = SIN_TAB[t]
                    val tr = wr * reArr[b] - wi * imArr[b]
                    val ti = wr * imArr[b] + wi * reArr[b]
                    reArr[b] = reArr[a] - tr
                    imArr[b] = imArr[a] - ti
                    reArr[a] += tr
                    imArr[a] += ti
                    t += tableStep
                }
                i += step
            }
            halfSize = step
            tableStep = tableStep shr 1
        }
    }

    private fun sampleBandMagnitude(magSrc: FloatArray, lo: Float, hi: Float): Float =
        if (hi - lo < 1f) {
            val mid = (lo + hi) * 0.5f
            val k0 = mid.toInt().coerceIn(1, HALF_FFT - 1)
            val frac = (mid - k0).coerceIn(0f, 1f)
            magSrc[k0] + (magSrc[k0 + 1] - magSrc[k0]) * frac
        } else {
            val kStart = lo.toInt().coerceIn(1, HALF_FFT)
            val kEnd = hi.toInt().coerceIn(kStart, HALF_FFT)
            var peak = 0f
            var avg = 0f
            var cnt = 0
            for (k in kStart..kEnd) {
                val m = magSrc[k]
                if (m > peak) peak = m
                avg += m
                cnt++
            }
            if (cnt > 0) peak * 0.65f + (avg / cnt) * 0.35f else 0f
        }

    /**
     * 원형 슬라이딩 버퍼 [ring]에서 [startIdx]부터 [FFT_SIZE] 샘플을 읽어 FFT 및 지표 계산을 수행합니다.
     * [sideRing]이 주어지면 Side((L-R)/2) FFT를 추가 수행해 Left / Center / Right 공간 분리 스펙트럼도 계산합니다.
     */
    fun processCircularWindow(
        ring: FloatArray,
        ringMask: Int,
        startIdx: Int,
        sampleRate: Int,
        hopSamples: Int,
        timestampMs: Long,
        out: ReactiveAudioFrame,
        sideRing: FloatArray? = null,
    ) {
        val sr = sampleRate.coerceAtLeast(8_000)
        ensureBandTable(sr)
        val hopSec = hopSamples.toFloat() / sr

        // 1. 시간 영역 RMS + Hann 윈도우 적용 + 비트 리버스 배치
        var sumSq = 0.0
        for (i in 0 until FFT_SIZE) {
            val x = ring[(startIdx + i) and ringMask]
            sumSq += (x * x).toDouble()
            val dst = BIT_REV[i]
            re[dst] = x * HANN[i]
            im[dst] = 0f
        }

        // 2. 제자리(in-place) Radix-2 Cooley-Tukey FFT
        runInPlaceFft(re, im)

        // 3. 크기 스펙트럼 (Hann coherent gain 0.5 보정 -> 진폭 1.0 정현파 ≈ 1.0)
        val normScale = 4f / FFT_SIZE
        for (k in 0..HALF_FFT) {
            val r = re[k]
            val q = im[k]
            mag[k] = sqrt(r * r + q * q) * normScale
        }

        // 4. 전체 성량 에너지 (rmsEnergy): 느린 스무딩(τ = 0.55s)으로 사비/잔잔한 구간 구분
        val rms = sqrt((sumSq / FFT_SIZE).toFloat())
        val rmsDb = 20f * log10(rms + 1e-6f)
        val rmsNorm = ((rmsDb + 42f) / 36f).coerceIn(0f, 1f)
        val alphaRms = 1f - exp((-hopSec / 0.55f).toDouble()).toFloat()
        smoothRms += (rmsNorm - smoothRms) * alphaRms

        // 5. 저음 타격감 (bassImpact): 20~120Hz 구간 직전 0.40s 이동 평균 대비 급상승량(Spectral Flux) + Instant Attack / Exponential Decay
        val binHz = sr.toFloat() / FFT_SIZE
        var bassSum = 0f
        var fluxSum = 0f
        var bassWeight = 0f
        val maxBassBin = min(HALF_FFT, ((120f / binHz) + 1.5f).toInt())
        for (k in 1..maxBassBin) {
            val binLo = (k - 0.5f) * binHz
            val binHi = (k + 0.5f) * binHz
            val overlap = (min(binHi, 120f) - max(binLo, 20f)) / binHz
            if (overlap > 0f) {
                val m = mag[k]
                bassSum += m * overlap
                val diff = if (hasPrevMag) max(0f, m - prevMag[k]) else m
                fluxSum += diff * overlap
                bassWeight += overlap
            }
        }
        val denom = max(bassWeight, 0.5f)
        val bassE = bassSum / denom
        val bassF = fluxSum / denom

        // 직전 이동 평균(emaBass, emaFlux) 대비 순간 급상승 비율
        val surgeE = ((bassE - emaBass * 1.12f) / (emaBass + 0.08f)).coerceAtLeast(0f)
        val surgeF = ((bassF - emaFlux * 1.10f) / (emaFlux + 0.05f)).coerceAtLeast(0f)
        // 극저음량 노이즈(무음 구간) 오발 방지 게이트
        val noiseGate = ((bassE - 0.012f) / 0.055f).coerceIn(0f, 1f)
        val rawImpact = ((surgeE * 0.28f + surgeF * 0.36f) * noiseGate).coerceIn(0f, 1f)

        // Instant Attack / Exponential Decay (τ = 135ms)
        if (rawImpact >= bassEnv) {
            bassEnv = rawImpact
        } else {
            bassEnv *= exp((-hopSec / 0.135f).toDouble()).toFloat()
            if (bassEnv < 0.001f) bassEnv = 0f
        }

        // 이동 평균(0.40s)은 현재 프레임 타격 판정 이후 갱신
        val alphaEma = 1f - exp((-hopSec / 0.40f).toDouble()).toFloat()
        emaBass += (bassE - emaBass) * alphaEma
        emaFlux += (bassF - emaFlux) * alphaEma

        // 6. 중·고음 에너지 (midHighEnergy: 300Hz ~ 10kHz 보컬·기타·피아노·심벌)
        val mhStart = max(1, (300f / binHz).toInt())
        val mhEnd = min(HALF_FFT, (10_000f / binHz).toInt())
        var mhSq = 0f
        var mhCount = 0
        for (k in mhStart..mhEnd) {
            val m = mag[k]
            mhSq += m * m
            mhCount++
        }
        val mhRms = if (mhCount > 0) sqrt(mhSq / mhCount) else 0f
        val mhDb = 20f * log10(mhRms + 1e-6f)
        val mhNorm = ((mhDb + 54f) / 36f).coerceIn(0f, 1f)
        val mhTau = if (mhNorm > smoothMidHigh) 0.045f else 0.165f
        val alphaMh = 1f - exp((-hopSec / mhTau).toDouble()).toFloat()
        smoothMidHigh += (mhNorm - smoothMidHigh) * alphaMh

        // 6b. 극저음·저음 절대 지속 에너지 (20~95Hz 서브베이스 + 95~155Hz 로우베이스 바디)
        // 킥의 순간 급상승(bassImpact)과 달리, 808 베이스·드롭 등 계속 깔리는 극저음을 유지해 서브우퍼 연속 햅틱을 구동합니다.
        var subSq = 0f
        var subW = 0f
        var bodySq = 0f
        var bodyW = 0f
        val maxLowBin = min(HALF_FFT, ((160f / binHz) + 1.5f).toInt())
        for (k in 1..maxLowBin) {
            val binLo = (k - 0.5f) * binHz
            val binHi = (k + 0.5f) * binHz
            val m = mag[k]
            val m2 = m * m
            val subOv = (min(binHi, 95f) - max(binLo, 20f)) / binHz
            if (subOv > 0f) {
                subSq += m2 * subOv
                subW += subOv
            }
            val bodyOv = (min(binHi, 155f) - max(binLo, 95f)) / binHz
            if (bodyOv > 0f) {
                bodySq += m2 * bodyOv
                bodyW += bodyOv
            }
        }
        val subRms = if (subW > 0.01f) sqrt(subSq / subW) else 0f
        val bodyRms = if (bodyW > 0.01f) sqrt(bodySq / bodyW) else 0f
        val subDb = 20f * log10(subRms + 1e-6f)
        val bodyDb = 20f * log10(bodyRms + 1e-6f)
        val subNorm = ((subDb + 34f) / 24f).coerceIn(0f, 1f)
        val bodyNorm = ((bodyDb + 34f) / 24f).coerceIn(0f, 1f)
        val lowLevel = subRms * 0.78f + bodyRms * 0.22f
        val subGate = ((lowLevel - 0.028f) / 0.088f).coerceIn(0f, 1f)
        val lowDominance = ((lowLevel / (mhRms * 0.85f + 0.024f)) - 0.30f).coerceIn(0f, 1f)
        val rawSub = ((subNorm * 0.78f + bodyNorm * 0.22f) * subGate * (0.42f + 0.58f * lowDominance)).coerceIn(0f, 1f)
        val subTau = if (rawSub > smoothSubBass) 0.020f else 0.085f
        val alphaSub = 1f - exp((-hopSec / subTau).toDouble()).toFloat()
        smoothSubBass += (rawSub - smoothSubBass) * alphaSub
        if (smoothSubBass < 0.002f) smoothSubBass = 0f

        // 7. 스펙트럼용 40개 로그 주파수 밴드
        val bandAttack = 1f - exp((-hopSec / 0.025f).toDouble()).toFloat()
        val bandRelease = 1f - exp((-hopSec / 0.125f).toDouble()).toFloat()
        for (i in 0 until bandCount) {
            val lo = bandLowBin[i]
            val hi = bandHighBin[i]
            val rawMag: Float = if (hi - lo < 1f) {
                val mid = (lo + hi) * 0.5f
                val k0 = mid.toInt().coerceIn(1, HALF_FFT - 1)
                val frac = (mid - k0).coerceIn(0f, 1f)
                mag[k0] + (mag[k0 + 1] - mag[k0]) * frac
            } else {
                val kStart = lo.toInt().coerceIn(1, HALF_FFT)
                val kEnd = hi.toInt().coerceIn(kStart, HALF_FFT)
                var peak = 0f
                var avg = 0f
                var cnt = 0
                for (k in kStart..kEnd) {
                    val m = mag[k]
                    if (m > peak) peak = m
                    avg += m
                    cnt++
                }
                if (cnt > 0) peak * 0.65f + (avg / cnt) * 0.35f else 0f
            }
            // 고역대 감쇠를 보정하는 완만한 스펙트럼 틸트
            val tilt = 1f + 0.85f * (i.toFloat() / (bandCount - 1).coerceAtLeast(1))
            val db = 20f * log10(rawMag * tilt + 1e-6f)
            val target = ((db + 56f) / 42f).coerceIn(0f, 1f)
            val prev = smoothBands[i]
            val a = if (target > prev) bandAttack else bandRelease
            val next = prev + (target - prev) * a
            smoothBands[i] = if (next < 0.002f) 0f else next
            out.bands[i] = smoothBands[i]
        }

        // 다음 프레임 Spectral Flux 계산용 스펙트럼 백업
        System.arraycopy(mag, 0, prevMag, 0, mag.size)
        hasPrevMag = true

        // 8. 스테레오 Left / Center / Right 분리 스펙트럼 & 에너지 (공간 비주얼라이저 활성 시)
        if (sideRing != null) {
            for (i in 0 until FFT_SIZE) {
                val sx = sideRing[(startIdx + i) and ringMask]
                val dst = BIT_REV[i]
                reS[dst] = sx * HANN[i]
                imS[dst] = 0f
            }
            runInPlaceFft(reS, imS)

            for (k in 1..HALF_FFT) {
                val rL = re[k] + reS[k]
                val iL = im[k] + imS[k]
                val rR = re[k] - reS[k]
                val iR = im[k] - imS[k]
                val mL = sqrt(rL * rL + iL * iL) * normScale
                val mR = sqrt(rR * rR + iR * iR) * normScale
                val mM = mag[k]
                val mS = sqrt(reS[k] * reS[k] + imS[k] * imS[k]) * normScale
                // 위상 정합 팬텀 센터 + 비대칭 성분에 의한 좌/우 분리
                val cMag = max(0f, mM - mS * 0.92f)
                val lMag = max(0f, mL - mR) * 0.72f + max(0f, mL - cMag) * 0.28f
                val rMag = max(0f, mR - mL) * 0.72f + max(0f, mR - cMag) * 0.28f
                magL[k] = lMag
                magC[k] = cMag
                magR[k] = rMag
            }

            val spAttack = 1f - exp((-hopSec / 0.022f).toDouble()).toFloat()
            val spRelease = 1f - exp((-hopSec / 0.115f).toDouble()).toFloat()
            var sumL = 0f
            var sumC = 0f
            var sumR = 0f
            var wSum = 0f

            for (i in 0 until spatialCount) {
                val lo = spatialLowBin[i]
                val hi = spatialHighBin[i]
                val tilt = 1f + 0.72f * (i.toFloat() / (spatialCount - 1).coerceAtLeast(1))

                val rawL = sampleBandMagnitude(magL, lo, hi)
                val rawC = sampleBandMagnitude(magC, lo, hi)
                val rawR = sampleBandMagnitude(magR, lo, hi)

                val tgtL = ((20f * log10(rawL * tilt + 1e-6f) + 54f) / 40f).coerceIn(0f, 1f)
                val tgtC = ((20f * log10(rawC * tilt + 1e-6f) + 54f) / 40f).coerceIn(0f, 1f)
                val tgtR = ((20f * log10(rawR * tilt + 1e-6f) + 54f) / 40f).coerceIn(0f, 1f)

                val nxtL = smoothLeftBands[i] + (tgtL - smoothLeftBands[i]) * if (tgtL > smoothLeftBands[i]) spAttack else spRelease
                val nxtC = smoothCenterBands[i] + (tgtC - smoothCenterBands[i]) * if (tgtC > smoothCenterBands[i]) spAttack else spRelease
                val nxtR = smoothRightBands[i] + (tgtR - smoothRightBands[i]) * if (tgtR > smoothRightBands[i]) spAttack else spRelease

                smoothLeftBands[i] = if (nxtL < 0.002f) 0f else nxtL
                smoothCenterBands[i] = if (nxtC < 0.002f) 0f else nxtC
                smoothRightBands[i] = if (nxtR < 0.002f) 0f else nxtR

                out.leftBands[i] = smoothLeftBands[i]
                out.centerBands[i] = smoothCenterBands[i]
                out.rightBands[i] = smoothRightBands[i]

                // 저음·보컬 중역 가중치로 직관적인 공간 에너지 계산
                val bw = if (i in 2..11) 1.25f else 0.85f
                sumL += smoothLeftBands[i] * bw
                sumC += smoothCenterBands[i] * bw
                sumR += smoothRightBands[i] * bw
                wSum += bw
            }

            val normDiv = max(wSum, 1f)
            val lRaw = (sumL / normDiv).coerceIn(0f, 1f)
            val cRaw = (sumC / normDiv).coerceIn(0f, 1f)
            val rRaw = (sumR / normDiv).coerceIn(0f, 1f)

            val eAttack = 1f - exp((-hopSec / 0.028f).toDouble()).toFloat()
            val eRelease = 1f - exp((-hopSec / 0.125f).toDouble()).toFloat()
            smoothLeftE += (lRaw - smoothLeftE) * if (lRaw > smoothLeftE) eAttack else eRelease
            smoothCenterE += (cRaw - smoothCenterE) * if (cRaw > smoothCenterE) eAttack else eRelease
            smoothRightE += (rRaw - smoothRightE) * if (rRaw > smoothRightE) eAttack else eRelease

            out.leftEnergy = smoothLeftE.coerceIn(0f, 1f)
            out.centerEnergy = smoothCenterE.coerceIn(0f, 1f)
            out.rightEnergy = smoothRightE.coerceIn(0f, 1f)
            out.stereoPan = ((smoothRightE - smoothLeftE) / (smoothLeftE + smoothRightE + smoothCenterE * 0.35f + 0.08f)).coerceIn(-1f, 1f)
        } else {
            out.leftEnergy = 0f
            out.centerEnergy = 0f
            out.rightEnergy = 0f
            out.stereoPan = 0f
        }

        out.bassImpact = bassEnv.coerceIn(0f, 1f)
        out.subBassEnergy = smoothSubBass.coerceIn(0f, 1f)
        out.midHighEnergy = smoothMidHigh.coerceIn(0f, 1f)
        out.rmsEnergy = smoothRms.coerceIn(0f, 1f)
        out.timestampMs = timestampMs
    }

    companion object {
        const val FFT_SIZE = 1024
        const val HALF_FFT = FFT_SIZE / 2
        const val HOP_SIZE = 512

        private val HANN = FloatArray(FFT_SIZE) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
        }

        private val BIT_REV = IntArray(FFT_SIZE) { i ->
            var x = i
            var r = 0
            for (b in 0 until 10) {
                r = (r shl 1) or (x and 1)
                x = x ushr 1
            }
            r
        }

        private val COS_TAB = FloatArray(HALF_FFT) { k -> cos(-2.0 * PI * k / FFT_SIZE).toFloat() }
        private val SIN_TAB = FloatArray(HALF_FFT) { k -> sin(-2.0 * PI * k / FFT_SIZE).toFloat() }
    }
}

/**
 * 타임스탬프가 기록된 FFT 프레임 링 버퍼 (Lock-Free Sequence-Lock 읽기, 256슬롯 ≈ 2.7초 커버).
 * 오디오 버퍼 선행 시간을 고정 상수 없이 UI 재생 시점(`playheadMs`)과 자동 동기화합니다.
 */
class TimestampedFftRingBuffer(
    private val capacity: Int = 256,
    private val bandCount: Int = ReactiveAudioEngine.BAND_COUNT,
) {
    private val mask = capacity - 1
    private val spatialCount = ReactiveAudioEngine.SPATIAL_BAND_COUNT

    init {
        require(capacity > 0 && (capacity and mask) == 0) { "capacity must be a power of 2" }
    }

    private class Slot(bandCount: Int, spatialCount: Int) {
        @Volatile var seq: Int = 0
        var timestampMs: Long = Long.MIN_VALUE
        var mediaIdHash: Int = 0
        var flushGen: Int = -1
        var bassImpact: Float = 0f
        var subBassEnergy: Float = 0f
        var midHighEnergy: Float = 0f
        var rmsEnergy: Float = 0f
        var leftEnergy: Float = 0f
        var centerEnergy: Float = 0f
        var rightEnergy: Float = 0f
        var stereoPan: Float = 0f
        val bands: FloatArray = FloatArray(bandCount)
        val leftBands: FloatArray = FloatArray(spatialCount)
        val centerBands: FloatArray = FloatArray(spatialCount)
        val rightBands: FloatArray = FloatArray(spatialCount)
    }

    private val slots = Array(capacity) { Slot(bandCount, spatialCount) }
    private val writeCount = AtomicLong(0L)

    // UI 스레드 단일 소비자용 스크래치 버퍼 (할당 0)
    private val beforeBands = FloatArray(bandCount)
    private val afterBands = FloatArray(bandCount)
    private val beforeLeftBands = FloatArray(spatialCount)
    private val afterLeftBands = FloatArray(spatialCount)
    private val beforeCenterBands = FloatArray(spatialCount)
    private val afterCenterBands = FloatArray(spatialCount)
    private val beforeRightBands = FloatArray(spatialCount)
    private val afterRightBands = FloatArray(spatialCount)

    fun clear() {
        for (slot in slots) {
            val s = slot.seq
            slot.seq = s + 1
            slot.timestampMs = Long.MIN_VALUE
            slot.flushGen = -1
            slot.mediaIdHash = 0
            slot.seq = s + 2
        }
        writeCount.set(0L)
    }

    fun publish(frame: ReactiveAudioFrame, mediaIdHash: Int, flushGen: Int) {
        val idx = (writeCount.get() and mask.toLong()).toInt()
        val slot = slots[idx]
        val s = slot.seq
        slot.seq = s + 1 // odd = writing
        slot.timestampMs = frame.timestampMs
        slot.mediaIdHash = mediaIdHash
        slot.flushGen = flushGen
        slot.bassImpact = frame.bassImpact
        slot.subBassEnergy = frame.subBassEnergy
        slot.midHighEnergy = frame.midHighEnergy
        slot.rmsEnergy = frame.rmsEnergy
        slot.leftEnergy = frame.leftEnergy
        slot.centerEnergy = frame.centerEnergy
        slot.rightEnergy = frame.rightEnergy
        slot.stereoPan = frame.stereoPan
        System.arraycopy(frame.bands, 0, slot.bands, 0, bandCount)
        System.arraycopy(frame.leftBands, 0, slot.leftBands, 0, spatialCount)
        System.arraycopy(frame.centerBands, 0, slot.centerBands, 0, spatialCount)
        System.arraycopy(frame.rightBands, 0, slot.rightBands, 0, spatialCount)
        slot.seq = s + 2 // even = committed
        writeCount.incrementAndGet()
    }

    /**
     * [playheadMs] 시점과 가장 가까운 전/후 FFT 프레임을 찾아 선형 보간 결과를 [out]에 기록합니다.
     * 일치하는 유효 프레임이 없으면 false를 반환합니다.
     */
    fun sampleAt(playheadMs: Long, mediaIdHash: Int, expectedFlushGen: Int, out: ReactiveAudioFrame): Boolean {
        val total = writeCount.get()
        if (total <= 0L) return false
        val scanCount = min(total, capacity.toLong()).toInt()

        var hasBefore = false
        var beforeTs = Long.MIN_VALUE
        var beforeBass = 0f
        var beforeSub = 0f
        var beforeMid = 0f
        var beforeRms = 0f
        var beforeL = 0f
        var beforeC = 0f
        var beforeR = 0f
        var beforePan = 0f

        var hasAfter = false
        var afterTs = Long.MAX_VALUE
        var afterBass = 0f
        var afterSub = 0f
        var afterMid = 0f
        var afterRms = 0f
        var afterL = 0f
        var afterC = 0f
        var afterR = 0f
        var afterPan = 0f

        // 최신 슬롯부터 역순 탐색 (보통 최근 수십 개 안에 playheadMs가 위치)
        for (offset in 0 until scanCount) {
            val slot = slots[((total - 1L - offset) and mask.toLong()).toInt()]
            val s1 = slot.seq
            if ((s1 and 1) != 0) continue // 작성 중 슬롯 건너뜀

            val fg = slot.flushGen
            val mh = slot.mediaIdHash
            val ts = slot.timestampMs
            if (fg != expectedFlushGen || ts == Long.MIN_VALUE) continue
            if (mediaIdHash != 0 && mh != 0 && mh != mediaIdHash) continue

            val b = slot.bassImpact
            val sb = slot.subBassEnergy
            val m = slot.midHighEnergy
            val r = slot.rmsEnergy
            val le = slot.leftEnergy
            val ce = slot.centerEnergy
            val reVal = slot.rightEnergy
            val pan = slot.stereoPan

            if (ts <= playheadMs) {
                if (!hasBefore || ts > beforeTs) {
                    System.arraycopy(slot.bands, 0, beforeBands, 0, bandCount)
                    System.arraycopy(slot.leftBands, 0, beforeLeftBands, 0, spatialCount)
                    System.arraycopy(slot.centerBands, 0, beforeCenterBands, 0, spatialCount)
                    System.arraycopy(slot.rightBands, 0, beforeRightBands, 0, spatialCount)
                    val s2 = slot.seq
                    if (s1 == s2) {
                        hasBefore = true
                        beforeTs = ts
                        beforeBass = b
                        beforeSub = sb
                        beforeMid = m
                        beforeRms = r
                        beforeL = le
                        beforeC = ce
                        beforeR = reVal
                        beforePan = pan
                        // 이미 playhead 직전과 직후를 모두 찾았으면 더 과거는 볼 필요 없음
                        if (hasAfter && playheadMs - beforeTs <= 30L) break
                    }
                }
            } else {
                if (!hasAfter || ts < afterTs) {
                    System.arraycopy(slot.bands, 0, afterBands, 0, bandCount)
                    System.arraycopy(slot.leftBands, 0, afterLeftBands, 0, spatialCount)
                    System.arraycopy(slot.centerBands, 0, afterCenterBands, 0, spatialCount)
                    System.arraycopy(slot.rightBands, 0, afterRightBands, 0, spatialCount)
                    val s2 = slot.seq
                    if (s1 == s2) {
                        hasAfter = true
                        afterTs = ts
                        afterBass = b
                        afterSub = sb
                        afterMid = m
                        afterRms = r
                        afterL = le
                        afterC = ce
                        afterR = reVal
                        afterPan = pan
                    }
                }
            }
        }

        return when {
            hasBefore && hasAfter -> {
                val span = afterTs - beforeTs
                if (span in 1L..160L) {
                    val t = ((playheadMs - beforeTs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
                    out.bassImpact = beforeBass + (afterBass - beforeBass) * t
                    out.subBassEnergy = beforeSub + (afterSub - beforeSub) * t
                    out.midHighEnergy = beforeMid + (afterMid - beforeMid) * t
                    out.rmsEnergy = beforeRms + (afterRms - beforeRms) * t
                    out.leftEnergy = beforeL + (afterL - beforeL) * t
                    out.centerEnergy = beforeC + (afterC - beforeC) * t
                    out.rightEnergy = beforeR + (afterR - beforeR) * t
                    out.stereoPan = beforePan + (afterPan - beforePan) * t
                    for (i in 0 until bandCount) {
                        out.bands[i] = beforeBands[i] + (afterBands[i] - beforeBands[i]) * t
                    }
                    for (i in 0 until spatialCount) {
                        out.leftBands[i] = beforeLeftBands[i] + (afterLeftBands[i] - beforeLeftBands[i]) * t
                        out.centerBands[i] = beforeCenterBands[i] + (afterCenterBands[i] - beforeCenterBands[i]) * t
                        out.rightBands[i] = beforeRightBands[i] + (afterRightBands[i] - beforeRightBands[i]) * t
                    }
                    out.timestampMs = playheadMs
                    true
                } else if (playheadMs - beforeTs <= 120L) {
                    out.bassImpact = beforeBass
                    out.subBassEnergy = beforeSub
                    out.midHighEnergy = beforeMid
                    out.rmsEnergy = beforeRms
                    out.leftEnergy = beforeL
                    out.centerEnergy = beforeC
                    out.rightEnergy = beforeR
                    out.stereoPan = beforePan
                    System.arraycopy(beforeBands, 0, out.bands, 0, bandCount)
                    System.arraycopy(beforeLeftBands, 0, out.leftBands, 0, spatialCount)
                    System.arraycopy(beforeCenterBands, 0, out.centerBands, 0, spatialCount)
                    System.arraycopy(beforeRightBands, 0, out.rightBands, 0, spatialCount)
                    out.timestampMs = beforeTs
                    true
                } else {
                    false
                }
            }
            hasBefore && (playheadMs - beforeTs) in 0L..120L -> {
                out.bassImpact = beforeBass
                out.subBassEnergy = beforeSub
                out.midHighEnergy = beforeMid
                out.rmsEnergy = beforeRms
                out.leftEnergy = beforeL
                out.centerEnergy = beforeC
                out.rightEnergy = beforeR
                out.stereoPan = beforePan
                System.arraycopy(beforeBands, 0, out.bands, 0, bandCount)
                System.arraycopy(beforeLeftBands, 0, out.leftBands, 0, spatialCount)
                System.arraycopy(beforeCenterBands, 0, out.centerBands, 0, spatialCount)
                System.arraycopy(beforeRightBands, 0, out.rightBands, 0, spatialCount)
                out.timestampMs = beforeTs
                true
            }
            hasAfter && (afterTs - playheadMs) in 0L..120L -> {
                out.bassImpact = afterBass
                out.subBassEnergy = afterSub
                out.midHighEnergy = afterMid
                out.rmsEnergy = afterRms
                out.leftEnergy = afterL
                out.centerEnergy = afterC
                out.rightEnergy = afterR
                out.stereoPan = afterPan
                System.arraycopy(afterBands, 0, out.bands, 0, bandCount)
                System.arraycopy(afterLeftBands, 0, out.leftBands, 0, spatialCount)
                System.arraycopy(afterCenterBands, 0, out.centerBands, 0, spatialCount)
                System.arraycopy(afterRightBands, 0, out.rightBands, 0, spatialCount)
                out.timestampMs = afterTs
                true
            }
            else -> false
        }
    }
}

/**
 * 실시간 오디오 분석 싱글톤 엔진:
 * - 오디오 스레드 -> Lock-Free SPSC PCM 링 버퍼 -> 전용 백그라운드 FFT 워커 스레드 -> 타임스탬프 FFT 링 버퍼 -> UI 120fps 조회.
 * - 리스너가 0이면 PCM 복사 및 워커 스레드를 즉시 정지(park)해 CPU 0% 유지.
 */
object ReactiveAudioEngine {
    const val BAND_COUNT = 40
    const val SPATIAL_BAND_COUNT = 16
    private const val PCM_RING_CAP = 32_768
    private const val PCM_RING_MASK = PCM_RING_CAP - 1
    private const val CHUNK_CAP = 512
    private const val CHUNK_MASK = CHUNK_CAP - 1

    private class PcmChunkMeta {
        var sampleStartIdx: Long = 0L
        var frameCount: Int = 0
        var startMediaTimeMs: Long = 0L
        var sampleRate: Int = 48_000
        var mediaIdHash: Int = 0
        var flushGen: Int = 0
    }

    private val listeners = AtomicInteger(0)
    private val spatialListeners = AtomicInteger(0)
    private val flushGeneration = AtomicInteger(1)

    // SPSC PCM + 청크 메타데이터 링 버퍼 (생산자: 오디오 스레드, 소비자: FFT 워커)
    private val pcmRing = FloatArray(PCM_RING_CAP)
    private val pcmSideRing = FloatArray(PCM_RING_CAP)
    private val pcmWriteIdx = AtomicLong(0L)
    private val pcmReadIdx = AtomicLong(0L)
    private val chunkRing = Array(CHUNK_CAP) { PcmChunkMeta() }
    private val chunkWriteIdx = AtomicLong(0L)
    private val chunkReadIdx = AtomicLong(0L)

    // 타임스탬프 동기화 FFT 결과 링 버퍼 (512슬롯 ≈ 5.4초 커버로 대용량 PCM 오디오 버퍼 선행 구간까지 누락 없이 동기화)
    private val fftRing = TimestampedFftRingBuffer(capacity = 512, bandCount = BAND_COUNT)

    @Volatile private var workerThread: Thread? = null

    val isListening: Boolean get() = listeners.get() > 0
    val isSpatialListening: Boolean get() = spatialListeners.get() > 0
    val currentFlushGen: Int get() = flushGeneration.get()

    /** UI가 비주얼라이저 표시를 시작할 때 호출 (짝을 맞춰 반드시 [release] 호출). */
    fun acquire() {
        val prev = listeners.getAndIncrement()
        if (prev == 0) {
            ensureWorkerStarted()
            LockSupport.unpark(workerThread)
        }
    }

    /** UI가 비주얼라이저를 끌 때(Off, 시트 덮임, 가사/대기열, 미니 플레이어 축소, 백그라운드) 호출. */
    fun release() {
        val now = listeners.decrementAndGet()
        if (now <= 0) {
            if (now < 0) listeners.set(0)
            fftRing.clear()
        }
    }

    /** 공간(스테레오 분리) 비주얼라이저가 켜질 때 Side 채널 분석을 활성화합니다 (짝을 맞춰 반드시 [releaseSpatial] 호출). */
    fun acquireSpatial() {
        spatialListeners.getAndIncrement()
    }

    /** 공간 비주얼라이저가 꺼질 때 Side 채널 FFT 연산을 중단합니다. */
    fun releaseSpatial() {
        val now = spatialListeners.decrementAndGet()
        if (now < 0) spatialListeners.set(0)
    }

    /** ExoPlayer 탐색/트랙 전환으로 오디오 파이프라인이 flush될 때 호출. */
    fun onStreamFlush() {
        flushGeneration.incrementAndGet()
        fftRing.clear()
        if (isListening) LockSupport.unpark(workerThread)
    }

    /** 오디오 스레드에서 호출: 스테레오/다채널 PCM을 Mid + Side Float으로 다운믹스해 SPSC 링 버퍼에 기록 (할당 0, 락 0). */
    internal fun pushPcmBuffer(
        src: ByteBuffer,
        frames: Int,
        channels: Int,
        isFloat: Boolean,
        startMediaTimeMs: Long,
        sampleRate: Int,
        mediaIdHash: Int,
        flushGen: Int,
    ) {
        if (!isListening || frames <= 0 || channels <= 0) return

        val cw = chunkWriteIdx.get()
        val cr = chunkReadIdx.get()
        if (cw - cr >= CHUNK_CAP - 2) return // 워커 일시 지연 시 오디오 스레드 절대 블로킹 금지

        val pw = pcmWriteIdx.get()
        val pr = pcmReadIdx.get()
        val freeSamples = (PCM_RING_CAP - 64) - (pw - pr).toInt()
        if (freeSamples <= 0) return
        val toWrite = min(frames, freeSamples)

        val invCh = 1f / channels
        var idx = pw
        if (isFloat) {
            for (f in 0 until toWrite) {
                val ringIdx = (idx and PCM_RING_MASK.toLong()).toInt()
                if (channels >= 2) {
                    val ch0 = src.float
                    val ch1 = src.float
                    var sum = ch0 + ch1
                    for (c in 2 until channels) sum += src.float
                    pcmRing[ringIdx] = sum * invCh
                    pcmSideRing[ringIdx] = (ch0 - ch1) * 0.5f
                } else {
                    pcmRing[ringIdx] = src.float
                    pcmSideRing[ringIdx] = 0f
                }
                idx++
            }
        } else {
            val scale = invCh / 32768f
            val sideScale = 0.5f / 32768f
            for (f in 0 until toWrite) {
                val ringIdx = (idx and PCM_RING_MASK.toLong()).toInt()
                if (channels >= 2) {
                    val ch0 = src.short.toFloat()
                    val ch1 = src.short.toFloat()
                    var sum = ch0 + ch1
                    for (c in 2 until channels) sum += src.short.toFloat()
                    pcmRing[ringIdx] = sum * scale
                    pcmSideRing[ringIdx] = (ch0 - ch1) * sideScale
                } else {
                    pcmRing[ringIdx] = src.short.toFloat() * scale
                    pcmSideRing[ringIdx] = 0f
                }
                idx++
            }
        }

        val meta = chunkRing[(cw and CHUNK_MASK.toLong()).toInt()]
        meta.sampleStartIdx = pw
        meta.frameCount = toWrite
        meta.startMediaTimeMs = startMediaTimeMs
        meta.sampleRate = sampleRate
        meta.mediaIdHash = mediaIdHash
        meta.flushGen = flushGen

        pcmWriteIdx.set(pw + toWrite)
        chunkWriteIdx.set(cw + 1L)
        LockSupport.unpark(workerThread)
    }

    /**
     * UI 120fps 렌더 루프에서 호출: 보간된 `ExoPlayer.currentPosition`([playheadMs])과 일치하는 FFT 프레임을 자동 동기화 조회.
     */
    fun sampleAt(playheadMs: Long, mediaIdHash: Int, out: ReactiveAudioFrame): Boolean {
        if (!isListening) return false
        return fftRing.sampleAt(playheadMs, mediaIdHash, flushGeneration.get(), out)
    }

    private fun ensureWorkerStarted() {
        if (workerThread != null) return
        synchronized(this) {
            if (workerThread != null) return
            val t = Thread(::workerLoop, "PrismReactiveFFT").apply {
                isDaemon = true
                start()
            }
            workerThread = t
        }
    }

    private fun workerLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT) }
        val analyzer = ReactiveSpectralAnalyzer(BAND_COUNT)
        val slideRing = FloatArray(ReactiveSpectralAnalyzer.FFT_SIZE)
        val slideSideRing = FloatArray(ReactiveSpectralAnalyzer.FFT_SIZE)
        val slideMask = ReactiveSpectralAnalyzer.FFT_SIZE - 1
        val scratchFrame = ReactiveAudioFrame(BAND_COUNT)

        var slideWrite = 0
        var slideFilled = 0
        var hopAccum = 0
        var activeGen = -1
        var activeMediaIdHash = 0

        while (true) {
            if (!isListening) {
                // 비활성화 시 남은 오래된 청크를 비우고 완전히 대기 (0% CPU)
                while (chunkReadIdx.get() < chunkWriteIdx.get()) {
                    val crDrain = chunkReadIdx.get()
                    val m = chunkRing[(crDrain and CHUNK_MASK.toLong()).toInt()]
                    pcmReadIdx.set(m.sampleStartIdx + m.frameCount)
                    chunkReadIdx.set(crDrain + 1L)
                }
                slideWrite = 0
                slideFilled = 0
                hopAccum = 0
                activeGen = -1
                slideSideRing.fill(0f)
                analyzer.reset()
                LockSupport.park()
                continue
            }

            val cr = chunkReadIdx.get()
            val cw = chunkWriteIdx.get()
            if (cr >= cw) {
                LockSupport.parkNanos(4_000_000L) // 4ms 안전 대기 (unpark로 즉시 깨어남)
                continue
            }

            val meta = chunkRing[(cr and CHUNK_MASK.toLong()).toInt()]
            val latestGen = flushGeneration.get()
            if (meta.flushGen < latestGen) {
                // 탐색(seek) 이전의 오래된 청크 즉시 폐기
                pcmReadIdx.set(meta.sampleStartIdx + meta.frameCount)
                chunkReadIdx.set(cr + 1L)
                continue
            }

            if (meta.flushGen != activeGen) {
                activeGen = meta.flushGen
                activeMediaIdHash = meta.mediaIdHash
                slideWrite = 0
                slideFilled = 0
                hopAccum = 0
                slideSideRing.fill(0f)
                analyzer.reset()
            } else if (meta.mediaIdHash != activeMediaIdHash) {
                // 갭리스 다음 곡 전환: 기존 FFT 링 버퍼는 유지해 이전 곡 끝부분 재생이 끊기지 않게 함
                activeMediaIdHash = meta.mediaIdHash
            }

            val sr = meta.sampleRate.coerceAtLeast(8_000)
            val startIdx = meta.sampleStartIdx
            val count = meta.frameCount
            val chunkStartMs = meta.startMediaTimeMs
            val halfWinMs = (ReactiveSpectralAnalyzer.FFT_SIZE / 2) * 1000L / sr

            for (i in 0 until count) {
                val pIdx = ((startIdx + i) and PCM_RING_MASK.toLong()).toInt()
                val sIdx = slideWrite and slideMask
                slideRing[sIdx] = pcmRing[pIdx]
                slideSideRing[sIdx] = pcmSideRing[pIdx]
                slideWrite++
                if (slideFilled < ReactiveSpectralAnalyzer.FFT_SIZE) slideFilled++
                hopAccum++

                if (slideFilled >= ReactiveSpectralAnalyzer.FFT_SIZE && hopAccum >= ReactiveSpectralAnalyzer.HOP_SIZE) {
                    hopAccum = 0
                    // Hann 윈도우의 중심 시점을 프레임 타임스탬프로 사용하여 박자 정합도 극대화 (±5ms)
                    val sampleEndMs = chunkStartMs + ((i + 1).toLong() * 1000L / sr)
                    val centerMs = (sampleEndMs - halfWinMs).coerceAtLeast(0L)
                    val winStart = (slideWrite - ReactiveSpectralAnalyzer.FFT_SIZE) and slideMask
                    analyzer.processCircularWindow(
                        ring = slideRing,
                        ringMask = slideMask,
                        startIdx = winStart,
                        sampleRate = sr,
                        hopSamples = ReactiveSpectralAnalyzer.HOP_SIZE,
                        timestampMs = centerMs,
                        out = scratchFrame,
                        sideRing = if (isSpatialListening) slideSideRing else null,
                    )
                    if (activeGen == flushGeneration.get()) {
                        fftRing.publish(scratchFrame, activeMediaIdHash, activeGen)
                    }
                }
            }

            pcmReadIdx.set(startIdx + count)
            chunkReadIdx.set(cr + 1L)
        }
    }
}

/**
 * Media3 ExoPlayer AudioProcessor 파이프라인에서 PCM을 직접 추출해 [ReactiveAudioEngine]으로 공급합니다.
 * - `BaseAudioProcessor.onFlush(StreamMetadata)` + `EdgeSilenceProcessor.skippedFrames`로 누적 샘플 미디어 타임스탬프를 정확히 추적.
 * - `EdgeSilenceProcessor`와 동일한 `periodFrames` 롤오버로 갭리스 곡 전환 시에도 타임스탬프를 끊김 없이 유지.
 * - `RECORD_AUDIO` 권한 및 Android `Visualizer` API 미사용.
 */
@UnstableApi
class ReactiveAudioProcessor(
    private val skippedFrames: () -> Long = { 0L },
) : BaseAudioProcessor() {

    @Volatile var repeatMode: Int = Player.REPEAT_MODE_OFF
    @Volatile var shuffle: Boolean = false

    private var rate: Int = 48_000
    private var channels: Int = 2
    private var isFloat: Boolean = false
    private var frameBytes: Int = 4

    private var timeline: Timeline? = null
    @Volatile private var pendingTimeline: Timeline? = null
    private var periodUid: Any? = null
    private var periodFrames: Long = -1L
    /** 마지막 flush 이후 누적된 입력 기준 프레임 수(출력 프레임 + 앞단 무음 스킵 프레임)의 현재 period 시작점 오프셋. */
    private var periodStartStreamFrame: Long = 0L
    /** 마지막 flush 이후 이 프로세서에 도착한 누적 출력 프레임 수. */
    private var receivedFramesSinceFlush: Long = 0L
    private var flushOffsetFrames: Long = 0L
    private var mediaIdHash: Int = 0
    private val periodTmp = Timeline.Period()
    private val windowTmp = Timeline.Window()

    fun timelineChanged(newTimeline: Timeline) {
        pendingTimeline = newTimeline
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        rate = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        isFloat = enc == C.ENCODING_PCM_FLOAT
        frameBytes = (if (isFloat) 4 else 2) * channels
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        pendingTimeline = null
        timeline = streamMetadata.timeline.takeIf { !it.isEmpty }
        periodUid = streamMetadata.periodUid
        flushOffsetFrames = if (streamMetadata.positionOffsetUs == C.TIME_UNSET) {
            0L
        } else {
            streamMetadata.positionOffsetUs * rate / 1_000_000L
        }
        receivedFramesSinceFlush = 0L
        periodStartStreamFrame = 0L
        identifyPeriod()
        ReactiveAudioEngine.onStreamFlush()
    }

    override fun onReset() {
        timeline = null
        pendingTimeline = null
        periodUid = null
        periodFrames = -1L
        periodStartStreamFrame = 0L
        receivedFramesSinceFlush = 0L
        flushOffsetFrames = 0L
        mediaIdHash = 0
        ReactiveAudioEngine.onStreamFlush()
    }

    private fun identifyPeriod() {
        periodFrames = -1L
        mediaIdHash = 0
        val tl = timeline ?: return
        val index = periodUid?.let { tl.getIndexOfPeriod(it) }?.takeIf { it != C.INDEX_UNSET } ?: return
        val period = tl.getPeriod(index, periodTmp)
        val window = tl.getWindow(period.windowIndex, windowTmp)
        mediaIdHash = window.mediaItem.mediaId.hashCode()
        periodFrames = if (period.durationUs == C.TIME_UNSET) -1L else period.durationUs * rate / 1_000_000L
    }

    private fun advanceToNextPeriod() {
        if (periodFrames > 0L) periodStartStreamFrame += periodFrames
        val tl = timeline
        val index = periodUid?.let { tl?.getIndexOfPeriod(it) } ?: C.INDEX_UNSET
        val next = if (tl == null || index == C.INDEX_UNSET) {
            C.INDEX_UNSET
        } else {
            tl.getNextPeriodIndex(index, periodTmp, windowTmp, repeatMode, shuffle)
        }
        periodUid = if (next == C.INDEX_UNSET) null else tl!!.getUidOfPeriod(next)
        identifyPeriod()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return

        pendingTimeline?.let { tl ->
            pendingTimeline = null
            timeline = tl.takeIf { !it.isEmpty }
            identifyPeriod()
        }

        val listening = ReactiveAudioEngine.isListening
        val src = if (listening) inputBuffer.duplicate().order(ByteOrder.nativeOrder()) else null
        val gen = if (listening) ReactiveAudioEngine.currentFlushGen else 0
        val skipped = skippedFrames()
        var remainingFrames = bytes / frameBytes

        while (remainingFrames > 0) {
            val streamFrame = flushOffsetFrames + receivedFramesSinceFlush + skipped
            var posInPeriod = streamFrame - periodStartStreamFrame
            while (periodFrames > 0L && posInPeriod >= periodFrames) {
                advanceToNextPeriod()
                posInPeriod = streamFrame - periodStartStreamFrame
            }
            val chunkFrames = if (periodFrames > 0L) {
                min(remainingFrames.toLong(), (periodFrames - posInPeriod).coerceAtLeast(1L)).toInt()
            } else {
                remainingFrames
            }
            if (listening && src != null) {
                val srcStartPos = src.position()
                val mediaTimeMs = (posInPeriod.coerceAtLeast(0L) * 1000L) / rate
                ReactiveAudioEngine.pushPcmBuffer(
                    src = src,
                    frames = chunkFrames,
                    channels = channels,
                    isFloat = isFloat,
                    startMediaTimeMs = mediaTimeMs,
                    sampleRate = rate,
                    mediaIdHash = mediaIdHash,
                    flushGen = gen,
                )
                src.position((srcStartPos + chunkFrames * frameBytes).coerceAtMost(src.limit()))
            }
            receivedFramesSinceFlush += chunkFrames
            remainingFrames -= chunkFrames
        }

        replaceOutputBuffer(bytes).put(inputBuffer).flip()
    }
}
