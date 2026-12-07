package com.prism.music.custom

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.music.data.model.Song
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 곡별 플레이리스트 정렬용 아티스트명 커스텀 저장소.
 *
 * 같은 아티스트가 곡마다 일본어(예: ヨルシカ) / 영어(예: Yorushika) / 한글로 표기되어
 * 아티스트순 정렬 시 분리되는 문제를 해결합니다.
 *
 * 우선순위:
 * 1. 이 곡 전용 정렬 아티스트명 (`song_<songId>`)
 * 2. 원본 아티스트명 일괄 통일 규칙 (`alias_<rawArtistLower>`)
 * 3. 곡의 기본 아티스트명 (`song.artistText`)
 */
object CustomArtistSortStore {
    const val PREFS_NAME = "star_artist_sort_prefs"
    private const val SONG_PREFIX = "song_"
    private const val ALIAS_PREFIX = "alias_"

    private val _version = MutableStateFlow(0)
    val versionFlow: StateFlow<Int> = _version.asStateFlow()

    @Volatile
    private var loaded = false
    private val songMap = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val aliasMap = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val lock = Any()

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            loadLocked(context.applicationContext)
            loaded = true
        }
    }

    private fun loadLocked(context: Context) {
        songMap.clear()
        aliasMap.clear()
        val all = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).all
        for ((k, v) in all) {
            val s = (v as? String)?.trim().orEmpty()
            if (s.isEmpty()) continue
            when {
                k.startsWith(SONG_PREFIX) -> songMap[k.removePrefix(SONG_PREFIX)] = s
                k.startsWith(ALIAS_PREFIX) -> aliasMap[k.removePrefix(ALIAS_PREFIX)] = s
            }
        }
    }

    fun reload(context: Context) {
        synchronized(lock) {
            loadLocked(context.applicationContext)
            loaded = true
        }
        _version.value = _version.value + 1
    }

    fun getSongOverride(context: Context, songId: String): String? {
        ensureLoaded(context)
        return songMap[songId]
    }

    fun getAliasOverride(context: Context, rawArtist: String): String? {
        ensureLoaded(context)
        val key = rawArtist.trim().lowercase()
        if (key.isEmpty()) return null
        return aliasMap[key]
    }

    /** 현재 곡에 커스텀 정렬 아티스트가 적용되어 있으면 그 값을, 아니면 null을 반환합니다. */
    fun getOverrideDisplay(context: Context, song: Song): String? {
        ensureLoaded(context)
        songMap[song.id]?.let { return it }
        val fullKey = song.artistText.trim().lowercase()
        if (fullKey.isNotEmpty()) aliasMap[fullKey]?.let { return it }
        val primaryKey = song.primaryArtist.trim().lowercase()
        if (primaryKey.isNotEmpty()) aliasMap[primaryKey]?.let { return it }
        return null
    }

    /** 정렬에 실제로 사용되는 아티스트명(원문 대소문자 유지) */
    fun effectiveSortArtist(context: Context, song: Song): String {
        return getOverrideDisplay(context, song) ?: song.artistText
    }

    /** 아티스트순 정렬 키 (소문자 정규화) */
    fun sortKey(context: Context, song: Song): String {
        return effectiveSortArtist(context, song).trim().lowercase()
    }

    fun flushToDisk(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (loaded) {
                val editor = prefs.edit().clear()
                for ((id, name) in songMap) {
                    if (id.isNotBlank() && name.isNotBlank()) editor.putString(SONG_PREFIX + id, name)
                }
                for ((raw, name) in aliasMap) {
                    if (raw.isNotBlank() && name.isNotBlank()) editor.putString(ALIAS_PREFIX + raw, name)
                }
                editor.commit()
            } else {
                prefs.edit().commit()
            }
        }
    }

    fun setSongSortArtist(context: Context, songId: String, sortArtist: String) {
        ensureLoaded(context)
        val cleaned = sortArtist.trim()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (cleaned.isEmpty()) {
            songMap.remove(songId)
            prefs.edit().remove(SONG_PREFIX + songId).commit()
        } else {
            songMap[songId] = cleaned
            prefs.edit().putString(SONG_PREFIX + songId, cleaned).commit()
        }
        _version.value = _version.value + 1
    }

    fun setArtistAlias(context: Context, rawArtist: String, sortArtist: String) {
        ensureLoaded(context)
        val rawKey = rawArtist.trim().lowercase()
        if (rawKey.isEmpty()) return
        val cleaned = sortArtist.trim()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (cleaned.isEmpty()) {
            aliasMap.remove(rawKey)
            prefs.edit().remove(ALIAS_PREFIX + rawKey).commit()
        } else {
            aliasMap[rawKey] = cleaned
            prefs.edit().putString(ALIAS_PREFIX + rawKey, cleaned).commit()
        }
        _version.value = _version.value + 1
    }

    fun clearForSong(context: Context, song: Song, alsoClearAlias: Boolean = false) {
        ensureLoaded(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit().remove(SONG_PREFIX + song.id)
        songMap.remove(song.id)
        if (alsoClearAlias) {
            val fullKey = song.artistText.trim().lowercase()
            if (fullKey.isNotEmpty()) {
                aliasMap.remove(fullKey)
                editor.remove(ALIAS_PREFIX + fullKey)
            }
            val primaryKey = song.primaryArtist.trim().lowercase()
            if (primaryKey.isNotEmpty()) {
                aliasMap.remove(primaryKey)
                editor.remove(ALIAS_PREFIX + primaryKey)
            }
        }
        editor.commit()
        _version.value = _version.value + 1
    }

    fun allSavedCustomNames(context: Context): List<String> {
        ensureLoaded(context)
        return (songMap.values + aliasMap.values)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { it.lowercase() }
    }

    @Composable
    fun rememberVersion(): Int {
        val context = LocalContext.current
        remember(context) { ensureLoaded(context) }
        val v by versionFlow.collectAsState()
        return v
    }
}

/**
 * 곡별 플레이리스트 정렬용 아티스트명 편집 바텀시트.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SortArtistEditSheet(
    song: Song,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val c = LocalContainer.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val rawArtist = song.artistText.trim()
    val existingSong = remember(song.id) { CustomArtistSortStore.getSongOverride(context, song.id) }
    val existingAlias = remember(song.id, rawArtist) { CustomArtistSortStore.getAliasOverride(context, rawArtist) }
    val currentEffective = existingSong ?: existingAlias ?: rawArtist

    var text by remember(song.id) { mutableStateOf(currentEffective) }
    var applyToSameRawArtist by remember(song.id) { mutableStateOf(existingAlias != null && existingSong == null) }

    // 빠른 선택 추천 칩: 이전에 등록한 정렬 아티스트명 + 보관함/최근 곡의 아티스트명
    val liked by c.library.liked.collectAsState()
    val recent by c.library.recent.collectAsState()
    val suggestions = remember(song.id, liked, recent) {
        val saved = CustomArtistSortStore.allSavedCustomNames(context)
        val fromLibrary = (recent.take(40) + liked.take(80))
            .map { it.primaryArtist.trim() }
            .filter { it.isNotEmpty() && !it.equals(rawArtist, ignoreCase = true) }
            .distinct()
            .take(12)
        (saved + fromLibrary).distinct().take(16)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CustomLiquidGlass.glassSheetContainerColor(MaterialTheme.colorScheme.surface),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { CustomLiquidGlass.GlassDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "정렬용 아티스트명 변경",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "원본 아티스트: ${rawArtist.ifEmpty { "알 수 없음" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "플레이리스트·보관함에서 '아티스트순' 정렬할 때 이 이름을 기준으로 묶여서 정렬됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("정렬에 적용할 아티스트명") },
                placeholder = { Text("예: ヨルシカ 또는 Yorushika") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (rawArtist.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { applyToSameRawArtist = !applyToSameRawArtist },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = applyToSameRawArtist,
                        onCheckedChange = { applyToSameRawArtist = it }
                    )
                    Text(
                        text = "원본이 '$rawArtist'인 모든 곡에도 함께 적용",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (suggestions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "빠른 선택 (기존 아티스트명)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        suggestions.forEach { candidate ->
                            FilterChip(
                                selected = text.trim().equals(candidate, ignoreCase = true),
                                onClick = { text = candidate },
                                label = {
                                    Text(
                                        text = candidate,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (existingSong != null || existingAlias != null) {
                    TextButton(
                        onClick = {
                            CustomArtistSortStore.clearForSong(context, song, alsoClearAlias = true)
                            Toast.makeText(context, "정렬 아티스트명을 원본으로 초기화했습니다", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                    ) {
                        Text("초기화")
                    }
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = onDismiss) {
                    Text("취소")
                }
                Button(
                    onClick = {
                        val value = text.trim()
                        if (value.isEmpty() || (value == rawArtist && !applyToSameRawArtist)) {
                            CustomArtistSortStore.clearForSong(context, song, alsoClearAlias = false)
                            Toast.makeText(context, "원본 아티스트명으로 적용되었습니다", Toast.LENGTH_SHORT).show()
                        } else if (applyToSameRawArtist && rawArtist.isNotEmpty()) {
                            CustomArtistSortStore.setSongSortArtist(context, song.id, "")
                            CustomArtistSortStore.setArtistAlias(context, rawArtist, value)
                            Toast.makeText(context, "'$rawArtist' 전체 곡의 정렬 아티스트가 '$value'(으)로 통일되었습니다", Toast.LENGTH_SHORT).show()
                        } else {
                            CustomArtistSortStore.setSongSortArtist(context, song.id, value)
                            Toast.makeText(context, "이 곡의 정렬 아티스트가 '$value'(으)로 적용되었습니다", Toast.LENGTH_SHORT).show()
                        }
                        onDismiss()
                    }
                ) {
                    Text("적용")
                }
            }
        }
    }
}
