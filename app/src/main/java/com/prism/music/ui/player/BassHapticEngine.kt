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
    private var prevBass: Float = 0f
    private var lastAmp: Int = 0
    private var rumbling: Boolean = false

    fun reset(cancelActive: Boolean = false) {
        prevBass = 0f
        lastAmp = 0
        if (rumbling && cancelActive) {
            runCatching { vibrator?.cancel() }
        }
        rumbling = false
    }

    /**
     * 매 틱(~16ms) 실시간 저음 타격(`bassImpact`) + 극저음 지속 에너지(`subBassEnergy`)를 입력받아
     * 서브우퍼 연속 럼블과 킥 타격을 유기적으로 합성합니다.
     *
     * @param level 0: 끄기, 1: 미세, 2: 보통, 3: 강함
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
        val now = SystemClock.elapsedRealtime()

        val kickThreshold = when (level) {
            1 -> 0.56f
            2 -> 0.45f
            else -> 0.36f
        }
        val kickCooldownMs = when (level) {
            1 -> 135L
            2 -> 115L
            else -> 98L
        }
        val subEnter = when (level) {
            1 -> 0.24f
            2 -> 0.17f
            else -> 0.12f
        }
        val subExit = subEnter * 0.72f

        val risingKick = safeBass >= kickThreshold &&
            (prevBass < kickThreshold * 0.90f || safeBass - prevBass >= 0.13f)
        val kickReady = risingKick && (now - lastKickMs >= kickCooldownMs)

        // 히스테리시스로 지속 극저음 구간 진입/유지 판정
        val subActive = if (rumbling) safeSub >= subExit else safeSub >= subEnter

        if (hasAmplitude) {
            val sustainAmp = if (subActive) computeSubAmplitude(safeSub, safeBass, level, subExit) else 0

            if (kickReady) {
                val kickIntensity = ((safeBass - kickThreshold * 0.65f) / (1f - kickThreshold * 0.65f)).coerceIn(0f, 1f)
                val kickAmp = computeKickAmplitude(kickIntensity, safeSub, level)
                if (subActive && sustainAmp > 0) {
                    // 지속 극저음 위에서 킥이 터짐: 강한 킥 어택(26ms) → 자연스럽게 지속 서브 럼블(54ms)로 연결 (끊김 0)
                    emit(
                        VibrationEffect.createWaveform(
                            longArrayOf(26L, 54L),
                            intArrayOf(kickAmp, sustainAmp),
                            -1,
                        )
                    )
                    lastAmp = sustainAmp
                    rumbling = true
                    lastRumbleMs = now
                } else {
                    // 건조한 단발 킥: 선명하고 묵직한 타격감
                    fireDryKick(level, kickIntensity, kickAmp)
                    lastAmp = 0
                    rumbling = false
                }
                lastKickMs = now
            } else if (subActive && sustainAmp > 0) {
                // 지속 극저음 럼블: 28ms마다 66ms 겹침 웨이브폼을 갱신해 아날로그 서브우퍼처럼 매끄럽게 연속 진동
                val elapsed = now - lastRumbleMs
                val ampJump = kotlin.math.abs(sustainAmp - lastAmp)
                if (!rumbling || elapsed >= 28L || (elapsed >= 16L && ampJump >= 24)) {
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
            } else if (rumbling) {
                // 극저음 노트가 끝나는 순간 잔진동 없이 부드럽게 테일 감쇠
                val tailAmp = (lastAmp * 0.30f).roundToInt().coerceIn(0, 60)
                if (tailAmp >= 8) {
                    emit(VibrationEffect.createOneShot(20L, tailAmp))
                } else {
                    runCatching { vibrator?.cancel() }
                }
                lastAmp = 0
                rumbling = false
            }
        } else {
            // 진폭 제어 미지원 기기 폴백: 킥은 THUD, 지속 극저음은 빠른 저음 펄스 연타
            if (kickReady) {
                val kickIntensity = ((safeBass - kickThreshold * 0.65f) / (1f - kickThreshold * 0.65f)).coerceIn(0f, 1f)
                fireDryKick(level, kickIntensity, 200)
                lastKickMs = now
            } else if (subActive) {
                val pulseGap = when (level) {
                    1 -> 88L
                    2 -> 70L
                    else -> 56L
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
    }

    /** 설정 변경 시 사용자가 선택한 서브우퍼 강도를 즉시 체감할 수 있는 샘플 진동 (킥 + 짧은 서브우퍼 여운). */
    fun preview(level: Int) {
        if (level <= 0 || !hasVibrator) return
        if (hasAmplitude) {
            val kickAmp = computeKickAmplitude(0.80f, 0.72f, level)
            val subAmp = computeSubAmplitude(0.70f, 0.25f, level, 0.10f)
            val tailAmp = (subAmp * 0.45f).roundToInt().coerceIn(12, 255)
            emit(
                VibrationEffect.createWaveform(
                    longArrayOf(28L, 72L, 44L),
                    intArrayOf(kickAmp, subAmp, tailAmp),
                    -1,
                )
            )
        } else {
            fireDryKick(level, 0.80f, 200)
        }
    }

    private fun computeSubAmplitude(sub: Float, bass: Float, level: Int, floor: Float): Int {
        val norm = ((sub - floor) / (1f - floor)).coerceIn(0f, 1f)
        // 지수 곡선으로 약한 저음은 섬세하게, 808/드롭 극저음은 묵직하게 뻗어나가게 스케일링
        val shaped = (norm.pow(1.22f) * 0.88f + bass * 0.20f).coerceIn(0f, 1f)
        val (minAmp, maxAmp) = when (level) {
            1 -> 20 to 94
            2 -> 34 to 170
            else -> 54 to 238
        }
        return (minAmp + shaped * (maxAmp - minAmp)).roundToInt().coerceIn(1, 255)
    }

    private fun computeKickAmplitude(intensity: Float, sub: Float, level: Int): Int {
        val boosted = (intensity * 0.82f + sub * 0.24f).coerceIn(0f, 1f)
        val (minAmp, maxAmp) = when (level) {
            1 -> 58 to 132
            2 -> 108 to 220
            else -> 168 to 255
        }
        return (minAmp + boosted * (maxAmp - minAmp)).roundToInt().coerceIn(24, 255)
    }

    private fun fireDryKick(level: Int, intensity: Float, fallbackAmp: Int) {
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (supportsThud || supportsLowTick || supportsTick)) {
            val scale = when (level) {
                1 -> 0.28f + intensity * 0.24f
                2 -> 0.50f + intensity * 0.30f
                else -> 0.74f + intensity * 0.26f
            }.coerceIn(0.18f, 1.0f)

            val comp = VibrationEffect.startComposition()
            when {
                supportsThud -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, scale)
                    if (level >= 2 && supportsLowTick && intensity > 0.55f) {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, (scale * 0.68f).coerceIn(0.2f, 0.92f), 14)
                    }
                }
                supportsLowTick -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale)
                else -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale)
            }
            comp.compose()
        } else {
            val durMs = when (level) {
                1 -> 15L
                2 -> 22L
                else -> 28L
            }
            VibrationEffect.createOneShot(durMs, fallbackAmp.coerceIn(24, 255))
        }
        emit(effect)
    }

    private fun fireFallbackSubPulse(level: Int, sub: Float) {
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (supportsLowTick || supportsThud)) {
            val scale = when (level) {
                1 -> 0.20f + sub * 0.25f
                2 -> 0.36f + sub * 0.34f
                else -> 0.54f + sub * 0.40f
            }.coerceIn(0.15f, 1.0f)
            val comp = VibrationEffect.startComposition()
            comp.addPrimitive(
                if (supportsLowTick) VibrationEffect.Composition.PRIMITIVE_LOW_TICK else VibrationEffect.Composition.PRIMITIVE_THUD,
                scale,
            )
            comp.compose()
        } else {
            VibrationEffect.createOneShot(24L, VibrationEffect.DEFAULT_AMPLITUDE)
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
