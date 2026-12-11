package com.prism.music.custom

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.prism.music.R
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.PrismIcons
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubeCommentsSheet(
    videoId: String,
    songTitle: String = "",
    onDismiss: () -> Unit
) {
    val container = LocalContainer.current
    val innerTube = container.innerTube
    val http = container.http
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val configKey = CustomTranslationManager.rememberConfigKey()

    var state by remember(videoId) { mutableStateOf<CommentsState>(CommentsState.Loading) }
    val comments = remember(videoId) { mutableStateListOf<YouTubeComment>() }
    var nextToken by remember(videoId) { mutableStateOf<String?>(null) }
    var totalCountText by remember(videoId) { mutableStateOf<String?>(null) }
    var sortOptions by remember(videoId) { mutableStateOf<List<CommentsSortOption>>(emptyList()) }
    var isLoadingMore by remember(videoId) { mutableStateOf(false) }
    var loadMoreError by remember(videoId) { mutableStateOf<String?>(null) }
    var sessionVersion by remember(videoId) { mutableIntStateOf(0) }

    // AI 댓글 요약 상태
    var summaryExpanded by remember(videoId) { mutableStateOf(false) }
    var isSummarizing by remember(videoId) { mutableStateOf(false) }
    var summaryStatus by remember(videoId) { mutableStateOf<String?>(null) }
    var summaryText by remember(videoId) { mutableStateOf<String?>(null) }
    var summaryError by remember(videoId) { mutableStateOf<String?>(null) }
    var summarizedCount by remember(videoId) { mutableIntStateOf(0) }

    // 전체 댓글 번역 & 로컬 정렬 fallback 상태
    var translateAllEnabled by remember(videoId) { mutableStateOf(false) }
    var isTranslatingAll by remember(videoId) { mutableStateOf(false) }
    var bulkTranslationVersion by remember(videoId) { mutableIntStateOf(0) }
    var localSortByLikes by remember(videoId) { mutableStateOf(true) }

    val activeSortKey = sortOptions.firstOrNull { it.isSelected }?.title ?: "default"
    val summaryCacheKey = "v2_${videoId}_${activeSortKey}_$configKey"

    // 전체 번역 ON 상태에서 현재/추가 로드된 외국어 댓글 일괄 번역
    LaunchedEffect(videoId, sessionVersion, translateAllEnabled, comments.size) {
        if (!translateAllEnabled || comments.isEmpty()) {
            isTranslatingAll = false
            return@LaunchedEffect
        }
        val toTranslate = comments.filter { c ->
            c.text.isNotBlank() &&
                !CustomTranslationManager.isKorean(c.text) &&
                CustomTranslationManager.getCachedCommentTranslation(c.id) == null
        }
        if (toTranslate.isEmpty()) {
            isTranslatingAll = false
            return@LaunchedEffect
        }
        val ver = sessionVersion
        isTranslatingAll = true
        try {
            toTranslate.chunked(4).forEach { chunk ->
                if (sessionVersion != ver || !translateAllEnabled) return@LaunchedEffect
                chunk.map { item ->
                    async {
                        runCatching {
                            CustomTranslationManager.translateComment(context, http, item.id, item.text)
                        }
                    }
                }.awaitAll()
                if (sessionVersion == ver) {
                    bulkTranslationVersion++
                }
            }
        } finally {
            if (sessionVersion == ver) {
                isTranslatingAll = false
            }
        }
    }

    suspend fun fetchNextPage(ver: Int) {
        val tok = nextToken ?: return
        if (isLoadingMore) return
        isLoadingMore = true
        loadMoreError = null
        try {
            val pageResult = YouTubeCommentsRepository.loadNextPage(innerTube, tok)
            if (sessionVersion != ver) return
            pageResult.onSuccess { (moreComments, newNextToken) ->
                val existingIds = comments.mapTo(HashSet()) { it.id }
                val fresh = moreComments.filter { it.id.isNotBlank() && it.id !in existingIds }
                if (fresh.isNotEmpty()) {
                    comments.addAll(fresh)
                }
                nextToken = if (newNextToken.isNullOrBlank() || newNextToken == tok || fresh.isEmpty()) {
                    null
                } else {
                    newNextToken
                }
            }.onFailure { err ->
                loadMoreError = err.message ?: "추가 댓글을 불러오지 못했습니다."
            }
        } finally {
            if (sessionVersion == ver) {
                isLoadingMore = false
            }
        }
    }

    val runSummary: (Boolean) -> Unit = { forceRefresh ->
        summaryExpanded = true
        val cached = if (!forceRefresh) CustomTranslationManager.getCachedCommentSummary(summaryCacheKey) else null
        if (cached != null) {
            summaryText = cached.summary
            summarizedCount = cached.analyzedCount
            summaryError = null
            summaryStatus = null
        } else if (!isSummarizing) {
            isSummarizing = true
            summaryError = null
            summaryStatus = "인기 댓글을 수집하는 중..."
            val ver = sessionVersion
            scope.launch {
                try {
                    val pool = LinkedHashMap<String, YouTubeComment>()
                    comments.forEach { if (it.id.isNotBlank()) pool[it.id] = it }

                    // 현재 정렬이 인기순(첫 번째 정렬 옵션)이 아니라면 인기 댓글도 우선 확보해 함께 분석
                    val topSortOption = sortOptions.firstOrNull()
                    if (topSortOption != null && !topSortOption.isSelected && topSortOption.token.isNotBlank()) {
                        summaryStatus = "좋아요 상위 인기 댓글을 불러오는 중..."
                        val topRes = YouTubeCommentsRepository.loadCommentsByToken(innerTube, topSortOption.token)
                        if (sessionVersion != ver) return@launch
                        if (topRes is CommentsState.Success) {
                            topRes.comments.forEach { if (it.id.isNotBlank()) pool[it.id] = it }
                            var topNext = topRes.nextContinuationToken
                            var extraTopPages = 0
                            while (pool.size < 90 && !topNext.isNullOrBlank() && extraTopPages < 3) {
                                extraTopPages++
                                summaryStatus = "인기 댓글 수집 중... (${pool.size}개 확보)"
                                val pageRes = YouTubeCommentsRepository.loadNextPage(innerTube, topNext)
                                if (sessionVersion != ver) return@launch
                                val (more, nextTok) = pageRes.getOrNull() ?: break
                                var added = 0
                                more.forEach {
                                    if (it.id.isNotBlank() && pool.putIfAbsent(it.id, it) == null) added++
                                }
                                if (added == 0 || nextTok.isNullOrBlank() || nextTok == topNext) break
                                topNext = nextTok
                            }
                        }
                    }

                    // 현재 목록에서도 추가 페이지를 최대 4페이지 더 확보해 최대 100~120개 댓글 표본 구성
                    var extraPages = 0
                    while (pool.size < 110 && nextToken != null && extraPages < 4) {
                        extraPages++
                        summaryStatus = "댓글 수집 중... (${pool.size}개 확보)"
                        fetchNextPage(ver)
                        if (sessionVersion != ver) return@launch
                        val before = pool.size
                        comments.forEach { if (it.id.isNotBlank()) pool.putIfAbsent(it.id, it) }
                        if (pool.size == before) break
                    }
                    if (sessionVersion != ver) return@launch

                    val snapshot = pool.values.toList()
                    val rankedCount = CustomTranslationManager.rankCommentsForSummary(snapshot, maxCount = 100).size
                    summarizedCount = rankedCount
                    summaryStatus = "좋아요 상위 댓글 중심으로 ${rankedCount}개 반응을 AI 분석하는 중..."
                    val res = CustomTranslationManager.summarizeComments(
                        context = context,
                        http = http,
                        cacheKey = summaryCacheKey,
                        songTitle = songTitle,
                        comments = snapshot,
                        forceRefresh = forceRefresh
                    )
                    if (sessionVersion == ver) {
                        res.onSuccess {
                            summaryText = it.summary
                            summarizedCount = it.analyzedCount
                            summaryError = null
                        }.onFailure { err ->
                            summaryError = err.message ?: "댓글 요약에 실패했습니다."
                        }
                    }
                } finally {
                    if (sessionVersion == ver) {
                        isSummarizing = false
                        summaryStatus = null
                    }
                }
            }
        }
    }

    // 첫 페이지 로드
    LaunchedEffect(videoId) {
        val ver = ++sessionVersion
        state = CommentsState.Loading
        comments.clear()
        nextToken = null
        isLoadingMore = false
        loadMoreError = null
        summaryExpanded = false
        isSummarizing = false
        summaryText = null
        summaryError = null
        summarizedCount = 0
        val result = YouTubeCommentsRepository.loadInitialComments(innerTube, videoId)
        if (sessionVersion != ver) return@LaunchedEffect
        state = result
        if (result is CommentsState.Success) {
            comments.addAll(result.comments)
            nextToken = result.nextContinuationToken
            totalCountText = result.totalCountText
            sortOptions = result.sortOptions
        }
    }

    PauseBackgroundEffectsWhileOpen()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CustomLiquidGlass.glassReadingSheetContainerColor(MaterialTheme.colorScheme.surface),
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = CustomLiquidGlass.readingSheetScrimColor(),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { CustomLiquidGlass.GlassDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            // 헤더 바
            CommentsHeader(
                totalCount = totalCountText,
                sortOptions = sortOptions,
                localSortByLikes = localSortByLikes,
                onSelectLocalSort = { byLikes -> localSortByLikes = byLikes },
                canSummarize = state is CommentsState.Success && comments.isNotEmpty(),
                summaryExpanded = summaryExpanded,
                isSummarizing = isSummarizing,
                translateAllEnabled = translateAllEnabled,
                isTranslatingAll = isTranslatingAll,
                onToggleTranslateAll = { translateAllEnabled = !translateAllEnabled },
                onToggleSummary = {
                    if (summaryExpanded) {
                        summaryExpanded = false
                    } else {
                        runSummary(false)
                    }
                },
                onSelectSort = { sortOption ->
                    scope.launch {
                        val ver = ++sessionVersion
                        state = CommentsState.Loading
                        comments.clear()
                        nextToken = null
                        isLoadingMore = false
                        loadMoreError = null
                        summaryExpanded = false
                        isSummarizing = false
                        summaryText = null
                        summaryError = null
                        summarizedCount = 0
                        val result = YouTubeCommentsRepository.loadCommentsByToken(innerTube, sortOption.token)
                        if (sessionVersion != ver) return@launch
                        state = result
                        if (result is CommentsState.Success) {
                            comments.addAll(result.comments)
                            nextToken = result.nextContinuationToken
                            totalCountText = result.totalCountText
                            sortOptions = result.sortOptions.ifEmpty {
                                sortOptions.map { it.copy(isSelected = it.token == sortOption.token) }
                            }
                        }
                    }
                },
                onClose = {
                    scope.launch {
                        sheetState.hide()
                        onDismiss()
                    }
                }
            )

            // AI 댓글 요약 카드
            AnimatedVisibility(visible = summaryExpanded) {
                CommentsSummaryCard(
                    summaryText = summaryText,
                    summaryError = summaryError,
                    summaryStatus = summaryStatus,
                    isSummarizing = isSummarizing,
                    analyzedCount = summarizedCount,
                    onRefresh = { runSummary(true) },
                    onDismiss = { summaryExpanded = false }
                )
            }

            // 본문
            when (val s = state) {
                is CommentsState.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(36.dp),
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 3.dp
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "댓글을 불러오는 중...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is CommentsState.Disabled -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                painter = painterResource(R.drawable.ic_custom_comment),
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = s.message,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is CommentsState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = s.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    scope.launch {
                                        val ver = ++sessionVersion
                                        state = CommentsState.Loading
                                        comments.clear()
                                        nextToken = null
                                        isLoadingMore = false
                                        loadMoreError = null
                                        val result = YouTubeCommentsRepository.loadInitialComments(innerTube, videoId)
                                        if (sessionVersion != ver) return@launch
                                        state = result
                                        if (result is CommentsState.Success) {
                                            comments.addAll(result.comments)
                                            nextToken = result.nextContinuationToken
                                            totalCountText = result.totalCountText
                                            sortOptions = result.sortOptions
                                        }
                                    }
                                }
                            ) {
                                Text("다시 시도")
                            }
                        }
                    }
                }

                is CommentsState.Success -> {
                    val listState = rememberLazyListState()
                    val currentNextToken by rememberUpdatedState(nextToken)
                    val currentLoadingMore by rememberUpdatedState(isLoadingMore)
                    val currentSession by rememberUpdatedState(sessionVersion)

                    val loadNextPageAction: () -> Unit = {
                        val ver = currentSession
                        if (currentNextToken != null && !currentLoadingMore) {
                            scope.launch {
                                fetchNextPage(ver)
                            }
                        }
                    }

                    // 무한 스크롤 감지: isLoadingMore 전환 시 LaunchedEffect가 취소되지 않도록 sessionVersion/listState만 키로 사용
                    LaunchedEffect(sessionVersion, listState) {
                        snapshotFlow {
                            val layout = listState.layoutInfo
                            val total = layout.totalItemsCount
                            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
                            val nearEnd = total > 0 && lastVisible >= (total - 4).coerceAtLeast(0)
                            nearEnd && nextToken != null && !isLoadingMore && loadMoreError == null
                        }.collect { shouldTrigger ->
                            if (shouldTrigger) {
                                loadNextPageAction()
                            }
                        }
                    }

                    val onTimestampClick: (Long, String) -> Unit = { ms, label ->
                        val playing = container.player.currentSong.value
                        val playingStreamId = playing?.let { container.versions.streamedOf(it.id) ?: it.id }
                        if (playing != null && (playing.id == videoId || playingStreamId == videoId)) {
                            container.player.seekTo(ms)
                            android.widget.Toast.makeText(context, "$label 으로 이동", android.widget.Toast.LENGTH_SHORT).show()
                        } else {
                            android.widget.Toast.makeText(context, "현재 재생 중인 곡에서만 타임스탬프 이동이 가능합니다", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }

                    val isNewestMode = remember(sortOptions, localSortByLikes) {
                        isNewestSortSelected(sortOptions, localSortByLikes)
                    }
                    val displayedComments = remember(comments.toList(), sortOptions, localSortByLikes, isNewestMode) {
                        reorderCommentsForSort(
                            comments = comments.toList(),
                            isNewestMode = isNewestMode,
                            fromServerSort = sortOptions.isNotEmpty(),
                        )
                    }
                    LaunchedEffect(isNewestMode, sessionVersion) {
                        if (displayedComments.isNotEmpty()) {
                            listState.scrollToItem(0)
                        }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        itemsIndexed(
                            items = displayedComments,
                            key = { _, item -> item.id }
                        ) { _, comment ->
                            CommentRow(
                                comment = comment,
                                translateAllActive = translateAllEnabled,
                                bulkTranslationVersion = bulkTranslationVersion,
                                onTimestampClick = onTimestampClick,
                                onToggleReplies = {
                                    val idx = comments.indexOfFirst { it.id == comment.id }
                                    if (idx == -1) return@CommentRow
                                    val current = comments[idx]
                                    if (current.isRepliesExpanded) {
                                        comments[idx] = current.copy(isRepliesExpanded = false)
                                    } else if (current.replies.isNotEmpty()) {
                                        comments[idx] = current.copy(isRepliesExpanded = true)
                                    } else if (current.replyToken != null) {
                                        val ver = sessionVersion
                                        comments[idx] = current.copy(isLoadingReplies = true)
                                        scope.launch {
                                            val repRes = YouTubeCommentsRepository.loadReplies(innerTube, current.replyToken)
                                            if (sessionVersion != ver) return@launch
                                            val targetIdx = comments.indexOfFirst { it.id == current.id }
                                            if (targetIdx == -1) return@launch
                                            val latest = comments[targetIdx]
                                            repRes.onSuccess { (repList, nextRepToken) ->
                                                comments[targetIdx] = latest.copy(
                                                    replies = repList,
                                                    nextReplyToken = nextRepToken,
                                                    isLoadingReplies = false,
                                                    isRepliesExpanded = true
                                                )
                                            }.onFailure {
                                                comments[targetIdx] = latest.copy(isLoadingReplies = false)
                                            }
                                        }
                                    }
                                },
                                onLoadMoreReplies = {
                                    val idx = comments.indexOfFirst { it.id == comment.id }
                                    if (idx == -1) return@CommentRow
                                    val current = comments[idx]
                                    val repToken = current.nextReplyToken ?: return@CommentRow
                                    val ver = sessionVersion
                                    comments[idx] = current.copy(isLoadingReplies = true)
                                    scope.launch {
                                        val repRes = YouTubeCommentsRepository.loadReplies(innerTube, repToken)
                                        if (sessionVersion != ver) return@launch
                                        val targetIdx = comments.indexOfFirst { it.id == current.id }
                                        if (targetIdx == -1) return@launch
                                        val latest = comments[targetIdx]
                                        repRes.onSuccess { (moreRep, nextRepToken) ->
                                            val existingRepIds = latest.replies.mapTo(HashSet()) { it.id }
                                            val freshRep = moreRep.filter { it.id !in existingRepIds }
                                            comments[targetIdx] = latest.copy(
                                                replies = latest.replies + freshRep,
                                                nextReplyToken = if (nextRepToken == repToken || freshRep.isEmpty()) null else nextRepToken,
                                                isLoadingReplies = false
                                            )
                                        }.onFailure {
                                            comments[targetIdx] = latest.copy(isLoadingReplies = false)
                                        }
                                    }
                                }
                            )
                        }

                        // 하단 추가 로딩 / 수동 더보기 / 오류 재시도 푸터
                        if (isLoadingMore || nextToken != null || loadMoreError != null) {
                            item(key = "__comments_footer__") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    when {
                                        isLoadingMore -> {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(20.dp),
                                                    strokeWidth = 2.dp
                                                )
                                                Text(
                                                    text = "댓글 더 불러오는 중...",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        loadMoreError != null -> {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text(
                                                    text = loadMoreError ?: "추가 댓글을 불러오지 못했습니다.",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                                TextButton(onClick = loadNextPageAction) {
                                                    Text("다시 불러오기")
                                                }
                                            }
                                        }
                                        nextToken != null -> {
                                            TextButton(onClick = loadNextPageAction) {
                                                Text("댓글 더 보기 (${comments.size}개 로드됨)")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentsSummaryCard(
    summaryText: String?,
    summaryError: String?,
    summaryStatus: String?,
    isSummarizing: Boolean,
    analyzedCount: Int,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = CustomCommentIcons.Sparkle,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (analyzedCount > 0) "AI 댓글 요약 (${analyzedCount}개 · 인기 우선)" else "AI 댓글 요약",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!isSummarizing) {
                    TextButton(
                        onClick = onRefresh,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("새로고침", fontSize = 11.5.sp)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("접기", fontSize = 11.5.sp)
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        when {
            isSummarizing -> {
                Row(
                    modifier = Modifier.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = summaryStatus ?: "인기 댓글 중심으로 반응을 분석하고 있습니다...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            summaryError != null -> {
                Text(
                    text = summaryError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            !summaryText.isNullOrBlank() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

internal fun parseCommentLikesCount(raw: String?): Long {
    if (raw.isNullOrBlank()) return 0L
    val cleaned = raw.trim().replace(",", "").replace(" ", "")
    val koMan = Regex("""^([0-9]+(?:\.[0-9]+)?)만$""").matchEntire(cleaned)
    if (koMan != null) return ((koMan.groupValues[1].toDoubleOrNull() ?: 0.0) * 10_000.0).toLong()
    val koCheon = Regex("""^([0-9]+(?:\.[0-9]+)?)천$""").matchEntire(cleaned)
    if (koCheon != null) return ((koCheon.groupValues[1].toDoubleOrNull() ?: 0.0) * 1_000.0).toLong()
    val suffix = cleaned.lastOrNull()?.uppercaseChar()
    val numPart = cleaned.dropLast(1).toDoubleOrNull()
    return when {
        suffix == 'K' && numPart != null -> (numPart * 1_000.0).toLong()
        suffix == 'M' && numPart != null -> (numPart * 1_000_000.0).toLong()
        else -> cleaned.filter { it.isDigit() }.toLongOrNull() ?: 0L
    }
}

/**
 * 유튜브 댓글 상대 시간 문자열("3분 전", "2 hours ago", "5日前", "1년 전" 등)을 분 단위 경과 시간으로 환산합니다.
 * 최신 댓글일수록 작은 값을 반환합니다.
 */
internal fun parseCommentAgeMinutes(publishedTime: String?): Long {
    if (publishedTime.isNullOrBlank()) return Long.MAX_VALUE / 2
    val raw = publishedTime.trim().lowercase(java.util.Locale.US)
    if ("방금" in raw || "just now" in raw || "now" == raw || "たった今" in raw) return 0L
    val num = Regex("""(\d+)""").find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: return Long.MAX_VALUE / 2
    return when {
        "초" in raw || "second" in raw || "sec" in raw || "秒" in raw -> (num / 60L).coerceAtLeast(0L)
        "분" in raw || "minute" in raw || "min" in raw || "分" in raw -> num
        "시간" in raw || "hour" in raw || "hr" in raw || "時間" in raw -> num * 60L
        "일" in raw || "day" in raw || "日" in raw -> num * 1_440L
        "주" in raw || "week" in raw || "週" in raw -> num * 10_080L
        "개월" in raw || "달" in raw || "month" in raw || "か月" in raw || "ヶ月" in raw || "カ月" in raw -> num * 43_200L
        "년" in raw || "year" in raw || "年" in raw -> num * 525_600L
        else -> Long.MAX_VALUE / 2
    }
}

internal fun isNewestSortSelected(
    sortOptions: List<CommentsSortOption>,
    localSortByLikes: Boolean,
): Boolean {
    if (sortOptions.isEmpty()) return !localSortByLikes
    val selectedIdx = sortOptions.indexOfFirst { it.isSelected }
    if (selectedIdx < 0) return false
    val title = sortOptions[selectedIdx].title.lowercase(java.util.Locale.US)
    if ("최신" in title || "newest" in title || "recent" in title || "新しい" in title) return true
    if ("인기" in title || "top" in title || "人気" in title) return false
    return selectedIdx > 0
}

/**
 * 댓글 정렬 모드(인기순 / 최신순)에 맞게 목록을 정리합니다.
 * - 최신순 전환 시 YouTube가 최상단에 계속 고정해 내려주는 고정(Pinned) 댓글을 시간순 위치로 이동시켜
 *   실제 가장 최신 댓글이 최상단에 표시되도록 합니다.
 * - 서버 정렬 토큰이 없는 로컬 폴백 모드에서는 인기순(좋아요 내림차순)과 최신순(경과 시간 오름차순)을 정확히 구분 정렬합니다.
 */
internal fun reorderCommentsForSort(
    comments: List<YouTubeComment>,
    isNewestMode: Boolean,
    fromServerSort: Boolean,
): List<YouTubeComment> {
    if (comments.size <= 1) return comments
    if (!fromServerSort) {
        return if (isNewestMode) {
            comments.sortedBy { parseCommentAgeMinutes(it.publishedTime) }
        } else {
            comments.sortedByDescending { parseCommentLikesCount(it.likeCount) }
        }
    }
    if (!isNewestMode) return comments

    val first = comments[0]
    val firstAge = parseCommentAgeMinutes(first.publishedTime)
    val secondAge = parseCommentAgeMinutes(comments[1].publishedTime)
    val looksPinnedAtTop = first.isPinned || (
        firstAge < Long.MAX_VALUE / 4 &&
            secondAge < Long.MAX_VALUE / 4 &&
            firstAge >= 60L &&
            firstAge > secondAge * 2L
        )
    if (!looksPinnedAtTop) return comments

    val rest = comments.drop(1).toMutableList()
    val insertIdx = rest.indexOfFirst { parseCommentAgeMinutes(it.publishedTime) >= firstAge }
    if (insertIdx == -1) rest.add(first) else rest.add(insertIdx, first)
    return rest
}

@Composable
private fun CommentsHeader(
    totalCount: String?,
    sortOptions: List<CommentsSortOption>,
    localSortByLikes: Boolean,
    onSelectLocalSort: (Boolean) -> Unit,
    canSummarize: Boolean,
    summaryExpanded: Boolean,
    isSummarizing: Boolean,
    translateAllEnabled: Boolean,
    isTranslatingAll: Boolean,
    onToggleTranslateAll: () -> Unit,
    onToggleSummary: () -> Unit,
    onSelectSort: (CommentsSortOption) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "댓글",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                val cleanedCount = totalCount
                    ?.trim()
                    ?.replace(Regex("^(댓글|Comments?)\\s*", RegexOption.IGNORE_CASE), "")
                    ?.trim()
                if (!cleanedCount.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = cleanedCount,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (canSummarize) {
                    // 전체 번역 토글 필
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (translateAllEnabled) MaterialTheme.colorScheme.secondary
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                            )
                            .clickable(onClick = onToggleTranslateAll)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isTranslatingAll) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.5.dp,
                                color = if (translateAllEnabled) MaterialTheme.colorScheme.onSecondary
                                else MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Icon(
                                imageVector = PrismIcons.Translate,
                                contentDescription = "전체 번역",
                                modifier = Modifier.size(14.dp),
                                tint = if (translateAllEnabled) MaterialTheme.colorScheme.onSecondary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = if (translateAllEnabled) "원문" else "전체 번역",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (translateAllEnabled) MaterialTheme.colorScheme.onSecondary
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (summaryExpanded) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            )
                            .clickable(onClick = onToggleSummary)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isSummarizing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.6.dp,
                                color = if (summaryExpanded) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Icon(
                                imageVector = CustomCommentIcons.Sparkle,
                                contentDescription = "댓글 요약",
                                modifier = Modifier.size(14.dp),
                                tint = if (summaryExpanded) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = if (summaryExpanded) "요약 접기" else "댓글 요약",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (summaryExpanded) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = PrismIcons.Close,
                        contentDescription = "닫기",
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        // 정렬 옵션 칩 (리퀴드 글래스 반투명 + 액센트 테두리 톤으로 통일)
        if (sortOptions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sortOptions.forEach { opt ->
                    FilterChip(
                        selected = opt.isSelected,
                        onClick = { if (!opt.isSelected) onSelectSort(opt) },
                        label = { Text(opt.title, fontSize = 12.sp, fontWeight = if (opt.isSelected) FontWeight.SemiBold else FontWeight.Normal) },
                        shape = CircleShape,
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = opt.isSelected,
                            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.34f),
                            selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.58f),
                            borderWidth = 1.dp,
                            selectedBorderWidth = 1.dp,
                        ),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f),
                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }
        } else if (canSummarize) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = localSortByLikes,
                    onClick = { onSelectLocalSort(true) },
                    label = { Text("인기순", fontSize = 12.sp, fontWeight = if (localSortByLikes) FontWeight.SemiBold else FontWeight.Normal) },
                    shape = CircleShape,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = localSortByLikes,
                        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.34f),
                        selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.58f),
                        borderWidth = 1.dp,
                        selectedBorderWidth = 1.dp,
                    ),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f),
                        selectedLabelColor = MaterialTheme.colorScheme.primary,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
                FilterChip(
                    selected = !localSortByLikes,
                    onClick = { onSelectLocalSort(false) },
                    label = { Text("최신순", fontSize = 12.sp, fontWeight = if (!localSortByLikes) FontWeight.SemiBold else FontWeight.Normal) },
                    shape = CircleShape,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = !localSortByLikes,
                        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.34f),
                        selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.58f),
                        borderWidth = 1.dp,
                        selectedBorderWidth = 1.dp,
                    ),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f),
                        selectedLabelColor = MaterialTheme.colorScheme.primary,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }
    }
}

@Composable
private fun CommentRow(
    comment: YouTubeComment,
    translateAllActive: Boolean,
    bulkTranslationVersion: Int,
    onTimestampClick: (Long, String) -> Unit,
    onToggleReplies: () -> Unit,
    onLoadMoreReplies: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        // 프로필 이미지
        if (comment.authorAvatarUrl != null) {
            AsyncImage(
                model = comment.authorAvatarUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = comment.authorName.take(1),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
        }

        // 댓글 본문 내용
        Column(modifier = Modifier.weight(1f)) {
            // 작성자 & 작성 시간 & 배지
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = comment.authorName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (comment.isCreator) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "작성자",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (comment.isPinned) {
                    Text(
                        text = "📌 고정됨",
                        color = MaterialTheme.colorScheme.secondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Text(
                    text = comment.publishedTime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }

            Spacer(Modifier.height(4.dp))

            val context = LocalContext.current
            val http = LocalContainer.current.http
            val scope = rememberCoroutineScope()
            var isTranslated by remember(comment.id) {
                mutableStateOf(translateAllActive && CustomTranslationManager.getCachedCommentTranslation(comment.id) != null)
            }
            var translatedText by remember(comment.id) {
                mutableStateOf(CustomTranslationManager.getCachedCommentTranslation(comment.id))
            }
            var isTranslating by remember(comment.id) { mutableStateOf(false) }

            LaunchedEffect(comment.id, translateAllActive, bulkTranslationVersion) {
                val cached = CustomTranslationManager.getCachedCommentTranslation(comment.id)
                if (cached != null) {
                    translatedText = cached
                }
                if (translateAllActive) {
                    if (cached != null) isTranslated = true
                } else {
                    isTranslated = false
                }
            }

            // 댓글 텍스트 (타임스탬프 2:30 등 자동 감지 및 클릭 시 즉시 이동)
            val displayedText = if (isTranslated && translatedText != null) translatedText!! else comment.text
            TimestampClickableText(
                text = displayedText,
                style = CustomScriptLocale.applyScriptLocale(MaterialTheme.typography.bodyMedium, displayedText),
                color = MaterialTheme.colorScheme.onSurface,
                linkColor = MaterialTheme.colorScheme.primary,
                onTimestampClick = onTimestampClick,
            )

            val showTranslate = !CustomTranslationManager.isKorean(comment.text)
            if (showTranslate) {
                Spacer(Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(enabled = !isTranslating) {
                            if (isTranslated) {
                                isTranslated = false
                            } else {
                                if (translatedText != null) {
                                    isTranslated = true
                                } else {
                                    scope.launch {
                                        isTranslating = true
                                        val res = CustomTranslationManager.translateComment(context, http, comment.id, comment.text)
                                        translatedText = res
                                        isTranslated = true
                                        isTranslating = false
                                    }
                                }
                            }
                        }
                        .padding(vertical = 2.dp)
                ) {
                    Text(
                        text = if (isTranslated) "원문 보기" else "한국어로 번역",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isTranslating) {
                        Spacer(Modifier.width(6.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.4.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // 좋아요 & 하트
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (!comment.likeCount.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = CustomCommentIcons.ThumbUp,
                            contentDescription = "좋아요",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = comment.likeCount,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (comment.isHearted) {
                    Icon(
                        imageVector = CustomCommentIcons.Heart,
                        contentDescription = "크리에이터 하트",
                        modifier = Modifier.size(14.dp),
                        tint = Color(0xFFE53935)
                    )
                }
            }

            // 대댓글(답글) 토글 버튼
            if (!comment.replyCountText.isNullOrBlank() || comment.replyToken != null) {
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleReplies)
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val replyLabel = comment.replyCountText ?: "답글"
                    Text(
                        text = if (comment.isRepliesExpanded) "답글 접기 ▴" else "$replyLabel >",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    if (comment.isLoadingReplies) {
                        Spacer(Modifier.width(6.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                // 펼쳐진 대댓글 목록
                AnimatedVisibility(visible = comment.isRepliesExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        comment.replies.forEach { reply ->
                            ReplyRow(reply = reply, onTimestampClick = onTimestampClick)
                        }

                        if (comment.nextReplyToken != null) {
                            TextButton(
                                onClick = onLoadMoreReplies,
                                modifier = Modifier.padding(start = 32.dp)
                            ) {
                                Text(
                                    text = "답글 더보기...",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplyRow(
    reply: YouTubeComment,
    onTimestampClick: (Long, String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        if (reply.authorAvatarUrl != null) {
            AsyncImage(
                model = reply.authorAvatarUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = reply.authorName.take(1),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = reply.authorName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (reply.isCreator) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "작성자",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = reply.publishedTime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp
                )
            }

            Spacer(Modifier.height(2.dp))

            val context = LocalContext.current
            val http = LocalContainer.current.http
            val scope = rememberCoroutineScope()
            var isTranslated by remember(reply.id) {
                mutableStateOf(CustomTranslationManager.getCachedCommentTranslation(reply.id) != null)
            }
            var translatedText by remember(reply.id) {
                mutableStateOf(CustomTranslationManager.getCachedCommentTranslation(reply.id))
            }
            var isTranslating by remember(reply.id) { mutableStateOf(false) }

            TimestampClickableText(
                text = if (isTranslated && translatedText != null) translatedText!! else reply.text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                linkColor = MaterialTheme.colorScheme.primary,
                onTimestampClick = onTimestampClick,
            )

            val showTranslate = !CustomTranslationManager.isKorean(reply.text)
            if (showTranslate) {
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(enabled = !isTranslating) {
                            if (isTranslated) {
                                isTranslated = false
                            } else {
                                if (translatedText != null) {
                                    isTranslated = true
                                } else {
                                    scope.launch {
                                        isTranslating = true
                                        val res = CustomTranslationManager.translateComment(context, http, reply.id, reply.text)
                                        translatedText = res
                                        isTranslated = true
                                        isTranslating = false
                                    }
                                }
                            }
                        }
                        .padding(vertical = 2.dp)
                ) {
                    Text(
                        text = if (isTranslated) "원문 보기" else "한국어로 번역",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isTranslating) {
                        Spacer(Modifier.width(4.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp),
                            strokeWidth = 1.2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!reply.likeCount.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = CustomCommentIcons.ThumbUp,
                            contentDescription = "좋아요",
                            modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = reply.likeCount,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    }
                }

                if (reply.isHearted) {
                    Icon(
                        imageVector = CustomCommentIcons.Heart,
                        contentDescription = "크리에이터 하트",
                        modifier = Modifier.size(12.dp),
                        tint = Color(0xFFE53935)
                    )
                }
            }
        }
    }
}
