package com.prism.music.custom

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.prism.music.R

/**
 * 상단 알림창(빠른 설정 패널)에서 다이나믹 아일랜드 플로팅 가사를 1탭으로 ON/OFF 하는 Quick Settings 타일.
 */
class FloatingLyricsTileService : TileService() {

    override fun onStartListening() {
        refresh()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val cur = FloatingLyricsSettings.get(this)
        val hasPerm = FloatingLyricsSettings.canDrawOverlays(this)
        if (!cur.enabled || !hasPerm) {
            FloatingLyricsSettings.update(this) { it.copy(enabled = true) }
            if (!hasPerm) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= 34) {
                    startActivityAndCollapse(
                        PendingIntent.getActivity(
                            this,
                            0,
                            permIntent,
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                        )
                    )
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(permIntent)
                }
            }
        } else {
            FloatingLyricsSettings.update(this) { it.copy(enabled = false) }
        }
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val config = FloatingLyricsSettings.get(this)
        val hasPerm = FloatingLyricsSettings.canDrawOverlays(this)
        val active = config.enabled && hasPerm
        val needsPerm = config.enabled && !hasPerm

        tile.label = getString(R.string.tile_floating_lyrics)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_floating_lyrics)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                active -> "켜짐"
                needsPerm -> "권한 필요"
                else -> "꺼짐"
            }
        }
        tile.contentDescription = when {
            active -> "플로팅 가사 켜짐, 탭하여 끄기"
            needsPerm -> "플로팅 가사 권한 필요"
            else -> "플로팅 가사 꺼짐, 탭하여 켜기"
        }
        tile.updateTile()
    }

    companion object {
        fun update(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, FloatingLyricsTileService::class.java))
            }
        }
    }
}
