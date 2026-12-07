package com.prism.music.ui.player

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 서브우퍼 리얼 체감(연속 극저음 럼블 + 킥 어택 타격) 촉각 햅틱 엔진.
 *
 * - **연속 극저음/서브베이스(`subBassEnergy`, 20~155Hz)**: 진폭 제어(`hasAmplitudeControl`) 지원 모터에서
 *   30ms 주기로 겹치는(overlapping) 부드러운 진폭 웨이브폼(`createWaveform`)을 연속 공급해,
 *   808 베이스·드롭·극저음 지속 구간에서 끊김 없이 실제 서브우퍼처럼 떨림을 유지합니다.
 * - **킥 드럼 순간 타격(`bassImpact`)**: 상승 에지 순간 높은 피크 진폭(또는 `PRIMITIVE_THUD`)으로
 *   묵직한 가슴 타격감을 주고, 지속 저음이 있으면 자연스럽게 럼블로 이어집니다.
 * - **전역 백그라운드 허용**: Android 13+ `VibrationAttributes.USAGE_MEDIA` (하위 `AudioAttributes.USAGE_MEDIA`)
 *   지정으로 홈 화면·다른 앱 사용 중에도 Android OS가 진동을 차단하지 않습니다.
 */
internal class BassHapticEngine(context: Context) {
    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    }.getOrNull()

    private val hasVibrator: Boolean = runCatching { vibrator?.hasVibrator() == true }.getOrDefault(false)
    private val hasAmplitude: Boolean = runCatching { vibrator?.hasAmplitudeControl() == true }.getOrDefault(false)

    private val mediaVibrationAttributes: VibrationAttributes? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA)
            }.getOrNull()
        } else null

    private val legacyMediaAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private val supportsThud: Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && hasVibrator) {
        runCatching {
            vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD) == true
        }.getOrDefault(false)
    } else false

    private val supportsLowTick: Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && hasVibrator) {
        runCatching {
            vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) == true
        }.getOrDefault(false)
    } else false

    private val supportsTick: Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasVibrator) {
        runCatching {
            vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK) == true
        }.getOrDefault(false)
    } else false

    private var lastKickMs: Long = 0L
    private var lastRumbleMs: Long = 0L
    private var kickHoldUntilMs: Long = 0L
    private var subHighSinceMs: Long = 0L
    private var prevBass: Float = 0f
    private var prevSub: Float = 0f
    private var lastAmp: Int = 0
    private var rumbling: Boolean = false

    private val pendingOp = AtomicReference<Any?>(null)
    private val drainScheduled = AtomicBoolean(false)

    private fun scheduleDrain() {
        if (drainScheduled.compareAndSet(false, true)) {
            hapticExecutor.execute {
                try {
                    while (true) {
                        val op = pendingOp.getAndSet(null) ?: break
                        if (op === CANCEL_SENTINEL) {
                            runCatching { vibrator?.cancel() }
                        } else if (op is VibrationEffect) {
                            performVibrate(op)
                        }
                    }
                } finally {
                    drainScheduled.set(false)
                    if (pendingOp.get() != null) {
                        scheduleDrain()
                    }
                }
            }
        }
    }

    private fun enqueueEffect(effect: VibrationEffect) {
        pendingOp.set(effect)
        scheduleDrain()
    }

    private fun enqueueCancel() {
        pendingOp.set(CANCEL_SENTINEL)
        scheduleDrain()
    }

    fun reset(cancelActive: Boolean = false) {
        prevBass = 0f
        prevSub = 0f
        lastAmp = 0
        kickHoldUntilMs = 0L
        subHighSinceMs = 0L
        if (rumbling && cancelActive) {
            enqueueCancel()
        }
        rumbling = false
    }

    /**
     * 매 틱(~16ms) 실시간 저음 타격(`bassImpact`) + 극저음 지속 에너지(`subBassEnergy`)를 입력받아
     * 서브우퍼 연속 럼블과 킥 타격을 유기적으로 합성합니다.
     *
     * @param level 0: 끄기, 1: 초미세, 2: 미세, 3: 보통, 4: 강함
     */
    fun step(
        bassImpact: Float,
        subBassEnergy: Float,
        level: Int,
        playing: Boolean,
    ) {
        if (!playing || level <= 0 || !hasVibrator) {
            reset(cancelActive = true)
            return
        }

        val safeBass = bassImpact.coerceIn(0f, 1f)
        val safeSub = subBassEnergy.coerceIn(0f, 1f)
        val subDelta = safeSub - prevSub
        val now = SystemClock.elapsedRealtime()

        val kickThreshold = when (level) {
            1 -> 0.56f
            2 -> 0.47f
            3 -> 0.39f
            else -> 0.32f
        }
        val kickCooldownMs = when (level) {
            1 -> 150L
            2 -> 125L
            3 -> 105L
            else -> 90L
        }
        val subEnter = when (level) {
            1 -> 0.66f
            2 -> 0.58f
            3 -> 0.50f
            else -> 0.44f
        }
        val subExit = subEnter * 0.78f

        val risingKick = safeBass >= kickThreshold &&
            (prevBass < kickThreshold * 0.86f || safeBass - prevBass >= 0.13f)
        val subPunch = safeSub >= 0.60f && subDelta >= 0.16f && safeBass >= kickThreshold * 0.72f
        val kickReady = (risingKick || subPunch) && (now - lastKickMs >= kickCooldownMs)

        // 히스테리시스 + 최소 160ms 지속 판정으로 강한 극저음 드랍 구간에서만 은은하게 활성화
        val subActive = if (rumbling) {
            if (safeSub >= subExit) {
                true
            } else {
                subHighSinceMs = 0L
                false
            }
        } else if (safeSub >= subEnter) {
            if (subHighSinceMs == 0L) subHighSinceMs = now
            now - subHighSinceMs >= 160L
        } else {
            subHighSinceMs = 0L
            false
        }

        if (hasAmplitude) {
            val sustainAmp = if (subActive) computeSubAmplitude(safeSub, level, subExit) else 0

            if (kickReady) {
                val bassNorm = ((safeBass - kickThreshold * 0.60f) / (1f - kickThreshold * 0.60f)).coerceIn(0f, 1f)
                val subPunchNorm = if (subPunch) (subDelta * 3.0f + safeSub * 0.38f).coerceIn(0f, 1f) else 0f
                val punchStrength = maxOf(bassNorm, subPunchNorm).coerceIn(0f, 1f)
                val peakAmp = computeKickAmplitude(punchStrength, safeSub, level)

                if (punchStrength >= 0.52f) {
                    // 크고 묵직한 킥/808 어택: 군더더기 잔진동 없이 깔끔하고 묵직하게 한 방
                    val bodyAmp = (peakAmp * (if (level == 1) 0.38f else 0.44f)).roundToInt().coerceIn(6, 150)
                    if (subActive) {
                        val tailAmp = sustainAmp.coerceAtLeast(4)
                        val durations = if (level == 1) longArrayOf(18L, 20L, 18L) else longArrayOf(24L, 26L, 24L)
                        emit(
                            VibrationEffect.createWaveform(
                                durations,
                                intArrayOf(peakAmp, bodyAmp, tailAmp),
                                -1,
                            )
                        )
                        kickHoldUntilMs = now + (if (level == 1) 58L else 76L)
                        lastAmp = tailAmp
                        rumbling = true
                    } else {
                        val durations = if (level == 1) longArrayOf(18L, 18L) else longArrayOf(24L, 24L)
                        emit(
                            VibrationEffect.createWaveform(
                                durations,
                                intArrayOf(peakAmp, bodyAmp),
                                -1,
                            )
                        )
                        kickHoldUntilMs = now + (if (level == 1) 44L else 56L)
                        lastAmp = 0
                        rumbling = false
                    }
                    lastRumbleMs = now
                } else if (!subActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (supportsThud || supportsLowTick)) {
                    // 건조한 단발 중·소형 킥: THUD/LOW_TICK 프리미티브로 선명하고 깔끔한 타격감
                    fireDryKick(level, punchStrength, peakAmp)
                    kickHoldUntilMs = now + 42L
                    lastAmp = 0
                    rumbling = false
                } else {
                    val bodyOrTail = if (subActive) {
                        sustainAmp.coerceAtLeast(5)
                    } else {
                        (peakAmp * 0.30f).roundToInt().coerceAtLeast(5)
                    }
                    val durations = if (level == 1) longArrayOf(14L, 14L) else longArrayOf(18L, 18L)
                    emit(
                        VibrationEffect.createWaveform(
                            durations,
                            intArrayOf(peakAmp, bodyOrTail),
                            -1,
                        )
                    )
                    kickHoldUntilMs = now + (if (level == 1) 36L else 46L)
                    lastAmp = if (subActive) sustainAmp else 0
                    rumbling = subActive
                    lastRumbleMs = now
                }
                lastKickMs = now
            } else if (now >= kickHoldUntilMs && subActive && sustainAmp > 0) {
                // 강한 극저음 드랍 구간에서만 매우 약하고 은은하게 유지해 손이 얼얼하지 않도록 억제
                val elapsed = now - lastRumbleMs
                val ampJump = kotlin.math.abs(sustainAmp - lastAmp)
                if (!rumbling || elapsed >= 42L || (elapsed >= 24L && ampJump >= 12)) {
                    val midAmp = if (lastAmp > 0) ((lastAmp + sustainAmp) / 2).coerceIn(1, 255) else sustainAmp
                    emit(
                        VibrationEffect.createWaveform(
                            longArrayOf(18L, 38L),
                            intArrayOf(midAmp, sustainAmp),
                            -1,
                        )
                    )
                    lastAmp = sustainAmp
                    rumbling = true
                    lastRumbleMs = now
                }
            } else if (now >= kickHoldUntilMs && rumbling && !subActive) {
                // 드랍이 끝나는 순간 잔진동 없이 즉시 깔끔하게 정지
                if (lastAmp <= 12) {
                    enqueueCancel()
                } else {
                    val tailAmp = (lastAmp * 0.25f).roundToInt().coerceIn(4, 20)
                    emit(VibrationEffect.createOneShot(12L, tailAmp))
                }
                lastAmp = 0
                rumbling = false
            }
        } else {
            // 진폭 제어 미지원 기기 폴백: 킥은 THUD/LOW_TICK, 강한 드랍 극저음만 드문드문 약한 펄스
            if (kickReady) {
                val bassNorm = ((safeBass - kickThreshold * 0.60f) / (1f - kickThreshold * 0.60f)).coerceIn(0f, 1f)
                val subPunchNorm = if (subPunch) (subDelta * 3.0f + safeSub * 0.38f).coerceIn(0f, 1f) else 0f
                val punchStrength = maxOf(bassNorm, subPunchNorm).coerceIn(0f, 1f)
                fireDryKick(level, punchStrength, 220)
                lastKickMs = now
            } else if (subActive) {
                val pulseGap = when (level) {
                    1 -> 180L
                    2 -> 145L
                    3 -> 115L
                    else -> 95L
                }
                if (now - lastRumbleMs >= pulseGap) {
                    fireFallbackSubPulse(level, safeSub)
                    lastRumbleMs = now
                    rumbling = true
                }
            } else {
                rumbling = false
            }
        }

        prevBass = safeBass
        prevSub = safeSub
    }

    /** 설정 변경 시 사용자가 선택한 서브우퍼 강도를 즉시 체감할 수 있는 샘플 진동 ("퉁! … 퉁—"). */
    fun preview(level: Int) {
        if (level <= 0 || !hasVibrator) return
        if (hasAmplitude) {
            val kickAmp = computeKickAmplitude(0.88f, 0.72f, level)
            val bodyAmp = (kickAmp * (if (level == 1) 0.38f else 0.44f)).roundToInt().coerceIn(6, 150)
            val subTail = computeSubAmplitude(0.76f, level, 0.36f)
            val durations = if (level == 1) {
                longArrayOf(18L, 18L, 95L, 18L, 18L, 28L)
            } else {
                longArrayOf(24L, 24L, 95L, 24L, 24L, 36L)
            }
            emit(
                VibrationEffect.createWaveform(
                    durations,
                    intArrayOf(kickAmp, bodyAmp, 0, kickAmp, bodyAmp, subTail),
                    -1,
                )
            )
        } else {
            fireDryKick(level, 0.85f, 220)
        }
    }

    private fun computeSubAmplitude(sub: Float, level: Int, floor: Float): Int {
        val norm = ((sub - floor) / (1f - floor)).coerceIn(0f, 1f)
        val shaped = norm.pow(1.45f).coerceIn(0f, 1f)
        val (minAmp, maxAmp) = when (level) {
            1 -> 4 to 10
            2 -> 6 to 16
            3 -> 10 to 28
            else -> 15 to 42
        }
        return (minAmp + shaped * (maxAmp - minAmp)).roundToInt().coerceIn(1, 255)
    }

    private fun computeKickAmplitude(intensity: Float, sub: Float, level: Int): Int {
        val boosted = (intensity * 0.90f + sub * 0.14f).coerceIn(0f, 1f)
        val (minAmp, maxAmp) = when (level) {
            1 -> 42 to 76
            2 -> 86 to 142
            3 -> 155 to 224
            else -> 205 to 255
        }
        return (minAmp + boosted * (maxAmp - minAmp)).roundToInt().coerceIn(10, 255)
    }

    private fun fireDryKick(level: Int, intensity: Float, fallbackAmp: Int) {
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (supportsThud || supportsLowTick || supportsTick)) {
            val scale = when (level) {
                1 -> 0.14f + intensity * 0.14f
                2 -> 0.28f + intensity * 0.22f
                3 -> 0.50f + intensity * 0.30f
                else -> 0.74f + intensity * 0.26f
            }.coerceIn(0.10f, 1.0f)

            val comp = VibrationEffect.startComposition()
            when {
                level == 1 && supportsLowTick -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale)
                }
                supportsThud -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, scale)
                    if (level >= 3 && supportsLowTick && intensity > 0.55f) {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, (scale * 0.68f).coerceIn(0.2f, 0.92f), 14)
                    }
                }
                supportsLowTick -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale)
                else -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale)
            }
            comp.compose()
        } else {
            val durMs = when (level) {
                1 -> 10L
                2 -> 15L
                3 -> 22L
                else -> 28L
            }
            VibrationEffect.createOneShot(durMs, fallbackAmp.coerceIn(10, 255))
        }
        emit(effect)
    }

    private fun fireFallbackSubPulse(level: Int, sub: Float) {
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (supportsLowTick || supportsThud)) {
            val scale = when (level) {
                1 -> 0.08f + sub * 0.08f
                2 -> 0.14f + sub * 0.12f
                3 -> 0.24f + sub * 0.18f
                else -> 0.36f + sub * 0.22f
            }.coerceIn(0.06f, 0.65f)
            val comp = VibrationEffect.startComposition()
            comp.addPrimitive(
                if (supportsLowTick) VibrationEffect.Composition.PRIMITIVE_LOW_TICK else VibrationEffect.Composition.PRIMITIVE_THUD,
                scale,
            )
            comp.compose()
        } else {
            VibrationEffect.createOneShot(if (level == 1) 12L else 24L, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        emit(effect)
    }

    private fun emit(effect: VibrationEffect) {
        if (!hasVibrator) return
        enqueueEffect(effect)
    }

    private fun performVibrate(effect: VibrationEffect) {
        val vib = vibrator ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && mediaVibrationAttributes != null) {
                vib.vibrate(effect, mediaVibrationAttributes)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(effect, legacyMediaAudioAttributes)
            }
        }
    }

    private companion object {
        private val CANCEL_SENTINEL = Any()
        private val hapticExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "PrismHapticIPC").apply {
                isDaemon = true
            }
        }
    }
}
