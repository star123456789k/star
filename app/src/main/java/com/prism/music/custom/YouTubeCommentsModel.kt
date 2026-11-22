package com.prism.music.custom

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

data class YouTubeComment(
    val id: String,
    val authorName: String,
    val authorAvatarUrl: String?,
    val text: String,
    val publishedTime: String,
    val likeCount: String?,
    val replyCountText: String?,
    val isCreator: Boolean = false,
    val isArtist: Boolean = false,
    val isHearted: Boolean = false,
    val isPinned: Boolean = false,
    val replyToken: String? = null,
    val replies: List<YouTubeComment> = emptyList(),
    val nextReplyToken: String? = null,
    val isLoadingReplies: Boolean = false,
    val isRepliesExpanded: Boolean = false
)

data class CommentsSortOption(
    val title: String,
    val token: String,
    val isSelected: Boolean
)

data class CommentsPage(
    val totalCountText: String?,
    val sortOptions: List<CommentsSortOption>,
    val comments: List<YouTubeComment>,
    val nextContinuationToken: String?
)

sealed interface CommentsState {
    data object Loading : CommentsState
    data class Success(
        val totalCountText: String?,
        val sortOptions: List<CommentsSortOption>,
        val comments: List<YouTubeComment>,
        val nextContinuationToken: String?,
        val isLoadingMore: Boolean = false
    ) : CommentsState
    data class Disabled(val message: String = "이 곡에는 댓글이 사용 중지되었거나 없습니다.") : CommentsState
    data class Error(val message: String) : CommentsState
}

object CustomCommentIcons {
    val Comment: ImageVector by lazy {
        ImageVector.Builder(
            name = "Comment",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f
            ) {
                moveTo(20f, 2f)
                lineTo(4f, 2f)
                curveTo(2.9f, 2f, 2f, 2.9f, 2f, 4f)
                lineTo(2f, 17f)
                curveTo(2f, 18.1f, 2.9f, 19f, 4f, 19f)
                lineTo(8f, 19f)
                lineTo(12f, 23f)
                lineTo(16f, 19f)
                lineTo(20f, 19f)
                curveTo(21.1f, 19f, 22f, 18.1f, 22f, 17f)
                lineTo(22f, 4f)
                curveTo(22f, 2.9f, 21.1f, 2f, 20f, 2f)
                close()
            }
            path(fill = SolidColor(Color.White)) {
                moveTo(8.5f, 10.5f)
                curveTo(8.5f, 11.33f, 7.83f, 12f, 7f, 12f)
                curveTo(6.17f, 12f, 5.5f, 11.33f, 5.5f, 10.5f)
                curveTo(5.5f, 9.67f, 6.17f, 9f, 7f, 9f)
                curveTo(7.83f, 9f, 8.5f, 9.67f, 8.5f, 10.5f)
                close()

                moveTo(13.5f, 10.5f)
                curveTo(13.5f, 11.33f, 12.83f, 12f, 12f, 12f)
                curveTo(11.17f, 12f, 10.5f, 11.33f, 10.5f, 10.5f)
                curveTo(10.5f, 9.67f, 11.17f, 9f, 12f, 9f)
                curveTo(12.83f, 9f, 13.5f, 9.67f, 13.5f, 10.5f)
                close()

                moveTo(18.5f, 10.5f)
                curveTo(18.5f, 11.33f, 17.83f, 12f, 17f, 12f)
                curveTo(16.17f, 12f, 15.5f, 11.33f, 15.5f, 10.5f)
                curveTo(15.5f, 9.67f, 16.17f, 9f, 17f, 9f)
                curveTo(17.83f, 9f, 18.5f, 9.67f, 18.5f, 10.5f)
                close()
            }
        }.build()
    }
}
