package com.prism.music.custom

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prism.music.AppContainer
import com.prism.music.data.SongVersions
import com.prism.music.data.model.Song
import com.prism.music.ui.player.defaultTranslateTarget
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
 * 플레이리스트 전체 곡의 AI/메타데이터 사전 처리(좋아요 수·재생수·곡명 번역·가사 다운로드 및 싱크 위치 정렬·가사 번역)를
 * 순차적으로 실행하고 모두 영구 디스크 캐시에 저장하는 관리자.
 *
 * - 이미 저장된 항목은 건너뛰어 불필요한 네트워크/AI 토큰 소모를 방지합니다.
 * - 진행 중 시트를 닫아도 백그라운드에서 계속 실행되며 완료 시 토스트로 안내합니다.
 */
object PlaylistAiPreprocessManager {

    private const val TAG = "PlaylistAiPreprocess"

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
    ) {
        val appCtx = context.applicationContext
        val uniqueSongs = songs.distinctBy { it.id }
        if (uniqueSongs.isEmpty()) {
            toast(appCtx, "처리할 곡이 없습니다.")
            return
        }

        if (_state.value.running) {
            toast(appCtx, "이미 '${_state.value.playlistTitle}' 사전 처리가 진행 중입니다.")
            return
        }

        // 곡명 번역이 꺼져 있다면 사용자가 직접 요청한 사전 처리 결과를 볼 수 있도록 활성화
        if (!CustomSettings.isTitleTranslationEnabled(appCtx)) {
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
            val aiEnabled = CustomTranslationManager.isAiTranslationEnabled(appCtx)
            val aiConfig = if (aiEnabled) AiTranslationConfigStore.getConfig(appCtx) else null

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
                    if (!song.isLocal && !song.isRss) {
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

                    // 2. 곡명(타이틀) 번역 및 저장
                    if (!CustomTitleTranslator.isPlayerTranslated(appCtx, shown, targetLang)) {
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

                    // 3. 가사 다운로드 + 단어 싱크 자동 위치 조정(linedUp) + 가사 번역 및 저장
                    if (!song.isEpisode) {
                        val cachedLyrics = runCatching { container.lyrics.savedOnly(song) }.getOrNull()
                        val lyrics = if (cachedLyrics != null) {
                            cachedLyrics
                        } else {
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

                        if (!isActive) break

                        if (lyrics != null && lyrics.lines.isNotEmpty()) {
                            val texts = lyrics.lines.map { l ->
                                if (l.isGap || (l.text.startsWith("[") && l.text.endsWith("]"))) "" else l.text
                            }
                            val hasTranslatableLines = texts.any { it.isNotBlank() }
                            if (hasTranslatableLines) {
                                val alreadyAiCached = aiEnabled && aiConfig != null &&
                                    AiLyricsTranslator.hasCached(appCtx, song.id, targetLang, aiConfig)
                                if (!alreadyAiCached) {
                                    _state.value = _state.value.copy(
                                        currentSongTitle = shown.title,
                                        currentStep = if (aiEnabled) "AI 가사 번역 중..." else "가사 번역 중...",
                                    )
                                    runCatching {
                                        if (aiEnabled) {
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
                        currentStep = "모든 곡의 사전 처리 및 저장이 완료되었습니다.",
                    )
                    toast(appCtx, "'$playlistTitle' 사전 처리 완료 (처리 ${updatedCount}곡 · 캐시 ${skippedCount}곡)")
                }
            } catch (_: CancellationException) {
                _state.value = _state.value.copy(running = false, cancelled = true)
            } finally {
                activeJob = null
            }
        }
    }
}

/**
 * 플레이리스트 전체 곡 AI 사전 처리 진행 현황 바텀시트.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistPreprocessSheet(
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val st by PlaylistAiPreprocessManager.state.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fraction = if (st.total > 0) (st.processed.toFloat() / st.total.toFloat()).coerceIn(0f, 1f) else 0f

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "플레이리스트 전체 AI 사전 처리",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "${st.playlistTitle} · 좋아요 수 · 재생수 · 곡명 번역 · 가사 싱크/번역을 미리 저장합니다.",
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
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onDismiss) {
                        Text("닫기")
                    }
                }
            }
        }
    }
}
