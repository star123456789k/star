package com.prism.music.custom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import com.prism.music.playback.ReactiveAudioEngine
import com.prism.music.playback.ReactiveAudioFrame
import com.prism.music.playback.toSong
import com.prism.music.ui.player.BassHapticEngine
import com.prism.music.ui.tv.TvDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * PlaybackService에서 실행되는 전역 서브우퍼·저음 촉각 햅틱 컨트롤러.
 * - 앱 내 재생 화면뿐 아니라 홈 화면·다른 앱 사용 중에도 동일하게 연속 극저음 럼블 + 킥 햅틱을 전달합니다.
 * - `ReactiveAudioEngine`의 타임스탬프 동기화 FFT 링 버퍼(512슬롯 ≈ 5.4초)에서 `player.currentPosition`에
 *   정확히 대응하는 프레임을 조회해 ExoPlayer 오디오 선행 버퍼 밀림을 자동 보정하며,
 *   물리 진동 모터 기동 리드(+14ms) 및 사용자 싱크 오프셋(블루투스 지연 보정 등)까지 반영합니다.
 * - 설정 강도가 `끄기(0)`이거나, 일시정지, 또는 화면 꺼짐 시 즉시 `ReactiveAudioEngine`을 해제해 CPU/배터리를 0%로 유지합니다.
 */
class GlobalBassHapticController(
    private val context: Context,
    private val player: Player,
    private val scope: CoroutineScope,
) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val engine = BassHapticEngine(context.applicationContext)
    private val audioFrame = ReactiveAudioFrame(ReactiveAudioEngine.BAND_COUNT)

    private var levelJob: Job? = null
    private var syncJob: Job? = null
    private var tickJob: Job? = null
    private var receiverRegistered = false
    private var audioAcquired = false

    private var hapticLevel: Int = CustomSettings.getBassHapticLevel(context)
    @Volatile private var syncOffsetMs: Int = CustomSettings.getBassHapticSyncMs(context)
    private var screenInteractive: Boolean = true
    private var currentSongId: String? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    syncLoop()
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenInteractive = true
                    syncLoop()
                }
            }
        }
    }

    fun start() {
        if (TvDevice.isTv(context)) return
        screenInteractive = power?.isInteractive != false
        registerScreenReceiver()

        levelJob = scope.launch(Dispatchers.Main) {
            CustomSettings.observeBassHapticLevel(context).collect { level ->
                hapticLevel = level
                syncLoop()
            }
        }
        syncJob = scope.launch(Dispatchers.Main) {
            CustomSettings.observeBassHapticSyncMs(context).collect { offset ->
                syncOffsetMs = offset
            }
        }
        onSongChanged()
        onPlaybackChanged()
    }

    fun stop() {
        levelJob?.cancel()
        levelJob = null
        syncJob?.cancel()
        syncJob = null
        stopLoop()
        unregisterScreenReceiver()
        currentSongId = null
    }

    fun onSongChanged() {
        if (TvDevice.isTv(context)) return
        currentSongId = player.currentMediaItem?.toSong()?.id ?: player.currentMediaItem?.mediaId
        engine.reset(cancelActive = true)
        syncLoop()
    }

    fun onPlaybackChanged() {
        if (TvDevice.isTv(context)) return
        syncLoop()
    }

    private fun syncLoop() {
        val active = !TvDevice.isTv(context) &&
            hapticLevel > 0 &&
            screenInteractive &&
            player.isPlaying &&
            currentSongId != null

        if (!active) {
            stopLoop()
            return
        }

        if (!audioAcquired) {
            ReactiveAudioEngine.acquire()
            audioAcquired = true
        }
        if (tickJob?.isActive == true) return

        tickJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                val songId = currentSongId
                if (hapticLevel <= 0 || !screenInteractive || !player.isPlaying || songId == null) {
                    break
                }
                // 물리 진동 모터 기동 리드(+14ms) 적용 후, 사용자 싱크 오프셋(+ms = 블루투스 등 소리 지연에 맞춰 진동 늦춤) 반영
                val samplePosMs = (player.currentPosition + MOTOR_LEAD_MS - syncOffsetMs.toLong()).coerceAtLeast(0L)
                val matched = ReactiveAudioEngine.sampleAt(samplePosMs, songId.hashCode(), audioFrame)
                if (!matched) audioFrame.decay(0.016f)
                engine.step(
                    bassImpact = audioFrame.bassImpact,
                    subBassEnergy = audioFrame.subBassEnergy,
                    level = hapticLevel,
                    playing = true,
                )
                delay(16L)
            }
            stopLoop()
        }
    }

    private fun stopLoop() {
        tickJob?.cancel()
        tickJob = null
        if (audioAcquired) {
            audioAcquired = false
            ReactiveAudioEngine.release()
        }
        audioFrame.clear()
        engine.reset(cancelActive = true)
    }

    private fun registerScreenReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
    }

    private fun unregisterScreenReceiver() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { context.unregisterReceiver(screenReceiver) }
    }

    private companion object {
        /** LRA 리니어 모터 IPC + 물리 기동 시간(~14ms) 선행 보정. */
        const val MOTOR_LEAD_MS = 14L
    }
}
