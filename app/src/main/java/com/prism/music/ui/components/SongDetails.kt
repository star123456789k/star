package com.prism.music.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.R
import com.prism.music.custom.CustomVideoDetails
import com.prism.music.custom.TimestampClickableText
import com.prism.music.custom.VideoExtraInfo
import com.prism.music.data.innertube.SongFacts
import com.prism.music.data.model.Song
import com.prism.music.tr
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A whole number as the phone's language writes it: "4,123,456,789". */
fun wholeNumber(n: Long, locale: Locale = Locale.getDefault()): String = java.text.NumberFormat.getIntegerInstance(locale).format(n)

/** A date as the phone's language writes it: "November 29, 2019". */
fun longDate(d: LocalDate, locale: Locale = Locale.getDefault()): String = d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))

/**
 * A song's plays, dates, YouTube chapters/timestamps, and video description (#211).
 * Shows what YouTube's answer really holds and the listener's own plays; anything missing has no row at all.
 */
@Composable
fun SongDetailsSheet(song: Song, onDismiss: () -> Unit) {
    val c = LocalContainer.current
    val context = LocalContext.current
    // As a picked version plays (#328): that recording's numbers, under that recording's name.
    val shown = com.prism.music.data.SongVersions.shownOf(song)
    val id = c.versions.streamedOf(song.id) ?: song.id
    PrismSheet(onDismiss) { _ ->
        // Asked from inside the sheet, whose content composes apart from this page: an answer can't arrive before what
        // shows it is watching for it (under test one did, and the spinner stayed).
        val facts by produceState<Result<SongFacts>?>(null, id) {
            value = withContext(Dispatchers.IO) { runCatching { c.ytm.songFacts(id) } }
        }
        val extraInfo by produceState<VideoExtraInfo?>(CustomVideoDetails.getCached(id), id, facts) {
            val fallbackDesc = facts?.getOrNull()?.description
            if (!fallbackDesc.isNullOrBlank()) {
                CustomVideoDetails.seedDescription(id, fallbackDesc)
            }
            value = CustomVideoDetails.load(c.innerTube, id, fallbackDescription = fallbackDesc)
        }
        // Your own plays need no network, and count what Replay counts.
        val mine by produceState(0, song.id) {
            value = withContext(Dispatchers.IO) { runCatching { c.db.counted().songPlays(c.imports.countedOrigins(), song.id) }.getOrDefault(0) }
        }

        val seekToTimestamp: (Long, String) -> Unit = { ms, label ->
            val playing = c.player.currentSong.value
            val playingId = playing?.let { c.versions.streamedOf(it.id) ?: it.id }
            if (playing != null && (playing.id == song.id || playingId == id)) {
                c.player.seekTo(ms)
                Toast.makeText(context, "$label 으로 이동", Toast.LENGTH_SHORT).show()
            } else {
                c.player.playSingleFrom(song, ms)
                Toast.makeText(context, "${shown.title} · $label 재생", Toast.LENGTH_SHORT).show()
            }
        }

        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text(tr(R.string.song_details), style = MaterialTheme.typography.titleLarge)
                Text(listOf(shown.title, shown.artistText).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val r = facts
            val f = r?.getOrNull()
            val description = extraInfo?.description?.takeIf { it.isNotBlank() } ?: f?.description?.takeIf { it.isNotBlank() }
            val chapters = remember(extraInfo, description) {
                extraInfo?.chapters.orEmpty().ifEmpty { CustomVideoDetails.extractChaptersFromDescription(description) }
            }

            if (r == null && extraInfo == null) PrismSpinner(Modifier.size(22.dp), stroke = 2.dp)
            f?.count?.let { DetailRow(if (shown.isVideo) tr(R.string.song_details_views) else tr(R.string.song_details_plays), wholeNumber(it)) }
            f?.releasedOn?.let { DetailRow(tr(R.string.song_details_released), longDate(it)) }
            // When the upload went up isn't when the song came out, so it isn't called that.
            if (f?.releasedOn == null) f?.publishedOn?.let { DetailRow(tr(R.string.song_details_on_youtube_since), longDate(it)) }
            if (mine > 0) DetailRow(tr(R.string.song_details_your_plays), wholeNumber(mine.toLong()))

            // 유튜브 영상 챕터 / 타임스탬프 (누르면 즉시 이동)
            if (chapters.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Eyebrow("타임스탬프 · 챕터 (${chapters.size})")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f))
                            .border(
                                0.75.dp,
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                RoundedCornerShape(14.dp),
                            )
                            .padding(vertical = 6.dp, horizontal = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        chapters.forEach { ch ->
                            val tsText = CustomVideoDetails.formatTimestamp(ch.startMs)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { seekToTimestamp(ch.startMs, tsText) }
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                                        .padding(horizontal = 7.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        text = tsText,
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = ch.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            // 유튜브 영상 설명란 (내부 타임스탬프 자동 감지 및 클릭 이동 지원)
            if (!description.isNullOrBlank()) {
                var descExpanded by remember(id) { mutableStateOf(false) }
                val isLong = remember(description) { description.length > 280 || description.count { it == '\n' } >= 7 }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Eyebrow("영상 설명")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f))
                            .border(
                                0.75.dp,
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                                RoundedCornerShape(14.dp),
                            )
                            .padding(14.dp),
                    ) {
                        TimestampClickableText(
                            text = description,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.5.sp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f),
                            linkColor = MaterialTheme.colorScheme.primary,
                            maxLines = if (descExpanded || !isLong) Int.MAX_VALUE else 8,
                            overflow = TextOverflow.Ellipsis,
                            onTimestampClick = seekToTimestamp,
                        )
                        if (isLong) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = if (descExpanded) "설명 접기" else "전체 설명 보기",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { descExpanded = !descExpanded }
                                    .padding(vertical = 3.dp, horizontal = 2.dp),
                            )
                        }
                    }
                }
            }

            if (r?.isFailure == true && description.isNullOrBlank() && chapters.isEmpty()) {
                Text(tr(R.string.song_details_couldnt_load), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (f?.isEmpty == true && description.isNullOrBlank() && chapters.isEmpty() && mine == 0) {
                Text(tr(R.string.song_details_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Eyebrow(label)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
