package com.prism.music.custom

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 현재 활성 오디오 출력 기기 정보.
 */
data class AudioOutputDeviceInfo(
    val key: String,
    val name: String,
    val type: Int,
    val isWireless: Boolean,
)

/**
 * 출력 기기별 저장된 오디오 싱크 오프셋 프리셋.
 */
data class AudioSyncPreset(
    val deviceKey: String,
    val deviceName: String,
    val offsetMs: Int,
    val isWireless: Boolean,
    val updatedAtMs: Long = 0L,
)

/**
 * 출력 기기별 오디오 싱크 오프셋 저장소 및 실시간 자동 전환 매니저.
 *
 * - [AudioManager.registerAudioDeviceCallback]으로 현재 활성 출력 기기(내장 스피커, 유선 이어폰,
 *   USB 오디오, 각 블루투스 기기명)를 실시간 감지합니다.
 * - 기기별 `offsetMs` (`0..1200ms`, 내장 스피커·유선 기본값 `0ms`)를 SharedPreferences에 영구 저장합니다.
 * - 출력 기기가 전환될 때마다 저장된 프리셋의 `offsetMs`를 즉시 [activeOffsetMs] [StateFlow]로 반영합니다.
 */
object AudioSyncPresetStore {
    const val MIN_OFFSET_MS = 0
    const val MAX_OFFSET_MS = 1200
    const val CALIBRATION_BPM = 120
    const val CALIBRATION_BEAT_INTERVAL_MS = 500L
    const val CALIBRATION_TOTAL_TAPS = 8
    const val CALIBRATION_WARMUP_TAPS = 2

    private const val PREFS_NAME = "prism_audio_sync_presets_v1"
    private const val KEY_PRESETS_JSON = "presets_json"

    // Android AudioDeviceInfo.TYPE_* 상수 (JVM 단위 테스트 호환을 위해 수치 명시)
    internal const val TYPE_BUILTIN_EARPIECE = 1
    internal const val TYPE_BUILTIN_SPEAKER = 2
    internal const val TYPE_WIRED_HEADSET = 3
    internal const val TYPE_WIRED_HEADPHONES = 4
    internal const val TYPE_LINE_ANALOG = 5
    internal const val TYPE_LINE_DIGITAL = 6
    internal const val TYPE_BLUETOOTH_SCO = 7
    internal const val TYPE_BLUETOOTH_A2DP = 8
    internal const val TYPE_HDMI = 9
    internal const val TYPE_USB_DEVICE = 11
    internal const val TYPE_USB_ACCESSORY = 12
    internal const val TYPE_AUX_LINE = 19
    internal const val TYPE_USB_HEADSET = 22
    internal const val TYPE_HEARING_AID = 23
    internal const val TYPE_BLE_HEADSET = 26
    internal const val TYPE_BLE_SPEAKER = 27
    internal const val TYPE_BLE_BROADCAST = 30

    private val defaultSpeaker = AudioOutputDeviceInfo(
        key = "builtin:speaker",
        name = "내장 스피커",
        type = TYPE_BUILTIN_SPEAKER,
        isWireless = false,
    )

    private val started = AtomicBoolean(false)
    private val lock = Any()
    private var appContext: Context? = null
    private var audioManager: AudioManager? = null
    private var presetsMap: LinkedHashMap<String, AudioSyncPreset> = linkedMapOf()

    private val _activeDevice = MutableStateFlow(defaultSpeaker)
    val activeDevice: StateFlow<AudioOutputDeviceInfo> = _activeDevice.asStateFlow()

    private val _activeOffsetMs = MutableStateFlow(0)
    val activeOffsetMs: StateFlow<Int> = _activeOffsetMs.asStateFlow()

    private val _presets = MutableStateFlow<List<AudioSyncPreset>>(emptyList())
    val presets: StateFlow<List<AudioSyncPreset>> = _presets.asStateFlow()

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshActiveDeviceInternal()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshActiveDeviceInternal()
        }
    }

    /** 오프셋을 유효 범위(`0..1200ms`)로 고정합니다. */
    fun clampOffsetMs(offsetMs: Int): Int = offsetMs.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)

    /** 가사·비주얼라이저·UI 표시용 재생 위치에 오디오 출력 지연 오프셋을 적용합니다. */
    fun applySyncedPosition(positionMs: Long, offsetMs: Int): Long =
        (positionMs - clampOffsetMs(offsetMs).toLong()).coerceAtLeast(0L)

    /** 기기 이름과 적용 중인 오프셋 요약 문자열(예: `Galaxy Buds · 340ms`)을 반환합니다. */
    fun formatDeviceSummary(device: AudioOutputDeviceInfo, offsetMs: Int): String =
        "${device.name} · ${clampOffsetMs(offsetMs)}ms"

    /**
     * 캘리브레이션 탭 지연(ms) 목록으로부터 대표 오프셋(`0..1200ms`)을 계산합니다.
     * - 처음 2회 워밍업 탭을 제외합니다.
     * - 0ms 부근에서 선행 탭(예: 485ms)과 후행 탭(예: 15ms)이 섞이는 경계 현상을 보정합니다.
     * - 극단치(최소/최대 및 MAD 이상치)를 제거한 뒤 중앙값(median)을 반환합니다.
     */
    fun computeCalibratedOffsetMs(
        rawTapDelaysMs: List<Long>,
        beatIntervalMs: Long = CALIBRATION_BEAT_INTERVAL_MS,
    ): Int {
        if (rawTapDelaysMs.isEmpty()) return 0
        val afterWarmup = if (rawTapDelaysMs.size > CALIBRATION_WARMUP_TAPS) {
            rawTapDelaysMs.drop(CALIBRATION_WARMUP_TAPS)
        } else {
            rawTapDelaysMs
        }
        if (afterWarmup.isEmpty()) return 0

        val normalized = afterWarmup.map { it.coerceIn(0L, MAX_OFFSET_MS.toLong()) }

        // 내장 스피커(0ms 근처)에서 사용자가 비트보다 약간 빠르게 탭하면 beatIntervalMs 직전 값(예: 485ms)이 나올 수 있음.
        // 과반수 탭이 0ms/비트 직전 경계에 모여 있고 양쪽이 함께 나타날 때만 직전 값을 0ms 선행 탭으로 보정.
        val nearBoundaryCount = normalized.count { it < 70L || it in (beatIntervalMs - 70L)..beatIntervalMs }
        val straddlesZero = beatIntervalMs > 200L &&
            nearBoundaryCount > normalized.size / 2 &&
            normalized.any { it < 70L } &&
            normalized.any { it in (beatIntervalMs - 70L)..beatIntervalMs }
        val unwrapped = if (straddlesZero) {
            normalized.map { v -> if (v in (beatIntervalMs - 70L)..beatIntervalMs) 0L else v }
        } else {
            normalized
        }

        val sorted = unwrapped.sorted()
        val trimmed = if (sorted.size >= 4) {
            // 극단치 1차 제거: 최소·최대 1개씩 제거
            val core = sorted.subList(1, sorted.size - 1)
            val med = medianOfSorted(core)
            val absDevs = core.map { abs(it - med) }.sorted()
            val mad = medianOfSortedDoubles(absDevs)
            val threshold = max(65.0, mad * 2.5)
            val inliers = core.filter { abs(it - med) <= threshold }
            if (inliers.isNotEmpty()) inliers else core
        } else {
            sorted
        }

        return clampOffsetMs(medianOfSorted(trimmed).roundToInt())
    }

    private fun medianOfSorted(sorted: List<Long>): Double {
        if (sorted.isEmpty()) return 0.0
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid].toDouble()
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }

    private fun medianOfSortedDoubles(sorted: List<Double>): Double {
        if (sorted.isEmpty()) return 0.0
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }

    /**
     * Android 출력 기기 타입과 `productName`으로 정규화된 [AudioOutputDeviceInfo]를 생성합니다.
     */
    fun resolveDeviceInfo(type: Int, productName: String?): AudioOutputDeviceInfo {
        val rawName = productName?.trim().orEmpty()
        val cleanName = rawName
            .takeIf { it.isNotEmpty() && !it.equals(Build.MODEL, ignoreCase = true) }
            .orEmpty()
        return when (type) {
            TYPE_BLUETOOTH_A2DP,
            TYPE_BLE_HEADSET,
            TYPE_BLE_SPEAKER,
            TYPE_BLE_BROADCAST,
            TYPE_HEARING_AID,
            TYPE_BLUETOOTH_SCO -> {
                val displayName = cleanName.ifBlank { "블루투스 오디오" }
                AudioOutputDeviceInfo(
                    key = "bt:${normalizeKeyToken(displayName)}",
                    name = displayName,
                    type = type,
                    isWireless = true,
                )
            }

            TYPE_USB_HEADSET,
            TYPE_USB_DEVICE,
            TYPE_USB_ACCESSORY -> {
                val displayName = cleanName.ifBlank { "USB 오디오" }
                AudioOutputDeviceInfo(
                    key = "usb:${normalizeKeyToken(displayName)}",
                    name = displayName,
                    type = type,
                    isWireless = false,
                )
            }

            TYPE_WIRED_HEADSET,
            TYPE_WIRED_HEADPHONES,
            TYPE_LINE_ANALOG,
            TYPE_LINE_DIGITAL,
            TYPE_AUX_LINE -> {
                val displayName = if (cleanName.isNotBlank() && !isGenericDeviceLabel(cleanName)) {
                    cleanName
                } else {
                    "유선 이어폰"
                }
                AudioOutputDeviceInfo(
                    key = "wired:${normalizeKeyToken(displayName)}",
                    name = displayName,
                    type = type,
                    isWireless = false,
                )
            }

            TYPE_HDMI -> {
                val displayName = cleanName.ifBlank { "HDMI 오디오" }
                AudioOutputDeviceInfo(
                    key = "hdmi:${normalizeKeyToken(displayName)}",
                    name = displayName,
                    type = type,
                    isWireless = false,
                )
            }

            else -> defaultSpeaker
        }
    }

    /**
     * 연결된 출력 기기 목록 중 음악 재생(`USAGE_MEDIA`)에 실제 사용되는 최우선 출력 기기를 선택합니다.
     */
    fun selectPrimaryOutputDevice(devices: List<AudioOutputDeviceInfo>): AudioOutputDeviceInfo {
        if (devices.isEmpty()) return defaultSpeaker
        return devices.maxByOrNull { devicePriority(it.type) } ?: defaultSpeaker
    }

    private fun devicePriority(type: Int): Int = when (type) {
        TYPE_BLUETOOTH_A2DP,
        TYPE_BLE_HEADSET,
        TYPE_BLE_SPEAKER,
        TYPE_HEARING_AID -> 500
        TYPE_BLE_BROADCAST -> 450
        TYPE_USB_HEADSET,
        TYPE_USB_DEVICE,
        TYPE_USB_ACCESSORY -> 400
        TYPE_WIRED_HEADSET,
        TYPE_WIRED_HEADPHONES,
        TYPE_LINE_ANALOG,
        TYPE_LINE_DIGITAL,
        TYPE_AUX_LINE -> 350
        TYPE_HDMI -> 300
        TYPE_BLUETOOTH_SCO -> 250
        TYPE_BUILTIN_SPEAKER -> 100
        TYPE_BUILTIN_EARPIECE -> 50
        else -> 10
    }

    private fun isGenericDeviceLabel(name: String): Boolean {
        val lower = name.lowercase()
        return lower == "android" || lower == "speaker" || lower == "headset" || lower == "headphones"
    }

    private fun normalizeKeyToken(name: String): String =
        name.trim().lowercase().replace(Regex("\\s+"), "_").ifBlank { "default" }

    /**
     * 오디오 출력 기기 감지를 초기화하고 저장된 프리셋을 로드합니다.
     */
    fun ensureStarted(context: Context) {
        val app = context.applicationContext
        if (appContext == null) {
            appContext = app
        }
        if (started.compareAndSet(false, true)) {
            synchronized(lock) {
                loadPresetsLocked(app)
            }
            val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager = am
            runCatching {
                am?.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
            }
            refreshActiveDeviceInternal()
        }
    }

    fun observeActiveOffsetMs(context: Context): StateFlow<Int> {
        ensureStarted(context)
        return activeOffsetMs
    }

    fun observeActiveDevice(context: Context): StateFlow<AudioOutputDeviceInfo> {
        ensureStarted(context)
        return activeDevice
    }

    fun observePresets(context: Context): StateFlow<List<AudioSyncPreset>> {
        ensureStarted(context)
        return presets
    }

    fun currentOffsetMs(context: Context): Int {
        ensureStarted(context)
        return _activeOffsetMs.value
    }

    fun refreshActiveDevice(context: Context) {
        ensureStarted(context)
        refreshActiveDeviceInternal()
    }

    private fun refreshActiveDeviceInternal() {
        val am = audioManager ?: return
        val outputs = runCatching {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter { it.isSink }
                .map { info -> resolveDeviceInfo(info.type, info.productName?.toString()) }
        }.getOrElse { emptyList() }
        val primary = selectPrimaryOutputDevice(outputs)
        val resolvedOffset = synchronized(lock) {
            presetsMap[primary.key]?.offsetMs ?: 0
        }
        _activeDevice.value = primary
        _activeOffsetMs.value = clampOffsetMs(resolvedOffset)
    }

    /** 현재 연결된 출력 기기에 오프셋 프리셋을 저장하고 즉시 적용합니다. */
    fun savePresetForCurrentDevice(context: Context, offsetMs: Int) {
        ensureStarted(context)
        refreshActiveDeviceInternal()
        savePreset(context, _activeDevice.value, offsetMs)
    }

    /** 지정한 출력 기기에 오프셋 프리셋을 저장합니다. */
    fun savePreset(context: Context, device: AudioOutputDeviceInfo, offsetMs: Int) {
        ensureStarted(context)
        val clamped = clampOffsetMs(offsetMs)
        val preset = AudioSyncPreset(
            deviceKey = device.key,
            deviceName = device.name,
            offsetMs = clamped,
            isWireless = device.isWireless,
            updatedAtMs = System.currentTimeMillis(),
        )
        synchronized(lock) {
            presetsMap[device.key] = preset
            persistPresetsLocked(context.applicationContext)
            emitPresetsLocked()
            if (_activeDevice.value.key == device.key) {
                _activeOffsetMs.value = clamped
            }
        }
    }

    /** 특정 기기의 프리셋을 삭제(초기화)합니다. 현재 연결된 기기라면 즉시 0ms로 돌아갑니다. */
    fun deletePreset(context: Context, deviceKey: String) {
        ensureStarted(context)
        synchronized(lock) {
            presetsMap.remove(deviceKey)
            persistPresetsLocked(context.applicationContext)
            emitPresetsLocked()
            if (_activeDevice.value.key == deviceKey) {
                _activeOffsetMs.value = 0
            }
        }
    }

    /** 저장된 모든 기기 프리셋을 초기화합니다. */
    fun resetAllPresets(context: Context) {
        ensureStarted(context)
        synchronized(lock) {
            presetsMap.clear()
            persistPresetsLocked(context.applicationContext)
            emitPresetsLocked()
            _activeOffsetMs.value = 0
        }
    }

    private fun loadPresetsLocked(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PRESETS_JSON, null).orEmpty()
        presetsMap.clear()
        if (raw.isNotBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val key = obj.optString("deviceKey").trim()
                    val name = obj.optString("deviceName").trim()
                    if (key.isEmpty() || name.isEmpty()) continue
                    val offset = clampOffsetMs(obj.optInt("offsetMs", 0))
                    val wireless = obj.optBoolean("isWireless", key.startsWith("bt:"))
                    val updated = obj.optLong("updatedAtMs", 0L)
                    presetsMap[key] = AudioSyncPreset(
                        deviceKey = key,
                        deviceName = name,
                        offsetMs = offset,
                        isWireless = wireless,
                        updatedAtMs = updated,
                    )
                }
            }
        }
        emitPresetsLocked()
    }

    private fun persistPresetsLocked(context: Context) {
        val arr = JSONArray()
        presetsMap.values.forEach { preset ->
            arr.put(
                JSONObject().apply {
                    put("deviceKey", preset.deviceKey)
                    put("deviceName", preset.deviceName)
                    put("offsetMs", clampOffsetMs(preset.offsetMs))
                    put("isWireless", preset.isWireless)
                    put("updatedAtMs", preset.updatedAtMs)
                },
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PRESETS_JSON, arr.toString())
            .apply()
    }

    private fun emitPresetsLocked() {
        _presets.value = presetsMap.values.sortedByDescending { it.updatedAtMs }
    }

    @Composable
    fun rememberActiveDevice(): AudioOutputDeviceInfo {
        val ctx = LocalContext.current
        val device by observeActiveDevice(ctx).collectAsState()
        return device
    }

    @Composable
    fun rememberActiveOffsetMs(): Int {
        val ctx = LocalContext.current
        val offset by observeActiveOffsetMs(ctx).collectAsState()
        return offset
    }

    @Composable
    fun rememberPresets(): List<AudioSyncPreset> {
        val ctx = LocalContext.current
        val list by observePresets(ctx).collectAsState()
        return list
    }
}
