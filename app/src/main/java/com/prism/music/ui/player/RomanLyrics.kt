package com.prism.music.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import com.prism.music.data.ModelStore
import com.prism.music.data.lyrics.LyricLine
import com.prism.music.data.lyrics.roman.Script
import com.prism.music.data.prefs.RomanizeMode
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import java.util.Locale

/** How the playing song's lyrics use fallback romanization: unified under the lyrics '표시' mode. */
@Composable
fun romanizeMode(songId: String): RomanizeMode {
    val displayMode = com.prism.music.custom.CustomSettings.rememberLyricsDisplayMode()
    return if (displayMode.showsPronunciation) RomanizeMode.UNDER else RomanizeMode.OFF
}

/**
 * Legacy Romanizer kept silently as an automatic fallback when [enabled] is true (e.g. '발음+번역' mode on an older
 * cached song without AI `reading_ko` or before AI translation arrives). Always skips Korean Hangul lines.
 */
@Composable
fun rememberFallbackRomanized(state: LyricsState, enabled: Boolean): List<LyricLine?>? {
    val c = LocalContainer.current
    val models by c.models.states.collectAsState()
    val lines = state.lines
    val skip = remember { Script.native("ko") + Script.native(Locale.getDefault().language) }
    val jaReady = models[ModelStore.Model.JAPANESE] == ModelStore.State.Ready
    val online by c.network.online.collectAsState()
    val roman by produceState<List<LyricLine?>?>(null, state.song.id, lines, skip, enabled, jaReady, online) {
        value = null
        if (!enabled || lines.isEmpty()) return@produceState
        if (lines.none { (Script.foreignIn(it.text) - skip).isNotEmpty() }) return@produceState
        value = runCatching {
            c.romanizer.romanize(
                state.song.id,
                lines,
                skip,
                network = c.network.online.value,
                title = state.song.title,
                artist = state.song.artists.joinToString(" ") { it.name },
                album = state.song.album?.title.orEmpty(),
            )
        }
            .onFailure { android.util.Log.w("PrismRoman", "Couldn't romanize the lyrics: $it") }
            .getOrNull()
            ?.takeIf { r -> r.any { it != null } }
    }
    return roman
}

/**
 * [state]'s lines in Latin letters, line for line (null for lines that need none), or null while pronunciation mode is
 * off or still being worked out.
 */
@Composable
fun rememberRomanized(state: LyricsState): List<LyricLine?>? {
    val mode = romanizeMode(state.song.id)
    return rememberFallbackRomanized(state, enabled = mode != RomanizeMode.OFF)
}

/** Whether [state]'s lyrics have any line in a script other than Latin letters. */
fun hasForeignScript(state: LyricsState): Boolean = state.lines.any { Script.foreignIn(it.text).isNotEmpty() }
