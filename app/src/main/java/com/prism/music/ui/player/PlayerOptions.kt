package com.prism.music.ui.player

import com.prism.music.R
import com.prism.music.data.prefs.CanvasPrefs
import com.prism.music.tr
import com.prism.music.ui.theme.PrismIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.custom.CustomLiquidGlass.extendedGlassRim
import com.prism.music.data.model.Song
import com.prism.music.data.prefs.MenuAction
import com.prism.music.data.prefs.MenuGroup
import com.prism.music.data.prefs.PerformancePart
import com.prism.music.data.prefs.PlayerButton
import com.prism.music.data.prefs.VisualizerStyle
import com.prism.music.data.prefs.episodeMenuFromPlayer
import com.prism.music.data.prefs.menuFolds
import com.prism.music.data.prefs.menuFromPlayer
import com.prism.music.data.prefs.menuLayout
import com.prism.music.ui.LocalNavigator
import com.prism.music.ui.Routes
import com.prism.music.ui.components.ActionGroup
import com.prism.music.data.shown
import com.prism.music.ui.components.ActionHeader
import com.prism.music.ui.components.ActionItem
import com.prism.music.ui.components.ActionSheet
import com.prism.music.ui.components.Eyebrow
import com.prism.music.ui.components.PlaylistPicker
import com.prism.music.ui.components.QuickActions
import com.prism.music.ui.components.SheetIconButton
import com.prism.music.ui.components.pane
import com.prism.music.ui.components.runAction
import com.prism.music.ui.components.shareTarget
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalUi
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The player's ⋯ menu, in the app's frosted look (the song's cover as frosted glass): like and share up top, four quick
 * tiles, then This song, Lyrics, Playing and Help (1.8.0). What the listener hid with "Edit this menu" folds under "More"
 * at the end, never gone; "Player settings" and "Edit this menu" always stay. What the player's hidden parts did (its
 * lyrics and queue buttons, previous / next…) shows under Playing, so hiding a part never takes a feature away.
 */
@Composable
fun PlayerOptionsSheet(
    song: Song,
    hasCanvas: Boolean,
    statsShown: Boolean,
    hasNext: Boolean,
    onLyricsSource: () -> Unit,
    onLyricsTiming: () -> Unit,
    onRedownloadLyrics: () -> Unit,
    onToggleStats: () -> Unit,
    onSleepTimer: () -> Unit,
    onCollapse: () -> Unit,
    /** Speed & pitch for songs (1.7.8, R12). */
    onSpeedPitch: () -> Unit = {},
    /** The lyrics have lines in a script other than Latin letters: romanizing them is offered. */
    romanizable: Boolean = false,
    onSing: () -> Unit = {},
    // What the player's hidden parts did (1.8.0).
    onOpenLyrics: () -> Unit = {},
    onOpenQueue: () -> Unit = {},
    videoMode: Boolean = false,
    videoAvailable: Boolean = false,
    onVideoMode: (Boolean) -> Unit = {},
    onButton: (PlayerButton) -> Unit = {},
    /** 1.8.6: the loop from the song's music video the player shows now, if that is what it shows. */
    shownClip: com.prism.music.data.canvas.VideoClip? = null,
    onDismiss: () -> Unit,
) {
    val c = LocalContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val liked by c.library.likedIds.collectAsState()
    val downloads by c.downloadState.collectAsState()
    val videos by c.videoState.collectAsState()
    // The song's two Canvas switches: its animated cover off ([hidden]), its loop from the music video off ([hiddenLoops]).
    val hidden by c.canvas.hidden.collectAsState()
    val hiddenLoops by c.canvas.hiddenLoops.collectAsState()
    val hiddenSpotify by c.canvas.hiddenSpotify.collectAsState()
    val saved by c.canvas.saved.collectAsState()
    val sleepAt by c.player.sleepAt.collectAsState()
    val sleepEnd by c.player.sleepEndOfSong.collectAsState()
    val together by c.together.state.collectAsState()
    val disliked by c.library.dislikedIds.collectAsState()
    var pickPlaylist by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    // 1.8.6 Canvas for this song: its row (a loop from the video, the listener's "Use:"), and the two sheets it opens.
    val clipChanges by c.canvasClips.changes.collectAsState()
    val clipRow by androidx.compose.runtime.produceState<com.prism.music.data.db.CanvasClipEntity?>(null, song.id, clipChanges) { value = c.canvasClips.row(song.id) }
    var canvasParts by remember { mutableStateOf(false) }
    var canvasUse by remember { mutableStateOf(false) }
    var canvasVideos by remember { mutableStateOf(false) }

    var outputs by remember { mutableStateOf(false) }
    var credits by remember { mutableStateOf(false) }
    if (credits) { com.prism.music.ui.components.SongCreditsSheet(song) { credits = false; onDismiss() }; return }
    var details by remember { mutableStateOf(false) }
    if (details) { com.prism.music.ui.components.SongDetailsSheet(song) { details = false; onDismiss() }; return }
    var versions by remember { mutableStateOf(false) }
    val picks by c.versions.picks.collectAsState()
    if (versions) { com.prism.music.ui.components.SongVersionsSheet(song) { versions = false; onDismiss() }; return }
    // #305: the song's own cover, in the menu's place.
    var coverPick by remember { mutableStateOf(false) }
    if (coverPick) { com.prism.music.ui.components.CoverPickSheet(com.prism.music.ui.components.CoverFor.OfSong(song, c.covers.songKey(song.id))) { coverPick = false; onDismiss() }; return }
    var editSortArtist by remember { mutableStateOf(false) }
    if (editSortArtist) { com.prism.music.custom.SortArtistEditSheet(song) { editSortArtist = false; onDismiss() }; return }
    val sortArtistVersion = com.prism.music.custom.CustomArtistSortStore.rememberVersion()
    val customSortArtist = remember(song.id, sortArtistVersion) { com.prism.music.custom.CustomArtistSortStore.getOverrideDisplay(context, song) }
    var editTranslatedTitle by remember { mutableStateOf(false) }
    if (editTranslatedTitle) { com.prism.music.custom.TranslatedTitleEditSheet(song) { editTranslatedTitle = false; onDismiss() }; return }
    var showLyricsDisplay by remember { mutableStateOf(false) }
    if (showLyricsDisplay) { com.prism.music.custom.LyricsQuickSizeSheet { showLyricsDisplay = false; onDismiss() }; return }
    val titleCacheVersion = com.prism.music.custom.CustomTitleTranslator.rememberCacheVersion()
    if (pickPlaylist) { PlaylistPicker(song) { pickPlaylist = false; onDismiss() }; return }
    var tagging by remember { mutableStateOf(false) }
    if (tagging) { com.prism.music.ui.components.TagPicker(listOf(song), song.title) { tagging = false; onDismiss() }; return }
    val songTags by remember(song.id) { c.tags.tagsOf(song.id) }.collectAsState(emptyList())
    // Speakers and TVs, from the menu too (Reddit 1.7: "where's the cast button?").
    if (outputs) {
        val profile by c.account.profile.collectAsState()
        val name = (profile?.name ?: c.settings.current.accountName).trim().split(" ").firstOrNull()?.takeIf { it.isNotBlank() }?.let { tr(R.string.s_phone, it) } ?: tr(R.string.this_phone)
        OutputPickerSheet(name) { outputs = false; onDismiss() }
        return
    }
    if (sharing) { com.prism.music.ui.components.ShareSheet(song.shareTarget()) { sharing = false; onDismiss() }; return }
    // Edit this menu, in its place; done, the menu comes back as it now is.
    if (editing) { MenuEditorSheet { editing = false }; return }
    if (canvasParts) { CanvasPartsSheet(song) { canvasParts = false; onDismiss() }; return }
    if (canvasVideos) { CanvasVideosSheet(song, clipRow?.videoId) { canvasVideos = false; onDismiss() }; return }
    if (canvasUse) { CanvasUseSheet(song, canvasUseNow(c.settings.current, clipRow, spotifys = c.canvas.spotifyAsked() && song.id !in hiddenSpotify && c.canvas.cached(song, spotifyOk = true, prismOk = false) != null)) { canvasUse = false; onDismiss() }; return }

    val isLiked = song.id in liked
    val dl = downloads[song.id]
    val downloaded = dl?.state == androidx.media3.exoplayer.offline.Download.STATE_COMPLETED
    fun toast(text: String) = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    val sleepMin = if (sleepAt > 0) ((sleepAt - System.currentTimeMillis()) / 60_000).coerceAtLeast(0) + 1 else 0
    val sleeping = sleepAt > 0 || sleepEnd
    val inSession = together !is com.prism.music.playback.together.TogetherState.Idle
    val downloadItem = ActionItem(
        if (downloaded) PrismIcons.DownloadDone else PrismIcons.Download, tr(R.string.download),
        value = when { downloaded -> tr(R.string.downloaded); dl != null -> "${dl.percent.toInt().coerceAtLeast(0)}%"; else -> null },
        active = downloaded, keepOpen = true,
    ) { if (dl != null) c.downloads.remove(song.id) else c.downloads.download(song) }
    val sleepItem = ActionItem(
        PrismIcons.Moon, tr(R.string.sleep_timer),
        value = when { sleepEnd -> tr(R.string.song_end); sleepAt > 0 -> tr(R.string.min, sleepMin); else -> null },
        active = sleeping, onClick = onSleepTimer,
    )

    val speed by c.player.episodeSpeed.collectAsState()
    val statsItem = ActionItem(PrismIcons.Stats, tr(R.string.stats_for_nerds), active = statsShown, onClick = onToggleStats)
    if (song.isEpisode) {
        val speeds = EPISODE_SPEEDS
        val episode = listOfNotNull(
            ActionItem(
                PrismIcons.Speed, tr(R.string.playback_speed_2), value = "${speed.toString().removeSuffix(".0")}×", active = speed != 1f, keepOpen = true,
            ) { c.player.setEpisodeSpeed(speeds[(speeds.indexOf(speed) + 1) % speeds.size]) },
            song.podcastId?.let { id -> ActionItem(PrismIcons.Podcasts, tr(R.string.go_to_podcast)) { onCollapse(); nav.go(Routes.podcast(id)) } },
            // What the episode's hidden row did (1.8.0): its queue.
            if (MenuAction.OPEN_QUEUE in c.settings.flow.collectAsState().value.episodeMenuFromPlayer())
                ActionItem(PrismIcons.Queue, tr(R.string.up_next), onClick = onOpenQueue) else null,
            statsItem,
        )
        ActionSheet(com.prism.music.data.PlaylistCovers.artOf(song), onDismiss) { close ->
            ActionHeader(com.prism.music.data.PlaylistCovers.artOf(song), song.shown.title, song.shown.artistText) {
                // (A feed's episode has no address on YouTube to share, and doesn't download.)
                if (!song.isRss) SheetIconButton(PrismIcons.Share, tr(R.string.share)) { sharing = true }
            }
            // An episode has no radio and goes in no playlist: download and sleep.
            QuickActions(listOfNotNull(downloadItem.takeIf { !song.isRss }, sleepItem.tile(MenuAction.SLEEP))) { runAction(it, close) }
            ActionGroup(tr(R.string.episode), episode) { runAction(it, close) }
        }
        return
    }

    val settings = c.settings.flow.collectAsState().value
    val translating = settings.lyrics.translate
    // Says which language, so turning it on for a song already in it explains itself.
    val translateInto = translateTargetName(settings)
    val singOn = c.sing.on.collectAsState().value
    val djOn = c.dj.on.collectAsState().value
    val cover = com.prism.music.data.canvas.CanvasRepository.albumKey(song)
    val musicSpeed by c.player.musicSpeed.collectAsState()
    val musicPitch by c.player.musicPitch.collectAsState()
    val local = song.isLocal
    val fromPlayer = settings.menuFromPlayer().toSet()

    // Every action this song has, by what it is ("Go to" one row per artist). A file on the phone has no radio, download,
    // music video or speed (a Prism playlist is fine).
    val items = linkedMapOf<MenuAction, List<ActionItem>>()
    fun put(a: MenuAction, item: ActionItem?) { if (item != null) items[a] = listOf(item) }
    // This song
    put(MenuAction.ADD_TO_PLAYLIST, ActionItem(PrismIcons.PlaylistAdd, tr(R.string.add_to_playlist), keepOpen = true) { pickPlaylist = true })
    put(MenuAction.TAGS, ActionItem(PrismIcons.Tag, tr(R.string.add_a_tag), value = com.prism.music.ui.components.tagsValue(songTags), active = songTags.isNotEmpty(), keepOpen = true) { tagging = true })
    if (!local) put(MenuAction.RADIO, ActionItem(PrismIcons.Radio, tr(R.string.start_radio)) { c.player.playRadio(song, announce = true) })
    if (!local) put(MenuAction.DOWNLOAD, downloadItem)
    put(MenuAction.ALBUM, song.shown.album?.id?.let { id -> ActionItem(PrismIcons.Album, tr(R.string.go_to_album)) { onCollapse(); nav.go(Routes.album(id)) } })
    com.prism.music.ui.components.goToArtists(song) { route -> onCollapse(); nav.go(route) }.takeIf { it.isNotEmpty() }?.let { items[MenuAction.ARTIST] = it }
    if (!song.isEpisode && !local && !song.isLive) put(MenuAction.CREDITS, ActionItem(PrismIcons.Info, tr(R.string.song_credits), keepOpen = true) { credits = true })
    // As in the song menu: YouTube has nothing to say about the listener's own uploads.
    if (!song.isEpisode && !local && !song.isLive && !song.isUpload) put(MenuAction.DETAILS, ActionItem(PrismIcons.Replay, tr(R.string.song_details), keepOpen = true) { details = true })
    // Another recording in its place (Reddit 1.7.9: an album song played as someone's cover).
    if (!local && !song.isLive && together !is com.prism.music.playback.together.TogetherState.Guest) put(
        MenuAction.VERSION, ActionItem(PrismIcons.SwapVertical, tr(R.string.play_a_different_version), active = song.id in picks, keepOpen = true) { versions = true },
    )
    // #305: a cover of the listener's choosing (a photo, another version's, or back to its own).
    if (!song.isLive) put(MenuAction.COVER, ActionItem(PrismIcons.Photo, tr(R.string.change_cover), active = c.covers.custom(c.covers.songKey(song.id)) != null, keepOpen = true) { coverPick = true })
    put(
        MenuAction.NOT_FOR_ME,
        if (song.id in disliked) ActionItem(PrismIcons.ThumbDownFilled, tr(R.string.not_for_me), active = true, keepOpen = true) { c.library.setDisliked(song, false) }
        else ActionItem(PrismIcons.ThumbDown, tr(R.string.not_for_me)) {
            c.library.setDisliked(song, true)
            toast(tr(R.string.got_it_prism_will_steer_clear))
            if (hasNext) c.player.next()
        },
    )
    // Lyrics
    put(MenuAction.LYRICS_SOURCE, ActionItem(PrismIcons.Lyrics, tr(R.string.lyrics_source), onClick = onLyricsSource))
    put(MenuAction.LYRICS_TIMING, ActionItem(PrismIcons.Timer, tr(R.string.lyrics_timing), onClick = onLyricsTiming))
    put(
        MenuAction.TRANSLATE,
        ActionItem(PrismIcons.Translate, tr(R.string.translate_lyrics), value = if (translating) tr(R.string.into, translateInto) else tr(R.string.off), active = translating, keepOpen = true) {
            c.settings.setLyricsTranslate(!translating)
        },
    )
    // This song in Latin letters, or not (whatever Settings → Lyrics says for songs in general).
    if (romanizable) {
        val romanOn = romanizeMode(song.id) != com.prism.music.data.prefs.RomanizeMode.OFF
        put(MenuAction.ROMANIZE, ActionItem(PrismIcons.Romanize, tr(R.string.romanize_lyrics), value = if (romanOn) tr(R.string.on_2) else tr(R.string.off), active = romanOn, keepOpen = true) {
            c.romanizer.setOverride(song.id, !romanOn)
        })
    }
    put(MenuAction.LYRICS_AGAIN, ActionItem(PrismIcons.Refresh, tr(R.string.download_lyrics_again)) { onRedownloadLyrics(); toast(tr(R.string.downloading_lyrics_again)) })
    // Into your own FLAC / MP3 file, for other players (#16).
    if (local || c.downloads.downloads.value[song.id]?.lossless == true) put(MenuAction.LYRICS_INTO_FILE, ActionItem(PrismIcons.Download, tr(R.string.save_lyrics_into_the_file)) { c.lyricsToFiles.request(listOf(song)) })
    // Playing: first what the player's hidden parts did.
    if (MenuAction.OPEN_LYRICS in fromPlayer) put(MenuAction.OPEN_LYRICS, ActionItem(PrismIcons.Lyrics, tr(R.string.show_lyrics), onClick = onOpenLyrics))
    if (MenuAction.OPEN_QUEUE in fromPlayer) put(MenuAction.OPEN_QUEUE, ActionItem(PrismIcons.Queue, tr(R.string.up_next), onClick = onOpenQueue))
    if (MenuAction.VIDEO_SWITCH in fromPlayer && !local && (videoAvailable || videoMode)) put(
        MenuAction.VIDEO_SWITCH, ActionItem(PrismIcons.Video, if (videoMode) tr(R.string.back_to_the_song) else tr(R.string.music_video_3), active = videoMode) { onVideoMode(!videoMode) },
    )
    if (MenuAction.PREVIOUS in fromPlayer) put(MenuAction.PREVIOUS, ActionItem(PrismIcons.Previous, tr(R.string.previous_song), keepOpen = true) { c.player.previous() })
    if (MenuAction.NEXT in fromPlayer && hasNext) put(MenuAction.NEXT, ActionItem(PrismIcons.Next, tr(R.string.next_song), keepOpen = true) { c.player.next() })
    if (MenuAction.DJ in fromPlayer) put(MenuAction.DJ, ActionItem(if (djOn) PrismIcons.TurntableFilled else PrismIcons.Turntable, tr(R.string.dj_mode), active = djOn, keepOpen = true) { c.dj.setOn(!djOn) })
    if (MenuAction.EQUALIZER in fromPlayer) put(MenuAction.EQUALIZER, ActionItem(PrismIcons.Equalizer, tr(R.string.equalizer)) { onButton(PlayerButton.EQUALIZER) })
    put(MenuAction.SLEEP, sleepItem)
    if (!local && !song.isLive) put(
        MenuAction.SPEED_PITCH,
        ActionItem(
            PrismIcons.Speed, tr(R.string.speed_pitch_2),
            value = if (musicSpeed == 1f && musicPitch == 0) null else "${com.prism.music.ui.screens.speedText(musicSpeed)} · ${com.prism.music.ui.screens.pitchText(musicPitch)}",
            active = musicSpeed != 1f || musicPitch != 0, onClick = onSpeedPitch,
        ),
    )
    put(MenuAction.OUTPUT, ActionItem(PrismIcons.Cast, tr(R.string.play_on_a_speaker_or_tv), keepOpen = true) { outputs = true })
    if (!local) put(MenuAction.VIDEO_DOWNLOAD, com.prism.music.ui.components.videoDownloadAction(song, videos[song.id]))
    if (!local) put(MenuAction.LISTEN_TOGETHER, ActionItem(PrismIcons.Groups, tr(R.string.listen_together), value = if (inSession) tr(R.string.on_2) else null, active = inSession) { onCollapse(); nav.go(Routes.TOGETHER) })
    // Highlight (BestPart) option removed.
    // Which video the song's loop comes from: offered for every song while Canvas uses music videos, also one with no
    // loop yet (the listener may know a video Prism didn't find or wouldn't take).
    val canvasPrefs = settings.behavior.canvas
    val isSong = com.prism.music.data.canvas.ClipGate.isSong(song)
    val coverOff = song.id in hidden
    val loopOff = song.id in hiddenLoops
    val spotifyOff = song.id in hiddenSpotify
    val hasVideo = clipRow?.videoId != null
    // 1.8.7.6 (owner, 2026-11-16): three switches for the song, each on its own. Spotify's canvas, Prism's animated
    // cover (Apple Music, Tidal) and Prism Canvas (the loop from the music video); Spotify's shows first in the cover's
    // place, and "Animated covers" and Canvas (Prism's own) may both be off while it does.
    val spotifyCanvas = c.canvas.spotifyAsked()
    val spotifyKnown = if (spotifyCanvas) c.canvas.cached(song, spotifyOk = true, prismOk = false) else null
    val prismCover = c.canvas.cached(song, spotifyOk = false, prismOk = true)
    // What the cover's place shows for this song: Spotify's canvas unless switched off, else Prism's animated cover.
    val known = spotifyKnown.takeIf { !spotifyOff } ?: prismCover.takeIf { !coverOff }
    val hasCover = known != null
    val prismCovers = com.prism.music.data.canvas.prismCoversOn(settings)
    val coversKind = prismCovers || spotifyCanvas
    val canvasOn = settings.behavior.canvas.enabled || spotifyCanvas
    if (canvasVideoPickShown(settings.behavior.canvas.enabled, canvasPrefs.useVideos, isSong, loopOff)) {
        put(MenuAction.CANVAS_VIDEO, ActionItem(PrismIcons.Video, tr(R.string.canvas_pick_video), keepOpen = true) { canvasVideos = true })
    }
    // Each switch stays after it was switched off for the song, the only way back.
    val spotifySwitch = canvasSpotifySwitchShown(spotifyCanvas, spotifyKnown != null, spotifyOff)
    val coverSwitch = canvasCoverSwitchShown(settings.behavior.canvas.enabled, prismCovers, prismCover != null, coverOff)
    val loopSwitch = canvasLoopSwitchShown(settings.behavior.canvas.enabled, canvasPrefs.useVideos, isSong, hasVideo, loopOff)
    if ((hasCanvas || spotifySwitch || coverSwitch || loopSwitch) && !local) {
        if (coverSwitch) put(MenuAction.ANIMATED_COVER, canvasToggleItem(!coverOff, tr(R.string.animated_cover), PrismIcons.AnimatedCover) { c.canvas.setHidden(song.id, !coverOff) })
        if (spotifySwitch && loopSwitch && spotifyKnown != null) {
            // With Spotify's canvas there, only the one of the two loops that shows is checked; turning one on makes it
            // the song's choice, so the other reads as off without being switched off for the song.
            val pair = canvasPairShown(spotifyOff, loopOff, canvasUseNow(settings, clipRow, spotifys = true))
            put(MenuAction.SPOTIFY_CANVAS, canvasToggleItem(pair.spotify, tr(R.string.spotify_canvas), PrismIcons.AnimatedCover) {
                if (pair.spotify) c.canvas.setSpotifyHidden(song.id, true)
                else { c.canvas.setSpotifyHidden(song.id, false); c.scope.launch { c.canvasClips.setChoice(song.id, com.prism.music.data.canvas.CanvasSource.COVER) } }
            })
            put(MenuAction.CANVAS, canvasToggleItem(pair.prism) {
                if (pair.prism) c.canvas.setLoopHidden(song.id, true)
                else { c.canvas.setLoopHidden(song.id, false); c.scope.launch { c.canvasClips.setChoice(song.id, com.prism.music.data.canvas.CanvasSource.VIDEO) } }
            })
        } else {
            if (spotifySwitch) put(MenuAction.SPOTIFY_CANVAS, canvasToggleItem(!spotifyOff, tr(R.string.spotify_canvas), PrismIcons.AnimatedCover) { c.canvas.setSpotifyHidden(song.id, !spotifyOff) })
            if (loopSwitch) put(MenuAction.CANVAS, canvasToggleItem(!loopOff) { c.canvas.setLoopHidden(song.id, !loopOff) })
        }
        // A loop from the song's music video shows: another part of it, or not this video at all.
        if (shownClip != null && !loopOff) {
            put(MenuAction.CANVAS_PART, ActionItem(PrismIcons.Carousel, tr(R.string.canvas_pick_part), keepOpen = true) { canvasParts = true })
            put(MenuAction.CANVAS_NOT_THIS_VIDEO, ActionItem(PrismIcons.Block, tr(R.string.canvas_not_this_video)) {
                c.scope.launch { c.canvasClips.rejectVideo(song.id) }
            })
        }
        // The song has both an animated cover and a video loop: which one it uses, whatever "When a song has both" says.
        if (canvasUseShown(canvasOn, coversKind, settings.behavior.canvas.enabled && canvasPrefs.useVideos, hasCover, hasVideo, coverOff = false, loopOff = loopOff)) {
            val now = canvasUseNow(settings, clipRow, spotifys = known?.spotify == true)
            put(MenuAction.CANVAS_USE, ActionItem(PrismIcons.Video, tr(R.string.canvas_use), value = canvasSourceName(now), keepOpen = true) { canvasUse = true })
        }
        // Only a song that has an animated cover (a loop from its video is kept by itself, and with its download). Not
        // while Spotify's canvas is the one shown: it is never saved (1.8.7.6, plan D5).
        if (known != null && !known.spotify) put(
            MenuAction.SAVE_ANIMATED_COVER,
            if (saved.has(song.id, cover)) ActionItem(PrismIcons.Download, tr(R.string.animated_cover_saved), active = true, keepOpen = true) { c.canvasStore.unsave(song) }
            else ActionItem(PrismIcons.Download, tr(R.string.save_animated_cover), keepOpen = true) {
                c.canvasStore.save(song)
                toast(tr(R.string.saving_animated_covers_for_this_album))
            },
        )
    }
    // Help
    put(MenuAction.STATS, statsItem)
    // Playback diagnostics are on (Settings → About): the listener marks the moment they heard a stutter.
    if (settings.audioDiagnostics) put(MenuAction.MARK_STUTTER, ActionItem(PrismIcons.Info, tr(R.string.mark_a_stutter)) {
        val at = c.player.position
        com.prism.music.playback.AudioDiagnostics.log(
            "mark", tr(R.string.the_listener_heard_a_stutter_in, song.title, song.artistText, song.id).format(at / 60_000, at / 1000 % 60),
        )
        toast(tr(R.string.marked_at_d_02d).format(at / 60_000, at / 1000 % 60))
    })

    val layout = settings.view.parts.menuLayout(items.keys, settings.menuFolds())
    var moreOpen by remember { mutableStateOf(false) }
    ActionSheet(com.prism.music.data.PlaylistCovers.artOf(song), onDismiss) { close ->
        ActionHeader(com.prism.music.data.PlaylistCovers.artOf(song), song.shown.title, song.shown.artistText) {
            SheetIconButton(if (isLiked) PrismIcons.HeartFilled else PrismIcons.Heart, if (isLiked) tr(R.string.remove_from_liked) else tr(R.string.widget_like), active = isLiked) {
                c.library.toggleLike(song)
            }
            if (!local) SheetIconButton(PrismIcons.Share, tr(R.string.share)) { sharing = true }
        }
        QuickActions(layout.tiles.mapNotNull { a -> items[a]?.firstOrNull()?.tile(a) }) { runAction(it, close) }
        layout.groups.forEach { (group, actions) -> ActionGroup(group.label, actions.flatMap { items[it].orEmpty() }) { runAction(it, close) } }
        // Hidden with Edit this menu: folded here, a tap away.
        if (layout.more.isNotEmpty()) {
            val fold = ActionItem(if (moreOpen) PrismIcons.ChevronUp else PrismIcons.ChevronDown, tr(R.string.more), value = if (moreOpen) null else "${layout.more.size}", keepOpen = true) { moreOpen = !moreOpen }
            ActionGroup(null, listOf(fold) + if (moreOpen) layout.more.flatMap { items[it].orEmpty() } else emptyList()) { runAction(it, close) }
        }
        // The player's look, changed right here over the player ("Customize this", 1.7.3), with the whole Player page a
        // tap further; Settings → Player where there's no sheet to open. Edit this menu beside it. Both always stay.
        val customize = com.prism.music.ui.components.LocalCustomize.current
        val settingsRow = ActionItem(PrismIcons.Settings, tr(R.string.player_settings)) {
            if (customize != null) customize(com.prism.music.ui.components.CustomizeTarget.PLAYER, null)
            else { onCollapse(); nav.go(Routes.settings(com.prism.music.ui.screens.SettingsSection.PLAYER.key)) }
        }
        val sortArtistRow = if (song.isEpisode) null else ActionItem(
            PrismIcons.Person,
            "정렬 아티스트명 변경",
            value = customSortArtist,
            active = customSortArtist != null,
            keepOpen = true,
        ) { editSortArtist = true }
        val titleTargetLang = settings.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
        val currentTranslatedTitle = remember(song.shown.id, titleCacheVersion, titleTargetLang) {
            com.prism.music.custom.CustomTitleTranslator.getBestCached(context, song.shown, titleTargetLang)
        }
        val hasManualTranslatedTitle = remember(song.shown.id, titleCacheVersion) {
            com.prism.music.custom.CustomTitleTranslator.getManualTranslation(context, song.shown.id) != null
        }
        val editTranslatedTitleRow = if (song.isEpisode) null else ActionItem(
            PrismIcons.Edit,
            "번역 제목 직접 입력",
            value = currentTranslatedTitle?.take(18),
            active = hasManualTranslatedTitle,
            keepOpen = true,
        ) { editTranslatedTitle = true }
        val retranslateTitleRow = if (song.isEpisode) null else ActionItem(
            PrismIcons.Refresh,
            "곡명 다시 번역",
        ) {
            com.prism.music.custom.CustomTitleTranslator.launchSongRetranslate(context, c.http, c.translator, song, titleTargetLang)
        }
        val aiLyricsEnabled = com.prism.music.custom.CustomTranslationManager.isAiTranslationEnabled(context)
        val retranslateLyricsRow = if (song.isEpisode || !aiLyricsEnabled) null else ActionItem(
            PrismIcons.Translate,
            "AI 가사 다시 번역",
        ) {
            if (!settings.lyrics.translate) c.settings.setLyricsTranslate(true)
            if (!com.prism.music.custom.CustomSettings.isStripTranslationEnabled(context)) {
                com.prism.music.custom.CustomSettings.setStripTranslationEnabled(context, true)
            }
            com.prism.music.custom.CustomTranslationManager.retranslateSongLyrics(context, song.id)
        }
        val refineLyricsRow = if (song.isEpisode || !aiLyricsEnabled) null else ActionItem(
            com.prism.music.custom.CustomCommentIcons.Sparkle,
            "AI 가사 번역 개선 (감성·문학)",
        ) {
            if (!settings.lyrics.translate) c.settings.setLyricsTranslate(true)
            if (!com.prism.music.custom.CustomSettings.isStripTranslationEnabled(context)) {
                com.prism.music.custom.CustomSettings.setStripTranslationEnabled(context, true)
            }
            val targetLang = settings.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
            c.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val loadedLyrics = runCatching { c.lyrics.savedOnly(song) ?: c.lyrics.auto(song) }.getOrNull()
                val texts = loadedLyrics?.lines?.map { l ->
                    if (l.isGap || (l.text.startsWith("[") && l.text.endsWith("]"))) "" else l.text
                }.orEmpty()
                if (texts.any { it.isNotBlank() }) {
                    com.prism.music.custom.CustomTranslationManager.refineSongLyrics(context, c.http, song, texts, targetLang)
                } else {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        toast("개선할 가사를 찾지 못했습니다")
                    }
                }
            }
        }
        val transBrightness = com.prism.music.custom.CustomSettings.rememberLyricsTransBrightness()
        val lyricsDisplayRow = if (song.isEpisode) null else ActionItem(
            PrismIcons.Lyrics,
            "가사 크기 · 번역 명도 조절",
            value = "${(transBrightness * 100).roundToInt()}%",
            keepOpen = true,
        ) { showLyricsDisplay = true }
        val editRow = ActionItem(PrismIcons.Edit, tr(R.string.edit_this_menu), keepOpen = true) { editing = true }
        ActionGroup(null, listOfNotNull(lyricsDisplayRow, refineLyricsRow, retranslateLyricsRow, editTranslatedTitleRow, retranslateTitleRow, sortArtistRow, settingsRow, editRow)) { runAction(it, close) }

        // 비주얼라이저 · 서브우퍼 햅틱 · 분위기 자동 이펙트 카드 (옵션 시트 최하단 배치)
        val storedViz = c.settings.stored.collectAsState().value.visualizer
        val bassStarSpeedLevel = com.prism.music.custom.CustomSettings.rememberBassStarSpeedLevel()
        val bassSpectrumOffsetDp = com.prism.music.custom.CustomSettings.rememberBassSpectrumOffsetDp()
        val melodyVariant = com.prism.music.custom.CustomSettings.rememberMelodyVariant()
        val bassHapticLevel = com.prism.music.custom.CustomSettings.rememberBassHapticLevel()
        val bassHapticSyncMs = com.prism.music.custom.CustomSettings.rememberBassHapticSyncMs()
        val scrubberHeatmap = com.prism.music.custom.CustomSettings.rememberScrubberHeatmapEnabled()
        val scrubberHighlight = com.prism.music.custom.CustomSettings.rememberScrubberHighlightEnabled()
        val moodEffectEnabled = com.prism.music.custom.CustomSettings.rememberMoodEffectEnabled()
        val moodEffectIntensity = com.prism.music.custom.CustomSettings.rememberMoodEffectIntensity()
        val moodEffectOverride = com.prism.music.custom.CustomSettings.rememberMoodEffectOverride()
        val activeMood by com.prism.music.custom.CustomMoodEffects.activeMoodFlow.collectAsState()
        val noLyricsAccent by com.prism.music.custom.CustomMoodEffects.noLyricsAccentFlow.collectAsState()
        val hapticPreview = remember(context) { BassHapticEngine(context.applicationContext) }
        VisualizerModeQuickCard(
            selected = storedViz,
            bassStarSpeedLevel = bassStarSpeedLevel,
            bassSpectrumOffsetDp = bassSpectrumOffsetDp,
            melodyVariant = melodyVariant,
            bassHapticLevel = bassHapticLevel,
            bassHapticSyncMs = bassHapticSyncMs,
            scrubberHeatmap = scrubberHeatmap,
            scrubberHighlight = scrubberHighlight,
            moodEffectEnabled = moodEffectEnabled,
            moodEffectIntensity = moodEffectIntensity,
            moodEffectOverride = moodEffectOverride,
            activeMood = activeMood,
            noLyricsAccent = noLyricsAccent,
            pausedNotice = when {
                storedViz != VisualizerStyle.OFF && settings.performancePauses(PerformancePart.VISUALIZER) ->
                    "성능 모드에서 비주얼라이저가 일시 중지되어 있습니다"
                storedViz != VisualizerStyle.OFF && settings.reduceMotion ->
                    "동작 줄이기가 켜져 있어 비주얼라이저가 일시 중지되어 있습니다"
                else -> null
            },
            onSelect = { c.settings.setVisualizer(it) },
            onSelectBassStarSpeed = { com.prism.music.custom.CustomSettings.setBassStarSpeedLevel(context, it) },
            onChangeBassSpectrumOffsetDp = { com.prism.music.custom.CustomSettings.setBassSpectrumOffsetDp(context, it) },
            onSelectMelodyVariant = { com.prism.music.custom.CustomSettings.setMelodyVariant(context, it) },
            onSelectBassHapticLevel = { lvl ->
                com.prism.music.custom.CustomSettings.setBassHapticLevel(context, lvl)
                if (lvl > 0) hapticPreview.preview(lvl)
            },
            onChangeBassHapticSyncMs = { com.prism.music.custom.CustomSettings.setBassHapticSyncMs(context, it) },
            onToggleScrubberHeatmap = { com.prism.music.custom.CustomSettings.setScrubberHeatmapEnabled(context, !scrubberHeatmap) },
            onToggleScrubberHighlight = { com.prism.music.custom.CustomSettings.setScrubberHighlightEnabled(context, !scrubberHighlight) },
            onSelectMoodMode = { mode ->
                if (mode < 0) {
                    com.prism.music.custom.CustomSettings.setMoodEffectEnabled(context, false)
                } else {
                    com.prism.music.custom.CustomSettings.setMoodEffectEnabled(context, true)
                    com.prism.music.custom.CustomSettings.setMoodEffectIntensity(context, mode)
                }
            },
            onSelectMoodOverride = { themeKey ->
                com.prism.music.custom.CustomSettings.setMoodEffectOverride(context, themeKey)
            },
        )
    }
}

/** 재생 화면 옵션(⋯) 최하단의 4단계 실시간 비주얼라이저 전환 및 햅틱·분위기 이펙트 카드. */
@Composable
private fun VisualizerModeQuickCard(
    selected: VisualizerStyle,
    bassStarSpeedLevel: Int,
    bassSpectrumOffsetDp: Float,
    melodyVariant: Int,
    bassHapticLevel: Int,
    bassHapticSyncMs: Int,
    scrubberHeatmap: Boolean,
    scrubberHighlight: Boolean,
    moodEffectEnabled: Boolean,
    moodEffectIntensity: Int,
    moodEffectOverride: String,
    activeMood: com.prism.music.custom.MoodMatchResult?,
    noLyricsAccent: Boolean,
    pausedNotice: String?,
    onSelect: (VisualizerStyle) -> Unit,
    onSelectBassStarSpeed: (Int) -> Unit,
    onChangeBassSpectrumOffsetDp: (Float) -> Unit,
    onSelectMelodyVariant: (Int) -> Unit,
    onSelectBassHapticLevel: (Int) -> Unit,
    onChangeBassHapticSyncMs: (Int) -> Unit,
    onToggleScrubberHeatmap: () -> Unit,
    onToggleScrubberHighlight: () -> Unit,
    onSelectMoodMode: (Int) -> Unit,
    onSelectMoodOverride: (String) -> Unit,
) {
    val ui = LocalUi.current
    val scheme = MaterialTheme.colorScheme
    val accent = onDark(scheme.primary)
    val haptics = com.prism.music.ui.theme.rememberHaptics()
    val pillShape = RoundedCornerShape(14.dp)
    val speedPillShape = RoundedCornerShape(10.dp)

    val options = remember {
        listOf(
            Triple(VisualizerStyle.OFF, "끄기", "Off"),
            Triple(VisualizerStyle.AUTO, "오토", "Auto"),
            Triple(VisualizerStyle.MELODY, "멜로디", "Bloom"),
            Triple(VisualizerStyle.BASS, "베이스", "Pulse"),
        )
    }
    val speedLabels = com.prism.music.custom.CustomSettings.BASS_STAR_SPEED_LABELS
    val hapticLabels = com.prism.music.custom.CustomSettings.BASS_HAPTIC_LABELS
    val melodyOptions = remember {
        listOf(
            com.prism.music.custom.CustomSettings.MELODY_VARIANT_CURRENT to "와이드 오로라",
            com.prism.music.custom.CustomSettings.MELODY_VARIANT_BUILD42 to "간결한 클래식",
        )
    }

    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                options.forEach { (mode, title, sub) ->
                    val isSelected = selected == mode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(pillShape)
                            .background(
                                if (isSelected) accent.copy(alpha = 0.24f)
                                else scheme.onSurface.copy(alpha = 0.05f),
                            )
                            .border(
                                width = if (isSelected) 1.25.dp else 0.75.dp,
                                color = if (isSelected) accent.copy(alpha = 0.80f)
                                else scheme.onSurface.copy(alpha = 0.10f),
                                shape = pillShape,
                            )
                            .clickable {
                                if (!isSelected) {
                                    haptics.click()
                                    onSelect(mode)
                                }
                            }
                            .padding(vertical = 10.dp, horizontal = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelLarge,
                                fontSize = 11.5.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isSelected) scheme.onSurface else scheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = sub,
                                fontSize = 9.5.sp,
                                color = if (isSelected) accent else scheme.onSurfaceVariant.copy(alpha = 0.72f),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            if (selected == VisualizerStyle.MELODY || selected == VisualizerStyle.AUTO) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "멜로디 스타일",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                    Text(
                        text = com.prism.music.custom.CustomSettings.MELODY_VARIANT_LABELS[
                            melodyVariant.coerceIn(0, com.prism.music.custom.CustomSettings.MELODY_VARIANT_LABELS.lastIndex),
                        ],
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    melodyOptions.forEach { (variant, title) ->
                        val active = melodyVariant == variant
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(speedPillShape)
                                .background(
                                    if (active) accent.copy(alpha = 0.24f)
                                    else scheme.onSurface.copy(alpha = 0.05f),
                                )
                                .border(
                                    width = if (active) 1.15.dp else 0.75.dp,
                                    color = if (active) accent.copy(alpha = 0.78f)
                                    else scheme.onSurface.copy(alpha = 0.10f),
                                    shape = speedPillShape,
                                )
                                .clickable {
                                    if (!active) {
                                        haptics.click()
                                        onSelectMelodyVariant(variant)
                                    }
                                }
                                .padding(vertical = 11.dp, horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelLarge,
                                fontSize = 13.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (selected == VisualizerStyle.BASS || selected == VisualizerStyle.AUTO) {
                var offsetSlider by remember { mutableStateOf(bassSpectrumOffsetDp) }
                androidx.compose.runtime.LaunchedEffect(bassSpectrumOffsetDp) {
                    if (kotlin.math.abs(offsetSlider - bassSpectrumOffsetDp) > 0.6f) offsetSlider = bassSpectrumOffsetDp
                }
                val shownDp = kotlin.math.round(offsetSlider).toInt()
                val shownText = when {
                    shownDp > 0 -> "+${shownDp}dp"
                    shownDp < 0 -> "${shownDp}dp"
                    else -> "0dp"
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "스펙트럼 기준선 (안쪽 ↔ 바깥쪽)",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                    Text(
                        text = shownText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                    )
                }
                com.prism.music.ui.components.PrismSlider(
                    value = offsetSlider,
                    onValueChange = { raw ->
                        offsetSlider = raw
                        onChangeBassSpectrumOffsetDp(kotlin.math.round(raw * 2f) / 2f)
                    },
                    onValueChangeFinished = {
                        val clean = (kotlin.math.round(offsetSlider * 2f) / 2f).let { if (it in -0.7f..0.7f) 0f else it }
                        offsetSlider = clean
                        onChangeBassSpectrumOffsetDp(clean)
                    },
                    valueRange = com.prism.music.custom.CustomSettings.MIN_BASS_SPECTRUM_OFFSET_DP..com.prism.music.custom.CustomSettings.MAX_BASS_SPECTRUM_OFFSET_DP,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "다가오는 빛 속도",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                    Text(
                        text = speedLabels[bassStarSpeedLevel.coerceIn(0, speedLabels.lastIndex)],
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    speedLabels.forEachIndexed { idx, label ->
                        val active = bassStarSpeedLevel == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(speedPillShape)
                                .background(
                                    if (active) accent.copy(alpha = 0.24f)
                                    else scheme.onSurface.copy(alpha = 0.05f),
                                )
                                .border(
                                    width = if (active) 1.dp else 0.75.dp,
                                    color = if (active) accent.copy(alpha = 0.78f)
                                    else scheme.onSurface.copy(alpha = 0.10f),
                                    shape = speedPillShape,
                                )
                                .clickable {
                                    if (!active) {
                                        haptics.click()
                                        onSelectBassStarSpeed(idx)
                                    }
                                }
                                .padding(vertical = 7.dp, horizontal = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            // 서브우퍼 저음 촉각 햅틱 강도 (끄기 / 초미세 / 미세 / 보통 / 강함)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "서브우퍼 저음 햅틱 (전역)",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
                Text(
                    text = hapticLabels[bassHapticLevel.coerceIn(0, hapticLabels.lastIndex)],
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (bassHapticLevel > 0) accent else scheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                hapticLabels.forEachIndexed { idx, label ->
                    val active = bassHapticLevel == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(speedPillShape)
                            .background(
                                if (active) accent.copy(alpha = 0.24f)
                                else scheme.onSurface.copy(alpha = 0.05f),
                            )
                            .border(
                                width = if (active) 1.dp else 0.75.dp,
                                color = if (active) accent.copy(alpha = 0.78f)
                                else scheme.onSurface.copy(alpha = 0.10f),
                                shape = speedPillShape,
                            )
                            .clickable {
                                if (!active) {
                                    onSelectBassHapticLevel(idx)
                                }
                            }
                            .padding(vertical = 7.dp, horizontal = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            fontSize = 10.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (bassHapticLevel > 0) {
                var syncSlider by remember { mutableStateOf(bassHapticSyncMs.toFloat()) }
                androidx.compose.runtime.LaunchedEffect(bassHapticSyncMs) {
                    if (kotlin.math.abs(syncSlider - bassHapticSyncMs) > 6f) syncSlider = bassHapticSyncMs.toFloat()
                }
                val snappedMs = (kotlin.math.round(syncSlider / 10f) * 10f).toInt()
                val syncLabel = when {
                    snappedMs > 0 -> "+${snappedMs}ms (늦춤)"
                    snappedMs < 0 -> "${snappedMs}ms (빠르게)"
                    else -> "0ms (자동)"
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "햅틱 싱크 조절 (블루투스 등)",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                    Text(
                        text = syncLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                    )
                }
                com.prism.music.ui.components.PrismSlider(
                    value = syncSlider,
                    onValueChange = { raw ->
                        syncSlider = raw
                        onChangeBassHapticSyncMs((kotlin.math.round(raw / 10f) * 10f).toInt())
                    },
                    onValueChangeFinished = {
                        val clean = (kotlin.math.round(syncSlider / 10f) * 10f).toInt().let { if (it in -5..5) 0 else it }
                        syncSlider = clean.toFloat()
                        onChangeBassHapticSyncMs(clean)
                    },
                    valueRange = com.prism.music.custom.CustomSettings.MIN_BASS_HAPTIC_SYNC_MS.toFloat()..com.prism.music.custom.CustomSettings.MAX_BASS_HAPTIC_SYNC_MS.toFloat(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // 재생바 인기도 물결 / 하이라이트 표시 빠른 ON/OFF
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    Triple("인기도 물결", scrubberHeatmap, onToggleScrubberHeatmap),
                    Triple("하이라이트 표시", scrubberHighlight, onToggleScrubberHighlight),
                ).forEach { (label, active, onClick) ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(speedPillShape)
                            .background(
                                if (active) accent.copy(alpha = 0.22f)
                                else scheme.onSurface.copy(alpha = 0.05f),
                            )
                            .border(
                                width = if (active) 1.dp else 0.75.dp,
                                color = if (active) accent.copy(alpha = 0.74f)
                                else scheme.onSurface.copy(alpha = 0.10f),
                                shape = speedPillShape,
                            )
                            .clickable {
                                haptics.click()
                                onClick()
                            }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (active) "$label · 켜짐" else "$label · 꺼짐",
                            fontSize = 11.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // 곡 분위기·가사 키워드 자동 매칭 이펙트 (42종 · 베이스 모드 전용 이펙트 지원)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "곡 분위기 자동 이펙트 (AI·가사)",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
                val statusLabel = when {
                    !moodEffectEnabled -> "꺼짐"
                    activeMood != null -> "${activeMood.theme.emoji} ${activeMood.theme.label}"
                    noLyricsAccent -> "🎨 강조 색상 이펙트"
                    else -> "키워드 탐색 중"
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (moodEffectEnabled) accent else scheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                listOf(-1 to "꺼짐", 0 to "은은", 1 to "보통", 2 to "화려").forEach { (mode, label) ->
                    val active = if (mode < 0) !moodEffectEnabled else (moodEffectEnabled && moodEffectIntensity == mode)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(speedPillShape)
                            .background(
                                if (active) accent.copy(alpha = 0.24f)
                                else scheme.onSurface.copy(alpha = 0.05f),
                            )
                            .border(
                                width = if (active) 1.dp else 0.75.dp,
                                color = if (active) accent.copy(alpha = 0.78f)
                                else scheme.onSurface.copy(alpha = 0.10f),
                                shape = speedPillShape,
                            )
                            .clickable {
                                if (!active) {
                                    haptics.click()
                                    onSelectMoodMode(mode)
                                }
                            }
                            .padding(vertical = 7.dp, horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (moodEffectEnabled) {
                Spacer(Modifier.height(6.dp))
                val moodGlobalOn = com.prism.music.custom.CustomSettings.rememberMoodEffectGlobal()
                val moodCtx = androidx.compose.ui.platform.LocalContext.current
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(speedPillShape)
                        .background(
                            if (moodGlobalOn) accent.copy(alpha = 0.22f)
                            else scheme.onSurface.copy(alpha = 0.05f),
                        )
                        .border(
                            width = if (moodGlobalOn) 1.dp else 0.75.dp,
                            color = if (moodGlobalOn) accent.copy(alpha = 0.74f)
                            else scheme.onSurface.copy(alpha = 0.10f),
                            shape = speedPillShape,
                        )
                        .clickable {
                            haptics.click()
                            com.prism.music.custom.CustomSettings.setMoodEffectGlobal(moodCtx, !moodGlobalOn)
                        }
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (moodGlobalOn) "앱 전역 표시 · 켜짐" else "앱 전역 표시 · 꺼짐 (재생 화면만)",
                        fontSize = 11.5.sp,
                        fontWeight = if (moodGlobalOn) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (moodGlobalOn) scheme.onSurface else scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    item(key = "mood_auto") {
                        val isAuto = moodEffectOverride.isBlank()
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (isAuto) accent.copy(alpha = 0.24f)
                                    else scheme.onSurface.copy(alpha = 0.05f),
                                )
                                .border(
                                    width = if (isAuto) 1.dp else 0.75.dp,
                                    color = if (isAuto) accent.copy(alpha = 0.78f)
                                    else scheme.onSurface.copy(alpha = 0.10f),
                                    shape = RoundedCornerShape(999.dp),
                                )
                                .clickable {
                                    if (!isAuto) {
                                        haptics.click()
                                        onSelectMoodOverride("")
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = "✨ 자동 매칭",
                                fontSize = 11.sp,
                                fontWeight = if (isAuto) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isAuto) scheme.onSurface else scheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(com.prism.music.custom.MoodEffectTheme.entries, key = { it.name }) { theme ->
                        val active = moodEffectOverride == theme.name
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (active) accent.copy(alpha = 0.24f)
                                    else scheme.onSurface.copy(alpha = 0.05f),
                                )
                                .border(
                                    width = if (active) 1.dp else 0.75.dp,
                                    color = if (active) accent.copy(alpha = 0.78f)
                                    else scheme.onSurface.copy(alpha = 0.10f),
                                    shape = RoundedCornerShape(999.dp),
                                )
                                .clickable {
                                    haptics.click()
                                    onSelectMoodOverride(if (active) "" else theme.name)
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = "${theme.emoji} ${theme.label}",
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (pausedNotice != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = pausedNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp)) {
        Eyebrow("비주얼라이저", Modifier.padding(start = 8.dp, bottom = 8.dp))
        if (com.prism.music.custom.CustomLiquidGlass.isHazeReady()) {
            val cardShape = ui.card as? RoundedCornerShape ?: RoundedCornerShape(22.dp)
            com.prism.music.custom.CustomLiquidGlass.SurfaceGlassBox(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                elevation = 4.dp,
                contentAlignment = Alignment.TopStart,
            ) { content() }
        } else {
            Box(Modifier.fillMaxWidth().pane(ui.card).extendedGlassRim(ui.card)) { content() }
        }
    }
}

/** A tile's own short word where the row's would be long (the menu's first four, as they always read). */
private fun ActionItem.tile(a: MenuAction): ActionItem {
    val short = when (a) {
        MenuAction.RADIO -> tr(R.string.radio_2)
        MenuAction.ADD_TO_PLAYLIST -> tr(R.string.playlist)
        MenuAction.SLEEP -> tr(R.string.sleep)
        else -> return this
    }
    return ActionItem(icon, short, value, active, keepOpen, danger, toggle, onClick)
}

/** An action's icon and name in Edit this menu, whatever song is playing. */
internal fun menuIcon(a: MenuAction): ImageVector = when (a) {
    MenuAction.ADD_TO_PLAYLIST -> PrismIcons.PlaylistAdd
    MenuAction.TAGS -> PrismIcons.Tag
    MenuAction.RADIO -> PrismIcons.Radio
    MenuAction.DOWNLOAD -> PrismIcons.Download
    MenuAction.ALBUM -> PrismIcons.Album
    MenuAction.ARTIST -> PrismIcons.Person
    MenuAction.CREDITS -> PrismIcons.Info
    MenuAction.DETAILS -> PrismIcons.Replay
    MenuAction.VERSION -> PrismIcons.SwapVertical
    MenuAction.COVER -> PrismIcons.Photo
    MenuAction.NOT_FOR_ME -> PrismIcons.ThumbDown
    MenuAction.SING -> PrismIcons.Mic
    MenuAction.LYRICS_SOURCE -> PrismIcons.Lyrics
    MenuAction.LYRICS_TIMING -> PrismIcons.Timer
    MenuAction.TRANSLATE -> PrismIcons.Translate
    MenuAction.ROMANIZE -> PrismIcons.Romanize
    MenuAction.LYRICS_AGAIN -> PrismIcons.Refresh
    MenuAction.LYRICS_INTO_FILE -> PrismIcons.Download
    MenuAction.OPEN_LYRICS -> PrismIcons.Lyrics
    MenuAction.OPEN_QUEUE -> PrismIcons.Queue
    MenuAction.VIDEO_SWITCH -> PrismIcons.Video
    MenuAction.PREVIOUS -> PrismIcons.Previous
    MenuAction.NEXT -> PrismIcons.Next
    MenuAction.DJ -> PrismIcons.Turntable
    MenuAction.EQUALIZER -> PrismIcons.Equalizer
    MenuAction.SLEEP -> PrismIcons.Moon
    MenuAction.SPEED_PITCH -> PrismIcons.Speed
    MenuAction.OUTPUT -> PrismIcons.Cast
    MenuAction.VIDEO_DOWNLOAD -> PrismIcons.Video
    MenuAction.LISTEN_TOGETHER -> PrismIcons.Groups
    MenuAction.BEST_PART -> PrismIcons.Flame
    MenuAction.SPOTIFY_CANVAS -> PrismIcons.AnimatedCover
    MenuAction.ANIMATED_COVER -> PrismIcons.AnimatedCover
    MenuAction.CANVAS -> PrismIcons.Video
    MenuAction.CANVAS_PART -> PrismIcons.Carousel
    MenuAction.CANVAS_VIDEO -> PrismIcons.Video
    MenuAction.CANVAS_USE -> PrismIcons.Video
    MenuAction.CANVAS_NOT_THIS_VIDEO -> PrismIcons.Block
    MenuAction.SAVE_ANIMATED_COVER -> PrismIcons.Download
    MenuAction.STATS -> PrismIcons.Stats
    MenuAction.MARK_STUTTER -> PrismIcons.Info
}

internal fun menuLabel(a: MenuAction): String = when (a) {
    MenuAction.ADD_TO_PLAYLIST -> tr(R.string.add_to_playlist)
    MenuAction.TAGS -> tr(R.string.add_a_tag)
    MenuAction.RADIO -> tr(R.string.start_radio)
    MenuAction.DOWNLOAD -> tr(R.string.download)
    MenuAction.ALBUM -> tr(R.string.go_to_album)
    MenuAction.ARTIST -> tr(R.string.go_to_artist)
    MenuAction.CREDITS -> tr(R.string.song_credits)
    MenuAction.DETAILS -> tr(R.string.song_details)
    MenuAction.VERSION -> tr(R.string.play_a_different_version)
    MenuAction.COVER -> tr(R.string.change_cover)
    MenuAction.NOT_FOR_ME -> tr(R.string.not_for_me)
    MenuAction.SING -> tr(R.string.sing)
    MenuAction.LYRICS_SOURCE -> tr(R.string.lyrics_source)
    MenuAction.LYRICS_TIMING -> tr(R.string.lyrics_timing)
    MenuAction.TRANSLATE -> tr(R.string.translate_lyrics)
    MenuAction.ROMANIZE -> tr(R.string.romanize_lyrics)
    MenuAction.LYRICS_AGAIN -> tr(R.string.download_lyrics_again)
    MenuAction.LYRICS_INTO_FILE -> tr(R.string.save_lyrics_into_the_file)
    MenuAction.OPEN_LYRICS -> tr(R.string.show_lyrics)
    MenuAction.OPEN_QUEUE -> tr(R.string.up_next)
    MenuAction.VIDEO_SWITCH -> tr(R.string.music_video_3)
    MenuAction.PREVIOUS -> tr(R.string.previous_song)
    MenuAction.NEXT -> tr(R.string.next_song)
    MenuAction.DJ -> tr(R.string.dj_mode)
    MenuAction.EQUALIZER -> tr(R.string.equalizer)
    MenuAction.SLEEP -> tr(R.string.sleep_timer)
    MenuAction.SPEED_PITCH -> tr(R.string.speed_pitch_2)
    MenuAction.OUTPUT -> tr(R.string.play_on_a_speaker_or_tv)
    MenuAction.VIDEO_DOWNLOAD -> tr(R.string.download_video)
    MenuAction.LISTEN_TOGETHER -> tr(R.string.listen_together)
    MenuAction.BEST_PART -> tr(R.string.your_best_part)
    MenuAction.SPOTIFY_CANVAS -> tr(R.string.spotify_canvas)
    MenuAction.ANIMATED_COVER -> tr(R.string.animated_cover)
    MenuAction.CANVAS -> tr(R.string.prism_canvas)
    MenuAction.CANVAS_PART -> tr(R.string.canvas_pick_part)
    MenuAction.CANVAS_VIDEO -> tr(R.string.canvas_pick_video)
    MenuAction.CANVAS_USE -> tr(R.string.canvas_use)
    MenuAction.CANVAS_NOT_THIS_VIDEO -> tr(R.string.canvas_not_this_video)
    MenuAction.SAVE_ANIMATED_COVER -> tr(R.string.save_animated_cover)
    MenuAction.STATS -> tr(R.string.stats_for_nerds)
    MenuAction.MARK_STUTTER -> tr(R.string.mark_a_stutter)
}

/**
 * Edit this menu (1.8.0): the quick tiles as they'll look, then every action in its group, each with a pin (one of the
 * tiles, up to four) and a switch (in the menu, or folded under "More"). From the ⋯ menu itself and Settings → Player.
 */
@Composable
fun MenuEditorSheet(onDismiss: () -> Unit) {
    ActionSheet(null, onDismiss) { close -> MenuEditor(onDone = { close {} }) }
}

/** The editor's content, on its own for [MenuEditorSheet]. */
@Composable
fun MenuEditor(onDone: () -> Unit) {
    val prefs = LocalContainer.current.settings
    val s = prefs.flow.collectAsState().value
    MenuEditorContent(
        s.view.parts, onDone,
        onShown = prefs::setMenuShown, onTiles = prefs::setMenuTiles, onReset = prefs::resetMenu,
        fromPlayer = s.menuFromPlayer(), folds = s.menuFolds(),
    )
}

/** [MenuEditor] as it draws [parts] (the renders draw it without the app). */
@Composable
fun MenuEditorContent(
    parts: com.prism.music.data.prefs.PlayerParts,
    onDone: () -> Unit,
    onShown: (MenuAction, Boolean) -> Unit,
    onTiles: (List<MenuAction>) -> Unit,
    onReset: () -> Unit,
    /** What the player's hidden parts bring to the menu now ([menuFromPlayer]): the foldable ones are listed too (#345). */
    fromPlayer: Collection<MenuAction> = emptyList(),
    /** Of those, the ones that may go under "More" now ([menuFolds]); the others stay, as the player's only way there. */
    folds: Set<MenuAction> = emptySet(),
) {
    val tiles = parts.menuTiles
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("menuEditor")) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr(R.string.edit_this_menu), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            com.prism.music.ui.components.PrismTextButton(onDone) { Text(tr(R.string.done)) }
        }
        // The tiles as the menu will show them; a tap takes one off.
        com.prism.music.ui.screens.Label(tr(R.string.quick_tiles), info = tr(R.string.up_to_four_actions_as_tiles_at_the_top))
        if (tiles.isEmpty()) Text(
            tr(R.string.no_quick_tiles), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        ) else QuickActions(tiles.map { a -> ActionItem(menuIcon(a), menuLabel(a)) { onTiles(tiles - a) } }) { it.onClick() }
        MenuGroup.entries.forEach { g ->
            val actions = MenuAction.entries.filter { it != MenuAction.SING && it != MenuAction.BEST_PART && it.group == g && (!it.fromPlayer || (it.foldable && it in fromPlayer)) }
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp)) {
                Eyebrow(g.label, Modifier.padding(start = 8.dp, bottom = 8.dp))
                Column(Modifier.fillMaxWidth().pane(LocalUi.current.card)) {
                    actions.forEachIndexed { i, a ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 54.dp), color = scheme.onSurface.copy(alpha = 0.07f))
                        val tile = a in tiles
                        // From the player (#345): never a tile; while it's the player's only way there, it stays.
                        val stays = a.fromPlayer && a !in folds
                        MenuEditRow(
                            a, shown = tile || stays || a !in parts.menuHidden, tile = tile,
                            canTile = !a.fromPlayer && (tile || tiles.size < MenuAction.MAX_TILES),
                            onShown = { onShown(a, it) },
                            onTile = { on -> onTiles(if (on) tiles + a else tiles - a); if (on) onShown(a, true) },
                            stays = stays,
                        )
                    }
                }
            }
        }
        // Player settings and this row always stay: said once, under the ⓘ of the tiles' heading.
        if (parts.menuTiles != MenuAction.DEFAULT_TILES || parts.menuHidden.isNotEmpty()) com.prism.music.ui.components.PrismTextButton(
            onReset, Modifier.padding(start = 20.dp, top = 10.dp),
        ) { Text(tr(R.string.back_to_prism_s_menu)) }
    }
}

/** One action in Edit this menu: the row shows or hides it, the pin makes it a tile. */
@Composable
private fun MenuEditRow(
    a: MenuAction, shown: Boolean, tile: Boolean, canTile: Boolean, onShown: (Boolean) -> Unit, onTile: (Boolean) -> Unit,
    /** The player's only way to what it does (#345): it stays in the menu, its switch on and still. */
    stays: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val label = menuLabel(a)
    Row(
        // A tile is in the menu already: its switch stays on until it's unpinned.
        Modifier.fillMaxWidth().testTag("menuEdit:${a.name}").toggleable(shown, enabled = !tile && !stays, role = Role.Switch, onValueChange = onShown)
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(menuIcon(a), null, Modifier.size(22.dp), tint = if (shown) scheme.onSurface else scheme.onSurfaceVariant.copy(alpha = 0.6f))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = if (shown) scheme.onSurface else scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!shown) Text(tr(R.string.under_more), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            else if (stays) Text(tr(R.string.menu_lyrics_only_way), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        val pinLabel = tr(R.string.quick_tile_s, label)
        Icon(
            if (tile) PrismIcons.PinFilled else PrismIcons.Pin, null,
            Modifier.size(44.dp)
                .toggleable(tile, enabled = canTile, role = Role.Checkbox, onValueChange = onTile)
                .semantics { contentDescription = pinLabel }
                .padding(11.dp),
            tint = when { tile -> scheme.onSurface; canTile -> scheme.onSurfaceVariant; else -> scheme.onSurfaceVariant.copy(alpha = 0.3f) },
        )
        com.prism.music.ui.components.PrismSwitch(shown, null)
    }
}
