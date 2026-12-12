package com.prism.music.custom

import com.prism.music.data.lyrics.LyricLine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 기존 v2 캐시(`SongAnalysisResult`)를 재분석하지 않고,
 * 구간별 가사 인용구·핵심 표현을 실제 타임스탬프가 있는 `lyricsLines`에 런타임 매칭하는 순수 Kotlin 엔진.
 *
 * - 구간별 `[startMs, endMs)` 타임라인 산출
 * - 기승전결 베지어 감정 곡선의 실측 시간축(`fractionX`) 배치
 * - Fritsch-Carlson 단조(Monotone) Cubic Bezier 제어점 계산 (오버슈트/클리핑 방지) 및 곡선 위 실시간 Y 보간
 * - 핵심 표현 카드(`ExpressionNoteCard`)의 가사 시점 매칭
 */
object LyricSectionTimelineMatcher {

    data class MatchedSectionTimeline(
        val sectionIndex: Int,
        val startMs: Long,
        val endMs: Long,
        val matched: Boolean,
        val matchedLineIndex: Int = -1,
    )

    data class MatchedEmotionNode(
        val arcIndex: Int,
        val stage: String,
        val emotion: String,
        val intensity: Int,
        val targetMs: Long,
        val fractionX: Float,
        val matched: Boolean,
        val sectionIndex: Int?,
    )

    data class MatchedAnalysisTimeline(
        val hasSyncedLyrics: Boolean,
        val totalDurationMs: Long,
        val sections: List<MatchedSectionTimeline>,
        val emotionNodes: List<MatchedEmotionNode>,
        val expressionTimesMs: Map<Int, Long>,
    )

    data class CubicSegment(
        val x0: Float,
        val y0: Float,
        val c1x: Float,
        val c1y: Float,
        val c2x: Float,
        val c2y: Float,
        val x1: Float,
        val y1: Float,
    )

    private data class IndexedLine(
        val index: Int,
        val timeMs: Long,
        val endMs: Long,
        val raw: String,
        val norm: String,
        val tokens: Set<String>,
        val bigrams: Set<String>,
    )

    private val stripRegex = Regex("[^\\p{L}\\p{N}]+")
    private val parenStripRegex = Regex("[(\\[（【][^)\\]）】]{1,24}[)\\]）】]")
    private val phraseSplitRegex = Regex("[\\n/•·…]+|\\.\\.\\.")

    fun match(
        analysis: SongAnalysisResult,
        lyricsLines: List<LyricLine>,
        songDurationMs: Long = 0L,
    ): MatchedAnalysisTimeline {
        val timedLines = lyricsLines
            .filter { !it.isGap && it.text.isNotBlank() && it.timeMs >= 0L }
            .sortedBy { it.timeMs }

        val hasSynced = timedLines.size >= 2 &&
            timedLines.last().timeMs > timedLines.first().timeMs

        val inferredEndMs = timedLines.lastOrNull()?.let { last ->
            max(last.endMs, last.timeMs + 8_000L)
        } ?: 0L

        val totalDurationMs = when {
            songDurationMs > 0L && hasSynced -> max(songDurationMs, timedLines.last().timeMs + 3_000L)
            songDurationMs > 0L -> songDurationMs
            hasSynced -> inferredEndMs
            else -> 0L
        }

        if (!hasSynced || totalDurationMs <= 0L) {
            return buildFallbackTimeline(analysis, totalDurationMs)
        }

        val indexed = timedLines.mapIndexed { idx, line ->
            val norm = normalize(line.text)
            IndexedLine(
                index = idx,
                timeMs = line.timeMs.coerceAtLeast(0L),
                endMs = if (line.endMs > line.timeMs) line.endMs else -1L,
                raw = line.text,
                norm = norm,
                tokens = tokenize(line.text),
                bigrams = charBigrams(norm),
            )
        }

        val sections = matchSections(analysis.sections, indexed, totalDurationMs)
        val emotionNodes = matchEmotionArc(analysis.resolvedEmotionArc(), analysis.sections, sections, totalDurationMs)
        val exprTimes = matchExpressions(analysis.expressionCards, indexed)

        return MatchedAnalysisTimeline(
            hasSyncedLyrics = true,
            totalDurationMs = totalDurationMs,
            sections = sections,
            emotionNodes = emotionNodes,
            expressionTimesMs = exprTimes,
        )
    }

    private fun buildFallbackTimeline(
        analysis: SongAnalysisResult,
        totalDurationMs: Long,
    ): MatchedAnalysisTimeline {
        val secCount = analysis.sections.size
        val sections = List(secCount) { i ->
            val start = if (totalDurationMs > 0L && secCount > 0) (totalDurationMs * i) / secCount else 0L
            val end = if (totalDurationMs > 0L && secCount > 0) (totalDurationMs * (i + 1)) / secCount else 0L
            MatchedSectionTimeline(
                sectionIndex = i,
                startMs = start,
                endMs = end,
                matched = false,
            )
        }
        val resolvedArc = analysis.resolvedEmotionArc()
        val arcCount = resolvedArc.size
        val nodes = resolvedArc.mapIndexed { i, pt ->
            val frac = if (arcCount <= 1) 0.5f else i.toFloat() / (arcCount - 1)
            val secIdx = if (secCount > 0) {
                ((frac) * (secCount - 1)).roundToInt().coerceIn(0, secCount - 1)
            } else null
            MatchedEmotionNode(
                arcIndex = i,
                stage = pt.stage,
                emotion = pt.emotion,
                intensity = pt.intensity.coerceIn(1, 5),
                targetMs = if (totalDurationMs > 0L) (totalDurationMs * frac).toLong() else 0L,
                fractionX = frac,
                matched = false,
                sectionIndex = secIdx,
            )
        }
        return MatchedAnalysisTimeline(
            hasSyncedLyrics = false,
            totalDurationMs = totalDurationMs,
            sections = sections,
            emotionNodes = nodes,
            expressionTimesMs = emptyMap(),
        )
    }

    private fun matchSections(
        sections: List<LyricSectionAnalysis>,
        lines: List<IndexedLine>,
        totalDurationMs: Long,
    ): List<MatchedSectionTimeline> {
        if (sections.isEmpty()) return emptyList()

        val rawMatches = arrayOfNulls<Pair<Int, Long>>(sections.size) // lineIdx to timeMs
        var minPreferredLineIdx = 0

        for (sIdx in sections.indices) {
            val sec = sections[sIdx]
            val expectedFraction = if (sections.size <= 1) 0f else sIdx.toFloat() / sections.size.toFloat()
            val queries = buildSectionQueries(sec)
            var bestLineIdx = -1
            var bestScore = 0f

            val aiStartMs = sec.startTimeSec
                ?.takeIf { it >= 0 && it * 1000L <= totalDurationMs + 5_000L }
                ?.let { (it * 1000L).coerceIn(0L, totalDurationMs) }

            for (query in queries) {
                val qNorm = normalize(query)
                if (qNorm.length < 2) continue
                val qTokens = tokenize(query)
                val qBigrams = charBigrams(qNorm)

                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.norm.isEmpty()) continue

                    // 단일 라인 및 연속 2줄 결합 윈도우 모두 점수화해 줄바꿈이 다른 인용구도 정확히 잡음
                    var score = similarityScore(qNorm, qTokens, qBigrams, line.norm, line.tokens, line.bigrams)
                    if (i + 1 < lines.size) {
                        val next = lines[i + 1]
                        val pairNorm = line.norm + next.norm
                        val pairScore = similarityScore(
                            qNorm,
                            qTokens,
                            qBigrams,
                            pairNorm,
                            line.tokens + next.tokens,
                            charBigrams(pairNorm),
                        )
                        if (pairScore > score) score = pairScore
                    }

                    if (score < 0.34f) continue

                    // 반복 후렴(1절 후렴 vs 2절 후렴) 구분을 위해 이전 매칭 이후 순방향 우선 + AI 타임스탬프 근접 보너스 적용
                    val lineFrac = i.toFloat() / max(1, lines.size - 1).toFloat()
                    val fracDiff = abs(lineFrac - expectedFraction)
                    val posBonus = (1f - fracDiff).coerceIn(0f, 1f) * 0.08f
                    // AI 타임스탬프가 없는 경우, 초반 구간이 긴 간주 뒤 반복 후렴으로 과도하게 점프하는 현상 방지
                    val farJumpPenalty = if (aiStartMs == null && fracDiff > 0.30f) {
                        -(fracDiff - 0.30f) * 0.28f
                    } else 0f
                    val aiProximityBonus = if (aiStartMs != null) {
                        val diffMs = abs(line.timeMs - aiStartMs)
                        when {
                            diffMs <= 8_000L -> 0.24f
                            diffMs <= 18_000L -> 0.14f
                            diffMs <= 30_000L -> 0.04f
                            else -> -0.14f
                        }
                    } else 0f
                    val orderAdjustment = when {
                        i >= minPreferredLineIdx -> 0.12f
                        i == minPreferredLineIdx - 1 -> 0.0f
                        else -> -0.22f
                    }
                    val totalScore = score + orderAdjustment + posBonus + farJumpPenalty + aiProximityBonus
                    if (totalScore > bestScore) {
                        bestScore = totalScore
                        bestLineIdx = i
                    }
                }
            }

            if (bestLineIdx >= 0 && bestScore >= 0.42f) {
                rawMatches[sIdx] = bestLineIdx to lines[bestLineIdx].timeMs
                if (bestLineIdx >= minPreferredLineIdx) {
                    minPreferredLineIdx = (bestLineIdx + 1).coerceAtMost(lines.lastIndex)
                }
            } else if (aiStartMs != null) {
                // 텍스트 매칭이 약할 때(간주 직후 등) AI가 제시한 startTimeSec을 가장 가까운 실제 가사 라인에 스냅
                val snappedIdx = snapToNearestLineIndex(lines, aiStartMs, minPreferredLineIdx, maxToleranceMs = 20_000L)
                if (snappedIdx >= 0) {
                    rawMatches[sIdx] = snappedIdx to lines[snappedIdx].timeMs
                    if (snappedIdx >= minPreferredLineIdx) {
                        minPreferredLineIdx = (snappedIdx + 1).coerceAtMost(lines.lastIndex)
                    }
                }
            }
        }

        // 매칭되지 않은 구간은 앞뒤 매칭된 구간 사이로 자연스럽게 보간하고, 단조 증가 순서를 보장
        val startTimes = LongArray(sections.size)
        val matchedFlags = BooleanArray(sections.size)
        val matchedLineIndices = IntArray(sections.size) { -1 }

        for (i in sections.indices) {
            val found = rawMatches[i]
            if (found != null) {
                matchedLineIndices[i] = found.first
                startTimes[i] = found.second.coerceIn(0L, totalDurationMs)
                matchedFlags[i] = true
            }
        }

        // 단조 비감소 보정 (역전된 약한 매칭이 있으면 앞뒤 기준으로 보간 대상으로 전환)
        var lastValidStart = -1L
        for (i in sections.indices) {
            if (matchedFlags[i]) {
                if (startTimes[i] < lastValidStart) {
                    matchedFlags[i] = false
                    matchedLineIndices[i] = -1
                } else {
                    lastValidStart = startTimes[i]
                }
            }
        }

        val firstLyricMs = lines.first().timeMs.coerceAtLeast(0L)
        for (i in sections.indices) {
            if (matchedFlags[i]) continue
            var prevIdx = -1
            for (p in i - 1 downTo 0) {
                if (matchedFlags[p]) { prevIdx = p; break }
            }
            var nextIdx = -1
            for (n in i + 1 until sections.size) {
                if (matchedFlags[n]) { nextIdx = n; break }
            }
            val startAnchor = if (prevIdx >= 0) startTimes[prevIdx] else firstLyricMs
            val endAnchor = if (nextIdx >= 0) startTimes[nextIdx] else totalDurationMs
            val spanSteps = (if (nextIdx >= 0) nextIdx else sections.size) - prevIdx
            val step = i - prevIdx
            val frac = if (spanSteps > 0) step.toFloat() / spanSteps.toFloat() else 0f
            startTimes[i] = (startAnchor + ((endAnchor - startAnchor).coerceAtLeast(0L) * frac).toLong())
                .coerceIn(0L, totalDurationMs)
        }

        // 연속 [startMs, endMs) 구간 생성 (AI endTimeSec가 있으면 실제 가사 라인에 스냅하되 다음 구간 시작을 초과하지 않도록 클램프)
        return List(sections.size) { i ->
            val start = startTimes[i].coerceIn(0L, totalDurationMs)
            val nextStart = if (i + 1 < sections.size) startTimes[i + 1].coerceIn(start, totalDurationMs) else totalDurationMs
            val aiEndMs = sections[i].endTimeSec
                ?.takeIf { it > 0 && it * 1000L > start }
                ?.let { rawSec ->
                    val rawMs = (rawSec * 1000L).coerceIn(start, nextStart)
                    val snappedIdx = snapToNearestLineIndex(lines, rawMs, minIdx = 0, maxToleranceMs = 10_000L)
                    if (snappedIdx >= 0) {
                        val snapped = lines[snappedIdx]
                        val snappedEnd = if (snapped.endMs > snapped.timeMs) snapped.endMs else snapped.timeMs
                        snappedEnd.coerceIn(start, nextStart)
                    } else rawMs
                }
            val end = when {
                i == sections.lastIndex -> max(start, totalDurationMs)
                aiEndMs != null && aiEndMs > start + 2_000L -> aiEndMs
                else -> max(start, nextStart)
            }
            MatchedSectionTimeline(
                sectionIndex = i,
                startMs = start,
                endMs = end,
                matched = matchedFlags[i],
                matchedLineIndex = matchedLineIndices[i],
            )
        }
    }

    private fun snapToNearestLineIndex(
        lines: List<IndexedLine>,
        targetMs: Long,
        minIdx: Int,
        maxToleranceMs: Long,
    ): Int {
        var bestIdx = -1
        var bestDiff = Long.MAX_VALUE
        for (i in lines.indices) {
            val diff = abs(lines[i].timeMs - targetMs)
            val penalty = if (i < minIdx) 4_000L else 0L
            val weighted = diff + penalty
            if (diff <= maxToleranceMs && weighted < bestDiff) {
                bestDiff = weighted
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun matchEmotionArc(
        arc: List<EmotionArcPoint>,
        sections: List<LyricSectionAnalysis>,
        sectionTimelines: List<MatchedSectionTimeline>,
        totalDurationMs: Long,
    ): List<MatchedEmotionNode> {
        if (arc.isEmpty()) return emptyList()
        val m = arc.size
        val k = sectionTimelines.size

        if (k == 0 || totalDurationMs <= 0L) {
            return arc.mapIndexed { i, pt ->
                val frac = if (m <= 1) 0.5f else i.toFloat() / (m - 1)
                MatchedEmotionNode(
                    arcIndex = i,
                    stage = pt.stage,
                    emotion = pt.emotion,
                    intensity = pt.intensity.coerceIn(1, 5),
                    targetMs = (totalDurationMs * frac).toLong(),
                    fractionX = frac,
                    matched = false,
                    sectionIndex = null,
                )
            }
        }

        val anySectionMatched = sectionTimelines.any { it.matched }
        val assignedSection = IntArray(m) { -1 }

        // 1) 섹션 수와 감정선 포인트 수가 같으면 1:1 매핑
        if (m == k) {
            for (i in 0 until m) assignedSection[i] = i
        } else {
            // 2) 스테이지/감정 키워드가 섹션 제목/감정 태그와 겹치면 우선 매핑 (단조 순서 유지)
            var minSec = 0
            for (i in 0 until m) {
                val pt = arc[i]
                val targetSec = findBestSectionForArcPoint(pt, sections, minSec, i, m)
                assignedSection[i] = targetSec
                minSec = min(targetSec, k - 1)
            }
        }

        val rawFractions = FloatArray(m)
        val targetTimes = LongArray(m)
        val matchedFlags = BooleanArray(m)

        for (i in 0 until m) {
            val secIdx = assignedSection[i].coerceIn(0, k - 1)
            val sec = sectionTimelines[secIdx]
            // 노드를 탭하면 해당 구간의 시작 시점으로 바로 점프하도록 targetMs = sec.startMs 사용
            val targetMs = if (i == m - 1 && m > k && sec.endMs > sec.startMs) {
                ((sec.startMs + sec.endMs) / 2L).coerceIn(sec.startMs, totalDurationMs)
            } else {
                sec.startMs
            }
            targetTimes[i] = targetMs
            matchedFlags[i] = anySectionMatched && sec.matched
            rawFractions[i] = if (anySectionMatched) {
                (targetMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0.02f, 0.98f)
            } else {
                if (m <= 1) 0.5f else i.toFloat() / (m - 1)
            }
        }

        // X축 단조 증가 및 최소 간격 확보 (노드 겹침 방지)
        val spacedFractions = enforceMonotonicSpacing(rawFractions, minGap = 0.055f)

        return List(m) { i ->
            MatchedEmotionNode(
                arcIndex = i,
                stage = arc[i].stage,
                emotion = arc[i].emotion,
                intensity = arc[i].intensity.coerceIn(1, 5),
                targetMs = targetTimes[i],
                fractionX = spacedFractions[i],
                matched = matchedFlags[i],
                sectionIndex = assignedSection[i].takeIf { it in 0 until k },
            )
        }
    }

    private fun findBestSectionForArcPoint(
        pt: EmotionArcPoint,
        sections: List<LyricSectionAnalysis>,
        minSec: Int,
        arcIdx: Int,
        arcSize: Int,
    ): Int {
        val k = sections.size
        val defaultIdx = if (arcSize <= 1) 0 else {
            ((arcIdx.toFloat() / (arcSize - 1)) * (k - 1)).roundToInt().coerceIn(minSec, k - 1)
        }
        val query = normalize("${pt.stage} ${pt.emotion}")
        if (query.length < 2) return defaultIdx

        var bestIdx = defaultIdx
        var bestScore = 0.35f
        val qTokens = tokenize("${pt.stage} ${pt.emotion}")
        val qBigrams = charBigrams(query)

        for (s in minSec until k) {
            val sec = sections[s]
            val targetText = "${sec.sectionTitle} ${sec.emotionTag}"
            val tNorm = normalize(targetText)
            val score = similarityScore(query, qTokens, qBigrams, tNorm, tokenize(targetText), charBigrams(tNorm))
            if (score > bestScore) {
                bestScore = score
                bestIdx = s
            }
        }
        return bestIdx
    }

    private fun enforceMonotonicSpacing(raw: FloatArray, minGap: Float): FloatArray {
        val n = raw.size
        if (n <= 1) return raw.copyOf()
        val out = raw.copyOf()
        val effectiveGap = min(minGap, 0.90f / max(1, n - 1))

        out[0] = out[0].coerceIn(0.02f, 0.98f - effectiveGap * (n - 1))
        for (i in 1 until n) {
            val lo = out[i - 1] + effectiveGap
            val hi = 0.98f - effectiveGap * (n - 1 - i)
            out[i] = out[i].coerceIn(lo, max(lo, hi))
        }
        return out
    }

    private fun matchExpressions(
        cards: List<ExpressionNoteCard>,
        lines: List<IndexedLine>,
    ): Map<Int, Long> {
        if (cards.isEmpty() || lines.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Int, Long>()

        cards.forEachIndexed { idx, card ->
            val rawExpr = card.expression.trim()
            if (rawExpr.isBlank()) return@forEachIndexed

            // 괄호 안 후리가나/설명을 제거한 핵심 원문도 후보로 포함
            val cleaned = parenStripRegex.replace(rawExpr, " ").trim()
            val candidates = listOf(cleaned, rawExpr)
                .flatMap { it.split(phraseSplitRegex) }
                .map { it.trim().trim('"', '\'', '“', '”', '「', '」', '『', '』') }
                .filter { normalize(it).length >= 2 }
                .distinct()

            var bestTimeMs = -1L
            var bestScore = 0f

            for (cand in candidates) {
                val qNorm = normalize(cand)
                val qTokens = tokenize(cand)
                val qBigrams = charBigrams(qNorm)

                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.norm.isEmpty()) continue
                    var score = similarityScore(qNorm, qTokens, qBigrams, line.norm, line.tokens, line.bigrams)
                    if (i + 1 < lines.size) {
                        val next = lines[i + 1]
                        val pairNorm = line.norm + next.norm
                        val pairScore = similarityScore(
                            qNorm,
                            qTokens,
                            qBigrams,
                            pairNorm,
                            line.tokens + next.tokens,
                            charBigrams(pairNorm),
                        )
                        if (pairScore > score) score = pairScore
                    }
                    if (score > bestScore) {
                        bestScore = score
                        bestTimeMs = line.timeMs
                    }
                }
            }

            if (bestTimeMs >= 0L && bestScore >= 0.48f) {
                result[idx] = bestTimeMs
            }
        }
        return result
    }

    private fun buildSectionQueries(sec: LyricSectionAnalysis): List<String> {
        val raw = mutableListOf<String>()
        if (sec.lyricExcerpt.isNotBlank()) {
            raw.add(sec.lyricExcerpt)
            sec.lyricExcerpt.split(phraseSplitRegex).forEach { part ->
                val trimmed = part.trim().trim('"', '\'', '“', '”', '「', '」', '『', '』')
                if (normalize(trimmed).length >= 3) raw.add(trimmed)
            }
        }
        if (sec.translatedExcerpt.isNotBlank()) {
            raw.add(sec.translatedExcerpt)
            sec.translatedExcerpt.split(phraseSplitRegex).forEach { part ->
                val trimmed = part.trim().trim('"', '\'', '“', '”')
                if (normalize(trimmed).length >= 3) raw.add(trimmed)
            }
        }
        return raw.distinct()
    }

    private fun normalize(text: String): String =
        stripRegex.replace(text.lowercase(), "")

    private fun tokenize(text: String): Set<String> =
        stripRegex.split(text.lowercase()).filter { it.length >= 2 }.toSet()

    private fun charBigrams(norm: String): Set<String> {
        if (norm.length < 2) return emptySet()
        val set = HashSet<String>(norm.length)
        for (i in 0 until norm.length - 1) {
            set.add(norm.substring(i, i + 2))
        }
        return set
    }

    private fun similarityScore(
        qNorm: String,
        qTokens: Set<String>,
        qBigrams: Set<String>,
        lineNorm: String,
        lineTokens: Set<String>,
        lineBigrams: Set<String>,
    ): Float {
        if (qNorm.isEmpty() || lineNorm.isEmpty()) return 0f

        // 1) 정규화 문자열 직접 포함 관계 (가장 확실한 매칭)
        if (qNorm == lineNorm) return 1.0f
        if (qNorm.length >= 3 && lineNorm.contains(qNorm)) {
            val ratio = qNorm.length.toFloat() / lineNorm.length.toFloat()
            return (0.86f + 0.14f * ratio).coerceAtMost(0.99f)
        }
        if (lineNorm.length >= 4 && qNorm.contains(lineNorm)) {
            val ratio = lineNorm.length.toFloat() / qNorm.length.toFloat()
            return (0.78f + 0.18f * ratio).coerceAtMost(0.96f)
        }

        // 2) 단어 토큰 재현율 (영어/한국어 띄어쓰기 구문)
        val tokenScore = if (qTokens.isNotEmpty() && lineTokens.isNotEmpty()) {
            val overlap = qTokens.count { it in lineTokens }
            val recall = overlap.toFloat() / qTokens.size.toFloat()
            val precision = overlap.toFloat() / lineTokens.size.toFloat()
            if (overlap == 0) 0f else (recall * 0.65f + precision * 0.35f)
        } else 0f

        // 3) 2-gram 유사도 (일본어·한국어·붙여쓰기 가사에 강력)
        val bigramScore = if (qBigrams.isNotEmpty() && lineBigrams.isNotEmpty()) {
            val overlap = qBigrams.count { it in lineBigrams }
            val recall = overlap.toFloat() / qBigrams.size.toFloat()
            val dice = (2f * overlap) / (qBigrams.size + lineBigrams.size).toFloat()
            max(recall * 0.85f, dice)
        } else 0f

        return max(tokenScore, bigramScore)
    }

    /**
     * 현재 재생 위치(`posMs`)가 속한 구간 인덱스를 반환합니다. 없으면 -1.
     */
    fun activeSectionForPosition(
        sections: List<MatchedSectionTimeline>,
        posMs: Long,
    ): Int {
        if (sections.isEmpty() || posMs < 0L) return -1
        for (i in sections.indices.reversed()) {
            if (posMs >= sections[i].startMs) return i
        }
        return -1
    }

    /**
     * 현재 재생 위치(`posMs`)의 특정 구간 내 진행률(`0f..1f`)을 계산합니다.
     */
    fun sectionProgress(
        section: MatchedSectionTimeline,
        posMs: Long,
    ): Float {
        val span = (section.endMs - section.startMs).coerceAtLeast(1L)
        return ((posMs - section.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * 밀리초를 `MM:SS` 형식으로 포맷합니다. (예: `01:08`)
     */
    fun formatAnalysisTime(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return "%02d:%02d".format(min, sec)
    }

    /**
     * Fritsch-Carlson 단조(Monotone) Cubic Hermite 보간을 Cubic Bezier 제어점으로 변환합니다.
     * - 모든 노드를 정확히 통과하면서 구간 사이에서 오버슈트(물결 튐)나 상하 클리핑이 발생하지 않습니다.
     */
    fun computeMonotoneCubicSegments(
        xs: FloatArray,
        ys: FloatArray,
        minY: Float,
        maxY: Float,
    ): List<CubicSegment> {
        val n = xs.size
        if (n < 2 || ys.size != n) return emptyList()

        val dx = FloatArray(n - 1)
        val delta = FloatArray(n - 1)
        for (i in 0 until n - 1) {
            dx[i] = (xs[i + 1] - xs[i]).coerceAtLeast(1e-4f)
            delta[i] = (ys[i + 1] - ys[i]) / dx[i]
        }

        val m = FloatArray(n)
        m[0] = delta[0]
        m[n - 1] = delta[n - 2]
        for (i in 1 until n - 1) {
            m[i] = if (delta[i - 1] * delta[i] <= 0f) {
                0f
            } else {
                // 비균등 X 간격에서도 부드러운 가중 조화 평균 사용
                val w1 = 2f * dx[i] + dx[i - 1]
                val w2 = dx[i] + 2f * dx[i - 1]
                (w1 + w2) / (w1 / delta[i - 1] + w2 / delta[i])
            }
        }

        // Fritsch-Carlson 단조성 보정 (alpha^2 + beta^2 <= 9)
        for (i in 0 until n - 1) {
            val d = delta[i]
            if (abs(d) < 1e-6f) {
                m[i] = 0f
                m[i + 1] = 0f
            } else {
                val alpha = m[i] / d
                val beta = m[i + 1] / d
                val sumSq = alpha * alpha + beta * beta
                if (sumSq > 9f) {
                    val tau = 3f / sqrt(sumSq)
                    m[i] = tau * alpha * d
                    m[i + 1] = tau * beta * d
                }
            }
        }

        return List(n - 1) { i ->
            val segDx = dx[i]
            val c1x = xs[i] + segDx / 3f
            val c1y = (ys[i] + m[i] * segDx / 3f).coerceIn(minY, maxY)
            val c2x = xs[i + 1] - segDx / 3f
            val c2y = (ys[i + 1] - m[i + 1] * segDx / 3f).coerceIn(minY, maxY)
            CubicSegment(
                x0 = xs[i],
                y0 = ys[i],
                c1x = c1x,
                c1y = c1y,
                c2x = c2x,
                c2y = c2y,
                x1 = xs[i + 1],
                y1 = ys[i + 1],
            )
        }
    }

    /**
     * 단조 Cubic Bezier 곡선 집합에서 임의의 `x` 좌표에 대응하는 정확한 `y` 좌표를 보간합니다.
     * (실시간 플레이헤드 점이 곡선 위를 매끄럽게 따라가도록 사용)
     */
    fun evaluateCurveYAtX(segments: List<CubicSegment>, x: Float): Float {
        if (segments.isEmpty()) return 0f
        if (x <= segments.first().x0) return segments.first().y0
        if (x >= segments.last().x1) return segments.last().y1

        val seg = segments.firstOrNull { x <= it.x1 } ?: segments.last()
        var lo = 0f
        var hi = 1f
        var t = ((x - seg.x0) / (seg.x1 - seg.x0).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
        repeat(8) {
            val mt = 1f - t
            val bx = mt * mt * mt * seg.x0 +
                3f * mt * mt * t * seg.c1x +
                3f * mt * t * t * seg.c2x +
                t * t * t * seg.x1
            if (bx < x) lo = t else hi = t
            t = (lo + hi) * 0.5f
        }
        val mt = 1f - t
        return mt * mt * mt * seg.y0 +
            3f * mt * mt * t * seg.c1y +
            3f * mt * t * t * seg.c2y +
            t * t * t * seg.y1
    }
}
