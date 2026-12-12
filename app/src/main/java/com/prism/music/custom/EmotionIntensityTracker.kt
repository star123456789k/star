package com.prism.music.custom

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.prism.music.data.lyrics.LyricLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * 실시간 감정선 곡선의 단일 시간-강도 제어점 (`intensity`는 `0.0f..1.0f` 정규화 범위).
 */
data class EmotionCurveKnot(
    val timeMs: Long,
    val intensity: Float,
)

/**
 * AI 가사 심층 해석의 기승전결 감정선과 가사 타임라인 매칭([LyricSectionTimelineMatcher])을 결합해
 * 재생 시점(`positionMs`)에 대응하는 연속 감정 강도(`0.0f..1.0f`)를 산출하는 불변 곡선 모델.
 *
 * - 구간 본체(`[startMs, endMs)`)에 맞춰 도입 상승·절정 유지·여운 감쇠 제어점을 자동 배치해
 *   후렴 시작과 동시에 강도가 꺾이거나 구간 경계에서 뚝 끊기는 현상을 방지합니다.
 * - Fritsch-Carlson 단조 Cubic Hermite 보간 + 경계 Smoothstep 보간을 결합해
 *   오버슈트 없이 매끄러운 연속 곡선(`0f..1f`)을 프레임당 할당 0으로 평가합니다.
 */
class EmotionIntensityCurve internal constructor(
    val knots: List<EmotionCurveKnot>,
    val totalDurationMs: Long,
) {
    private val segments: List<LyricSectionTimelineMatcher.CubicSegment> = buildSegments(knots)

    fun evaluate(positionMs: Long): Float {
        if (knots.isEmpty()) return DEFAULT_NEUTRAL_INTENSITY
        if (knots.size == 1) return knots[0].intensity.coerceIn(0f, 1f)

        val tMs = positionMs.coerceAtLeast(0L).toFloat()
        val first = knots.first()
        val last = knots.last()
        if (tMs <= first.timeMs.toFloat()) return first.intensity.coerceIn(0f, 1f)
        if (tMs >= last.timeMs.toFloat()) return last.intensity.coerceIn(0f, 1f)

        if (knots.size == 2 || segments.isEmpty()) {
            val span = (last.timeMs - first.timeMs).coerceAtLeast(1L).toFloat()
            val u = ((tMs - first.timeMs) / span).coerceIn(0f, 1f)
            val s = smoothstep(u)
            return (first.intensity + (last.intensity - first.intensity) * s).coerceIn(0f, 1f)
        }

        // Fritsch-Carlson 단조 Cubic Bezier 곡선 평가 + 인접 구간 Smoothstep 보정 블렌드
        val cubicY = LyricSectionTimelineMatcher.evaluateCurveYAtX(segments, tMs).coerceIn(0f, 1f)
        val segIdx = findSegmentIndex(tMs)
        val k0 = knots[segIdx]
        val k1 = knots[segIdx + 1]
        val span = (k1.timeMs - k0.timeMs).coerceAtLeast(1L).toFloat()
        val u = ((tMs - k0.timeMs) / span).coerceIn(0f, 1f)
        val smoothY = k0.intensity + (k1.intensity - k0.intensity) * smoothstep(u)
        return (cubicY * 0.72f + smoothY * 0.28f).coerceIn(0f, 1f)
    }

    private fun findSegmentIndex(tMs: Float): Int {
        var lo = 0
        var hi = knots.size - 2
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val s = knots[mid].timeMs.toFloat()
            val e = knots[mid + 1].timeMs.toFloat()
            when {
                tMs < s -> hi = mid - 1
                tMs > e -> lo = mid + 1
                else -> return mid
            }
        }
        return lo.coerceIn(0, knots.size - 2)
    }

    companion object {
        const val DEFAULT_NEUTRAL_INTENSITY = 0.5f
        private const val MIN_KNOT_GAP_MS = 1_200L

        internal fun smoothstep(u: Float): Float {
            val c = u.coerceIn(0f, 1f)
            return c * c * (3f - 2f * c)
        }

        private fun buildSegments(knots: List<EmotionCurveKnot>): List<LyricSectionTimelineMatcher.CubicSegment> {
            val n = knots.size
            if (n < 2) return emptyList()
            val xs = FloatArray(n) { knots[it].timeMs.toFloat() }
            val ys = FloatArray(n) { knots[it].intensity.coerceIn(0f, 1f) }
            return LyricSectionTimelineMatcher.computeMonotoneCubicSegments(xs, ys, 0f, 1f)
        }

        /**
         * 캐시된 [SongAnalysisResult]와 가사 타임라인으로부터 실시간 감정 강도 곡선을 생성합니다.
         * 유효한 감정선/구간 데이터가 없거나 재생 길이를 알 수 없으면 `null`을 반환합니다.
         */
        fun fromAnalysis(
            analysis: SongAnalysisResult,
            lyricsLines: List<LyricLine>,
            songDurationMs: Long,
        ): EmotionIntensityCurve? {
            val resolvedArc = analysis.resolvedEmotionArc()
            if (resolvedArc.isEmpty()) return null

            val timeline = LyricSectionTimelineMatcher.match(
                analysis = analysis,
                lyricsLines = lyricsLines,
                songDurationMs = songDurationMs,
            )
            val totalMs = timeline.totalDurationMs
            if (totalMs <= 0L || timeline.emotionNodes.isEmpty()) return null

            val nodes = timeline.emotionNodes
            val sections = timeline.sections
            val rawKnots = ArrayList<EmotionCurveKnot>(nodes.size * 2 + 2)

            // 각 감정선 노드의 1..5 강도를 0.0..1.0으로 정규화 (단계 의미 보정 포함)
            val nodeIntensities = FloatArray(nodes.size) { i ->
                normalizeNodeIntensity(nodes[i], i, nodes.size)
            }

            // 각 노드를 실제 매칭된 가사 구간 [startMs, endMs) 본체에 맞춰 제어점으로 배치
            for (i in nodes.indices) {
                val node = nodes[i]
                val intensity = nodeIntensities[i]
                val sec = node.sectionIndex?.let { idx -> sections.getOrNull(idx) }

                if (sec != null && sec.endMs > sec.startMs) {
                    val span = sec.endMs - sec.startMs
                    val prevInt = nodeIntensities.getOrNull(i - 1) ?: intensity
                    val nextInt = nodeIntensities.getOrNull(i + 1) ?: intensity
                    val isPeakOrClimax = intensity >= 0.72f || (intensity >= prevInt && intensity >= nextInt && intensity >= 0.58f)

                    if (isPeakOrClimax && span >= 9_000L) {
                        // 절정·후렴 구간은 구간 초반에 도달해 후반부까지 감정을 유지한 뒤 부드럽게 하강
                        val riseMs = sec.startMs + (span * 0.24f).toLong()
                        val sustainMs = sec.startMs + (span * 0.76f).toLong()
                        rawKnots.add(EmotionCurveKnot(riseMs.coerceIn(0L, totalMs), intensity))
                        rawKnots.add(EmotionCurveKnot(sustainMs.coerceIn(0L, totalMs), (intensity * 0.96f).coerceIn(0f, 1f)))
                    } else {
                        val anchorRatio = anchorRatioForStage(node.stage, i, nodes.size)
                        val anchorMs = (sec.startMs + (span * anchorRatio).toLong()).coerceIn(0L, totalMs)
                        rawKnots.add(EmotionCurveKnot(anchorMs, intensity))
                    }
                } else {
                    val fallbackMs = if (node.targetMs > 0L) node.targetMs else (totalMs * node.fractionX).toLong()
                    rawKnots.add(EmotionCurveKnot(fallbackMs.coerceIn(0L, totalMs), intensity))
                }
            }

            if (rawKnots.isEmpty()) return null
            rawKnots.sortBy { it.timeMs }

            // 1) 인트로(0ms ~ 첫 제어점): 가사 시작 전 전주에서 자연스럽게 고조
            val firstKnot = rawKnots.first()
            if (firstKnot.timeMs >= 3_500L) {
                val upper = max(0.02f, min(0.42f, firstKnot.intensity))
                val introFloor = (firstKnot.intensity * 0.68f).coerceIn(0.02f, upper)
                rawKnots.add(0, EmotionCurveKnot(0L, introFloor))
            }

            // 2) 아웃트로(마지막 제어점 ~ 곡 끝): 마지막 구간 이후 잔잔한 여운으로 페이드
            val lastKnot = rawKnots.last()
            if (totalMs - lastKnot.timeMs >= 3_500L) {
                val upper = max(0.02f, lastKnot.intensity)
                val outroTail = (lastKnot.intensity * 0.62f).coerceIn(0.02f, upper)
                rawKnots.add(EmotionCurveKnot(totalMs, outroTail))
            }

            // 3) 단조 증가 및 최소 시간 간격 보장 (너무 가까운 제어점은 평균 병합해 급격한 기울기 방지)
            val sanitized = ArrayList<EmotionCurveKnot>(rawKnots.size)
            for (k in rawKnots) {
                val prev = sanitized.lastOrNull()
                if (prev == null) {
                    sanitized.add(k)
                } else if (k.timeMs - prev.timeMs < MIN_KNOT_GAP_MS) {
                    val mergedTime = ((prev.timeMs + k.timeMs) / 2L).coerceIn(prev.timeMs, totalMs)
                    val mergedInt = ((prev.intensity + k.intensity) * 0.5f).coerceIn(0f, 1f)
                    sanitized[sanitized.lastIndex] = EmotionCurveKnot(
                        timeMs = max(mergedTime, if (sanitized.size >= 2) sanitized[sanitized.lastIndex - 1].timeMs + MIN_KNOT_GAP_MS else 0L),
                        intensity = mergedInt,
                    )
                } else {
                    sanitized.add(k)
                }
            }

            return if (sanitized.isNotEmpty()) EmotionIntensityCurve(sanitized, totalMs) else null
        }

        private fun normalizeNodeIntensity(
            node: LyricSectionTimelineMatcher.MatchedEmotionNode,
            index: Int,
            count: Int,
        ): Float {
            // 1..5 스케일을 0.08..0.98 범위로 매핑 (완전 0이나 포화 1에서 미세 여유 유지)
            val base = ((node.intensity.coerceIn(1, 5) - 1) / 4f).coerceIn(0f, 1f)
            val stageLower = "${node.stage} ${node.emotion}".lowercase()
            val subtleBias = when {
                stageLower.contains("절정") || stageLower.contains("클라이맥스") || stageLower.contains("폭발") || stageLower.contains("climax") -> 0.04f
                stageLower.contains("도입") || stageLower.contains("인트로") || stageLower.contains("여운") || stageLower.contains("아웃트로") || stageLower.contains("outro") -> -0.04f
                else -> 0f
            }
            val posHint = if (count >= 3 && index == 0) -0.02f else 0f
            return (0.08f + base * 0.90f + subtleBias + posHint).coerceIn(0f, 1f)
        }

        private fun anchorRatioForStage(stage: String, index: Int, count: Int): Float {
            val s = stage.lowercase()
            return when {
                s.contains("도입") || s.contains("인트로") || s.contains("intro") -> 0.30f
                s.contains("전개") || s.contains("고조") || s.contains("프리") || s.contains("build") -> 0.55f
                s.contains("절정") || s.contains("후렴") || s.contains("클라이맥스") || s.contains("chorus") -> 0.48f
                s.contains("여운") || s.contains("아웃트로") || s.contains("결말") || s.contains("outro") -> 0.65f
                index == 0 -> 0.32f
                index == count - 1 -> 0.62f
                else -> 0.48f
            }
        }
    }
}

/**
 * Draw / Animation 프레임 루프 전용 실시간 감정선 트래커 (상위 Composable 리컴포지션 0회, 프레임당 할당 0).
 *
 * - AI 심층 해석 캐시가 있는 곡에서는 현재 재생 위치(`positionMs`)의 Smoothstep/Cubic 보간 강도를
 *   프레임 간 지수 스무딩(lerp)해 분위기 이펙트와 오라 비주얼라이저에 부드럽게 전달합니다.
 * - 캐시가 없는 미분석 곡에서는 절대 AI API를 호출하지 않고, `activeWeight`를 0으로 부드럽게 페이드아웃해
 *   기존 기본 강도(배율 `1.0f`) 및 실시간 오디오 진폭 동작으로 자연스럽게 폴백합니다.
 */
class EmotionIntensityTracker {
    @Volatile
    private var curve: EmotionIntensityCurve? = null

    @Volatile
    private var lastFrameNanos: Long = -1L

    /** 현재 프레임에서 스무딩 완료된 실시간 감정 강도 (0.0f..1.0f). */
    @Volatile
    var smoothedIntensity: Float = EmotionIntensityCurve.DEFAULT_NEUTRAL_INTENSITY
        private set

    /** 감정선 연동 활성 가중치 (0.0f = 미분석 곡 폴백, 1.0f = AI 감정선 완전 연동). */
    @Volatile
    var activeWeight: Float = 0f
        private set

    val hasCurve: Boolean
        get() = curve != null

    fun updateCurve(newCurve: EmotionIntensityCurve?) {
        curve = newCurve
        if (newCurve == null) {
            // 곡 전환 또는 미분석 곡: activeWeight가 0으로 부드럽게 수렴하며 기존 기본 동작으로 복귀
        }
    }

    /**
     * 프레임 단위 갱신 (`frameNanos`가 동일하면 중복 스텝 방지 — 비주얼라이저와 분위기 이펙트가 같은 트래커를 안전하게 공유).
     */
    fun stepAtFrame(
        frameNanos: Long,
        positionMs: Long,
        dtSec: Float,
        fallbackAudioEnergy: Float = EmotionIntensityCurve.DEFAULT_NEUTRAL_INTENSITY,
    ): Float {
        if (frameNanos >= 0L && frameNanos == lastFrameNanos) {
            return smoothedIntensity
        }
        lastFrameNanos = frameNanos
        return step(positionMs, dtSec, fallbackAudioEnergy)
    }

    /**
     * 순수 물리 스텝 함수 (단위 테스트 및 프레임 루프 공용).
     */
    fun step(
        positionMs: Long,
        dtSec: Float,
        fallbackAudioEnergy: Float = EmotionIntensityCurve.DEFAULT_NEUTRAL_INTENSITY,
    ): Float {
        val dt = dtSec.coerceIn(0.001f, 0.1f)
        val activeCurve = curve
        val targetIntensity: Float
        val targetWeight: Float
        if (activeCurve != null) {
            targetIntensity = activeCurve.evaluate(positionMs)
            targetWeight = 1f
        } else {
            targetIntensity = fallbackAudioEnergy.coerceIn(0f, 1f)
            targetWeight = 0f
        }

        // 시크/구간 전환 시 화면이 튀지 않도록 프레임률 독립 지수 스무딩(lerp) 적용
        val intensityAlpha = 1f - exp((-dt / INTENSITY_SMOOTH_TAU_SEC).toDouble()).toFloat()
        val weightAlpha = 1f - exp((-dt / WEIGHT_SMOOTH_TAU_SEC).toDouble()).toFloat()

        val nextIntensity = smoothedIntensity + (targetIntensity - smoothedIntensity) * intensityAlpha
        val nextWeight = activeWeight + (targetWeight - activeWeight) * weightAlpha

        smoothedIntensity = if (abs(nextIntensity - targetIntensity) < 0.0005f) targetIntensity else nextIntensity.coerceIn(0f, 1f)
        activeWeight = if (abs(nextWeight - targetWeight) < 0.0005f) targetWeight else nextWeight.coerceIn(0f, 1f)
        return smoothedIntensity
    }

    /**
     * 파동 속도 · 파티클 이동 속도 배율:
     * - 도입·여운(0.0): `0.62x` (잔잔하고 느린 흐름)
     * - 중간(0.5): `1.00x`
     * - 절정·코러스(1.0): `1.56x` (역동적 고조)
     * - 미분석 곡(`activeWeight == 0`): 정확히 `1.00x`
     */
    fun speedMultiplier(): Float = modulatedRange(low = 0.62f, mid = 1.00f, high = 1.56f)

    /**
     * 파티클 밀도 배율:
     * - 도입·여운(0.0): `0.56x`
     * - 중간(0.5): `1.00x`
     * - 절정·코러스(1.0): `1.28x`
     * - 미분석 곡(`activeWeight == 0`): 정확히 `1.00x`
     */
    fun densityMultiplier(): Float = modulatedRange(low = 0.56f, mid = 1.00f, high = 1.28f)

    /**
     * 오라 비주얼라이저 진폭 배율:
     * - 도입·여운(0.0): `0.68x`
     * - 중간(0.5): `1.00x`
     * - 절정·코러스(1.0): `1.36x`
     * - 미분석 곡(`activeWeight == 0`): 정확히 `1.00x`
     */
    fun auraAmplitudeMultiplier(): Float = modulatedRange(low = 0.68f, mid = 1.00f, high = 1.36f)

    /**
     * 오라 및 분위기 이펙트 광량(발광 강도) 배율:
     * - 도입·여운(0.0): `0.66x`
     * - 중간(0.5): `1.00x`
     * - 절정·코러스(1.0): `1.34x`
     * - 미분석 곡(`activeWeight == 0`): 정확히 `1.00x`
     */
    fun glowLuminanceMultiplier(): Float = modulatedRange(low = 0.66f, mid = 1.00f, high = 1.34f)

    private fun modulatedRange(low: Float, mid: Float, high: Float): Float {
        val w = activeWeight.coerceIn(0f, 1f)
        if (w <= 0.001f) return 1f
        val x = smoothedIntensity.coerceIn(0f, 1f)
        val raw = if (x <= 0.5f) {
            val u = EmotionIntensityCurve.smoothstep(x * 2f)
            low + (mid - low) * u
        } else {
            val u = EmotionIntensityCurve.smoothstep((x - 0.5f) * 2f)
            mid + (high - mid) * u
        }
        return 1f + (raw - 1f) * w
    }

    companion object {
        private const val INTENSITY_SMOOTH_TAU_SEC = 0.48f
        private const val WEIGHT_SMOOTH_TAU_SEC = 0.65f
    }
}

/**
 * 현재 곡의 캐시된 AI 가사 심층 해석만을 읽어 [EmotionIntensityTracker]를 구성합니다.
 * - 추가 AI API 호출을 절대 하지 않습니다.
 * - 재생 위치 변경 시 Composable 리컴포지션을 유발하지 않습니다 (프레임 루프에서 직접 [EmotionIntensityTracker.stepAtFrame] 호출).
 */
@Composable
fun rememberEmotionIntensityTracker(
    songId: String,
    lyricsLines: List<LyricLine>,
    songDurationMs: Long,
): EmotionIntensityTracker {
    val context = LocalContext.current
    val tracker = remember { EmotionIntensityTracker() }
    val cacheVersion by AiSongAnalyzer.cacheVersion.collectAsState()
    val lyricsCount = lyricsLines.size

    LaunchedEffect(songId, lyricsCount, songDurationMs, cacheVersion) {
        val curve = withContext(Dispatchers.IO) {
            val cached = AiSongAnalyzer.getCachedAnyModel(context, songId, lyricsLines) ?: return@withContext null
            EmotionIntensityCurve.fromAnalysis(
                analysis = cached,
                lyricsLines = lyricsLines,
                songDurationMs = songDurationMs,
            )
        }
        tracker.updateCurve(curve)
    }

    return tracker
}
