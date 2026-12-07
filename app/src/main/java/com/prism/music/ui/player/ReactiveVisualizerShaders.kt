package com.prism.music.ui.player

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeRenderEffect

/**
 * API 33+ (Android 13+) 경량 AGSL(RuntimeShader) 셰이더 모음.
 * - [MelodyAuroraShader]: 앨범 아트 3색 + 강조색으로 흐르는 실크 오로라 커튼 & 화려한 사비 블룸 (화면 상단~최하단 및 4면 가장자리 균일).
 * - [BassPulseBackdropShader]: 딥 스페이스 기반의 선명하고 균형 잡힌 4면·전체 강조색 네뷸라 발광 (눈뽕은 억제하면서 한층 화사하고 역동적인 반응).
 * - [BassChromaEffect]: 강한 킥 타격(>= 0.75) 순간에만 적용되는 1~2px 미세 방사형 색수차.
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
    ): ShaderBrush {
        if (width != cachedW || height != cachedH) {
            cachedW = width
            cachedH = height
            shader.setFloatUniform("uRes", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        }
        shader.setFloatUniform("uTime", timeSec)
        shader.setFloatUniform("uRms", rms)
        shader.setFloatUniform("uBass", bass)
        shader.setFloatUniform("uMidHigh", midHigh)
        shader.setFloatUniform("uAlpha", alpha)
        shader.setFloatUniform("uGlassOptics", glassOptics)
        shader.setFloatUniform("uCrystal", crystal)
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

                // 유려하게 흐르는 실크 오로라 커튼 폴드(물결 리본)
                float ribbonA = sin(p.x * 3.1 + p.y * 1.9 + t * 1.45) * 0.5 + 0.5;
                float ribbonB = cos(p.x * 2.2 - p.y * 2.8 - t * 1.15 + 1.4) * 0.5 + 0.5;
                float curtain = pow(ribbonA * 0.55 + ribbonB * 0.45, 1.35);

                // 화면 상단~중앙~최하단까지 풍성하게 유영하는 4개 오로라 블롭
                float2 o0 = float2(sin(t * 0.85) * 0.36 - 0.10, cos(t * 0.58) * 0.22 - 0.28);
                float2 o1 = float2(cos(t * 0.72 + 1.9) * 0.38 + 0.14, sin(t * 0.52 + 1.1) * 0.24 - 0.02);
                float2 o2 = float2(sin(t * 0.60 + 3.8) * 0.34 - 0.08, cos(t * 0.70 + 2.4) * 0.22 + 0.28);
                float2 o3 = float2(cos(t * 0.48 + 0.7) * 0.32 + 0.12, sin(t * 0.62 + 4.4) * 0.18 + 0.36);

                float b0 = blob(p, o0, float2(0.74, 0.56) * spread);
                float b1 = blob(p, o1, float2(0.70, 0.60) * spread);
                float b2 = blob(p, o2, float2(0.78, 0.58) * spread);
                float b3 = blob(p, o3, float2(0.72, 0.56) * (1.0 + uMidHigh * 0.18));

                // 4면 가장자리(상/하/좌/우)에 흐르는 프리즘 엣지 글로우
                float2 edgeDist = min(uv, 1.0 - uv);
                float edgeBand = exp(-min(edgeDist.x, edgeDist.y) * 4.5);
                float cornerGlow = exp(-length(edgeDist) * 2.6) * 0.45;
                float edgeWeight = clamp((edgeBand * 0.68 + cornerGlow) * (0.78 + 0.22 * ribbonA), 0.0, 1.0);

                float3 auroraMix = uC0 * (b0 * 0.46 + curtain * 0.16)
                                 + uC1 * (b1 * 0.44 + (1.0 - curtain) * 0.14)
                                 + uC2 * (b2 * 0.42)
                                 + uAccent * (b3 * 0.36 + edgeWeight * (0.34 + uRms * 0.16 + uMidHigh * 0.14));

                // 채도 풍부화 + 사비 구간에서 화려하되 눈부시지 않게 피어오르는 Bloom
                float luma = dot(auroraMix, float3(0.299, 0.587, 0.114));
                float satBoost = 1.18 + uRms * 0.32 + uMidHigh * 0.12;
                float3 col = mix(float3(luma), auroraMix, satBoost);

                float bloomGain = 0.84 + uRms * 0.28 + uBass * 0.10 + uMidHigh * 0.08;
                col *= bloomGain;

                // iOS 26 리퀴드 글래스: 오디오에 반응해 유려하게 일렁이는 은은한 유리 커스틱 반사광 + 크리스탈 프리즘 색분산
                if (uGlassOptics > 0.02) {
                    float caustA = sin(p.x * 5.8 + p.y * 4.2 + uTime * 0.55) * cos(p.x * 4.1 - p.y * 5.3 - uTime * 0.42);
                    float caustic = pow(abs(caustA), 4.5) * (0.045 + uMidHigh * 0.035) * uGlassOptics;
                    col += mix(uAccent, float3(1.0), 0.58) * caustic;
                    if (uCrystal > 0.02) {
                        float caustR = pow(abs(sin(p.x * 6.0 + p.y * 4.4 + uTime * 0.57) * cos(p.x * 4.2 - p.y * 5.2 - uTime * 0.41)), 5.0);
                        float caustB = pow(abs(sin(p.x * 5.6 + p.y * 4.0 + uTime * 0.53) * cos(p.x * 4.0 - p.y * 5.4 - uTime * 0.43)), 5.0);
                        col += float3(0.45 * caustB, 0.85 * caustic, 0.95 * caustR) * (0.045 + uMidHigh * 0.035) * uCrystal;
                    }
                }

                // 소프트 롤오프(눈뽕 방지하면서 훨씬 화려하고 생동감 있게)
                col = col / (1.0 + col * 0.78);

                float dither = (hash12(fragCoord) - 0.5) / 255.0;
                col = clamp(col + dither, 0.0, 0.68);

                float outA = clamp((0.46 + (b0 + b1 + b2 + b3) * 0.16 + curtain * 0.10 + edgeWeight * 0.24) * (0.88 + uRms * 0.12), 0.0, 0.74) * uAlpha;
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
    ): ShaderBrush {
        if (width != cachedW || height != cachedH) {
            cachedW = width
            cachedH = height
            shader.setFloatUniform("uRes", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        }
        shader.setFloatUniform("uTime", timeSec)
        shader.setFloatUniform("uRms", rms)
        shader.setFloatUniform("uBass", bass)
        shader.setFloatUniform("uMidHigh", midHigh)
        shader.setFloatUniform("uAlpha", alpha)
        shader.setFloatUniform("uGlassOptics", glassOptics)
        shader.setFloatUniform("uCrystal", crystal)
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

                float t = uTime * 0.22;
                float spread = 1.05 + uRms * 0.16 + uBass * 0.04;

                float2 o0 = float2(sin(t * 0.78) * 0.34 - 0.12, cos(t * 0.55) * 0.22 - 0.28);
                float2 o1 = float2(cos(t * 0.65 + 1.9) * 0.36 + 0.14, sin(t * 0.49 + 1.1) * 0.24 - 0.02);
                float2 o2 = float2(sin(t * 0.52 + 3.8) * 0.32 - 0.06, cos(t * 0.68 + 2.4) * 0.20 + 0.30);
                float2 o3 = float2(cos(t * 0.42 + 0.6) * 0.30 + 0.10, sin(t * 0.58 + 4.5) * 0.18 + 0.36);

                float b0 = blob(p, o0, float2(0.72, 0.58) * spread);
                float b1 = blob(p, o1, float2(0.68, 0.62) * spread);
                float b2 = blob(p, o2, float2(0.76, 0.58) * spread);
                float b3 = blob(p, o3, float2(0.70, 0.56) * (1.0 + uMidHigh * 0.12));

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

                if (uGlassOptics > 0.02) {
                    float caustA = sin(p.x * 5.2 + p.y * 3.8 + uTime * 0.45) * cos(p.x * 3.6 - p.y * 4.9 - uTime * 0.35);
                    float caustic = pow(abs(caustA), 4.8) * (0.032 + uMidHigh * 0.028) * uGlassOptics;
                    col += mix(uAccent, float3(1.0), 0.60) * caustic;
                    if (uCrystal > 0.02) {
                        col += float3(0.55, 0.92, 1.0) * caustic * 0.45 * uCrystal;
                    }
                }

                col = col / (1.0 + col * 1.15);

                float dither = (hash12(fragCoord) - 0.5) / 255.0;
                col = clamp(col + dither, 0.0, 0.52);

                float outA = clamp((0.38 + (b0 + b1 + b2 + b3) * 0.14 + edgeWeight * 0.22) * (0.86 + uRms * 0.14), 0.0, 0.62) * uAlpha;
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

                // 화면 4면 가장자리 전체에서 화사하고 균일하게 스며드는 강조색 네온 림
                float edgeX = min(uv.x, 1.0 - uv.x);
                float edgeY = min(uv.y, 1.0 - uv.y);
                float edgeWave = 0.86 + 0.14 * sin(uTime * 1.1 + (uv.x * 4.5 + uv.y * 5.0));
                float rimX = exp(-edgeX * 3.8);
                float rimY = exp(-edgeY * 3.7);
                float perimeterGlow = clamp((rimX + rimY * 0.96) * 0.58 * edgeWave, 0.0, 1.0);

                // 화면 중앙~하단까지 자연스럽게 번지는 우주 성운(Nebula) 글로우
                float2 drift = float2(sin(uTime * 0.42) * 0.14, cos(uTime * 0.34) * 0.16);
                float nebula = exp(-dot(centered - drift, centered - drift) * 0.92);

                // 기존보다 한 단계 더 밝고 선명하게(눈뽕은 소프트 롤오프로 안전하게 억제)
                float energy = 0.36 + uRms * 0.14 + uBass * 0.32 + uMidHigh * 0.10;
                float field = clamp(perimeterGlow * (0.82 + uBass * 0.34) + nebula * (0.48 + uBass * 0.24), 0.0, 1.15);

                float3 col = uAccent * (field * energy * 1.48);
                if (uGlassOptics > 0.02) {
                    float caustic = pow(abs(sin(uv.x * 11.0 + uTime * 0.7) * cos(uv.y * 9.0 - uTime * 0.5)), 5.0) * perimeterGlow * (0.06 + uBass * 0.05) * uGlassOptics;
                    col += mix(uAccent, float3(1.0), 0.52) * caustic;
                    if (uCrystal > 0.02) {
                        float prismEdge = pow(abs(sin(uv.x * 14.0 - uTime * 0.8) * cos(uv.y * 12.0 + uTime * 0.6)), 5.5) * perimeterGlow;
                        col += float3(0.45, 0.94, 1.0) * prismEdge * (0.065 + uBass * 0.05) * uCrystal;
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

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class BassChromaEffect {
    private val shader = RuntimeShader(BASS_CHROMA_AGSL)

    fun renderEffectOrNull(width: Float, height: Float, shiftPx: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (shiftPx <= 0.06f || width <= 1f || height <= 1f) return null
        shader.setFloatUniform("uRes", width, height)
        shader.setFloatUniform("uShift", shiftPx.coerceIn(0f, 2.0f))
        return RenderEffect.createRuntimeShaderEffect(shader, "uContent").asComposeRenderEffect()
    }

    companion object {
        private const val BASS_CHROMA_AGSL = """
            uniform shader uContent;
            uniform float2 uRes;
            uniform float uShift;

            half4 main(float2 coord) {
                float2 center = uRes * 0.5;
                float2 dir = coord - center;
                float len = max(length(dir), 1.0);
                float2 unitDir = dir / len;
                float edgeFactor = clamp(len / max(min(uRes.x, uRes.y) * 0.5, 1.0), 0.25, 1.0);
                float2 off = unitDir * (uShift * edgeFactor);

                half4 cG = uContent.eval(coord);
                half r = uContent.eval(coord + off).r;
                half b = uContent.eval(coord - off).b;
                return half4(r, cG.g, b, cG.a);
            }
        """
    }
}
