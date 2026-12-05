package com.prism.music.custom

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * 알림창(상태바 서랍)에서 플로팅 가사를 1탭으로 켜고 끌 수 있는 조용한 빠른 제어 알림.
 */
object FloatingLyricsNotification {
    const val CHANNEL_ID = "floating_lyrics_control"
    const val NOTIFICATION_ID = 47201
    const val ACTION_TOGGLE = "com.prism.music.custom.ACTION_TOGGLE_FLOATING_LYRICS"

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "플로팅 가사 빠른 제어",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "알림창에서 다이나믹 아일랜드 플로팅 가사를 바로 켜거나 끕니다"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
        }
        nm.createNotificationChannel(channel)
    }

    fun sync(
        context: Context,
        config: FloatingLyricsConfig,
        songTitle: String?,
        hasSong: Boolean,
    ) {
        if (!config.showNotificationControl || !hasSong) {
            cancel(context)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val nmCompat = NotificationManagerCompat.from(context)
        if (!nmCompat.areNotificationsEnabled()) return

        ensureChannel(context)

        val hasOverlayPerm = FloatingLyricsSettings.canDrawOverlays(context)
        val active = config.enabled && hasOverlayPerm
        val needsPerm = config.enabled && !hasOverlayPerm

        val actionPendingIntent: PendingIntent = if (needsPerm) {
            // Android 12+ 알림 트램펄린 제한 회피: 권한 화면은 Activity PendingIntent로 직접 실행
            val permIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            PendingIntent.getActivity(
                context,
                NOTIFICATION_ID + 1,
                permIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        } else {
            val toggleIntent = Intent(context, FloatingLyricsToggleReceiver::class.java).apply {
                action = ACTION_TOGGLE
            }
            PendingIntent.getBroadcast(
                context,
                NOTIFICATION_ID,
                toggleIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        val cleanTitle = songTitle?.trim().orEmpty()
        val title = when {
            active -> "플로팅 가사 켜짐"
            needsPerm -> "플로팅 가사 · 권한 필요"
            else -> "플로팅 가사 꺼짐"
        }
        val subtitle = when {
            active -> if (cleanTitle.isNotEmpty()) "$cleanTitle · 탭하여 끄기" else "탭하여 플로팅 가사 끄기"
            needsPerm -> "탭하여 '다른 앱 위에 표시' 권한 허용"
            else -> if (cleanTitle.isNotEmpty()) "$cleanTitle · 탭하여 켜기" else "탭하여 플로팅 가사 켜기"
        }
        val buttonLabel = when {
            active -> "끄기"
            needsPerm -> "권한 설정"
            else -> "켜기"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(CustomNotificationIconHelper.getNotificationIcon(context))
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(actionPendingIntent)
            .addAction(0, buttonLabel, actionPendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        runCatching { nmCompat.notify(NOTIFICATION_ID, notification) }
    }

    fun cancel(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}

class FloatingLyricsToggleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != FloatingLyricsNotification.ACTION_TOGGLE) return
        val appCtx = context.applicationContext
        val cur = FloatingLyricsSettings.get(appCtx)
        val nextEnabled = !cur.enabled
        FloatingLyricsSettings.update(appCtx) { it.copy(enabled = nextEnabled) }
        if (nextEnabled && !FloatingLyricsSettings.canDrawOverlays(appCtx)) {
            // 알림을 권한 설정 상태로 즉시 갱신
            FloatingLyricsNotification.sync(appCtx, FloatingLyricsSettings.get(appCtx), null, hasSong = true)
        }
    }
}
