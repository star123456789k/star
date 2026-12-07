package com.prism.music.custom

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.music.AppContainer
import com.prism.music.data.SongVersions
import com.prism.music.data.model.Song
import com.prism.music.ui.player.defaultTranslateTarget
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 플레이리스트 전체 곡의 AI/메타데이터 사전 처리(좋아요 수·재생수·구간 인기도 히트맵·곡명 번역·
 * 가사 다운로드 및 싱크 정렬·가사 번역·42종 분위기 이펙트 AI 분류·AI 종합 노래 해석)를
 * 순차적으로 실행하고 모두 영구 디스크 캐시에 저장하는 관리자.
 *
 * - 이미 저장된 항목은 건너뛰어 불필요한 네트워크/AI 토큰 소모를 방지합니다.
 * - 진행 중 시트를 닫아도 백그라운드에서 계속 실행되며 완료 시 토스트로 안내합니다.
 */
object PlaylistAiPreprocessManager {

    private const val TAG = "PlaylistAiPreprocess"

    data class Options(
        val fetchStats: Boolean = true,
        val fetchHeatmap: Boolean = true,
        val translateTitle: Boolean = true,
        val fetchAndTranslateLyrics: Boolean = true,
        val classifyMoodEffect: Boolean = true,
        val analyzeSongMeaning: Boolean = false,
    ) {
        fun anySelected(): Boolean =
            fetchStats || fetchHeatmap || translateTitle || fetchAndTranslateLyrics || classifyMoodEffect || analyzeSongMeaning
    }

    data class State(
        val running: Boolean = false,
        val finished: Boolean = false,
        val cancelled: Boolean = false,
        val playlistTitle: String = "",
        val total: Int = 0,
        val processed: Int = 0,
        val updatedCount: Int = 0,
        val skippedCount: Int = 0,
        val failedCount: Int = 0,
        val currentSongTitle: String = "",
        val currentStep: String = "",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> get() = _state

    private var activeJob: Job? = null

    private fun toast(context: Context, message: String) {
        val appCtx = context.applicationContext
        mainHandler.post { Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show() }
    }

    fun isRunning(): Boolean = _state.value.running

    fun cancel(context: Context) {
        activeJob?.cancel()
        activeJob = null
        val cur = _state.value
        if (cur.running) {
            _state.value = cur.copy(running = false, cancelled = true, currentStep = "사용자 요청으로 중단됨")
            toast(context, "플레이리스트 사전 처리를 중단했습니다.")
        }
    }

    fun start(
        context: Context,
        container: AppContainer,
        playlistTitle: String,
        songs: List<Song>,
        options: Options = Options(),
    ) {
        val appCtx = context.applicationContext
        if (!options.anySelected()) {
            toast(appCtx, "사전 처리할 항목을 하나 이상 선택해 주세요.")
            return
        }
        val uniqueSongs = songs.distinctBy { it.id }
        if (uniqueSongs.isEmpty()) {
            toast(appCtx, "처리할 곡이 없습니다.")
            return
        }

        if (_state.value.running) {
            toast(appCtx, "이미 '${_state.value.playlistTitle}' 사전 처리가 진행 중입니다.")
            return
        }

        // 곡명 번역 옵션이 켜진 경우 사용자가 사전 처리 결과를 바로 볼 수 있도록 표시 설정 활성화
        if (options.translateTitle && !CustomSettings.isTitleTranslationEnabled(appCtx)) {
            CustomSettings.setTitleTranslationEnabled(appCtx, true)
        }

        _state.value = State(
            running = true,
            finished = false,
            cancelled = false,
            playlistTitle = playlistTitle,
            total = uniqueSongs.size,
            processed = 0,
            updatedCount = 0,
            skippedCount = 0,
            failedCount = 0,
            currentSongTitle = uniqueSongs.first().title,
            currentStep = "준비 중...",
        )

        activeJob = scope.launch {
            val targetLang = container.settings.current.lyrics.translateTo.ifBlank { defaultTranslateTarget() }
            val aiTranslationOn = CustomTranslationManager.isAiTranslationEnabled(appCtx)
            val aiConfig = AiTranslationConfigStore.getConfig(appCtx)
            val hasAiKey = aiConfig.apiKey.isNotBlank()

            var processed = 0
            var updatedCount = 0
            var skippedCount = 0
            var failedCount = 0

            try {
                for (song in uniqueSongs) {
                    if (!isActive) break
                    val shown = SongVersions.shownOf(song)
                    val videoId = container.versions.streamedOf(song.id) ?: song.id
                    var didWorkForSong = false
                    var songError = false

                    // 1. 좋아요 갯수 & 음원 재생수 조회·저장
                    if (options.fetchStats && !song.isLocal && !song.isRss) {
                        val needLike = !CustomSongStats.hasLikeCached(appCtx, videoId)
                        val needPlays = !CustomSongStats.hasPlayCountCached(appCtx, videoId)
                        if (needLike || needPlays) {
                            _state.value = _state.value.copy(
                                currentSongTitle = shown.title,
                                currentStep = "좋아요 갯수 · 재생수 저장 중...",
                            )
                            if (needLike) {
                                runCatching { CustomSongStats.fetchLikeCount(container.innerTube, videoId, appCtx) }
                                    .onFailure { e -> if (e is CancellationException) throw e }
                                didWorkForSong = true
                            }
                            if (needPlays) {
                                runCatching { CustomSongStats.fetchPlayCount(container.ytm, videoId, appCtx) }
                                    .onFailure { e -> if (e is CancellationException) throw e }
                                didWorkForSong = true
                            }
                        }
                    }

                    if (!isActive) break

                    // 2. 재생바 구간 인기도(히트맵) · 하이라이트 DB 캐시 저장
                    if (options.fetchHeatmap && !song.isLocal && !song.isLive && !song.isEpisode) {
                        val cachedHeat = runCatching { container.bestParts.heatmap(videoId, fetch = false) }.getOrNull()
                        if (cachedHeat == null) {
                            _state.value = _state.value.copy(
                                currentSongTitle = shown.title,
                                currentStep = "구간 인기도 · 하이라이트 저장 중...",
                            )
                            runCatching { container.bestParts.heatmap(videoId, fetch = true) }
                                .onFailure { e -> if (e is CancellationException) throw e }
                            didWorkForSong = true
                        }
                    }

                    if (!isActive) break

                    // 3. 곡명(타이틀) 번역 및 저장
                    if (options.translateTitle && !CustomTitleTranslator.isPlayerTranslated(appCtx, shown, targetLang)) {
                        _state.value = _state.value.copy(
                            currentSongTitle = shown.title,
                            currentStep = "곡명 번역 중...",
                        )
                        runCatching {
                            CustomTitleTranslator.translateTitle(
                                context = appCtx,
                                http = container.http,
                                translator = container.translator,
                                song = shown,
                                targetLang = targetLang,
                            )
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            songError = true
                            Log.w(TAG, "Title translate failed for ${song.id}: $e")
                        }
                        didWorkForSong = true
                    }

                    if (!isActive) break

                    // 4. 가사 로드 + 단어 싱크 정렬 + 가사 번역 (분위기 이펙트/종합 해석을 위해서도 가사가 필요하면 로드)
                    val needLyricsStage = !song.isEpisode &&
                        (options.fetchAndTranslateLyrics || options.classifyMoodEffect || options.analyzeSongMeaning)
                    val lyrics = if (needLyricsStage) {
                        val cachedLyrics = runCatching { container.lyrics.savedOnly(song) }.getOrNull()
                        cachedLyrics ?: run {
                            _state.value = _state.value.copy(
                                currentSongTitle = shown.title,
                                currentStep = "가사 다운로드 · 싱크 위치 정렬 중...",
                            )
                            didWorkForSong = true
                            runCatching { container.lyrics.auto(song) }.onFailure { e ->
                                if (e is CancellationException) throw e
                                Log.w(TAG, "Lyrics fetch failed for ${song.id}: $e")
                            }.getOrNull()
                        }
                    } else {
                        null
                    }

                    if (!isActive) break

                    if (options.fetchAndTranslateLyrics && lyrics != null && lyrics.lines.isNotEmpty()) {
                        val texts = lyrics.lines.map { l ->
                            if (l.isGap || (l.text.startsWith("[") && l.text.endsWith("]"))) "" else l.text
                        }
                        val hasTranslatableLines = texts.any { it.isNotBlank() }
                        if (hasTranslatableLines) {
                            val alreadyAiCached = aiTranslationOn && hasAiKey &&
                                AiLyricsTranslator.hasCached(appCtx, song.id, targetLang, aiConfig)
                            if (!alreadyAiCached) {
                                _state.value = _state.value.copy(
                                    currentSongTitle = shown.title,
                                    currentStep = if (aiTranslationOn && hasAiKey) "AI 가사 번역 중..." else "가사 번역 중...",
                                )
                                runCatching {
                                    if (aiTranslationOn && hasAiKey) {
                                        CustomTranslationManager.translate(
                                            context = appCtx,
                                            http = container.http,
                                            songId = song.id,
                                            lines = texts,
                                            targetLang = targetLang,
                                            fallback = { CustomTranslationManager.translateWithGoogleRepair(container.translator, texts, targetLang) },
                                        )
                                    } else {
                                        CustomTranslationManager.translateWithGoogleRepair(container.translator, texts, targetLang)
                                    }
                                }.onFailure { e ->
                                    if (e is CancellationException) throw e
                                    songError = true
                                    Log.w(TAG, "Lyrics translate failed for ${song.id}: $e")
                                }
                                didWorkForSong = true
                            }
                        }
                    }

                    if (!isActive) break

                    // 5. 42종 곡 분위기 자동 이펙트 AI 분류 (가사가 실제로 있는 곡만; 이미 캐시된 곡도 모음 인덱스에 등록)
                    if (options.classifyMoodEffect && !song.isEpisode && lyrics != null && CustomMoodEffects.hasActualLyrics(lyrics.lines)) {
                        val existingMood = CustomMoodEffects.getCachedAiMatch(appCtx, song.id)
                        if (existingMood != null) {
                            CustomMoodEffects.recordResolvedMood(appCtx, song, existingMood)
                        } else if (hasAiKey) {
                            _state.value = _state.value.copy(
                                currentSongTitle = shown.title,
                                currentStep = "곡 분위기 이펙트(42종) AI 분석 중...",
                            )
                            val moodRes = runCatching {
                                CustomMoodEffects.classifyWithAiIfAvailable(appCtx, container.http, song, lyrics.lines)
                            }.onFailure { e ->
                                if (e is CancellationException) throw e
                                songError = true
                                Log.w(TAG, "Mood classify failed for ${song.id}: $e")
                            }.getOrNull()
                            if (moodRes != null && container.player.currentSong.value?.id == song.id) {
                                CustomMoodEffects.updateActiveMood(moodRes)
                            }
                            didWorkForSong = true
                        } else {
                            val transTitle = CustomTitleTranslator.getBestCached(appCtx, shown, targetLang)
                            CustomMoodEffects.matchByKeywords(appCtx, song, lyrics.lines, transTitle)?.let { kw ->
                                CustomMoodEffects.recordResolvedMood(appCtx, song, kw)
                            }
                        }
                    }

                    if (!isActive) break

                    // 6. AI 노래·가사 종합 해석 v2 사전 생성 (선택 항목)
                    if (options.analyzeSongMeaning && !song.isEpisode && hasAiKey &&
                        lyrics != null && CustomMoodEffects.hasActualLyrics(lyrics.lines) &&
                        AiSongAnalyzer.getCached(appCtx, song.id, lyrics.lines) == null
                    ) {
                        _state.value = _state.value.copy(
                            currentSongTitle = shown.title,
                            currentStep = "AI 노래·가사 종합 해석 생성 중...",
                        )
                        runCatching {
                            AiSongAnalyzer.analyze(appCtx, container.http, song, lyrics.lines)
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            songError = true
                            Log.w(TAG, "Song analysis failed for ${song.id}: $e")
                        }
                        didWorkForSong = true
                    }

                    processed++
                    when {
                        songError -> failedCount++
                        didWorkForSong -> updatedCount++
                        else -> skippedCount++
                    }
                    _state.value = _state.value.copy(
                        processed = processed,
                        updatedCount = updatedCount,
                        skippedCount = skippedCount,
                        failedCount = failedCount,
                    )

                    if (didWorkForSong && isActive) {
                        delay(150L)
                    }
                }

                if (isActive) {
                    _state.value = _state.value.copy(
                        running = false,
                        finished = true,
                        currentStep = "모든 선택 항목의 사전 처리 및 저장이 완료되었습니다.",
                    )
                    toast(appCtx, "'$playlistTitle' 사전 처리 완료 (처리 ${updatedCount}곡 · 캐시 ${skippedCount}곡)")
                }
            } catch (_: CancellationException) {
                _state.value = _state.value.copy(running = false, cancelled = true)
            } finally {
                runCatching { CustomSongStats.flushToDisk(appCtx) }
                runCatching { CustomTitleTranslator.flushToDisk(appCtx) }
                runCatching { CustomMoodEffects.flushToDisk(appCtx) }
                activeJob = null
            }
        }
    }
}

/**
 * 플레이리스트 전체 곡 AI 사전 처리 설정 및 진행 현황 바텀시트.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistPreprocessSheet(
    playlistTitle: String,
    songs: List<Song>,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = LocalContainer.current
    val st by PlaylistAiPreprocessManager.state.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val aiConfigured = remember { AiTranslationConfigStore.getConfig(context).apiKey.isNotBlank() }

    var showConfig by remember(playlistTitle, st.running, st.finished, st.playlistTitle) {
        mutableStateOf(!st.running && (!st.finished || st.playlistTitle != playlistTitle))
    }
    var options by remember { mutableStateOf(PlaylistAiPreprocessManager.Options()) }
    val fraction = if (st.total > 0) (st.processed.toFloat() / st.total.toFloat()).coerceIn(0f, 1f) else 0f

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "플레이리스트 전체 AI 사전 처리",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            if (showConfig && !st.running) {
                Text(
                    text = "$playlistTitle (${songs.distinctBy { it.id }.size}곡) · 재생 전에 미리 캐시에 저장할 항목을 선택하세요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                PreprocessOptionCheckRow(
                    title = "좋아요 수 · 음원 재생수",
                    subtitle = "곡 정보 및 인기 지표를 미리 저장합니다.",
                    checked = options.fetchStats,
                ) { options = options.copy(fetchStats = it) }

                PreprocessOptionCheckRow(
                    title = "재생바 구간 인기도(히트맵) · 하이라이트",
                    subtitle = "가장 많이 재생된 구간 그래프와 하이라이트 마커를 저장합니다.",
                    checked = options.fetchHeatmap,
                ) { options = options.copy(fetchHeatmap = it) }

                PreprocessOptionCheckRow(
                    title = "곡명 자동 번역",
                    subtitle = "노래 제목 번역을 미리 생성·저장합니다.",
                    checked = options.translateTitle,
                ) { options = options.copy(translateTitle = it) }

                PreprocessOptionCheckRow(
                    title = "가사 다운로드 · 싱크 정렬 · 가사 번역",
                    subtitle = "싱크 가사와 번역을 미리 저장합니다 (이미 캐시된 곡은 건너뜀).",
                    checked = options.fetchAndTranslateLyrics,
                ) { options = options.copy(fetchAndTranslateLyrics = it) }

                PreprocessOptionCheckRow(
                    title = "42종 곡 분위기 자동 이펙트 (AI 분석)",
                    subtitle = if (aiConfigured) {
                        "가사를 분석해 42종 전용 배경·아일랜드 이펙트(v3 캐시)를 미리 매칭합니다."
                    } else {
                        "AI API 키가 설정되지 않아 설정 후 사용 가능합니다."
                    },
                    checked = options.classifyMoodEffect && aiConfigured,
                    enabled = aiConfigured,
                ) { options = options.copy(classifyMoodEffect = it) }

                PreprocessOptionCheckRow(
                    title = "AI 노래 · 가사 종합 해석 (심층 분석)",
                    subtitle = if (aiConfigured) {
                        "곡별 화자·감정선·표현 노트를 생성합니다 (AI 토큰 사용량이 높음)."
                    } else {
                        "AI API 키가 설정되지 않아 설정 후 사용 가능합니다."
                    },
                    checked = options.analyzeSongMeaning && aiConfigured,
                    enabled = aiConfigured,
                ) { options = options.copy(analyzeSongMeaning = it) }

                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("닫기")
                    }
                    Button(
                        onClick = {
                            val effective = options.copy(
                                classifyMoodEffect = options.classifyMoodEffect && aiConfigured,
                                analyzeSongMeaning = options.analyzeSongMeaning && aiConfigured,
                            )
                            PlaylistAiPreprocessManager.start(context, c, playlistTitle, songs, effective)
                            showConfig = false
                        },
                        enabled = options.anySelected(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("사전 처리 시작")
                    }
                }
            } else {
                Text(
                    text = "${st.playlistTitle} · 선택한 항목을 순차 저장합니다 (기존 캐시 자동 건너뜀).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${st.processed} / ${st.total}곡",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "${(fraction * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                    )
                }

                if (st.currentSongTitle.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = st.currentSongTitle,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = st.currentStep,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Text(
                    text = "신규 처리 ${st.updatedCount}곡 · 이미 저장됨 ${st.skippedCount}곡" +
                        if (st.failedCount > 0) " · 일부 실패 ${st.failedCount}곡" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (st.running) {
                        OutlinedButton(
                            onClick = { PlaylistAiPreprocessManager.cancel(context) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("중단")
                        }
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("백그라운드 실행")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { showConfig = true },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("다시 설정")
                        }
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("닫기")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreprocessOptionCheckRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = if (enabled) onCheckedChange else null,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 0.9f else 0.55f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
