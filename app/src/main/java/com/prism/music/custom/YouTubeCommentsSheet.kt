package com.prism.music.custom

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)

    var state by remember(videoId) { mutableStateOf<CommentsState>(CommentsState.Loading) }
    val comments = remember { mutableStateListOf<YouTubeComment>() }
    var nextToken by remember { mutableStateOf<String?>(null) }
    var totalCountText by remember { mutableStateOf<String?>(null) }
    var sortOptions by remember { mutableStateOf<List<CommentsSortOption>>(emptyList()) }
    var isLoadingMore by remember { mutableStateOf(false) }

    // 첫 페이지 로드
    LaunchedEffect(videoId) {
        state = CommentsState.Loading
        comments.clear()
        nextToken = null
        val result = YouTubeCommentsRepository.loadInitialComments(innerTube, videoId)
        state = result
        if (result is CommentsState.Success) {
            comments.addAll(result.comments)
            nextToken = result.nextContinuationToken
            totalCountText = result.totalCountText
            sortOptions = result.sortOptions
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        ) {
            // 헤더 바
            CommentsHeader(
                totalCount = totalCountText,
                sortOptions = sortOptions,
                onSelectSort = { sortOption ->
                    scope.launch {
                        state = CommentsState.Loading
                        comments.clear()
                        nextToken = null
                        val result = YouTubeCommentsRepository.loadCommentsByToken(innerTube, sortOption.token)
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
                                        state = CommentsState.Loading
                                        comments.clear()
                                        nextToken = null
                                        val result = YouTubeCommentsRepository.loadInitialComments(innerTube, videoId)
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

                    // 무한 스크롤 감지 (마지막에서 3개 아이템 남았을 때 자동 다음 페이지 로드)
                    val shouldLoadMore by remember {
                        derivedStateOf {
                            val totalItems = listState.layoutInfo.totalItemsCount
                            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                            totalItems > 0 && lastVisible >= totalItems - 3 && nextToken != null && !isLoadingMore
                        }
                    }

                    LaunchedEffect(shouldLoadMore) {
                        if (shouldLoadMore && nextToken != null && !isLoadingMore) {
                            isLoadingMore = true
                            val currentToken = nextToken!!
                            val pageResult = YouTubeCommentsRepository.loadNextPage(innerTube, currentToken)
                            pageResult.onSuccess { (moreComments, newNextToken) ->
                                comments.addAll(moreComments)
                                nextToken = newNextToken
                            }
                            isLoadingMore = false
                        }
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        itemsIndexed(
                            items = comments,
                            key = { _, item -> item.id }
                        ) { index, comment ->
                            CommentRow(
                                comment = comment,
                                onToggleReplies = {
                                    val current = comments[index]
                                    if (current.isRepliesExpanded) {
                                        comments[index] = current.copy(isRepliesExpanded = false)
                                    } else {
                                        if (current.replies.isNotEmpty()) {
                                            comments[index] = current.copy(isRepliesExpanded = true)
                                        } else if (current.replyToken != null) {
                                            // 대댓글 로드
                                            comments[index] = current.copy(isLoadingReplies = true)
                                            scope.launch {
                                                val repRes = YouTubeCommentsRepository.loadReplies(innerTube, current.replyToken)
                                                repRes.onSuccess { (repList, nextRepToken) ->
                                                    comments[index] = current.copy(
                                                        replies = repList,
                                                        nextReplyToken = nextRepToken,
                                                        isLoadingReplies = false,
                                                        isRepliesExpanded = true
                                                    )
                                                }.onFailure {
                                                    comments[index] = current.copy(isLoadingReplies = false)
                                                }
                                            }
                                        }
                                    }
                                },
                                onLoadMoreReplies = {
                                    val current = comments[index]
                                    val repToken = current.nextReplyToken ?: return@CommentRow
                                    comments[index] = current.copy(isLoadingReplies = true)
                                    scope.launch {
                                        val repRes = YouTubeCommentsRepository.loadReplies(innerTube, repToken)
                                        repRes.onSuccess { (moreRep, nextRepToken) ->
                                            comments[index] = current.copy(
                                                replies = current.replies + moreRep,
                                                nextReplyToken = nextRepToken,
                                                isLoadingReplies = false
                                            )
                                        }.onFailure {
                                            comments[index] = current.copy(isLoadingReplies = false)
                                        }
                                    }
                                }
                            )
                        }

                        // 하단 추가 로딩 인디케이터
                        if (isLoadingMore) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.dp
                                    )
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
private fun CommentsHeader(
    totalCount: String?,
    sortOptions: List<CommentsSortOption>,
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
                if (!totalCount.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = totalCount,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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

        // 정렬 옵션 칩 (인기순 / 최신순)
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
                        shape = RoundedCornerShape(8.dp),
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.onSurface,
                            selectedLabelColor = MaterialTheme.colorScheme.surface,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun CommentRow(
    comment: YouTubeComment,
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
                mutableStateOf(CustomTranslationManager.getCachedCommentTranslation(comment.id) != null)
            }
            var translatedText by remember(comment.id) {
                mutableStateOf(CustomTranslationManager.getCachedCommentTranslation(comment.id))
            }
            var isTranslating by remember(comment.id) { mutableStateOf(false) }

            // 댓글 텍스트
            Text(
                text = if (isTranslated && translatedText != null) translatedText!! else comment.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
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
                            ReplyRow(reply = reply)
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
private fun ReplyRow(reply: YouTubeComment) {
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

            Text(
                text = if (isTranslated && translatedText != null) translatedText!! else reply.text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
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
