package com.prism.music.ui.player

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * 실시간 저음 킥(`bassImpact`) 연동 촉각 햅틱 엔진.
 * - API 30+(Android 11+): 리니어 진동 모터용 `PRIMITIVE_THUD` / `PRIMITIVE_LOW_TICK`으로 묵직하고 깔끔한 킥 타격감 구현.
 * - API 33+(Android 13+): `VibrationAttributes.USAGE_MEDIA` 지정으로 홈 화면·다른 앱 사용 중(전역 백그라운드 재생)에도 차단 없이 작동.
 * - API 26~29: 짧은 `VibrationEffect.createOneShot` + `AudioAttributes.USAGE_MEDIA` 폴백.
 * - 쿨다운 및 강도 스케일링으로 웅웅거림과 배터리 소모를 방지합니다.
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

    private val hasVibrator: Boolean = runCatching { vibrator?.hasVibrator() == true }.getOrDefault(false)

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

    private var lastFireMs: Long = 0L
    private var prevBass: Float = 0f

    fun reset() {
        prevBass = 0f
    }

    /**
     * 매 프레임(120fps) 실시간 `bassImpact`를 받아 킥 상승 에지 순간에만 햅틱을 발화합니다.
     * @param level 0: 끄기, 1: 미세, 2: 보통, 3: 강함
     */
    fun step(bassImpact: Float, level: Int, playing: Boolean) {
        if (!playing || level <= 0 || !hasVibrator) {
            prevBass = 0f
            return
        }
        val threshold = when (level) {
            1 -> 0.64f
            2 -> 0.54f
            else -> 0.45f
        }
        val cooldownMs = when (level) {
            1 -> 165L
            2 -> 145L
            else -> 128L
        }
        val now = SystemClock.elapsedRealtime()
        val risingEdge = bassImpact >= threshold && (prevBass < threshold * 0.92f || bassImpact - prevBass >= 0.14f)
        if (risingEdge && now - lastFireMs >= cooldownMs) {
            val intensity = ((bassImpact - threshold * 0.7f) / (1f - threshold * 0.7f)).coerceIn(0f, 1f)
            fireKick(level, intensity)
            lastFireMs = now
        }
        prevBass = bassImpact
    }

    /** 설정 변경 시 사용자가 선택한 강도를 즉시 체감할 수 있는 1회 샘플 진동. */
    fun preview(level: Int) {
        if (level <= 0 || !hasVibrator) return
        fireKick(level, 0.75f)
    }

    private fun fireKick(level: Int, intensity: Float) {
        val vib = vibrator ?: return
        runCatching {
                val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (supportsThud || supportsLowTick || supportsTick)) {
                val scale = when (level) {
                    1 -> 0.24f + intensity * 0.22f
                    2 -> 0.44f + intensity * 0.30f
                    else -> 0.68f + intensity * 0.32f
                }.coerceIn(0.15f, 1.0f)

                val comp = VibrationEffect.startComposition()
                when {
                    supportsThud -> {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, scale)
                        if (level == 3 && supportsLowTick && intensity > 0.65f) {
                            comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, (scale * 0.65f).coerceIn(0.2f, 0.9f), 14)
                        }
                    }
                    supportsLowTick -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale)
                    else -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale)
                }
                comp.compose()
            } else {
                val durMs = when (level) {
                    1 -> 11L
                    2 -> 17L
                    else -> 23L
                }
                val amp = when (level) {
                    1 -> (48 + intensity * 45).toInt()
                    2 -> (92 + intensity * 65).toInt()
                    else -> (148 + intensity * 90).toInt()
                }.coerceIn(24, 255)
                VibrationEffect.createOneShot(durMs, amp)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && mediaVibrationAttributes != null) {
                vib.vibrate(effect, mediaVibrationAttributes)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(effect, legacyMediaAudioAttributes)
            }
        }
    }
}
