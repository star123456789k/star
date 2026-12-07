package com.prism.music.custom

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** 공용 분위기 이펙트 파티클 슬롯 (80개 사전 할당, GC 0). */
internal class MoodParticle(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    var size: Float,
    var phase: Float,
    var depth: Float,
    var rotDeg: Float,
    var rotSpeed: Float,
    var colorSlot: Int,
)

/** 베이스 모드 전용 분위기 워프 파티클 슬롯 (56개 사전 할당, 3D 원근 전진, GC 0). */
internal class MoodWarpParticle(
    var angle: Float,
    var radialSpread: Float,
    var z: Float,
    var prevZ: Float,
    var sizeScale: Float,
    var rotDeg: Float,
    var rotSpeed: Float,
    var brightness: Float,
    var colorSlot: Int,
)

internal const val MOOD_PARTICLE_COUNT = 80
internal const val MOOD_WARP_COUNT = 56

internal fun stepMoodParticles(
    particles: Array<MoodParticle>,
    dt: Float,
    theme: MoodEffectTheme?,
) {
    val upward = when (theme) {
        null,
        MoodEffectTheme.LOVE,
        MoodEffectTheme.FIRE,
        MoodEffectTheme.FIREFLY,
        MoodEffectTheme.DREAM,
        MoodEffectTheme.DAWN,
        MoodEffectTheme.OCEAN,
        MoodEffectTheme.SPRING,
        MoodEffectTheme.SUMMER,
        MoodEffectTheme.LANTERN,
        MoodEffectTheme.BUTTERFLY,
        MoodEffectTheme.COFFEE_CAFE,
        MoodEffectTheme.CHERRY_WINE,
        MoodEffectTheme.UNDERWATER,
        MoodEffectTheme.GOLD_LUXURY,
        MoodEffectTheme.ANIME_MAGIC -> true
        else -> false
    }
    val fastFall = when (theme) {
        MoodEffectTheme.RAIN, MoodEffectTheme.STORM, MoodEffectTheme.CYBER -> true
        else -> false
    }
    val crossWind = when (theme) {
        MoodEffectTheme.DESERT, MoodEffectTheme.CLOUD_SKY, MoodEffectTheme.MIDNIGHT_DRIVE -> true
        else -> false
    }

    for (i in particles.indices) {
        val p = particles[i]
        when {
            crossWind -> {
                val vxMul = when (theme) {
                    MoodEffectTheme.MIDNIGHT_DRIVE -> 0.92f
                    MoodEffectTheme.CLOUD_SKY -> 0.045f
                    else -> 0.30f
                }
                p.x += (vxMul + (if (theme == MoodEffectTheme.CLOUD_SKY) 0.02f else 0.24f) * p.depth) * dt
                p.y += (sin(p.phase + p.x * 7.2f) * 0.026f) * dt
                p.rotDeg = (p.rotDeg + p.rotSpeed * dt) % 360f
                if (p.x > 1.08f) {
                    p.x = -0.08f
                    p.y = ((i * 0.381966f) + 0.08f) % 0.88f + 0.05f
                }
            }

            fastFall -> {
                val wind = when (theme) {
                    MoodEffectTheme.STORM -> -0.19f
                    MoodEffectTheme.CYBER -> 0f
                    else -> -0.095f
                }
                val speedY = when (theme) {
                    MoodEffectTheme.CYBER -> 0.34f + 0.28f * p.depth
                    MoodEffectTheme.STORM -> 1.08f + 0.65f * p.depth
                    else -> 0.88f + 0.56f * p.depth
                }
                p.x += wind * p.depth * dt
                p.y += speedY * dt
            }

            upward -> {
                val swayAmp = if (theme == MoodEffectTheme.BUTTERFLY) 0.085f else 0.032f
                val sway = sin(p.phase + p.y * 5.4f) * swayAmp * p.depth
                p.x += sway * dt
                val speedY = when (theme) {
                    MoodEffectTheme.FIRE -> 0.24f + 0.18f * p.depth
                    MoodEffectTheme.LANTERN -> 0.046f + 0.038f * p.depth
                    MoodEffectTheme.BUTTERFLY -> 0.055f + 0.042f * p.depth
                    MoodEffectTheme.COFFEE_CAFE -> 0.050f + 0.032f * p.depth
                    MoodEffectTheme.LOVE -> 0.072f + 0.058f * p.depth
                    MoodEffectTheme.FIREFLY -> 0.034f + 0.026f * p.depth
                    MoodEffectTheme.OCEAN, MoodEffectTheme.UNDERWATER -> 0.052f + 0.042f * p.depth
                    MoodEffectTheme.DAWN, MoodEffectTheme.SPRING, MoodEffectTheme.GOLD_LUXURY -> 0.038f + 0.030f * p.depth
                    MoodEffectTheme.SUMMER -> 0.045f + 0.032f * p.depth
                    null -> 0.032f + 0.024f * p.depth
                    else -> 0.042f + 0.032f * p.depth
                }
                p.y -= speedY * dt
                p.rotDeg = (p.rotDeg + p.rotSpeed * dt) % 360f
            }

            else -> {
                val drift = when (theme) {
                    MoodEffectTheme.CHERRY_BLOSSOM,
                    MoodEffectTheme.AUTUMN,
                    MoodEffectTheme.ROSE,
                    MoodEffectTheme.FOREST,
                    MoodEffectTheme.SUNFLOWER -> 0.052f + sin(p.phase + p.y * 4.5f) * 0.048f
                    MoodEffectTheme.SPACE,
                    MoodEffectTheme.NIGHT_SKY,
                    MoodEffectTheme.AURORA,
                    MoodEffectTheme.MOONLIGHT,
                    MoodEffectTheme.BLOOD_MOON,
                    MoodEffectTheme.NOSTALGIA,
                    MoodEffectTheme.RAINBOW,
                    MoodEffectTheme.WATER_RIPPLE -> sin(p.phase + p.y * 2.8f) * 0.016f
                    else -> sin(p.phase + p.y * 4.0f) * 0.024f
                }
                val fallRate = when (theme) {
                    MoodEffectTheme.SNOW, MoodEffectTheme.WINTER, MoodEffectTheme.SNOWY_NIGHT -> 0.064f + 0.052f * p.depth
                    MoodEffectTheme.CHERRY_BLOSSOM,
                    MoodEffectTheme.AUTUMN,
                    MoodEffectTheme.ROSE,
                    MoodEffectTheme.FOREST,
                    MoodEffectTheme.SUNFLOWER -> 0.082f + 0.058f * p.depth
                    MoodEffectTheme.BREAKUP -> 0.15f + 0.11f * p.depth
                    MoodEffectTheme.SPACE,
                    MoodEffectTheme.NIGHT_SKY,
                    MoodEffectTheme.AURORA,
                    MoodEffectTheme.MOONLIGHT,
                    MoodEffectTheme.BLOOD_MOON,
                    MoodEffectTheme.NOSTALGIA,
                    MoodEffectTheme.RAINBOW,
                    MoodEffectTheme.WATER_RIPPLE -> 0.016f + 0.018f * p.depth
                    else -> 0.050f + 0.036f * p.depth
                }
                p.x += drift * p.depth * dt
                p.y += fallRate * dt
                p.rotDeg = (p.rotDeg + p.rotSpeed * dt) % 360f
            }
        }

        if (!crossWind) {
            if (upward && p.y < -0.08f) {
                p.y = 1.06f
                p.x = (p.x + 0.37f) % 1f
            } else if (!upward && p.y > 1.08f) {
                p.y = -0.06f
                p.x = ((i * 0.618034f) + p.y * 0.17f + 1.0f) % 1f
            }
            if (p.x < -0.08f) p.x += 1.12f
            else if (p.x > 1.08f) p.x -= 1.12f
        }
    }
}

private var warpRecycleCounter = 0

internal fun stepMoodWarpParticles(
    warpParticles: Array<MoodWarpParticle>,
    dt: Float,
    bassBounce: Float,
    bassSpeedMultiplier: Float,
    theme: MoodEffectTheme?,
) {
    val themeMul = when (theme) {
        MoodEffectTheme.CHERRY_BLOSSOM,
        MoodEffectTheme.SNOW,
        MoodEffectTheme.SNOWY_NIGHT,
        MoodEffectTheme.MOONLIGHT,
        MoodEffectTheme.DREAM,
        MoodEffectTheme.NOSTALGIA,
        MoodEffectTheme.BREAKUP,
        MoodEffectTheme.LANTERN,
        MoodEffectTheme.COFFEE_CAFE -> 0.72f
        MoodEffectTheme.NEON_CITY,
        MoodEffectTheme.MIDNIGHT_DRIVE,
        MoodEffectTheme.CYBER,
        MoodEffectTheme.STORM,
        MoodEffectTheme.FIREWORKS,
        MoodEffectTheme.CLUB,
        MoodEffectTheme.RAINBOW -> 1.26f
        else -> 1.0f
    }
    val speedMul = (bassSpeedMultiplier * themeMul).coerceIn(0.25f, 3.4f)
    val speed = (0.34f + bassBounce * 0.78f) * speedMul
    val swirlRate = when (theme) {
        MoodEffectTheme.CHERRY_BLOSSOM,
        MoodEffectTheme.AUTUMN,
        MoodEffectTheme.ROSE,
        MoodEffectTheme.FOREST,
        MoodEffectTheme.SUNFLOWER,
        MoodEffectTheme.SNOW,
        MoodEffectTheme.SNOWY_NIGHT,
        MoodEffectTheme.OCEAN,
        MoodEffectTheme.BUTTERFLY,
        MoodEffectTheme.UNDERWATER -> 0.34f
        MoodEffectTheme.FIREFLY, MoodEffectTheme.AURORA, MoodEffectTheme.ANIME_MAGIC -> 0.22f
        else -> 0f
    }

    for (wp in warpParticles) {
        wp.prevZ = wp.z
        wp.z -= speed * (1.28f - wp.z * 0.56f) * dt
        wp.rotDeg = (wp.rotDeg + wp.rotSpeed * dt) % 360f
        if (swirlRate > 0f) {
            wp.angle += swirlRate * dt * (if (wp.colorSlot % 2 == 0) 1f else -1f)
        }
        if (wp.z <= 0.05f) {
            warpRecycleCounter++
            wp.z = 0.96f + ((warpRecycleCounter * 0.137f) % 0.06f)
            wp.prevZ = wp.z
            wp.angle = ((wp.angle + 2.3999632f + warpRecycleCounter * 0.07f) % (2.0 * PI).toFloat())
            wp.radialSpread = 0.34f + (((warpRecycleCounter * 0.618034f) % 1f) * 1.22f)
        }
    }
}

// ---------------------------------------------------------------------------- 일반 / 멜로디 / 오토 멀티레이어 분위기 렌더러 (42종)

internal fun DrawScope.drawMoodAmbientTheme(
    theme: MoodEffectTheme,
    particles: Array<MoodParticle>,
    path: Path,
    auxPath: Path,
    t: Float,
    vis: Float,
    bassBounce: Float,
    rms: Float,
    midHigh: Float,
    accentColor: Color = Color.Unspecified,
    glassOptics: Float = 0f,
    crystalBoost: Float = 0f,
) {
    val w = size.width
    val h = size.height
    val capped = vis.coerceIn(0f, 1.4f)
    val audioLift = (1f + rms * 0.24f + midHigh * 0.14f)

    when (theme) {
        MoodEffectTheme.RAIN -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFF0F2942).copy(alpha = (0.16f * capped).coerceAtMost(0.24f)),
                    0.5f to Color.Transparent,
                    1.0f to Color(0xFF2B5876).copy(alpha = (0.14f * capped).coerceAtMost(0.22f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 54) {
                val p = particles[i]
                val x1 = p.x * w
                val y1 = p.y * h
                if (i % 7 == 0) {
                    val r = (3.5f + p.size * 3.0f).dp.toPx()
                    drawCircle(Color(0xFF93C5FD).copy(alpha = (0.11f * p.depth * capped).coerceAtMost(0.18f)), r, Offset(x1, y1), blendMode = BlendMode.Screen)
                } else {
                    val streak = (17f + 28f * p.depth).dp.toPx()
                    val dx = -streak * 0.15f
                    val alpha = ((0.18f + 0.26f * p.depth) * capped).coerceIn(0f, 0.50f)
                    val col = if (i % 4 == 0) Color(0xFFE0F2FE) else Color(0xFF93C5FD)
                    drawLine(
                        brush = Brush.linearGradient(
                            listOf(Color.Transparent, col.copy(alpha = alpha)),
                            start = Offset(x1, y1),
                            end = Offset(x1 + dx, y1 + streak),
                        ),
                        start = Offset(x1, y1),
                        end = Offset(x1 + dx, y1 + streak),
                        strokeWidth = (0.85f + 0.65f * p.depth).dp.toPx(),
                        cap = StrokeCap.Round,
                        blendMode = BlendMode.Screen,
                    )
                }
            }
            for (r in 0 until 5) {
                val cycle = ((t * 0.58f + r * 0.21f) % 1f)
                val rx = w * (0.12f + ((r * 0.19f) % 0.76f))
                val ry = h * (0.70f + (r % 3) * 0.08f)
                val rad = (5f + cycle * 28f).dp.toPx()
                val ra = ((1f - cycle) * (1f - cycle) * 0.26f * capped).coerceIn(0f, 0.30f)
                drawCircle(Color(0xFFBAE6FD).copy(alpha = ra), rad, Offset(rx, ry), style = Stroke(1.1.dp.toPx()), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.SNOW -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFFBAE6FD).copy(alpha = (0.12f * capped).coerceAtMost(0.18f)),
                    0.5f to Color.Transparent,
                    1.0f to Color(0xFFE0F2FE).copy(alpha = (0.10f * capped).coerceAtMost(0.16f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 54) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val alpha = ((0.26f + 0.36f * p.depth) * capped).coerceIn(0f, 0.70f)
                if (i % 4 == 0) {
                    val r = (4.5f + p.size * 3.6f).dp.toPx()
                    drawSnowflakeCrystal(cx, cy, r, p.rotDeg, Color.White.copy(alpha = alpha * 0.90f), path)
                } else {
                    val rad = (1.5f + p.size * 2.0f * p.depth).dp.toPx()
                    drawCircle(Color(0xFFBAE6FD).copy(alpha = alpha * 0.28f), rad * 2.4f, Offset(cx, cy), blendMode = BlendMode.Screen)
                    drawCircle(Color.White.copy(alpha = alpha), rad, Offset(cx, cy), blendMode = BlendMode.Screen)
                }
            }
        }

        MoodEffectTheme.NIGHT_SKY -> {
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color(0xFF3730A3).copy(alpha = (0.22f * capped).coerceAtMost(0.30f)),
                    0.65f to Color(0xFF1E1B4B).copy(alpha = (0.12f * capped).coerceAtMost(0.20f)),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.5f, h * 0.28f),
                    radius = h * 0.78f,
                ),
                radius = h * 0.78f,
                center = Offset(w * 0.5f, h * 0.28f),
                blendMode = BlendMode.Screen,
            )
            // 대각선 은하수 성운 리본
            drawLine(
                Brush.linearGradient(
                    listOf(Color.Transparent, Color(0xFF6366F1).copy(alpha = (0.11f * capped).coerceAtMost(0.16f)), Color.Transparent),
                    start = Offset(0f, h * 0.65f),
                    end = Offset(w, h * 0.08f),
                ),
                start = Offset(0f, h * 0.65f),
                end = Offset(w, h * 0.08f),
                strokeWidth = 72.dp.toPx(),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 52) {
                val sx = ((i * 0.618033f) % 1f) * w
                val sy = (((i * 0.381966f) % 0.78f) + 0.03f) * h
                val twinkle = 0.35f + 0.65f * ((sin(t * (1.6f + (i % 5) * 0.55f) + i * 1.9f) + 1f) * 0.5f)
                val a = (twinkle * (0.48f + midHigh * 0.22f) * capped).coerceIn(0f, 0.72f)
                val starCol = when (i % 4) {
                    0 -> Color(0xFFC4B5FD)
                    1 -> Color(0xFFBAE6FD)
                    else -> Color(0xFFF8FAFC)
                }
                if (i % 5 == 0) {
                    val arm = (4.2f + (i % 3) * 1.8f).dp.toPx() * (0.85f + 0.3f * twinkle)
                    drawFourPointStar(sx, sy, arm, starCol.copy(alpha = a), path)
                } else {
                    val r = (0.85f + (i % 3) * 0.6f).dp.toPx()
                    drawCircle(starCol.copy(alpha = a * 0.32f), r * 2.6f, Offset(sx, sy), blendMode = BlendMode.Screen)
                    drawCircle(starCol.copy(alpha = a), r, Offset(sx, sy), blendMode = BlendMode.Screen)
                }
            }
            for (m in 0 until 2) {
                val cycle = (t * 0.20f + m * 0.48f) % 1f
                if (cycle < 0.28f) {
                    val mt = cycle / 0.28f
                    val startX = w * (if (m == 0) 0.85f else 0.55f)
                    val sx = startX - mt * w * 0.52f
                    val sy = h * (0.06f + m * 0.10f + mt * 0.24f)
                    val ma = (sin(mt * PI.toFloat()) * 0.74f * capped).coerceIn(0f, 0.76f)
                    val tailX = sx + 56.dp.toPx()
                    val tailY = sy - 26.dp.toPx()
                    drawLine(
                        Brush.linearGradient(listOf(Color.Transparent, Color(0xFFE0E7FF).copy(alpha = ma)), Offset(tailX, tailY), Offset(sx, sy)),
                        Offset(tailX, tailY), Offset(sx, sy),
                        strokeWidth = 2.0.dp.toPx(), cap = StrokeCap.Round, blendMode = BlendMode.Screen,
                    )
                    drawCircle(Color.White.copy(alpha = ma), 2.1.dp.toPx(), Offset(sx, sy), blendMode = BlendMode.Screen)
                }
            }
        }

        MoodEffectTheme.CHERRY_BLOSSOM -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFFF472B6).copy(alpha = (0.14f * capped).coerceAtMost(0.20f)),
                    0.55f to Color.Transparent,
                    1.0f to Color(0xFFFBCFE8).copy(alpha = (0.11f * capped).coerceAtMost(0.18f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 38) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val len = (5.2f + p.size * 4.2f).dp.toPx()
                val a = ((0.36f + 0.34f * p.depth) * capped).coerceIn(0f, 0.72f)
                if (i % 5 == 0) {
                    drawCircle(Color(0xFFFDF2F8).copy(alpha = a * 0.6f), (1.8f + p.size).dp.toPx(), Offset(cx, cy), blendMode = BlendMode.Screen)
                } else {
                    val col = when (i % 3) {
                        0 -> Color(0xFFFCE7F3)
                        1 -> Color(0xFFF9A8D4)
                        else -> Color(0xFFF472B6)
                    }
                    drawNotchedSakuraPetal(cx, cy, len, p.rotDeg, col.copy(alpha = a), path)
                }
            }
        }

        MoodEffectTheme.OCEAN -> {
            val deep = Color(0xFF0284C7)
            val aqua = Color(0xFF38BDF8)
            val foam = Color(0xFFBAE6FD)
            for (ray in 0 until 3) {
                val rx = w * (0.24f + ray * 0.26f + sin(t * 0.35f + ray) * 0.05f)
                drawLine(
                    Brush.linearGradient(
                        listOf(foam.copy(alpha = (0.12f * capped).coerceAtMost(0.18f)), Color.Transparent),
                        Offset(rx, 0f), Offset(rx - w * 0.14f, h * 0.62f),
                    ),
                    Offset(rx, 0f), Offset(rx - w * 0.14f, h * 0.62f),
                    strokeWidth = (28f + ray * 10f).dp.toPx(), blendMode = BlendMode.Screen,
                )
            }
            for (layer in 0..3) {
                val baseY = h * (0.74f + layer * 0.055f)
                val amp = (9f + layer * 4.5f).dp.toPx() * (1f + bassBounce * 0.25f)
                val speed = 0.95f + layer * 0.35f
                path.rewind()
                auxPath.rewind()
                path.moveTo(0f, h)
                path.lineTo(0f, baseY)
                var x = 0f
                val step = (w / 20f).coerceAtLeast(10f)
                var first = true
                while (x <= w + step) {
                    val u = x / w.coerceAtLeast(1f)
                    val y = baseY + sin(u * 2f * PI.toFloat() * (1.35f + layer * 0.28f) + t * speed + layer * 1.4f) * amp
                    path.lineTo(x, y)
                    if (first) { auxPath.moveTo(x, y); first = false } else auxPath.lineTo(x, y)
                    x += step
                }
                path.lineTo(w, h)
                path.close()
                val wa = ((0.14f - layer * 0.024f) * capped).coerceIn(0f, 0.22f)
                drawPath(
                    path,
                    Brush.verticalGradient(listOf(aqua.copy(alpha = wa), deep.copy(alpha = wa * 0.3f)), startY = baseY - amp, endY = h),
                    blendMode = BlendMode.Screen,
                )
                drawPath(auxPath, foam.copy(alpha = wa * 1.4f), style = Stroke(1.3.dp.toPx()), blendMode = BlendMode.Screen)
            }
            for (i in 0 until 24) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val r = (1.6f + p.size * 1.8f).dp.toPx()
                drawCircle(foam.copy(alpha = (0.34f * p.depth * capped).coerceIn(0f, 0.48f)), r, Offset(cx, cy), style = Stroke(1.1.dp.toPx()), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.SPRING -> {
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color(0xFF86EFAC).copy(alpha = (0.18f * capped).coerceAtMost(0.26f)),
                    0.65f to Color(0xFFFEF08A).copy(alpha = (0.09f * capped).coerceAtMost(0.15f)),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.22f, h * 0.20f), radius = w * 0.80f,
                ),
                radius = w * 0.80f, center = Offset(w * 0.22f, h * 0.20f), blendMode = BlendMode.Screen,
            )
            for (i in 0 until 34) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val a = ((0.32f + 0.28f * p.depth) * capped).coerceIn(0f, 0.58f)
                when (i % 3) {
                    0 -> drawOrganicLeaf(cx, cy, (4.2f + p.size * 2.5f).dp.toPx(), p.rotDeg, Color(0xFF86EFAC).copy(alpha = a), path)
                    1 -> drawCircle(Color(0xFFFDE68A).copy(alpha = a * 0.85f), (1.8f + p.size * 1.6f).dp.toPx(), Offset(cx, cy), blendMode = BlendMode.Screen)
                    else -> drawNotchedSakuraPetal(cx, cy, (3.8f + p.size * 2.2f).dp.toPx(), p.rotDeg, Color(0xFFFBCFE8).copy(alpha = a), path)
                }
            }
        }

        MoodEffectTheme.SUMMER -> {
            val sunX = w * 0.86f
            val sunY = h * 0.12f
            val sunR = w * (0.72f + sin(t * 0.8f) * 0.04f + rms * 0.05f)
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color(0xFFFDE047).copy(alpha = (0.28f * capped).coerceAtMost(0.36f)),
                    0.42f to Color(0xFFFB923C).copy(alpha = (0.14f * capped).coerceAtMost(0.22f)),
                    1.0f to Color.Transparent,
                    center = Offset(sunX, sunY), radius = sunR,
                ),
                radius = sunR, center = Offset(sunX, sunY), blendMode = BlendMode.Screen,
            )
            for (g in 1..3) {
                val gf = g * 0.26f
                val gx = sunX + (w * 0.22f - sunX) * gf
                val gy = sunY + (h * 0.76f - sunY) * gf
                val gr = (12f + g * 8f).dp.toPx()
                val col = if (g == 2) Color(0xFF38BDF8) else Color(0xFFFDE68A)
                drawHexagonPrism(gx, gy, gr, t * 8f + g * 20f, col.copy(alpha = (0.12f * capped).coerceAtMost(0.18f)), path, fillOnly = true)
            }
            for (i in 0 until 24) {
                val p = particles[i]
                drawCircle(Color(0xFFFEF08A).copy(alpha = (0.26f * p.depth * capped).coerceIn(0f, 0.42f)), (1.8f + p.size * 2.0f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.AUTUMN -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFFEA580C).copy(alpha = (0.14f * capped).coerceAtMost(0.20f)),
                    0.6f to Color.Transparent,
                    1.0f to Color(0xFFB45309).copy(alpha = (0.13f * capped).coerceAtMost(0.19f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 30) {
                val p = particles[i]
                val col = when (i % 3) {
                    0 -> Color(0xFFFB923C)
                    1 -> Color(0xFFFBBF24)
                    else -> Color(0xFFEF4444)
                }
                val a = ((0.38f + 0.30f * p.depth) * capped).coerceIn(0f, 0.68f)
                drawMapleLeaf(p.x * w, p.y * h, (5.5f + p.size * 3.8f).dp.toPx(), p.rotDeg, col.copy(alpha = a), path)
            }
        }

        MoodEffectTheme.WINTER -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFF67E8F9).copy(alpha = (0.14f * capped).coerceAtMost(0.20f)),
                    0.5f to Color.Transparent,
                    1.0f to Color(0xFFA5F3FC).copy(alpha = (0.12f * capped).coerceAtMost(0.18f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 36) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val a = ((0.28f + 0.32f * p.depth) * capped).coerceIn(0f, 0.62f)
                if (i % 3 == 0) {
                    drawHexagonPrism(cx, cy, (4.5f + p.size * 3.0f).dp.toPx(), p.rotDeg, Color(0xFFCFFAFE).copy(alpha = a), path, fillOnly = false)
                } else {
                    drawCircle(Color.White.copy(alpha = a * 0.85f), (1.3f + p.size * 1.5f).dp.toPx(), Offset(cx, cy), blendMode = BlendMode.Screen)
                }
            }
        }

        MoodEffectTheme.BREAKUP -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFF1E3A8A).copy(alpha = (0.16f * capped).coerceAtMost(0.22f)),
                    0.5f to Color.Transparent,
                    1.0f to Color(0xFF1D4ED8).copy(alpha = (0.18f * capped).coerceAtMost(0.26f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 32) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val r = (1.8f + p.size * 1.6f).dp.toPx()
                val a = ((0.24f + 0.30f * p.depth) * capped).coerceIn(0f, 0.56f)
                if (i % 4 == 0) {
                    drawCircle(Color(0xFF60A5FA).copy(alpha = a * 0.28f), r * 4.5f, Offset(cx, cy), blendMode = BlendMode.Screen)
                } else {
                    drawLine(
                        Brush.linearGradient(listOf(Color.Transparent, Color(0xFF93C5FD).copy(alpha = a * 0.7f)), Offset(cx, cy - r * 5f), Offset(cx, cy)),
                        Offset(cx, cy - r * 5f), Offset(cx, cy), strokeWidth = r * 0.8f, cap = StrokeCap.Round, blendMode = BlendMode.Screen,
                    )
                    drawCircle(Color(0xFFDBEAFE).copy(alpha = a), r, Offset(cx, cy), blendMode = BlendMode.Screen)
                }
            }
        }

        MoodEffectTheme.LOVE -> {
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color(0xFFF43F5E).copy(alpha = (0.18f * capped * audioLift).coerceAtMost(0.28f)),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.5f, h * 0.38f), radius = w * 0.82f,
                ),
                radius = w * 0.82f, center = Offset(w * 0.5f, h * 0.38f), blendMode = BlendMode.Screen,
            )
            for (i in 0 until 30) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val a = ((0.30f + 0.30f * p.depth) * capped).coerceIn(0f, 0.62f)
                if (i % 4 == 0) {
                    drawFourPointStar(cx, cy, (4.0f + p.size * 2.2f).dp.toPx(), Color(0xFFFDF2F8).copy(alpha = a * 0.78f), path)
                } else {
                    val col = if (i % 2 == 0) Color(0xFFFB7185) else Color(0xFFF9A8D4)
                    drawGlossyHeart(cx, cy, (4.4f + p.size * 3.4f).dp.toPx(), p.rotDeg * 0.15f, col.copy(alpha = a), path)
                }
            }
        }

        MoodEffectTheme.FIRE -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.50f to Color(0xFFEA580C).copy(alpha = (0.14f * capped).coerceAtMost(0.22f)),
                    1.0f to Color(0xFFDC2626).copy(alpha = (0.28f * capped * audioLift).coerceAtMost(0.36f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 46) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val flicker = 0.55f + 0.45f * sin(t * 7.5f + p.phase)
                val r = (1.5f + p.size * 2.0f).dp.toPx()
                val col = when (i % 3) {
                    0 -> Color(0xFFFDE047)
                    1 -> Color(0xFFFB923C)
                    else -> Color(0xFFEF4444)
                }
                val a = (flicker * 0.68f * capped).coerceIn(0f, 0.74f)
                drawLine(
                    Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = a * 0.8f)), Offset(cx - p.vx * 80f, cy + r * 5.5f), Offset(cx, cy)),
                    Offset(cx - p.vx * 80f, cy + r * 5.5f), Offset(cx, cy), strokeWidth = r * 1.1f, cap = StrokeCap.Round, blendMode = BlendMode.Screen,
                )
                drawCircle(col.copy(alpha = a * 0.34f), r * 2.6f, Offset(cx, cy), blendMode = BlendMode.Screen)
                drawCircle(col.copy(alpha = a), r, Offset(cx, cy), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.SUNSET -> {
            drawRect(
                Brush.verticalGradient(
                    0.00f to Color(0xFF6D28D9).copy(alpha = (0.16f * capped).coerceAtMost(0.22f)),
                    0.38f to Color(0xFFEC4899).copy(alpha = (0.16f * capped).coerceAtMost(0.22f)),
                    0.76f to Color(0xFFF97316).copy(alpha = (0.20f * capped).coerceAtMost(0.28f)),
                    1.00f to Color(0xFFFACC15).copy(alpha = (0.16f * capped).coerceAtMost(0.22f)),
                ),
                blendMode = BlendMode.Screen,
            )
            val sunC = Offset(w * 0.50f, h * 0.62f)
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color(0xFFFDE047).copy(alpha = (0.22f * capped).coerceAtMost(0.28f)),
                    0.5f to Color(0xFFF97316).copy(alpha = (0.12f * capped).coerceAtMost(0.18f)),
                    1.0f to Color.Transparent,
                    center = sunC, radius = w * 0.56f,
                ),
                radius = w * 0.56f, center = sunC, blendMode = BlendMode.Screen,
            )
            for (i in 0 until 20) {
                val p = particles[i]
                drawCircle(Color(0xFFFED7AA).copy(alpha = (0.24f * p.depth * capped).coerceIn(0f, 0.36f)), (1.5f + p.size * 1.4f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.FIREFLY -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFF064E3B).copy(alpha = (0.12f * capped).coerceAtMost(0.18f)),
                    0.6f to Color.Transparent,
                    1.0f to Color(0xFF14532D).copy(alpha = (0.14f * capped).coerceAtMost(0.20f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 34) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val pulse = (sin(t * (2.0f + (i % 4) * 0.55f) + p.phase) + 1f) * 0.5f
                val r = (1.9f + p.size * 2.1f).dp.toPx()
                val col = if (i % 3 == 0) Color(0xFFBEF264) else Color(0xFFFDE047)
                val a = (pulse * 0.72f * capped).coerceIn(0f, 0.74f)
                if (a > 0.04f) {
                    val tx = cx - sin(p.phase + p.y * 5.2f) * 8.dp.toPx()
                    val ty = cy + 9.dp.toPx()
                    drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = a * 0.45f)), Offset(tx, ty), Offset(cx, cy)), Offset(tx, ty), Offset(cx, cy), r * 1.1f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                    drawCircle(col.copy(alpha = a * 0.28f), r * 3.4f, Offset(cx, cy), blendMode = BlendMode.Screen)
                    drawCircle(Color.White.copy(alpha = a * 0.90f), r * 0.65f, Offset(cx, cy), blendMode = BlendMode.Screen)
                    drawCircle(col.copy(alpha = a), r, Offset(cx, cy), blendMode = BlendMode.Screen)
                }
            }
        }

        MoodEffectTheme.NEON_CITY -> {
            drawCircle(Brush.radialGradient(listOf(Color(0xFF06B6D4).copy(alpha = (0.22f * capped).coerceAtMost(0.28f)), Color.Transparent), Offset(0f, h * 0.34f), w * 0.72f), w * 0.72f, Offset(0f, h * 0.34f), blendMode = BlendMode.Screen)
            drawCircle(Brush.radialGradient(listOf(Color(0xFFEC4899).copy(alpha = (0.22f * capped).coerceAtMost(0.28f)), Color.Transparent), Offset(w, h * 0.64f), w * 0.72f), w * 0.72f, Offset(w, h * 0.64f), blendMode = BlendMode.Screen)
            for (i in 0 until 8) {
                val lx = ((i * 0.14f + t * 0.03f) % 1f) * w
                val col = if (i % 2 == 0) Color(0xFF22D3EE) else Color(0xFFF472B6)
                drawLine(
                    Brush.verticalGradient(listOf(Color.Transparent, col.copy(alpha = (0.14f * capped).coerceAtMost(0.20f)), Color.Transparent), 0f, h * 0.75f),
                    Offset(lx, h * 0.08f), Offset(lx, h * 0.75f), strokeWidth = 2.0.dp.toPx(), blendMode = BlendMode.Screen,
                )
            }
            for (i in 0 until 20) {
                val bx = ((i * 0.618f + t * 0.018f) % 1f) * w
                val by = (0.58f + ((i * 0.382f) % 0.36f)) * h
                val r = (7f + (i % 4) * 5.5f).dp.toPx()
                val col = when (i % 3) {
                    0 -> Color(0xFF22D3EE)
                    1 -> Color(0xFFF472B6)
                    else -> Color(0xFFFBBF24)
                }
                drawCircle(col.copy(alpha = (0.14f * capped).coerceIn(0f, 0.22f)), r, Offset(bx, by), blendMode = BlendMode.Screen)
                drawCircle(col.copy(alpha = (0.22f * capped).coerceIn(0f, 0.28f)), r, Offset(bx, by), style = Stroke(1.0.dp.toPx()), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.DREAM -> {
            for (i in 0 until 10) {
                val cx = (((i * 0.618f) + t * 0.016f) % 1.24f - 0.12f) * w
                val cy = (0.12f + (i % 5) * 0.17f) * h
                val r = (52f + (i % 3) * 26f).dp.toPx()
                val col = when (i % 3) {
                    0 -> Color(0xFFC4B5FD)
                    1 -> Color(0xFFBAE6FD)
                    else -> Color(0xFFFBCFE8)
                }
                drawCircle(Brush.radialGradient(listOf(col.copy(alpha = (0.17f * capped).coerceAtMost(0.24f)), Color.Transparent), Offset(cx, cy), r), r, Offset(cx, cy), blendMode = BlendMode.Screen)
            }
            for (i in 0 until 26) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val a = (0.36f * p.depth * capped).coerceIn(0f, 0.48f)
                if (i % 3 == 0) drawFourPointStar(cx, cy, (3.5f + p.size * 2f).dp.toPx(), Color(0xFFF5F3FF).copy(alpha = a), path)
                else drawCircle(Color(0xFFE0E7FF).copy(alpha = a), (1.6f + p.size).dp.toPx(), Offset(cx, cy), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.FIREWORKS -> {
            for (b in 0 until 4) {
                val speed = 0.54f
                val phase = t * speed + b * 0.25f
                val cycle = phase % 1f
                val seed = floor(phase.toDouble()).toFloat()
                val cx = w * (0.16f + ((b * 0.27f + seed * 0.37f) % 0.68f))
                val cy = h * (0.14f + ((b * 0.19f + seed * 0.13f) % 0.28f))
                val col = when ((b + seed.toInt()) % 4) {
                    0 -> Color(0xFFFDE047)
                    1 -> Color(0xFFFB7185)
                    2 -> Color(0xFF38BDF8)
                    else -> Color(0xFFC084FC)
                }
                if (cycle < 0.20f) {
                    val lt = cycle / 0.20f
                    val ry = h * 0.68f + (cy - h * 0.68f) * lt
                    drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = 0.65f * capped)), Offset(cx, ry + 26.dp.toPx()), Offset(cx, ry)), Offset(cx, ry + 26.dp.toPx()), Offset(cx, ry), 2.0.dp.toPx(), cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                } else {
                    val bt = (cycle - 0.20f) / 0.80f
                    val ease = 1f - (1f - bt) * (1f - bt)
                    val radius = (8f + ease * 72f).dp.toPx()
                    val fade = (1f - bt).pow(1.4f)
                    val a = (fade * 0.76f * capped).coerceIn(0f, 0.76f)
                    val droop = bt * bt * 18.dp.toPx()
                    if (a > 0.02f) {
                        for (ray in 0 until 16) {
                            val ang = ray * (2f * PI.toFloat() / 16f) + b * 0.2f
                            val ex = cx + cos(ang) * radius
                            val ey = cy + sin(ang) * radius + droop
                            val sx = cx + cos(ang) * (radius * 0.56f)
                            val sy = cy + sin(ang) * (radius * 0.56f) + droop * 0.5f
                            drawLine(col.copy(alpha = a), Offset(sx, sy), Offset(ex, ey), 1.9.dp.toPx(), cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                            drawCircle(Color.White.copy(alpha = a * 0.85f), 1.4.dp.toPx(), Offset(ex, ey), blendMode = BlendMode.Screen)
                        }
                        val innerR = radius * 0.45f
                        for (ir in 0 until 10) {
                            val ia = ir * (2f * PI.toFloat() / 10f) + 0.3f
                            drawCircle(Color(0xFFFEF08A).copy(alpha = a * 0.7f), 1.2.dp.toPx(), Offset(cx + cos(ia) * innerR, cy + sin(ia) * innerR + droop * 0.4f), blendMode = BlendMode.Screen)
                        }
                    }
                }
            }
        }

        MoodEffectTheme.STORM -> {
            for (i in 0 until 48) {
                val p = particles[i]
                val x1 = p.x * w
                val y1 = p.y * h
                val streak = (24f + 28f * p.depth).dp.toPx()
                val dx = -streak * 0.27f
                val alpha = ((0.22f + 0.26f * p.depth) * capped).coerceIn(0f, 0.50f)
                drawLine(Color(0xFFCBD5E1).copy(alpha = alpha), Offset(x1, y1), Offset(x1 + dx, y1 + streak), 1.25.dp.toPx(), cap = StrokeCap.Round, blendMode = BlendMode.Screen)
            }
            val flashPhase = (t * 0.28f) % 1f
            if (flashPhase < 0.09f) {
                val pulse = exp((-flashPhase * 32.0)).toFloat()
                drawRect(Color(0xFFE0F2FE).copy(alpha = (pulse * 0.22f * capped).coerceIn(0f, 0.26f)), blendMode = BlendMode.Screen)
                drawBranchingLightning(w * 0.72f, 0f, h * 0.40f, w * 0.05f, Color(0xFF38BDF8).copy(alpha = (pulse * 0.52f * capped).coerceIn(0f, 0.58f)), path, wide = true)
                drawBranchingLightning(w * 0.72f, 0f, h * 0.40f, w * 0.05f, Color.White.copy(alpha = (pulse * 0.74f * capped).coerceIn(0f, 0.78f)), path, wide = false)
            }
        }

        MoodEffectTheme.FOREST -> {
            drawCircle(
                Brush.radialGradient(listOf(Color(0xFF22C55E).copy(alpha = (0.16f * capped).coerceAtMost(0.22f)), Color.Transparent), Offset(w * 0.15f, h * 0.15f), w * 0.78f),
                w * 0.78f, Offset(w * 0.15f, h * 0.15f), blendMode = BlendMode.Screen,
            )
            for (ray in 0 until 3) {
                val rx = w * (0.08f + ray * 0.22f + sin(t * 0.25f + ray) * 0.03f)
                drawLine(
                    Brush.linearGradient(listOf(Color(0xFFDCFCE7).copy(alpha = (0.13f * capped).coerceAtMost(0.18f)), Color.Transparent), Offset(rx, 0f), Offset(rx + w * 0.25f, h * 0.68f)),
                    Offset(rx, 0f), Offset(rx + w * 0.25f, h * 0.68f), strokeWidth = 34.dp.toPx(), blendMode = BlendMode.Screen,
                )
            }
            for (i in 0 until 30) {
                val p = particles[i]
                val col = when (i % 3) {
                    0 -> Color(0xFF4ADE80)
                    1 -> Color(0xFF86EFAC)
                    else -> Color(0xFFD9F99D)
                }
                val a = ((0.32f + 0.30f * p.depth) * capped).coerceIn(0f, 0.62f)
                if (i % 3 == 2) drawCircle(col.copy(alpha = a * 0.7f), (1.6f + p.size).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
                else drawOrganicLeaf(p.x * w, p.y * h, (5.2f + p.size * 3.4f).dp.toPx(), p.rotDeg, col.copy(alpha = a), path)
            }
        }

        MoodEffectTheme.AURORA -> {
            for (band in 0 until 4) {
                val bandY = h * (0.14f + band * 0.10f)
                val bandH = (72f + band * 22f).dp.toPx()
                val colA = when (band) {
                    0 -> Color(0xFF34D399)
                    1 -> Color(0xFF2DD4BF)
                    2 -> Color(0xFF38BDF8)
                    else -> Color(0xFFA78BFA)
                }
                val a = ((0.17f - band * 0.02f) * capped * audioLift).coerceIn(0f, 0.25f)
                path.rewind()
                path.moveTo(0f, bandY)
                var x = 0f
                val step = (w / 16f).coerceAtLeast(14f)
                while (x <= w + step) {
                    val u = x / w.coerceAtLeast(1f)
                    val wave = sin(u * 4.5f + t * (0.55f + band * 0.18f) + band * 1.7f) * 26.dp.toPx() +
                        cos(u * 7.2f - t * 0.42f) * 12.dp.toPx()
                    path.lineTo(x, bandY + wave)
                    x += step
                }
                x = w
                while (x >= -step) {
                    val u = x / w.coerceAtLeast(1f)
                    val wave = sin(u * 4.5f + t * (0.55f + band * 0.18f) + band * 1.7f) * 26.dp.toPx() +
                        cos(u * 7.2f - t * 0.42f) * 12.dp.toPx()
                    path.lineTo(x, bandY + wave - bandH)
                    x -= step
                }
                path.close()
                drawPath(
                    path,
                    Brush.verticalGradient(listOf(Color.Transparent, colA.copy(alpha = a), Color.Transparent), bandY - bandH, bandY + 32.dp.toPx()),
                    blendMode = BlendMode.Screen,
                )
            }
            for (i in 0 until 24) {
                val sx = ((i * 0.618f) % 1f) * w
                val sy = (((i * 0.382f) % 0.48f) + 0.04f) * h
                val tw = 0.4f + 0.6f * ((sin(t * 2.1f + i) + 1f) * 0.5f)
                drawCircle(Color(0xFFA7F3D0).copy(alpha = (tw * 0.52f * capped).coerceAtMost(0.60f)), 1.4.dp.toPx(), Offset(sx, sy), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.SPACE -> {
            drawCircle(Brush.radialGradient(listOf(Color(0xFF9333EA).copy(alpha = (0.20f * capped).coerceAtMost(0.28f)), Color.Transparent), Offset(w * 0.28f, h * 0.30f), w * 0.66f), w * 0.66f, Offset(w * 0.28f, h * 0.30f), blendMode = BlendMode.Screen)
            drawCircle(Brush.radialGradient(listOf(Color(0xFF06B6D4).copy(alpha = (0.16f * capped).coerceAtMost(0.24f)), Color.Transparent), Offset(w * 0.78f, h * 0.52f), w * 0.58f), w * 0.58f, Offset(w * 0.78f, h * 0.52f), blendMode = BlendMode.Screen)
            val px = w * 0.80f
            val py = h * 0.16f
            val pr = 15.dp.toPx()
            drawCircle(Brush.linearGradient(listOf(Color(0xFFC084FC).copy(alpha = 0.34f * capped), Color(0xFF38BDF8).copy(alpha = 0.14f * capped)), Offset(px - pr, py - pr), Offset(px + pr, py + pr)), pr, Offset(px, py), blendMode = BlendMode.Screen)
            rotate(-24f, pivot = Offset(px, py)) {
                drawOval(
                    color = Color(0xFFE9D5FF).copy(alpha = (0.36f * capped).coerceAtMost(0.42f)),
                    topLeft = Offset(px - pr * 1.9f, py - pr * 0.42f),
                    size = Size(pr * 3.8f, pr * 0.84f),
                    style = Stroke(width = 1.6.dp.toPx()),
                    blendMode = BlendMode.Screen,
                )
            }
            for (i in 0 until 36) {
                val p = particles[i]
                val col = when (i % 4) {
                    0 -> Color(0xFFE879F9)
                    1 -> Color(0xFF38BDF8)
                    2 -> Color(0xFFA78BFA)
                    else -> Color(0xFFFDF4FF)
                }
                val tw = 0.45f + 0.55f * ((sin(t * 2.3f + p.phase) + 1f) * 0.5f)
                val a = (tw * 0.62f * capped).coerceIn(0f, 0.68f)
                drawCircle(col.copy(alpha = a), (1.1f + p.size * 0.9f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.MOONLIGHT -> {
            val mx = w * 0.78f
            val my = h * 0.16f
            val mr = 24.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(Color(0xFFE0E7FF).copy(alpha = (0.30f * capped).coerceAtMost(0.38f)), Color(0xFF6366F1).copy(alpha = (0.12f * capped).coerceAtMost(0.18f)), Color.Transparent), Offset(mx, my), mr * 5.2f), mr * 5.2f, Offset(mx, my), blendMode = BlendMode.Screen)
            drawCircle(Color(0xFFF8FAFC).copy(alpha = (0.58f * capped).coerceAtMost(0.64f)), mr, Offset(mx, my), blendMode = BlendMode.Screen)
            for (c in 0 until 4) {
                val cx = (((c * 0.35f) + t * 0.015f) % 1.3f - 0.15f) * w
                val cy = h * (0.14f + c * 0.08f)
                drawCircle(Brush.radialGradient(listOf(Color(0xFFCBD5E1).copy(alpha = (0.12f * capped).coerceAtMost(0.18f)), Color.Transparent), Offset(cx, cy), 68.dp.toPx()), 68.dp.toPx(), Offset(cx, cy), blendMode = BlendMode.Screen)
            }
            for (i in 0 until 26) {
                val p = particles[i]
                drawCircle(Color(0xFFE2E8F0).copy(alpha = (0.36f * p.depth * capped).coerceIn(0f, 0.52f)), (1.2f + p.size * 1.1f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.DAWN -> {
            drawRect(
                Brush.verticalGradient(
                    0.00f to Color(0xFF312E81).copy(alpha = (0.14f * capped).coerceAtMost(0.20f)),
                    0.46f to Color(0xFFF472B6).copy(alpha = (0.14f * capped).coerceAtMost(0.20f)),
                    0.82f to Color(0xFFFDBA74).copy(alpha = (0.18f * capped).coerceAtMost(0.24f)),
                    1.00f to Color(0xFFFEF08A).copy(alpha = (0.14f * capped).coerceAtMost(0.20f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 26) {
                val p = particles[i]
                val a = (0.36f * p.depth * capped).coerceIn(0f, 0.52f)
                val col = if (i % 2 == 0) Color(0xFFFDE68A) else Color(0xFFFBCFE8)
                drawFourPointStar(p.x * w, p.y * h, (3.2f + p.size * 2f).dp.toPx(), col.copy(alpha = a), path)
            }
        }

        MoodEffectTheme.NOSTALGIA -> {
            drawCircle(
                Brush.radialGradient(listOf(Color(0xFFF59E0B).copy(alpha = (0.20f * capped).coerceAtMost(0.28f)), Color(0xFFEA580C).copy(alpha = (0.09f * capped).coerceAtMost(0.14f)), Color.Transparent), Offset(0f, h * 0.45f), w * 0.74f),
                w * 0.74f, Offset(0f, h * 0.45f), blendMode = BlendMode.Screen,
            )
            for (s in 0 until 4) {
                val jitter = ((sin(t * 9.0f + s * 3.1f) + 1f) * 0.5f)
                if (jitter > 0.62f) {
                    val sx = (((s * 0.29f) + floor((t * 4f).toDouble()).toFloat() * 0.17f) % 0.92f + 0.04f) * w
                    drawLine(Color(0xFFFDE68A).copy(alpha = (0.18f * capped).coerceAtMost(0.24f)), Offset(sx, 0f), Offset(sx, h), strokeWidth = 0.85.dp.toPx(), blendMode = BlendMode.Screen)
                }
            }
            for (i in 0 until 24) {
                val p = particles[i]
                val col = if (i % 2 == 0) Color(0xFFFCD34D) else Color(0xFFFED7AA)
                drawCircle(col.copy(alpha = (0.28f * p.depth * capped).coerceIn(0f, 0.44f)), (1.5f + p.size * 1.8f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.CYBER -> {
            for (i in 0 until 32) {
                val p = particles[i]
                val col = if (i % 3 == 0) Color(0xFF00F5D4) else Color(0xFF22D3EE)
                val cx = (((i * 0.618f) % 0.94f) + 0.03f) * w
                val cy = p.y * h
                val len = (14f + 18f * p.depth).dp.toPx()
                val a = ((0.24f + 0.30f * p.depth) * capped).coerceIn(0f, 0.54f)
                drawLine(Brush.verticalGradient(listOf(Color.Transparent, col.copy(alpha = a)), cy - len, cy), Offset(cx, cy - len), Offset(cx, cy), strokeWidth = 2.0.dp.toPx(), blendMode = BlendMode.Screen)
                drawCircle(Color.White.copy(alpha = a), 1.4.dp.toPx(), Offset(cx, cy), blendMode = BlendMode.Screen)
            }
            val glitchGate = ((sin(t * 6.3f) + sin(t * 14.7f)) * 0.5f)
            if (glitchGate > 0.65f || bassBounce > 0.72f) {
                val gy = ((t * 0.73f) % 0.85f + 0.07f) * h
                drawLine(Color(0xFF00F5D4).copy(alpha = (0.28f * capped).coerceAtMost(0.36f)), Offset(0f, gy), Offset(w, gy), strokeWidth = 2.5.dp.toPx(), blendMode = BlendMode.Screen)
                drawLine(Color(0xFFF43F5E).copy(alpha = (0.20f * capped).coerceAtMost(0.28f)), Offset(w * 0.1f, gy + 5.dp.toPx()), Offset(w * 0.88f, gy + 5.dp.toPx()), strokeWidth = 1.4.dp.toPx(), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.CLUB -> {
            val angleA = sin(t * 1.6f) * 0.38f + 0.35f
            val angleB = -sin(t * 1.45f + 1.1f) * 0.38f - 0.35f
            val beamColA = Color(0xFFEC4899).copy(alpha = ((0.16f + bassBounce * 0.12f) * capped).coerceAtMost(0.28f))
            val beamColB = Color(0xFF06B6D4).copy(alpha = ((0.16f + bassBounce * 0.12f) * capped).coerceAtMost(0.28f))
            drawLine(Brush.linearGradient(listOf(beamColA, Color.Transparent), Offset(w * 0.15f, 0f), Offset(w * 0.15f + sin(angleA) * h * 0.75f, h * 0.75f)), Offset(w * 0.15f, 0f), Offset(w * 0.15f + sin(angleA) * h * 0.75f, h * 0.75f), strokeWidth = 46.dp.toPx(), blendMode = BlendMode.Screen)
            drawLine(Brush.linearGradient(listOf(beamColB, Color.Transparent), Offset(w * 0.85f, 0f), Offset(w * 0.85f + sin(angleB) * h * 0.75f, h * 0.75f)), Offset(w * 0.85f, 0f), Offset(w * 0.85f + sin(angleB) * h * 0.75f, h * 0.75f), strokeWidth = 46.dp.toPx(), blendMode = BlendMode.Screen)
            for (i in 0 until 28) {
                val p = particles[i]
                val glint = 0.35f + 0.65f * ((sin(t * 5.2f + p.phase) + 1f) * 0.5f)
                val col = when (i % 3) {
                    0 -> Color(0xFFF472B6)
                    1 -> Color(0xFF38BDF8)
                    else -> Color(0xFFFDE047)
                }
                drawFourPointStar(p.x * w, p.y * h, (3.2f + p.size * 2.2f).dp.toPx() * glint, col.copy(alpha = (glint * 0.64f * capped).coerceAtMost(0.68f)), path)
            }
        }

        MoodEffectTheme.ROSE -> {
            drawCircle(Brush.radialGradient(listOf(Color(0xFFBE123C).copy(alpha = (0.18f * capped).coerceAtMost(0.26f)), Color.Transparent), Offset(w * 0.5f, h * 0.42f), w * 0.82f), w * 0.82f, Offset(w * 0.5f, h * 0.42f), blendMode = BlendMode.Screen)
            for (i in 0 until 28) {
                val p = particles[i]
                val col = if (i % 2 == 0) Color(0xFFF43F5E) else Color(0xFFFB7185)
                drawRosePetal(p.x * w, p.y * h, (5.5f + p.size * 3.8f).dp.toPx(), p.rotDeg, col.copy(alpha = ((0.38f + 0.32f * p.depth) * capped).coerceIn(0f, 0.70f)), path)
            }
        }

        MoodEffectTheme.DESERT -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFFF59E0B).copy(alpha = (0.10f * capped).coerceAtMost(0.16f)),
                    0.6f to Color.Transparent,
                    1.0f to Color(0xFFEA580C).copy(alpha = (0.18f * capped).coerceAtMost(0.24f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (d in 0..1) {
                val baseY = h * (0.83f + d * 0.06f)
                path.rewind()
                path.moveTo(0f, h)
                path.lineTo(0f, baseY)
                path.cubicTo(w * 0.30f, baseY - 24.dp.toPx(), w * 0.66f, baseY + 18.dp.toPx(), w, baseY - 8.dp.toPx())
                path.lineTo(w, h); path.close()
                drawPath(path, Color(0xFFD97706).copy(alpha = ((0.14f - d * 0.03f) * capped).coerceAtMost(0.20f)), blendMode = BlendMode.Screen)
            }
            for (i in 0 until 34) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val streak = (10f + p.size * 12f).dp.toPx()
                val a = ((0.22f + 0.24f * p.depth) * capped).coerceIn(0f, 0.46f)
                drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFFFDE68A).copy(alpha = a)), cx - streak, cx), Offset(cx - streak, cy), Offset(cx, cy), (1.1f + p.size * 0.5f).dp.toPx(), cap = StrokeCap.Round, blendMode = BlendMode.Screen)
            }
        }

        // ---- 신규 14종 분위기 이펙트 ----
        MoodEffectTheme.LANTERN -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFF92400E).copy(alpha = (0.12f * capped).coerceAtMost(0.18f)),
                    0.55f to Color.Transparent,
                    1.0f to Color(0xFFF59E0B).copy(alpha = (0.18f * capped).coerceAtMost(0.26f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 22) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val lw = (8.0f + p.size * 7.5f * p.depth).dp.toPx()
                val a = ((0.36f + 0.36f * p.depth) * capped).coerceIn(0f, 0.74f)
                drawSkyLantern(cx, cy, lw, p.rotDeg * 0.06f, a, path)
            }
            for (i in 22 until 42) {
                val p = particles[i]
                val flicker = 0.5f + 0.5f * sin(t * 5.2f + p.phase)
                drawCircle(Color(0xFFFEF08A).copy(alpha = (flicker * 0.45f * capped).coerceIn(0f, 0.55f)), (1.1f + p.size * 0.9f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.BUTTERFLY -> {
            drawCircle(
                Brush.radialGradient(listOf(Color(0xFF6366F1).copy(alpha = (0.16f * capped).coerceAtMost(0.24f)), Color.Transparent), Offset(w * 0.3f, h * 0.3f), w * 0.78f),
                w * 0.78f, Offset(w * 0.3f, h * 0.3f), blendMode = BlendMode.Screen,
            )
            for (i in 0 until 18) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val flap = 0.35f + 0.65f * kotlin.math.abs(sin(t * 7.8f + p.phase))
                val sz = (6.8f + p.size * 4.8f).dp.toPx()
                val col = when (i % 3) {
                    0 -> Color(0xFF60A5FA)
                    1 -> Color(0xFFC084FC)
                    else -> Color(0xFF38BDF8)
                }
                val a = ((0.38f + 0.34f * p.depth) * capped).coerceIn(0f, 0.72f)
                drawFlutteringButterfly(cx, cy, sz, flap, p.rotDeg * 0.14f, col.copy(alpha = a), path)
            }
            for (i in 18 until 40) {
                val p = particles[i]
                drawCircle(Color(0xFFE0E7FF).copy(alpha = (0.30f * p.depth * capped).coerceIn(0f, 0.42f)), (1.2f + p.size).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.GOLD_LUXURY -> {
            drawRect(
                Brush.radialGradient(
                    0.0f to Color(0xFFFBBF24).copy(alpha = (0.16f * capped * audioLift).coerceAtMost(0.26f)),
                    0.65f to Color(0xFFB45309).copy(alpha = (0.10f * capped).coerceAtMost(0.16f)),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.5f, h * 0.35f),
                    radius = h * 0.75f,
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 36) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val tw = 0.4f + 0.6f * ((sin(t * 4.2f + p.phase) + 1f) * 0.5f)
                val a = (tw * (0.42f + 0.30f * p.depth) * capped).coerceIn(0f, 0.74f)
                val col = if (i % 3 == 0) Color(0xFFFEF3C7) else Color(0xFFFBBF24)
                if (i % 4 == 0) {
                    drawDiamondFacet(cx, cy, (4.8f + p.size * 3.0f).dp.toPx(), p.rotDeg * 0.25f, col.copy(alpha = a), path)
                } else if (i % 4 == 1) {
                    drawFourPointStar(cx, cy, (4.5f + p.size * 2.5f).dp.toPx() * tw, Color.White.copy(alpha = a), path)
                } else {
                    drawCircle(col.copy(alpha = a * 0.8f), (1.3f + p.size * 1.4f).dp.toPx(), Offset(cx, cy), blendMode = BlendMode.Screen)
                }
            }
        }

        MoodEffectTheme.RAINBOW -> {
            val rainbowCols = listOf(
                Color(0xFFF43F5E), Color(0xFFF97316), Color(0xFFFACC15),
                Color(0xFF4ADE80), Color(0xFF38BDF8), Color(0xFFA855F7),
            )
            // 상단 하늘을 부드럽게 가로지르는 무지개 아치 스펙트럼
            val archR = w * 0.85f
            val archCenter = Offset(w * 0.5f, h * 0.42f)
            for (idx in rainbowCols.indices) {
                val r = archR - idx * 8.dp.toPx()
                val a = (0.09f * capped * audioLift).coerceIn(0f, 0.16f)
                drawCircle(rainbowCols[idx].copy(alpha = a), r, archCenter, style = Stroke(8.dp.toPx()), blendMode = BlendMode.Screen)
            }
            for (i in 0 until 32) {
                val p = particles[i]
                val col = rainbowCols[i % rainbowCols.size]
                val a = ((0.26f + 0.26f * p.depth) * capped).coerceIn(0f, 0.56f)
                drawCircle(col.copy(alpha = a * 0.45f), (3.5f + p.size * 3.5f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
                drawFourPointStar(p.x * w, p.y * h, (3.2f + p.size * 1.5f).dp.toPx(), Color.White.copy(alpha = a * 0.8f), path)
            }
        }

        MoodEffectTheme.BLOOD_MOON -> {
            val mx = w * 0.78f
            val my = h * 0.17f
            val mr = 25.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(Color(0xFFDC2626).copy(alpha = (0.34f * capped).coerceAtMost(0.42f)), Color(0xFF7F1D1D).copy(alpha = (0.14f * capped).coerceAtMost(0.20f)), Color.Transparent), Offset(mx, my), mr * 5.2f), mr * 5.2f, Offset(mx, my), blendMode = BlendMode.Screen)
            drawCircle(Color(0xFFEF4444).copy(alpha = (0.58f * capped).coerceAtMost(0.66f)), mr, Offset(mx, my), blendMode = BlendMode.Screen)
            drawCircle(Color(0xFF18080D).copy(alpha = (0.72f * capped).coerceAtMost(0.80f)), mr * 0.82f, Offset(mx - mr * 0.16f, my - mr * 0.08f))
            for (i in 0 until 30) {
                val p = particles[i]
                val col = if (i % 2 == 0) Color(0xFFEF4444) else Color(0xFFFB7185)
                val fl = 0.5f + 0.5f * sin(t * 4.0f + p.phase)
                drawCircle(col.copy(alpha = (fl * 0.54f * capped).coerceIn(0f, 0.62f)), (1.4f + p.size * 1.6f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.CLOUD_SKY -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFF0284C7).copy(alpha = (0.18f * capped).coerceAtMost(0.24f)),
                    0.55f to Color(0xFF38BDF8).copy(alpha = (0.10f * capped).coerceAtMost(0.16f)),
                    1.0f to Color.Transparent,
                ),
                blendMode = BlendMode.Screen,
            )
            // 떠다니는 뭉게구름 실루엣
            for (c in 0 until 9) {
                val cx = (((c * 0.43f) + t * 0.015f) % 1.30f - 0.15f) * w
                val cy = h * (0.12f + (c % 4) * 0.16f)
                val r = (48f + (c % 3) * 26f).dp.toPx()
                drawCircle(Brush.radialGradient(listOf(Color(0xFFE0F2FE).copy(alpha = (0.16f * capped).coerceAtMost(0.22f)), Color.Transparent), Offset(cx, cy), r), r, Offset(cx, cy), blendMode = BlendMode.Screen)
            }
            // 하늘 위 비행운(Contrail)
            val ct = (t * 0.10f) % 1f
            val ax = ct * w * 1.1f
            val ay = h * (0.28f - ct * 0.16f)
            drawLine(
                Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = (0.36f * capped).coerceAtMost(0.44f))), Offset(ax - 88.dp.toPx(), ay + 14.dp.toPx()), Offset(ax, ay)),
                Offset(ax - 88.dp.toPx(), ay + 14.dp.toPx()), Offset(ax, ay), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round, blendMode = BlendMode.Screen,
            )
        }

        MoodEffectTheme.COFFEE_CAFE -> {
            drawCircle(Brush.radialGradient(listOf(Color(0xFFD97706).copy(alpha = (0.20f * capped).coerceAtMost(0.28f)), Color.Transparent), Offset(w * 0.5f, h * 0.78f), w * 0.85f), w * 0.85f, Offset(w * 0.5f, h * 0.78f), blendMode = BlendMode.Screen)
            // 아련하게 피어오르는 커피 스팀 곡선 + 따뜻한 텅스텐 보케
            for (s in 0 until 4) {
                val bx = w * (0.22f + s * 0.18f)
                val by = h * 0.82f
                path.rewind()
                path.moveTo(bx, by)
                for (seg in 1..6) {
                    val sy = by - seg * 22.dp.toPx()
                    val sx = bx + sin(t * 1.4f + seg * 0.8f + s) * 14.dp.toPx()
                    path.lineTo(sx, sy)
                }
                drawPath(path, Color(0xFFFDE68A).copy(alpha = (0.14f * capped).coerceAtMost(0.20f)), style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round), blendMode = BlendMode.Screen)
            }
            for (i in 0 until 24) {
                val p = particles[i]
                drawCircle(Color(0xFFFCD34D).copy(alpha = (0.20f * p.depth * capped).coerceIn(0f, 0.34f)), (2.0f + p.size * 2.2f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.MIDNIGHT_DRIVE -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.65f to Color(0xFFF59E0B).copy(alpha = (0.10f * capped).coerceAtMost(0.16f)),
                    1.0f to Color(0xFFEF4444).copy(alpha = (0.14f * capped).coerceAtMost(0.22f)),
                ),
                blendMode = BlendMode.Screen,
            )
            // 새벽 도로 가로등 불빛 & 차선 스쳐가는 모션 블러 스트리크
            for (i in 0 until 28) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val streak = (28f + 34f * p.depth).dp.toPx()
                val col = when (i % 3) {
                    0 -> Color(0xFFFBBF24) // 가로등 앰버
                    1 -> Color(0xFFEF4444) // 테일램프 레드
                    else -> Color(0xFFE0F2FE) // 헤드라이트 화이트
                }
                val a = ((0.22f + 0.28f * p.depth) * capped).coerceIn(0f, 0.56f)
                drawLine(Brush.horizontalGradient(listOf(Color.Transparent, col.copy(alpha = a)), cx - streak, cx), Offset(cx - streak, cy), Offset(cx, cy), (1.4f + p.size * 1.1f).dp.toPx(), cap = StrokeCap.Round, blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.ANIME_MAGIC -> {
            // 은은하게 회전하는 기하학 마법진 (배경 상단에 낮은 투명도로 배치) + 마나 별빛
            val mc = Offset(w * 0.5f, h * 0.34f)
            val mr = min(w, h) * 0.38f
            val ma = (0.14f * capped * audioLift).coerceIn(0f, 0.22f)
            val runeCol = Color(0xFFC084FC).copy(alpha = ma)
            val manaCol = Color(0xFF22D3EE).copy(alpha = ma)
            drawCircle(runeCol, mr, mc, style = Stroke(1.3.dp.toPx()), blendMode = BlendMode.Screen)
            drawCircle(manaCol, mr * 0.86f, mc, style = Stroke(1.0.dp.toPx()), blendMode = BlendMode.Screen)
            rotate((t * 14f) % 360f, pivot = mc) {
                for (tri in 0..1) {
                    path.rewind()
                    for (v in 0..2) {
                        val a = (v * 120f + tri * 60f) * (PI.toFloat() / 180f)
                        val vx = mc.x + cos(a) * mr * 0.86f
                        val vy = mc.y + sin(a) * mr * 0.86f
                        if (v == 0) path.moveTo(vx, vy) else path.lineTo(vx, vy)
                    }
                    path.close()
                    drawPath(path, runeCol, style = Stroke(1.1.dp.toPx(), join = StrokeJoin.Round), blendMode = BlendMode.Screen)
                }
            }
            for (i in 0 until 26) {
                val p = particles[i]
                val col = if (i % 2 == 0) Color(0xFFC084FC) else Color(0xFF22D3EE)
                drawFourPointStar(p.x * w, p.y * h, (3.4f + p.size * 2.2f).dp.toPx(), col.copy(alpha = (0.48f * p.depth * capped).coerceIn(0f, 0.62f)), path)
            }
        }

        MoodEffectTheme.CHERRY_WINE -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFF881337).copy(alpha = (0.16f * capped).coerceAtMost(0.24f)),
                    0.6f to Color.Transparent,
                    1.0f to Color(0xFFFCD34D).copy(alpha = (0.10f * capped).coerceAtMost(0.16f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (i in 0 until 28) {
                val p = particles[i]
                val cx = p.x * w
                val cy = p.y * h
                val col = if (i % 3 == 0) Color(0xFFFCD34D) else Color(0xFFFB7185)
                val r = (1.6f + p.size * 1.6f).dp.toPx()
                val a = ((0.30f + 0.28f * p.depth) * capped).coerceIn(0f, 0.56f)
                drawCircle(col.copy(alpha = a), r, Offset(cx, cy), style = Stroke(1.1.dp.toPx()), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.WATER_RIPPLE -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.55f to Color(0xFF0D9488).copy(alpha = (0.12f * capped).coerceAtMost(0.18f)),
                    1.0f to Color(0xFF0284C7).copy(alpha = (0.16f * capped).coerceAtMost(0.22f)),
                ),
                blendMode = BlendMode.Screen,
            )
            for (r in 0 until 6) {
                val phase = (t * 0.34f + r * 0.17f) % 1f
                val seed = floor((t * 0.34f + r * 0.17f).toDouble()).toFloat()
                val rx = w * (0.14f + ((r * 0.23f + seed * 0.31f) % 0.72f))
                val ry = h * (0.26f + ((r * 0.19f + seed * 0.27f) % 0.60f))
                val rad = (8f + phase * 44f).dp.toPx()
                val alpha = ((1f - phase) * (1f - phase) * 0.34f * capped).coerceIn(0f, 0.38f)
                drawCircle(Color(0xFF5EEAD4).copy(alpha = alpha), rad, Offset(rx, ry), style = Stroke(1.2.dp.toPx()), blendMode = BlendMode.Screen)
                drawCircle(Color(0xFFBAE6FD).copy(alpha = alpha * 0.65f), rad * 0.62f, Offset(rx, ry), style = Stroke(0.9.dp.toPx()), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.UNDERWATER -> {
            drawRect(
                Brush.verticalGradient(
                    0.0f to Color(0xFF0369A1).copy(alpha = (0.18f * capped).coerceAtMost(0.26f)),
                    0.5f to Color.Transparent,
                    1.0f to Color(0xFF0C4A6E).copy(alpha = (0.18f * capped).coerceAtMost(0.26f)),
                ),
                blendMode = BlendMode.Screen,
            )
            // 부유하는 발광 해파리 5마리 + 상승 기포
            for (j in 0 until 5) {
                val p = particles[j]
                val cx = p.x * w
                val cy = p.y * h
                val pulse = sin(t * 2.6f + p.phase)
                val sz = (9f + p.size * 5.5f).dp.toPx()
                val col = if (j % 2 == 0) Color(0xFF38BDF8) else Color(0xFFA78BFA)
                val a = (0.36f * capped).coerceIn(0f, 0.44f)
                drawJellyfish(cx, cy, sz, pulse, col.copy(alpha = a), path)
            }
            for (i in 5 until 30) {
                val p = particles[i]
                drawCircle(Color(0xFFBAE6FD).copy(alpha = (0.30f * p.depth * capped).coerceIn(0f, 0.44f)), (1.2f + p.size * 1.4f).dp.toPx(), Offset(p.x * w, p.y * h), style = Stroke(1.0.dp.toPx()), blendMode = BlendMode.Screen)
            }
        }

        MoodEffectTheme.SUNFLOWER -> {
            drawCircle(Brush.radialGradient(listOf(Color(0xFFFDE047).copy(alpha = (0.20f * capped).coerceAtMost(0.28f)), Color(0xFF84CC16).copy(alpha = (0.08f * capped).coerceAtMost(0.14f)), Color.Transparent), Offset(w * 0.80f, h * 0.14f), w * 0.78f), w * 0.78f, Offset(w * 0.80f, h * 0.14f), blendMode = BlendMode.Screen)
            for (i in 0 until 30) {
                val p = particles[i]
                val col = when (i % 3) {
                    0 -> Color(0xFFFACC15)
                    1 -> Color(0xFFFDE047)
                    else -> Color(0xFFBEF264)
                }
                val a = ((0.34f + 0.30f * p.depth) * capped).coerceIn(0f, 0.64f)
                if (i % 3 == 2) drawCircle(col.copy(alpha = a), (1.5f + p.size * 1.2f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
                else drawOrganicLeaf(p.x * w, p.y * h, (4.8f + p.size * 3.0f).dp.toPx(), p.rotDeg, col.copy(alpha = a), path)
            }
        }

        MoodEffectTheme.SNOWY_NIGHT -> {
            // 성탄절 느낌의 따뜻한 금·빨강·초록 하단 보케 불빛 + 6각 결정 눈송이
            for (b in 0 until 12) {
                val bx = ((b * 0.618f + 0.08f) % 0.92f + 0.04f) * w
                val by = (0.68f + ((b * 0.382f) % 0.28f)) * h
                val tw = 0.45f + 0.55f * ((sin(t * 2.4f + b * 1.3f) + 1f) * 0.5f)
                val col = when (b % 3) {
                    0 -> Color(0xFFF59E0B)
                    1 -> Color(0xFFEF4444)
                    else -> Color(0xFF22C55E)
                }
                drawCircle(col.copy(alpha = (tw * 0.18f * capped).coerceIn(0f, 0.24f)), (9f + (b % 4) * 4f).dp.toPx(), Offset(bx, by), blendMode = BlendMode.Screen)
            }
            for (i in 0 until 38) {
                val p = particles[i]
                val a = ((0.26f + 0.34f * p.depth) * capped).coerceIn(0f, 0.66f)
                if (i % 4 == 0) drawSnowflakeCrystal(p.x * w, p.y * h, (4.2f + p.size * 3.0f).dp.toPx(), p.rotDeg, Color.White.copy(alpha = a), path)
                else drawCircle(Color(0xFFFDE68A).copy(alpha = a * 0.78f), (1.3f + p.size * 1.6f).dp.toPx(), Offset(p.x * w, p.y * h), blendMode = BlendMode.Screen)
            }
        }
    }

    if (accentColor != Color.Unspecified) {
        drawMoodCoverAccentPoints(particles, path, t, capped, rms, midHigh, accentColor)
    }
    if (glassOptics > 0.05f) {
        drawMoodLiquidGlassCaustics(theme, particles, path, t, capped, rms, midHigh, accentColor, glassOptics, crystalBoost)
    }
}

private fun DrawScope.drawMoodLiquidGlassCaustics(
    theme: MoodEffectTheme,
    particles: Array<MoodParticle>,
    path: Path,
    t: Float,
    capped: Float,
    rms: Float,
    midHigh: Float,
    accentColor: Color,
    glassOptics: Float,
    crystalBoost: Float,
) {
    val w = size.width
    val h = size.height
    val crystalOn = crystalBoost > 0.05f
    val sheenAlpha = ((if (crystalOn) 0.048f else 0.032f) + rms * 0.020f) * capped * glassOptics
    val sheenCap = sheenAlpha.coerceIn(0f, if (crystalOn) 0.095f else 0.065f)
    if (sheenCap > 0.004f) {
        drawRect(
            Brush.verticalGradient(
                0.0f to (if (crystalOn) Color(0xFFE0F2FE) else Color.White).copy(alpha = sheenCap),
                0.22f to Color.Transparent,
            ),
            blendMode = BlendMode.Screen,
        )
    }
    if (crystalOn) {
        val tintCrystal = if (accentColor != Color.Unspecified) lerp(Color(0xFF99F6FF), accentColor, 0.25f) else Color(0xFF99F6FF)
        for (k in 0 until 6) {
            val p = particles[(k * 13 + 7) % particles.size]
            val tw = 0.25f + 0.75f * ((sin(t * 3.1f + p.phase) + 1f) * 0.5f)
            val a = ((0.14f + midHigh * 0.16f) * tw * capped * crystalBoost).coerceIn(0f, 0.34f)
            if (a <= 0.014f) continue
            val px = p.x * w
            val py = p.y * h
            val arm = (4.0f + p.size * 2.2f).dp.toPx()
            val inner = arm * 0.22f
            path.rewind()
            path.moveTo(px, py - arm); path.lineTo(px + inner, py - inner)
            path.lineTo(px + arm, py); path.lineTo(px + inner, py + inner)
            path.lineTo(px, py + arm); path.lineTo(px - inner, py + inner)
            path.lineTo(px - arm, py); path.lineTo(px - inner, py - inner)
            path.close()
            drawCircle(tintCrystal.copy(alpha = a * 0.28f), radius = arm * 1.45f, center = Offset(px, py), blendMode = BlendMode.Screen)
            drawPath(path, Color.White.copy(alpha = a * 0.90f), blendMode = BlendMode.Screen)
        }
    }
    val hasDropletOptics = when (theme) {
        MoodEffectTheme.RAIN,
        MoodEffectTheme.STORM,
        MoodEffectTheme.OCEAN,
        MoodEffectTheme.WATER_RIPPLE,
        MoodEffectTheme.UNDERWATER,
        MoodEffectTheme.SNOW,
        MoodEffectTheme.WINTER,
        MoodEffectTheme.SNOWY_NIGHT,
        MoodEffectTheme.AURORA,
        MoodEffectTheme.NIGHT_SKY,
        MoodEffectTheme.CHERRY_WINE,
        MoodEffectTheme.DREAM,
        MoodEffectTheme.MOONLIGHT,
        MoodEffectTheme.RAINBOW,
        MoodEffectTheme.CLOUD_SKY -> true
        else -> false
    }
    if (!hasDropletOptics) return

    val tintBase = if (accentColor != Color.Unspecified) lerp(Color.White, accentColor, 0.22f) else Color.White
    for (k in 0 until 8) {
        val p = particles[(k * 11 + 5) % particles.size]
        val tw = 0.30f + 0.70f * ((sin(t * 2.6f + p.phase) + 1f) * 0.5f)
        val a = ((0.16f + midHigh * 0.14f) * tw * capped * glassOptics).coerceIn(0f, 0.28f)
        if (a <= 0.012f) continue
        val px = p.x * w
        val py = p.y * h
        val r = (1.6f + p.size * 1.4f).dp.toPx()
        drawCircle(
            tintBase.copy(alpha = a * 0.32f),
            radius = r * 2.2f,
            center = Offset(px, py),
            blendMode = BlendMode.Screen,
        )
        drawCircle(
            Color.White.copy(alpha = a * 0.85f),
            radius = r * 0.52f,
            center = Offset(px - r * 0.22f, py - r * 0.22f),
            blendMode = BlendMode.Screen,
        )
    }
}

private fun DrawScope.drawMoodCoverAccentPoints(
    particles: Array<MoodParticle>,
    path: Path,
    t: Float,
    capped: Float,
    rms: Float,
    midHigh: Float,
    accentColor: Color,
) {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.verticalGradient(
            0f to accentColor.copy(alpha = ((0.045f + rms * 0.035f) * capped).coerceIn(0f, 0.11f)),
            0.24f to Color.Transparent,
        ),
        blendMode = BlendMode.Screen,
    )
    val pointCol = lerp(accentColor, Color.White, 0.24f)
    for (k in 0 until 10) {
        val p = particles[(k * 7 + 3) % particles.size]
        val tw = 0.25f + 0.75f * ((sin(t * 3.0f + p.phase) + 1f) * 0.5f)
        val a = ((0.20f + midHigh * 0.18f) * tw * capped).coerceIn(0f, 0.46f)
        val px = p.x * w
        val py = p.y * h
        if (k % 3 == 0) {
            drawFourPointStar(px, py, (3.2f + p.size * 2.2f).dp.toPx() * tw, pointCol.copy(alpha = a), path)
        } else {
            val r = (1.3f + p.size * 1.4f).dp.toPx()
            drawCircle(accentColor.copy(alpha = a * 0.34f), r * 2.1f, Offset(px, py), blendMode = BlendMode.Screen)
            drawCircle(pointCol.copy(alpha = a * 0.85f), r, Offset(px, py), blendMode = BlendMode.Screen)
        }
    }
}

// ---------------------------------------------------------------------------- 베이스 모드 전용 3D 원근 워프 이펙트 (42종, 중심 팝업 링 제거)
// 베이스 모드의 흰색 다가오는 빛을 100% 대체해 분위기 테마별 전용 3D 원근 워프만 자연스럽게 렌더링합니다.

internal fun DrawScope.drawMoodBassWarpTheme(
    theme: MoodEffectTheme,
    warpParticles: Array<MoodWarpParticle>,
    path: Path,
    t: Float,
    vis: Float,
    bassWeight: Float,
    bassBounce: Float,
    @Suppress("UNUSED_PARAMETER") kickImpulse: Float,
    speedMul: Float,
    originX: Float,
    originY: Float,
    accentColor: Color = Color.Unspecified,
) {
    val bw = (vis * bassWeight).coerceIn(0f, 1.35f)
    if (bw <= 0.01f) return
    val maxReach = kotlin.math.hypot(size.width.toDouble(), size.height.toDouble()).toFloat() * 0.72f
    val streakBoost = (0.55f + bassBounce * 1.45f) * speedMul.pow(0.75f)
    val rainbowCols = arrayOf(
        Color(0xFFF43F5E), Color(0xFFF97316), Color(0xFFFACC15),
        Color(0xFF4ADE80), Color(0xFF38BDF8), Color(0xFFA855F7),
    )

    for (i in warpParticles.indices) {
        val wp = warpParticles[i]
        val z = wp.z
        if (z <= 0.05f || z >= 1.0f) continue

        val dirX = cos(wp.angle)
        val dirY = sin(wp.angle)
        val rNow = (wp.radialSpread / z) * maxReach * 0.13f
        val zTrail = (wp.prevZ + (wp.prevZ - z) * streakBoost).coerceAtMost(1.0f)
        val rPrev = (wp.radialSpread / zTrail) * maxReach * 0.13f

        val nx = originX + dirX * rNow
        val ny = originY + dirY * rNow
        val px = originX + dirX * rPrev
        val py = originY + dirY * rPrev

        if (px < -56f && nx < -56f) continue
        if (px > size.width + 56f && nx > size.width + 56f) continue
        if (py < -56f && ny < -56f) continue
        if (py > size.height + 56f && ny > size.height + 56f) continue

        val fadeIn = ((1f - z) / 0.24f).coerceIn(0f, 1f)
        val depthBoost = (1f - z).pow(0.85f)
        val alpha = (fadeIn * wp.brightness * (0.46f + 0.36f * depthBoost + 0.18f * bassBounce) * bw).coerceIn(0f, 0.86f)
        if (alpha <= 0.015f) continue

        val headSize = ((1.2f + depthBoost * 3.8f) * wp.sizeScale).dp.toPx()
        val pCol = Color(theme.primaryColorInt)
        val sCol = Color(theme.secondaryColorInt)
        val baseCol = if (wp.colorSlot % 2 == 0) pCol else sCol
        val col = if (accentColor != Color.Unspecified && i % 5 == 0) lerp(baseCol, accentColor, 0.36f) else baseCol

        when (theme) {
            MoodEffectTheme.CHERRY_BLOSSOM -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.45f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.65f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawNotchedSakuraPetal(nx, ny, headSize * 1.65f, wp.rotDeg, lerp(col, Color.White, 0.25f).copy(alpha = alpha), path)
            }

            MoodEffectTheme.ROSE -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, Color(0xFF9F1239).copy(alpha = alpha * 0.5f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.6f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawRosePetal(nx, ny, headSize * 1.7f, wp.rotDeg, col.copy(alpha = alpha), path)
            }

            MoodEffectTheme.AUTUMN -> {
                drawMapleLeaf(nx, ny, headSize * 1.75f, wp.rotDeg, col.copy(alpha = alpha), path)
            }

            MoodEffectTheme.FOREST, MoodEffectTheme.SPRING, MoodEffectTheme.SUNFLOWER -> {
                drawOrganicLeaf(nx, ny, headSize * 1.65f, wp.rotDeg, col.copy(alpha = alpha), path)
            }

            MoodEffectTheme.BUTTERFLY -> {
                val flap = 0.35f + 0.65f * kotlin.math.abs(sin(t * 9f + wp.angle))
                drawFlutteringButterfly(nx, ny, headSize * 1.55f, flap, wp.rotDeg * 0.2f, col.copy(alpha = alpha), path)
            }

            MoodEffectTheme.LANTERN -> {
                drawSkyLantern(nx, ny, headSize * 1.9f, wp.rotDeg * 0.08f, alpha, path)
            }

            MoodEffectTheme.SNOW, MoodEffectTheme.WINTER, MoodEffectTheme.SNOWY_NIGHT -> {
                val c = when (theme) {
                    MoodEffectTheme.WINTER -> Color(0xFF67E8F9)
                    MoodEffectTheme.SNOWY_NIGHT -> if (wp.colorSlot % 2 == 0) Color(0xFFFDE047) else Color.White
                    else -> Color(0xFFBAE6FD)
                }
                drawLine(Brush.linearGradient(listOf(Color.Transparent, c.copy(alpha = alpha * 0.45f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.55f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                if (wp.colorSlot % 2 == 0) drawSnowflakeCrystal(nx, ny, headSize * 1.6f, wp.rotDeg, Color.White.copy(alpha = alpha), path)
                else drawHexagonPrism(nx, ny, headSize * 1.4f, wp.rotDeg, c.copy(alpha = alpha), path, fillOnly = false)
            }

            MoodEffectTheme.LOVE -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.42f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.55f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawGlossyHeart(nx, ny, headSize * 1.55f, wp.rotDeg * 0.1f, col.copy(alpha = alpha), path)
            }

            MoodEffectTheme.RAINBOW -> {
                val rCol = rainbowCols[(wp.colorSlot + (wp.angle * 3f).toInt().coerceAtLeast(0)) % rainbowCols.size]
                drawLine(Brush.linearGradient(listOf(Color.Transparent, rCol.copy(alpha = alpha * 0.88f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.72f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawFourPointStar(nx, ny, headSize * 1.4f, lerp(rCol, Color.White, 0.35f).copy(alpha = alpha), path)
            }

            MoodEffectTheme.GOLD_LUXURY, MoodEffectTheme.ANIME_MAGIC -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.75f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.62f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawDiamondFacet(nx, ny, headSize * 1.45f, wp.rotDeg * 0.3f, lerp(col, Color.White, 0.3f).copy(alpha = alpha), path)
            }

            MoodEffectTheme.NIGHT_SKY, MoodEffectTheme.SPACE, MoodEffectTheme.AURORA -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.85f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.72f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawFourPointStar(nx, ny, headSize * 1.55f, lerp(col, Color.White, 0.35f).copy(alpha = alpha), path)
            }

            MoodEffectTheme.OCEAN, MoodEffectTheme.WATER_RIPPLE, MoodEffectTheme.UNDERWATER -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.5f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.45f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawCircle(lerp(col, Color.White, 0.35f).copy(alpha = alpha), headSize * 0.95f, Offset(nx, ny), style = Stroke(1.3.dp.toPx()), blendMode = BlendMode.Screen)
            }

            MoodEffectTheme.FIRE, MoodEffectTheme.SUNSET, MoodEffectTheme.SUMMER, MoodEffectTheme.DESERT, MoodEffectTheme.BLOOD_MOON -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.40f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 1.4f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawLine(Brush.linearGradient(listOf(Color.Transparent, lerp(col, Color(0xFFFEF08A), 0.35f).copy(alpha = alpha * 0.92f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.58f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawCircle(lerp(col, Color.White, 0.30f).copy(alpha = alpha), headSize * 0.65f, Offset(nx, ny), blendMode = BlendMode.Screen)
            }

            MoodEffectTheme.CYBER, MoodEffectTheme.NEON_CITY, MoodEffectTheme.CLUB, MoodEffectTheme.MIDNIGHT_DRIVE -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.36f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 1.55f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawLine(Brush.linearGradient(listOf(Color.Transparent, lerp(col, Color.White, 0.45f).copy(alpha = alpha * 0.95f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.55f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawHexagonPrism(nx, ny, headSize * 1.15f, wp.angle * 57.3f, col.copy(alpha = alpha), path, fillOnly = true)
            }

            MoodEffectTheme.STORM -> {
                val mx = (px + nx) * 0.5f + sin(t * 18f + wp.angle * 4f) * 5.dp.toPx()
                val my = (py + ny) * 0.5f + cos(t * 18f + wp.angle * 4f) * 5.dp.toPx()
                path.rewind(); path.moveTo(px, py); path.lineTo(mx, my); path.lineTo(nx, ny)
                drawPath(path, lerp(col, Color.White, 0.4f).copy(alpha = alpha * 0.88f), style = Stroke(headSize * 0.55f, cap = StrokeCap.Round), blendMode = BlendMode.Screen)
            }

            MoodEffectTheme.RAIN, MoodEffectTheme.BREAKUP -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.85f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.55f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawCircle(lerp(col, Color.White, 0.45f).copy(alpha = alpha), headSize * 0.5f, Offset(nx, ny), blendMode = BlendMode.Screen)
            }

            MoodEffectTheme.FIREWORKS -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.9f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.65f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawFourPointStar(nx, ny, headSize * 1.4f, Color(0xFFFEF08A).copy(alpha = alpha), path)
            }

            MoodEffectTheme.FIREFLY,
            MoodEffectTheme.DREAM,
            MoodEffectTheme.MOONLIGHT,
            MoodEffectTheme.DAWN,
            MoodEffectTheme.NOSTALGIA,
            MoodEffectTheme.CLOUD_SKY,
            MoodEffectTheme.COFFEE_CAFE,
            MoodEffectTheme.CHERRY_WINE -> {
                drawLine(Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.6f)), Offset(px, py), Offset(nx, ny)), Offset(px, py), Offset(nx, ny), headSize * 0.7f, cap = StrokeCap.Round, blendMode = BlendMode.Screen)
                drawCircle(col.copy(alpha = alpha * 0.34f), headSize * 1.85f, Offset(nx, ny), blendMode = BlendMode.Screen)
                drawCircle(lerp(col, Color.White, 0.45f).copy(alpha = alpha), headSize * 0.65f, Offset(nx, ny), blendMode = BlendMode.Screen)
            }
        }
    }
}

// ---------------------------------------------------------------------------- 정밀 기하학 도형 헬퍼 (GC 0, Path 재사용)

private fun DrawScope.drawNotchedSakuraPetal(cx: Float, cy: Float, len: Float, rotDeg: Float, color: Color, path: Path) {
    val w = len * 0.54f
    rotate(rotDeg, pivot = Offset(cx, cy)) {
        path.rewind()
        path.moveTo(cx, cy - len * 0.34f)
        path.cubicTo(cx + w * 0.45f, cy - len * 0.62f, cx + w, cy - len * 0.05f, cx, cy + len * 0.52f)
        path.cubicTo(cx - w, cy - len * 0.05f, cx - w * 0.45f, cy - len * 0.62f, cx, cy - len * 0.34f)
        path.close()
        drawPath(path, color, blendMode = BlendMode.Screen)
    }
}

private fun DrawScope.drawRosePetal(cx: Float, cy: Float, len: Float, rotDeg: Float, color: Color, path: Path) {
    val w = len * 0.64f
    rotate(rotDeg, pivot = Offset(cx, cy)) {
        path.rewind()
        path.moveTo(cx, cy - len * 0.48f)
        path.cubicTo(cx + w * 1.05f, cy - len * 0.44f, cx + w * 0.88f, cy + len * 0.35f, cx, cy + len * 0.48f)
        path.cubicTo(cx - w * 0.88f, cy + len * 0.35f, cx - w * 1.05f, cy - len * 0.44f, cx, cy - len * 0.48f)
        path.close()
        drawPath(path, color, blendMode = BlendMode.Screen)
    }
}

private fun DrawScope.drawMapleLeaf(cx: Float, cy: Float, size: Float, rotDeg: Float, color: Color, path: Path) {
    rotate(rotDeg, pivot = Offset(cx, cy)) {
        path.rewind()
        path.moveTo(cx, cy - size * 0.56f)
        path.lineTo(cx + size * 0.16f, cy - size * 0.22f)
        path.lineTo(cx + size * 0.54f, cy - size * 0.28f)
        path.lineTo(cx + size * 0.28f, cy + size * 0.04f)
        path.lineTo(cx + size * 0.42f, cy + size * 0.34f)
        path.lineTo(cx + size * 0.08f, cy + size * 0.24f)
        path.lineTo(cx, cy + size * 0.54f)
        path.lineTo(cx - size * 0.08f, cy + size * 0.24f)
        path.lineTo(cx - size * 0.42f, cy + size * 0.34f)
        path.lineTo(cx - size * 0.28f, cy + size * 0.04f)
        path.lineTo(cx - size * 0.54f, cy - size * 0.28f)
        path.lineTo(cx - size * 0.16f, cy - size * 0.22f)
        path.close()
        drawPath(path, color, blendMode = BlendMode.Screen)
    }
}

private fun DrawScope.drawOrganicLeaf(cx: Float, cy: Float, len: Float, rotDeg: Float, color: Color, path: Path) {
    val w = len * 0.44f
    rotate(rotDeg, pivot = Offset(cx, cy)) {
        path.rewind()
        path.moveTo(cx, cy - len * 0.52f)
        path.cubicTo(cx + w, cy - len * 0.18f, cx + w, cy + len * 0.24f, cx, cy + len * 0.52f)
        path.cubicTo(cx - w, cy + len * 0.24f, cx - w, cy - len * 0.18f, cx, cy - len * 0.52f)
        path.close()
        drawPath(path, color, blendMode = BlendMode.Screen)
    }
}

private fun DrawScope.drawSnowflakeCrystal(cx: Float, cy: Float, radius: Float, rotDeg: Float, color: Color, path: Path) {
    val sw = (radius * 0.15f).coerceAtLeast(1.0f)
    rotate(rotDeg, pivot = Offset(cx, cy)) {
        path.rewind()
        for (k in 0 until 6) {
            val a = k * (PI.toFloat() / 3f)
            val ca = cos(a)
            val sa = sin(a)
            path.moveTo(cx, cy)
            path.lineTo(cx + ca * radius, cy + sa * radius)
            // 결정 가지(Barb) 추가
            val midX = cx + ca * radius * 0.58f
            val midY = cy + sa * radius * 0.58f
            val bLen = radius * 0.28f
            val ba1 = a + 0.58f
            val ba2 = a - 0.58f
            path.moveTo(midX, midY)
            path.lineTo(midX + cos(ba1) * bLen, midY + sin(ba1) * bLen)
            path.moveTo(midX, midY)
            path.lineTo(midX + cos(ba2) * bLen, midY + sin(ba2) * bLen)
        }
        drawPath(path, color, style = Stroke(width = sw, cap = StrokeCap.Round), blendMode = BlendMode.Screen)
    }
}

private fun DrawScope.drawFourPointStar(cx: Float, cy: Float, arm: Float, color: Color, path: Path) {
    val inner = arm * 0.24f
    path.rewind()
    path.moveTo(cx, cy - arm)
    path.lineTo(cx + inner, cy - inner)
    path.lineTo(cx + arm, cy)
    path.lineTo(cx + inner, cy + inner)
    path.lineTo(cx, cy + arm)
    path.lineTo(cx - inner, cy + inner)
    path.lineTo(cx - arm, cy)
    path.lineTo(cx - inner, cy - inner)
    path.close()
    drawPath(path, color, blendMode = BlendMode.Screen)
}

private fun DrawScope.drawGlossyHeart(cx: Float, cy: Float, sz: Float, rotDeg: Float, color: Color, path: Path) {
    rotate(rotDeg, pivot = Offset(cx, cy)) {
        path.rewind()
        path.moveTo(cx, cy + sz * 0.42f)
        path.cubicTo(cx - sz * 0.96f, cy - sz * 0.18f, cx - sz * 0.48f, cy - sz * 0.94f, cx, cy - sz * 0.30f)
        path.cubicTo(cx + sz * 0.48f, cy - sz * 0.94f, cx + sz * 0.96f, cy - sz * 0.18f, cx, cy + sz * 0.42f)
        path.close()
        drawPath(path, color, blendMode = BlendMode.Screen)
    }
}

private fun DrawScope.drawHexagonPrism(cx: Float, cy: Float, r: Float, rotDeg: Float, color: Color, path: Path, fillOnly: Boolean) {
    rotate(rotDeg, pivot = Offset(cx, cy)) {
        path.rewind()
        for (i in 0 until 6) {
            val a = i * (PI.toFloat() / 3f)
            val px = cx + cos(a) * r
            val py = cy + sin(a) * r
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        if (fillOnly) {
            drawPath(path, color, blendMode = BlendMode.Screen)
        } else {
            drawPath(path, color, style = Stroke(width = (r * 0.18f).coerceAtLeast(1.0f), join = StrokeJoin.Round), blendMode = BlendMode.Screen)
        }
    }
}

private fun DrawScope.drawDiamondFacet(cx: Float, cy: Float, r: Float, rotDeg: Float, color: Color, path: Path) {
    rotate(rotDeg, pivot = Offset(cx, cy)) {
        path.rewind()
        path.moveTo(cx, cy - r)
        path.lineTo(cx + r * 0.68f, cy)
        path.lineTo(cx, cy + r)
        path.lineTo(cx - r * 0.68f, cy)
        path.close()
        drawPath(path, color, blendMode = BlendMode.Screen)
    }
}

private fun DrawScope.drawSkyLantern(cx: Float, cy: Float, w: Float, tiltDeg: Float, alpha: Float, path: Path) {
    val h = w * 1.28f
    rotate(tiltDeg, pivot = Offset(cx, cy)) {
        path.rewind()
        path.moveTo(cx - w * 0.46f, cy - h * 0.48f)
        path.cubicTo(cx - w * 0.56f, cy - h * 0.12f, cx - w * 0.34f, cy + h * 0.36f, cx - w * 0.24f, cy + h * 0.48f)
        path.lineTo(cx + w * 0.24f, cy + h * 0.48f)
        path.cubicTo(cx + w * 0.34f, cy + h * 0.36f, cx + w * 0.56f, cy - h * 0.12f, cx + w * 0.46f, cy - h * 0.48f)
        path.cubicTo(cx + w * 0.22f, cy - h * 0.60f, cx - w * 0.22f, cy - h * 0.60f, cx - w * 0.46f, cy - h * 0.48f)
        path.close()
        drawPath(path, Color(0xFFF59E0B).copy(alpha = alpha * 0.72f), blendMode = BlendMode.Screen)
        drawCircle(Color(0xFFFEF08A).copy(alpha = alpha), w * 0.22f, Offset(cx, cy + h * 0.24f), blendMode = BlendMode.Screen)
    }
}

private fun DrawScope.drawFlutteringButterfly(cx: Float, cy: Float, sz: Float, flap: Float, tiltDeg: Float, color: Color, path: Path) {
    val wx = sz * flap.coerceIn(0.28f, 1.0f)
    rotate(tiltDeg, pivot = Offset(cx, cy)) {
        path.rewind()
        // 우측 윗날개 + 아랫날개
        path.moveTo(cx, cy)
        path.cubicTo(cx + wx * 0.55f, cy - sz * 0.88f, cx + wx * 1.15f, cy - sz * 0.25f, cx + wx * 0.42f, cy + sz * 0.12f)
        path.cubicTo(cx + wx * 0.85f, cy + sz * 0.45f, cx + wx * 0.35f, cy + sz * 0.76f, cx, cy + sz * 0.22f)
        // 좌측 윗날개 + 아랫날개
        path.cubicTo(cx - wx * 0.35f, cy + sz * 0.76f, cx - wx * 0.85f, cy + sz * 0.45f, cx - wx * 0.42f, cy + sz * 0.12f)
        path.cubicTo(cx - wx * 1.15f, cy - sz * 0.25f, cx - wx * 0.55f, cy - sz * 0.88f, cx, cy)
        path.close()
        drawPath(path, color, blendMode = BlendMode.Screen)
    }
}

private fun DrawScope.drawJellyfish(cx: Float, cy: Float, sz: Float, pulse: Float, color: Color, path: Path) {
    val bellW = sz * (1.0f + pulse * 0.14f)
    val bellH = sz * (0.72f - pulse * 0.08f)
    path.rewind()
    path.moveTo(cx - bellW * 0.5f, cy)
    path.cubicTo(cx - bellW * 0.48f, cy - bellH, cx + bellW * 0.48f, cy - bellH, cx + bellW * 0.5f, cy)
    path.close()
    drawPath(path, color, blendMode = BlendMode.Screen)
    for (tIdx in -1..1) {
        val tx = cx + tIdx * bellW * 0.24f
        path.rewind()
        path.moveTo(tx, cy)
        path.cubicTo(tx + sin(pulse + tIdx) * bellW * 0.25f, cy + sz * 0.48f, tx - sin(pulse + tIdx) * bellW * 0.25f, cy + sz * 0.92f, tx, cy + sz * 1.35f)
        drawPath(path, color.copy(alpha = color.alpha * 0.75f), style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round), blendMode = BlendMode.Screen)
    }
}

private fun DrawScope.drawBranchingLightning(startX: Float, startY: Float, endY: Float, spreadX: Float, color: Color, path: Path, wide: Boolean) {
    path.rewind()
    path.moveTo(startX, startY)
    val mid1X = startX - spreadX * 1.1f
    val mid1Y = startY + (endY - startY) * 0.34f
    val mid2X = startX + spreadX * 0.55f
    val mid2Y = startY + (endY - startY) * 0.54f
    val endX = startX - spreadX * 0.75f
    path.lineTo(mid1X, mid1Y)
    path.lineTo(mid2X, mid2Y)
    path.lineTo(endX, endY)
    val wMain = if (wide) 5.0.dp.toPx() else 1.8.dp.toPx()
    val wSub = if (wide) 3.0.dp.toPx() else 1.1.dp.toPx()
    drawPath(path, color, style = Stroke(width = wMain, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Screen)

    path.rewind()
    path.moveTo(mid1X, mid1Y)
    path.lineTo(mid1X - spreadX * 0.85f, mid1Y + (endY - startY) * 0.24f)
    drawPath(path, color.copy(alpha = color.alpha * 0.65f), style = Stroke(width = wSub, cap = StrokeCap.Round), blendMode = BlendMode.Screen)
}

// ---------------------------------------------------------------------------- 가사 없는 곡 전용 앱 강조 색상(표지 색상) 이펙트

internal fun DrawScope.drawAccentAmbientEffect(
    particles: Array<MoodParticle>,
    path: Path,
    t: Float,
    vis: Float,
    bassBounce: Float,
    rms: Float,
    midHigh: Float,
    accentA: Color,
    accentB: Color,
    accentC: Color,
) {
    if (vis <= 0.008f) return
    val w = size.width
    val h = size.height
    val colors = arrayOf(accentA, accentB, accentC, Color.White)

    // 상단·가장자리 은은한 강조 색상 대기 광택
    drawRect(
        Brush.verticalGradient(
            0f to accentA.copy(alpha = (0.14f + rms * 0.08f) * vis.coerceIn(0f, 1.2f)),
            0.38f to accentB.copy(alpha = 0.04f * vis.coerceIn(0f, 1.2f)),
            1f to Color.Transparent,
        ),
        blendMode = BlendMode.Screen,
    )

    for (i in particles.indices) {
        val p = particles[i]
        val col = colors[p.colorSlot % colors.size]
        val tw = 0.35f + 0.65f * ((sin(t * 2.6f + p.phase) + 1f) * 0.5f)
        val a = ((0.28f + p.depth * 0.44f + midHigh * 0.22f + bassBounce * 0.14f) * tw * vis).coerceIn(0f, 0.85f)
        val cx = p.x * w
        val cy = p.y * h
        when (i % 5) {
            0 -> drawFourPointStar(cx, cy, (4.2f + p.size * 3.4f).dp.toPx() * (0.75f + 0.35f * tw), col.copy(alpha = a), path)
            1 -> drawDiamondFacet(cx, cy, (3.6f + p.size * 2.2f).dp.toPx(), p.rotDeg * 0.28f, col.copy(alpha = a * 0.85f), path)
            else -> {
                val r = (1.6f + p.size * 2.8f).dp.toPx()
                drawCircle(col.copy(alpha = a * 0.28f), r * 2.2f, Offset(cx, cy), blendMode = BlendMode.Screen)
                drawCircle(lerp(col, Color.White, 0.28f).copy(alpha = a * 0.88f), r, Offset(cx, cy), blendMode = BlendMode.Screen)
            }
        }
    }
}

internal fun DrawScope.drawAccentBassWarpEffect(
    warpParticles: Array<MoodWarpParticle>,
    path: Path,
    t: Float,
    vis: Float,
    bassWeight: Float,
    bassBounce: Float,
    @Suppress("UNUSED_PARAMETER") kickImpulse: Float,
    speedMul: Float,
    originX: Float,
    originY: Float,
    accentA: Color,
    accentB: Color,
    accentC: Color,
) {
    val bw = (vis * bassWeight).coerceIn(0f, 1.35f)
    if (bw <= 0.01f) return
    val maxReach = kotlin.math.hypot(size.width.toDouble(), size.height.toDouble()).toFloat() * 0.72f
    val streakBoost = (0.55f + bassBounce * 1.45f) * speedMul.pow(0.75f)
    val palette = arrayOf(accentA, accentB, accentC, lerp(accentA, Color.White, 0.38f))

    for (i in warpParticles.indices) {
        val wp = warpParticles[i]
        val z = wp.z
        if (z <= 0.05f || z >= 1.0f) continue

        val dirX = cos(wp.angle)
        val dirY = sin(wp.angle)
        val rNow = (wp.radialSpread / z) * maxReach * 0.13f
        val zTrail = (wp.prevZ + (wp.prevZ - z) * streakBoost).coerceAtMost(1.0f)
        val rPrev = (wp.radialSpread / zTrail) * maxReach * 0.13f

        val nx = originX + dirX * rNow
        val ny = originY + dirY * rNow
        val px = originX + dirX * rPrev
        val py = originY + dirY * rPrev

        if (px < -56f && nx < -56f) continue
        if (px > size.width + 56f && nx > size.width + 56f) continue
        if (py < -56f && ny < -56f) continue
        if (py > size.height + 56f && ny > size.height + 56f) continue

        val fadeIn = ((1f - z) / 0.24f).coerceIn(0f, 1f)
        val depthBoost = (1f - z).pow(0.85f)
        val alpha = (fadeIn * wp.brightness * (0.48f + 0.34f * depthBoost + 0.18f * bassBounce) * bw).coerceIn(0f, 0.88f)
        if (alpha <= 0.015f) continue

        val col = palette[i % palette.size]
        val headSize = ((0.95f + depthBoost * 1.65f) * wp.sizeScale).dp.toPx()
        val dx = nx - px
        val dy = ny - py
        val lenSq = dx * dx + dy * dy

        if (lenSq > 2.2f) {
            drawLine(
                brush = Brush.linearGradient(listOf(Color.Transparent, col.copy(alpha = alpha * 0.35f)), Offset(px, py), Offset(nx, ny)),
                start = Offset(px, py),
                end = Offset(nx, ny),
                strokeWidth = (headSize * 2.8f).coerceAtLeast(3.0.dp.toPx()),
                cap = StrokeCap.Round,
                blendMode = BlendMode.Screen,
            )
            drawLine(
                brush = Brush.linearGradient(listOf(Color.Transparent, lerp(col, Color.White, 0.42f).copy(alpha = alpha * 0.88f)), Offset(px, py), Offset(nx, ny)),
                start = Offset(px, py),
                end = Offset(nx, ny),
                strokeWidth = (headSize * 1.15f).coerceAtLeast(1.4.dp.toPx()),
                cap = StrokeCap.Round,
                blendMode = BlendMode.Screen,
            )
        }
        if (i % 4 == 0) {
            drawFourPointStar(nx, ny, headSize * 1.55f, lerp(col, Color.White, 0.45f).copy(alpha = alpha * 0.9f), path)
        } else {
            drawCircle(col.copy(alpha = alpha * 0.42f), headSize * 1.9f, Offset(nx, ny), blendMode = BlendMode.Screen)
            drawCircle(lerp(col, Color.White, 0.45f).copy(alpha = alpha), headSize, Offset(nx, ny), blendMode = BlendMode.Screen)
        }
    }
}
