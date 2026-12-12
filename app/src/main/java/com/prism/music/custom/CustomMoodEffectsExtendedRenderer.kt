package com.prism.music.custom

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 신규 18종 분위기 테마 전용 사전 할당 단위 벡터 셰이프 캐시 (프레임당 GC 0).
 */
internal object MoodExtendedShapeCache {
    /** 민들레 홀씨: 갓털 + 가느다란 줄기 + 씨앗 (-100..100 단위) */
    val dandelionSeedPath: AndroidPath = AndroidPath().apply {
        // 중심 줄기
        moveTo(0f, -24f); lineTo(0f, 82f)
        // 갓털 부채꼴 살
        moveTo(0f, -22f); lineTo(-66f, -72f)
        moveTo(0f, -22f); lineTo(-36f, -92f)
        moveTo(0f, -22f); lineTo(0f, -98f)
        moveTo(0f, -22f); lineTo(36f, -92f)
        moveTo(0f, -22f); lineTo(66f, -72f)
        // 상단 솜털 아크
        moveTo(-66f, -72f)
        quadTo(0f, -112f, 66f, -72f)
    }

    /** 접힌 종이비행기 실루엣 (우향 기준, -100..100 단위) */
    val paperPlanePath: AndroidPath = AndroidPath().apply {
        moveTo(100f, 0f)
        lineTo(-85f, -58f)
        lineTo(-42f, -6f)
        lineTo(36f, 0f)
        lineTo(-42f, 10f)
        lineTo(-85f, 58f)
        close()
    }

    /** 다면체 크리스탈 파편 (-100..100 단위) */
    val crystalShardPath: AndroidPath = AndroidPath().apply {
        moveTo(0f, -100f)
        lineTo(46f, -30f)
        lineTo(30f, 70f)
        lineTo(0f, 100f)
        lineTo(-34f, 62f)
        lineTo(-48f, -24f)
        close()
    }

    /** 가늘고 우아한 대나무 잎 (-100..100 단위) */
    val bambooLeafPath: AndroidPath = AndroidPath().apply {
        moveTo(0f, -100f)
        cubicTo(34f, -45f, 28f, 40f, 0f, 100f)
        cubicTo(-28f, 40f, -34f, -45f, 0f, -100f)
        close()
    }

    /** 등나무 꽃잎 (부드러운 물방울 꽃잎, -100..100 단위) */
    val wisteriaPetalPath: AndroidPath = AndroidPath().apply {
        moveTo(0f, -95f)
        cubicTo(62f, -48f, 64f, 44f, 0f, 96f)
        cubicTo(-64f, 44f, -62f, -48f, 0f, -95f)
        close()
    }

    /** 촛불 불꽃 혀 (-100..100 단위) */
    val candleFlamePath: AndroidPath = AndroidPath().apply {
        moveTo(0f, -100f)
        cubicTo(52f, -32f, 62f, 44f, 0f, 92f)
        cubicTo(-62f, 44f, -52f, -32f, 0f, -100f)
        close()
    }
}

/**
 * 신규 18종 테마 전용 멀티레이어 Ambient 렌더러 (0-GC Native Canvas).
 */
internal fun DrawScope.drawExtendedMoodAmbientTheme(
    theme: MoodEffectTheme,
    particles: Array<MoodParticle>,
    cache: MoodRenderCache,
    t: Float,
    capped: Float,
    bassBounce: Float,
    rms: Float,
    midHigh: Float,
) {
    val w = size.width
    val h = size.height
    if (w <= 2f || h <= 2f) return

    val d = density
    val pCount = min(particles.size, cache.maxAmbientParticles)
    val nc = drawContext.canvas.nativeCanvas
    val fillP = cache.addFillPaint
    val strokeP = cache.addStrokePaint
    val path = cache.nativePath
    val auxPath = cache.auxNativePath

    when (theme) {
        MoodEffectTheme.METEOR_SHOWER -> {
            cache.drawRadial3(
                nc, 401L, w, h,
                w * 0.52f, h * 0.24f, h * 0.85f,
                0x1D4ED8, (0.18f * capped).coerceAtMost(0.26f),
                0.58f, 0x0F172A, (0.10f * capped).coerceAtMost(0.16f),
            )
            // 배경 성좌 별빛
            for (i in 0 until min(42, pCount)) {
                val sx = moodHash01(i * 2311 + 19) * w
                val sy = (moodHash01(i * 7547 + 89) * 0.86f + 0.02f) * h
                val tw = 0.30f + 0.70f * ((sin(t * (1.8f + (i % 5) * 0.45f) + i * 1.7f) + 1f) * 0.5f)
                val a = (tw * (0.42f + midHigh * 0.24f) * capped).coerceIn(0f, 0.68f)
                val col = when (i % 3) {
                    0 -> 0x93C5FD
                    1 -> 0xE0E7FF
                    else -> 0xF8FAFC
                }
                if (i % 6 == 0) {
                    val sc = ((3.8f + (i % 3) * 1.7f) * d * (0.8f + 0.35f * tw)) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, sx, sy, sc, sc, 0f, argb(col, a), fillP)
                } else {
                    val r = (0.8f + (i % 3) * 0.55f) * d
                    fillP.color = argb(col, a * 0.26f)
                    nc.drawCircle(sx, sy, r * 2.4f, fillP)
                    fillP.color = argb(col, a * 0.90f)
                    nc.drawCircle(sx, sy, r, fillP)
                }
            }
            // 5줄기 대각선 유성우 + 코마 발광 + 별똥별 잔광 파편
            for (m in 0 until 5) {
                val period = 0.24f + m * 0.045f
                val cycle = (t * period + m * 0.21f) % 1f
                if (cycle < 0.36f) {
                    val mt = cycle / 0.36f
                    val ease = mt * (1.6f - 0.6f * mt)
                    val startX = w * (0.34f + moodHash01(m * 919 + 7) * 0.68f)
                    val startY = h * (0.02f + moodHash01(m * 431 + 13) * 0.28f)
                    val travelX = w * (0.46f + (m % 2) * 0.16f)
                    val travelY = h * (0.28f + (m % 3) * 0.07f)
                    val hx = startX - ease * travelX
                    val hy = startY + ease * travelY
                    val tailLen = (58f + 36f * (m % 3)) * d * (0.75f + 0.35f * bassBounce)
                    val tx = hx + tailLen * 0.86f
                    val ty = hy - tailLen * 0.51f
                    val ma = (sin(mt * PI.toFloat()) * (0.74f + midHigh * 0.16f) * capped).coerceIn(0f, 0.84f)
                    val col = if (m % 2 == 0) 0xBAE6FD else 0xE0E7FF
                    drawNativeTaperedStreak(nc, tx, ty, hx, hy, col, ma * 0.50f, 4.4f * d, strokeP)
                    drawNativeTaperedStreak(nc, (tx + hx) * 0.5f, (ty + hy) * 0.5f, hx, hy, 0xFFFFFF, ma, 1.8f * d, strokeP)
                    drawNativeSoftOrb(nc, hx, hy, (6.0f + bassBounce * 3.0f) * d, col, ma, fillP)
                    val starSc = ((5.2f + bassBounce * 2.4f) * d) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, hx, hy, starSc, starSc, 22f, argb(0xFFFFFF, ma), fillP)
                }
            }
        }

        MoodEffectTheme.BLIZZARD -> {
            cache.drawVertical3(
                nc, 402L, w, h,
                0x7DD3FC, (0.14f * capped).coerceAtMost(0.22f),
                0.5f, 0xE0F2FE, (0.05f * capped).coerceAtMost(0.09f),
                0xBAE6FD, (0.15f * capped).coerceAtMost(0.22f),
            )
            // 몰아치는 횡풍 눈보라 스트릭 + 소용돌이 결정 + 원근 보케
            for (i in 0 until min(52, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val a = ((0.20f + 0.38f * p.depth) * capped).coerceIn(0f, 0.64f)
                when {
                    i % 5 == 0 -> {
                        strokeP.strokeWidth = MoodNativeShapeCache.SNOWFLAKE_STROKE_UNIT
                        val flutter = 0.45f + 0.55f * abs(cos(p.flutterPhase))
                        val sc = ((4.6f + p.size * 3.8f) * d) / 100f
                        drawNativeFillShape(nc, MoodNativeShapeCache.snowflakePath, cx, cy, sc * flutter, sc, p.rotDeg, argb(0xFFFFFF, a * 0.90f), strokeP)
                    }
                    i % 3 == 0 -> {
                        val len = (14f + 22f * p.depth) * d * (1f + bassBounce * 0.25f)
                        drawNativeTaperedStreak(nc, cx + len * 0.85f, cy - len * 0.42f, cx, cy, 0xE0F2FE, a * 0.72f, (1.1f + 0.8f * p.depth) * d, strokeP)
                    }
                    else -> {
                        val rad = (1.6f + p.size * 2.2f * p.depth) * d
                        fillP.color = argb(0xBAE6FD, a * 0.24f)
                        nc.drawCircle(cx, cy, rad * 2.6f, fillP)
                        fillP.color = argb(0xFFFFFF, a * 0.88f)
                        nc.drawCircle(cx, cy, rad, fillP)
                    }
                }
            }
        }

        MoodEffectTheme.MIST_FOG -> {
            cache.drawVertical3(
                nc, 403L, w, h,
                0x64748B, (0.12f * capped).coerceAtMost(0.18f),
                0.48f, 0xCBD5E1, (0.06f * capped).coerceAtMost(0.10f),
                0x94A3B8, (0.16f * capped).coerceAtMost(0.24f),
            )
            // 4겹 천천히 흐르는 볼류메트릭 물안개 띠
            for (band in 0 until 4) {
                val baseY = h * (0.24f + band * 0.20f)
                val drift = t * (0.22f + band * 0.08f)
                val bandH = (48f + band * 14f) * d
                val a = ((0.065f + (band % 2) * 0.025f + rms * 0.02f) * capped).coerceIn(0f, 0.14f)
                path.rewind()
                path.moveTo(0f, baseY + bandH)
                var x = 0f
                val step = (w / 10f).coerceAtLeast(24f)
                while (x <= w + step) {
                    val u = x / w.coerceAtLeast(1f)
                    val wy = baseY + sin(u * 4.2f + drift + band * 1.5f) * 20f * d + cos(u * 2.3f - drift * 0.7f) * 11f * d
                    path.lineTo(x, wy)
                    x += step
                }
                path.lineTo(w, baseY + bandH * 1.4f)
                path.close()
                fillP.color = argb(if (band % 2 == 0) 0xE2E8F0 else 0xCBD5E1, a)
                nc.drawPath(path, fillP)
            }
            // 미세 이슬 입자 보케
            for (i in 0 until min(28, pCount)) {
                val p = particles[i]
                val a = ((0.14f + 0.20f * p.depth) * capped).coerceIn(0f, 0.36f)
                drawNativeSoftOrb(nc, p.x * w, p.y * h, (3.2f + p.size * 4.0f * p.depth) * d, 0xE2E8F0, a, fillP)
            }
        }

        MoodEffectTheme.CANDLELIGHT -> {
            val flicker = 0.88f + 0.12f * sin(t * 7.2f) + 0.06f * sin(t * 13.4f) + bassBounce * 0.12f
            cache.drawRadial3(
                nc, 404L, w, h,
                w * 0.5f, h * 0.88f, h * 0.82f,
                0xF59E0B, (0.24f * flicker * capped).coerceAtMost(0.32f),
                0.55f, 0xB45309, (0.09f * capped).coerceAtMost(0.15f),
            )
            // 하단 3개의 은은한 촛불 불꽃 실루엣 + 온기 후광
            for (c in 0 until 3) {
                val cx = w * (0.26f + c * 0.24f)
                val cy = h * (0.87f + (c % 2) * 0.04f)
                val fSway = sin(t * (5.4f + c * 1.3f) + c * 2.1f) * 4.5f
                val fScale = ((13f + (c % 2) * 4f) * d * (0.92f + 0.12f * flicker)) / 100f
                val fa = (0.24f * capped).coerceIn(0f, 0.36f)
                drawNativeSoftOrb(nc, cx, cy - 6f * d, (44f + bassBounce * 14f) * d, 0xF59E0B, fa * 0.85f, fillP)
                drawNativeFillShape(nc, MoodExtendedShapeCache.candleFlamePath, cx, cy, fScale, fScale * 1.35f, fSway, argb(0xF59E0B, fa * 1.15f), fillP)
                drawNativeFillShape(nc, MoodExtendedShapeCache.candleFlamePath, cx, cy + 3f * d, fScale * 0.55f, fScale * 0.78f, fSway * 0.6f, argb(0xFEF9C3, fa * 1.45f), fillP)
            }
            // 피어오르는 따스한 금빛 온기 티끌
            for (i in 0 until min(36, pCount)) {
                val p = particles[i]
                val tw = 0.40f + 0.60f * ((sin(t * 3.4f + p.phase) + 1f) * 0.5f)
                val a = ((0.18f + 0.34f * p.depth) * tw * capped).coerceIn(0f, 0.56f)
                val col = if (i % 3 == 0) 0xFEF08A else 0xFBBF24
                drawNativeSoftOrb(nc, p.x * w, p.y * h, (2.4f + p.size * 3.6f * p.depth) * d, col, a, fillP)
            }
        }

        MoodEffectTheme.DANDELION -> {
            cache.drawRadial3(
                nc, 405L, w, h,
                w * 0.78f, h * 0.16f, h * 0.86f,
                0xFEF08A, (0.14f * capped).coerceAtMost(0.20f),
                0.60f, 0xFDE047, (0.05f * capped).coerceAtMost(0.09f),
            )
            // 바람결을 타고 하늘거리는 민들레 홀씨 + 따스한 햇살 보케
            for (i in 0 until min(38, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val a = ((0.24f + 0.38f * p.depth) * capped).coerceIn(0f, 0.66f)
                if (i % 3 != 0) {
                    val sc = ((5.6f + p.size * 4.4f * p.depth) * d) / 100f
                    val tilt = sin(p.flutterPhase) * 26f + 16f
                    strokeP.strokeWidth = 9.5f
                    drawNativeFillShape(nc, MoodExtendedShapeCache.dandelionSeedPath, cx, cy, sc, sc, tilt, argb(0xFEFCE8, a * 0.92f), strokeP)
                    fillP.color = argb(0xFDE047, a * 0.55f)
                    nc.drawCircle(cx, cy - sc * 34f, (2.2f + p.size * 1.4f) * d, fillP)
                } else {
                    drawNativeSoftOrb(nc, cx, cy, (3.0f + p.size * 4.2f * p.depth) * d, 0xFEF9C3, a * 0.65f, fillP)
                }
            }
        }

        MoodEffectTheme.CITY_RAIN -> {
            cache.drawVertical3(
                nc, 406L, w, h,
                0x0F172A, (0.16f * capped).coerceAtMost(0.24f),
                0.52f, 0x164E63, (0.08f * capped).coerceAtMost(0.14f),
                0x831843, (0.14f * capped).coerceAtMost(0.22f),
            )
            // 비 젖은 도심의 네온 빛 번짐 보케 기둥 (시안·마젠타·앰버)
            val bokehColors = intArrayOf(0x22D3EE, 0xF472B6, 0xF59E0B, 0x818CF8)
            for (b in 0 until 8) {
                val bx = w * (0.08f + b * 0.12f + sin(t * 0.25f + b) * 0.02f)
                val by = h * (0.20f + (b % 3) * 0.22f)
                val pulse = 0.72f + 0.28f * sin(t * 1.8f + b * 1.4f) + bassBounce * 0.18f
                val col = bokehColors[b % bokehColors.size]
                val ba = (0.11f * pulse * capped).coerceIn(0f, 0.20f)
                drawNativeSoftOrb(nc, bx, by, (24f + (b % 3) * 14f) * d, col, ba, fillP)
            }
            // 네온빛이 반사되는 빗줄기 (PRISM SYNTH에서는 부드러운 원형 프리즘 더스트 + 짧은 광입자로 정제)
            val cityPrismTone = cache.isPrismSynth
            for (i in 0 until min(44, pCount)) {
                val p = particles[i]
                val x1 = p.x * w
                val y1 = p.y * h
                val col = when (i % 5) {
                    0 -> 0x22D3EE
                    1 -> 0xF472B6
                    else -> 0xE0F2FE
                }
                if (cityPrismTone) {
                    val readSafe = centralReadabilityAttenuation(p.x, p.y)
                    val a = ((0.18f + 0.28f * p.depth) * capped * 0.50f * readSafe).coerceIn(0f, 0.22f)
                    if (i % 3 != 0) {
                        drawNativeSoftOrb(nc, x1, y1, (3.0f + p.size * 2.5f) * d, col, a * 0.92f, fillP)
                    } else {
                        val shortStreak = (7f + 10f * p.depth) * d
                        val dx = -shortStreak * 0.14f
                        drawNativeTaperedStreak(nc, x1, y1, x1 + dx, y1 + shortStreak, col, a * 0.72f, (0.65f + 0.40f * p.depth) * d, strokeP)
                    }
                } else {
                    val streak = (18f + 28f * p.depth) * d
                    val dx = -streak * 0.14f
                    val a = ((0.18f + 0.28f * p.depth) * capped).coerceIn(0f, 0.50f)
                    drawNativeTaperedStreak(nc, x1, y1, x1 + dx, y1 + streak, col, a, (0.9f + 0.7f * p.depth) * d, strokeP)
                }
            }
            // 하단 웅덩이 네온 리플
            strokeP.strokeWidth = 1.2f * d
            for (r in 0 until 4) {
                val cycle = (t * 0.62f + r * 0.25f) % 1f
                val rx = w * (0.14f + r * 0.24f)
                val ry = h * (0.76f + (r % 2) * 0.09f)
                val rad = (5f + cycle * 30f) * d
                val ra = ((1f - cycle) * (1f - cycle) * 0.26f * capped).coerceIn(0f, 0.30f)
                strokeP.color = argb(if (r % 2 == 0) 0x22D3EE else 0xF472B6, ra)
                nc.drawOval(rx - rad, ry - rad * 0.38f, rx + rad, ry + rad * 0.38f, strokeP)
            }
        }

        MoodEffectTheme.SUN_GLINT -> {
            cache.drawVertical3(
                nc, 407L, w, h,
                0x38BDF8, (0.14f * capped).coerceAtMost(0.20f),
                0.45f, 0x0EA5E9, (0.06f * capped).coerceAtMost(0.11f),
                0xFEF08A, (0.12f * capped).coerceAtMost(0.18f),
            )
            // 잔잔한 수평 물결 반사띠
            strokeP.strokeWidth = 1.6f * d
            for (band in 0 until 7) {
                val ry = h * (0.36f + band * 0.09f)
                val waveShift = sin(t * (1.2f + band * 0.22f) + band * 1.4f) * w * 0.10f
                val halfLen = w * (0.18f + (band % 3) * 0.09f)
                val cx = w * 0.5f + waveShift
                val wa = ((0.10f + 0.08f * ((sin(t * 2.5f + band) + 1f) * 0.5f)) * capped).coerceIn(0f, 0.22f)
                drawNativeTaperedStreak(nc, cx - halfLen, ry, cx + halfLen, ry, 0xBAE6FD, wa, 2.0f * d, strokeP)
            }
            // 찬란하게 부서지는 수면 윤슬 다이아몬드 별빛
            for (i in 0 until min(42, pCount)) {
                val p = particles[i]
                val px = p.x * w
                val py = (0.20f + p.y * 0.76f) * h
                val glint = ((sin(t * (3.2f + p.depth * 3.0f) + p.phase) + 1f) * 0.5f)
                val sharp = glint * glint * glint
                val a = (sharp * (0.58f + midHigh * 0.28f) * capped).coerceIn(0f, 0.80f)
                if (a < 0.04f) continue
                val col = if (i % 3 == 0) 0xFEF9C3 else if (i % 3 == 1) 0xFFFFFF else 0x7DD3FC
                val sc = ((4.6f + p.size * 4.2f * p.depth) * d * (0.65f + 0.55f * sharp)) / 100f
                drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, px, py, sc, sc, 0f, argb(col, a), fillP)
                fillP.color = argb(col, a * 0.35f)
                nc.drawCircle(px, py, (4.0f + p.size * 2.2f) * d, fillP)
            }
        }

        MoodEffectTheme.COSMIC_DUST -> {
            cache.drawDiagBand3(
                nc, 408L, w, h,
                0f, h * 0.78f, w, h * 0.12f,
                0x8B5CF6, (0.16f * capped).coerceAtMost(0.24f),
                96f * d,
            )
            cache.drawDiagBand3(
                nc, 409L, w, h,
                w * 0.08f, h * 0.86f, w * 0.94f, h * 0.20f,
                0xF472B6, (0.11f * capped).coerceAtMost(0.17f),
                64f * d,
            )
            // 성운 띠를 따라 흐르는 다층 성간 먼지 + 반짝이는 성단
            val dustCols = intArrayOf(0xC4B5FD, 0xF9A8D4, 0x67E8F9, 0xFEF9C3)
            for (i in 0 until min(56, pCount)) {
                val p = particles[i]
                val px = p.x * w
                // 은하수 사선 중심에 살짝 밀집
                val bandY = h * (0.76f - p.x * 0.62f)
                val py = (p.y * h * 0.55f + bandY * 0.45f)
                val tw = 0.30f + 0.70f * ((sin(t * (2.0f + p.depth * 2.2f) + p.phase) + 1f) * 0.5f)
                val a = ((0.20f + 0.40f * p.depth) * tw * capped).coerceIn(0f, 0.72f)
                val col = dustCols[i % dustCols.size]
                if (i % 5 == 0) {
                    val sc = ((3.8f + p.size * 2.6f) * d * (0.7f + 0.4f * tw)) / 100f
                    drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, px, py, sc, sc, 0f, argb(col, a), fillP)
                } else {
                    drawNativeSoftOrb(nc, px, py, (1.6f + p.size * 2.6f * p.depth) * d, col, a, fillP)
                }
            }
        }

        MoodEffectTheme.CRYSTAL_PRISM -> {
            // 분광 프리즘 사선 광선
            val prismCols = intArrayOf(0xF472B6, 0xFBBF24, 0x34D399, 0x38BDF8, 0xA78BFA)
            for (r in 0 until 5) {
                val rx = w * (0.12f + r * 0.19f + sin(t * 0.4f + r) * 0.03f)
                val rayA = ((0.065f + rms * 0.04f) * capped).coerceIn(0f, 0.13f)
                drawNativeTaperedStreak(nc, rx - w * 0.20f, h * 0.85f, rx + w * 0.12f, 0f, prismCols[r], rayA, (22f + r * 3f) * d, strokeP)
            }
            // 회전하는 다면체 크리스탈 파편 + 스페큘러 반짝임
            for (i in 0 until min(36, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val tw = 0.45f + 0.55f * abs(cos(p.flutterPhase))
                val a = ((0.20f + 0.34f * p.depth) * tw * capped).coerceIn(0f, 0.62f)
                val col = prismCols[i % prismCols.size]
                val sc = ((5.0f + p.size * 4.2f * p.depth) * d) / 100f
                drawNativeFillShape(nc, MoodExtendedShapeCache.crystalShardPath, cx, cy, sc * (0.55f + 0.45f * tw), sc, p.rotDeg, argb(col, a * 0.52f), fillP)
                strokeP.strokeWidth = 8f
                drawNativeFillShape(nc, MoodExtendedShapeCache.crystalShardPath, cx, cy, sc * (0.55f + 0.45f * tw), sc, p.rotDeg, argb(0xFFFFFF, a * 0.85f), strokeP)
            }
        }

        MoodEffectTheme.GOLDEN_HOUR -> {
            cache.drawRadial3(
                nc, 410L, w, h,
                w * 0.88f, h * 0.61f, h * 0.86f,
                0xFBBF24, (0.24f * capped).coerceAtMost(0.32f),
                0.55f, 0xFB923C, (0.10f * capped).coerceAtMost(0.16f),
            )
            // 창가로 스미는 따스한 사선 햇살(God Rays)
            for (r in 0 until 4) {
                val topX = w * (0.58f + r * 0.14f + sin(t * 0.25f + r) * 0.025f)
                val botX = topX - w * 0.54f
                val rayA = ((0.065f + rms * 0.03f) * capped).coerceIn(0f, 0.12f)
                drawNativeTaperedStreak(nc, botX, h * 0.92f, topX, 0f, 0xFDE68A, rayA, (34f + r * 8f) * d, strokeP)
            }
            // 빛줄기 속을 유영하는 황금 먼지 티끌
            for (i in 0 until min(40, pCount)) {
                val p = particles[i]
                val tw = 0.35f + 0.65f * ((sin(t * 2.2f + p.phase) + 1f) * 0.5f)
                val a = ((0.18f + 0.32f * p.depth) * tw * capped).coerceIn(0f, 0.56f)
                val col = if (i % 3 == 0) 0xFEF9C3 else 0xFBBF24
                drawNativeSoftOrb(nc, p.x * w, p.y * h, (2.2f + p.size * 3.8f * p.depth) * d, col, a, fillP)
            }
        }

        MoodEffectTheme.PAPER_PLANE -> {
            cache.drawVertical3(
                nc, 411L, w, h,
                0x38BDF8, (0.14f * capped).coerceAtMost(0.20f),
                0.55f, 0xBAE6FD, (0.05f * capped).coerceAtMost(0.10f),
                0xF0F9FF, (0.08f * capped).coerceAtMost(0.14f),
            )
            // 3대의 종이비행기 곡선 활공 + 점선 항적
            for (plane in 0 until 3) {
                val cycle = (t * (0.11f + plane * 0.025f) + plane * 0.33f) % 1.24f
                val u = cycle - 0.12f
                val px = u * w
                val baseY = h * (0.22f + plane * 0.24f)
                val amp = h * 0.075f
                val py = baseY + sin(u * 6.2f + plane * 1.8f) * amp
                val dyDu = cos(u * 6.2f + plane * 1.8f) * amp * 6.2f
                val angleDeg = (atan2(dyDu, w) * 180.0 / PI).toFloat()
                val pa = (sin((u.coerceIn(0f, 1f)) * PI.toFloat()) * 0.72f * capped).coerceIn(0f, 0.74f)
                if (pa > 0.03f) {
                    // 점선 항적
                    fillP.color = argb(0xE0F2FE, pa * 0.55f)
                    for (dot in 1..7) {
                        val du = u - dot * 0.032f
                        if (du < -0.05f) break
                        val dtx = du * w
                        val dty = baseY + sin(du * 6.2f + plane * 1.8f) * amp
                        nc.drawCircle(dtx, dty, (1.6f - dot * 0.12f).coerceAtLeast(0.7f) * d, fillP)
                    }
                    val sc = ((9.0f + plane * 1.6f) * d) / 100f
                    drawNativeFillShape(nc, MoodExtendedShapeCache.paperPlanePath, px, py, sc, sc, angleDeg, argb(0xF8FAFC, pa), fillP)
                }
            }
            // 산들바람 기류선
            for (i in 0 until min(18, pCount)) {
                val p = particles[i]
                val len = (18f + 22f * p.depth) * d
                val a = ((0.12f + 0.16f * p.depth) * capped).coerceIn(0f, 0.30f)
                drawNativeTaperedStreak(nc, p.x * w - len, p.y * h, p.x * w, p.y * h, 0xE0F2FE, a, 1.1f * d, strokeP)
            }
        }

        MoodEffectTheme.VINYL_LOUNGE -> {
            cache.drawRadial3(
                nc, 412L, w, h,
                w * 0.90f, h * 0.67f, h * 0.72f,
                0xB45309, (0.18f * capped).coerceAtMost(0.26f),
                0.62f, 0x451A03, (0.08f * capped).coerceAtMost(0.14f),
            )
            // LP 동심원 그루브 + 회전 스페큘러 광택 (우측 가장자리에서 드러나도록 배치)
            val cx = w * 0.90f
            val cy = h * 0.67f
            val maxR = min(w, h) * 0.42f
            strokeP.strokeWidth = 1.1f * d
            for (ring in 1..6) {
                val r = maxR * (0.26f + ring * 0.12f)
                val ra = ((0.08f + 0.04f * sin(t * 1.4f + ring)) * capped).coerceIn(0f, 0.14f)
                strokeP.color = argb(0xFCD34D, ra)
                nc.drawCircle(cx, cy, r, strokeP)
            }
            // 진공관 앰버 보케 + 따뜻한 아날로그 먼지
            for (i in 0 until min(30, pCount)) {
                val p = particles[i]
                val tw = 0.40f + 0.60f * ((sin(t * 2.1f + p.phase) + 1f) * 0.5f)
                val a = ((0.16f + 0.28f * p.depth) * tw * capped).coerceIn(0f, 0.48f)
                val col = if (i % 3 == 0) 0xFDE68A else 0xD97706
                drawNativeSoftOrb(nc, p.x * w, p.y * h, (2.8f + p.size * 4.5f * p.depth) * d, col, a, fillP)
            }
        }

        MoodEffectTheme.THUNDER_CLOUD -> {
            val flashWave = ((sin(t * 2.7f) * sin(t * 6.1f)).coerceAtLeast(0f))
            val cloudFlash = maxOf(bassBounce * 0.45f, if (flashWave > 0.72f) (flashWave - 0.72f) * 3.2f else 0f)
            cache.drawVertical3(
                nc, 413L, w, h,
                0x334155, (0.20f * capped).coerceAtMost(0.28f),
                0.45f, 0x475569, (0.08f * capped).coerceAtMost(0.14f),
                0x1E293B, (0.14f * capped).coerceAtMost(0.22f),
            )
            // 상단 먹구름 실루엣 + 구름 속 번개 발광
            for (c in 0 until 5) {
                val cx = ((w * (c * 0.26f) + t * (10f + c * 3f) * d) % (w * 1.3f)) - w * 0.15f
                val cy = h * (0.10f + (c % 2) * 0.08f)
                val rad = (62f + (c % 3) * 24f) * d
                fillP.color = argb(0x64748B, (0.11f * capped).coerceAtMost(0.17f))
                nc.drawCircle(cx, cy, rad, fillP)
                if (cloudFlash > 0.18f && c % 2 == ((t * 1.2f).toInt() % 2)) {
                    drawNativeSoftOrb(nc, cx, cy + 8f * d, rad * 0.75f, 0xA5B4FC, (cloudFlash * 0.36f * capped).coerceAtMost(0.38f), fillP)
                }
            }
            // 소나기 예고 빗방울
            val thunderPrismTone = cache.isPrismSynth
            for (i in 0 until min(28, pCount)) {
                val p = particles[i]
                val x1 = p.x * w
                val y1 = p.y * h
                if (thunderPrismTone) {
                    val readSafe = centralReadabilityAttenuation(p.x, p.y)
                    val a = ((0.14f + 0.22f * p.depth) * capped * 0.52f * readSafe).coerceIn(0f, 0.18f)
                    drawNativeSoftOrb(nc, x1, y1, (2.4f + 2.0f * p.depth) * d, 0xCBD5E1, a, fillP)
                } else {
                    val streak = (12f + 18f * p.depth) * d
                    val a = ((0.14f + 0.22f * p.depth) * capped).coerceIn(0f, 0.38f)
                    drawNativeTaperedStreak(nc, x1, y1, x1 - streak * 0.12f, y1 + streak, 0xCBD5E1, a, (0.85f + 0.5f * p.depth) * d, strokeP)
                }
            }
        }

        MoodEffectTheme.WISTERIA -> {
            cache.drawVertical3(
                nc, 414L, w, h,
                0xA855F7, (0.15f * capped).coerceAtMost(0.22f),
                0.50f, 0xC084FC, 0f,
                0xE9D5FF, (0.10f * capped).coerceAtMost(0.16f),
            )
            // 상단 드리워진 등나무 꽃송이 커튼
            for (vine in 0 until 6) {
                val vx = w * (0.08f + vine * 0.17f)
                val sway = sin(t * 1.1f + vine * 1.3f) * 8f * d
                val len = h * (0.13f + (vine % 3) * 0.055f)
                val steps = 5
                for (k in 0 until steps) {
                    val frac = k.toFloat() / steps
                    val px = vx + sway * frac
                    val py = frac * len + 8f * d
                    val rad = (6.5f * (1f - frac * 0.55f)) * d
                    val col = if (k % 2 == 0) 0xC084FC else 0xE9D5FF
                    fillP.color = argb(col, ((0.22f - frac * 0.08f) * capped).coerceIn(0f, 0.28f))
                    nc.drawCircle(px, py, rad, fillP)
                }
            }
            // 3D 나풀거리며 내리는 등나무 꽃잎
            for (i in 0 until min(38, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val flutter = 0.28f + 0.72f * abs(cos(p.flutterPhase))
                val a = ((0.26f + 0.36f * p.depth) * capped).coerceIn(0f, 0.66f)
                val col = when (i % 3) {
                    0 -> 0xE9D5FF
                    1 -> 0xC084FC
                    else -> 0xA855F7
                }
                val sc = ((4.6f + p.size * 3.8f * p.depth) * d) / 100f
                drawNativeFillShape(nc, MoodExtendedShapeCache.wisteriaPetalPath, cx, cy, sc * flutter, sc, p.rotDeg, argb(col, a), fillP)
            }
        }

        MoodEffectTheme.BAMBOO_WIND -> {
            cache.drawVertical3(
                nc, 415L, w, h,
                0x10B981, (0.13f * capped).coerceAtMost(0.19f),
                0.50f, 0x34D399, 0f,
                0x6EE7B7, (0.11f * capped).coerceAtMost(0.17f),
            )
            // 청량한 초록 바람결 곡선 기류
            strokeP.strokeWidth = 1.4f * d
            for (g in 0 until 3) {
                val gy = h * (0.28f + g * 0.24f)
                path.rewind()
                path.moveTo(0f, gy)
                var x = 0f
                val step = (w / 10f).coerceAtLeast(22f)
                while (x <= w + step) {
                    val u = x / w.coerceAtLeast(1f)
                    val y = gy + sin(u * 5.2f - t * (1.8f + g * 0.35f) + g * 2.0f) * 14f * d
                    path.lineTo(x, y)
                    x += step
                }
                strokeP.color = argb(0xA7F3D0, (0.12f * capped).coerceAtMost(0.18f))
                nc.drawPath(path, strokeP)
            }
            // 바람에 스치며 3D 회전하는 대나무 잎
            for (i in 0 until min(36, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val flutter = 0.30f + 0.70f * abs(cos(p.flutterPhase))
                val a = ((0.26f + 0.36f * p.depth) * capped).coerceIn(0f, 0.64f)
                val col = when (i % 3) {
                    0 -> 0x6EE7B7
                    1 -> 0x34D399
                    else -> 0xA7F3D0
                }
                val sc = ((5.2f + p.size * 4.4f * p.depth) * d) / 100f
                drawNativeFillShape(nc, MoodExtendedShapeCache.bambooLeafPath, cx, cy, sc * flutter, sc, p.rotDeg, argb(col, a), fillP)
            }
        }

        MoodEffectTheme.FIRE_SPARKS -> {
            cache.drawRadial3(
                nc, 416L, w, h,
                w * 0.5f, h * 0.94f, h * 0.80f,
                0xEA580C, (0.20f * (1f + bassBounce * 0.35f) * capped).coerceAtMost(0.30f),
                0.55f, 0x9A3412, (0.08f * capped).coerceAtMost(0.14f),
            )
            // 역동적인 화이트-핫 & 일렉트릭 오렌지 스파크 스트릭
            for (i in 0 until min(48, pCount)) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val speedLen = (10f + 22f * p.depth) * d * (0.9f + bassBounce * 0.55f)
                val gust = sin(t * 3.8f + p.phase) * 0.38f + p.vx * 3.2f
                val x0 = cx - gust * speedLen
                val y0 = cy + speedLen
                val a = ((0.28f + 0.44f * p.depth) * capped).coerceIn(0f, 0.78f)
                val col = when (i % 3) {
                    0 -> 0xFEF08A
                    1 -> 0xFB923C
                    else -> 0xF97316
                }
                drawNativeTaperedStreak(nc, x0, y0, cx, cy, col, a, (1.2f + 1.1f * p.depth) * d, strokeP)
                fillP.color = argb(0xFFFFFF, a * 0.85f)
                nc.drawCircle(cx, cy, (1.2f + p.size * 0.8f) * d, fillP)
            }
        }

        MoodEffectTheme.PASTEL_CLOUDS -> {
            cache.drawVertical3(
                nc, 417L, w, h,
                0xF9A8D4, (0.14f * capped).coerceAtMost(0.20f),
                0.50f, 0xE0E7FF, (0.05f * capped).coerceAtMost(0.09f),
                0x93C5FD, (0.14f * capped).coerceAtMost(0.20f),
            )
            // 몽실몽실 떠다니는 파스텔 솜사탕 구름 덩어리
            for (c in 0 until 5) {
                val cx = ((w * (c * 0.25f) + t * (9f + c * 2.5f) * d) % (w * 1.28f)) - w * 0.14f
                val cy = h * (0.18f + (c % 3) * 0.24f) + sin(t * 0.8f + c) * 6f * d
                val r = (38f + (c % 3) * 14f) * d
                val col = if (c % 2 == 0) 0xFBCFE8 else 0xBFDBFE
                val ca = (0.11f * capped).coerceIn(0f, 0.17f)
                fillP.color = argb(col, ca)
                nc.drawCircle(cx - r * 0.52f, cy + r * 0.12f, r * 0.72f, fillP)
                nc.drawCircle(cx, cy - r * 0.10f, r * 0.92f, fillP)
                nc.drawCircle(cx + r * 0.56f, cy + r * 0.14f, r * 0.68f, fillP)
            }
            // 부드러운 파스텔 보케 버블
            for (i in 0 until min(30, pCount)) {
                val p = particles[i]
                val a = ((0.16f + 0.26f * p.depth) * capped).coerceIn(0f, 0.46f)
                val col = if (i % 3 == 0) 0xF9A8D4 else if (i % 3 == 1) 0x93C5FD else 0xFDE68A
                drawNativeSoftOrb(nc, p.x * w, p.y * h, (3.0f + p.size * 4.5f * p.depth) * d, col, a, fillP)
            }
        }

        MoodEffectTheme.MIDNIGHT_OCEAN -> {
            cache.drawVertical3(
                nc, 418L, w, h,
                0x1E3A8A, (0.18f * capped).coerceAtMost(0.25f),
                0.48f, 0x0F172A, (0.06f * capped).coerceAtMost(0.11f),
                0x1D4ED8, (0.18f * capped).coerceAtMost(0.25f),
            )
            // 앨범 커버 아래 우측 오픈 공간에 은빛 보름달 + 수면 위 달빛 반사 기둥 배치
            val moonX = w * 0.85f
            val moonY = h * 0.61f + sin(t * 0.55f) * 2.5f * d
            drawNativeSoftOrb(nc, moonX, moonY, 54f * d, 0xE2E8F0, (0.24f * capped).coerceAtMost(0.32f), fillP)
            fillP.color = argb(0xF8FAFC, (0.58f * capped).coerceAtMost(0.66f))
            nc.drawCircle(moonX, moonY, 19f * d, fillP)
            strokeP.strokeWidth = 1.5f * d
            for (s in 0 until 8) {
                val ry = h * (0.69f + s * 0.036f)
                val halfW = (10f + s * 6.5f + sin(t * 2.2f + s * 1.1f) * 5f) * d
                val sa = ((0.24f - s * 0.018f) * (0.65f + 0.35f * sin(t * 2.8f + s)) * capped).coerceIn(0f, 0.32f)
                drawNativeTaperedStreak(nc, moonX - halfW, ry, moonX + halfW, ry, 0xE2E8F0, sa, 1.8f * d, strokeP)
            }
            // 3겹 고요한 밤바다 파도
            strokeP.strokeWidth = 1.2f * d
            for (layer in 0..2) {
                val baseY = h * (0.74f + layer * 0.065f)
                val amp = (7f + layer * 3.5f) * d * (1f + bassBounce * 0.20f)
                path.rewind(); auxPath.rewind()
                path.moveTo(0f, h); path.lineTo(0f, baseY)
                var x = 0f
                val step = (w / 12f).coerceAtLeast(18f)
                var first = true
                while (x <= w + step) {
                    val u = x / w.coerceAtLeast(1f)
                    val y = baseY + sin(u * 2f * PI.toFloat() * (1.2f + layer * 0.25f) + t * (0.8f + layer * 0.28f) + layer * 1.6f) * amp
                    path.lineTo(x, y)
                    if (first) { auxPath.moveTo(x, y); first = false } else auxPath.lineTo(x, y)
                    x += step
                }
                path.lineTo(w, h); path.close()
                fillP.color = argb(if (layer == 2) 0x3B82F6 else 0x1E3A8A, ((0.09f + layer * 0.03f) * capped).coerceAtMost(0.18f))
                nc.drawPath(path, fillP)
                strokeP.color = argb(0xCBD5E1, ((0.14f + layer * 0.04f) * capped).coerceAtMost(0.24f))
                nc.drawPath(auxPath, strokeP)
            }
        }

        else -> Unit
    }
}

/**
 * 신규 18종 테마 전용 3D 베이스 워프 입자 렌더러 (0-GC Native Canvas).
 */
internal fun drawExtendedMoodBassWarpParticle(
    theme: MoodEffectTheme,
    nc: AndroidCanvas,
    d: Float,
    t: Float,
    wp: MoodWarpParticle,
    px: Float,
    py: Float,
    nx: Float,
    ny: Float,
    rgb: Int,
    alpha: Float,
    headSize: Float,
    fillP: AndroidPaint,
    strokeP: AndroidPaint,
    path: AndroidPath,
    isPrismSynth: Boolean = false,
) {
    when (theme) {
        MoodEffectTheme.METEOR_SHOWER, MoodEffectTheme.COSMIC_DUST -> {
            drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.88f, headSize * 0.72f, strokeP)
            val sc = (headSize * 1.55f) / 100f
            drawNativeFillShape(nc, MoodNativeShapeCache.fourPointStarPath, nx, ny, sc, sc, 0f, argb(0xFFFFFF, alpha), fillP)
        }
        MoodEffectTheme.BLIZZARD -> {
            drawNativeTaperedStreak(nc, px, py, nx, ny, 0xBAE6FD, alpha * 0.62f, headSize * 0.55f, strokeP)
            strokeP.strokeWidth = MoodNativeShapeCache.SNOWFLAKE_STROKE_UNIT
            val sc = (headSize * 1.65f) / 100f
            drawNativeFillShape(nc, MoodNativeShapeCache.snowflakePath, nx, ny, sc, sc, wp.rotDeg, argb(0xFFFFFF, alpha), strokeP)
        }
        MoodEffectTheme.CRYSTAL_PRISM, MoodEffectTheme.SUN_GLINT -> {
            drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.76f, headSize * 0.60f, strokeP)
            val sc = (headSize * 1.55f) / 100f
            drawNativeFillShape(nc, MoodExtendedShapeCache.crystalShardPath, nx, ny, sc, sc, wp.rotDeg, argb(lerpRgb(rgb, 0xFFFFFF, 0.35f), alpha), fillP)
        }
        MoodEffectTheme.WISTERIA -> {
            val sc = (headSize * 1.65f) / 100f
            drawNativeFillShape(nc, MoodExtendedShapeCache.wisteriaPetalPath, nx, ny, sc, sc, wp.rotDeg, argb(rgb, alpha), fillP)
        }
        MoodEffectTheme.BAMBOO_WIND -> {
            val sc = (headSize * 1.70f) / 100f
            drawNativeFillShape(nc, MoodExtendedShapeCache.bambooLeafPath, nx, ny, sc, sc, wp.rotDeg, argb(rgb, alpha), fillP)
        }
        MoodEffectTheme.DANDELION -> {
            strokeP.strokeWidth = 9.5f
            val sc = (headSize * 1.55f) / 100f
            drawNativeFillShape(nc, MoodExtendedShapeCache.dandelionSeedPath, nx, ny, sc, sc, wp.rotDeg * 0.2f, argb(0xFEFCE8, alpha), strokeP)
        }
        MoodEffectTheme.PAPER_PLANE -> {
            val sc = (headSize * 1.60f) / 100f
            drawNativeFillShape(nc, MoodExtendedShapeCache.paperPlanePath, nx, ny, sc, sc, wp.angle * 57.3f, argb(0xF8FAFC, alpha), fillP)
        }
        MoodEffectTheme.CITY_RAIN -> {
            if (isPrismSynth) {
                drawNativeSoftOrb(nc, nx, ny, headSize * 1.5f, lerpRgb(rgb, 0xFFFFFF, 0.32f), alpha * 0.50f, fillP)
            } else {
                drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.85f, headSize * 0.58f, strokeP)
                fillP.color = argb(0xFFFFFF, alpha)
                nc.drawCircle(nx, ny, headSize * 0.52f, fillP)
            }
        }
        MoodEffectTheme.THUNDER_CLOUD -> {
            val mx = (px + nx) * 0.5f + sin(t * 16f + wp.angle * 3f) * 4f * d
            val my = (py + ny) * 0.5f + cos(t * 16f + wp.angle * 3f) * 4f * d
            path.rewind(); path.moveTo(px, py); path.lineTo(mx, my); path.lineTo(nx, ny)
            strokeP.strokeWidth = headSize * 0.52f
            strokeP.color = argb(0xA5B4FC, alpha * 0.82f)
            nc.drawPath(path, strokeP)
        }
        MoodEffectTheme.FIRE_SPARKS -> {
            drawNativeTaperedStreak(nc, px, py, nx, ny, rgb, alpha * 0.45f, headSize * 1.45f, strokeP)
            drawNativeTaperedStreak(nc, px, py, nx, ny, 0xFEF08A, alpha * 0.92f, headSize * 0.58f, strokeP)
            fillP.color = argb(0xFFFFFF, alpha)
            nc.drawCircle(nx, ny, headSize * 0.62f, fillP)
        }
        MoodEffectTheme.CANDLELIGHT,
        MoodEffectTheme.GOLDEN_HOUR,
        MoodEffectTheme.VINYL_LOUNGE,
        MoodEffectTheme.MIST_FOG,
        MoodEffectTheme.PASTEL_CLOUDS,
        MoodEffectTheme.MIDNIGHT_OCEAN -> {
            fillP.color = argb(rgb, alpha * 0.28f)
            nc.drawCircle(nx, ny, headSize * 1.95f, fillP)
            fillP.color = argb(lerpRgb(rgb, 0xFFFFFF, 0.40f), alpha * 0.85f)
            nc.drawCircle(nx, ny, headSize * 0.70f, fillP)
        }
        else -> Unit
    }
}
