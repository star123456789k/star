package com.prism.music.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Volume normalization inside Prism's own audio chain, so it works on every
 * output (Bluetooth included) and offline. Each song gets a gain from its
 * loudness; quiet songs are lifted as well as loud ones lowered, and a
 * zero-GC stereo-linked 5 ms lookahead true-peak soft-knee mastering limiter
 * prevents digital clipping, inter-sample peaks, and harsh distortion when
 * boosting quiet tracks.
 *
 * Also performs zero-GC real-time stereo ITU-R BS.1770 (EBU R128) K-weighted
 * integrated loudness & true-peak metering directly on unmeasured tracks so
 * tracks with missing or inaccurate YouTube loudnessDb (e.g. -0.1 dB) normalize
 * accurately even on cellular data, offline, or single-song queues.
 */
@UnstableApi
class NormalizerProcessor : BaseAudioProcessor() {
    /** The gain gone to (audio thread). */
    private var targetGain = 1f
    /** How long a change takes (s): quick before a song's sound starts, slow once it's playing. */
    private var glideSec = 0.1f
    private var gain = 1f
    /** [appVolume] as it glides (~30 ms), apart from the song's gain, which can take seconds. */
    private var vol = 1f
    private var rate = 48_000
    private var channels = 2
    private var float = false

    /** Zero-GC stereo-linked 5 ms lookahead true-peak soft-knee limiter. */
    internal val limiter = LookaheadLimiter()
    private var limiterPrimed = false

    /** Zero-GC real-time BS.1770 loudness meter for tracks without a pre-measured LUFS value. */
    private val liveMeter = LiveLoudnessMeter()
    private var liveMeasureActive = false
    @Volatile private var recheckLiveMeasure = false

    /**
     * Re-evaluates [shouldLiveMeasure] on the audio thread for the currently playing track
     * (e.g. when the user switches loudness normalization on mid-song).
     */
    fun requestLiveMeasureRecheck() {
        recheckLiveMeasure = true
    }

    /**
     * Sets the song's gain in dB; it glides there over ~100 ms, or over [glideSec] seconds. A song already playing changes
     * slowly so mid-song adjustments are smooth and seamless. [songId]: the song it's for (null: whichever plays);
     * taken from the next sound on, while that song is the one playing.
     */
    fun setGainDb(db: Float, glideSec: Float = 0.1f, songId: String? = null) {
        ask = Ask(songId, 10f.pow(db / 20f), glideSec.coerceAtLeast(0.01f))
    }

    /**
     * A gain asked for by [setGainDb] (any thread), for the song [songId] (null: whatever plays). The audio thread takes it
     * ([takeAsk]) only while that song's sound is what it plays.
     */
    private class Ask(val songId: String?, val gain: Float, val glideSec: Float)
    @Volatile private var ask: Ask? = null
    /** The [ask] already taken, or passed over at a song change (audio thread). */
    private var taken: Ask? = null
    /** The song (its media id) the audio now comes from, as of the last flush; null when not known. */
    private var songId: String? = null

    private fun takeAsk() {
        if (recheckLiveMeasure) {
            recheckLiveMeasure = false
            val id = songId
            if (id != null && !liveMeasureActive) {
                liveMeasureActive = shouldLiveMeasure?.invoke(id) == true
            }
        }
        val a = ask ?: return
        if (a === taken) return
        if (a.songId != null && songId != null && a.songId != songId) return
        taken = a
        targetGain = a.gain
        glideSec = a.glideSec
    }

    /**
     * D62 (1.8.5): the gain (dB) a song gets from what's known of it now, asked here on the audio thread when its sound
     * starts (null: nothing known, it plays as it is).
     */
    @Volatile var songGainDb: ((MediaItem, Timeline) -> Float?)? = null

    /** Asked on the audio thread when a song starts: whether this track should be live-measured via BS.1770. */
    @Volatile var shouldLiveMeasure: ((songId: String) -> Boolean)? = null

    /**
     * Called from the audio thread when the live BS.1770 meter reaches a measurement checkpoint
     * (~2s, ~6s, ~15s, ~35s, or song end). [isFinal] is true once enough gated audio was heard to persist.
     */
    @Volatile var onLiveLoudness: ((songId: String, lufs: Float, peakDb: Float?, isFinal: Boolean) -> Unit)? = null

    /** The song (its period) the audio now comes from, as of the last flush. */
    private var periodUid: Any? = null

    companion object {
        /**
         * Prism's own volume (GitHub #116), on top of each song's gain in every player. 1 is full.
         */
        @Volatile var appVolume = 1f

        /** The sleep timer's fade-out (1.7.8, A5), on top of [appVolume]: 1 except while it fades. */
        @Volatile var fadeVolume = 1f

        /** A slider's place (0 … 1) as a volume: squared, so the slider's middle sounds like half as loud. */
        fun volumeFor(slider: Float): Float = slider.coerceIn(0f, 1f).let { it * it }

        /**
         * The gain (dB) that brings a song measured at [lufs] to the [target] level; [peakDb]: its loudest sample (dBFS).
         *
         * Uses true-peak-safe headroom:
         * - Tracks with known [peakDb] are lifted up to `CEILING_DB - peakDb + LIMITED_DB` so only occasional brief
         *   transient tips touch the lookahead soft-knee limiter (max 2.0 dB transparent reduction, zero clipping).
         * - Tracks with unknown [peakDb] (before live BS.1770 completes) are capped at [UNKNOWN_PEAK_LIFT_DB] (+2.5 dB)
         *   so hot full-scale recordings never clip before their true peak is measured.
         */
        fun gainFor(target: Float, lufs: Float, peakDb: Float? = null): Float {
            val want = target - lufs
            if (want <= 0f) return want.coerceAtLeast(-MAX_CUT_DB)
            val room = peakDb?.let { CEILING_DB - it + LIMITED_DB } ?: UNKNOWN_PEAK_LIFT_DB
            return minOf(want, room, MAX_LIFT_DB).coerceAtLeast(0f)
        }

        /** EBU R128 / ITU-R BS.1770 true-peak ceiling (-1.0 dBTP ≈ 0.89125). */
        internal const val CEILING_DB = -1f
        /** Max transparent peak reduction budget when true peak is known (2.0 dB prevents pumping & distortion). */
        internal const val LIMITED_DB = 2f
        /** Conservative boost cap while peakDb is unknown (protects hot 0 dBFS tracks before scan finishes). */
        internal const val UNKNOWN_PEAK_LIFT_DB = 2.5f
        /** At most this much up (a very quiet recording's hiss stays down) or down. */
        private const val MAX_LIFT_DB = 20f
        private const val MAX_CUT_DB = 24f
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        rate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        float = enc == C.ENCODING_PCM_FLOAT
        limiter.configure(rate, channels)
        limiterPrimed = false
        liveMeter.configure(rate, channels)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        takeAsk()
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        val target = targetGain
        val volTarget = appVolume * fadeVolume
        val meterOn = liveMeasureActive && songId != null
        // Pure unity bypass ONLY before lookahead buffer has been primed (avoids 5 ms step click mid-song)
        if (!limiterPrimed && !meterOn && target == 1f && volTarget == 1f && abs(gain - 1f) < 1e-4f && abs(vol - 1f) < 1e-4f) {
            gain = 1f
            vol = 1f
            out.put(inputBuffer)
            out.flip()
            return
        }
        limiterPrimed = true
        val t0 = if (AudioDiagnostics.enabled) System.nanoTime() else 0L
        val ch = channels.coerceAtLeast(1)
        val bytesPerSample = if (float) 4 else 2
        val frames = bytes / (bytesPerSample * ch)
        val glide = 1f - exp(-1f / (glideSec * rate))
        val volGlide = 1f - exp(-1f / (0.03f * rate))
        val sid = songId

        if (ch == 2) {
            for (f in 0 until frames) {
                gain += (target - gain) * glide
                vol += (volTarget - vol) * volGlide
                val rawL = if (float) inputBuffer.float else inputBuffer.short / 32768f
                val rawR = if (float) inputBuffer.float else inputBuffer.short / 32768f
                if (meterOn && sid != null) {
                    liveMeter.feedStereo(rawL, rawR, sid, onLiveLoudness)
                }
                val totalGain = gain * vol
                val xL = rawL * totalGain
                val xR = rawR * totalGain
                limiter.processStereo(xL, xR)
                val yL = limiter.outL
                val yR = limiter.outR
                if (float) {
                    out.putFloat(yL)
                    out.putFloat(yR)
                } else {
                    out.putShort((yL * 32767f).roundToInt().coerceIn(-32767, 32767).toShort())
                    out.putShort((yR * 32767f).roundToInt().coerceIn(-32767, 32767).toShort())
                }
            }
        } else {
            val frameIn = limiter.ensureScratch(ch)
            for (f in 0 until frames) {
                gain += (target - gain) * glide
                vol += (volTarget - vol) * volGlide
                val totalGain = gain * vol
                var rawL = 0f
                var rawR = 0f
                for (c in 0 until ch) {
                    val raw = if (float) inputBuffer.float else inputBuffer.short / 32768f
                    if (c == 0) rawL = raw else if (c == 1) rawR = raw
                    frameIn[c] = raw * totalGain
                }
                if (meterOn && sid != null) {
                    if (ch == 1) liveMeter.feedMono(rawL, sid, onLiveLoudness)
                    else liveMeter.feedStereo(rawL, rawR, sid, onLiveLoudness)
                }
                limiter.processMulti(frameIn, ch)
                for (c in 0 until ch) {
                    val y = limiter.outScratch[c]
                    if (float) out.putFloat(y) else out.putShort((y * 32767f).roundToInt().coerceIn(-32767, 32767).toShort())
                }
            }
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
        if (t0 != 0L) AudioDiagnostics.processed("normalizer", t0, frames, rate)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val uid = streamMetadata.periodUid
        val prevSongId = songId
        if (uid != null && uid != periodUid) {
            val tl = streamMetadata.timeline
            val item = tl.getIndexOfPeriod(uid).takeIf { it != C.INDEX_UNSET }
                ?.let { tl.getWindow(tl.getPeriod(it, Timeline.Period()).windowIndex, Timeline.Window()).mediaItem }
            val id = item?.mediaId?.takeIf { it.isNotEmpty() }
            val gainOf = songGainDb
            if (gainOf != null && (id == null || id != songId)) {
                val db = item?.let { runCatching { gainOf(it, tl) }.getOrNull() } ?: 0f
                targetGain = 10f.pow(db / 20f)
                glideSec = 0.1f
                ask?.let { if (id == null || it.songId != id) taken = it }
            }
            if (id != prevSongId) {
                if (liveMeasureActive && prevSongId != null) {
                    liveMeter.emitFinalIfReady(prevSongId, onLiveLoudness)
                }
                liveMeter.resetForNewSong()
                liveMeasureActive = id != null && (shouldLiveMeasure?.invoke(id) == true)
            } else {
                liveMeter.resetFiltersOnSeek()
            }
            songId = id
        } else {
            // Same period (seek within current song): keep accumulated loudness blocks, only clear transient filter state.
            liveMeter.resetFiltersOnSeek()
            val id = songId
            if (id != null && !liveMeasureActive) {
                liveMeasureActive = shouldLiveMeasure?.invoke(id) == true
            }
        }
        periodUid = uid
        takeAsk()
        gain = targetGain
        if (!drained) {
            limiter.reset()
            limiterPrimed = false
        }
        playedOut.clear()
    }

    /** The sound before the next flush was played out to its end ([onQueueEndOfStream]): what follows goes on from it. */
    private val playedOut = PlayedOut()
    private val drained get() = playedOut.goesOn()

    override fun onQueueEndOfStream() {
        playedOut.mark()
        val id = songId
        if (liveMeasureActive && id != null) {
            liveMeter.emitFinalIfReady(id, onLiveLoudness)
        }
        // Drain remaining 5 ms lookahead tail cleanly so no ending samples are truncated
        if (limiterPrimed && channels > 0) {
            val tailFrames = limiter.lookaheadFrames
            val bytesPerSample = if (float) 4 else 2
            val out = replaceOutputBuffer(tailFrames * channels * bytesPerSample)
            if (channels == 2) {
                for (f in 0 until tailFrames) {
                    limiter.processStereo(0f, 0f)
                    if (float) {
                        out.putFloat(limiter.outL)
                        out.putFloat(limiter.outR)
                    } else {
                        out.putShort((limiter.outL * 32767f).roundToInt().coerceIn(-32767, 32767).toShort())
                        out.putShort((limiter.outR * 32767f).roundToInt().coerceIn(-32767, 32767).toShort())
                    }
                }
            } else {
                val zeros = limiter.ensureScratch(channels)
                for (c in 0 until channels) zeros[c] = 0f
                for (f in 0 until tailFrames) {
                    limiter.processMulti(zeros, channels)
                    for (c in 0 until channels) {
                        val y = limiter.outScratch[c]
                        if (float) out.putFloat(y) else out.putShort((y * 32767f).roundToInt().coerceIn(-32767, 32767).toShort())
                    }
                }
            }
            out.flip()
            limiterPrimed = false
        }
    }

    override fun onReset() {
        val id = songId
        if (liveMeasureActive && id != null) {
            liveMeter.emitFinalIfReady(id, onLiveLoudness)
        }
        limiter.reset()
        limiterPrimed = false
        playedOut.clear()
        periodUid = null
        songId = null
        liveMeasureActive = false
        liveMeter.resetForNewSong()
    }

    /**
     * Zero-GC stereo-linked 5 ms lookahead True-Peak Soft-Knee Mastering Limiter.
     *
     * Fixes all four sources of clipping/distortion when loudness normalization boosts dB:
     * 1. **5 ms Lookahead Delay + O(1) Sliding-Window Peak Max**: Gain smoothly ramps down *before* a transient
     *    arrives, eliminating single-sample gain discontinuities (clicks & harmonic buzz).
     * 2. **4x Catmull-Rom Inter-Sample True-Peak Detection**: Catches peaks *between* discrete PCM samples so
     *    DAC oversampling reconstruction stays strictly below 0 dBFS.
     * 3. **C¹-Continuous Soft Knee (-3 dBFS → -1 dBTP) + Adaptive Dual-Stage Release**: Transparent linear pass
     *    below -3 dBFS, smooth compression near ceiling, fast recovery on brief drums (no pumping) and smooth slow
     *    release on sustained bass/choruses (no low-frequency IM distortion).
     * 4. **Smooth Rational Soft-Ceiling Safety Guard**: Asymptotically bounds extreme unexpected impulses below
     *    -0.4 dBFS (0.955) with C¹ smoothness — mathematically impossible to hard-clip or wrap 16-bit PCM.
     */
    internal class LookaheadLimiter {
        var lookaheadFrames = 240
            private set
        private var channels = 2
        private var sampleRate = 48_000

        // Interleaved delay ring buffer [lookaheadFrames * channels]
        private var delayBuf = FloatArray(240 * 2)
        private var delayPos = 0

        // O(1) monotonic sliding-window maximum deque over upcoming lookaheadFrames peaks
        private var dequeIdx = LongArray(241)
        private var dequeVal = FloatArray(241)
        private var dequeHead = 0
        private var dequeTail = 0
        private var sampleCounter = 0L

        // 4-point Catmull-Rom true-peak history per channel
        private var h1 = FloatArray(2)
        private var h2 = FloatArray(2)
        private var h3 = FloatArray(2)

        // Gain envelope state
        private var currentGain = 1f
        private var attackCoeff = 0.02f
        private var fastReleaseCoeff = 0.0005f
        private var slowReleaseCoeff = 0.0001f
        private var sustainEnv = 0f
        private var sustainAttack = 0.0007f
        private var sustainRelease = 0.0002f

        // Reusable output fields (0 GC)
        var outL = 0f
            private set
        var outR = 0f
            private set
        var outScratch = FloatArray(2)
            private set
        private var inScratch = FloatArray(2)

        fun ensureScratch(ch: Int): FloatArray {
            if (inScratch.size < ch) inScratch = FloatArray(ch)
            if (outScratch.size < ch) outScratch = FloatArray(ch)
            return inScratch
        }

        fun configure(rate: Int, ch: Int) {
            sampleRate = rate.coerceAtLeast(8_000)
            channels = ch.coerceAtLeast(1)
            lookaheadFrames = (sampleRate * LOOKAHEAD_SEC).roundToInt().coerceIn(32, 512)
            val neededDelay = lookaheadFrames * channels
            if (delayBuf.size != neededDelay) delayBuf = FloatArray(neededDelay)
            val neededDeque = lookaheadFrames + 2
            if (dequeIdx.size != neededDeque) {
                dequeIdx = LongArray(neededDeque)
                dequeVal = FloatArray(neededDeque)
            }
            if (h1.size != channels) {
                h1 = FloatArray(channels)
                h2 = FloatArray(channels)
                h3 = FloatArray(channels)
            }
            if (outScratch.size < channels) outScratch = FloatArray(channels)
            if (inScratch.size < channels) inScratch = FloatArray(channels)

            // Smooth attack reaches target gain cleanly within the 5 ms lookahead window
            val tauAttack = (lookaheadFrames.toFloat() / sampleRate.toFloat()) / 3.2f
            attackCoeff = 1f - exp(-1f / (tauAttack * sampleRate))
            // Program-dependent dual-stage release: 45 ms fast for isolated drums, 220 ms slow for sustained bass
            fastReleaseCoeff = 1f - exp(-1f / (0.045f * sampleRate))
            slowReleaseCoeff = 1f - exp(-1f / (0.220f * sampleRate))
            sustainAttack = 1f - exp(-1f / (0.030f * sampleRate))
            sustainRelease = 1f - exp(-1f / (0.120f * sampleRate))
            reset()
        }

        fun reset() {
            delayBuf.fill(0f)
            delayPos = 0
            dequeHead = 0
            dequeTail = 0
            sampleCounter = 0L
            h1.fill(0f)
            h2.fill(0f)
            h3.fill(0f)
            currentGain = 1f
            sustainEnv = 0f
            outL = 0f
            outR = 0f
        }

        fun processStereo(xL: Float, xR: Float) {
            // 1. Estimate 4x inter-sample true peak on incoming stereo frame
            val tpL = truePeakChannel(0, xL)
            val tpR = truePeakChannel(1, xR)
            val framePeak = if (tpL >= tpR) tpL else tpR

            // 2. Push incoming peak into O(1) sliding-window max deque covering next 5 ms
            val windowPeak = pushWindowMax(framePeak)

            // 3. Update smooth lookahead gain envelope
            val g = updateGainEnvelope(windowPeak)

            // 4. Read delayed stereo frame from ring buffer and write new frame
            val idx = delayPos * 2
            val dL = delayBuf[idx]
            val dR = delayBuf[idx + 1]
            delayBuf[idx] = xL
            delayBuf[idx + 1] = xR
            if (++delayPos >= lookaheadFrames) delayPos = 0

            // 5. Apply smooth gain + C¹ rational soft-ceiling safety guard
            outL = softCeiling(dL * g)
            outR = softCeiling(dR * g)
        }

        fun processMulti(frameIn: FloatArray, ch: Int) {
            var framePeak = 0f
            for (c in 0 until ch) {
                val tp = truePeakChannel(c, frameIn[c])
                if (tp > framePeak) framePeak = tp
            }
            val windowPeak = pushWindowMax(framePeak)
            val g = updateGainEnvelope(windowPeak)

            val base = delayPos * ch
            for (c in 0 until ch) {
                val delayed = delayBuf[base + c]
                delayBuf[base + c] = frameIn[c]
                outScratch[c] = softCeiling(delayed * g)
            }
            if (++delayPos >= lookaheadFrames) delayPos = 0
        }

        /** 4-point Catmull-Rom 4x oversampled inter-sample true-peak estimate (0 GC). */
        private fun truePeakChannel(ch: Int, x0: Float): Float {
            val x1 = h1[ch]
            val x2 = h2[ch]
            val x3 = h3[ch]
            h3[ch] = x2
            h2[ch] = x1
            h1[ch] = x0

            var peak = maxOf(abs(x0), abs(x1), abs(x2))
            // Skip cubic interpolation when samples are well below knee start (-6 dBFS) to save CPU
            if (peak > 0.45f) {
                val mid = abs((-x0 + 9f * x1 + 9f * x2 - x3) * 0.0625f)
                val q1 = abs(-0.0703125f * x0 + 0.8671875f * x1 + 0.2265625f * x2 - 0.0234375f * x3)
                val q3 = abs(-0.0234375f * x0 + 0.2265625f * x1 + 0.8671875f * x2 - 0.0703125f * x3)
                if (mid > peak) peak = mid
                if (q1 > peak) peak = q1
                if (q3 > peak) peak = q3
            }
            return peak
        }

        private fun pushWindowMax(peak: Float): Float {
            val cap = dequeIdx.size
            val now = sampleCounter++
            // Pop older elements from back that are <= current peak
            while (dequeTail != dequeHead) {
                val back = (dequeTail - 1 + cap) % cap
                if (dequeVal[back] <= peak) dequeTail = back else break
            }
            dequeIdx[dequeTail] = now
            dequeVal[dequeTail] = peak
            dequeTail = (dequeTail + 1) % cap

            // Evict front elements outside the lookahead window
            val minIdx = now - lookaheadFrames + 1L
            while (dequeHead != dequeTail && dequeIdx[dequeHead] < minIdx) {
                dequeHead = (dequeHead + 1) % cap
            }
            return dequeVal[dequeHead]
        }

        private fun updateGainEnvelope(windowPeak: Float): Float {
            val desired = softKneeTargetGain(windowPeak)
            val reducing = desired < 0.999f
            // Track sustained limiting vs brief transient for adaptive dual-stage release
            sustainEnv += ((if (reducing) 1f else 0f) - sustainEnv) * (if (reducing) sustainAttack else sustainRelease)
            if (desired < currentGain) {
                currentGain += (desired - currentGain) * attackCoeff
            } else {
                val releaseCoeff = fastReleaseCoeff + (slowReleaseCoeff - fastReleaseCoeff) * sustainEnv
                currentGain += (desired - currentGain) * releaseCoeff
            }
            return currentGain
        }

        companion object {
            private const val LOOKAHEAD_SEC = 0.005f // 5 ms lookahead
            internal const val CEILING_LINEAR = 0.8912509f // -1.0 dBTP
            internal const val SOFT_MAX_LINEAR = 0.9549926f // -0.4 dBFS asymptotic safety ceiling
            private const val KNEE_THRESHOLD_DB = -1.0f
            private const val KNEE_WIDTH_DB = 4.0f // Smooth soft knee spanning [-3.0 dBFS .. +1.0 dBFS]
            private const val KNEE_START_LINEAR = 0.7079458f // 10^(-3 / 20)

            /**
             * C¹-continuous soft-knee limiter gain curve in dB domain:
             * - <= -3.0 dBFS: 1.0 (completely transparent)
             * - -3.0 .. +1.0 dBFS: quadratic soft transition into limiting
             * - >= +1.0 dBFS: exact -1.0 dBTP ceiling tracking
             */
            internal fun softKneeTargetGain(peak: Float): Float {
                if (peak <= KNEE_START_LINEAR) return 1f
                val xDb = (20.0 * log10(peak.toDouble())).toFloat()
                val lower = KNEE_THRESHOLD_DB - KNEE_WIDTH_DB * 0.5f // -3.0 dB
                val upper = KNEE_THRESHOLD_DB + KNEE_WIDTH_DB * 0.5f // +1.0 dB
                val gainDb = when {
                    xDb <= lower -> 0f
                    xDb < upper -> {
                        val over = xDb - lower
                        -(over * over) / (2f * KNEE_WIDTH_DB)
                    }
                    else -> KNEE_THRESHOLD_DB - xDb
                }
                return 10f.pow(gainDb / 20f)
            }

            /**
             * C¹-smooth hyperbolic safety ceiling: passes <= -1 dBTP linearly, smoothly compresses any
             * extreme instantaneous overshoot asymptotically toward -0.4 dBFS (zero hard clipping).
             */
            internal fun softCeiling(x: Float): Float {
                val a = abs(x)
                if (a <= CEILING_LINEAR) return x
                val excess = a - CEILING_LINEAR
                val headroom = SOFT_MAX_LINEAR - CEILING_LINEAR
                val shaped = CEILING_LINEAR + headroom * (excess / (excess + headroom))
                return if (x >= 0f) shaped else -shaped
            }
        }
    }

    /**
     * Zero-GC real-time stereo ITU-R BS.1770-4 / EBU R128 K-weighted integrated loudness & peak meter.
     * Computes 400ms overlapping blocks (100ms hop), applies -70 LUFS absolute gate and -10 LU relative gate.
     */
    internal class LiveLoudnessMeter {
        private var sampleRate = 48_000
        private var channelCount = 2
        private var hopFrames = 4_800

        // K-weighting biquad coefficients [b0, b1, b2, a1, a2]
        private var shB0 = 1.0; private var shB1 = 0.0; private var shB2 = 0.0; private var shA1 = 0.0; private var shA2 = 0.0
        private var hpB0 = 1.0; private var hpB1 = 0.0; private var hpB2 = 0.0; private var hpA1 = 0.0; private var hpA2 = 0.0

        // Per-channel Direct Form II Transposed filter states (L and R)
        private var ls1 = 0.0; private var ls2 = 0.0; private var lp1 = 0.0; private var lp2 = 0.0
        private var rs1 = 0.0; private var rs2 = 0.0; private var rp1 = 0.0; private var rp2 = 0.0

        // 4 consecutive 100ms hops = exact 400ms BS.1770 block
        private val hopRing = DoubleArray(4)
        private var hopIdx = 0
        private var hopsFilled = 0
        private var curHopFrames = 0
        private var curHopSumSq = 0.0

        // Stored audible 400ms block mean powers (above -70 LUFS), up to 6 minutes (3600 hops)
        private val blockPowers = DoubleArray(MAX_BLOCKS)
        private var blockCount = 0
        private var audibleSum = 0.0
        private var peakLinear = 0f

        private var nextCheckpointIdx = 0
        private var lastEmittedBlocks = 0

        fun configure(rate: Int, channels: Int) {
            sampleRate = rate.coerceAtLeast(8_000)
            channelCount = channels.coerceAtLeast(1)
            hopFrames = (sampleRate / 10).coerceAtLeast(100)
            val shelf = biquadHighShelf(sampleRate, 1681.974450955533, 3.999843853973347, 0.7071752369554196)
            shB0 = shelf[0]; shB1 = shelf[1]; shB2 = shelf[2]; shA1 = shelf[3]; shA2 = shelf[4]
            val pass = biquadHighPass(sampleRate, 38.13547087602444, 0.5003270373238773)
            hpB0 = pass[0]; hpB1 = pass[1]; hpB2 = pass[2]; hpA1 = pass[3]; hpA2 = pass[4]
            resetFiltersOnSeek()
        }

        fun resetForNewSong() {
            resetFiltersOnSeek()
            blockCount = 0
            audibleSum = 0.0
            peakLinear = 0f
            nextCheckpointIdx = 0
            lastEmittedBlocks = 0
        }

        fun resetFiltersOnSeek() {
            ls1 = 0.0; ls2 = 0.0; lp1 = 0.0; lp2 = 0.0
            rs1 = 0.0; rs2 = 0.0; rp1 = 0.0; rp2 = 0.0
            hopRing[0] = 0.0; hopRing[1] = 0.0; hopRing[2] = 0.0; hopRing[3] = 0.0
            hopIdx = 0
            hopsFilled = 0
            curHopFrames = 0
            curHopSumSq = 0.0
        }

        fun feedStereo(
            l: Float,
            r: Float,
            songId: String,
            cb: ((String, Float, Float?, Boolean) -> Unit)?,
        ) {
            val aL = abs(l)
            val aR = abs(r)
            if (aL > peakLinear) peakLinear = aL
            if (aR > peakLinear) peakLinear = aR

            // Channel L K-weighting
            val xl = l.toDouble()
            val yl1 = shB0 * xl + ls1
            ls1 = shB1 * xl - shA1 * yl1 + ls2
            ls2 = shB2 * xl - shA2 * yl1
            val yl2 = hpB0 * yl1 + lp1
            lp1 = hpB1 * yl1 - hpA1 * yl2 + lp2
            lp2 = hpB2 * yl1 - hpA2 * yl2

            // Channel R K-weighting
            val xr = r.toDouble()
            val yr1 = shB0 * xr + rs1
            rs1 = shB1 * xr - shA1 * yr1 + rs2
            rs2 = shB2 * xr - shA2 * yr1
            val yr2 = hpB0 * yr1 + rp1
            rp1 = hpB1 * yr1 - hpA1 * yr2 + rp2
            rp2 = hpB2 * yr1 - hpA2 * yr2

            // ITU-R BS.1770 stereo channel power sum: z_L + z_R
            curHopSumSq += yl2 * yl2 + yr2 * yr2
            if (++curHopFrames >= hopFrames) {
                completeHop(songId, cb)
            }
        }

        fun feedMono(
            m: Float,
            songId: String,
            cb: ((String, Float, Float?, Boolean) -> Unit)?,
        ) {
            val a = abs(m)
            if (a > peakLinear) peakLinear = a
            val x = m.toDouble()
            val y1 = shB0 * x + ls1
            ls1 = shB1 * x - shA1 * y1 + ls2
            ls2 = shB2 * x - shA2 * y1
            val y2 = hpB0 * y1 + lp1
            lp1 = hpB1 * y1 - hpA1 * y2 + lp2
            lp2 = hpB2 * y1 - hpA2 * y2
            // Dual-mono equivalence (+3.01 dB -> 2 * y^2) matches stereo speaker playback loudness
            curHopSumSq += 2.0 * y2 * y2
            if (++curHopFrames >= hopFrames) {
                completeHop(songId, cb)
            }
        }

        private fun completeHop(
            songId: String,
            cb: ((String, Float, Float?, Boolean) -> Unit)?,
        ) {
            val meanHopPower = curHopSumSq / curHopFrames.coerceAtLeast(1)
            curHopSumSq = 0.0
            curHopFrames = 0

            hopRing[hopIdx] = meanHopPower
            hopIdx = (hopIdx + 1) and 3
            if (hopsFilled < 4) {
                hopsFilled++
                if (hopsFilled < 4) return
            }

            val blockPower = (hopRing[0] + hopRing[1] + hopRing[2] + hopRing[3]) * 0.25
            // Absolute gate: > -70 LUFS (power > 10^((-70 + 0.691) / 10) ≈ 1.172e-7)
            if (blockPower > ABSOLUTE_GATE_POWER && blockCount < MAX_BLOCKS) {
                blockPowers[blockCount++] = blockPower
                audibleSum += blockPower

                if (nextCheckpointIdx < CHECKPOINTS.size && blockCount >= CHECKPOINTS[nextCheckpointIdx]) {
                    val isFinal = blockCount >= PERSIST_MIN_BLOCKS
                    nextCheckpointIdx++
                    computeGatedLufs()?.let { lufs ->
                        lastEmittedBlocks = blockCount
                        cb?.invoke(songId, lufs, currentPeakDb(), isFinal)
                    }
                }
            }
        }

        fun emitFinalIfReady(
            songId: String,
            cb: ((String, Float, Float?, Boolean) -> Unit)?,
        ) {
            if (blockCount < FINAL_MIN_BLOCKS || blockCount <= lastEmittedBlocks + 10) return
            computeGatedLufs()?.let { lufs ->
                lastEmittedBlocks = blockCount
                cb?.invoke(songId, lufs, currentPeakDb(), true)
            }
        }

        internal fun computeGatedLufs(): Float? {
            if (blockCount == 0 || audibleSum <= 0.0) return null
            val ungatedMean = audibleSum / blockCount
            // Relative gate: -10 LU below ungated mean (factor 0.1 in linear power)
            val relativeThreshold = ungatedMean * 0.1
            var gatedSum = 0.0
            var gatedCount = 0
            for (i in 0 until blockCount) {
                val p = blockPowers[i]
                if (p > relativeThreshold) {
                    gatedSum += p
                    gatedCount++
                }
            }
            val finalPower = if (gatedCount > 0) gatedSum / gatedCount else ungatedMean
            if (finalPower <= 0.0) return null
            val lufs = (-0.691 + 10.0 * log10(finalPower)).toFloat()
            return lufs.coerceIn(-45f, -1f)
        }

        private fun currentPeakDb(): Float? =
            peakLinear.takeIf { it > 1e-5f }?.let { (20.0 * log10(it.toDouble())).toFloat().coerceIn(-60f, 0f) }

        companion object {
            private const val MAX_BLOCKS = 3600 // 6 minutes of 100ms hops
            private const val ABSOLUTE_GATE_POWER = 1.1724653e-7 // -70 LUFS
            // Progressive checkpoints (in 100ms audible blocks): ~2.0s, ~6.0s, ~15.0s, ~35.0s
            private val CHECKPOINTS = intArrayOf(20, 60, 150, 350)
            private const val PERSIST_MIN_BLOCKS = 150
            private const val FINAL_MIN_BLOCKS = 80

            private fun biquadHighShelf(rate: Int, fc: Double, gainDb: Double, q: Double): DoubleArray {
                val a = 10.0.pow(gainDb / 40.0)
                val w = 2.0 * PI * fc / rate
                val cw = cos(w)
                val alpha = sin(w) / (2.0 * q)
                val sa = 2.0 * sqrt(a) * alpha
                val b0 = a * ((a + 1.0) + (a - 1.0) * cw + sa)
                val b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cw)
                val b2 = a * ((a + 1.0) + (a - 1.0) * cw - sa)
                val a0 = (a + 1.0) - (a - 1.0) * cw + sa
                val a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cw)
                val a2 = (a + 1.0) - (a - 1.0) * cw - sa
                return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
            }

            private fun biquadHighPass(rate: Int, fc: Double, q: Double): DoubleArray {
                val w = 2.0 * PI * fc / rate
                val cw = cos(w)
                val alpha = sin(w) / (2.0 * q)
                val a0 = 1.0 + alpha
                return doubleArrayOf((1.0 + cw) / 2.0 / a0, -(1.0 + cw) / a0, (1.0 + cw) / 2.0 / a0, -2.0 * cw / a0, (1.0 - alpha) / a0)
            }
        }
    }
}
