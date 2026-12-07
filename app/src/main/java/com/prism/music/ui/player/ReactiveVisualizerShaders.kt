package com.prism.music.ui.player

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import kotlin.math.cos
import kotlin.math.sin

/**
 * API 33+ (Android 13+) 경량 AGSL(RuntimeShader) 셰이더 모음.
 * - [MelodyAuroraShader]: 앨범 아트 3색 + 강조색으로 흐르는 실크 오로라 커튼 & 클라이맥스 융합 시 단일 패스 베이스 림 통합.
 * - [BassPulseBackdropShader]: 딥 스페이스 기반의 선명하고 균형 잡힌 4면·전체 강조색 네뷸라 발광.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class MelodyAuroraShader {
    private val shader = RuntimeShader(MELODY_AURORA_AGSL)
    private val cachedBrush = ShaderBrush(shader)
    private var cachedW = -1f
    private var cachedH = -1f

    fun brush(
        width: Float,
        height: Float,
        timeSec: Float,
        rms: Float,
        bass: Float,
        midHigh: Float,
        c0: Color,
        c1: Color,
        c2: Color,
        accent: Color,
        alpha: Float,
        glassOptics: Float = 0f,
        crystal: Float = 0f,
        bassMix: Float = 0f,
        bassPulse: Float = 0f,
    ): ShaderBrush {
        if (width != cachedW || height != cachedH) {
            cachedW = width
            cachedH = height
            shader.setFloatUniform("uRes", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        }
        val t = timeSec * 0.28f
        shader.setFloatUniform("uTime", timeSec)
        shader.setFloatUniform("uRms", rms)
        shader.setFloatUniform("uBass", bass)
        shader.setFloatUniform("uMidHigh", midHigh)
        shader.setFloatUniform("uAlpha", alpha)
        shader.setFloatUniform("uGlassOptics", glassOptics)
        shader.setFloatUniform("uCrystal", crystal)
        shader.setFloatUniform("uBassMix", bassMix)
        shader.setFloatUniform("uBassPulse", bassPulse)
        shader.setFloatUniform(
            "uO01",
            sin(t * 0.85f) * 0.36f - 0.10f,
            cos(t * 0.58f) * 0.22f - 0.28f,
            cos(t * 0.72f + 1.9f) * 0.38f + 0.14f,
            sin(t * 0.52f + 1.1f) * 0.24f - 0.02f,
        )
        shader.setFloatUniform(
            "uO23",
            sin(t * 0.60f + 3.8f) * 0.34f - 0.08f,
            cos(t * 0.70f + 2.4f) * 0.22f + 0.28f,
            cos(t * 0.48f + 0.7f) * 0.32f + 0.12f,
            sin(t * 0.62f + 4.4f) * 0.18f + 0.36f,
        )
        shader.setFloatUniform("uC0", c0.red, c0.green, c0.blue)
        shader.setFloatUniform("uC1", c1.red, c1.green, c1.blue)
        shader.setFloatUniform("uC2", c2.red, c2.green, c2.blue)
        shader.setFloatUniform("uAccent", accent.red, accent.green, accent.blue)
        return cachedBrush
    }

    companion object {
        private const val MELODY_AURORA_AGSL = """
            uniform float2 uRes;
            uniform float uTime;
            uniform float uRms;
            uniform float uBass;
            uniform float uMidHigh;
            uniform float uAlpha;
            uniform float uGlassOptics;
            uniform float uCrystal;
            uniform float uBassMix;
            uniform float uBassPulse;
            uniform float4 uO01;
            uniform float4 uO23;
            uniform float3 uC0;
            uniform float3 uC1;
            uniform float3 uC2;
            uniform float3 uAccent;

            float blob(float2 p, float2 center, float2 radii) {
                float2 d = (p - center) / radii;
                return exp(-dot(d, d) * 1.12);
            }

            float hash12(float2 p) {
                float3 p3 = fract(float3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / uRes;
                float aspect = uRes.x / max(uRes.y, 1.0);
                float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.5);

                float t = uTime * 0.28;
                float spread = 1.04 + uRms * 0.20 + uBass * 0.06;

                float ribbonA = sin(p.x * 3.1 + p.y * 1.9 + t * 1.45) * 0.5 + 0.5;
                float ribbonB = cos(p.x * 2.2 - p.y * 2.8 - t * 1.15 + 1.4) * 0.5 + 0.5;
                float rMix = ribbonA * 0.55 + ribbonB * 0.45;
                float curtain = rMix * (0.68 + 0.32 * rMix);

                float b0 = blob(p, uO01.xy, float2(0.74, 0.56) * spread);
                float b1 = blob(p, uO01.zw, float2(0.70, 0.60) * spread);
                float b2 = blob(p, uO23.xy, float2(0.78, 0.58) * spread);
                float b3 = blob(p, uO23.zw, float2(0.72, 0.56) * (1.0 + uMidHigh * 0.18));

                float2 edgeDist = min(uv, 1.0 - uv);
                float edgeBand = exp(-min(edgeDist.x, edgeDist.y) * 4.5);
                float cornerGlow = exp(-length(edgeDist) * 2.6) * 0.45;
                float edgeWeight = clamp((edgeBand * 0.68 + cornerGlow) * (0.78 + 0.22 * ribbonA), 0.0, 1.0);

                float3 auroraMix = uC0 * (b0 * 0.46 + curtain * 0.16)
                                 + uC1 * (b1 * 0.44 + (1.0 - curtain) * 0.14)
                                 + uC2 * (b2 * 0.42)
                                 + uAccent * (b3 * 0.36 + edgeWeight * (0.34 + uRms * 0.16 + uMidHigh * 0.14));

                float luma = dot(auroraMix, float3(0.299, 0.587, 0.114));
                float satBoost = 1.18 + uRms * 0.32 + uMidHigh * 0.12;
                float3 col = mix(float3(luma), auroraMix, satBoost);

                float bloomGain = 0.84 + uRms * 0.28 + uBass * 0.10 + uMidHigh * 0.08;
                col *= bloomGain;

                if (uBassMix > 0.005) {
                    float bRim = clamp((exp(-edgeDist.x * 3.8) + exp(-edgeDist.y * 3.7) * 0.96) * 0.55, 0.0, 1.0);
                    float bEnergy = (0.32 + uRms * 0.14 + uBassPulse * 0.36 + uMidHigh * 0.08) * uBassMix;
                    col += uAccent * (bRim * (0.85 + uBassPulse * 0.35) * bEnergy);
                }

                if (uGlassOptics > 0.02) {
                    float caustA = sin(p.x * 5.8 + p.y * 4.2 + uTime * 0.55) * cos(p.x * 4.1 - p.y * 5.3 - uTime * 0.42);
                    float c2 = caustA * caustA;
                    float caustic = c2 * c2 * (0.045 + uMidHigh * 0.035) * uGlassOptics;
                    col += mix(uAccent, float3(1.0), 0.58) * caustic;
                    if (uCrystal > 0.02) {
                        float prismWave = 0.5 + 0.5 * sin((uv.x - uv.y) * 9.0 + uTime * 0.6);
                        col += mix(float3(0.45, 0.90, 1.0), float3(0.85, 0.65, 1.0), prismWave) * caustic * 1.15 * uCrystal;
                    }
                }

                col = col / (1.0 + col * 0.78);

                float dither = (hash12(fragCoord) - 0.5) / 255.0;
                col = clamp(col + dither, 0.0, 0.68);

                float baseOut = (0.46 + (b0 + b1 + b2 + b3) * 0.16 + curtain * 0.10 + edgeWeight * 0.24) * (0.88 + uRms * 0.12);
                float outA = clamp(baseOut + uBassMix * 0.08, 0.0, 0.76) * uAlpha;
                return half4(half3(col * outA), half(outA));
            }
        """
    }
}

/** 빌드 42(클래식) 멜로디 모드 전용 AGSL 셰이더: 간결하고 눈부심 없는 4블롭 실크 오로라. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class MelodyAuroraClassicShader {
    private val shader = RuntimeShader(MELODY_AURORA_BUILD42_AGSL)
    private val cachedBrush = ShaderBrush(shader)
    private var cachedW = -1f
    private var cachedH = -1f

    fun brush(
        width: Float,
        height: Float,
        timeSec: Float,
        rms: Float,
        bass: Float,
        midHigh: Float,
        c0: Color,
        c1: Color,
        c2: Color,
        accent: Color,
        alpha: Float,
        glassOptics: Float = 0f,
        crystal: Float = 0f,
        bassMix: Float = 0f,
        bassPulse: Float = 0f,
    ): ShaderBrush {
        if (width != cachedW || height != cachedH) {
            cachedW = width
            cachedH = height
            shader.setFloatUniform("uRes", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        }
        val t = timeSec * 0.22f
        shader.setFloatUniform("uTime", timeSec)
        shader.setFloatUniform("uRms", rms)
        shader.setFloatUniform("uBass", bass)
        shader.setFloatUniform("uMidHigh", midHigh)
        shader.setFloatUniform("uAlpha", alpha)
        shader.setFloatUniform("uGlassOptics", glassOptics)
        shader.setFloatUniform("uCrystal", crystal)
        shader.setFloatUniform("uBassMix", bassMix)
        shader.setFloatUniform("uBassPulse", bassPulse)
        shader.setFloatUniform(
            "uO01",
            sin(t * 0.78f) * 0.34f - 0.12f,
            cos(t * 0.55f) * 0.22f - 0.28f,
            cos(t * 0.65f + 1.9f) * 0.36f + 0.14f,
            sin(t * 0.49f + 1.1f) * 0.24f - 0.02f,
        )
        shader.setFloatUniform(
            "uO23",
            sin(t * 0.52f + 3.8f) * 0.32f - 0.06f,
            cos(t * 0.68f + 2.4f) * 0.20f + 0.30f,
            cos(t * 0.42f + 0.6f) * 0.30f + 0.10f,
            sin(t * 0.58f + 4.5f) * 0.18f + 0.36f,
        )
        shader.setFloatUniform("uC0", c0.red, c0.green, c0.blue)
        shader.setFloatUniform("uC1", c1.red, c1.green, c1.blue)
        shader.setFloatUniform("uC2", c2.red, c2.green, c2.blue)
        shader.setFloatUniform("uAccent", accent.red, accent.green, accent.blue)
        return cachedBrush
    }

    companion object {
        private const val MELODY_AURORA_BUILD42_AGSL = """
            uniform float2 uRes;
            uniform float uTime;
            uniform float uRms;
            uniform float uBass;
            uniform float uMidHigh;
            uniform float uAlpha;
            uniform float uGlassOptics;
            uniform float uCrystal;
            uniform float uBassMix;
            uniform float uBassPulse;
            uniform float4 uO01;
            uniform float4 uO23;
            uniform float3 uC0;
            uniform float3 uC1;
            uniform float3 uC2;
            uniform float3 uAccent;

            float blob(float2 p, float2 center, float2 radii) {
                float2 d = (p - center) / radii;
                return exp(-dot(d, d) * 1.15);
            }

            float hash12(float2 p) {
                float3 p3 = fract(float3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / uRes;
                float aspect = uRes.x / max(uRes.y, 1.0);
                float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.5);

                float spread = 1.05 + uRms * 0.16 + uBass * 0.04;

                float b0 = blob(p, uO01.xy, float2(0.72, 0.58) * spread);
                float b1 = blob(p, uO01.zw, float2(0.68, 0.62) * spread);
                float b2 = blob(p, uO23.xy, float2(0.76, 0.58) * spread);
                float b3 = blob(p, uO23.zw, float2(0.70, 0.56) * (1.0 + uMidHigh * 0.12));

                float2 edgeDist = min(uv, 1.0 - uv);
                float edgeBand = exp(-min(edgeDist.x, edgeDist.y) * 5.2);
                float cornerGlow = exp(-length(edgeDist) * 3.0) * 0.35;
                float edgeWeight = clamp(edgeBand * 0.65 + cornerGlow, 0.0, 1.0);

                float3 col = uC0 * b0 * 0.34
                           + uC1 * b1 * 0.32
                           + uC2 * b2 * 0.30
                           + uAccent * (b3 * 0.24 + edgeWeight * (0.20 + uRms * 0.10 + uMidHigh * 0.06));

                float luma = dot(col, float3(0.299, 0.587, 0.114));
                float satBoost = 1.06 + uRms * 0.22;
                col = mix(float3(luma), col, satBoost);

                float gentleLift = 0.68 + uRms * 0.20 + uBass * 0.06;
                col *= gentleLift;

                if (uBassMix > 0.005) {
                    float bRim = clamp((exp(-edgeDist.x * 3.8) + exp(-edgeDist.y * 3.7) * 0.96) * 0.52, 0.0, 1.0);
                    float bEnergy = (0.28 + uRms * 0.12 + uBassPulse * 0.34 + uMidHigh * 0.08) * uBassMix;
                    col += uAccent * (bRim * (0.85 + uBassPulse * 0.35) * bEnergy);
                }

                if (uGlassOptics > 0.02) {
                    float caustA = sin(p.x * 5.2 + p.y * 3.8 + uTime * 0.45) * cos(p.x * 3.6 - p.y * 4.9 - uTime * 0.35);
                    float c2 = caustA * caustA;
                    float caustic = c2 * c2 * (0.032 + uMidHigh * 0.028) * uGlassOptics;
                    col += mix(uAccent, float3(1.0), 0.60) * caustic;
                    if (uCrystal > 0.02) {
                        col += float3(0.55, 0.92, 1.0) * caustic * 0.45 * uCrystal;
                    }
                }

                col = col / (1.0 + col * 1.15);

                float dither = (hash12(fragCoord) - 0.5) / 255.0;
                col = clamp(col + dither, 0.0, 0.52);

                float baseOut = (0.38 + (b0 + b1 + b2 + b3) * 0.14 + edgeWeight * 0.22) * (0.86 + uRms * 0.14);
                float outA = clamp(baseOut + uBassMix * 0.08, 0.0, 0.66) * uAlpha;
                return half4(half3(col * outA), half(outA));
            }
        """
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class BassPulseBackdropShader {
    private val shader = RuntimeShader(BASS_PULSE_AGSL)
    private val cachedBrush = ShaderBrush(shader)
    private var cachedW = -1f
    private var cachedH = -1f

    fun brush(
        width: Float,
        height: Float,
        timeSec: Float,
        bass: Float,
        midHigh: Float,
        rms: Float,
        accent: Color,
        alpha: Float,
        glassOptics: Float = 0f,
        crystal: Float = 0f,
    ): ShaderBrush {
        if (width != cachedW || height != cachedH) {
            cachedW = width
            cachedH = height
            shader.setFloatUniform("uRes", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        }
        shader.setFloatUniform("uTime", timeSec)
        shader.setFloatUniform("uDrift", sin(timeSec * 0.42f) * 0.14f, cos(timeSec * 0.34f) * 0.16f)
        shader.setFloatUniform("uBass", bass)
        shader.setFloatUniform("uMidHigh", midHigh)
        shader.setFloatUniform("uRms", rms)
        shader.setFloatUniform("uAccent", accent.red, accent.green, accent.blue)
        shader.setFloatUniform("uAlpha", alpha)
        shader.setFloatUniform("uGlassOptics", glassOptics)
        shader.setFloatUniform("uCrystal", crystal)
        return cachedBrush
    }

    companion object {
        private const val BASS_PULSE_AGSL = """
            uniform float2 uRes;
            uniform float uTime;
            uniform float2 uDrift;
            uniform float uBass;
            uniform float uMidHigh;
            uniform float uRms;
            uniform float3 uAccent;
            uniform float uAlpha;
            uniform float uGlassOptics;
            uniform float uCrystal;

            float hash12(float2 p) {
                float3 p3 = fract(float3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / uRes;
                float aspect = uRes.x / max(uRes.y, 1.0);
                float2 centered = float2((uv.x - 0.5) * aspect, uv.y - 0.5);

                float edgeX = min(uv.x, 1.0 - uv.x);
                float edgeY = min(uv.y, 1.0 - uv.y);
                float edgeWave = 0.86 + 0.14 * sin(uTime * 1.1 + (uv.x * 4.5 + uv.y * 5.0));
                float rimX = exp(-edgeX * 3.8);
                float rimY = exp(-edgeY * 3.7);
                float perimeterGlow = clamp((rimX + rimY * 0.96) * 0.58 * edgeWave, 0.0, 1.0);

                float2 dVec = centered - uDrift;
                float nebula = exp(-dot(dVec, dVec) * 0.92);

                float energy = 0.36 + uRms * 0.14 + uBass * 0.32 + uMidHigh * 0.10;
                float field = clamp(perimeterGlow * (0.82 + uBass * 0.34) + nebula * (0.48 + uBass * 0.24), 0.0, 1.15);

                float3 col = uAccent * (field * energy * 1.48);
                if (uGlassOptics > 0.02) {
                    float ca = sin(uv.x * 11.0 + uTime * 0.7) * cos(uv.y * 9.0 - uTime * 0.5);
                    float ca2 = ca * ca;
                    float caustic = ca2 * ca2 * perimeterGlow * (0.06 + uBass * 0.05) * uGlassOptics;
                    col += mix(uAccent, float3(1.0), 0.52) * caustic;
                    if (uCrystal > 0.02) {
                        float pe = sin(uv.x * 14.0 - uTime * 0.8) * cos(uv.y * 12.0 + uTime * 0.6);
                        float pe2 = pe * pe;
                        col += float3(0.45, 0.94, 1.0) * (pe2 * pe2 * perimeterGlow) * (0.065 + uBass * 0.05) * uCrystal;
                    }
                }
                col = col / (1.0 + col * 0.72);

                float dither = (hash12(fragCoord) - 0.5) / 255.0;
                col = clamp(col + dither, 0.0, 0.62);

                float veilAlpha = 0.28 * uAlpha;
                float glowAlpha = clamp(field * (0.50 + uBass * 0.22), 0.0, 0.72) * uAlpha;
                float outAlpha = clamp(max(veilAlpha, glowAlpha), 0.0, 0.76);
                return half4(half3(col * glowAlpha), half(outAlpha));
            }
        """
    }
}
