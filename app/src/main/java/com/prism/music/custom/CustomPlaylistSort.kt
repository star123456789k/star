package com.prism.music.custom

import android.content.Context
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.prism.music.data.model.Song
import com.prism.music.ui.theme.PrismIcons

enum class SortDirection(val label: String) {
    ASCENDING("오름차순"),
    DESCENDING("내림차순");

    fun toggled(): SortDirection = when (this) {
        ASCENDING -> DESCENDING
        DESCENDING -> ASCENDING
    }
}

/**
 * 플레이리스트 정렬 방향(오름차순/내림차순) 관리 및 상태 저장
 */
object CustomPlaylistSort {
    private const val PREFS_NAME = "star_custom_prefs"
    private const val KEY_PREFIX = "sort_dir_"

    fun getDirection(context: Context, listId: String?): SortDirection {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = KEY_PREFIX + (listId ?: "global")
        val saved = prefs.getString(key, null)
            ?: prefs.getString(KEY_PREFIX + "global", SortDirection.ASCENDING.name)
        return try {
            SortDirection.valueOf(saved ?: SortDirection.ASCENDING.name)
        } catch (_: Exception) {
            SortDirection.ASCENDING
        }
    }

    fun setDirection(context: Context, listId: String?, direction: SortDirection) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = KEY_PREFIX + (listId ?: "global")
        prefs.edit().putString(key, direction.name).apply()
    }

    fun applyDirection(songs: List<Song>, direction: SortDirection): List<Song> {
        return if (direction == SortDirection.DESCENDING) songs.asReversed() else songs
    }

    @Composable
    fun SortDirectionToggle(
        direction: SortDirection,
        onToggle: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        val isDesc = direction == SortDirection.DESCENDING
        IconButton(onClick = onToggle, modifier = modifier) {
            Icon(
                imageVector = if (isDesc) PrismIcons.ChevronDown else PrismIcons.ChevronUp,
                contentDescription = if (isDesc) "내림차순 (Descending)" else "오름차순 (Ascending)",
                tint = if (isDesc) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    @Composable
    fun SortMenuItems(
        currentDirection: SortDirection,
        onSelectDirection: (SortDirection) -> Unit
    ) {
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("오름차순 (Ascending)") },
            onClick = { onSelectDirection(SortDirection.ASCENDING) },
            trailingIcon = {
                if (currentDirection == SortDirection.ASCENDING) Icon(PrismIcons.Check, null)
            }
        )
        DropdownMenuItem(
            text = { Text("내림차순 (Descending)") },
            onClick = { onSelectDirection(SortDirection.DESCENDING) },
            trailingIcon = {
                if (currentDirection == SortDirection.DESCENDING) Icon(PrismIcons.Check, null)
            }
        )
    }
}
