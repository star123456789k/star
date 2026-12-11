package com.prism.music.custom

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.custom.CustomLiquidGlass.specularGlassBorder
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.rememberHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class CalibrationPhase {
    READY,
    MEASURING,
    VERIFY,
}

/**
 * `AudioAttributes.USAGE_MEDIA` 기반 120 BPM (500ms 간격) 사인파 버스트 클릭음 생성기.
 * 음악 재생과 동일한 오디오 파이프라인(블루투스 A2DP, 외부 DSP 포함)을 통과하여
 * 실제 청감 지연을 정확히 측정하고 싱크 확인 화면과 동일한 위상으로 동기화합니다.
 */
internal class CalibrationMetronomeEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null

    @Volatile
    private var track: AudioTrack? = null

    @Volatile
    private var startElapsedMs: Long = 0L

    @Volatile
    private var running: Boolean = false

    private val beatBuffer: ShortArray by lazy { generate120BpmClickFrame() }

    fun start() {
        if (running) return
        running = true
        playJob?.cancel()
        playJob = scope.launch {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(CHUNK_SAMPLES * 2)
            val bufferBytes = maxOf(minBuf, CHUNK_SAMPLES * 4)

            val audioTrack = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(bufferBytes)
                    .build()
            }.getOrNull() ?: run {
                running = false
                return@launch
            }

            track = audioTrack
            startElapsedMs = SystemClock.elapsedRealtime()
            runCatching { audioTrack.play() }

            val frame = beatBuffer
            var cursor = 0
            try {
                while (isActive && running) {
                    val remain = frame.size - cursor
                    val count = minOf(CHUNK_SAMPLES, remain)
                    val written = audioTrack.write(frame, cursor, count, AudioTrack.WRITE_BLOCKING)
                    if (written < 0) break
                    cursor += written
                    if (cursor >= frame.size) cursor = 0
                }
            } finally {
                runCatching {
                    audioTrack.pause()
                    audioTrack.flush()
                    audioTrack.stop()
                }
                runCatching { audioTrack.release() }
                if (track === audioTrack) track = null
                running = false
            }
        }
    }

    /**
     * 현재 AudioTrack 재생 헤드 기준의 누적 재생 시간(ms).
     * AudioFlinger가 하드웨어/블루투스 스택으로 내보낸 기준 시점과 일치합니다.
     */
    fun currentPlaybackClockMs(): Long {
        val t = track
        if (t != null && running) {
            val headFrames = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
            if (headFrames > 0L) {
                return (headFrames * 1000L) / SAMPLE_RATE
            }
        }
        val origin = startElapsedMs
        return if (origin > 0L) (SystemClock.elapsedRealtime() - origin).coerceAtLeast(0L) else 0L
    }

    /** 현재 500ms(120 BPM) 비트 주기 내 경과 시간(`0..499ms`)을 반환합니다. */
    fun currentBeatElapsedMs(): Long =
        currentPlaybackClockMs() % AudioSyncPresetStore.CALIBRATION_BEAT_INTERVAL_MS

    fun stop() {
        running = false
        playJob?.cancel()
        playJob = null
    }

    fun release() {
        stop()
        scope.cancel()
    }

    companion object {
        const val SAMPLE_RATE = 44_100
        private const val BEAT_SAMPLES = SAMPLE_RATE / 2 // 500ms = 120 BPM
        private const val CHUNK_SAMPLES = 441 // 10ms chunk for responsive stop
        private const val CLICK_DURATION_SAMPLES = 970 // ~22ms crisp sine burst

        /**
         * 120 BPM(500ms) 한 박자의 PCM 버퍼를 합성합니다.
         * 선두 22ms에 부드러운 어택·지수 감쇠가 적용된 1046.5Hz(+2093Hz 배음) 사인파 버스트를 생성하고
         * 나머지 478ms는 완전 무음으로 채웁니다.
         */
        internal fun generate120BpmClickFrame(): ShortArray {
            val pcm = ShortArray(BEAT_SAMPLES)
            val attackSamples = 72 // ~1.6ms
            val fundamentalHz = 1046.5 // C6
            val harmonicHz = 2093.0 // C7
            for (i in 0 until CLICK_DURATION_SAMPLES) {
                val t = i.toDouble() / SAMPLE_RATE
                val attack = if (i < attackSamples) i.toDouble() / attackSamples else 1.0
                val decay = exp(-6.2 * (i.toDouble() / CLICK_DURATION_SAMPLES))
                val env = attack * decay
                val wave = sin(2.0 * PI * fundamentalHz * t) * 0.80 +
                    sin(2.0 * PI * harmonicHz * t) * 0.20
                val sample = (wave * env * Short.MAX_VALUE * 0.82).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                pcm[i] = sample.toShort()
            }
            return pcm
        }
    }
}

/**
 * Prism 리퀴드 글래스 스타일의 오디오 싱크 캘리브레이션 & 기기별 프리셋 관리 시트.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioSyncCalibrationSheet(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.45f

    LaunchedEffect(Unit) {
        AudioSyncPresetStore.refreshActiveDevice(context)
    }

    val activeDevice = AudioSyncPresetStore.rememberActiveDevice()
    val savedActiveOffsetMs = AudioSyncPresetStore.rememberActiveOffsetMs()
    val presets = AudioSyncPresetStore.rememberPresets()

    val metronome = remember { CalibrationMetronomeEngine() }
    DisposableEffect(Unit) {
        onDispose { metronome.release() }
    }

    var phase by remember { mutableStateOf(CalibrationPhase.READY) }
    val rawTaps = remember { mutableStateListOf<Long>() }
    var verifyOffsetMs by remember { mutableIntStateOf(savedActiveOffsetMs) }
    var lastTapRippleProgress by remember { mutableFloatStateOf(1f) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var ringPulseStrength by remember { mutableFloatStateOf(0f) }
    var savedFeedbackMessage by remember { mutableStateOf<String?>(null) }

    // 캘리브레이션 도중 출력 기기가 바뀌면 초기 상태의 기준값 갱신
    LaunchedEffect(activeDevice.key, savedActiveOffsetMs) {
        if (phase == CalibrationPhase.READY) {
            verifyOffsetMs = savedActiveOffsetMs
        }
    }

    // 측정/확인 중 120 BPM 오디오 엔진 구동 + 60/120fps 글래스 펄스 위상 업데이트
    LaunchedEffect(phase) {
        if (phase == CalibrationPhase.MEASURING || phase == CalibrationPhase.VERIFY) {
            metronome.start()
            while (true) {
                withFrameNanos {
                    val beatElapsedMs = metronome.currentBeatElapsedMs()
                    val nowMs = SystemClock.elapsedRealtime()
                    // 탭 피드백 파문 (260ms)
                    val tapElapsed = (nowMs - lastTapTimeMs).coerceAtLeast(0L)
                    lastTapRippleProgress = (tapElapsed / 260f).coerceIn(0f, 1f)

                    // 싱크 확인 단계에서는 계산된 오프셋만큼 지연된 시점에 유리 펄스가 반짝임
                    val visualPhaseMs = if (phase == CalibrationPhase.VERIFY) {
                        val shift = verifyOffsetMs % AudioSyncPresetStore.CALIBRATION_BEAT_INTERVAL_MS.toInt()
                        (beatElapsedMs - shift + AudioSyncPresetStore.CALIBRATION_BEAT_INTERVAL_MS) %
                            AudioSyncPresetStore.CALIBRATION_BEAT_INTERVAL_MS
                    } else {
                        beatElapsedMs
                    }
                    // 0ms 직후 강하게 반짝이고 220ms 동안 유리빛이 자연스럽게 사그라드는 펄스 곡선
                    ringPulseStrength = if (visualPhaseMs < 220L) {
                        val norm = visualPhaseMs / 220f
                        (1f - norm) * (1f - norm)
                    } else {
                        0f
                    }
                }
            }
        } else {
            metronome.stop()
            ringPulseStrength = 0f
            lastTapRippleProgress = 1f
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val accent = CustomLiquidGlass.harmonizeAccentForGlass(scheme.primary, isDark)
    val sheetBg = CustomLiquidGlass.glassReadingSheetContainerColor(scheme.surface)
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    ModalBottomSheet(
        onDismissRequest = {
            metronome.stop()
            onDismiss()
        },
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = sheetBg,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = if (isDark) 0.44f else 0.24f),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(scheme.onSurface.copy(alpha = 0.26f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 상단 헤더: 제목 + 닫기
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "오디오 싱크 맞추기",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "가사 · 808 햅틱 · 비주얼라이저 타이밍을 출력 기기에 맞춰요",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        metronome.stop()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("audio_sync_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "닫기",
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // 현재 연결된 출력 기기 배지 (예: Galaxy Buds · 340ms)
            ActiveOutputDeviceBanner(
                device = activeDevice,
                offsetMs = if (phase == CalibrationPhase.VERIFY) verifyOffsetMs else savedActiveOffsetMs,
                accent = accent,
                isDark = isDark,
            )

            Spacer(Modifier.height(22.dp))

            // 중앙 리퀴드 글래스 펄스 링 & 탭 영역
            GlassPulseCalibrationRing(
                phase = phase,
                pulseStrength = ringPulseStrength,
                tapRippleProgress = lastTapRippleProgress,
                tapCount = rawTaps.size,
                verifyOffsetMs = verifyOffsetMs,
                accent = accent,
                isDark = isDark,
                onMeasureTap = {
                    val delayMs = metronome.currentBeatElapsedMs()
                    rawTaps.add(delayMs)
                    lastTapTimeMs = SystemClock.elapsedRealtime()
                    haptics.tick()
                    savedFeedbackMessage = null
                    if (rawTaps.size >= AudioSyncPresetStore.CALIBRATION_TOTAL_TAPS) {
                        val calibrated = AudioSyncPresetStore.computeCalibratedOffsetMs(rawTaps.toList())
                        verifyOffsetMs = calibrated
                        phase = CalibrationPhase.VERIFY
                    }
                },
            )

            Spacer(Modifier.height(18.dp))

            // 단계별 인터랙션 영역
            AnimatedContent(
                targetState = phase,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "audio_sync_phase",
            ) { currentPhase ->
                when (currentPhase) {
                    CalibrationPhase.READY -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "120 BPM 클릭음이 들릴 때마다 가운데 유리 링을 8번 탭해 주세요.\n처음 2회는 워밍업으로 자동 제외돼요.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                lineHeight = 20.sp,
                            )
                            Spacer(Modifier.height(18.dp))
                            // 화면 대표 단일 CTA (순백/강조 앵커)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(if (isDark) Color.White else scheme.primary)
                                    .clickable(role = Role.Button) {
                                        rawTaps.clear()
                                        savedFeedbackMessage = null
                                        phase = CalibrationPhase.MEASURING
                                    }
                                    .testTag("audio_sync_start_button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = PrismIcons.Equalizer,
                                        contentDescription = null,
                                        tint = if (isDark) Color(0xFF101318) else scheme.onPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = "캘리브레이션 시작",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isDark) Color(0xFF101318) else scheme.onPrimary,
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            // 바로 미세 조정 / 싱크 확인 진입 버튼 (보조 유리 칩)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(syncGlassChipFill(isDark))
                                    .specularGlassBorder(RoundedCornerShape(16.dp), isDark, 0.85.dp)
                                    .clickable(role = Role.Button) {
                                        verifyOffsetMs = savedActiveOffsetMs
                                        savedFeedbackMessage = null
                                        phase = CalibrationPhase.VERIFY
                                    }
                                    .testTag("audio_sync_manual_verify_button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "현재 오프셋(${savedActiveOffsetMs}ms)으로 바로 싱크 확인 · 미세 조정",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = scheme.onSurface,
                                )
                            }
                        }
                    }

                    CalibrationPhase.MEASURING -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // 8회 진행 점 표시 (처음 2개는 워밍업)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                repeat(AudioSyncPresetStore.CALIBRATION_TOTAL_TAPS) { idx ->
                                    val filled = idx < rawTaps.size
                                    val isWarmup = idx < AudioSyncPresetStore.CALIBRATION_WARMUP_TAPS
                                    val dotColor = when {
                                        filled && isWarmup -> accent.copy(alpha = 0.55f)
                                        filled -> if (isDark) Color.White else accent
                                        isWarmup -> scheme.onSurface.copy(alpha = 0.14f)
                                        else -> scheme.onSurface.copy(alpha = 0.24f)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(if (filled) 10.dp else 8.dp)
                                            .clip(CircleShape)
                                            .background(dotColor),
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = if (rawTaps.size < AudioSyncPresetStore.CALIBRATION_WARMUP_TAPS) {
                                    "리듬에 맞춰 탭해 주세요 (워밍업 ${rawTaps.size}/${AudioSyncPresetStore.CALIBRATION_WARMUP_TAPS})"
                                } else {
                                    "클릭음이 들리는 순간 바로 탭해 주세요 (${rawTaps.size}/${AudioSyncPresetStore.CALIBRATION_TOTAL_TAPS})"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurface,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(14.dp))
                            Box(
                                modifier = Modifier
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(syncGlassChipFill(isDark))
                                    .specularGlassBorder(RoundedCornerShape(16.dp), isDark, 0.85.dp)
                                    .clickable(role = Role.Button) {
                                        rawTaps.clear()
                                        phase = CalibrationPhase.READY
                                    }
                                    .padding(horizontal = 24.dp)
                                    .testTag("audio_sync_cancel_button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "측정 취소",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = scheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    CalibrationPhase.VERIFY -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "싱크 확인 · 링의 반짝임과 클릭음이 일치하는지 확인해 주세요",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(12.dp))
                            // -10ms / 오프셋 표시 / +10ms 미세 조정 바
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                GlassStepButton(
                                    label = "-10ms",
                                    icon = PrismIcons.Remove,
                                    isDark = isDark,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("audio_sync_minus_10_button"),
                                    onClick = {
                                        haptics.tick()
                                        verifyOffsetMs = AudioSyncPresetStore.clampOffsetMs(verifyOffsetMs - 10)
                                    },
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1.1f)
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(syncGlassSelectedFill(accent, isDark))
                                        .specularGlassBorder(RoundedCornerShape(16.dp), isDark, 0.9.dp, accentTint = accent),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "${verifyOffsetMs}ms",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = scheme.onSurface,
                                    )
                                }
                                GlassStepButton(
                                    label = "+10ms",
                                    icon = Icons.Rounded.Add,
                                    isDark = isDark,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("audio_sync_plus_10_button"),
                                    onClick = {
                                        haptics.tick()
                                        verifyOffsetMs = AudioSyncPresetStore.clampOffsetMs(verifyOffsetMs + 10)
                                    },
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                // 다시 측정 (보조 유리 버튼)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(syncGlassChipFill(isDark))
                                        .specularGlassBorder(RoundedCornerShape(16.dp), isDark, 0.85.dp)
                                        .clickable(role = Role.Button) {
                                            rawTaps.clear()
                                            savedFeedbackMessage = null
                                            phase = CalibrationPhase.MEASURING
                                        }
                                        .testTag("audio_sync_retry_button"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            tint = scheme.onSurface,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = "다시 측정",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = scheme.onSurface,
                                        )
                                    }
                                }
                                // 현재 기기에 저장 (대표 CTA)
                                Box(
                                    modifier = Modifier
                                        .weight(1.35f)
                                        .height(50.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (isDark) Color.White else scheme.primary)
                                        .clickable(role = Role.Button) {
                                            AudioSyncPresetStore.savePresetForCurrentDevice(context, verifyOffsetMs)
                                            haptics.click()
                                            savedFeedbackMessage = "${activeDevice.name} · ${verifyOffsetMs}ms 저장됨"
                                            phase = CalibrationPhase.READY
                                        }
                                        .testTag("audio_sync_save_button"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = if (isDark) Color(0xFF101318) else scheme.onPrimary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = "이 기기에 저장",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isDark) Color(0xFF101318) else scheme.onPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (savedFeedbackMessage != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = savedFeedbackMessage.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    fontWeight = FontWeight.Medium,
                )
            }

            Spacer(Modifier.height(22.dp))

            // 저장된 출력 기기별 프리셋 목록 & 초기화
            SavedDevicePresetsSection(
                presets = presets,
                activeDeviceKey = activeDevice.key,
                accent = accent,
                isDark = isDark,
                onDelete = { key -> AudioSyncPresetStore.deletePreset(context, key) },
                onResetAll = { AudioSyncPresetStore.resetAllPresets(context) },
            )

            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun ActiveOutputDeviceBanner(
    device: AudioOutputDeviceInfo,
    offsetMs: Int,
    accent: Color,
    isDark: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(syncGlassCardFill(isDark))
            .specularGlassBorder(shape, isDark, 0.85.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("audio_sync_active_device_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(syncGlassSelectedFill(accent, isDark)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = outputDeviceIcon(device),
                contentDescription = null,
                tint = scheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "현재 출력 기기",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
            Text(
                text = device.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(syncGlassInsetFill(isDark))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = "${AudioSyncPresetStore.clampOffsetMs(offsetMs)}ms",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (offsetMs > 0) accent else scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GlassPulseCalibrationRing(
    phase: CalibrationPhase,
    pulseStrength: Float,
    tapRippleProgress: Float,
    tapCount: Int,
    verifyOffsetMs: Int,
    accent: Color,
    isDark: Boolean,
    onMeasureTap: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val interactive = phase == CalibrationPhase.MEASURING
    val smoothPulse by animateFloatAsState(
        targetValue = pulseStrength,
        animationSpec = tween(durationMillis = 48, easing = FastOutSlowInEasing),
        label = "pulse_ring",
    )

    val ringModifier = Modifier
        .size(214.dp)
        .clip(CircleShape)
        .semantics {
            contentDescription = if (interactive) "클릭음이 들릴 때 탭" else "오디오 싱크 펄스 링"
        }
        .then(
            if (interactive) {
                Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        // 손가락이 닿는 즉시(DOWN) 타임스탬프를 기록하여 탭 업 지연 제거
                        awaitFirstDown(requireUnconsumed = false)
                        onMeasureTap()
                    }
                }
            } else {
                Modifier
            },
        )
        .testTag("audio_sync_pulse_ring")

    Box(
        modifier = ringModifier,
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.34f
            val pulseBoost = if (phase == CalibrationPhase.VERIFY) smoothPulse else smoothPulse * 0.45f
            val activeRadius = baseRadius * (1f + 0.08f * pulseBoost)

            // 1. 싱크 확인 단계의 외부 유리 빛 펄스 글로우
            if (pulseBoost > 0.01f) {
                val glowRadius = baseRadius * (1.22f + 0.24f * pulseBoost)
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to accent.copy(alpha = (0.34f * pulseBoost).coerceAtMost(0.42f)),
                        0.58f to Color.White.copy(alpha = (0.16f * pulseBoost).coerceAtMost(0.24f)),
                        1.0f to Color.Transparent,
                        center = center,
                        radius = glowRadius,
                    ),
                    radius = glowRadius,
                    center = center,
                )
            }

            // 2. 탭 시 바깥으로 퍼지는 미니멀 유리 파문 링
            if (tapRippleProgress < 0.99f) {
                val rippleAlpha = (1f - tapRippleProgress) * 0.62f
                val rippleRadius = baseRadius * (1.02f + 0.42f * tapRippleProgress)
                drawCircle(
                    color = Color.White.copy(alpha = rippleAlpha),
                    radius = rippleRadius,
                    center = center,
                    style = Stroke(width = (2.2f * (1f - tapRippleProgress * 0.5f)).dp.toPx()),
                )
            }

            // 3. 중앙 리퀴드 글래스 바디 (반투명 유리 렌즈 + 상단 스펙큘러 하이라이트)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to (if (isDark) Color.White else accent).copy(alpha = 0.14f + 0.18f * pulseBoost),
                    0.70f to (if (isDark) Color.White else scheme.onSurface).copy(alpha = 0.07f + 0.08f * pulseBoost),
                    1.0f to accent.copy(alpha = 0.12f + 0.14f * pulseBoost),
                    center = Offset(center.x, center.y - activeRadius * 0.28f),
                    radius = activeRadius * 1.15f,
                ),
                radius = activeRadius,
                center = center,
            )

            // 4. 유리 외곽 방향성 스펙큘러 림 (상단 밝음 → 하단 은은)
            drawCircle(
                brush = Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = (0.58f + 0.34f * pulseBoost).coerceAtMost(0.95f)),
                    0.45f to Color.White.copy(alpha = 0.16f + 0.16f * pulseBoost),
                    1.0f to accent.copy(alpha = 0.32f + 0.28f * pulseBoost),
                    startY = center.y - activeRadius,
                    endY = center.y + activeRadius,
                ),
                radius = activeRadius,
                center = center,
                style = Stroke(width = (1.35f + 0.9f * pulseBoost).dp.toPx()),
            )

            // 5. 바깥 보조 동심 유리 가이드 링
            drawCircle(
                color = (if (isDark) Color.White else scheme.onSurface).copy(alpha = 0.10f + 0.12f * pulseBoost),
                radius = baseRadius * 1.24f,
                center = center,
                style = Stroke(width = 0.9.dp.toPx()),
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            when (phase) {
                CalibrationPhase.READY -> {
                    Text(
                        text = "${AudioSyncPresetStore.CALIBRATION_BPM} BPM",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                    )
                    Text(
                        text = "준비됨",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }

                CalibrationPhase.MEASURING -> {
                    Text(
                        text = "TAP",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                    )
                    Text(
                        text = "$tapCount / ${AudioSyncPresetStore.CALIBRATION_TOTAL_TAPS}",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                CalibrationPhase.VERIFY -> {
                    Text(
                        text = "${verifyOffsetMs}ms",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                    )
                    Text(
                        text = "싱크 확인 중",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassStepButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(shape)
            .background(syncGlassChipFill(isDark))
            .specularGlassBorder(shape, isDark, 0.85.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = scheme.onSurface,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = scheme.onSurface,
        )
    }
}

@Composable
private fun SavedDevicePresetsSection(
    presets: List<AudioSyncPreset>,
    activeDeviceKey: String,
    accent: Color,
    isDark: Boolean,
    onDelete: (String) -> Unit,
    onResetAll: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val containerShape = RoundedCornerShape(20.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(containerShape)
            .background(syncGlassCardFill(isDark))
            .specularGlassBorder(containerShape, isDark, 0.8.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "저장된 기기 프리셋",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
            )
            if (presets.isNotEmpty()) {
                Text(
                    text = "전체 초기화",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.error.copy(alpha = 0.88f),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onResetAll)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("audio_sync_reset_all_button"),
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        if (presets.isEmpty()) {
            Text(
                text = "저장된 프리셋이 없어요. 기기를 연결하고 캘리브레이션하면 출력 기기 전환 시 자동으로 적용돼요.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                lineHeight = 18.sp,
            )
        } else {
            presets.forEachIndexed { idx, preset ->
                val isActive = preset.deviceKey == activeDeviceKey
                if (idx > 0) {
                    Spacer(Modifier.height(6.dp))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isActive) {
                                syncGlassSelectedFill(accent, isDark)
                            } else {
                                syncGlassInsetFill(isDark)
                            },
                        )
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (preset.deviceKey.startsWith("builtin:")) PrismIcons.Speaker else PrismIcons.Headphones,
                        contentDescription = null,
                        tint = if (isActive) accent else scheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = preset.deviceName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isActive) {
                            Text(
                                text = "현재 적용 중",
                                style = MaterialTheme.typography.labelSmall,
                                color = accent,
                            )
                        }
                    }
                    Text(
                        text = "${preset.offsetMs}ms",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    IconButton(
                        onClick = { onDelete(preset.deviceKey) },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = PrismIcons.Delete,
                            contentDescription = "${preset.deviceName} 프리셋 삭제",
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun syncGlassCardFill(isDark: Boolean): Color =
    if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)

private fun syncGlassChipFill(isDark: Boolean): Color =
    if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.055f)

private fun syncGlassInsetFill(isDark: Boolean): Color =
    if (isDark) Color.Black.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.05f)

private fun syncGlassSelectedFill(accent: Color, isDark: Boolean): Color =
    accent.copy(alpha = if (isDark) 0.22f else 0.14f)

private fun outputDeviceIcon(device: AudioOutputDeviceInfo) = when {
    device.type == AudioSyncPresetStore.TYPE_BUILTIN_SPEAKER ||
        device.type == AudioSyncPresetStore.TYPE_BUILTIN_EARPIECE -> PrismIcons.Speaker
    device.type == AudioSyncPresetStore.TYPE_USB_DEVICE ||
        device.type == AudioSyncPresetStore.TYPE_USB_ACCESSORY ||
        device.type == AudioSyncPresetStore.TYPE_USB_HEADSET -> PrismIcons.Usb
    else -> PrismIcons.Headphones
}
