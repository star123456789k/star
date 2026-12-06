package com.prism.music.ui.player

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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
    private var prevBass: Float = 0f
    private var prevSub: Float = 0f
    private var lastAmp: Int = 0
    private var rumbling: Boolean = false

    fun reset(cancelActive: Boolean = false) {
        prevBass = 0f
        prevSub = 0f
        lastAmp = 0
        kickHoldUntilMs = 0L
        if (rumbling && cancelActive) {
            runCatching { vibrator?.cancel() }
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
            1 -> 0.60f
            2 -> 0.52f
            3 -> 0.43f
            else -> 0.35f
        }
        val kickCooldownMs = when (level) {
            1 -> 155L
            2 -> 130L
            3 -> 108L
            else -> 92L
        }
        val subPunchThreshold = when (level) {
            1 -> 0.56f
            2 -> 0.48f
            3 -> 0.38f
            else -> 0.30f
        }
        val subEnter = when (level) {
            1 -> 0.48f
            2 -> 0.38f
            3 -> 0.29f
            else -> 0.22f
        }
        val subExit = subEnter * 0.72f

        val risingKick = safeBass >= kickThreshold &&
            (prevBass < kickThreshold * 0.88f || safeBass - prevBass >= 0.14f)
        val subPunch = safeSub >= subPunchThreshold && subDelta >= 0.11f
        val kickReady = (risingKick || subPunch) && (now - lastKickMs >= kickCooldownMs)

        // 히스테리시스로 지속 극저음 구간 진입/유지 판정
        val subActive = if (rumbling) safeSub >= subExit else safeSub >= subEnter

        if (hasAmplitude) {
            val sustainAmp = if (subActive) computeSubAmplitude(safeSub, safeBass, level, subExit) else 0

            if (kickReady) {
                val bassNorm = ((safeBass - kickThreshold * 0.60f) / (1f - kickThreshold * 0.60f)).coerceIn(0f, 1f)
                val subPunchNorm = if (subPunch) (subDelta * 3.2f + safeSub * 0.45f).coerceIn(0f, 1f) else 0f
                val punchStrength = maxOf(bassNorm, subPunchNorm).coerceIn(0f, 1f)
                val peakAmp = computeKickAmplitude(punchStrength, safeSub, level)

                if (punchStrength >= 0.50f) {
                    // 큰 베이스 킥 / 808 어택: 초미세는 짧고 부드럽게, 이상은 3단계 타격감
                    val bodyAmp = (peakAmp * (if (level == 1) 0.46f else 0.56f)).roundToInt().coerceIn(8, 195)
                    val tailAmp = if (subActive) {
                        sustainAmp.coerceAtLeast(if (level == 1) 5 else 14)
                    } else {
                        (peakAmp * 0.18f).roundToInt().coerceIn(5, 60)
                    }
                    val durations = if (level == 1) longArrayOf(20L, 22L, 24L) else longArrayOf(30L, 34L, 38L)
                    emit(
                        VibrationEffect.createWaveform(
                            durations,
                            intArrayOf(peakAmp, bodyAmp, tailAmp),
                            -1,
                        )
                    )
                    kickHoldUntilMs = now + (if (level == 1) 72L else 92L)
                    lastAmp = if (subActive) tailAmp else 0
                    rumbling = subActive
                    lastRumbleMs = now
                } else if (!subActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (supportsThud || supportsLowTick)) {
                    // 건조한 단발 중·소형 킥: THUD/LOW_TICK 프리미티브로 선명·부드러운 타격감
                    fireDryKick(level, punchStrength, peakAmp)
                    kickHoldUntilMs = now + 45L
                    lastAmp = 0
                    rumbling = false
                } else {
                    val bodyOrTail = if (subActive) {
                        sustainAmp.coerceAtLeast(if (level == 1) 6 else 12)
                    } else {
                        (peakAmp * 0.28f).roundToInt().coerceAtLeast(if (level == 1) 6 else 12)
                    }
                    val durations = if (level == 1) longArrayOf(16L, 20L) else longArrayOf(22L, 28L)
                    emit(
                        VibrationEffect.createWaveform(
                            durations,
                            intArrayOf(peakAmp, bodyOrTail),
                            -1,
                        )
                    )
                    kickHoldUntilMs = now + (if (level == 1) 38L else 50L)
                    lastAmp = if (subActive) sustainAmp else 0
                    rumbling = subActive
                    lastRumbleMs = now
                }
                lastKickMs = now
            } else if (now >= kickHoldUntilMs && subActive && sustainAmp > 0) {
                // 지속 극저음 럼블: 킥 진폭의 1/3~1/4 수준으로 억제해 킥 어택과 뚜렷한 대비감을 유지
                val elapsed = now - lastRumbleMs
                val ampJump = kotlin.math.abs(sustainAmp - lastAmp)
                if (!rumbling || elapsed >= 30L || (elapsed >= 18L && ampJump >= 22)) {
                    val midAmp = if (lastAmp > 0) ((lastAmp + sustainAmp) / 2).coerceIn(1, 255) else sustainAmp
                    emit(
                        VibrationEffect.createWaveform(
                            longArrayOf(18L, 48L),
                            intArrayOf(midAmp, sustainAmp),
                            -1,
                        )
                    )
                    lastAmp = sustainAmp
                    rumbling = true
                    lastRumbleMs = now
                }
            } else if (now >= kickHoldUntilMs && rumbling && !subActive) {
                // 극저음 노트가 끝나는 순간 잔진동 없이 부드럽게 감쇠
                val tailAmp = (lastAmp * 0.30f).roundToInt().coerceIn(0, 48)
                if (tailAmp >= 6) {
                    emit(VibrationEffect.createOneShot(18L, tailAmp))
                } else {
                    runCatching { vibrator?.cancel() }
                }
                lastAmp = 0
                rumbling = false
            }
        } else {
            // 진폭 제어 미지원 기기 폴백: 킥은 THUD/LOW_TICK, 지속 극저음은 약한 펄스
            if (kickReady) {
                val bassNorm = ((safeBass - kickThreshold * 0.60f) / (1f - kickThreshold * 0.60f)).coerceIn(0f, 1f)
                val subPunchNorm = if (subPunch) (subDelta * 3.2f + safeSub * 0.45f).coerceIn(0f, 1f) else 0f
                val punchStrength = maxOf(bassNorm, subPunchNorm).coerceIn(0f, 1f)
                fireDryKick(level, punchStrength, 220)
                lastKickMs = now
            } else if (subActive) {
                val pulseGap = when (level) {
                    1 -> 125L
                    2 -> 98L
                    3 -> 78L
                    else -> 64L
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
            val bodyAmp = (kickAmp * (if (level == 1) 0.46f else 0.56f)).roundToInt().coerceIn(8, 195)
            val subTail = computeSubAmplitude(0.68f, 0.15f, level, 0.12f)
            val durations = if (level == 1) {
                longArrayOf(20L, 22L, 85L, 22L, 24L, 28L)
            } else {
                longArrayOf(30L, 32L, 85L, 32L, 36L, 42L)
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

    private fun computeSubAmplitude(sub: Float, bass: Float, level: Int, floor: Float): Int {
        val norm = ((sub - floor) / (1f - floor)).coerceIn(0f, 1f)
        // 지속 극저음 럼블은 킥 어택과 선명히 구분되도록 낮은 진폭 대역(1/3~1/4 수준)으로 유지
        val shaped = (norm.pow(1.30f) * 0.88f + bass * 0.15f).coerceIn(0f, 1f)
        val (minAmp, maxAmp) = when (level) {
            1 -> 5 to 18
            2 -> 10 to 34
            3 -> 18 to 68
            else -> 28 to 110
        }
        return (minAmp + shaped * (maxAmp - minAmp)).roundToInt().coerceIn(1, 255)
    }

    private fun computeKickAmplitude(intensity: Float, sub: Float, level: Int): Int {
        val boosted = (intensity * 0.85f + sub * 0.22f).coerceIn(0f, 1f)
        val (minAmp, maxAmp) = when (level) {
            1 -> 44 to 80
            2 -> 92 to 148
            3 -> 165 to 232
            else -> 215 to 255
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
                1 -> 0.10f + sub * 0.14f
                2 -> 0.20f + sub * 0.24f
                3 -> 0.36f + sub * 0.34f
                else -> 0.54f + sub * 0.40f
            }.coerceIn(0.08f, 1.0f)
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
}
