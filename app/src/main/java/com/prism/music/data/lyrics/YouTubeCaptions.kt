package com.prism.music.data.lyrics

import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.model.Song
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.Locale

/**
 * Extracts original (non-ASR) embedded captions from a YouTube player response and converts their
 * timestamps into word-timed TTML karaoke lyrics so they flow seamlessly through Prism's synced
 * karaoke view, AI lyric translation, floating lyrics, mood engine, and AI song analyzer.
 */
object YouTubeCaptions {

    data class CaptionTrack(
        val baseUrl: String,
        val languageCode: String,
        val name: String,
        val vssId: String,
        val isAsr: Boolean,
        val isDefaultAudioTrack: Boolean,
    )

    private data class TimedSegment(
        val startMs: Long,
        val endMs: Long,
        val text: String,
        val trailingSpace: Boolean,
    )

    private data class CaptionCue(
        val startMs: Long,
        val endMs: Long,
        val text: String,
        val segments: List<TimedSegment>,
    )

    /** Pure sound-effect / stage-direction lines with no sung words. */
    private val nonLyricCue = Regex(
        """^\s*[\[(（【♪♫🎵🎶\s]*(music|instrumental|applause|cheering|laughter|silence|intro|outro|interlude|solo|playing|singing|음악|간주|전주|후주|반주|박수|환호|웃음|노래|연주|bgm|sfx|音楽|拍手|間奏)[\])）】♪♫🎵🎶\s.]*$""",
        RegexOption.IGNORE_CASE,
    )
    private val decorativeNotes = Regex("""[♪♫🎵🎶]+""")
    private val multiSpace = Regex("""[ \t]+""")
    private val xmlAttrRe = Regex("""\b([a-zA-Z0-9:_-]+)="([^"]*)"""")

    /** Reads caption tracks from a YouTube `/youtubei/v1/player` JSON response. */
    fun extractTracks(playerJson: JsonObject): List<CaptionTrack> {
        val renderer = ((playerJson["captions"] as? JsonObject)
            ?.get("playerCaptionsTracklistRenderer") as? JsonObject)
            ?: return emptyList()
        val rawTracks = renderer["captionTracks"] as? JsonArray ?: return emptyList()
        val defaultIndices = HashSet<Int>()
        (renderer["audioTracks"] as? JsonArray)?.forEach { audio ->
            val obj = audio as? JsonObject ?: return@forEach
            (obj["defaultCaptionTrackIndex"] as? JsonPrimitive)?.intOrNull?.let { defaultIndices += it }
        }
        val out = ArrayList<CaptionTrack>(rawTracks.size)
        rawTracks.forEachIndexed { idx, el ->
            val obj = el as? JsonObject ?: return@forEachIndexed
            val baseUrl = (obj["baseUrl"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("http") }
                ?: return@forEachIndexed
            val lang = (obj["languageCode"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val vssId = (obj["vssId"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val kind = (obj["kind"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val nameObj = obj["name"] as? JsonObject
            val name = (nameObj?.get("simpleText") as? JsonPrimitive)?.contentOrNull
                ?: (nameObj?.get("runs") as? JsonArray)
                    ?.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull }
                    ?.joinToString("")
                ?: lang
            val isAsr = kind.equals("asr", ignoreCase = true) || vssId.startsWith("a.", ignoreCase = true)
            out += CaptionTrack(
                baseUrl = baseUrl,
                languageCode = lang.lowercase(Locale.ROOT),
                name = name.trim(),
                vssId = vssId,
                isAsr = isAsr,
                isDefaultAudioTrack = idx in defaultIndices,
            )
        }
        return out
    }

    /**
     * Picks original (non-ASR) caption tracks in priority order so foreign songs get their original
     * language captions (allowing AI translation to translate them naturally like regular lyrics).
     */
    fun selectTracks(tracks: List<CaptionTrack>, song: Song): List<CaptionTrack> {
        val manual = tracks.filter { !it.isAsr }
        if (manual.isEmpty()) return emptyList()
        val songLangHint = detectSongScriptLanguage("${song.title} ${song.primaryArtist}")
        val strongHint = songLangHint != null && songLangHint != "en"
        return manual.withIndex().sortedByDescending { (idx, t) ->
            var score = 0
            val baseLang = t.languageCode.substringBefore('-').substringBefore('_')
            if (songLangHint != null && baseLang == songLangHint) {
                score += if (strongHint) 120 else 45
            }
            if (t.isDefaultAudioTrack) score += 28
            val lowerName = t.name.lowercase(Locale.ROOT)
            if (lowerName.contains("lyrics") || lowerName.contains("가사") || lowerName.contains("歌詞") || lowerName.contains("original") || lowerName.contains("원어")) {
                score += 35
            }
            if (lowerName.contains("auto") || lowerName.contains("자동") || lowerName.contains("translated") || lowerName.contains("번역")) {
                score -= 40
            }
            // Prefer tracks listed earlier by the uploader when scores tie.
            score * 100 - idx
        }.map { it.value }
    }

    /** Infers the song's likely original language code from its title & artist scripts. */
    internal fun detectSongScriptLanguage(text: String): String? {
        var hasKana = false
        var hasHangul = false
        var hasHan = false
        var hasCyrillic = false
        var hasThai = false
        var hasArabic = false
        var hasLatin = false
        for (ch in text) {
            when {
                ch in '\u3040'..'\u30FF' -> hasKana = true
                ch in '\uAC00'..'\uD7AF' || ch in '\u1100'..'\u11FF' -> hasHangul = true
                ch in '\u4E00'..'\u9FFF' -> hasHan = true
                ch in '\u0400'..'\u04FF' -> hasCyrillic = true
                ch in '\u0E00'..'\u0E7F' -> hasThai = true
                ch in '\u0600'..'\u06FF' -> hasArabic = true
                ch in 'A'..'Z' || ch in 'a'..'z' -> hasLatin = true
            }
        }
        return when {
            hasKana -> "ja"
            hasHangul -> "ko"
            hasHan -> "zh"
            hasCyrillic -> "ru"
            hasThai -> "th"
            hasArabic -> "ar"
            hasLatin -> "en"
            else -> null
        }
    }

    /** Appends/replaces `fmt` query parameter on a YouTube timedtext URL. */
    fun withFormat(baseUrl: String, fmt: String): String {
        val cleaned = baseUrl.replace(Regex("([?&])fmt=[^&]*"), "$1").replace("&&", "&").replace("?&", "?").trimEnd('&', '?')
        val sep = if (cleaned.contains('?')) '&' else '?'
        return "$cleaned${sep}fmt=$fmt"
    }

    /**
     * Parses YouTube `timedtext` `fmt=json3` payload into word-timed TTML karaoke lyrics.
     * Uses real segment offsets (`tOffsetMs`) when present; otherwise distributes each line's
     * duration smoothly across words/phonetic clusters like karaoke.
     */
    fun parseJson3ToTtml(json3: String): String? {
        val root = runCatching { InnerTube.json.parseToJsonElement(json3).jsonObject }.getOrNull() ?: return null
        val events = root["events"] as? JsonArray ?: return null
        val rawCues = ArrayList<CaptionCue>(events.size)

        for (ev in events) {
            val obj = ev as? JsonObject ?: continue
            val startMs = (obj["tStartMs"] as? JsonPrimitive)?.longOrNull ?: continue
            val durMs = (obj["dDurationMs"] as? JsonPrimitive)?.longOrNull ?: 0L
            val segs = obj["segs"] as? JsonArray ?: continue

            val parsedSegs = ArrayList<Pair<Long, String>>(segs.size)
            for (segEl in segs) {
                val segObj = segEl as? JsonObject ?: continue
                val utf8 = (segObj["utf8"] as? JsonPrimitive)?.contentOrNull ?: continue
                val offset = (segObj["tOffsetMs"] as? JsonPrimitive)?.longOrNull ?: 0L
                parsedSegs += (startMs + offset) to utf8
            }
            if (parsedSegs.isEmpty()) continue

            val fullRaw = parsedSegs.joinToString("") { it.second }
            val distinctOffsets = parsedSegs.filter { it.second.isNotBlank() }.map { it.first }.distinct().size
            val endMs = if (durMs > 0L) startMs + durMs else startMs + 4000L

            if (distinctOffsets >= 2 && !fullRaw.contains('\n')) {
                val cleanedText = cleanLyricText(fullRaw)
                if (cleanedText.isBlank() || nonLyricCue.matches(cleanedText)) continue
                val timedSegs = buildTimedSegmentsFromOffsets(parsedSegs, startMs, endMs)
                if (timedSegs.isNotEmpty()) {
                    rawCues += CaptionCue(startMs, endMs, cleanedText, timedSegs)
                    continue
                }
            }

            // Handle single or multi-line captions cleanly (split multi-line blocks proportionally).
            val subLines = fullRaw.split('\n').map(::cleanLyricText).filter { it.isNotBlank() && !nonLyricCue.matches(it) }
            if (subLines.isEmpty()) continue
            if (subLines.size == 1) {
                rawCues += CaptionCue(startMs, endMs, subLines[0], emptyList())
            } else {
                val totalWeight = subLines.sumOf { phoneticWeight(it) }.coerceAtLeast(1.0)
                val span = (endMs - startMs).coerceAtLeast(600L)
                var cursor = startMs
                subLines.forEachIndexed { idx, lineText ->
                    val share = phoneticWeight(lineText) / totalWeight
                    val subEnd = if (idx == subLines.lastIndex) endMs else (cursor + (span * share).toLong()).coerceAtLeast(cursor + 250L)
                    rawCues += CaptionCue(cursor, subEnd, lineText, emptyList())
                    cursor = subEnd
                }
            }
        }

        return finalizeCuesToTtml(rawCues)
    }

    /** Fallback parser for YouTube XML timedtext (`srv3` `<p t="..." d="...">` or legacy `<text start="..." dur="...">`). */
    fun parseXmlToTtml(xml: String): String? {
        if (!xml.contains("<p ") && !xml.contains("<text ")) return null
        val rawCues = ArrayList<CaptionCue>()

        val pRe = Regex("""<p\b([^>]*)>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
        val sRe = Regex("""<s\b([^>]*)>(.*?)</s>""", RegexOption.DOT_MATCHES_ALL)
        val pMatches = pRe.findAll(xml).toList()
        if (pMatches.isNotEmpty()) {
            for (m in pMatches) {
                val attrs = parseAttrs(m.groupValues[1])
                val startMs = attrs["t"]?.toLongOrNull() ?: continue
                val durMs = attrs["d"]?.toLongOrNull() ?: 4000L
                val endMs = startMs + durMs.coerceAtLeast(300L)
                val inner = m.groupValues[2]
                val sMatches = sRe.findAll(inner).toList()
                if (sMatches.size >= 2) {
                    val segPairs = sMatches.map { sm ->
                        val sa = parseAttrs(sm.groupValues[1])
                        val off = sa["t"]?.toLongOrNull() ?: 0L
                        (startMs + off) to decodeXml(sm.groupValues[2])
                    }
                    val full = cleanLyricText(segPairs.joinToString("") { it.second })
                    if (full.isNotBlank() && !nonLyricCue.matches(full)) {
                        val segs = if (segPairs.map { it.first }.distinct().size >= 2) {
                            buildTimedSegmentsFromOffsets(segPairs, startMs, endMs)
                        } else emptyList()
                        rawCues += CaptionCue(startMs, endMs, full, segs)
                    }
                } else {
                    val plain = decodeXml(inner.replace(Regex("<[^>]+>"), ""))
                    val lines = plain.split('\n').map(::cleanLyricText).filter { it.isNotBlank() && !nonLyricCue.matches(it) }
                    if (lines.size == 1) {
                        rawCues += CaptionCue(startMs, endMs, lines[0], emptyList())
                    } else if (lines.size > 1) {
                        val total = lines.sumOf { phoneticWeight(it) }.coerceAtLeast(1.0)
                        val span = (endMs - startMs).coerceAtLeast(600L)
                        var cursor = startMs
                        lines.forEachIndexed { i, line ->
                            val subEnd = if (i == lines.lastIndex) endMs else (cursor + (span * (phoneticWeight(line) / total)).toLong()).coerceAtLeast(cursor + 250L)
                            rawCues += CaptionCue(cursor, subEnd, line, emptyList())
                            cursor = subEnd
                        }
                    }
                }
            }
        } else {
            val textRe = Regex("""<text\b([^>]*)>(.*?)</text>""", RegexOption.DOT_MATCHES_ALL)
            for (m in textRe.findAll(xml)) {
                val attrs = parseAttrs(m.groupValues[1])
                val startSec = attrs["start"]?.toDoubleOrNull() ?: continue
                val durSec = attrs["dur"]?.toDoubleOrNull() ?: 4.0
                val startMs = (startSec * 1000.0).toLong().coerceAtLeast(0L)
                val endMs = startMs + (durSec * 1000.0).toLong().coerceAtLeast(300L)
                val plain = decodeXml(m.groupValues[2].replace(Regex("<[^>]+>"), ""))
                val lines = plain.split('\n').map(::cleanLyricText).filter { it.isNotBlank() && !nonLyricCue.matches(it) }
                if (lines.size == 1) {
                    rawCues += CaptionCue(startMs, endMs, lines[0], emptyList())
                } else if (lines.size > 1) {
                    val total = lines.sumOf { phoneticWeight(it) }.coerceAtLeast(1.0)
                    val span = (endMs - startMs).coerceAtLeast(600L)
                    var cursor = startMs
                    lines.forEachIndexed { i, line ->
                        val subEnd = if (i == lines.lastIndex) endMs else (cursor + (span * (phoneticWeight(line) / total)).toLong()).coerceAtLeast(cursor + 250L)
                        rawCues += CaptionCue(cursor, subEnd, line, emptyList())
                        cursor = subEnd
                    }
                }
            }
        }

        return finalizeCuesToTtml(rawCues)
    }

    /** Deduplicates, clamps overlapping cues, generates karaoke spans, and emits TTML. */
    private fun finalizeCuesToTtml(rawCues: List<CaptionCue>): String? {
        if (rawCues.size < MIN_LYRIC_LINES) return null
        val sorted = rawCues.sortedBy { it.startMs }
        val deduped = ArrayList<CaptionCue>(sorted.size)
        for (cue in sorted) {
            val prev = deduped.lastOrNull()
            // Skip exact duplicate rolling cues emitted right next to each other.
            if (prev != null && prev.text.equals(cue.text, ignoreCase = true) && cue.startMs - prev.startMs < 800L) {
                continue
            }
            deduped += cue
        }
        if (deduped.size < MIN_LYRIC_LINES) return null

        val sb = StringBuilder(deduped.size * 120)
        sb.append("""<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" itunes:timing="Word"><body><div>""")
        sb.append('\n')

        var written = 0
        for (i in deduped.indices) {
            val cue = deduped[i]
            val nextStart = deduped.getOrNull(i + 1)?.startMs
            val clampedEnd = when {
                nextStart != null && nextStart > cue.startMs + 250L -> minOf(cue.endMs, nextStart)
                cue.endMs > cue.startMs + 250L -> cue.endMs
                else -> cue.startMs + 2500L
            }.coerceAtMost(cue.startMs + MAX_LINE_DURATION_MS)

            val words = if (cue.segments.isNotEmpty()) {
                cue.segments.mapIndexed { idx, seg ->
                    val s = seg.startMs.coerceIn(cue.startMs, clampedEnd)
                    val e = if (idx == cue.segments.lastIndex) {
                        clampedEnd.coerceAtLeast(s + 80L)
                    } else {
                        seg.endMs.coerceIn(s + 50L, clampedEnd)
                    }
                    seg.copy(startMs = s, endMs = e)
                }
            } else {
                synthesizeKaraokeWords(cue.text, cue.startMs, clampedEnd)
            }
            if (words.isEmpty()) continue

            sb.append("<p begin=\"").append(formatTtmlSec(cue.startMs))
                .append("\" end=\"").append(formatTtmlSec(clampedEnd)).append("\">")
            words.forEachIndexed { wi, w ->
                sb.append("<span begin=\"").append(formatTtmlSec(w.startMs))
                    .append("\" end=\"").append(formatTtmlSec(w.endMs)).append("\">")
                    .append(escapeXml(w.text)).append("</span>")
                if (w.trailingSpace && wi < words.lastIndex) sb.append(' ')
            }
            sb.append("</p>\n")
            written++
        }

        if (written < MIN_LYRIC_LINES) return null
        sb.append("</div></body></tt>")
        return sb.toString()
    }

    /** Converts real YouTube per-segment `(absStartMs, rawText)` pairs into karaoke `TimedSegment`s. */
    private fun buildTimedSegmentsFromOffsets(
        segs: List<Pair<Long, String>>,
        lineStartMs: Long,
        lineEndMs: Long,
    ): List<TimedSegment> {
        val cleaned = segs.mapNotNull { (t, raw) ->
            val hadTrailingSpace = raw.endsWith(' ') || raw.endsWith('\t')
            val txt = decorativeNotes.replace(raw, "").replace('\n', ' ').replace(multiSpace, " ").trim()
            if (txt.isEmpty()) null else Triple(t.coerceAtLeast(lineStartMs), txt, hadTrailingSpace)
        }
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.mapIndexed { idx, (start, txt, space) ->
            val nextStart = cleaned.getOrNull(idx + 1)?.first ?: lineEndMs
            val end = maxOf(start + 60L, minOf(nextStart, lineEndMs))
            TimedSegment(start, end, txt, trailingSpace = space || (idx < cleaned.lastIndex && needsSpaceBetween(txt, cleaned[idx + 1].second)))
        }
    }

    /**
     * Distributes a line's `[startMs, endMs]` across natural sung tokens weighted by phonetic length
     * + punctuation pause + subtle phrase-ending elongation, creating fluid karaoke sweep timing.
     */
    private fun synthesizeKaraokeWords(text: String, startMs: Long, endMs: Long): List<TimedSegment> {
        val tokens = tokenizeForKaraoke(text)
        if (tokens.isEmpty()) return emptyList()
        val span = (endMs - startMs).coerceAtLeast(250L)
        if (tokens.size == 1) {
            return listOf(TimedSegment(startMs, endMs, tokens[0].first, trailingSpace = false))
        }

        val weights = DoubleArray(tokens.size) { i ->
            val base = phoneticWeight(tokens[i].first)
            // Slight sung elongation on the final word/syllable of a phrase for natural karaoke cadence
            // (also avoids synthetic equal-length blocks).
            val phraseCurve = if (i == tokens.lastIndex) 1.24 else if (i == 0) 0.94 else 1.0
            (base * phraseCurve).coerceAtLeast(0.45)
        }
        val totalWeight = weights.sum().coerceAtLeast(1.0)
        // Reserve a tiny 5% tail breath on long lines so the last word settles cleanly before the next line.
        val activeSpan = if (span > 1600L) (span * 0.96).toLong() else span

        val out = ArrayList<TimedSegment>(tokens.size)
        var accWeight = 0.0
        for (i in tokens.indices) {
            val wStart = startMs + ((accWeight / totalWeight) * activeSpan).toLong()
            accWeight += weights[i]
            val wEnd = if (i == tokens.lastIndex) {
                endMs.coerceAtLeast(wStart + 80L)
            } else {
                (startMs + ((accWeight / totalWeight) * activeSpan).toLong()).coerceAtLeast(wStart + 45L)
            }
            out += TimedSegment(wStart, wEnd, tokens[i].first, trailingSpace = tokens[i].second)
        }
        return out
    }

    /**
     * Splits a line into karaoke tokens `(tokenText, trailingSpace)`.
     * - Space-delimited languages (English, Korean, Spanish, etc.): split by spaces.
     * - Unspaced CJK (Japanese/Chinese): split into natural 1–2 character sung clusters.
     */
    private fun tokenizeForKaraoke(text: String): List<Pair<String, Boolean>> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val parts = trimmed.split(multiSpace).filter { it.isNotEmpty() }
        val result = ArrayList<Pair<String, Boolean>>(parts.size * 2)

        parts.forEachIndexed { partIdx, part ->
            val isLastPart = partIdx == parts.lastIndex
            if (isUnspacedCjkToken(part) && part.length >= 4) {
                val clusters = splitCjkClusters(part)
                clusters.forEachIndexed { ci, cluster ->
                    val trailingSpace = !isLastPart && ci == clusters.lastIndex
                    result += cluster to trailingSpace
                }
            } else {
                result += part to !isLastPart
            }
        }
        return result
    }

    private fun isUnspacedCjkToken(s: String): Boolean {
        var cjk = 0
        for (ch in s) {
            if (ch in '\u3040'..'\u30FF' || ch in '\u4E00'..'\u9FFF') cjk++
        }
        return cjk >= 3 && cjk * 2 >= s.length
    }

    /** Groups Japanese/Chinese text into natural 1–2 char sung units, attaching small kana & punctuation. */
    private fun splitCjkClusters(s: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            val sb = StringBuilder()
            sb.append(s[i++])
            // Pair up 2 normal chars so kanji+okurigana / kana pairs sweep smoothly.
            if (i < s.length && !isCjkPunctuation(s[i])) {
                sb.append(s[i++])
            }
            // Keep trailing small kana (ゃゅょっー) and punctuation glued to the preceding cluster.
            while (i < s.length && (isSmallKanaOrLong(s[i]) || isCjkPunctuation(s[i]))) {
                sb.append(s[i++])
            }
            out += sb.toString()
        }
        return out
    }

    private fun isSmallKanaOrLong(ch: Char): Boolean =
        ch in "ぁぃぅぇぉっゃゅょゎァィゥェォッャュョヮー"

    private fun isCjkPunctuation(ch: Char): Boolean =
        ch in "、。！？,.!?…」』）)]"

    /** Approximates sung syllable/phonetic duration weight of a word or cluster. */
    private fun phoneticWeight(token: String): Double {
        var weight = 0.0
        for (ch in token) {
            weight += when {
                ch in '\uAC00'..'\uD7AF' -> 1.35 // Korean Hangul syllable block
                ch in '\u4E00'..'\u9FFF' -> 1.45 // Kanji / Hanzi (often 1-2 morae)
                ch in '\u3040'..'\u30FF' -> if (isSmallKanaOrLong(ch)) 0.55 else 1.05 // Kana mora
                ch.isLetterOrDigit() -> 0.55 // Latin / Cyrillic / etc. character
                ch in ",、;:" -> 0.90 // Brief breath pause
                ch in ".。!?！？…" -> 1.15 // Phrase-end hold
                else -> 0.15
            }
        }
        return weight.coerceAtLeast(0.5)
    }

    private fun cleanLyricText(raw: String): String {
        val noNotes = decorativeNotes.replace(raw, " ")
        return multiSpace.replace(noNotes, " ").trim()
    }

    private fun needsSpaceBetween(a: String, b: String): Boolean {
        val last = a.lastOrNull() ?: return false
        val first = b.firstOrNull() ?: return false
        return last.code < 0x2E80 && first.code < 0x2E80
    }

    private fun parseAttrs(raw: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (m in xmlAttrRe.findAll(raw)) {
            map[m.groupValues[1]] = decodeXml(m.groupValues[2])
        }
        return map
    }

    private fun decodeXml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace(Regex("&#(\\d+);")) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun formatTtmlSec(ms: Long): String =
        String.format(Locale.ROOT, "%.3fs", ms.coerceAtLeast(0L) / 1000.0)

    private const val MIN_LYRIC_LINES = 3
    private const val MAX_LINE_DURATION_MS = 14_000L
}
