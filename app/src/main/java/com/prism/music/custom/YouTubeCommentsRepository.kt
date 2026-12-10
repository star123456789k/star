package com.prism.music.custom

import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.arr
import com.prism.music.data.innertube.bestThumbnail
import com.prism.music.data.innertube.findAll
import com.prism.music.data.innertube.findFirst
import com.prism.music.data.innertube.obj
import com.prism.music.data.innertube.str
import com.prism.music.data.innertube.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object YouTubeCommentsRepository {

    /**
     * 특정 videoId의 유튜브 댓글 첫 페이지 및 정렬 옵션을 불러옵니다.
     */
    suspend fun loadInitialComments(
        innerTube: InnerTube,
        videoId: String
    ): CommentsState = withContext(Dispatchers.IO) {
        try {
            // 1단계: /next 엔드포인트에서 comment-item-section의 continuation 토큰 획득
            val nextRes = innerTube.webPost("next", buildJsonObject { put("videoId", videoId) })
            CustomVideoDetails.seedFromNext(videoId, nextRes)

            val itemSections = nextRes.findAll("itemSectionRenderer")
            val commentSection = itemSections.firstOrNull { it.str("sectionIdentifier") == "comment-item-section" }
                ?: nextRes.findAll("engagementPanelSectionListRenderer").firstOrNull {
                    it.str("panelIdentifier") == "engagement-panel-comments-section"
                }

            if (commentSection == null) {
                return@withContext CommentsState.Disabled("이 곡에는 댓글이 지원되지 않거나 사용 중지되었습니다.")
            }

            val initialToken = commentSection.findAll("continuationCommand").firstOrNull()?.str("token")
            if (initialToken.isNullOrBlank()) {
                val message = commentSection.findAll("messageRenderer").firstOrNull()?.obj("text")?.text()
                return@withContext CommentsState.Disabled(message ?: "이 곡에는 댓글이 사용 중지되었거나 없습니다.")
            }

            // 2단계: 토큰을 사용해 실제 댓글 목록과 헤더 정보 요청
            return@withContext loadCommentsByToken(innerTube, initialToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PrismComments", "Failed to load initial comments for $videoId: $e")
            return@withContext CommentsState.Error("댓글을 불러오는 중 오류가 발생했습니다: ${e.message?.take(60) ?: "네트워크 오류"}")
        }
    }

    /**
     * 특정 continuation 토큰(정렬 변경 또는 초기 로드)으로 댓글 목록을 불러옵니다.
     */
    suspend fun loadCommentsByToken(
        innerTube: InnerTube,
        token: String
    ): CommentsState = withContext(Dispatchers.IO) {
        try {
            val res = innerTube.webPost("next", buildJsonObject { put("continuation", token) })
            val parsed = parseCommentsPage(res)

            if (parsed.comments.isEmpty()) {
                return@withContext CommentsState.Disabled("등록된 댓글이 없습니다.")
            }

            return@withContext CommentsState.Success(
                totalCountText = parsed.totalCountText,
                sortOptions = parsed.sortOptions,
                comments = parsed.comments,
                nextContinuationToken = parsed.nextContinuationToken
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PrismComments", "Failed to load comments by token: $e")
            return@withContext CommentsState.Error("댓글을 불러오지 못했습니다: ${e.message?.take(60) ?: "오류"}")
        }
    }

    /**
     * 다음 페이지(무한 스크롤) 댓글을 추가로 불러옵니다.
     */
    suspend fun loadNextPage(
        innerTube: InnerTube,
        nextToken: String
    ): Result<Pair<List<YouTubeComment>, String?>> = withContext(Dispatchers.IO) {
        try {
            val res = innerTube.webPost("next", buildJsonObject { put("continuation", nextToken) })
            val parsed = parseCommentsPage(res)
            Result.success(parsed.comments to parsed.nextContinuationToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 특정 댓글의 대댓글(답글) 목록을 불러옵니다.
     */
    suspend fun loadReplies(
        innerTube: InnerTube,
        replyToken: String
    ): Result<Pair<List<YouTubeComment>, String?>> = withContext(Dispatchers.IO) {
        try {
            val res = innerTube.webPost("next", buildJsonObject { put("continuation", replyToken) })
            Result.success(parseReplies(res))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractContinuationToken(cir: JsonObject): String? {
        return cir.obj("continuationEndpoint", "continuationCommand")?.str("token")
            ?: cir.obj("button", "buttonRenderer", "command", "continuationCommand")?.str("token")
            ?: cir.findFirst("continuationCommand")?.str("token")
    }

    private fun extractContinuationItems(res: JsonObject, preferredTargetPrefix: String? = null): List<JsonObject> {
        val preferred = mutableListOf<JsonObject>()
        val fallback = mutableListOf<JsonObject>()
        val endpoints = res.arr("onResponseReceivedEndpoints") ?: return fallback
        for (ep in endpoints) {
            val epObj = ep as? JsonObject ?: continue
            val cmd = epObj.obj("reloadContinuationItemsCommand")
                ?: epObj.obj("appendContinuationItemsAction")
                ?: continue
            val targetId = cmd.str("targetId").orEmpty()
            val items = cmd.arr("continuationItems") ?: continue
            val matchesTarget = preferredTargetPrefix != null && targetId.startsWith(preferredTargetPrefix)
            for (item in items) {
                val obj = item as? JsonObject ?: continue
                if (matchesTarget) preferred.add(obj)
                fallback.add(obj)
            }
        }
        return if (preferred.isNotEmpty()) preferred else fallback
    }

    private fun extractToolbarHeartStates(res: JsonObject): Map<String, Boolean> {
        val heartStates = mutableMapOf<String, Boolean>()
        res.obj("frameworkUpdates", "entityBatchUpdate")?.arr("mutations")?.forEach { mut ->
            val state = (mut as? JsonObject)?.obj("payload", "engagementToolbarStateEntityPayload") ?: return@forEach
            val key = state.str("key") ?: return@forEach
            heartStates[key] = state.str("heartState") == "TOOLBAR_HEART_STATE_HEARTED"
        }
        return heartStates
    }

    private fun parseCommentsPage(res: JsonObject): CommentsPage {
        // 1. 헤더(총 댓글 수, 정렬 메뉴) 추출
        var countText: String? = null
        val sortOptions = mutableListOf<CommentsSortOption>()

        val header = res.findAll("commentsHeaderRenderer").firstOrNull()
        if (header != null) {
            countText = header.obj("countText")?.text() ?: header.str("countText", "simpleText")
            val subItems = header.findAll("sortFilterSubMenuItemRenderer")
            subItems.forEach { item ->
                val title = item.str("title") ?: item.obj("title")?.text() ?: ""
                val isSelected = item.str("selected") == "true" || item.str("isSelected") == "true"
                val sortToken = item.findAll("continuationCommand").firstOrNull()?.str("token")
                if (title.isNotBlank() && sortToken != null) {
                    sortOptions.add(CommentsSortOption(title, sortToken, isSelected))
                }
            }
        }

        // 2. commentEntityPayload 엔티티 맵 구축 (최신 YouTube WEB 응답 형식)
        val entityMap = mutableMapOf<String, JsonObject>()
        res.obj("frameworkUpdates", "entityBatchUpdate")?.arr("mutations")?.forEach { mut ->
            (mut as? JsonObject)?.obj("payload", "commentEntityPayload")?.let { payload ->
                val cid = payload.str("properties", "commentId")
                if (!cid.isNullOrBlank()) {
                    entityMap[cid] = payload
                }
            }
        }

        val heartStates = extractToolbarHeartStates(res)

        // 3. 최상위 continuationItems 에서 댓글 스레드와 다음 페이지 continuation 토큰 분리 추출
        //    (대댓글 내부의 continuationItemRenderer와 혼동하지 않도록 최상위 항목만 검사)
        val topItems = extractContinuationItems(res, preferredTargetPrefix = "comments-section")
        val threadRenderers = if (topItems.isNotEmpty()) {
            topItems.mapNotNull { it.obj("commentThreadRenderer") }
                .ifEmpty { res.findAll("commentThreadRenderer") }
        } else {
            res.findAll("commentThreadRenderer")
        }

        val nextToken = if (topItems.isNotEmpty()) {
            topItems.mapNotNull { it.obj("continuationItemRenderer") }
                .mapNotNull { extractContinuationToken(it) }
                .lastOrNull()
        } else {
            null
        }

        val comments = mutableListOf<YouTubeComment>()
        val seenIds = HashSet<String>()

        for (thread in threadRenderers) {
            val cvm = thread.obj("commentViewModel", "commentViewModel")
            val cr = thread.obj("comment", "commentRenderer")
            val commentId = cvm?.str("commentId")
                ?: cr?.str("commentId")
                ?: continue
            if (commentId.isBlank() || !seenIds.add(commentId)) continue

            val entity = entityMap[commentId]

            val author = entity?.str("author", "displayName")
                ?: entity?.str("properties", "authorButtonA11y")
                ?: cr?.obj("authorText")?.text()
                ?: cr?.str("authorText", "simpleText")
                ?: "익명"

            val avatar = entity?.str("author", "avatarThumbnailUrl")
                ?: cr?.bestThumbnail()
                ?: cr?.arr("authorThumbnail", "thumbnails")?.lastOrNull()?.str("url")

            val text = entity?.str("properties", "content", "content")
                ?: cr?.obj("contentText")?.text()
                ?: ""

            val publishedTime = entity?.str("properties", "publishedTime")
                ?: cr?.obj("publishedTimeText")?.text()
                ?: cr?.str("publishedTimeText", "simpleText")
                ?: ""

            val likes = entity?.str("toolbar", "likeCountNotliked")
                ?: entity?.str("toolbar", "likeCountLiked")
                ?: cr?.obj("voteCount")?.text()
                ?: cr?.str("voteCount", "simpleText")

            val isCreator = entity?.str("author", "isCreator") == "true"
                || cr?.str("authorIsChannelOwner") == "true"
            val isArtist = entity?.str("author", "isArtist") == "true"
            val toolbarStateKey = entity?.str("properties", "toolbarStateKey") ?: cvm?.str("toolbarStateKey")
            val isHearted = (toolbarStateKey != null && heartStates[toolbarStateKey] == true)
                || cr?.obj("actionButtons", "commentActionButtonsRenderer", "creatorHeart", "creatorHeartRenderer")?.str("isHearted") == "true"
            val isPinned = cvm?.get("pinnedText") != null
                || entity?.obj("properties")?.get("pinnedText") != null
                || cr?.obj("pinnedCommentBadge") != null

            // 대댓글 정보 추출
            val repliesObj = thread.obj("replies", "commentRepliesRenderer")
            val replyCount = entity?.str("toolbar", "replyCount")
                ?: repliesObj?.obj("viewReplies", "buttonRenderer", "text")?.text()
            val replyToken = repliesObj?.findAll("continuationCommand")?.firstOrNull()?.str("token")

            comments.add(
                YouTubeComment(
                    id = commentId,
                    authorName = author,
                    authorAvatarUrl = avatar,
                    text = text,
                    publishedTime = publishedTime,
                    likeCount = likes,
                    replyCountText = replyCount?.takeIf { it.isNotBlank() && it != "0" && it != "답글 0개" },
                    isCreator = isCreator,
                    isArtist = isArtist,
                    isHearted = isHearted,
                    isPinned = isPinned,
                    replyToken = replyToken
                )
            )
        }

        return CommentsPage(
            totalCountText = countText,
            sortOptions = sortOptions,
            comments = comments,
            nextContinuationToken = nextToken
        )
    }

    private fun parseReplies(res: JsonObject): Pair<List<YouTubeComment>, String?> {
        val entityMap = mutableMapOf<String, JsonObject>()
        res.obj("frameworkUpdates", "entityBatchUpdate")?.arr("mutations")?.forEach { mut ->
            (mut as? JsonObject)?.obj("payload", "commentEntityPayload")?.let { payload ->
                val cid = payload.str("properties", "commentId")
                if (!cid.isNullOrBlank()) {
                    entityMap[cid] = payload
                }
            }
        }

        val heartStates = extractToolbarHeartStates(res)
        val topItems = extractContinuationItems(res, preferredTargetPrefix = "comment-replies-item")
        val replies = mutableListOf<YouTubeComment>()
        val seenIds = HashSet<String>()

        fun entityToComment(cid: String, entity: JsonObject): YouTubeComment {
            val author = entity.str("author", "displayName")
                ?: entity.str("properties", "authorButtonA11y")
                ?: "익명"
            val avatar = entity.str("author", "avatarThumbnailUrl")
            val text = entity.str("properties", "content", "content") ?: ""
            val publishedTime = entity.str("properties", "publishedTime") ?: ""
            val likes = entity.str("toolbar", "likeCountNotliked") ?: entity.str("toolbar", "likeCountLiked")
            val isCreator = entity.str("author", "isCreator") == "true"
            val isArtist = entity.str("author", "isArtist") == "true"
            val toolbarStateKey = entity.str("properties", "toolbarStateKey")
            val isHearted = toolbarStateKey != null && heartStates[toolbarStateKey] == true
            return YouTubeComment(
                id = cid,
                authorName = author,
                authorAvatarUrl = avatar,
                text = text,
                publishedTime = publishedTime,
                likeCount = likes,
                replyCountText = null,
                isCreator = isCreator,
                isArtist = isArtist,
                isHearted = isHearted
            )
        }

        // 1. continuationItems 순서 기반 commentViewModel + entityMap 파싱
        val itemViewIds = topItems.mapNotNull { item ->
            item.obj("commentViewModel")?.str("commentId")?.takeIf { it.isNotBlank() }
        }
        if (itemViewIds.isNotEmpty() && entityMap.isNotEmpty()) {
            for (cid in itemViewIds) {
                val entity = entityMap[cid] ?: continue
                if (seenIds.add(cid)) {
                    replies.add(entityToComment(cid, entity))
                }
            }
        } else if (entityMap.isNotEmpty()) {
            entityMap.forEach { (cid, entity) ->
                if (seenIds.add(cid)) {
                    replies.add(entityToComment(cid, entity))
                }
            }
        } else {
            // 2. 레거시 commentRenderer 기반 파싱
            val commentRenderers = res.findAll("commentRenderer")
            for (cr in commentRenderers) {
                val cid = cr.str("commentId") ?: continue
                if (cid.isBlank() || !seenIds.add(cid)) continue
                val author = cr.obj("authorText")?.text() ?: cr.str("authorText", "simpleText") ?: "익명"
                val avatar = cr.bestThumbnail()
                val text = cr.obj("contentText")?.text().orEmpty()
                val publishedTime = cr.obj("publishedTimeText")?.text() ?: ""
                val likes = cr.obj("voteCount")?.text()
                val isCreator = cr.str("authorIsChannelOwner") == "true"

                replies.add(
                    YouTubeComment(
                        id = cid,
                        authorName = author,
                        authorAvatarUrl = avatar,
                        text = text,
                        publishedTime = publishedTime,
                        likeCount = likes,
                        replyCountText = null,
                        isCreator = isCreator
                    )
                )
            }
        }

        val nextReplyToken = if (topItems.isNotEmpty()) {
            topItems.mapNotNull { it.obj("continuationItemRenderer") }
                .mapNotNull { extractContinuationToken(it) }
                .lastOrNull()
        } else {
            res.findAll("continuationItemRenderer").lastOrNull()
                ?.let { extractContinuationToken(it) }
        }

        return replies to nextReplyToken
    }
}
