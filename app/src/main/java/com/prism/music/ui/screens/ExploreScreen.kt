package com.prism.music.ui.screens

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.R
import com.prism.music.custom.CustomAppleMusicCharts
import com.prism.music.data.innertube.ChartCountry
import com.prism.music.data.innertube.Explore
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.BrowseItem
import com.prism.music.data.model.MoodItem
import com.prism.music.data.model.Shelf
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.playback.QueueKind
import com.prism.music.playback.QueueSource
import com.prism.music.tr
import com.prism.music.ui.Load
import com.prism.music.ui.LocalNavigator
import com.prism.music.ui.Routes
import com.prism.music.ui.components.Artwork
import com.prism.music.ui.components.ErrorState
import com.prism.music.ui.components.ItemCarousel
import com.prism.music.ui.components.LoadingState
import com.prism.music.ui.components.PrismChip
import com.prism.music.ui.components.PrismSheet
import com.prism.music.ui.components.SectionHeader
import com.prism.music.ui.components.Segmented
import com.prism.music.ui.components.SongActionsSheet
import com.prism.music.ui.components.SongRow
import com.prism.music.ui.components.SubPage
import com.prism.music.ui.rememberLoad
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalUi
import com.prism.music.ui.theme.PrismIcons
import kotlinx.coroutines.launch

/** How many mood and genre tiles the page shows before "See all". */
private const val MOOD_TILES = 12
private const val SONG_ROWS = 6
private const val CHART_SONG_ROWS = 10

private enum class ChartPlatform(val label: String) {
    YOUTUBE("YouTube Music"),
    APPLE("Apple Music"),
}

/**
 * Explore (1.8.2): YouTube Music's charts & Apple Music's real-time charts by country (both play via YouTube Music),
 * plus moods, genres, new releases and trending.
 */
@Composable
fun ExploreScreen(bottomPadding: Dp) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // For this visit: which country's charts to look at is no setting. Null: the one YouTube picks for the listener.
    var platform by rememberSaveable { mutableStateOf(ChartPlatform.YOUTUBE) }
    var country by rememberSaveable { mutableStateOf<String?>(null) }
    var appleCountry by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var appleVisibleCount by rememberSaveable(appleCountry) { mutableIntStateOf(25) }
    var resolvingTrackId by remember { mutableStateOf<String?>(null) }
    var resolvingAlbumId by remember { mutableStateOf<String?>(null) }
    var appleMenuSong by remember { mutableStateOf<Song?>(null) }

    val explore = rememberLoad("explore") { c.ytm.explore() }
    val charts = rememberLoad("charts:$country") { c.ytm.charts(country) }
    val appleCharts = rememberLoad("appleCharts:${appleCountry ?: country}") {
        CustomAppleMusicCharts.loadCharts(c.http, appleCountry ?: country)
    }
    val nav = LocalNavigator.current
    val open: (BrowseItem) -> Unit = { item -> nav.open(item) { c.player.playSingle(it.song) } }
    val failedBoth = platform == ChartPlatform.YOUTUBE && explore.state is Load.Err && charts.state is Load.Err

    fun playAppleTrack(track: CustomAppleMusicCharts.AppleChartSong) {
        if (resolvingTrackId != null) return
        resolvingTrackId = track.id
        scope.launch {
            val matched = CustomAppleMusicCharts.resolveToYouTubeSong(c.ytm, track)
            resolvingTrackId = null
            if (matched != null) {
                c.player.playSingle(matched)
            } else {
                Toast.makeText(context, "YouTube Music에서 '${track.title}' 음원을 찾지 못했습니다.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun openAppleTrackMenu(track: CustomAppleMusicCharts.AppleChartSong) {
        if (resolvingTrackId != null) return
        resolvingTrackId = track.id
        scope.launch {
            val matched = CustomAppleMusicCharts.resolveToYouTubeSong(c.ytm, track)
            resolvingTrackId = null
            if (matched != null) {
                appleMenuSong = matched
            } else {
                Toast.makeText(context, "YouTube Music에서 '${track.title}' 음원을 찾지 못했습니다.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun openAppleAlbum(album: CustomAppleMusicCharts.AppleChartAlbum) {
        if (resolvingAlbumId != null) return
        resolvingAlbumId = album.id
        scope.launch {
            val matched = CustomAppleMusicCharts.resolveToYouTubeAlbum(c.ytm, album)
            resolvingAlbumId = null
            if (matched != null) {
                nav.go(Routes.album(matched.id))
            } else {
                Toast.makeText(context, "YouTube Music에서 '${album.title}' 앨범을 찾지 못했습니다.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    SubPage(tr(R.string.explore), bottomPadding, Modifier.testTag("explore")) {
        item("platformTabs") {
            Segmented(
                options = ChartPlatform.entries,
                selected = platform,
                label = { it.label },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            ) { platform = it }
        }

        if (platform == ChartPlatform.APPLE) {
            when (val s = appleCharts.state) {
                Load.Loading -> item("appleChartsLoading") { LoadingState() }
                is Load.Err -> item("appleChartsFailed") { ErrorState(s.message) { appleCharts.reload(false) } }
                is Load.Ok -> {
                    val page = s.value
                    item("appleChartsHeader") {
                        SectionHeader("Apple Music 차트", strapline = "${page.countryName} 실시간 인기 순위 · YT Music 재생")
                        Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp)) {
                            PrismChip(false, { picking = true }, page.countryName, icon = PrismIcons.ChevronDown)
                        }
                    }

                    if (page.topSongs.isNotEmpty()) {
                        item("appleSongsTitle") {
                            SectionHeader("인기곡 Top ${page.topSongs.size}", strapline = "곡을 탭하면 YouTube Music으로 바로 재생됩니다")
                        }
                        val shown = page.topSongs.take(appleVisibleCount)
                        items(shown.size, key = { i -> "appleSong:${page.countryCode}:${shown[i].id}:$i" }) { i ->
                            val track = shown[i]
                            AppleChartSongRow(
                                track = track,
                                loading = resolvingTrackId == track.id,
                                onClick = { playAppleTrack(track) },
                                onMore = { openAppleTrackMenu(track) },
                            )
                        }
                        if (appleVisibleCount < page.topSongs.size) {
                            item("appleSongsMore") {
                                val nextCount = minOf(appleVisibleCount + 25, page.topSongs.size)
                                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    PrismChip(
                                        selected = false,
                                        onClick = { appleVisibleCount = nextCount },
                                        label = "${appleVisibleCount + 1}~${nextCount}위 더 보기 (총 ${page.topSongs.size}곡)",
                                        icon = PrismIcons.ChevronDown,
                                    )
                                }
                            }
                        }
                    }

                    if (page.topAlbums.isNotEmpty()) {
                        item("appleAlbumsTitle") {
                            SectionHeader("Apple Music 인기 앨범", strapline = "${page.countryName} Top ${page.topAlbums.size}")
                        }
                        item("appleAlbumsRow") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(page.topAlbums, key = { "appleAlbum:${page.countryCode}:${it.id}" }) { album ->
                                    AppleChartAlbumCard(
                                        album = album,
                                        loading = resolvingAlbumId == album.id,
                                        onClick = { openAppleAlbum(album) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            return@SubPage
        }

        if (failedBoth) {
            item("failed") { ErrorState((charts.state as Load.Err).message) { charts.reload(false); explore.reload(false) } }
            return@SubPage
        }
        when (val s = charts.state) {
            Load.Loading -> item("chartsLoading") { LoadingState() }
            is Load.Err -> item("chartsFailed") { ErrorState(s.message) { charts.reload(false) } }
            is Load.Ok -> {
                val page = s.value
                item("chartsHeader") {
                    SectionHeader(tr(R.string.explore_charts))
                    if (page.countries.size > 1) Box(Modifier.padding(horizontal = 16.dp).padding(bottom = 4.dp)) {
                        PrismChip(false, { picking = true }, page.selected?.name ?: tr(R.string.explore_pick_country), icon = PrismIcons.ChevronDown)
                    }
                }
                exploreShelves(page.shelves, "chart", open)
                if (page.shelves.isEmpty()) item("chartsNone") {
                    Text(
                        tr(R.string.explore_no_charts), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }
        }
        when (val s = explore.state) {
            Load.Loading -> item("exploreLoading") { LoadingState() }
            is Load.Err -> item("exploreFailed") { ErrorState(s.message) { explore.reload(false) } }
            is Load.Ok -> exploreShelves(s.value, "explore", open)
        }
    }

    if (picking) {
        if (platform == ChartPlatform.APPLE) {
            val page = (appleCharts.state as? Load.Ok)?.value
            val list = page?.countries ?: CustomAppleMusicCharts.countries()
            CountrySheet(list, page?.countryCode, onDismiss = { picking = false }) {
                appleCountry = it.code
                picking = false
            }
        } else {
            val page = (charts.state as? Load.Ok)?.value
            CountrySheet(page?.countries.orEmpty(), page?.selected?.code, onDismiss = { picking = false }) {
                country = it.code
                picking = false
            }
        }
    }

    appleMenuSong?.let { s ->
        SongActionsSheet(s) { appleMenuSong = null }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppleChartSongRow(
    track: CustomAppleMusicCharts.AppleChartSong,
    loading: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val ui = LocalUi.current
    val pseudoSong = remember(track.id, track.title, track.artist) {
        Song(
            id = "apple_${track.id}",
            title = track.title,
            artists = listOf(ArtistRef(track.artist)),
            thumbnail = track.artworkUrl,
            explicit = track.explicit,
        )
    }
    val translatedTitle = com.prism.music.custom.CustomTitleTranslator.rememberListTranslatedTitle(pseudoSong)
    val titleTransScale = com.prism.music.custom.CustomSettings.rememberTitleTranslationScale()

    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onMore)
            .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            track.rank.toString(),
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = if (track.rank <= 3) FontWeight.Bold else FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = if (track.rank <= 3) scheme.primary else scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(30.dp),
        )
        Spacer(Modifier.width(6.dp))
        Box(contentAlignment = Alignment.Center) {
            Artwork(track.artworkUrl, Modifier.size(48.dp), ui.songArt, size = 226)
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.2.dp,
                    color = scheme.primary,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        if (!translatedTitle.isNullOrBlank()) {
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurface,
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (track.explicit) {
                        Icon(PrismIcons.Explicit, tr(R.string.explicit), Modifier.size(13.dp).padding(end = 3.dp), tint = scheme.onSurfaceVariant)
                    }
                    val listTransSize = (12.5f * titleTransScale.coerceIn(0.75f, 1.35f)).sp
                    Text(
                        translatedTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = listTransSize,
                            lineHeight = listTransSize * 1.25f,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = scheme.onSurface.copy(alpha = 0.78f),
                        modifier = Modifier.weight(1f),
                    )
                    if (track.artist.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            track.artist,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.widthIn(max = 128.dp),
                        )
                    }
                }
            }
        } else {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (track.explicit) {
                        Icon(PrismIcons.Explicit, tr(R.string.explicit), Modifier.size(13.dp).padding(end = 3.dp), tint = scheme.onSurfaceVariant)
                    }
                    Text(
                        track.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurface,
                    )
                }
                if (track.artist.isNotBlank()) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        track.artist,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.widthIn(max = 148.dp),
                    )
                }
            }
        }
        IconButton(onClick = onMore, modifier = Modifier.size(36.dp)) {
            Icon(PrismIcons.More, tr(R.string.more), tint = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AppleChartAlbumCard(
    album: CustomAppleMusicCharts.AppleChartAlbum,
    loading: Boolean,
    onClick: () -> Unit,
) {
    val ui = LocalUi.current
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .width(142.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(bottom = 4.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Artwork(album.artworkUrl, Modifier.size(142.dp), ui.albumArt, size = 544)
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.6.dp,
                    color = scheme.primary,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "${album.rank}. ${album.title}",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            album.artist,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Each shelf as what it holds: mood tiles, song rows, or a row of cards. Keys go by place, as titles can repeat (#346). */
private fun LazyListScope.exploreShelves(shelves: List<Shelf>, name: String, open: (BrowseItem) -> Unit) {
    shelves.forEachIndexed { place, shelf ->
        if (Explore.isMoods(shelf)) {
            val tiles = shelf.items.filterIsInstance<MoodItem>().filter { !com.prism.music.data.meta.Genres.isRegional(it.title) }
            if (tiles.isEmpty()) return@forEachIndexed
            item(key = "$name:$place:h") {
                val nav = LocalNavigator.current
                SectionHeader(shelf.title, onMore = { nav.go(Routes.MOODS) })
            }
            tiles.take(MOOD_TILES).chunked(2).forEachIndexed { r, pair ->
                item(key = "$name:$place:$r") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { mood -> PrismMoodTile(mood, Modifier.weight(1f)) { open(mood) } }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            return@forEachIndexed
        }
        item(key = "$name:$place:h") {
            val nav = LocalNavigator.current
            SectionHeader(shelf.title, strapline = shelf.strapline, onMore = shelf.moreBrowseId?.let { id ->
                { if (id.startsWith("VL")) nav.go(Routes.playlist(id)) else nav.go(Routes.browse(id, shelf.moreParams, shelf.title)) }
            })
        }
        val songs = shelf.items.filterIsInstance<SongItem>().map { it.song }
        val asRankedRows = songs.size == shelf.items.size && (shelf.rows || songs.none { it.isVideo })
        if (asRankedRows) {
            val limit = if (name == "chart") CHART_SONG_ROWS else SONG_ROWS
            items(songs.take(limit).size, key = { i -> "$name:$place:$i:" + songs[i].id }) { i ->
                val c = LocalContainer.current
                SongRow(
                    songs[i],
                    index = if (name == "chart") i + 1 else null,
                ) { c.player.playTapped(songs, i, QueueSource(QueueKind.OTHER, shelf.title)) }
            }
        } else {
            item(key = "$name:$place:c") { ItemCarousel(shelf.items, open) }
        }
    }
}

@Composable
private fun CountrySheet(countries: List<ChartCountry>, selected: String?, onDismiss: () -> Unit, onPick: (ChartCountry) -> Unit) {
    PrismSheet(onDismiss = onDismiss) {
        Text(tr(R.string.explore_pick_country), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 22.dp))
        LazyColumn(Modifier.heightIn(max = 560.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp)) {
            items(countries, key = { it.code }) { country ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(country) }.padding(horizontal = 22.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(country.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    if (country.code == selected) Icon(PrismIcons.Check, tr(R.string.chosen), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
