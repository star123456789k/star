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
 * - [MelodyAuroraShader]: 앨범 아트 3색 + 강조색 오로라 블롭 & 사비 구간 Bloom + OLED 디더링.
 * - [BassPulseBackdropShader]: 고대비 딥 톤 배경 + 중앙→외곽 고속 강조색 펄스 블러.
 * - [BassChromaEffect]: 강한 킥 타격(>= 0.75) 순간에만 적용되는 1~2px 미세 방사형 색수차.
 *
 * 모든 셰이더는 API 33 미만에서 호출되지 않으며, [ReactiveVisualizer.kt]에 완전한 Canvas 폴백이 구현되어 있습니다.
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
            uniform float3 uC0;
            uniform float3 uC1;
            uniform float3 uC2;
            uniform float3 uAccent;

            float blob(float2 p, float2 center, float2 radii) {
                float2 d = (p - center) / radii;
                return exp(-dot(d, d) * 1.45);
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

                float t = uTime * 0.24;
                float spread = 1.0 + uRms * 0.26 + uBass * 0.08;

                // 앨범 아트 3색의 큰 오로라 블롭이 느리게 유영
                float2 o0 = float2(sin(t * 0.85) * 0.34, cos(t * 0.62) * 0.24 - 0.14);
                float2 o1 = float2(cos(t * 0.71 + 1.9) * 0.38, sin(t * 0.53 + 1.1) * 0.26 + 0.04);
                float2 o2 = float2(sin(t * 0.58 + 4.1) * 0.30, cos(t * 0.79 + 2.6) * 0.28 + 0.22);
                float2 oA = float2(cos(t * 0.44 + 0.7) * 0.20, sin(t * 0.67 + 3.2) * 0.18 - 0.06);

                float b0 = blob(p, o0, float2(0.56, 0.46) * spread);
                float b1 = blob(p, o1, float2(0.52, 0.50) * spread);
                float b2 = blob(p, o2, float2(0.60, 0.44) * spread);
                float bA = blob(p, oA, float2(0.42, 0.38) * (0.95 + uMidHigh * 0.22));

                float3 col = uC0 * b0 * 0.58
                           + uC1 * b1 * 0.52
                           + uC2 * b2 * 0.46
                           + uAccent * bA * (0.20 + uRms * 0.24 + uMidHigh * 0.12);

                // 사비 구간(rmsEnergy 높음)에서 채도와 밝기가 서서히 피어오름 (Bloom)
                float luma = dot(col, float3(0.299, 0.587, 0.114));
                float satBoost = 1.0 + uRms * 0.48;
                col = mix(float3(luma), col, satBoost);
                float bloomGain = 0.72 + uRms * 0.58 + uBass * 0.10;
                col *= bloomGain;

                // 하단 컨트롤 시인성 보호를 위한 자연스러운 감쇠
                float bottomAtten = 1.0 - smoothstep(0.55, 1.0, uv.y) * 0.42;
                col *= bottomAtten;

                // OLED 밴딩 방지 미세 디더
                float dither = (hash12(fragCoord) - 0.5) / 255.0;
                col = clamp(col + dither, 0.0, 0.92);

                float outA = clamp((b0 * 0.46 + b1 * 0.42 + b2 * 0.38 + bA * 0.28) * (0.62 + uRms * 0.38), 0.0, 0.88) * uAlpha;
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
        centerX: Float,
        centerY: Float,
        bass: Float,
        midHigh: Float,
        accent: Color,
        alpha: Float,
    ): ShaderBrush {
        if (width != cachedW || height != cachedH) {
            cachedW = width
            cachedH = height
            shader.setFloatUniform("uRes", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        }
        shader.setFloatUniform("uCenter", centerX, centerY)
        shader.setFloatUniform("uBass", bass)
        shader.setFloatUniform("uMidHigh", midHigh)
        shader.setFloatUniform("uAccent", accent.red, accent.green, accent.blue)
        shader.setFloatUniform("uAlpha", alpha)
        return cachedBrush
    }

    companion object {
        private const val BASS_PULSE_AGSL = """
            uniform float2 uRes;
            uniform float2 uCenter;
            uniform float uBass;
            uniform float uMidHigh;
            uniform float3 uAccent;
            uniform float uAlpha;

            float hash12(float2 p) {
                float3 p3 = fract(float3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            half4 main(float2 fragCoord) {
                float minSide = max(min(uRes.x, uRes.y), 1.0);
                float2 d = (fragCoord - uCenter) / minSide;
                float r = length(d);

                // 평소 딥 톤 고대비 암전 + bassImpact에 맞춘 중앙->외곽 빠른 팽창·수축 펄스
                float pulseRadius = 0.24 + uBass * 0.68;
                float nr = r / max(pulseRadius, 0.15);
                float core = exp(-(nr * nr) * 1.9);
                float ringPos = 0.22 + uBass * 0.56;
                float dr = (r - ringPos) / 0.16;
                float ring = exp(-(dr * dr)) * uBass * 0.45;

                float energy = clamp(core * (0.20 + uBass * 0.92) + ring + core * uMidHigh * 0.12, 0.0, 1.0);
                float3 col = uAccent * energy * 1.15;

                // 하단 영역 부드러운 감쇠
                float uvY = fragCoord.y / max(uRes.y, 1.0);
                col *= (1.0 - smoothstep(0.62, 1.0, uvY) * 0.48);

                float dither = (hash12(fragCoord) - 0.5) / 255.0;
                col = clamp(col + dither, 0.0, 0.95);

                // 고대비 딥 톤 베이스(어두운 베일) + 강조색 펄스 합성
                float veilAlpha = (0.44 - uBass * 0.08) * uAlpha;
                float pulseAlpha = clamp(energy * 0.72, 0.0, 0.78) * uAlpha;
                float outAlpha = clamp(max(veilAlpha, pulseAlpha), 0.0, 0.88);
                return half4(half3(col * pulseAlpha), half(outAlpha));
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
        shader.setFloatUniform("uShift", shiftPx.coerceIn(0f, 2.4f))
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
