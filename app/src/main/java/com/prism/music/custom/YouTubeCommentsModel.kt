package com.prism.music.custom

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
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

    val ThumbUp: ImageVector by lazy {
        ImageVector.Builder(
            name = "ThumbUp",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = SolidColor(Color.White)
            ) {
                moveTo(9f, 21f)
                lineTo(18f, 21f)
                curveTo(18.83f, 21f, 19.54f, 20.5f, 19.84f, 19.78f)
                lineTo(22.86f, 12.73f)
                curveTo(22.95f, 12.5f, 23f, 12.26f, 23f, 12f)
                lineTo(23f, 10f)
                curveTo(23f, 8.9f, 22.1f, 8f, 21f, 8f)
                lineTo(14.69f, 8f)
                lineTo(15.64f, 3.43f)
                lineTo(15.67f, 3.11f)
                curveTo(15.67f, 2.7f, 15.5f, 2.32f, 15.23f, 2.05f)
                lineTo(14.17f, 1f)
                lineTo(7.58f, 7.59f)
                curveTo(7.22f, 7.95f, 7f, 8.45f, 7f, 9f)
                lineTo(7f, 19f)
                curveTo(7f, 20.1f, 7.9f, 21f, 9f, 21f)
                close()

                moveTo(9f, 9f)
                lineTo(13.34f, 4.66f)
                lineTo(12.22f, 10f)
                lineTo(21f, 10f)
                lineTo(21f, 12f)
                lineTo(18.24f, 18.43f)
                lineTo(18f, 19f)
                lineTo(9f, 19f)
                lineTo(9f, 9f)
                close()

                moveTo(1f, 9f)
                lineTo(5f, 9f)
                lineTo(5f, 21f)
                lineTo(1f, 21f)
                close()
            }
        }.build()
    }

    val Heart: ImageVector by lazy {
        ImageVector.Builder(
            name = "Heart",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color(0xFFE53935))) {
                moveTo(12f, 21.35f)
                lineTo(10.55f, 20.03f)
                curveTo(5.4f, 15.36f, 2f, 12.28f, 2f, 8.5f)
                curveTo(2f, 5.42f, 4.42f, 3f, 7.5f, 3f)
                curveTo(9.24f, 3f, 10.91f, 3.81f, 12f, 5.09f)
                curveTo(13.09f, 3.81f, 14.76f, 3f, 16.5f, 3f)
                curveTo(19.58f, 3f, 22f, 5.42f, 22f, 8.5f)
                curveTo(22f, 12.28f, 18.6f, 15.36f, 13.45f, 20.04f)
                lineTo(12f, 21.35f)
                close()
            }
        }.build()
    }

    val Sparkle: ImageVector by lazy {
        ImageVector.Builder(
            name = "Sparkle",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.White)) {
                moveTo(11f, 2f)
                lineTo(13.2f, 8.8f)
                lineTo(20f, 11f)
                lineTo(13.2f, 13.2f)
                lineTo(11f, 20f)
                lineTo(8.8f, 13.2f)
                lineTo(2f, 11f)
                lineTo(8.8f, 8.8f)
                close()
            }
            path(fill = SolidColor(Color.White)) {
                moveTo(19f, 2f)
                lineTo(19.9f, 4.6f)
                lineTo(22.5f, 5.5f)
                lineTo(19.9f, 6.4f)
                lineTo(19f, 9f)
                lineTo(18.1f, 6.4f)
                lineTo(15.5f, 5.5f)
                lineTo(18.1f, 4.6f)
                close()
            }
        }.build()
    }

    /** Crisp 'Aa' typography icon for Text & Icons settings (replaces squiggly Signature line). */
    val TypographyAa: ImageVector by lazy {
        ImageVector.Builder(
            name = "TypographyAa",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            // Capital 'A'
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(2.6f, 18.2f)
                lineTo(7.4f, 5.8f)
                lineTo(12.2f, 18.2f)
                moveTo(4.3f, 14.3f)
                lineTo(10.5f, 14.3f)
            }
            // Lowercase 'a'
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(14.6f, 11.4f)
                curveTo(15.4f, 10.3f, 16.7f, 9.8f, 18.0f, 9.8f)
                curveTo(19.8f, 9.8f, 20.9f, 10.9f, 20.9f, 12.6f)
                lineTo(20.9f, 18.2f)
                moveTo(20.9f, 13.7f)
                lineTo(17.4f, 13.7f)
                curveTo(15.6f, 13.7f, 14.3f, 14.7f, 14.3f, 16.0f)
                curveTo(14.3f, 17.3f, 15.4f, 18.3f, 17.0f, 18.3f)
                curveTo(18.7f, 18.3f, 20.0f, 17.5f, 20.9f, 16.2f)
            }
        }.build()
    }
}
