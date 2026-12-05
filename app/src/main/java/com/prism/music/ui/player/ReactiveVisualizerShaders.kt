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
 * - 눈부심(눈뽕) 방지 설계: 극단적인 명암 점멸 대신 화면 전체와 4면 가장자리에 은은하고 균일한
 *   기본 광채를 유지하고, 오디오 에너지에는 절제된(+12~20%) 호흡만 더해 장시간 감상해도 편안합니다.
 * - 하단 암전 단절 제거: 화면 상단부터 최하단까지 빛과 색감이 끊기지 않고 자연스럽게 이어집니다.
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

                // 상단·중앙·하단·가장자리 전체에 고르게 유영하는 4개 실크 오로라 블롭
                float2 o0 = float2(sin(t * 0.78) * 0.34 - 0.12, cos(t * 0.55) * 0.22 - 0.28);
                float2 o1 = float2(cos(t * 0.65 + 1.9) * 0.36 + 0.14, sin(t * 0.49 + 1.1) * 0.24 - 0.02);
                float2 o2 = float2(sin(t * 0.52 + 3.8) * 0.32 - 0.06, cos(t * 0.68 + 2.4) * 0.20 + 0.30);
                float2 o3 = float2(cos(t * 0.42 + 0.6) * 0.30 + 0.10, sin(t * 0.58 + 4.5) * 0.18 + 0.36);

                float b0 = blob(p, o0, float2(0.72, 0.58) * spread);
                float b1 = blob(p, o1, float2(0.68, 0.62) * spread);
                float b2 = blob(p, o2, float2(0.76, 0.58) * spread);
                float b3 = blob(p, o3, float2(0.70, 0.56) * (1.0 + uMidHigh * 0.12));

                // 4면 가장자리(상/하/좌/우) 은은한 테두리 광채 — 화면 전체에 균형 잡힌 분위기
                float2 edgeDist = min(uv, 1.0 - uv);
                float edgeBand = exp(-min(edgeDist.x, edgeDist.y) * 5.2);
                float cornerGlow = exp(-length(edgeDist) * 3.0) * 0.35;
                float edgeWeight = clamp(edgeBand * 0.65 + cornerGlow, 0.0, 1.0);

                float3 col = uC0 * b0 * 0.34
                           + uC1 * b1 * 0.32
                           + uC2 * b2 * 0.30
                           + uAccent * (b3 * 0.24 + edgeWeight * (0.20 + uRms * 0.10 + uMidHigh * 0.06));

                // 눈부심 방지: 기본 분위기 유지 + 사비 구간에서 부드럽고 절제된 채도·명도 상승만 적용
                float luma = dot(col, float3(0.299, 0.587, 0.114));
                float satBoost = 1.06 + uRms * 0.22;
                col = mix(float3(luma), col, satBoost);

                // 전체적으로 일정하고 부드러운 명도 곡선 (과도한 플래시 억제)
                float gentleLift = 0.68 + uRms * 0.20 + uBass * 0.06;
                col *= gentleLift;

                // 소프트 롤오프로 하이라이트 눈뽕 원천 차단 (상한 ~0.48)
                col = col / (1.0 + col * 1.15);

                // OLED 밴딩 방지 미세 디더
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

            float hash12(float2 p) {
                float3 p3 = fract(float3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / uRes;
                float aspect = uRes.x / max(uRes.y, 1.0);
                float2 centered = float2((uv.x - 0.5) * aspect, uv.y - 0.5);

                // 깊은 우주 공간 톤 베이스 + 화면 전체 4면 가장자리에서 은은히 스며드는 강조색 아우라
                float edgeX = min(uv.x, 1.0 - uv.x);
                float edgeY = min(uv.y, 1.0 - uv.y);
                float edgeWave = 0.88 + 0.12 * sin(uTime * 0.9 + (uv.x + uv.y) * 5.0);
                float rimX = exp(-edgeX * 4.4);
                float rimY = exp(-edgeY * 4.2);
                float perimeterGlow = clamp((rimX + rimY * 0.92) * 0.52 * edgeWave, 0.0, 1.0);

                // 화면 전체를 부드럽게 감싸는 저대비 성운(Nebula) 워시 — 최하단까지 균일하게 연결
                float2 drift = float2(sin(uTime * 0.35) * 0.14, cos(uTime * 0.28) * 0.16);
                float nebula = exp(-dot(centered - drift, centered - drift) * 1.15);

                // 절제된 반응 강도: 평상시에도 고급스러운 기본 발광 유지 + 비트 시 눈부시지 않게 은은한 리프트만 추가
                float energy = 0.24 + uRms * 0.10 + uBass * 0.16 + uMidHigh * 0.06;
                float field = clamp(perimeterGlow * (0.76 + uBass * 0.28) + nebula * (0.36 + uBass * 0.16), 0.0, 1.0);

                float3 col = uAccent * (field * energy * 1.35);
                // 소프트 톤매핑으로 눈뽕 완벽 차단
                col = col / (1.0 + col * 1.25);

                float dither = (hash12(fragCoord) - 0.5) / 255.0;
                col = clamp(col + dither, 0.0, 0.44);

                // 부드러운 딥 스페이스 베일 + 균일한 가장자리/전체 강조색 합성
                float veilAlpha = 0.36 * uAlpha;
                float glowAlpha = clamp(field * (0.42 + uBass * 0.14), 0.0, 0.56) * uAlpha;
                float outAlpha = clamp(max(veilAlpha, glowAlpha), 0.0, 0.68);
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
